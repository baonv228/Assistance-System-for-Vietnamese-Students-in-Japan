package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Media;
import com.sep490.vsa.feature.blog.BlogDtos.Author;
import com.sep490.vsa.feature.blog.BlogDtos.PlaceRef;
import com.sep490.vsa.feature.blog.BlogDtos.Tag;
import com.sep490.vsa.feature.blog.BlogDtos.TopicCount;
import com.sep490.vsa.feature.blog.BlogDtos.TopicRef;
import com.sep490.vsa.feature.tag.HeldTags;
import com.sep490.vsa.feature.user.Ranks;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only SQL for the Blog Feed. Plain SQL (not JPA) because the filters are dynamic and the screen
 * also reads users, tags, topics and places; it never writes the blog tables.
 * <p>
 * The feed, its statistics and "Bài nổi bật" cover posts only ({@code blog_type = 'POST'}); questions live in the
 * same table but are listed by feature/qa. {@link #topicsOf}, {@link #placesOf}, {@link #mediaOf}, {@link #likedBy},
 * {@link #savedBy} and {@link #tagsOf} work for both and are reused by feature/qa.
 */
@Repository
public class BlogFeedRepository {

    /**
     * Posts a viewer may see: published ones, plus their own posts whose media is still being scanned; never those of
     * a locked or deleted account ({@link ActiveAuthors}).
     */
    private static final String VISIBLE = """
            b.blog_type = 'POST'
            AND (b.status = 'PUBLISHED' OR (b.status = 'PROCESSING' AND :viewerId IS NOT NULL AND b.author_id = :viewerId))
            AND %s""".formatted(ActiveAuthors.of("b"));

    private final NamedParameterJdbcTemplate jdbc;
    private final SystemSettings settings;

    public BlogFeedRepository(NamedParameterJdbcTemplate jdbc, SystemSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    /** One row of {@code blogs} joined with its author, before topics, places and tags are attached. */
    public record Row(Long id, String type, String status, boolean pinned, boolean answered, String title,
                      String contentStart, Long authorId, String authorName, String avatarUrl, int likeCount,
                      int commentCount, Instant createdAt) {
    }

    // ---------------------------------------------------------------- list

    public long count(BlogFeedQuery query) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = where(query, params) + starsFilter(query, params);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM blogs b WHERE " + where, params, Long.class);
        return total == null ? 0 : total;
    }

    public List<Row> find(BlogFeedQuery query) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", query.size())
                .addValue("offset", (long) query.page() * query.size());
        String where = where(query, params) + starsFilter(query, params);
        String order = switch (query.sort()) {
            // Moderator-pinned posts stay on top of the default view
            case NEWEST -> "b.is_pinned DESC, b.created_at DESC, b.id DESC";
            case LIKES -> "b.like_count DESC, b.created_at DESC, b.id DESC";
            case COMMENTS -> "b.comment_count DESC, b.created_at DESC, b.id DESC";
            case RATING -> Ratings.blogOrder();
        };
        return jdbc.query(SELECT_ROW + " WHERE " + where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset",
                params, BlogFeedRepository::row);
    }

    /**
     * "Lọc theo số sao": how many posts of the list (its search and topics, never its own star filter) count as 1–5
     * stars ({@link Ratings#blogStarsSql}); index 0 = 1 star. Posts whose average does not show yet count nowhere.
     */
    public List<Long> starCounts(BlogFeedQuery query) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("ratingMin", ratingMinCount());
        String where = where(query, params);
        long[] counts = new long[5];
        jdbc.query("SELECT s, COUNT(*) FROM (SELECT " + Ratings.blogStarsSql() + " AS s FROM blogs b WHERE " + where
                + ") x WHERE s IS NOT NULL GROUP BY s", params, (ResultSet rs) -> {
                    while (rs.next()) {
                        int stars = rs.getInt(1);
                        if (stars >= 1 && stars <= 5) {
                            counts[stars - 1] = rs.getLong(2);
                        }
                    }
                    return null;
                });
        return Arrays.stream(counts).boxed().toList();
    }

    /** " AND (the post's stars) = :stars" while the list is filtered by stars, else nothing. */
    private String starsFilter(BlogFeedQuery query, MapSqlParameterSource params) {
        if (query.stars() == null) {
            return "";
        }
        params.addValue("stars", query.stars()).addValue("ratingMin", ratingMinCount());
        return " AND " + Ratings.blogStarsSql() + " = :stars";
    }

    /**
     * Published posts (not questions) of active accounts with these ids, in the given order (used for "Bài nổi bật":
     * the cards in the order of the computed ranking).
     */
    public List<Row> findPublished(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Row> byId = new HashMap<>();
        jdbc.query(SELECT_ROW + " WHERE b.id IN (:ids) AND b.status = 'PUBLISHED' AND b.blog_type = 'POST' AND "
                        + ActiveAuthors.of("b"), Map.of("ids", ids),
                (ResultSet rs) -> {
                    while (rs.next()) {
                        Row r = row(rs, 0);
                        byId.put(r.id(), r);
                    }
                    return null;
                });
        return ids.stream().filter(byId::containsKey).map(byId::get).toList();
    }

    private static final String SELECT_ROW = """
            SELECT b.id, b.blog_type, b.status, b.is_pinned, (b.best_comment_id IS NOT NULL) AS answered, b.title,
                   LEFT(b.content, 400) AS content_start, u.id AS author_id, u.display_name, u.avatar_url,
                   b.like_count, b.comment_count, b.created_at
            FROM blogs b JOIN users u ON u.id = b.author_id""";

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getLong("id"), rs.getString("blog_type"), rs.getString("status"), rs.getBoolean("is_pinned"),
                rs.getBoolean("answered"), rs.getString("title"), rs.getString("content_start"),
                rs.getLong("author_id"), rs.getString("display_name"), rs.getString("avatar_url"),
                rs.getInt("like_count"), rs.getInt("comment_count"), instant(rs.getTimestamp("created_at")));
    }

    private static String where(BlogFeedQuery query, MapSqlParameterSource params) {
        params.addValue("viewerId", query.viewerId());
        List<String> parts = new ArrayList<>();
        parts.add("(" + VISIBLE + ")");
        if (!query.topicIds().isEmpty()) {
            parts.add("""
                    EXISTS (SELECT 1 FROM content_links btl JOIN catalog_items t ON t.id = btl.topic_id
                            WHERE btl.blog_id = b.id AND t.scope = 'BLOG_TOPIC' AND t.is_active
                              AND btl.topic_id IN (:topicIds))""");
            params.addValue("topicIds", query.topicIds());
        }
        if (query.keyword() != null) {
            // Title, content, or the name (vi/ja/en) of a linked place
            parts.add("(" + folded("b.title") + " LIKE :kw OR " + folded("b.content") + " LIKE :kw OR EXISTS ("
                    + "SELECT 1 FROM content_links bpl JOIN places p ON p.id = bpl.place_id "
                    + "WHERE bpl.blog_id = b.id AND p.status = 'ACTIVE' AND (" + folded("p.name_vi") + " LIKE :kw OR "
                    + folded("p.name_ja") + " LIKE :kw OR " + folded("p.name_en") + " LIKE :kw)))");
            params.addValue("kw", "%" + escapeLike(query.keyword()) + "%");
        }
        return String.join(" AND ", parts);
    }

    /**
     * Matches {@link BlogFeedQuery#fold(String)} on the database side: MySQL 8's accent- and case-insensitive
     * collation treats "Phân", "phan" and "PHAN" (and "Đ"/"d") as equal, whatever the column's own collation is.
     */
    private static String folded(String column) {
        return column + " COLLATE utf8mb4_0900_ai_ci";
    }

    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ---------------------------------------------------------------- details for a page of cards

    public Map<Long, List<TopicRef>> topicsOf(Collection<Long> blogIds) {
        Map<Long, List<TopicRef>> result = new HashMap<>();
        if (blogIds.isEmpty()) {
            return result;
        }
        jdbc.query("""
                SELECT btl.blog_id, t.id, t.name FROM content_links btl JOIN catalog_items t ON t.id = btl.topic_id
                WHERE btl.blog_id IN (:ids) AND t.scope = 'BLOG_TOPIC' AND t.is_active
                ORDER BY t.is_other, t.sort_order, t.name""",
                Map.of("ids", blogIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new TopicRef(rs.getLong(2), rs.getString(3)));
                    }
                    return null;
                });
        return result;
    }

    /** Linked places that are still on the map; a merged place shows the place it was merged into. */
    public Map<Long, List<PlaceRef>> placesOf(Collection<Long> blogIds) {
        Map<Long, List<PlaceRef>> result = new HashMap<>();
        if (blogIds.isEmpty()) {
            return result;
        }
        jdbc.query("""
                SELECT bpl.blog_id, shown.id, shown.name_vi, c.name_vi, shown.address, shown.lat, shown.lng, shown.osm_id
                FROM content_links bpl
                JOIN places p ON p.id = bpl.place_id
                JOIN places shown ON shown.id = CASE WHEN p.status = 'MERGED' THEN p.merged_into_id ELSE p.id END
                JOIN place_categories c ON c.id = shown.category_id
                WHERE bpl.blog_id IN (:ids) AND shown.status = 'ACTIVE'
                ORDER BY bpl.blog_id, shown.name_vi, shown.id""",
                Map.of("ids", blogIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        List<PlaceRef> list = result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>());
                        long placeId = rs.getLong(2);
                        if (list.stream().noneMatch(p -> p.id() == placeId)) {
                            list.add(new PlaceRef(placeId, rs.getString(3), rs.getString(4), rs.getString(5),
                                    decimal(rs.getBigDecimal(6)), decimal(rs.getBigDecimal(7)), rs.getString(8)));
                        }
                    }
                    return null;
                });
        return result;
    }

    private static Double decimal(java.math.BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    /**
     * Photos and videos of each post, in the post's order, by the rule of the post page
     * ({@link BlogDetailRepository#media}): deleted or rejected files never; files still being scanned only on the
     * viewer's own post (its author sees them through {@code MediaAccess} too).
     */
    public Map<Long, List<Media>> mediaOf(Collection<Long> blogIds, Long viewerId, String publicBaseUrl) {
        Map<Long, List<Media>> result = new HashMap<>();
        if (blogIds.isEmpty()) {
            return result;
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ids", blogIds)
                .addValue("viewerId", viewerId);
        jdbc.query("""
                SELECT m.blog_id, m.id, m.media_type, m.storage_key, m.mime_type, m.width, m.height
                FROM media m JOIN blogs b ON b.id = m.blog_id
                WHERE m.blog_id IN (:ids) AND m.deleted_at IS NULL
                  AND (m.scan_status = 'PASSED'
                       OR (m.scan_status = 'PROCESSING' AND :viewerId IS NOT NULL AND b.author_id = :viewerId))
                ORDER BY m.blog_id, m.sort_order, m.id""",
                params, (ResultSet rs) -> {
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new Media(rs.getLong(2), rs.getString(3), publicBaseUrl + rs.getString(4),
                                        rs.getString(5), (Integer) rs.getObject(6), (Integer) rs.getObject(7)));
                    }
                    return null;
                });
        return result;
    }

    /** Which of these posts (or questions) the user likes; empty for a guest. */
    public Set<Long> likedBy(Long userId, Collection<Long> blogIds) {
        if (userId == null || blogIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.query("SELECT blog_id FROM interactions WHERE user_id = :userId AND kind = 'LIKE' "
                + "AND blog_id IN (:ids)",
                Map.of("userId", userId, "ids", blogIds), (rs, i) -> rs.getLong(1)));
    }

    /** Ratings of active accounts for these posts (or questions) that have any ({@link Ratings}). */
    public Map<Long, Ratings.Sum> ratingsOf(Collection<Long> blogIds) {
        Map<Long, Ratings.Sum> result = new HashMap<>();
        if (blogIds.isEmpty()) {
            return result;
        }
        jdbc.query("SELECT r.blog_id, COUNT(*), SUM(r.value) FROM interactions r WHERE r.blog_id IN (:ids) "
                        + "AND r.kind = 'RATING' AND " + Ratings.ACTIVE_RATER + " GROUP BY r.blog_id",
                Map.of("ids", blogIds), (ResultSet rs) -> {
                    while (rs.next()) {
                        result.put(rs.getLong(1), new Ratings.Sum(rs.getInt(2), rs.getLong(3)));
                    }
                    return null;
                });
        return result;
    }

    /** Ratings an item needs before its average shows: the Admin setting {@code rating_min_count}, kept within 3–20. */
    public int ratingMinCount() {
        return Ratings.minCount(settings.getInt(SystemSettings.RATING_MIN_COUNT, Ratings.DEFAULT_MIN_COUNT));
    }

    /** Which of these posts (or questions) the user saved ("Đã lưu"); empty for a guest. */
    public Set<Long> savedBy(Long userId, Collection<Long> blogIds) {
        if (userId == null || blogIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.query("SELECT blog_id FROM interactions WHERE user_id = :userId AND kind = 'SAVE' "
                + "AND blog_id IN (:ids)",
                Map.of("userId", userId, "ids", blogIds), (rs, i) -> rs.getLong(1)));
    }

    /** Held identity tags of each user ({@link HeldTags}: the APPROVED rows), oldest grant first. */
    public Map<Long, List<Tag>> tagsOf(Collection<Long> userIds) {
        Map<Long, List<Tag>> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        jdbc.query("SELECT tr.user_id, t.name, t.color FROM " + HeldTags.FROM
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

    // ---------------------------------------------------------------- topics and side statistics

    public List<TopicRef> activeTopics() {
        return jdbc.query("SELECT id, name FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active "
                        + "ORDER BY is_other, sort_order, name",
                (rs, i) -> new TopicRef(rs.getLong(1), rs.getString(2)));
    }

    /** Topics with the most published posts of active accounts. */
    public List<TopicCount> popularTopics(int limit) {
        return jdbc.query("""
                SELECT t.id, t.name, COUNT(*) AS posts FROM content_links btl
                JOIN catalog_items t ON t.id = btl.topic_id JOIN blogs b ON b.id = btl.blog_id
                WHERE t.scope = 'BLOG_TOPIC' AND t.is_active AND b.status = 'PUBLISHED' AND b.blog_type = 'POST' AND %s
                GROUP BY t.id, t.name, t.is_other, t.sort_order
                ORDER BY posts DESC, t.is_other, t.sort_order LIMIT :limit""".formatted(ActiveAuthors.of("b")),
                Map.of("limit", limit), (rs, i) -> new TopicCount(rs.getLong(1), rs.getString(2), rs.getLong(3)));
    }

    /** Authors with the most published posts since {@code since}; ties go to the most recent writer. */
    public List<Map.Entry<Author, Long>> topWriters(Instant since, int limit) {
        return jdbc.query("""
                SELECT u.id, u.display_name, u.avatar_url, COUNT(*) AS posts FROM blogs b JOIN users u ON u.id = b.author_id
                WHERE b.status = 'PUBLISHED' AND b.blog_type = 'POST' AND b.created_at >= :since AND u.status = 'ACTIVE'
                GROUP BY u.id, u.display_name, u.avatar_url
                ORDER BY posts DESC, MAX(b.created_at) DESC LIMIT :limit""",
                Map.of("since", Timestamp.from(since), "limit", limit),
                (rs, i) -> Map.entry(new Author(rs.getLong(1), rs.getString(2), rs.getString(3), List.of()),
                        rs.getLong(4)));
    }

    // ---------------------------------------------------------------- featured posts

    /**
     * Candidate for "Bài nổi bật" (posts only, computed when read by {@link FeaturedPostService}): score = likes + 2 ×
     * comments + the author's rank bonus ({@link Ranks#featuredBonusSql}). Only published comments by active accounts other than the post's author
     * count, so an author cannot push their own
     * post into "Bài nổi bật" by commenting under it ({@code comment_count}, shown on the cards, still counts them);
     * comments of locked or deleted accounts are hidden ({@link ActiveAuthors}) and count nowhere.
     */
    public record Candidate(Long blogId, Long authorId, int score) {
    }

    /** Candidates since {@code since} with at least {@code minScore}, best first (newer first on a tie). */
    public List<Candidate> featuredCandidates(Instant since, int minScore) {
        return jdbc.query("""
                SELECT b.id, b.author_id,
                       b.like_count
                         + 2 * (SELECT COUNT(*) FROM comments c
                                WHERE c.blog_id = b.id AND c.status = 'PUBLISHED' AND c.author_id <> b.author_id
                                  AND %s)
                         + %s AS score
                FROM blogs b JOIN users u ON u.id = b.author_id
                WHERE b.status = 'PUBLISHED' AND b.blog_type = 'POST' AND b.created_at >= :since AND u.status = 'ACTIVE'
                HAVING score >= :minScore
                ORDER BY score DESC, b.created_at DESC, b.id DESC""".formatted(ActiveAuthors.of("c"),
                        Ranks.featuredBonusSql("u.points")),   // comment filter first, rank bonus second
                Map.of("since", Timestamp.from(since), "minScore", minScore),
                (rs, i) -> new Candidate(rs.getLong(1), rs.getLong(2), rs.getInt(3)));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
