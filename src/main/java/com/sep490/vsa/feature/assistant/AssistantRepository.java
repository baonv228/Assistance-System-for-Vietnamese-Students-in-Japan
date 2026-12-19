package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.assistant.AssistantDtos.ConversationSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Plain SQL over {@code assistant_conversations}, {@code assistant_messages} (V30) and the assistant's daily counters
 * in {@code usage_counters} (ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS; {@link UsageCounters}). Writes run inside
 * {@link AssistantService}'s READ COMMITTED transactions, after the Member's users row is locked: users → the
 * assistant's counter rows → conversation row, the order of "Xóa tài khoản". Never the member's shared DAY row: a
 * post holds it and then needs the users row, so waiting for it here, with the users row locked, would deadlock.
 */
@Repository
class AssistantRepository {

    record Usage(int questions, int documents) {
        static final Usage NONE = new Usage(0, 0);
    }

    record ConversationRow(long id, long userId, String title) {
    }

    record MessageRow(long id, String role, String kind, Long questionId, String content, String answerType,
                      boolean emergency, String citations, Integer feedback, Instant createdAt) {
    }

    record NewMessage(long conversationId, String role, String kind, Long questionId, String content,
                      String answerType, boolean emergency, String citations, String retrieval, String model,
                      Integer latencyMs, Instant createdAt) {
    }

    record MessageOwner(long id, long userId, String role, String kind) {
    }

    private final JdbcTemplate jdbc;

    AssistantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- daily counters (usage_counters)

    Usage usage(long userId, LocalDate day) {
        return usage(UsageCounters.read(jdbc, userId, day, UsageCounters.ASSISTANT_DOCUMENTS,
                UsageCounters.ASSISTANT_QUESTIONS));
    }

    /** The day's two counters, made at 0 when missing, locked until the transaction ends (never the DAY row). */
    Usage lockUsage(long userId, LocalDate day) {
        return usage(UsageCounters.lockOwnCounters(jdbc, userId, day, UsageCounters.ASSISTANT_DOCUMENTS,
                UsageCounters.ASSISTANT_QUESTIONS));
    }

    /** Changes the day's questions counter made by {@link #lockUsage}; never below 0, never makes a row. */
    void addQuestions(long userId, LocalDate day, int delta) {
        UsageCounters.adjust(jdbc, userId, day, UsageCounters.ASSISTANT_QUESTIONS, delta);
    }

    /** Changes the day's letters counter made by {@link #lockUsage}; never below 0, never makes a row. */
    void addDocuments(long userId, LocalDate day, int delta) {
        UsageCounters.adjust(jdbc, userId, day, UsageCounters.ASSISTANT_DOCUMENTS, delta);
    }

    private static Usage usage(Map<String, Integer> counters) {
        return new Usage(counters.get(UsageCounters.ASSISTANT_QUESTIONS),
                counters.get(UsageCounters.ASSISTANT_DOCUMENTS));
    }

    // ---------------------------------------------------------------- conversations

    Optional<ConversationRow> conversation(long id) {
        return jdbc.query("SELECT id, user_id, title FROM assistant_conversations WHERE id = ?",
                (rs, i) -> new ConversationRow(rs.getLong(1), rs.getLong(2), rs.getString(3)), id).stream().findFirst();
    }

    Optional<ConversationRow> lockConversation(long id) {
        return jdbc.query("SELECT id, user_id, title FROM assistant_conversations WHERE id = ? FOR UPDATE",
                (rs, i) -> new ConversationRow(rs.getLong(1), rs.getLong(2), rs.getString(3)), id).stream().findFirst();
    }

