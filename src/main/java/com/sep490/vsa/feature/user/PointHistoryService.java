package com.sep490.vsa.feature.user;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * UC-U10 "Lịch sử điểm" on Tôi: the user's point changes, newest first, 20 a page, each with its reason and the
 * content it is about. The content is linked only while people can still see it (a published post or question, a
 * published review of an active place or of an event not deleted, an approved place); otherwise the line says what it
 * was without a link. Reads other features' tables with plain SQL and never writes them. The daily quests pay rank
 * points since block K2 (QUEST_DONE ref QUEST = the quest row; QUEST_DAY_DONE and QUEST_STREAK ref QUEST_DAY = the done
 * day): their lines name the quest or the day and lead to the quests ("/quests", sent on to "Nhật ngữ" on the web). The
 * lines of points bought with the "xu" of before (reason COIN_EXCHANGE, ref COIN) stay with their label only: the xu are
 * gone, so they have neither title nor link.
 */
@Service
public class PointHistoryService {

    static final int PAGE_SIZE = 20;

    /** Reasons written by PointService callers, as the page shows them. */
    static final Map<String, String> REASONS = Map.ofEntries(
            Map.entry("REVIEW_CREATED", "Viết review"),
            Map.entry("BLOG_CREATED", "Đăng bài viết"),
            Map.entry("BEST_ANSWER", "Câu trả lời hay nhất"),
            Map.entry("BEST_ANSWER_CHANGED", "Không còn là câu trả lời hay nhất"),
            Map.entry("PIN_APPROVED", "Ghim được duyệt"),
            Map.entry("CONTENT_DELETED", "Tự xóa nội dung, điểm được thu lại"),
            Map.entry("CONTENT_REMOVED", "Nội dung bị Moderator gỡ"),
            Map.entry("CONTENT_RESTORED", "Moderator khôi phục nội dung"),
            Map.entry("QUEST_DONE", "Nhiệm vụ hằng ngày"),
            Map.entry("QUEST_DAY_DONE", "Xong mọi nhiệm vụ trong ngày"),
            Map.entry("QUEST_STREAK", "Chuỗi ngày học"),
            // Points bought with xu before block K2 (no new line is written): the label only, no title or link
            Map.entry("COIN_EXCHANGE", "Đổi xu nhiệm vụ"));

    /** Where the lines of the daily quests lead (the web sends /quests to "Nhật ngữ", the app opens its quests). */
    static final String QUEST_LINK = "/quests";

    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM");

    public record PointLine(long id, int delta, String reason, String reasonLabel, String title, String link,
                            Instant createdAt) {
    }

    public record PointPage(List<PointLine> items, int page, int size, long total, int points) {
    }

    private final JdbcTemplate jdbc;

