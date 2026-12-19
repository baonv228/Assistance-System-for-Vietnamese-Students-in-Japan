package com.sep490.vsa.feature.chat.notify;

import com.sep490.vsa.feature.chat.ChatSides;
import com.sep490.vsa.feature.chat.notify.NotifyDtos.Settings;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL for the new-message notifications: the member's choice ({@code users.chat_email_enabled} /
 * {@code chat_push_enabled}, both on by default), the spacing columns of each member's side of
 * {@code chat_conversations} ({@link ChatSides}) and the e-mail digest's selection. Reads the chat tables of
 * {@code feature/chat} and writes only the member's {@code {s}_notified_up_to_id}, {@code {s}_emailed_at} and
 * {@code {s}_pushed_at} there.
 */
@Repository
public class NotifyRepository {

    public record Account(long id, String email, String displayName, String role, String status) {

        /** An ACTIVE Member (role USER), the only kind of account that chats. */
        boolean member() {
            return "USER".equals(role) && "ACTIVE".equals(status);
        }
    }

    /**
     * One conversation of the digest: a member ({@code userId}) has unread messages from {@code peerName}, the newest
     * being {@code newestId}. {@code request}: the member has not accepted the conversation yet.
     */
    public record DigestRow(long userId, String email, String userName, long conversationId, boolean request,
                            String peerName, long newestId) {
    }

    private final JdbcTemplate jdbc;

    public NotifyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Account> account(long userId) {
        return jdbc.query("SELECT id, email, display_name, role, status FROM users WHERE id = ?",
                (rs, i) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)), userId).stream().findFirst();
    }

    public Settings settings(long userId) {
        return jdbc.query("SELECT chat_email_enabled, chat_push_enabled FROM users WHERE id = ?",
                        (rs, i) -> new Settings(rs.getBoolean(1), rs.getBoolean(2)), userId)
                .stream().findFirst().orElse(new Settings(true, true));
    }

    /**
     * Changes the given choices on the member's users row (null keeps the current one; both start on). Locks only
     * that row.
     */
    public void saveSettings(long userId, Boolean emailEnabled, Boolean pushEnabled, Instant now) {
        jdbc.update("""
                UPDATE users SET chat_email_enabled = COALESCE(?, chat_email_enabled),
                    chat_push_enabled = COALESCE(?, chat_push_enabled), updated_at = ?
                WHERE id = ?""", emailEnabled, pushEnabled, Timestamp.from(now), userId);
    }

    /**
     * Locks the member's users row (where the choices live) until the transaction ends, so one member's
     * subscriptions are saved and counted one after the other. The order of "Xóa tài khoản": the users row, then
     * push_subscriptions.
     */
    public void lockSettings(long userId) {
        jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, userId);
    }

    /**
     * Takes the member's push turn in the conversation: true (and {@code pushed_at} = now) when the last push about it
     * went out at or before {@code lastAllowed}. One statement, so two messages at the same moment push once; only the
     * member's side changes (the SET reads the row as it was, so the side that matched the WHERE is the one written).
     */
    public boolean claimPush(long conversationId, long userId, Instant now, Instant lastAllowed) {
        Timestamp at = Timestamp.from(now);
        Timestamp last = Timestamp.from(lastAllowed);
        return jdbc.update("""
                UPDATE chat_conversations
                SET low_pushed_at = IF(user_low_id = ?, ?, low_pushed_at),
                    high_pushed_at = IF(user_high_id = ?, ?, high_pushed_at)
                WHERE id = ?
                  AND ((user_low_id = ? AND (low_pushed_at IS NULL OR low_pushed_at <= ?))
                    OR (user_high_id = ? AND (high_pushed_at IS NULL OR high_pushed_at <= ?)))""",
                userId, at, userId, at, conversationId, userId, last, userId, last) > 0;
    }

    /**
     * The conversations to announce by e-mail, grouped by member (by user id, then newest message first): the member is
     * an ACTIVE Member with e-mail on; the conversation is in their inbox or requests and was not e-mailed after
     * {@code emailedBefore}; it holds a message from the other member that is shown to them (its writer's account
     * ACTIVE, as {@code ChatRepository.SHOWN}), not recalled, newer than what they read, cleared and were already told
     * about, and at least one such message was written at or before {@code writtenBefore}. A member the member blocked
     * is left out. Never reads the messages' text.
     */
    public List<DigestRow> digestRows(Instant writtenBefore, Instant emailedBefore, int limit) {
        return jdbc.query("""
                SELECT me.user_id, u.email, u.display_name, me.conversation_id, me.state, p.display_name,
                       MAX(m.id) AS newest_id
                FROM %s
                JOIN users u ON u.id = me.user_id
                JOIN users p ON p.id = me.peer_id
                JOIN chat_messages m ON m.conversation_id = me.conversation_id AND m.sender_id = me.peer_id
                WHERE u.role = 'USER' AND u.status = 'ACTIVE'
                  AND u.chat_email_enabled
                  AND me.state IN ('ACCEPTED', 'REQUEST')
                  AND (me.emailed_at IS NULL OR me.emailed_at <= ?)
                  AND p.status = 'ACTIVE'
                  AND m.id > GREATEST(me.last_read_id, me.cleared_id, me.notified_up_to_id)
                  AND m.recalled_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM interactions b
                                  WHERE b.kind = 'BLOCK' AND b.user_id = me.user_id AND b.member_id = p.id)
                GROUP BY me.user_id, u.email, u.display_name, me.conversation_id, me.state, p.display_name
                HAVING MIN(m.created_at) <= ?
                ORDER BY me.user_id, newest_id DESC
                LIMIT ?""".formatted(ChatSides.ALL),
                (rs, i) -> new DigestRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        "REQUEST".equals(rs.getString(5)), rs.getString(6), rs.getLong(7)),
                Timestamp.from(emailedBefore), Timestamp.from(writtenBefore), limit);
    }

    /** The member was told about the conversation's messages up to {@code upToId} now. */
    public void markEmailed(long conversationId, long userId, long upToId, Instant now) {
        ChatSides.update(jdbc, """
                UPDATE chat_conversations c
                SET c.{s}_notified_up_to_id = GREATEST(c.{s}_notified_up_to_id, ?), c.{s}_emailed_at = ?
                WHERE c.id = ? AND c.user_{s}_id = ?""", upToId, Timestamp.from(now), conversationId, userId);
    }
}
