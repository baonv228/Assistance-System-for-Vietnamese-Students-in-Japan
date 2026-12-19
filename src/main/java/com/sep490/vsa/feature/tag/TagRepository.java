package com.sep490.vsa.feature.tag;

import com.sep490.vsa.feature.tag.TagDtos.PendingRequest;
import com.sep490.vsa.feature.tag.TagDtos.ProofType;
import com.sep490.vsa.feature.tag.TagDtos.RequestRow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Plain SQL of the identity tags: tag_types (with their proof types, the JSON list {@code proof_types}) and
 * tag_requests (the requests and the held tags: a held tag is the APPROVED row, see {@link HeldTags}).
 */
@Repository
public class TagRepository {

    private final JdbcTemplate jdbc;

    public TagRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record TagType(long id, String name, String description, String color, boolean selfieOnly) {
    }

    public List<TagType> activeTags() {
        return jdbc.query("""
                SELECT id, name, description, color, selfie_only FROM tag_types WHERE is_active ORDER BY id""",
                (rs, i) -> new TagType(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5)));
    }

    public Optional<TagType> activeTag(long id) {
        return activeTags().stream().filter(t -> t.id() == id).findFirst();
    }

    /**
     * Proof types of every tag, keyed by tag id, in the order of the tag's {@code proof_types} list (V38 wrote it in
     * the order they were added). The string column names its character set: a JSON_TABLE column without one takes
     * the connection's, and a latin1 connection would read every Vietnamese name as NULL.
     */
    public Map<Long, List<ProofType>> proofTypes() {
        Map<Long, List<ProofType>> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.id, p.proof_id, p.name FROM tag_types t,
                  JSON_TABLE(t.proof_types, '$[*]' COLUMNS (ord FOR ORDINALITY, proof_id BIGINT PATH '$.id',
                             name VARCHAR(120) CHARACTER SET utf8mb4 PATH '$.name')) p
                ORDER BY t.id, p.ord""", rs -> {
            out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new ProofType(rs.getLong(2), rs.getString(3)));
        });
        return out;
    }

    /** Tags the user holds now (the APPROVED rows, {@link HeldTags}). */
    public Set<Long> ownedTagIds(long userId) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT tag_type_id FROM tag_requests WHERE user_id = ? AND status = 'APPROVED'", Long.class, userId));
    }

    public Optional<PendingRequest> pendingOf(long userId) {
        return jdbc.query("""
                SELECT t.name, r.submitted_at, r.expires_at FROM tag_requests r JOIN tag_types t ON t.id = r.tag_type_id
                WHERE r.user_id = ? AND r.status = 'PENDING' ORDER BY r.id DESC LIMIT 1""",
                (rs, i) -> new PendingRequest(rs.getString(1), rs.getTimestamp(2).toInstant(),
                        rs.getTimestamp(3).toInstant()), userId).stream().findFirst();
    }

    /**
     * One request at a time per user: the users row is locked while the request is checked and saved. A Moderator's
     * decision and the expiry job lock it too, before the request row (TagService).
     */
    public String lockUser(long userId) {
        return jdbc.query("SELECT status FROM users WHERE id = ? FOR UPDATE", (rs, i) -> rs.getString(1), userId)
                .stream().findFirst().orElse(null);
    }

    public String role(long userId) {
        return jdbc.query("SELECT role FROM users WHERE id = ?", (rs, i) -> rs.getString(1), userId)
                .stream().findFirst().orElse(null);
    }

    public long insertRequest(long userId, long tagId, long proofTypeId, long mediaId, Instant now, Instant expires) {
        jdbc.update("""
                INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, submitted_at,
                                          expires_at)
                VALUES (?, ?, ?, ?, 'PENDING', ?, ?)""",
                userId, tagId, proofTypeId, mediaId, Timestamp.from(now), Timestamp.from(expires));
        return jdbc.queryForObject("SELECT MAX(id) FROM tag_requests WHERE user_id = ?", Long.class, userId);
    }

    // ---------------------------------------------------------------- Moderator

    /**
     * The proof type's name is read from the tag's JSON list by a scalar subquery, not a join: a request never drops
     * out of the queue or repeats when the list lacks or repeats its id (nothing in the database checks that any
     * more), and {@code request(id, true)} keeps a plain {@code FOR UPDATE} (over a joined JSON_TABLE MySQL refuses
     * it, error 3569). The 6th column stays the proof name.
     */
    private static final String ROW_COLUMNS = """
            r.id, r.user_id, u.display_name, t.name, t.color,
            (SELECT p.name FROM JSON_TABLE(t.proof_types, '$[*]' COLUMNS (proof_id BIGINT PATH '$.id',
                    name VARCHAR(120) CHARACTER SET utf8mb4 PATH '$.name')) p
             WHERE p.proof_id = r.proof_type_id LIMIT 1),
            r.submitted_at, r.expires_at, t.selfie_only, r.proof_media_id, r.status
            """;
    private static final String ROW_FROM = """
            FROM tag_requests r JOIN users u ON u.id = r.user_id JOIN tag_types t ON t.id = r.tag_type_id
            """;

    /** Waiting requests, oldest first, filtered by tag and by the user's name (accents ignored). */
    public List<RequestRow> pending(Long tagId, String name, int offset, int size, Instant now) {
        List<Object> args = new ArrayList<>();
        String where = pendingWhere(tagId, name, args);
        args.add(size);
        args.add(offset);
        return jdbc.query("SELECT " + ROW_COLUMNS + ROW_FROM + where + " ORDER BY r.submitted_at, r.id LIMIT ? OFFSET ?",
                (rs, i) -> new RequestRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant(),
                        daysLeft(rs.getTimestamp(8).toInstant(), now)), args.toArray());
    }

    public long countPending(Long tagId, String name) {
        List<Object> args = new ArrayList<>();
        Long n = jdbc.queryForObject("SELECT COUNT(*) " + ROW_FROM + pendingWhere(tagId, name, args), Long.class,
                args.toArray());
        return n == null ? 0 : n;
    }

    private static String pendingWhere(Long tagId, String name, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE r.status = 'PENDING' AND u.status = 'ACTIVE'");
        if (tagId != null) {
            where.append(" AND r.tag_type_id = ?");
            args.add(tagId);
        }
        if (name != null && !name.isBlank()) {
            where.append(" AND u.display_name LIKE ?");
            args.add("%" + name.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        return where.toString();
    }

    public record RequestState(long id, long userId, String userName, String tagName, String tagColor,
                               String proofType, Instant submittedAt, Instant expiresAt, boolean selfieOnly,
                               Long mediaId, String status, long tagId) {
    }

    /**
     * @param lock {@code FOR UPDATE}: two Moderators handling the same request wait for each other (locks the request,
     *             the member and the tag type rows, as before). Callers lock the member's users row first
     *             ({@link #lockUser}), the order of "Xóa tài khoản"
     */
    public Optional<RequestState> request(long id, boolean lock) {
        return jdbc.query("SELECT " + ROW_COLUMNS + ", r.tag_type_id " + ROW_FROM + " WHERE r.id = ?"
                        + (lock ? " FOR UPDATE" : ""),
                (rs, i) -> new RequestState(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant(),
                        rs.getTimestamp(8).toInstant(), rs.getBoolean(9), (Long) rs.getObject(10, Long.class),
                        rs.getString(11), rs.getLong(12)), id).stream().findFirst();
    }

    /** Closes a waiting request as REJECTED or EXPIRED. */
    public boolean close(long id, String status, String reason, Long moderatorId, Instant now) {
        return jdbc.update("""
                UPDATE tag_requests SET status = ?, reject_reason = ?, reviewed_by = ?, reviewed_at = ?
                WHERE id = ? AND status = 'PENDING'""", status, reason, moderatorId, Timestamp.from(now), id) > 0;
    }

    /**
     * Grants the tag: the waiting request becomes the held tag (APPROVED, {@code granted_by}). Its {@code reviewed_at}
     * is the grant time, which orders a member's tags ({@link HeldTags#ORDER}).
     */
    public boolean approve(long id, long moderatorId, Instant now) {
        return jdbc.update("""
                UPDATE tag_requests SET status = 'APPROVED', reject_reason = NULL, reviewed_by = ?, reviewed_at = ?,
                                        granted_by = ?
                WHERE id = ? AND status = 'PENDING'""", moderatorId, Timestamp.from(now), moderatorId, id) > 0;
    }

    /**
     * Ends an earlier grant of the same tag (REVOKED), so the approval that follows is the only held one
     * ({@code uq_tagreq_active}): granting again replaces the old grant, as before. {@code status} is assigned last
     * (a single-table UPDATE assigns left to right).
     */
    public void supersedeHeld(long userId, long tagId, Instant now) {
        jdbc.update("""
                UPDATE tag_requests SET revoked_at = ?, status = 'REVOKED'
                WHERE user_id = ? AND tag_type_id = ? AND status = 'APPROVED'""", Timestamp.from(now), userId, tagId);
    }

    /** Waiting requests whose 14 days are over, oldest first. */
    public List<Long> expiredIds(Instant now, int limit) {
        return jdbc.queryForList("""
                SELECT id FROM tag_requests WHERE status = 'PENDING' AND expires_at <= ? ORDER BY expires_at LIMIT ?""",
                Long.class, Timestamp.from(now), limit);
    }

    static long daysLeft(Instant expires, Instant now) {
        long seconds = Duration.between(now, expires).getSeconds();
        return seconds <= 0 ? 0 : (seconds + 86_399) / 86_400;
    }
}