    public PointHistoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PointPage history(long userId, int page) {
        int p = Math.max(0, page);
        List<PointLine> items = jdbc.query("""
                SELECT t.id, t.delta, t.reason, t.ref_type, t.ref_id, t.created_at,
                       b.title, b.blog_type, b.status = 'PUBLISHED' AS blog_shown,
                       cb.id, cb.title, cb.blog_type, c.status = 'PUBLISHED' AND cb.status = 'PUBLISHED' AS comment_shown,
                       rp.id, rp.name_vi, rp.status = 'ACTIVE' AND r.status = 'PUBLISHED' AS review_place_shown,
                       e.id, e.title, e.deleted_at IS NULL AND r.status = 'PUBLISHED' AS review_event_shown,
                       COALESCE(pm.id, pl.id), COALESCE(pm.name_vi, pl.name_vi),
                       COALESCE(pm.status, pl.status) = 'ACTIVE' AS place_shown,
                       uq.title AS quest_title, ud.quest_date AS quest_day, ud.streak AS quest_streak
                FROM point_transactions t
                LEFT JOIN blogs b ON t.ref_type = 'BLOG' AND b.id = t.ref_id
                LEFT JOIN comments c ON t.ref_type = 'COMMENT' AND c.id = t.ref_id
                LEFT JOIN blogs cb ON cb.id = c.blog_id
                LEFT JOIN reviews r ON t.ref_type = 'REVIEW' AND r.id = t.ref_id
                LEFT JOIN places rp ON rp.id = r.place_id
                LEFT JOIN events e ON e.id = r.event_id
                LEFT JOIN places pl ON t.ref_type = 'PLACE' AND pl.id = t.ref_id
                LEFT JOIN places pm ON pm.id = pl.merged_into_id AND pl.status = 'MERGED'
                LEFT JOIN user_daily_quests uq ON t.ref_type = 'QUEST' AND uq.id = t.ref_id AND uq.user_id = t.user_id
                LEFT JOIN user_quest_days ud ON t.ref_type = 'QUEST_DAY' AND ud.id = t.ref_id AND ud.user_id = t.user_id
                WHERE t.user_id = ?
                ORDER BY t.created_at DESC, t.id DESC
                LIMIT ? OFFSET ?""", (rs, i) -> line(rs), userId, PAGE_SIZE, p * PAGE_SIZE);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM point_transactions WHERE user_id = ?", Long.class, userId);
        Integer points = jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
        return new PointPage(items, p, PAGE_SIZE, total == null ? 0 : total, points == null ? 0 : points);
    }

    private static PointLine line(ResultSet rs) throws SQLException {
        String refType = rs.getString("ref_type");
        String title = null;
        String link = null;
        switch (refType == null ? "" : refType) {
            case "BLOG" -> {
                title = rs.getString(7);
                if (rs.getBoolean("blog_shown")) {
                    link = blogLink(rs.getString(8), rs.getLong("ref_id"));
                }
            }
            case "COMMENT" -> {
                title = rs.getString(11);
                if (rs.getBoolean("comment_shown")) {
                    link = blogLink(rs.getString(12), rs.getLong(10));
                }
            }
            case "REVIEW" -> {
                if (rs.getObject(14) != null) {
                    title = rs.getString(15);
                    link = rs.getBoolean("review_place_shown") ? "/map?place=" + rs.getLong(14) : null;
                } else if (rs.getObject(17) != null) {
                    title = rs.getString(18);
                    link = rs.getBoolean("review_event_shown") ? "/events/" + rs.getLong(17) : null;
                }
            }
            case "PLACE" -> {
                title = rs.getString(21);
                if (rs.getBoolean("place_shown")) {
                    link = "/map?place=" + rs.getLong(20);
                }
            }
            case "QUEST" -> {
                // A completed quest (QUEST_DONE): its title as shown that day
                title = rs.getString("quest_title");
                link = QUEST_LINK;
            }
            case "QUEST_DAY" -> {
                // A day with every quest done (QUEST_DAY_DONE) or a streak milestone of that day (QUEST_STREAK)
                title = questDayTitle(rs);
                link = QUEST_LINK;
            }
            // "COIN" (COIN_EXCHANGE lines of before): the xu are gone, nothing to name or open
            default -> {
            }
        }
        String reason = rs.getString("reason");
        return new PointLine(rs.getLong("id"), rs.getInt("delta"), reason, REASONS.getOrDefault(reason, reason), title,
                link, rs.getTimestamp("created_at").toInstant());
    }

    private static String questDayTitle(ResultSet rs) throws SQLException {
        LocalDate day = rs.getObject("quest_day", LocalDate.class);
        if (day == null) {
            return null;
        }
        if ("QUEST_STREAK".equals(rs.getString("reason"))) {
            int streak = rs.getInt("quest_streak");
            return rs.wasNull() ? null : "Học " + streak + " ngày liên tiếp";
        }
        return "Nhiệm vụ ngày " + DAY_MONTH.format(day);
    }

    private static String blogLink(String type, long id) {
        return ("QA".equals(type) ? "/qa/" : "/blog/") + id;
    }
}
