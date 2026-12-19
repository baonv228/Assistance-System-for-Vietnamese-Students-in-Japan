package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.AssistantDtos.ConversationSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL over {@code assistant_conversations}, {@code assistant_messages} and {@code assistant_daily_usage} (V28).
 * Writes run inside {@link AssistantService}'s READ COMMITTED transactions, after the Member's users row is locked:
 * users → usage row → conversation row, the order of "Xóa tài khoản".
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

    // ---------------------------------------------------------------- daily usage

    Usage usage(long userId, LocalDate day) {
        return jdbc.query("SELECT questions, documents FROM assistant_daily_usage WHERE user_id = ? AND usage_date = ?",
                        (rs, i) -> new Usage(rs.getInt(1), rs.getInt(2)), userId, Date.valueOf(day))
                .stream().findFirst().orElse(Usage.NONE);
    }

    /** The day's row, made when missing, locked until the transaction ends. */
    Usage lockUsage(long userId, LocalDate day) {
        jdbc.update("""
                INSERT INTO assistant_daily_usage (user_id, usage_date) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE user_id = user_id""", userId, Date.valueOf(day));
        return jdbc.queryForObject("""
                        SELECT questions, documents FROM assistant_daily_usage
                        WHERE user_id = ? AND usage_date = ? FOR UPDATE""",
                (rs, i) -> new Usage(rs.getInt(1), rs.getInt(2)), userId, Date.valueOf(day));
    }

    void addQuestions(long userId, LocalDate day, int delta) {
        jdbc.update("""
                UPDATE assistant_daily_usage SET questions = GREATEST(questions + ?, 0)
                WHERE user_id = ? AND usage_date = ?""", delta, userId, Date.valueOf(day));
    }

    /** Changes the day's letters counter made by {@link #lockUsage}; never below 0, never makes a row. */
    void addDocuments(long userId, LocalDate day, int delta) {
        jdbc.update("""
                UPDATE assistant_daily_usage SET documents = GREATEST(documents + ?, 0)
                WHERE user_id = ? AND usage_date = ?""", delta, userId, Date.valueOf(day));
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

    int deleteUsageBefore(LocalDate before) {
        return jdbc.update("DELETE FROM assistant_daily_usage WHERE usage_date < ?", Date.valueOf(before));
    }
}
