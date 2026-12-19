package com.sep490.vsa.feature.saved;

import com.sep490.vsa.feature.blog.ActiveAuthors;
import com.sep490.vsa.feature.qa.QaRepository;
import com.sep490.vsa.feature.saved.SavedDtos.SavedAuthor;
import com.sep490.vsa.feature.saved.SavedDtos.SavedBlog;
import com.sep490.vsa.feature.saved.SavedDtos.SavedGuide;
import com.sep490.vsa.feature.saved.SavedDtos.SavedPhrase;
import com.sep490.vsa.feature.saved.SavedDtos.SavedPlace;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Read-only SQL over the SAVE rows of {@code interactions} (V42: one per member and saved place, post or question,
 * guide or phrase; {@code created_at} = when it was saved). Saving and unsaving are done by the features that own the
 * items (POST/DELETE /api/blogs|questions|guides|phrases/{id}/save,
 * /api/map/places/{id}/save). Phrases are listed while not deleted.
 * <p>
 * Only items others can still see are listed: ACTIVE places (a merged place shows the place it was merged into),
 * PUBLISHED posts and questions of active accounts ({@link ActiveAuthors}) and published guides that are not deleted.
 * The rows of hidden, removed or rejected items, of items whose author was locked or deleted, and of guides taken
 * back to draft or deleted, stay, so they come back if restored or unlocked.
 */
@Repository
public class SavedRepository {

    private static final String SHOWN_PLACES = """
            FROM interactions sp
            JOIN places p ON p.id = sp.place_id
            JOIN places shown ON shown.id = CASE WHEN p.status = 'MERGED' THEN p.merged_into_id ELSE p.id END
            WHERE sp.user_id = ? AND sp.kind = 'SAVE' AND shown.status = 'ACTIVE'""";

    /** Saved posts and questions that are shown: published, by an active account. */
    private static final String SHOWN_BLOG = "b.status = 'PUBLISHED' AND " + ActiveAuthors.of("b");

    private static final String SHOWN_BLOGS = """
            FROM interactions sb JOIN blogs b ON b.id = sb.blog_id
            WHERE sb.user_id = ? AND sb.kind = 'SAVE' AND %s""".formatted(SHOWN_BLOG);

    /** Saved guides that are shown: published and not deleted (the rule of the guide page). */
    private static final String SHOWN_GUIDE = "g.published = TRUE AND g.deleted_at IS NULL";

    private static final String SHOWN_GUIDES = """
            FROM interactions sg JOIN guide_items g ON g.id = sg.guide_id
            WHERE sg.user_id = ? AND sg.kind = 'SAVE' AND %s""".formatted(SHOWN_GUIDE);

    /** Saved entries of "Nhật ngữ" that are shown: not deleted by the Academic Manager. */
    private static final String SHOWN_PHRASES = """
            FROM interactions sv JOIN phrases ph ON ph.id = sv.phrase_id
            WHERE sv.user_id = ? AND sv.kind = 'SAVE' AND ph.deleted_at IS NULL""";

    /** A saved guide's summary is cut to this many characters (whitespace collapsed), with "…" when cut. */
    static final int SUMMARY_MAX = 160;

    private final JdbcTemplate jdbc;

    public SavedRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Account(String role, String status) {
    }

    public Optional<Account> account(long userId) {
        return jdbc.query("SELECT role, status FROM users WHERE id = ?",
                (rs, i) -> new Account(rs.getString(1), rs.getString(2)), userId).stream().findFirst();
    }

    /** Saved places, newest first; a place saved twice through a merge is listed once. */
    public List<SavedPlace> places(long userId) {
        return jdbc.query("""
                SELECT shown.id, shown.name_vi, c.id, c.name_vi, c.icon, shown.address, shown.is_closed,
                       MAX(sp.created_at) AS saved_at
                FROM interactions sp
                JOIN places p ON p.id = sp.place_id
                JOIN places shown ON shown.id = CASE WHEN p.status = 'MERGED' THEN p.merged_into_id ELSE p.id END
                JOIN place_categories c ON c.id = shown.category_id
                WHERE sp.user_id = ? AND sp.kind = 'SAVE' AND shown.status = 'ACTIVE'
                GROUP BY shown.id, shown.name_vi, c.id, c.name_vi, c.icon, shown.address, shown.is_closed
                ORDER BY saved_at DESC, shown.id DESC""",
                (rs, i) -> new SavedPlace(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBoolean(7), instant(rs.getTimestamp(8))),
                userId);
    }

