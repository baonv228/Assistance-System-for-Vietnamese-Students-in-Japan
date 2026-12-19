package com.sep490.vsa.feature.assistant.moderation;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Plain SQL of the Moderators' knowledge pages: kb_documents (MANUAL rows are written here, GUIDE / FAQ mirrors only
 * read; {@code KnowledgeRepository} of the knowledge package keeps those and every passage) and the assistant's
 * answers that found nothing or were disliked (assistant_messages, read without who asked).
 */
@Repository
public class ModeratorKnowledgeRepository {

    /**
     * The gaps: answers to a typed question, never the reading of a letter nor a question asked after one in the same
     * conversation (such a question and its answer may quote the letter: what the Member received stays theirs).
     */
    private static final String GAP_BASE = " FROM assistant_messages a WHERE a.role = 'ASSISTANT' AND a.kind = 'TEXT'"
            + " AND NOT EXISTS (SELECT 1 FROM assistant_messages d WHERE d.conversation_id = a.conversation_id"
            + " AND d.role = 'ASSISTANT' AND d.kind = 'DOCUMENT' AND d.answer_type = 'ANSWERED' AND d.id < a.id)";
    /** Found nothing. */
    static final String NOT_FOUND = "a.answer_type = 'NOT_FOUND'";
    /** A Member pressed 👎 on an answer the assistant gave (not on "Trợ lý đang bận" or an error). */
    static final String DISLIKED = "(a.feedback = -1 AND COALESCE(a.answer_type, '') NOT IN ('BUSY', 'ERROR'))";

    private final JdbcTemplate jdbc;

    public ModeratorKnowledgeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- kb_documents

    /** A kb_documents row without its body (with the body's length for MANUAL). */
    public record Doc(long id, String sourceType, Long sourceId, String title, String sourceUrl, String status,
                      Integer bodyLength, String contentHash, String updatedBy, Instant createdAt, Instant updatedAt,
                      int chunks) {
    }

    /** Documents and passages per source type and status. */
    public record TypeRow(String sourceType, int documents, int active, int chunks) {
    }

    private static final String DOC_COLUMNS = """
            SELECT d.id, d.source_type, d.source_id, d.title, d.source_url, d.status, CHAR_LENGTH(d.body) AS body_length,
                   d.content_hash, u.display_name AS updated_by_name, d.created_at, d.updated_at,
                   (SELECT COUNT(*) FROM kb_chunks c WHERE c.document_id = d.id) AS chunks
            FROM kb_documents d
            LEFT JOIN users u ON u.id = COALESCE(d.updated_by, d.created_by)
            """;

    private static final RowMapper<Doc> DOC_MAPPER = ModeratorKnowledgeRepository::doc;

