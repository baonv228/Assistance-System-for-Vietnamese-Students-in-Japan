package com.sep490.vsa.feature.chat;

import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.chat.ChatDtos.Envelope;
import com.sep490.vsa.feature.chat.ChatDtos.Tag;
import com.sep490.vsa.feature.tag.HeldTags;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Plain SQL over {@code chat_conversations} (with each member's side, V44: the {@code low_*} / {@code high_*} columns,
 * see {@link ChatSides}), {@code chat_messages} (with its earlier versions, JSON array {@code edits}, and its
 * reactions, JSON object {@code reactions} {userId: emoji}), the BLOCK rows of {@code interactions} ("Chặn", V42:
 * {@code user_id} blocks {@code member_id}) and the phase-2 tables {@code chat_keys} and {@code chat_files}, and the
 * evidence kept on a report ({@code reports.evidence_message_id} / {@code evidence_plaintext}).
 * <p>
 * A message is shown only when its sender's account is ACTIVE ({@link #SHOWN}): like posts and comments, the messages
 * of a LOCKED or DELETED account are hidden from the other member and come back when the account is unlocked. A
 * member also no longer sees the messages up to their side's cleared id ("Xóa cuộc trò chuyện"). A recalled message is
 * still shown, as "Tin nhắn đã được thu hồi". The JSON of a message is changed only under the conversation row lock
 * (edit, recall, react: {@code ChatService}), each change one UPDATE.
 */
@Repository
public class ChatRepository {

    /** {@code replacedAt} of an earlier version: UTC to the second, as {@code ck_chat_message_edits} requires. */
    static final DateTimeFormatter REPLACED_AT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    /** SQL condition: the sender of the {@code chat_messages} row {@code m} is an ACTIVE account. */
    static final String SHOWN = "EXISTS (SELECT 1 FROM users su WHERE su.id = m.sender_id AND su.status = 'ACTIVE')";

    public record Account(long id, String displayName, String avatarUrl, String role, String status,
                          Instant createdAt) {

        /** An ACTIVE Member (role USER): the only kind of account that chats. */
        boolean member() {
            return "USER".equals(role) && "ACTIVE".equals(status);
        }

        boolean deleted() {
            return "DELETED".equals(status);
        }
    }

    public record ConversationRow(long id, long userLowId, long userHighId, long startedBy) {

        boolean has(long userId) {
            return userLowId == userId || userHighId == userId;
        }

        long other(long userId) {
            return userLowId == userId ? userHighId : userLowId;
        }
    }

    /** One member's side of a conversation. */
    public record MemberRow(String state, long lastReadId, long clearedId) {
    }

    /**
     * A message: {@code content} for a plain one, {@code ciphertext} … {@code frankingTag} for an encrypted one (both
     * may be emptied 30 days after a recall).
     */
    public record MessageRow(long id, long conversationId, long senderId, String content, String ciphertext,
                             String iv, Long senderKeyId, Long recipientKeyId, String frankingTag, Long replyToId,
                             Instant editedAt, Instant recalledAt, Instant createdAt) {

        boolean encrypted() {
            return ciphertext != null || frankingTag != null;
        }

        boolean recalled() {
            return recalledAt != null;
        }

        Envelope envelope() {
            return ciphertext == null ? null : new Envelope(ciphertext, iv, senderKeyId, recipientKeyId, frankingTag);
        }
    }

    /** One conversation of the list, before its last message and tags are added. */
    public record ListRow(long id, String state, long peerId, String peerName, String peerAvatar, String peerRole,
                          String peerStatus, long lastId, int unread, boolean blockedByMe) {
    }

    public record BlockRow(long userId, String displayName, String avatarUrl, String role, String status,
                           Instant blockedAt) {
    }

    /** An identity key; the current one of a member is their newest row without {@code revokedAt}. */
    public record KeyRow(long id, long userId, String publicKey, String wrappedPrivateKey, String wrapSalt,
                         String wrapIv, int wrapIterations, Instant createdAt, Instant revokedAt) {
    }

    /** A file of an encrypted conversation; {@code messageId} is null until the message carrying it is sent. */
    public record FileRow(long id, long conversationId, long uploaderId, Long messageId, String kind,
                          String storageKey, long sizeBytes, Instant createdAt, boolean deleted) {
    }

    public record ReactionRow(long messageId, long userId, String emoji) {
    }