    long createConversation(long userId, String title, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO assistant_conversations (user_id, title, created_at, updated_at)
                    VALUES (?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setString(2, title);
            statement.setTimestamp(3, Timestamp.from(now));
            statement.setTimestamp(4, Timestamp.from(now));
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    void touchConversation(long id, Instant now) {
        jdbc.update("UPDATE assistant_conversations SET updated_at = ? WHERE id = ?", Timestamp.from(now), id);
    }

    boolean deleteConversation(long id, long userId) {
        return jdbc.update("DELETE FROM assistant_conversations WHERE id = ? AND user_id = ?", id, userId) > 0;
    }

    /** Newest first; {@code limit} rows from {@code offset}. */
    List<ConversationSummary> conversations(long userId, int offset, int limit) {
        return jdbc.query("""
                        SELECT id, title, updated_at FROM assistant_conversations WHERE user_id = ?
                        ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?""",
                (rs, i) -> new ConversationSummary(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant()),
                userId, limit, offset);
    }

    int messageCount(long conversationId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages WHERE conversation_id = ?",
                Integer.class, conversationId);
        return count == null ? 0 : count;
    }

    // ---------------------------------------------------------------- messages

    private static final String MESSAGE_COLUMNS = """
            id, role, kind, question_id, content, answer_type, emergency, citations, feedback, created_at""";

    private static MessageRow message(java.sql.ResultSet rs) throws java.sql.SQLException {
        long questionId = rs.getLong("question_id");
        Long question = rs.wasNull() ? null : questionId;
        int feedbackValue = rs.getInt("feedback");
        Integer feedback = rs.wasNull() ? null : feedbackValue;
        return new MessageRow(rs.getLong("id"), rs.getString("role"), rs.getString("kind"), question,
                rs.getString("content"), rs.getString("answer_type"), rs.getBoolean("emergency"),
                rs.getString("citations"), feedback, rs.getTimestamp("created_at").toInstant());
    }

    /** Every message of a conversation, oldest first. */
    List<MessageRow> messages(long conversationId) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS + " FROM assistant_messages WHERE conversation_id = ? ORDER BY id",
                (rs, i) -> message(rs), conversationId);
    }

    /** The newest {@code limit} messages of a conversation, newest first. */
    List<MessageRow> latestMessages(long conversationId, int limit) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS
                        + " FROM assistant_messages WHERE conversation_id = ? ORDER BY id DESC LIMIT ?",
                (rs, i) -> message(rs), conversationId, limit);
    }

    /** The latest reading of a letter in the conversation (an ANSWERED DOCUMENT answer), however far back. */
    Optional<MessageRow> latestReading(long conversationId) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS + " FROM assistant_messages WHERE conversation_id = ?"
                        + " AND role = 'ASSISTANT' AND kind = 'DOCUMENT' AND answer_type = 'ANSWERED'"
                        + " ORDER BY id DESC LIMIT 1",
                (rs, i) -> message(rs), conversationId).stream().findFirst();
    }

    long insertMessage(NewMessage row) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO assistant_messages (conversation_id, role, kind, question_id, content, answer_type,
                        emergency, citations, retrieval, model, latency_ms, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, row.conversationId());
            statement.setString(2, row.role());
            statement.setString(3, row.kind());
            statement.setObject(4, row.questionId());
            statement.setString(5, row.content());
            statement.setString(6, row.answerType());
            statement.setBoolean(7, row.emergency());
            statement.setString(8, row.citations());
            statement.setString(9, row.retrieval());
            statement.setString(10, row.model());
            statement.setObject(11, row.latencyMs());
            statement.setTimestamp(12, Timestamp.from(row.createdAt()));
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    /** The message with the id of the Member owning its conversation. */
    Optional<MessageOwner> messageOwner(long messageId) {
        return jdbc.query("""
                        SELECT m.id, c.user_id, m.role, m.kind FROM assistant_messages m
                        JOIN assistant_conversations c ON c.id = m.conversation_id WHERE m.id = ?""",
                (rs, i) -> new MessageOwner(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)),
                messageId)
                .stream().findFirst();
    }

    void setFeedback(long messageId, Integer value, Instant now) {
        jdbc.update("UPDATE assistant_messages SET feedback = ?, feedback_at = ? WHERE id = ?",
                value, value == null ? null : Timestamp.from(now), messageId);
    }

    // ---------------------------------------------------------------- clean-up

    /** Deletes up to {@code batch} conversations not updated since {@code before} (messages go by cascade). */
    int deleteConversationsBefore(Instant before, int batch) {
        return jdbc.update("DELETE FROM assistant_conversations WHERE updated_at < ? ORDER BY updated_at LIMIT ?",
                Timestamp.from(before), batch);
    }

    /** The assistant's daily counters older than {@code before}, of every member (never DAY, POSTS, PINS, VIDEOS). */
    int deleteUsageBefore(LocalDate before) {
        return UsageCounters.deleteBefore(jdbc, before, UsageCounters.ASSISTANT_DOCUMENTS,
                UsageCounters.ASSISTANT_QUESTIONS);
    }
}