    private static Doc doc(ResultSet rs, int n) throws SQLException {
        return new Doc(rs.getLong("id"), rs.getString("source_type"), rs.getObject("source_id", Long.class),
                rs.getString("title"), rs.getString("source_url"), rs.getString("status"),
                rs.getObject("body_length", Integer.class), rs.getString("content_hash"),
                rs.getString("updated_by_name"), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")), rs.getInt("chunks"));
    }

    public List<TypeRow> typeCounts() {
        return jdbc.query("""
                SELECT d.source_type, COUNT(DISTINCT d.id), COUNT(DISTINCT CASE WHEN d.status = 'ACTIVE' THEN d.id END),
                       COUNT(c.id)
                FROM kb_documents d LEFT JOIN kb_chunks c ON c.document_id = d.id
                GROUP BY d.source_type
                """, (rs, n) -> new TypeRow(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
    }

    /**
     * One page of documents, last changed first.
     *
     * @param type   GUIDE / FAQ / MANUAL, or null for every type
     * @param status ACTIVE / HIDDEN, or null for both
     * @param like   a LIKE pattern over the title and a MANUAL body (accents and case ignored by the collation), or
     *               null
     */
    public List<Doc> page(String type, String status, String like, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String where = filters(type, status, like, args);
        args.add(limit);
        args.add(offset);
        return jdbc.query(DOC_COLUMNS + where + " ORDER BY d.updated_at DESC, d.id DESC LIMIT ? OFFSET ?", DOC_MAPPER,
                args.toArray());
    }

    public long count(String type, String status, String like) {
        List<Object> args = new ArrayList<>();
        String where = filters(type, status, like, args);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents d" + where, Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    private static String filters(String type, String status, String like, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (type != null) {
            where.append(" AND d.source_type = ?");
            args.add(type);
        }
        if (status != null) {
            where.append(" AND d.status = ?");
            args.add(status);
        }
        if (like != null) {
            where.append(" AND (d.title LIKE ? OR d.body LIKE ?)");
            args.add(like);
            args.add(like);
        }
        return where.toString();
    }

    public Optional<Doc> find(long id) {
        return jdbc.query(DOC_COLUMNS + " WHERE d.id = ?", DOC_MAPPER, id).stream().findFirst();
    }

    /** The row locked for a change (READ COMMITTED); empty when it is gone. */
    public Optional<Doc> lock(long id) {
        return jdbc.query(DOC_COLUMNS + " WHERE d.id = ? FOR UPDATE OF d", DOC_MAPPER, id).stream().findFirst();
    }

    /** The body of a MANUAL document (null for a mirror). */
    public String body(long id) {
        return jdbc.query("SELECT body FROM kb_documents WHERE id = ?", (rs, n) -> rs.getString(1), id)
                .stream().findFirst().orElse(null);
    }

    /** A new MANUAL document, ACTIVE; its passages are cut by the next synchronisation. */
    public long insertManual(String title, String sourceUrl, String body, String contentHash, long moderatorId,
                             Instant now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        Timestamp at = Timestamp.from(now);
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO kb_documents (source_type, source_id, title, link, source_url, body, status, content_hash,
                                              created_by, updated_by, created_at, updated_at)
                    VALUES ('MANUAL', NULL, ?, NULL, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, sourceUrl);
            ps.setString(3, body);
            ps.setString(4, contentHash);
            ps.setLong(5, moderatorId);
            ps.setLong(6, moderatorId);
            ps.setTimestamp(7, at);
            ps.setTimestamp(8, at);
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    public void updateManual(long id, String title, String sourceUrl, String body, String contentHash,
                             long moderatorId, Instant now) {
        jdbc.update("""
                UPDATE kb_documents SET title = ?, source_url = ?, body = ?, content_hash = ?, updated_by = ?, updated_at = ?
                WHERE id = ? AND source_type = 'MANUAL'
                """, title, sourceUrl, body, contentHash, moderatorId, Timestamp.from(now), id);
    }

    public void setStatus(long id, String status, long moderatorId, Instant now) {
        jdbc.update("""
                UPDATE kb_documents SET status = ?, updated_by = ?, updated_at = ?
                WHERE id = ? AND source_type = 'MANUAL'
                """, status, moderatorId, Timestamp.from(now), id);
    }

    /** Deletes a MANUAL document; its passages go with it (cascade). */
    public int deleteManual(long id) {
        return jdbc.update("DELETE FROM kb_documents WHERE id = ? AND source_type = 'MANUAL'", id);
    }

    /** A passage row (the text as stored). */
    public record ChunkRow(long id, int chunkNo, String heading, String content) {
    }

    public List<ChunkRow> chunks(long documentId) {
        return jdbc.query("""
                SELECT id, chunk_no, heading, content FROM kb_chunks WHERE document_id = ? ORDER BY chunk_no, id
                """, (rs, n) -> new ChunkRow(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4)),
                documentId);
    }

    // ---------------------------------------------------------------- gaps (assistant_messages)

    /** An answer row of a gap with its question's text; never who asked. */
    public record GapRow(long id, String question, String answerType, Integer feedback, String content,
                         String citations, Instant createdAt, Instant reviewedAt) {
    }

    /**
     * @param kindSql  {@link #NOT_FOUND}, {@link #DISLIKED} or both joined with OR
     * @param reviewed true: handled ones only; false: not handled yet; null: both
     */
    public List<GapRow> gaps(String kindSql, Boolean reviewed, Instant since, int limit, int offset) {
        return jdbc.query("""
                SELECT a.id, (SELECT q.content FROM assistant_messages q WHERE q.id = a.question_id) AS question,
                       a.answer_type, a.feedback, a.content, a.citations, a.created_at, a.reviewed_at
                """ + GAP_BASE + gapFilters(kindSql, reviewed)
                        + " ORDER BY a.created_at DESC, a.id DESC LIMIT ? OFFSET ?",
                (rs, n) -> new GapRow(rs.getLong("id"), rs.getString("question"), rs.getString("answer_type"),
                        rs.getObject("feedback", Integer.class), rs.getString("content"), rs.getString("citations"),
                        instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("reviewed_at"))),
                Timestamp.from(since), limit, offset);
    }

    public long countGaps(String kindSql, Boolean reviewed, Instant since) {
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + GAP_BASE + gapFilters(kindSql, reviewed), Long.class,
                Timestamp.from(since));
        return total == null ? 0 : total;
    }

    /** Not handled yet since {@code since}: [either kind, found nothing, disliked]. */
    public long[] waitingGaps(Instant since) {
        return jdbc.queryForObject("SELECT COUNT(*), COALESCE(SUM(" + NOT_FOUND + "), 0), COALESCE(SUM(" + DISLIKED
                        + "), 0)" + GAP_BASE + " AND a.created_at >= ? AND a.reviewed_at IS NULL AND (" + NOT_FOUND
                        + " OR " + DISLIKED + ")",
                (rs, n) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)}, Timestamp.from(since));
    }

    private static String gapFilters(String kindSql, Boolean reviewed) {
        String where = " AND a.created_at >= ? AND (" + kindSql + ")";
        if (reviewed != null) {
            where += reviewed ? " AND a.reviewed_at IS NOT NULL" : " AND a.reviewed_at IS NULL";
        }
        return where;
    }

    /** The gap's answer row locked for "Đánh dấu đã xử lý"; empty when it is not a gap (or gone). */
    public Optional<Instant[]> lockGap(long messageId) {
        return jdbc.query("SELECT a.reviewed_at" + GAP_BASE + " AND a.id = ? AND (" + NOT_FOUND + " OR " + DISLIKED
                        + ") FOR UPDATE",
                (rs, n) -> new Instant[]{instant(rs.getTimestamp(1))}, messageId).stream().findFirst();
    }

    public void setReviewed(long messageId, Instant at, Long moderatorId) {
        jdbc.update("UPDATE assistant_messages SET reviewed_at = ?, reviewed_by = ? WHERE id = ?",
                at == null ? null : Timestamp.from(at), moderatorId, messageId);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
