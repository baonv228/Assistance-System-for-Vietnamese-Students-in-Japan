package com.sep490.vsa.feature.moderation.hold;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** What the Moderators' "Chờ duyệt" page reads (plain SQL; only on a database with V46). */
@Repository
public class HeldQueueRepository {

    private static final int COLUMNS_OF_HOLD = 9;

    /**
     * A hold with the content it is about.
     *
     * @param ownTitle the title of a post or question; null for the others
     * @param context  the comment being answered, while it is still shown; null when there is none
     */
    record Row(Hold hold, String kind, String about, String ownTitle, String text, String status, boolean edited,
               String context, long authorId, String authorName, Instant joinedAt, String moderator, int files) {

        String[] texts() {
            return ownTitle == null ? new String[]{text} : new String[]{ownTitle, text};
        }
    }

    record FileRow(long id, String type, String storageKey) {
    }

    private static final String KIND = """
            CASE WHEN b.id IS NOT NULL THEN b.blog_type
                 WHEN c.id IS NOT NULL THEN IF(cb.blog_type = 'QA' AND c.parent_id IS NULL, 'ANSWER', 'COMMENT')
                 WHEN r.event_id IS NOT NULL THEN 'EVENT_REVIEW'
                 WHEN r.id IS NOT NULL THEN 'REVIEW' END""";

    private static final String ATTACHED = """
            (SELECT COUNT(*) FROM media m WHERE m.deleted_at IS NULL AND (m.blog_id = b.id OR m.review_id = r.id))""";

    /** The content of each hold; a hold whose content is gone has no author and is left out by the conditions below. */
    private static final String FROM = """
            \sFROM moderation_scans h
             LEFT JOIN blogs b ON h.target_type = 'BLOG' AND b.id = h.target_id
             LEFT JOIN comments c ON h.target_type = 'COMMENT' AND c.id = h.target_id
             LEFT JOIN blogs cb ON cb.id = c.blog_id
             LEFT JOIN comments cp ON cp.id = c.parent_id AND cp.status = 'PUBLISHED'
             LEFT JOIN reviews r ON h.target_type = 'REVIEW' AND r.id = h.target_id
             LEFT JOIN places p ON p.id = r.place_id
             LEFT JOIN events e ON e.id = r.event_id
             JOIN users u ON u.id = COALESCE(b.author_id, c.author_id, r.author_id)
             LEFT JOIN users m ON m.id = h.decided_by
             WHERE\s""";

    private static final String SELECT = "SELECT " + HoldRepository.COLUMNS + ", " + KIND + """
            , COALESCE(b.title, cb.title, p.name_vi, e.title), b.title, COALESCE(b.content, c.content, r.content),
             COALESCE(b.status, c.status, r.status), COALESCE(b.is_edited, c.is_edited, r.is_edited), cp.content,
             u.id, u.display_name, u.created_at, m.display_name,\s""" + ATTACHED + FROM;

    /**
     * Waits for a Moderator, and could be shown once approved ({@link HeldItem#live}): every file passed, author active,
     * the comment's post published, the review's event there, its place on the map or a pin waiting for approval.
     */
    private static final String WAITING = """
            h.hold_state = 'WAIT_MOD' AND COALESCE(b.status, c.status, r.status) = 'PROCESSING' AND u.status = 'ACTIVE'
             AND (c.id IS NULL OR cb.status = 'PUBLISHED') AND e.deleted_at IS NULL
             AND (p.id IS NULL OR p.status IN ('ACTIVE', 'PENDING'))
             AND NOT EXISTS (SELECT 1 FROM media m WHERE m.deleted_at IS NULL AND m.scan_status <> 'PASSED'
                               AND (m.blog_id = b.id OR m.review_id = r.id))""";

    private static final String DONE = "h.hold_state IN ('APPROVED', 'REFUSED') AND h.decided_at >= ?";

    private final JdbcTemplate jdbc;
    private final HoldRepository holds;

    public HeldQueueRepository(JdbcTemplate jdbc, HoldRepository holds) {
        this.jdbc = jdbc;
        this.holds = holds;
    }

    /** @param kind null = every kind */
    List<Row> waiting(String kind, int offset, int size) {
        return page(WAITING, List.of(), kind, "h.created_at, h.id", offset, size);
    }

    long countWaiting(String kind) {
        return count(WAITING, List.of(), kind);
    }

    /** Decided since {@code since}, the latest first. */
    List<Row> done(Instant since, String kind, int offset, int size) {
        return page(DONE, List.of(Timestamp.from(since)), kind, "h.decided_at DESC, h.id DESC", offset, size);
    }

    long countDone(Instant since, String kind) {
        return count(DONE, List.of(Timestamp.from(since)), kind);
    }

    Optional<Row> find(long holdId) {
        return jdbc.query(SELECT + "h.id = ? AND h.hold_state IS NOT NULL", this::row, holdId).stream().findFirst();
    }

    private List<Row> page(String where, List<Object> args, String kind, String order, int offset, int size) {
        List<Object> all = new ArrayList<>(args);
        String sql = SELECT + where + ofKind(kind, all) + " ORDER BY " + order + " LIMIT ? OFFSET ?";
        all.add(size);
        all.add(offset);
        return jdbc.query(sql, this::row, all.toArray());
    }

    private long count(String where, List<Object> args, String kind) {
        List<Object> all = new ArrayList<>(args);
        Long n = jdbc.queryForObject("SELECT COUNT(*)" + FROM + where + ofKind(kind, all), Long.class, all.toArray());
        return n == null ? 0 : n;
    }

    private static String ofKind(String kind, List<Object> args) {
        if (kind == null) {
            return "";
        }
        args.add(kind);
        return " AND " + KIND + " = ?";
    }

    private Row row(ResultSet rs, int i) throws SQLException {
        int at = COLUMNS_OF_HOLD;
        return new Row(holds.hold(rs, i), rs.getString(at + 1), rs.getString(at + 2), rs.getString(at + 3),
                rs.getString(at + 4), rs.getString(at + 5), rs.getBoolean(at + 6), rs.getString(at + 7),
                rs.getLong(at + 8), rs.getString(at + 9), rs.getTimestamp(at + 10).toInstant(),
                rs.getString(at + 11), rs.getInt(at + 12));
    }

    /** The files of the post or review that passed their scan, in display order; a comment has none. */
    List<FileRow> files(Hold hold) {
        String owner = switch (hold.type()) {
            case HoldGate.BLOG -> "blog_id";
            case HoldGate.REVIEW -> "review_id";
            default -> null;
        };
        return owner == null ? List.of() : jdbc.query("SELECT id, media_type, storage_key FROM media WHERE " + owner
                        + " = ? AND deleted_at IS NULL AND scan_status = 'PASSED' ORDER BY sort_order, id",
                (rs, i) -> new FileRow(rs.getLong(1), rs.getString(2), rs.getString(3)), hold.targetId());
    }

    /** This member's other contents refused because of a suspicious word. */
    int refusedBefore(long authorId, long exceptHoldId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(DISTINCT h.target_type, h.target_id)" + FROM
                + "h.hold_state = 'REFUSED' AND u.id = ? AND h.id <> ?", Integer.class, authorId, exceptHoldId);
        return n == null ? 0 : n;
    }
}
