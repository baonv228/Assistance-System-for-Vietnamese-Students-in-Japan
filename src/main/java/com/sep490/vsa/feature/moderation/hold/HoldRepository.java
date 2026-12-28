package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.moderation.hold.Hold.Ai;
import com.sep490.vsa.feature.moderation.hold.HoldGate.Suspicion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Holds in {@code moderation_scans} (V46; plain SQL). Every statement here names the columns of V46, so callers ask
 * {@link com.sep490.vsa.feature.moderation.ModerationSchema#ready()} first ({@link HoldGate} does it for them).
 */
@Repository
public class HoldRepository {

    static final String COLUMNS = "h.id, h.target_type, h.target_id, h.hold_state, h.text_hash, h.detail, h.decided_by, "
            + "h.decided_at, h.created_at";
    private static final String SELECT = "SELECT " + COLUMNS + " FROM moderation_scans h WHERE ";
    private static final String OPEN = "h.hold_state IN ('WAIT_AI', 'WAIT_MOD')";

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json;

    public HoldRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, ObjectMapper json) {
        this.jdbc = jdbc;
        this.named = named;
        this.json = json;
    }

    // ---------------------------------------------------------------- reading

    /**
     * SQL condition for the pages of the background jobs: only a Moderator is missing for this content, none of its
     * files still waits for a scan or for what follows one. Never null, so NOT gives all the others.
     *
     * @param id          its id in the outer query ("b.id")
     * @param mediaColumn the column of {@code media} that names it; null for content without files
     */
    public static String waitsForModerator(String type, String id, String mediaColumn) {
        return "(EXISTS (SELECT 1 FROM moderation_scans h WHERE h.target_type = '" + type + "' AND h.target_id = " + id
                + " AND h.hold_state = 'WAIT_MOD')" + (mediaColumn == null ? "" : " AND NOT EXISTS (SELECT 1 FROM media m "
                + "WHERE m." + mediaColumn + " = " + id + " AND m.deleted_at IS NULL AND m.scan_status <> 'PASSED')") + ")";
    }

    /** Reads {@link #COLUMNS}, which stand first in the row. */
    Hold hold(ResultSet rs, int i) throws SQLException {
        JsonNode detail = parse(rs.getString(6));
        List<Long> files = new ArrayList<>();
        detail.path("files").forEach(f -> files.add(f.asLong()));
        JsonNode ai = detail.path("ai");
        long decidedBy = rs.getLong(7);
        Long moderator = rs.wasNull() ? null : decidedBy;
        Timestamp decidedAt = rs.getTimestamp(8);
        return new Hold(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                detail.path("keywordId").asLong(), text(detail, "keyword"), text(detail, "why"), files,
                detail.path("authorId").isNumber() ? detail.path("authorId").asLong() : null,
                detail.path("announced").asBoolean(false),
                ai.isObject() ? new Ai(text(ai, "decision"), text(ai, "note"), text(ai, "model")) : null,
                text(detail, "reason"), moderator, decidedAt == null ? null : decidedAt.toInstant(),
                rs.getTimestamp(9).toInstant());
    }

    /** The open hold of this content, if any. */
    public Optional<Hold> open(String type, long targetId) {
        return first(SELECT + "h.open_hold = ?", type + ":" + targetId);
    }

    /** {@link #open} with the row locked until the transaction ends; the content's own row is locked before it. */
    public Optional<Hold> lockOpen(String type, long targetId) {
        return first(SELECT + "h.open_hold = ? FOR UPDATE", type + ":" + targetId);
    }

    public Optional<Hold> find(long holdId) {
        return first(SELECT + "h.id = ? AND h.hold_state IS NOT NULL", holdId);
    }

    /** {@link #find} with the row locked until the transaction ends. */
    public Optional<Hold> lock(long holdId) {
        return first(SELECT + "h.id = ? AND h.hold_state IS NOT NULL FOR UPDATE", holdId);
    }

    /** The newest hold of this content, whatever became of it. */
    public Optional<Hold> last(String type, long targetId) {
        return first(SELECT + "h.target_type = ? AND h.target_id = ? AND h.hold_state IS NOT NULL ORDER BY h.id DESC LIMIT 1",
                type, targetId);
    }

    private Optional<Hold> first(String sql, Object... args) {
        return jdbc.query(sql, this::hold, args).stream().findFirst();
    }

    /** True when exactly this version of the content was approved before. */
    public boolean approved(String type, long targetId, String version) {
        return count("""
                SELECT COUNT(*) FROM moderation_scans h
                WHERE h.target_type = ? AND h.target_id = ? AND h.hold_state = 'APPROVED' AND h.text_hash = ?""",
                type, targetId, version) > 0;
    }

    /** Every decision about this content, the latest first. */
    List<Hold> decisions(String type, long targetId) {
        return jdbc.query(SELECT + "h.target_type = ? AND h.target_id = ? AND h.hold_state IN ('APPROVED', 'REFUSED') "
                + "ORDER BY h.decided_at DESC, h.id DESC", this::hold, type, targetId);
    }

    /** True when this member sent exactly these words before, in any content of this type, and they were refused. */
    boolean refusedText(String type, long authorId, String version, Instant since) {
        return count("""
                SELECT COUNT(*) FROM moderation_scans h
                WHERE h.hold_state = 'REFUSED' AND h.target_type = ? AND h.text_hash = ? AND h.decided_at >= ?
                  AND h.detail->>'$.authorId' = ?""", type, version, Timestamp.from(since), String.valueOf(authorId)) > 0;
    }

    /** What the AI answered the last time it read exactly this version; empty when it never did. */
    public Optional<Ai> opinionOn(String type, long targetId, String version) {
        return first(SELECT + """
                h.target_type = ? AND h.target_id = ? AND h.hold_state IS NOT NULL AND h.text_hash = ?
                  AND JSON_TYPE(JSON_EXTRACT(h.detail, '$.ai')) = 'OBJECT' ORDER BY h.id DESC LIMIT 1""",
                type, targetId, version).map(Hold::ai);
    }

    /** How many versions of this content the AI has read. */
    public int versionsJudged(String type, long targetId) {
        return count("""
                SELECT COUNT(DISTINCT h.text_hash) FROM moderation_scans h
                WHERE h.target_type = ? AND h.target_id = ? AND h.hold_state IS NOT NULL
                  AND JSON_TYPE(JSON_EXTRACT(h.detail, '$.ai')) = 'OBJECT'""", type, targetId);
    }

    /** The member's other content waiting for approval, whatever it is. {@code exceptId} null: nothing is left out. */
    public int openOf(long memberId, String exceptType, Long exceptId) {
        return count("""
                SELECT COUNT(*) FROM moderation_scans h
                WHERE %s AND NOT (h.target_type = ? AND h.target_id = ?)
                  AND (h.target_type = 'BLOG' AND EXISTS (SELECT 1 FROM blogs b
                           WHERE b.id = h.target_id AND b.author_id = ? AND b.status = 'PROCESSING')
                    OR h.target_type = 'COMMENT' AND EXISTS (SELECT 1 FROM comments c
                           WHERE c.id = h.target_id AND c.author_id = ? AND c.status = 'PROCESSING')
                    OR h.target_type = 'REVIEW' AND EXISTS (SELECT 1 FROM reviews r
                           WHERE r.id = h.target_id AND r.author_id = ? AND r.status = 'PROCESSING'))""".formatted(OPEN),
                exceptType, exceptId == null ? 0L : exceptId, memberId, memberId, memberId);
    }

    /** Content id → the keyword it is held for; content without an open hold is not in the map. */
    public Map<Long, String> keywords(String type, Collection<Long> targetIds) {
        Map<Long, String> keywords = new HashMap<>();
        if (!targetIds.isEmpty()) {
            named.query("""
                    SELECT h.target_id, h.detail->>'$.keyword' FROM moderation_scans h
                    WHERE h.open_hold IN (:keys)""",
                    Map.of("keys", keys(type, targetIds)),
                    rs -> {
                        keywords.put(rs.getLong(1), rs.getString(2));
                    });
        }
        return keywords;
    }

    /**
     * A photo or video in which the scan read a suspicious word.
     *
     * @param level what the word does now: BLOCK when the keyword's level is BLOCK and it stands in the file as a word,
     *              else REVIEW
     */
    public record Suspect(long fileId, long keywordId, String keyword, String level) {
    }

    /** A word of the list as {@code MediaScanService} wrote it down. */
    private record ReadWord(long fileId, long keywordId, String keyword, String why) {

        /** What it does at this level of its keyword, as for a text read now; null = nothing. */
        private String levelNow(String keywordLevel) {
            boolean block = "BLOCK".equals(keywordLevel);
            return switch (why == null ? "WORD" : why) {
                case "ACROSS_SENTENCES" -> block ? "REVIEW" : null;
                case "DISGUISED" -> "BLOCK";
                default -> keywordLevel;
            };
        }
    }

    /**
     * The suspicious words read in these files, by file; a file may hold several. The keyword's level now counts, as
     * for a text read now: a word that is no longer on the list does not count, and words that only met across the end
     * of a sentence are a BLOCK keyword looked at by a person, or a REVIEW keyword that does not count.
     */
    public List<Suspect> suspects(Collection<Long> fileIds) {
        if (fileIds.isEmpty()) {
            return List.of();
        }
        List<ReadWord> read = new ArrayList<>();
        named.query("""
                SELECT s.target_id, s.detail FROM moderation_scans s
                WHERE s.target_type = 'MEDIA' AND s.target_id IN (:ids) AND s.result = 'PASS'
                  AND JSON_CONTAINS_PATH(s.detail, 'one', '$.suspects', '$.suspectKeywordId')
                ORDER BY s.target_id, s.id""", Map.of("ids", fileIds), rs -> {
                    long file = rs.getLong(1);
                    JsonNode detail = parse(rs.getString(2));
                    detail.path("suspects").forEach(w ->
                            read.add(new ReadWord(file, w.path("id").asLong(), text(w, "keyword"), text(w, "why"))));
                    if (detail.has("suspectKeywordId")) {   // a scan that wrote down one word only
                        read.add(new ReadWord(file, detail.path("suspectKeywordId").asLong(),
                                text(detail, "suspectKeyword"), text(detail, "suspectWhy")));
                    }
                });
        if (read.isEmpty()) {
            return List.of();
        }
        Map<Long, String> levels = new HashMap<>();
        named.query("SELECT id, level FROM banned_keywords WHERE id IN (:ids)",
                Map.of("ids", read.stream().map(ReadWord::keywordId).distinct().toList()), rs -> {
                    levels.put(rs.getLong(1), rs.getString(2));
                });
        List<Suspect> suspects = new ArrayList<>();
        for (ReadWord w : read) {
            String level = levels.containsKey(w.keywordId()) ? w.levelNow(levels.get(w.keywordId())) : null;
            if (level != null) {
                suspects.add(new Suspect(w.fileId(), w.keywordId(), w.keyword(), level));
            }
        }
        return suspects;
    }

    // ---------------------------------------------------------------- writing

    /** The member's lock of the day, as every daily limit takes it: two sends together are counted one after another. */
    public void lockDay(long memberId, LocalDate day) {
        UsageCounters.lockDay(jdbc, memberId, day);
    }

    long insert(String type, long targetId, String state, Suspicion why, boolean announced, Ai ai, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO moderation_scans (target_type, target_id, engine, result, detail, created_at, hold_state, text_hash)
                    VALUES (?, ?, 'KEYWORD', 'FLAG', ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, type);
            ps.setLong(2, targetId);
            ps.setString(3, detail(why.keywordId(), why.keyword(), why.why(), why.files(), why.authorId(), announced,
                    ai, null));
            ps.setTimestamp(4, seconds(now));
            ps.setString(5, state);
            ps.setString(6, why.version());
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    /** The open hold now names this keyword (the one it named left the list, the same text holds another one). */
    void rename(Hold hold, Suspicion why) {
        jdbc.update("UPDATE moderation_scans SET detail = ? WHERE id = ?", detail(why.keywordId(), why.keyword(),
                why.why(), why.files(), why.authorId(), hold.announced(), hold.ai(), null), hold.id());
    }

    /** The AI did not settle it: a Moderator decides. {@code ai} is its opinion, null when it gave none. */
    void toModerator(Hold hold, Ai ai) {
        jdbc.update("UPDATE moderation_scans SET hold_state = 'WAIT_MOD', detail = ? WHERE id = ?",
                detail(hold.keywordId(), hold.keyword(), hold.why(), hold.files(), hold.authorId(), hold.announced(),
                        ai, null), hold.id());
    }

    /** Decided: {@code moderatorId} null = the AI, {@code reason} null = approved. */
    void decide(Hold hold, Long moderatorId, Ai ai, String reason, Instant now) {
        boolean approved = reason == null;
        jdbc.update("""
                UPDATE moderation_scans SET hold_state = ?, decided_by = ?, decided_at = ?, detail = ? WHERE id = ?""",
                approved ? Hold.APPROVED : Hold.REFUSED, moderatorId, seconds(now),
                detail(hold.keywordId(), hold.keyword(), hold.why(), hold.files(), hold.authorId(),
                        approved || hold.announced(), ai, reason), hold.id());
    }

    /**
     * The open holds of this content no longer apply. Their ids are read first, so only the rows that are closed are
     * locked: no gap of the index, which would make two such decisions about neighbouring contents wait for each other.
     */
    public void close(String type, Collection<Long> targetIds) {
        List<Long> ids = targetIds.isEmpty() ? List.of() : named.queryForList(
                "SELECT id FROM moderation_scans WHERE open_hold IN (:keys) ORDER BY id",
                Map.of("keys", keys(type, targetIds)), Long.class);
        if (!ids.isEmpty()) {
            named.update("""
                    UPDATE moderation_scans SET hold_state = 'CLOSED'
                    WHERE id IN (:ids) AND hold_state IN ('WAIT_AI', 'WAIT_MOD')""", Map.of("ids", ids));
        }
    }

    /** The author's users row, read as committed and kept until the transaction ends; empty when it is missing. */
    Optional<String> lockAuthor(long userId, boolean exclusive) {
        return jdbc.queryForList("SELECT status FROM users WHERE id = ? " + (exclusive ? "FOR UPDATE" : "FOR SHARE"),
                String.class, userId).stream().findFirst();
    }

    // ---------------------------------------------------------------- clean-up (every day)

    /**
     * Closes the open holds whose content is gone, no longer waits or belongs to a deleted account or event. Only those
     * made before {@code before}: a hold committed while this statement runs is seen by it, its content is not yet.
     */
    int closeStale(Instant before) {
        return jdbc.update("""
                UPDATE moderation_scans h SET h.hold_state = 'CLOSED'
                WHERE %s AND h.created_at < ? AND NOT (
                    h.target_type = 'BLOG' AND EXISTS (SELECT 1 FROM blogs b JOIN users u ON u.id = b.author_id
                        WHERE b.id = h.target_id AND b.status = 'PROCESSING' AND u.status <> 'DELETED')
                    OR h.target_type = 'COMMENT' AND EXISTS (SELECT 1 FROM comments c JOIN users u ON u.id = c.author_id
                        WHERE c.id = h.target_id AND c.status = 'PROCESSING' AND u.status <> 'DELETED')
                    OR h.target_type = 'REVIEW' AND EXISTS (SELECT 1 FROM reviews r JOIN users u ON u.id = r.author_id
                        LEFT JOIN events e ON e.id = r.event_id
                        WHERE r.id = h.target_id AND r.status = 'PROCESSING' AND u.status <> 'DELETED'
                          AND e.deleted_at IS NULL))""".formatted(OPEN), Timestamp.from(before));
    }

    /** Forgets what the AI wrote about content decided or closed before {@code before} (its note may quote the text). */
    int forgetNotes(Instant before) {
        return jdbc.update("""
                UPDATE moderation_scans h SET h.detail = JSON_REMOVE(h.detail, '$.ai.note')
                WHERE h.hold_state IN ('APPROVED', 'REFUSED', 'CLOSED') AND h.created_at < ?
                  AND JSON_CONTAINS_PATH(h.detail, 'one', '$.ai.note')""", Timestamp.from(before));
    }

    /**
     * Deletes the rows older than {@code before} that nothing reads any more: every hold of content that no longer
     * exists, and closed holds with a newer one. The last hold of existing content stays (was it announced?), and so do
     * the approvals (an approved version is not held twice). A decision counts from the day it was made: a refused text
     * sent again is recognised for as long ({@link #refusedText}).
     */
    int deleteOld(Instant before) {
        Timestamp at = Timestamp.from(before);
        int gone = jdbc.update("""
                DELETE h FROM moderation_scans h
                LEFT JOIN blogs b ON h.target_type = 'BLOG' AND b.id = h.target_id
                LEFT JOIN comments c ON h.target_type = 'COMMENT' AND c.id = h.target_id
                LEFT JOIN reviews r ON h.target_type = 'REVIEW' AND r.id = h.target_id
                WHERE h.hold_state IN ('APPROVED', 'REFUSED', 'CLOSED') AND COALESCE(h.decided_at, h.created_at) < ?
                  AND b.id IS NULL AND c.id IS NULL AND r.id IS NULL""", at);
        return gone + jdbc.update("""
                DELETE h FROM moderation_scans h
                JOIN (SELECT target_type, target_id, MAX(id) AS last_id FROM moderation_scans
                      WHERE hold_state IS NOT NULL GROUP BY target_type, target_id) n
                  ON n.target_type = h.target_type AND n.target_id = h.target_id AND h.id < n.last_id
                WHERE h.hold_state = 'CLOSED' AND h.created_at < ?""", at);
    }

    // ---------------------------------------------------------------- helpers

    /** {@link #close}, and the row remembers that a Moderator deleted the content. */
    void drop(String type, long targetId) {
        lockOpen(type, targetId).ifPresent(hold -> jdbc.update("""
                UPDATE moderation_scans SET hold_state = 'CLOSED', detail = JSON_SET(detail, '$.dropped', TRUE)
                WHERE id = ?""", hold.id()));
    }

    /** True for a hold closed by {@link #drop}. */
    boolean droppedByModerator(long holdId) {
        return count("""
                SELECT COUNT(*) FROM moderation_scans
                WHERE id = ? AND hold_state = 'CLOSED' AND JSON_CONTAINS_PATH(detail, 'one', '$.dropped')""", holdId) > 0;
    }

    private static List<String> keys(String type, Collection<Long> targetIds) {
        return targetIds.stream().map(id -> type + ":" + id).toList();
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** MySQL rounds a DATETIME half up: without this, a hold made at .6 s would lie in the future. */
    private static Timestamp seconds(Instant at) {
        return Timestamp.from(at.truncatedTo(ChronoUnit.SECONDS));
    }

    private String detail(long keywordId, String keyword, String why, List<Long> files, Long authorId,
                          boolean announced, Ai ai, String reason) {
        ObjectNode detail = json.createObjectNode();
        detail.put("keywordId", keywordId);
        detail.put("keyword", keyword);
        detail.put("why", why);
        if (!files.isEmpty()) {
            ArrayNode ids = detail.putArray("files");
            files.forEach(ids::add);
        }
        if (authorId != null) {
            detail.put("authorId", authorId);
        }
        detail.put("announced", announced);
        if (ai != null) {
            detail.putObject("ai").put("decision", ai.decision()).put("note", ai.note()).put("model", ai.model());
        }
        if (reason != null) {
            detail.put("reason", reason);
        }
        return detail.toString();
    }

    private JsonNode parse(String detail) {
        try {
            return detail == null ? json.createObjectNode() : json.readTree(detail);
        } catch (JsonProcessingException e) {
            return json.createObjectNode();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }
}