    /**
     * Saved posts ("POST") or questions ("QA"), newest saved first. Topics are attached by the service. Solved is
     * the rule of the Hỏi-Đáp list ({@link QaRepository#SOLVED_SQL}).
     */
    public List<SavedBlog> blogs(long userId, String type) {
        return jdbc.query("""
                SELECT b.id, b.blog_type, b.title, u.id, u.display_name, u.avatar_url, b.like_count, b.comment_count,
                       %s AS solved, b.created_at, sb.created_at AS saved_at
                FROM interactions sb JOIN blogs b ON b.id = sb.blog_id JOIN users u ON u.id = b.author_id
                WHERE sb.user_id = ? AND sb.kind = 'SAVE' AND %s AND b.blog_type = ?
                ORDER BY sb.created_at DESC, b.id DESC""".formatted(QaRepository.SOLVED_SQL, SHOWN_BLOG),
                (rs, i) -> new SavedBlog(rs.getLong(1), rs.getString(2), rs.getString(3),
                        new SavedAuthor(rs.getLong(4), rs.getString(5), rs.getString(6)), List.of(),
                        rs.getInt(7), rs.getInt(8), rs.getBoolean(9), instant(rs.getTimestamp(10)),
                        instant(rs.getTimestamp(11))),
                userId, type);
    }

    /**
     * Saved guides, newest saved first. Stage and topic names are those of the guide list ({@code GuideService}): the
     * topic falls back to the stage when the guide has none.
     */
    public List<SavedGuide> guides(long userId) {
        return jdbc.query("""
                SELECT g.id, g.title, g.summary, s.name, COALESCE(t.name, s.name), sg.created_at
                FROM interactions sg
                JOIN guide_items g ON g.id = sg.guide_id
                LEFT JOIN catalog_items s ON s.scope = 'GUIDE_STAGE' AND s.code = g.stage_code
                LEFT JOIN catalog_items t ON t.id = g.topic_id AND t.scope = 'GUIDE_TOPIC'
                WHERE sg.user_id = ? AND sg.kind = 'SAVE' AND %s
                ORDER BY sg.created_at DESC, g.id DESC""".formatted(SHOWN_GUIDE),
                (rs, i) -> new SavedGuide(rs.getLong(1), rs.getString(2), excerpt(rs.getString(3)), rs.getString(4),
                        rs.getString(5), instant(rs.getTimestamp(6))),
                userId);
    }

    /** Saved phrases and words ("Nhật ngữ"), newest saved first, with their place category. */
    public List<SavedPhrase> phrases(long userId) {
        return jdbc.query("""
                SELECT ph.id, ph.kind, ph.japanese, ph.romaji, ph.meaning_vi, c.name_vi, c.icon, sv.created_at
                FROM interactions sv
                JOIN phrases ph ON ph.id = sv.phrase_id
                JOIN place_categories c ON c.id = ph.category_id
                WHERE sv.user_id = ? AND sv.kind = 'SAVE' AND ph.deleted_at IS NULL
                ORDER BY sv.created_at DESC, ph.id DESC""",
                (rs, i) -> new SavedPhrase(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), instant(rs.getTimestamp(8))),
                userId);
    }

    /** Places + posts + questions + guides + phrases shown on "Đã lưu" (the "Đã lưu (N)" button on Tôi). */
    public int count(long userId) {
        Integer places = jdbc.queryForObject("SELECT COUNT(DISTINCT shown.id) " + SHOWN_PLACES, Integer.class, userId);
        Integer blogs = jdbc.queryForObject("SELECT COUNT(*) " + SHOWN_BLOGS, Integer.class, userId);
        Integer guides = jdbc.queryForObject("SELECT COUNT(*) " + SHOWN_GUIDES, Integer.class, userId);
        Integer phrases = jdbc.queryForObject("SELECT COUNT(*) " + SHOWN_PHRASES, Integer.class, userId);
        return (places == null ? 0 : places) + (blogs == null ? 0 : blogs) + (guides == null ? 0 : guides)
                + (phrases == null ? 0 : phrases);
    }

    /** Plain text on one line, at most {@link #SUMMARY_MAX} code points (no half surrogate pair); null when empty. */
    static String excerpt(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String flat = text.strip().replaceAll("\\s+", " ");
        if (flat.codePointCount(0, flat.length()) <= SUMMARY_MAX) {
            return flat;
        }
        return flat.substring(0, flat.offsetByCodePoints(0, SUMMARY_MAX - 1)).stripTrailing() + "…";
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