    /** The newest unread message of a member (header notice). */
    public record LatestRow(long conversationId, long messageId, String peerName, String state, Instant createdAt) {
    }

    private static final String MESSAGE_COLUMNS = """
            m.id, m.conversation_id, m.sender_id, m.content, m.ciphertext, m.iv, m.sender_key_id, m.recipient_key_id,
            m.franking_tag, m.reply_to_id, m.edited_at, m.recalled_at, m.created_at""";
    private static final String KEY_COLUMNS = """
            id, user_id, public_key, wrapped_private_key, wrap_salt, wrap_iv, wrap_iterations, created_at, revoked_at""";
    private static final String FILE_COLUMNS = """
            id, conversation_id, uploader_id, message_id, kind, storage_key, size_bytes, created_at,
            deleted_at IS NOT NULL""";

    private static final RowMapper<Account> ACCOUNT = (rs, i) -> new Account(rs.getLong(1), rs.getString(2),
            rs.getString(3), rs.getString(4), rs.getString(5), instant(rs.getTimestamp(6)));
    private static final RowMapper<ConversationRow> CONVERSATION = (rs, i) -> new ConversationRow(rs.getLong(1),
            rs.getLong(2), rs.getLong(3), rs.getLong(4));
    private static final RowMapper<MessageRow> MESSAGE = (rs, i) -> new MessageRow(rs.getLong(1), rs.getLong(2),
            rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6), longOrNull(rs, 7), longOrNull(rs, 8),
            rs.getString(9), longOrNull(rs, 10), instant(rs.getTimestamp(11)), instant(rs.getTimestamp(12)),
            instant(rs.getTimestamp(13)));
    private static final RowMapper<KeyRow> KEY = (rs, i) -> new KeyRow(rs.getLong(1), rs.getLong(2), rs.getString(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7), instant(rs.getTimestamp(8)),
            instant(rs.getTimestamp(9)));
    private static final RowMapper<FileRow> FILE = (rs, i) -> new FileRow(rs.getLong(1), rs.getLong(2), rs.getLong(3),
            longOrNull(rs, 4), rs.getString(5), rs.getString(6), rs.getLong(7), instant(rs.getTimestamp(8)),
            rs.getBoolean(9));

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public ChatRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    // ---------------------------------------------------------------- accounts

    public Optional<Account> account(long userId) {
        return jdbc.query("SELECT id, display_name, avatar_url, role, status, created_at FROM users WHERE id = ?",
                ACCOUNT, userId).stream().findFirst();
    }

    /** Held identity tags of each user ({@link HeldTags}: the APPROVED rows), oldest grant first. */
    public Map<Long, List<Tag>> tagsOf(Collection<Long> userIds) {
        Map<Long, List<Tag>> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        named.query("SELECT tr.user_id, t.name, t.color FROM " + HeldTags.FROM
                        + " WHERE tr.user_id IN (:ids) AND t.is_active ORDER BY " + HeldTags.ORDER,
                Map.of("ids", userIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new Tag(rs.getString(2), rs.getString(3)));
                    }
                    return null;
                });
        return result;
    }

    /**
     * Locks the member's DAY row of {@code day} in {@code usage_counters} (made when missing) until the transaction
     * ends, as comments and Write Post do: one member's messages, uploads and new keys are then checked and counted one
     * after the other.
     */
    public void lockUserDay(long userId, LocalDate day) {
        UsageCounters.lockDay(jdbc, userId, day);
    }

    // ---------------------------------------------------------------- conversations

    public Optional<ConversationRow> conversation(long id) {
        return jdbc.query("SELECT id, user_low_id, user_high_id, started_by FROM chat_conversations WHERE id = ?",
                CONVERSATION, id).stream().findFirst();
    }

    /** The conversation row, locked until the transaction ends: actions on one conversation run one after another. */
    public Optional<ConversationRow> lockConversation(long id) {
        return jdbc.query("""
                SELECT id, user_low_id, user_high_id, started_by FROM chat_conversations WHERE id = ? FOR UPDATE""",
                CONVERSATION, id).stream().findFirst();
    }

    public Optional<ConversationRow> conversationOf(long userA, long userB) {
        return jdbc.query("""
                SELECT id, user_low_id, user_high_id, started_by FROM chat_conversations
                WHERE user_low_id = ? AND user_high_id = ?""",
                CONVERSATION, Math.min(userA, userB), Math.max(userA, userB)).stream().findFirst();
    }

    /** {@link #conversationOf}, locked until the transaction ends. */
    public Optional<ConversationRow> lockConversationOf(long userA, long userB) {
        return jdbc.query("""
                SELECT id, user_low_id, user_high_id, started_by FROM chat_conversations
                WHERE user_low_id = ? AND user_high_id = ? FOR UPDATE""",
                CONVERSATION, Math.min(userA, userB), Math.max(userA, userB)).stream().findFirst();
    }

    /**
     * A new conversation started by {@code starter}: the starter's side is ACCEPTED, the other member's side a
     * REQUEST (one row, both sides). Throws {@code DuplicateKeyException} when the two members' conversation was made
     * meanwhile.
     */
    public long insertConversation(long starter, long other, Instant now) {
        Timestamp at = Timestamp.from(now);
        long low = Math.min(starter, other);
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO chat_conversations (user_low_id, user_high_id, started_by, created_at,
                                                    low_state, high_state, low_updated_at, high_updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, low);
            ps.setLong(2, Math.max(starter, other));
            ps.setLong(3, starter);
            ps.setTimestamp(4, at);
            ps.setString(5, starter == low ? "ACCEPTED" : "REQUEST");
            ps.setString(6, starter == low ? "REQUEST" : "ACCEPTED");
            ps.setTimestamp(7, at);
            ps.setTimestamp(8, at);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    /** The member's side of the conversation; empty when they are not one of its two members. */
    public Optional<MemberRow> member(long conversationId, long userId) {
        return jdbc.query("SELECT me.state, me.last_read_id, me.cleared_id FROM "
                        + ChatSides.members("c.id = ? AND c.user_{s}_id = ?"),
                (rs, i) -> new MemberRow(rs.getString(1), rs.getLong(2), rs.getLong(3)),
                ChatSides.twice(conversationId, userId)).stream().findFirst();
    }

    public void setState(long conversationId, long userId, String state, Instant now) {
        ChatSides.update(jdbc, """
                UPDATE chat_conversations c SET c.{s}_state = ?, c.{s}_updated_at = ?
                WHERE c.id = ? AND c.user_{s}_id = ?""", state, Timestamp.from(now), conversationId, userId);
    }

    /** Read up to {@code upToId} (never past the newest message, never back). */
    public void markRead(long conversationId, long userId, long upToId) {
        ChatSides.update(jdbc, """
                UPDATE chat_conversations c SET c.{s}_last_read_id = GREATEST(c.{s}_last_read_id, LEAST(?,
                    (SELECT COALESCE(MAX(id), 0) FROM chat_messages WHERE conversation_id = ?)))
                WHERE c.id = ? AND c.user_{s}_id = ?""", upToId, conversationId, conversationId, userId);
    }

    /** "Xóa cuộc trò chuyện" for this member: every message so far is hidden from them and counted as read. */
    public void clear(long conversationId, long userId, Instant now) {
        ChatSides.update(jdbc, """
                UPDATE chat_conversations c
                JOIN (SELECT COALESCE(MAX(id), 0) AS newest FROM chat_messages WHERE conversation_id = ?) x
                SET c.{s}_cleared_id = x.newest, c.{s}_last_read_id = GREATEST(c.{s}_last_read_id, x.newest),
                    c.{s}_updated_at = ?
                WHERE c.id = ? AND c.user_{s}_id = ?""",
                conversationId, Timestamp.from(now), conversationId, userId);
    }

    // ---------------------------------------------------------------- messages

    /** A plain message ({@code content}) or an encrypted one ({@code envelope}). */
    public long insertMessage(long conversationId, long senderId, String content, Envelope envelope, Long replyToId,
                              Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO chat_messages (conversation_id, sender_id, content, ciphertext, iv, sender_key_id,
                                               recipient_key_id, franking_tag, reply_to_id, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, conversationId);
            ps.setLong(2, senderId);
            ps.setString(3, content);
            ps.setString(4, envelope == null ? null : envelope.ciphertext());
            ps.setString(5, envelope == null ? null : envelope.iv());
            ps.setObject(6, envelope == null ? null : envelope.senderKeyId(), Types.BIGINT);
            ps.setObject(7, envelope == null ? null : envelope.recipientKeyId(), Types.BIGINT);
            ps.setString(8, envelope == null ? null : envelope.frankingTag());
            ps.setObject(9, replyToId, Types.BIGINT);
            ps.setTimestamp(10, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public Optional<MessageRow> message(long id) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS + " FROM chat_messages m WHERE m.id = ?", MESSAGE, id)
                .stream().findFirst();
    }

    /** Is the message shown to a member whose messages up to {@code clearedId} are hidden? */
    public boolean shown(long messageId, long clearedId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages m WHERE m.id = ? AND m.id > ? AND " + SHOWN,
                Long.class, messageId, clearedId);
        return n != null && n > 0;
    }

    /** The newest {@code limit} shown messages before {@code beforeId} (null: the newest), oldest first. */
    public List<MessageRow> messagesBefore(long conversationId, long clearedId, Long beforeId, int limit) {
        List<MessageRow> rows = new ArrayList<>(jdbc.query("""
                SELECT %s FROM chat_messages m
                WHERE m.conversation_id = ? AND m.id > ? AND m.id < ? AND %s
                ORDER BY m.id DESC LIMIT ?""".formatted(MESSAGE_COLUMNS, SHOWN),
                MESSAGE, conversationId, clearedId, beforeId == null ? Long.MAX_VALUE : beforeId, limit));
        Collections.reverse(rows);
        return rows;
    }

    /** At most {@code limit} shown messages after {@code afterId}, oldest first. */
    public List<MessageRow> messagesAfter(long conversationId, long clearedId, long afterId, int limit) {
        return jdbc.query("""
                SELECT %s FROM chat_messages m
                WHERE m.conversation_id = ? AND m.id > ? AND %s
                ORDER BY m.id LIMIT ?""".formatted(MESSAGE_COLUMNS, SHOWN),
                MESSAGE, conversationId, Math.max(clearedId, afterId), limit);
    }

    /** At most {@code limit} shown messages edited, recalled or reacted to at or after {@code since}, id order. */
    public List<MessageRow> changedSince(long conversationId, long clearedId, Instant since, int limit) {
        return jdbc.query("""
                SELECT %s FROM chat_messages m
                WHERE m.conversation_id = ? AND m.changed_at >= ? AND m.id > ? AND %s
                ORDER BY m.id LIMIT ?""".formatted(MESSAGE_COLUMNS, SHOWN),
                MESSAGE, conversationId, Timestamp.from(since), clearedId, limit);
    }

    public List<MessageRow> messagesByIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return named.query("SELECT " + MESSAGE_COLUMNS + " FROM chat_messages m WHERE m.id IN (:ids)",
                Map.of("ids", ids), MESSAGE);
    }

    /** Every message {@code senderId} wrote in the conversation (shown, recalled or not). */
    public int countMessagesBy(long conversationId, long senderId) {
        return count("SELECT COUNT(*) FROM chat_messages WHERE conversation_id = ? AND sender_id = ?",
                conversationId, senderId);
    }

    /** Messages the user wrote at or after {@code since}, in any conversation. */
    public int countMessagesSince(long senderId, Instant since) {
        return count("SELECT COUNT(*) FROM chat_messages WHERE sender_id = ? AND created_at >= ?",
                senderId, Timestamp.from(since));
    }

    /** Conversations the user started in [from, to). */
    public int countStartedBetween(long userId, Instant from, Instant to) {
        return count("SELECT COUNT(*) FROM chat_conversations WHERE started_by = ? AND created_at >= ? AND created_at < ?",
                userId, Timestamp.from(from), Timestamp.from(to));
    }

    /**
     * The user's newest {@code limit} plain messages since {@code since} in other conversations than this one
     * (recalled ones too, so recalling does not get round the repeated-text rule).
     */
    public List<MessageRow> recentMessagesElsewhere(long senderId, Long conversationId, Instant since, int limit) {
        return jdbc.query("""
                SELECT %s FROM chat_messages m
                WHERE m.sender_id = ? AND m.conversation_id <> ? AND m.created_at >= ? AND m.content IS NOT NULL
                ORDER BY m.id DESC LIMIT ?""".formatted(MESSAGE_COLUMNS),
                MESSAGE, senderId, conversationId == null ? 0 : conversationId, Timestamp.from(since), limit);
    }

    /** Earlier versions of the message kept in its {@code edits} (0 for none, or for a missing message). */
    public int countEdits(long messageId) {
        return count("SELECT COALESCE(MAX(JSON_LENGTH(edits)), 0) FROM chat_messages WHERE id = ?", messageId);
    }

    /**
     * Keeps the message as it is now as an earlier version: appended to its {@code edits} (oldest first), with
     * {@code replacedAt} in UTC to the second ("2026-12-11T10:01:00Z", the form {@code ck_chat_message_edits} takes).
     */
    public void insertEdit(MessageRow message, Instant now) {
        jdbc.update("""
                UPDATE chat_messages SET edits = JSON_ARRAY_APPEND(COALESCE(edits, JSON_ARRAY()), '$',
                    JSON_OBJECT('content', ?, 'ciphertext', ?, 'iv', ?, 'frankingTag', ?, 'replacedAt', ?))
                WHERE id = ?""", message.content(), message.ciphertext(), message.iv(), message.frankingTag(),
                REPLACED_AT.format(now.truncatedTo(ChronoUnit.SECONDS)), message.id());
    }

    /** The new text (plain) or envelope (encrypted) of an edited message. */
    public void updateBody(long messageId, String content, Envelope envelope, Instant now) {
        jdbc.update("""
                UPDATE chat_messages SET content = ?, ciphertext = ?, iv = ?, sender_key_id = ?, recipient_key_id = ?,
                    franking_tag = ?, edited_at = ?, changed_at = ? WHERE id = ?""",
                content, envelope == null ? null : envelope.ciphertext(), envelope == null ? null : envelope.iv(),
                envelope == null ? null : envelope.senderKeyId(), envelope == null ? null : envelope.recipientKeyId(),
                envelope == null ? null : envelope.frankingTag(), Timestamp.from(now), changedAt(now), messageId);
    }

    public void recall(long messageId, Instant now) {
        jdbc.update("UPDATE chat_messages SET recalled_at = ?, changed_at = ? WHERE id = ? AND recalled_at IS NULL",
                Timestamp.from(now), changedAt(now), messageId);
    }

    /** The open page asks for messages changed since its last look ({@code changed_at}, milliseconds). */
    public void touch(long messageId, Instant now) {
        jdbc.update("UPDATE chat_messages SET changed_at = ? WHERE id = ?", changedAt(now), messageId);
    }

    /**
     * Recalled more than 30 days ago (before {@code before}): text, envelope and earlier versions are removed (and any
     * reaction still on it); the row stays as "Tin nhắn đã được thu hồi". Returns the messages emptied.
     */
    public int emptyRecalledBefore(Instant before) {
        return jdbc.update("""
                UPDATE chat_messages
                SET content = NULL, ciphertext = NULL, iv = NULL, franking_tag = NULL, edits = NULL, reactions = NULL
                WHERE recalled_at < ?
                  AND (content IS NOT NULL OR ciphertext IS NOT NULL OR iv IS NOT NULL OR franking_tag IS NOT NULL
                       OR edits IS NOT NULL OR reactions IS NOT NULL)""", Timestamp.from(before));
    }

    // ---------------------------------------------------------------- reactions

    /**
     * The member's reaction to the message: a new one replaces the one before (one key per member in
     * {@code reactions}). The time of a reaction is not kept; {@code now} stays for the callers.
     */
    public void setReaction(long messageId, long userId, String emoji, Instant now) {
        jdbc.update("""
                UPDATE chat_messages
                SET reactions = JSON_SET(COALESCE(reactions, JSON_OBJECT()), CONCAT('$."', ?, '"'), ?)
                WHERE id = ?""", userId, emoji, messageId);
    }

    /** Takes the member's reaction back: 1 when they had one, else 0. The last one leaves {@code reactions} NULL. */
    public int removeReaction(long messageId, long userId) {
        return jdbc.update("""
                UPDATE chat_messages
                SET reactions = IF(JSON_LENGTH(reactions) = 1, NULL, JSON_REMOVE(reactions, CONCAT('$."', ?, '"')))
                WHERE id = ? AND JSON_CONTAINS_PATH(reactions, 'one', CONCAT('$."', ?, '"'))""",
                userId, messageId, userId);
    }

    public void removeReactions(long messageId) {
        jdbc.update("UPDATE chat_messages SET reactions = NULL WHERE id = ?", messageId);
    }

    /** The reactions of the messages, by message (each list by user id; callers count them in their own order). */
    public Map<Long, List<ReactionRow>> reactionsOf(Collection<Long> messageIds) {
        Map<Long, List<ReactionRow>> result = new HashMap<>();
        if (messageIds.isEmpty()) {
            return result;
        }
        named.query("""
                SELECT m.id, CAST(j.user_id AS UNSIGNED) AS user_id,
                       JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', j.user_id, '"'))) AS emoji
                FROM chat_messages m
                JOIN JSON_TABLE(JSON_KEYS(m.reactions), '$[*]' COLUMNS (user_id VARCHAR(20) PATH '$')) j
                WHERE m.id IN (:ids)
                ORDER BY m.id, CAST(j.user_id AS UNSIGNED)""", Map.of("ids", messageIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new ReactionRow(rs.getLong(1), rs.getLong(2), rs.getString(3)));
                    }
                    return null;
                });
        return result;
    }

    // ---------------------------------------------------------------- files

    public long insertFile(long conversationId, long uploaderId, String kind, String storageKey, long size,
                           Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO chat_files (conversation_id, uploader_id, kind, storage_key, size_bytes, created_at)
                    VALUES (?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, conversationId);
            ps.setLong(2, uploaderId);
            ps.setString(3, kind);
            ps.setString(4, storageKey);
            ps.setLong(5, size);
            ps.setTimestamp(6, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public Optional<FileRow> file(long id) {
        return jdbc.query("SELECT " + FILE_COLUMNS + " FROM chat_files WHERE id = ?", FILE, id).stream().findFirst();
    }

    /** Files the uploader may still attach in this conversation (not sent, not deleted), locked, id order. */
    public List<FileRow> lockAttachableFiles(long conversationId, long uploaderId, Collection<Long> ids) {
        return named.query("""
                SELECT %s FROM chat_files
                WHERE id IN (:ids) AND conversation_id = :conversation AND uploader_id = :uploader
                  AND message_id IS NULL AND deleted_at IS NULL
                ORDER BY id FOR UPDATE""".formatted(FILE_COLUMNS),
                Map.of("ids", ids, "conversation", conversationId, "uploader", uploaderId), FILE);
    }

    public void attachFiles(long messageId, Collection<Long> ids) {
        named.update("UPDATE chat_files SET message_id = :message WHERE id IN (:ids)",
                Map.of("message", messageId, "ids", ids));
    }

    /** The not deleted files of the message. */
    public List<FileRow> filesOf(long messageId) {
        return jdbc.query("SELECT " + FILE_COLUMNS + " FROM chat_files WHERE message_id = ? AND deleted_at IS NULL"
                + " ORDER BY id", FILE, messageId);
    }

    /** Not deleted file ids of each message, id order. */
    public Map<Long, List<Long>> fileIdsOf(Collection<Long> messageIds) {
        Map<Long, List<Long>> result = new HashMap<>();
        if (messageIds.isEmpty()) {
            return result;
        }
        named.query("""
                SELECT message_id, id FROM chat_files WHERE message_id IN (:ids) AND deleted_at IS NULL ORDER BY id""",
                Map.of("ids", messageIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                    }
                    return null;
                });
        return result;
    }

    public void markFilesDeleted(Collection<Long> ids, Instant now) {
        if (ids.isEmpty()) {
            return;
        }
        named.update("UPDATE chat_files SET deleted_at = :now WHERE id IN (:ids) AND deleted_at IS NULL",
                Map.of("now", Timestamp.from(now), "ids", ids));
    }

    /** Files the user uploaded in [from, to), sent or not. */
    public int countFilesBetween(long uploaderId, Instant from, Instant to) {
        return count("SELECT COUNT(*) FROM chat_files WHERE uploader_id = ? AND created_at >= ? AND created_at < ?",
                uploaderId, Timestamp.from(from), Timestamp.from(to));
    }

    /** Files never attached to a message and uploaded before {@code before}, locked, oldest first. */
    public List<FileRow> lockUnattachedBefore(Instant before, int limit) {
        return jdbc.query("""
                SELECT %s FROM chat_files WHERE message_id IS NULL AND created_at < ?
                ORDER BY id LIMIT ? FOR UPDATE""".formatted(FILE_COLUMNS), FILE, Timestamp.from(before), limit);
    }

    public void deleteFiles(Collection<Long> ids) {
        if (!ids.isEmpty()) {
            named.update("DELETE FROM chat_files WHERE id IN (:ids)", Map.of("ids", ids));
        }
    }

    // ---------------------------------------------------------------- keys

    public Optional<KeyRow> currentKey(long userId) {
        return jdbc.query("SELECT " + KEY_COLUMNS + " FROM chat_keys WHERE user_id = ? AND revoked_at IS NULL"
                + " ORDER BY id DESC LIMIT 1", KEY, userId).stream().findFirst();
    }

    public Optional<KeyRow> key(long id) {
        return jdbc.query("SELECT " + KEY_COLUMNS + " FROM chat_keys WHERE id = ?", KEY, id).stream().findFirst();
    }

    /** Keys the user made in [from, to). */
    public int countKeysBetween(long userId, Instant from, Instant to) {
        return count("SELECT COUNT(*) FROM chat_keys WHERE user_id = ? AND created_at >= ? AND created_at < ?",
                userId, Timestamp.from(from), Timestamp.from(to));
    }

    public void revokeKeys(long userId, Instant now) {
        jdbc.update("UPDATE chat_keys SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), userId);
    }

    public long insertKey(long userId, String publicKey, String wrappedPrivateKey, String wrapSalt, String wrapIv,
                          int wrapIterations, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO chat_keys (user_id, public_key, wrapped_private_key, wrap_salt, wrap_iv, wrap_iterations,
                                           created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, publicKey);
            ps.setString(3, wrappedPrivateKey);
            ps.setString(4, wrapSalt);
            ps.setString(5, wrapIv);
            ps.setInt(6, wrapIterations);
            ps.setTimestamp(7, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    // ---------------------------------------------------------------- reports

    /** The id of this reporter's report of the message. */
    public Optional<Long> reportIdOf(long messageId, long reporterId) {
        return jdbc.query("""
                SELECT r.id FROM reports r JOIN report_cases c ON c.id = r.case_id
                WHERE c.target_type = 'MESSAGE' AND c.target_id = ? AND r.reporter_id = ?
                ORDER BY r.id DESC LIMIT 1""", (rs, i) -> rs.getLong(1), messageId, reporterId).stream().findFirst();
    }

    /**
     * Keeps the revealed text of an encrypted message on the report itself (one evidence per report). Both columns are
     * written together; deleting the message only empties {@code evidence_message_id} (ON DELETE SET NULL), and
     * readers then ignore the text. {@code now} is no longer stored: the report's own {@code created_at} dates it
     * (the parameter stays so callers and their tests are unchanged).
     */
    public void insertEvidence(long reportId, long messageId, String plaintext, Instant now) {
        jdbc.update("UPDATE reports SET evidence_message_id = ?, evidence_plaintext = ? WHERE id = ?",
                messageId, plaintext, reportId);
    }

    // ---------------------------------------------------------------- the list

    /** The user's sides in one state ({@code ?} user, state; arguments {@link ChatSides#twice}). */
    private static final String SIDES_IN_STATE = ChatSides.members("c.user_{s}_id = ? AND c.{s}_state = ?");

    /** The user's sides in the inbox and the requests ({@code ?} user; arguments {@link ChatSides#twice}). */
    private static final String OPEN_SIDES =
            ChatSides.members("c.user_{s}_id = ? AND c.{s}_state IN ('ACCEPTED', 'REQUEST')");

    /**
     * The user's conversations in {@code state} that still show a message to them, newest message first. A request of
     * a member whose account is locked shows no message, so it is not listed.
     */
    public List<ListRow> list(long userId, String state, int offset, int limit) {
        List<Object> args = new ArrayList<>(List.of(ChatSides.twice(userId, state)));
        args.add(limit);
        args.add(offset);
        return jdbc.query("""
                SELECT x.* FROM (
                    SELECT me.conversation_id AS id, me.state, p.id AS peer_id, p.display_name, p.avatar_url, p.role,
                           p.status,
                           (SELECT MAX(m.id) FROM chat_messages m
                            WHERE m.conversation_id = me.conversation_id AND m.id > me.cleared_id AND %1$s) AS last_id,
                           (SELECT COUNT(*) FROM chat_messages m
                            WHERE m.conversation_id = me.conversation_id AND m.sender_id <> me.user_id
                              AND m.id > GREATEST(me.last_read_id, me.cleared_id) AND %1$s) AS unread,
                           EXISTS (SELECT 1 FROM interactions b
                                   WHERE b.kind = 'BLOCK' AND b.user_id = me.user_id AND b.member_id = p.id)
                               AS blocked
                    FROM %2$s
                    JOIN users p ON p.id = me.peer_id
                ) x
                WHERE x.last_id IS NOT NULL
                ORDER BY x.last_id DESC
                LIMIT ? OFFSET ?""".formatted(SHOWN, SIDES_IN_STATE),
                (rs, i) -> new ListRow(rs.getLong("id"), rs.getString("state"), rs.getLong("peer_id"),
                        rs.getString("display_name"), rs.getString("avatar_url"), rs.getString("role"),
                        rs.getString("status"), rs.getLong("last_id"), rs.getInt("unread"), rs.getBoolean("blocked")),
                args.toArray());
    }

    /** [conversations with unread messages, requests waiting for an answer] of the user, inbox and requests. */
    public int[] counts(long userId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(x.unread > 0), 0), COALESCE(SUM(x.state = 'REQUEST'), 0) FROM (
                    SELECT me.state,
                           (SELECT MAX(m.id) FROM chat_messages m
                            WHERE m.conversation_id = me.conversation_id AND m.id > me.cleared_id AND %1$s) AS last_id,
                           (SELECT COUNT(*) FROM chat_messages m
                            WHERE m.conversation_id = me.conversation_id AND m.sender_id <> me.user_id
                              AND m.id > GREATEST(me.last_read_id, me.cleared_id) AND %1$s) AS unread
                    FROM %2$s
                ) x
                WHERE x.last_id IS NOT NULL""".formatted(SHOWN, OPEN_SIDES),
                (rs, i) -> new int[] {rs.getInt(1), rs.getInt(2)}, ChatSides.twice(userId));
    }

    /**
     * The newest shown, unread, not recalled message from the other member in the user's inbox and requests (the
     * header's "Tin nhắn mới từ …").
     */
    public Optional<LatestRow> latestUnread(long userId) {
        return jdbc.query("""
                SELECT m.conversation_id, m.id, su.display_name, me.state, m.created_at
                FROM %s
                JOIN chat_messages m ON m.conversation_id = me.conversation_id
                JOIN users su ON su.id = m.sender_id
                WHERE m.sender_id <> me.user_id
                  AND m.id > GREATEST(me.last_read_id, me.cleared_id) AND m.recalled_at IS NULL AND su.status = 'ACTIVE'
                ORDER BY m.id DESC LIMIT 1""".formatted(OPEN_SIDES),
                (rs, i) -> new LatestRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        instant(rs.getTimestamp(5))), ChatSides.twice(userId)).stream().findFirst();
    }

    // ---------------------------------------------------------------- blocks

    public boolean blocked(long blockerId, long blockedId) {
        return count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND member_id = ? AND kind = 'BLOCK'",
                blockerId, blockedId) > 0;
    }

    public void block(long blockerId, long blockedId, Instant now) {
        jdbc.update("INSERT IGNORE INTO interactions (user_id, member_id, kind, created_at) VALUES (?, ?, 'BLOCK', ?)",
                blockerId, blockedId, Timestamp.from(now));
    }

    public void unblock(long blockerId, long blockedId) {
        jdbc.update("DELETE FROM interactions WHERE user_id = ? AND member_id = ? AND kind = 'BLOCK'",
                blockerId, blockedId);
    }

    /** The members the user blocked, newest first. */
    public List<BlockRow> blocks(long blockerId) {
        return jdbc.query("""
                SELECT u.id, u.display_name, u.avatar_url, u.role, u.status, b.created_at
                FROM interactions b JOIN users u ON u.id = b.member_id
                WHERE b.user_id = ? AND b.kind = 'BLOCK' ORDER BY b.created_at DESC, u.id DESC""",
                (rs, i) -> new BlockRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), instant(rs.getTimestamp(6))), blockerId);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** {@code changed_at} has milliseconds; the instant is cut to them so MySQL does not round it up. */
    private static Timestamp changedAt(Instant now) {
        return Timestamp.from(now.truncatedTo(ChronoUnit.MILLIS));
    }

    private static Long longOrNull(ResultSet rs, int column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
