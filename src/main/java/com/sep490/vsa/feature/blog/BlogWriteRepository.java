package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.blog.BlogWriteDtos.ScamWarning;
import com.sep490.vsa.feature.blog.BlogWriteDtos.TopicOption;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.moderation.hold.HoldRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
 * SQL for Write Post (UC-11) and for publishing a post once its media is scanned. Plain SQL like the rest of
 * feature/blog: the blog tables have no JPA entities yet.
 */
@Repository
public class BlogWriteRepository {

    /** Posts with this topic that are linked to a place put "!" on the place's pin (BR-13). */
    static final String SCAM_WARNING_TOPIC = "Cảnh báo lừa đảo";

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public BlogWriteRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    // ---------------------------------------------------------------- author

    public record Account(Long id, String role, String status, Instant createdAt) {
    }

    public Optional<Account> account(long userId) {
        return jdbc.query("SELECT id, role, status, created_at FROM users WHERE id = ? AND deleted_at IS NULL",
                (rs, i) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()),
                userId).stream().findFirst();
    }

    // Daily counters of new accounts in usage_counters (POSTS, PINS, VIDEOS; UsageCounters), the member's DAY row
    // locked first. Event reviews count through these methods too (EventReviewService).

    public record Usage(int posts, int pins, int videos) {
    }

    /** Today's counters without locking (for the note on the screen). */
    public Usage usage(long userId, LocalDate day) {
        return usage(UsageCounters.read(jdbc, userId, day, UsageCounters.PINS, UsageCounters.POSTS,
                UsageCounters.VIDEOS));
    }

    /**
     * Today's counters, locked until the transaction ends (the member's DAY row first, then these counters), so two
     * posts sent at the same moment cannot both slip under the limit. The upserts take the row locks directly (no
     * shared-lock upgrade, no deadlock).
     */
    public Usage lockUsage(long userId, LocalDate day) {
        return usage(UsageCounters.lockDayAndCounters(jdbc, userId, day, UsageCounters.PINS, UsageCounters.POSTS,
                UsageCounters.VIDEOS));
    }

    /**
     * The author's users row, locked for writing until the transaction ends. For a post that earns its points in the
     * same transaction: taken before the first row that refers to the author, whose foreign key would only share the
     * row ({@link com.sep490.vsa.feature.user.PointService}: a shared row changed at the end can deadlock).
     */
    public void lockAuthor(long authorId) {
        jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, authorId);
    }

    /** Counts a new post (or review) and a video; 0 adds nothing. After {@link #lockUsage} in the same transaction. */
    public void addUsage(long userId, LocalDate day, int posts, int videos) {
        UsageCounters.add(jdbc, userId, day, UsageCounters.POSTS, posts);
        UsageCounters.add(jdbc, userId, day, UsageCounters.VIDEOS, videos);
    }

    /** Posts and questions the member wrote in [from, to) that still exist (one they deleted gave its points back). */
    public int countPosts(long authorId, Instant from, Instant to) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM blogs WHERE author_id = ? AND created_at >= ? AND created_at < ?",
                Integer.class, authorId, Timestamp.from(from), Timestamp.from(to));
        return n == null ? 0 : n;
    }

    /** @param type POST or QA */
    public record OwnPost(String type, String title, String content) {
    }

    /** The member's posts and questions since {@code since}, newest first; refused ones may be sent again. */
    public List<OwnPost> ownPostsSince(long authorId, Instant since, int limit) {
        return jdbc.query("""
                SELECT blog_type, title, content FROM blogs
                WHERE author_id = ? AND created_at >= ? AND status <> 'REJECTED'
                ORDER BY id DESC LIMIT ?""",
                (rs, i) -> new OwnPost(rs.getString(1), rs.getString(2), rs.getString(3)),
                authorId, Timestamp.from(since), limit);
    }

    private static Usage usage(Map<String, Integer> counters) {
        return new Usage(counters.get(UsageCounters.POSTS), counters.get(UsageCounters.PINS),
                counters.get(UsageCounters.VIDEOS));
    }

    // ---------------------------------------------------------------- topics and places

    public List<TopicOption> activeTopics() {
        return jdbc.query("SELECT id, name, is_other FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active "
                        + "ORDER BY is_other, sort_order, name",
                (rs, i) -> new TopicOption(rs.getLong(1), rs.getString(2), rs.getBoolean(3),
                        SCAM_WARNING_TOPIC.equals(rs.getString(2))));
    }

    public int countActiveTopics(List<Long> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        Integer n = named.queryForObject(
                "SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND id IN (:ids)",
                Map.of("ids", ids), Integer.class);
        return n == null ? 0 : n;
    }

    /**
     * {@link #countActiveTopics} inside the save, read FOR SHARE (primary key order) until the post is saved: a
     * Moderator who hides or deletes a topic at that moment (ModeratorTopicService locks every topic row first) waits
     * for the post and then moves its link to "Khác", or the post sees the change, instead of its link failing on the
     * foreign key. Call it before the post's links are touched.
     */
    public int lockActiveTopics(List<Long> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        return named.queryForList("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND id IN (:ids) "
                        + "ORDER BY id FOR SHARE",
                Map.of("ids", ids), Long.class).size();
    }

    /**
     * Only places that are on the map (approved, not removed or merged) can be linked. The search is PlaceService.
     * <p>
     * A locking read ({@code FOR SHARE}), so it sees the rows as committed now, like
     * {@link com.sep490.vsa.feature.place.PlaceRepository#insertOsmPlace}: when another post saved the same new
     * OpenStreetMap place a moment earlier, the save links that row, which a plain SELECT would not find in this
     * transaction's older snapshot ("Có địa điểm không còn trên bản đồ"). The rows stay share-locked until the post is
     * saved, so a place cannot be removed in between. Outside a transaction (the first check, before the photos are
     * decoded) the lock ends with the statement.
     */
    public int countActivePlaces(List<Long> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        Integer n = named.queryForObject(
                "SELECT COUNT(*) FROM places WHERE status = 'ACTIVE' AND id IN (:ids) FOR SHARE",
                Map.of("ids", ids), Integer.class);
        return n == null ? 0 : n;
    }

    /**
     * Places that have a published "Cảnh báo lừa đảo" post, newest post first. Questions do not count: asking
     * whether a place is a scam is not a warning. A merged place reports the place it was merged into.
     * A post of a locked or deleted account is hidden ({@link ActiveAuthors}) and marks no place.
     * {@code placeId} narrows the list to one place (Place Details card).
     */
    public List<ScamWarning> scamWarnings(Long placeId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("topic", SCAM_WARNING_TOPIC)
                .addValue("placeId", placeId);
        return named.query("""
                SELECT shown.id, b.id, b.title
                FROM blogs b
                JOIN content_links btl ON btl.blog_id = b.id
                JOIN catalog_items t ON t.id = btl.topic_id AND t.scope = 'BLOG_TOPIC' AND t.name = :topic AND t.is_active
                JOIN content_links bpl ON bpl.blog_id = b.id AND bpl.place_id IS NOT NULL
                JOIN places p ON p.id = bpl.place_id
                JOIN places shown ON shown.id = CASE WHEN p.status = 'MERGED' THEN p.merged_into_id ELSE p.id END
                WHERE b.status = 'PUBLISHED' AND b.blog_type = 'POST' AND shown.status = 'ACTIVE' AND %s
                  AND (:placeId IS NULL OR shown.id = :placeId)
                ORDER BY b.created_at DESC, b.id DESC""".formatted(ActiveAuthors.of("b")), params,
                (rs, i) -> new ScamWarning(rs.getLong(1), rs.getLong(2), rs.getString(3)));
    }

    // ---------------------------------------------------------------- new post

    public long insertBlog(long authorId, String type, String title, String content, String status, Instant now) {
        Timestamp at = Timestamp.from(now);
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, authorId);
            ps.setString(2, type);
            ps.setString(3, title);
            ps.setString(4, content);
            ps.setString(5, status);
            ps.setTimestamp(6, at);
            ps.setTimestamp(7, at);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public void linkTopics(long blogId, List<Long> topicIds) {
        for (Long topicId : topicIds) {
            jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", blogId, topicId);
        }
    }

    public void linkPlaces(long blogId, List<Long> placeIds) {
        for (Long placeId : placeIds) {
            jdbc.update("INSERT INTO content_links (blog_id, place_id) VALUES (?, ?)", blogId, placeId);
        }
    }

    /**
     * Attaches a file {@code MediaService.save} just stored to the post. A file belongs to at most one post or review
     * (V43): one already attached to something is never moved, the post is rolled back instead of losing a photo.
     */
    public void linkMedia(long blogId, long mediaId, int sortOrder) {
        int n = jdbc.update("UPDATE media SET blog_id = ?, sort_order = ? WHERE id = ? AND blog_id IS NULL AND review_id IS NULL",
                blogId, sortOrder, mediaId);
        if (n != 1) {
            throw new IllegalStateException("Media " + mediaId + " is already attached to a post or review");
        }
    }

    // ---------------------------------------------------------------- editing a post

    public record EditableBlog(Long id, Long authorId, String type, String status, String title, String content) {
    }

    /** The post as it is now; {@code lock} keeps the row locked until the transaction ends (the save). */
    public Optional<EditableBlog> editableBlog(long blogId, boolean lock) {
        return jdbc.query("SELECT id, author_id, blog_type, status, title, content FROM blogs WHERE id = ?"
                        + (lock ? " FOR UPDATE" : ""),
                (rs, i) -> new EditableBlog(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), blogId).stream().findFirst();
    }

    /** Active topics the post is linked to, in the order of the topic list. */
    public List<Long> topicIds(long blogId) {
        return jdbc.query("""
                SELECT t.id FROM content_links btl JOIN catalog_items t ON t.id = btl.topic_id
                WHERE btl.blog_id = ? AND t.scope = 'BLOG_TOPIC' AND t.is_active ORDER BY t.is_other, t.sort_order, t.name""",
                (rs, i) -> rs.getLong(1), blogId);
    }

    /** @param type IMAGE or VIDEO */
    public record AttachedMedia(Long id, String type, String storageKey, String scanStatus, int sortOrder) {
    }

    /** Photos and video of the post that are not deleted (rejected files are deleted by the scan), in display order. */
    public List<AttachedMedia> attachedMedia(long blogId) {
        return jdbc.query("""
                SELECT m.id, m.media_type, m.storage_key, m.scan_status, m.sort_order
                FROM media m
                WHERE m.blog_id = ? AND m.deleted_at IS NULL ORDER BY m.sort_order, m.id""",
                (rs, i) -> new AttachedMedia(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5)), blogId);
    }

    /** New title and content; the post shows "· đã sửa" from now on. */
    public void updateBlog(long blogId, String title, String content, String status, Instant now) {
        jdbc.update("UPDATE blogs SET title = ?, content = ?, status = ?, is_edited = TRUE, updated_at = ? WHERE id = ?",
                title, content, status, Timestamp.from(now), blogId);
    }

    public void unlinkTopics(long blogId) {
        jdbc.update("DELETE FROM content_links WHERE blog_id = ? AND topic_id IS NOT NULL", blogId);
    }

    public void unlinkPlaces(long blogId) {
        jdbc.update("DELETE FROM content_links WHERE blog_id = ? AND place_id IS NOT NULL", blogId);
    }

    public void unlinkMedia(long blogId, List<Long> mediaIds) {
        if (mediaIds.isEmpty()) {
            return;
        }
        named.update("UPDATE media SET blog_id = NULL WHERE blog_id = :blogId AND id IN (:ids)",
                Map.of("blogId", blogId, "ids", mediaIds));
    }

    public void setMediaOrder(long blogId, long mediaId, int sortOrder) {
        jdbc.update("UPDATE media SET sort_order = ? WHERE id = ? AND blog_id = ?", sortOrder, mediaId, blogId);
    }

    /** True when the post has already earned its points once (they are never paid twice, even after an edit). */
    public boolean postAwarded(long blogId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM point_transactions WHERE ref_type = 'BLOG' AND ref_id = ? AND reason = 'BLOG_CREATED'""",
                Integer.class, blogId);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- publishing after the scan

    public record PendingBlog(Long id, Long authorId, String type, String title, String content, String status) {
    }

    /** Locks the post row so the scan job and the after-commit scan cannot publish it twice. */
    public Optional<PendingBlog> lockBlog(long blogId) {
        return pendingBlog(blogId, " FOR UPDATE");
    }

    /** The post as it is now, without a lock. */
    public Optional<PendingBlog> pendingBlog(long blogId) {
        return pendingBlog(blogId, "");
    }

    private Optional<PendingBlog> pendingBlog(long blogId, String lock) {
        return jdbc.query("SELECT id, author_id, blog_type, title, content, status FROM blogs WHERE id = ?" + lock,
                (rs, i) -> new PendingBlog(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), blogId).stream().findFirst();
    }

    public record MediaState(Long id, String scanStatus) {
    }

    /** Media of the post that is not deleted, in display order. */
    public List<MediaState> mediaStates(long blogId) {
        return jdbc.query("""
                SELECT m.id, m.scan_status FROM media m
                WHERE m.blog_id = ? AND m.deleted_at IS NULL ORDER BY m.sort_order, m.id""",
                (rs, i) -> new MediaState(rs.getLong(1), rs.getString(2)), blogId);
    }

    /** Moves the post from one status to another; false when it was no longer in {@code from}. */
    public boolean setStatus(long blogId, String from, String to) {
        return jdbc.update("UPDATE blogs SET status = ?, updated_at = updated_at WHERE id = ? AND status = ?",
                to, blogId, from) > 0;
    }

    /**
     * One page of the posts still waiting for their scan that were sent before {@code before} (for the retry job), in
     * id order after {@code afterId}: the job walks through all of them page by page, so posts that stay stuck (a
     * missing file, a scanner that keeps failing on them) never keep newer ones from being tried. Nothing is done any
     * more for a deleted account.
     */
    public List<Long> processingBlogIds(Instant before, long afterId, int limit) {
        return processingBlogIds(before, afterId, limit, "");
    }

    /**
     * The same in two halves, so posts that wait for a Moderator for days take no place among the others (V46 only).
     *
     * @param forModerator true = the posts only a Moderator's decision is missing for, false = all the others
     */
    public List<Long> processingBlogIds(Instant before, long afterId, int limit, boolean forModerator) {
        return processingBlogIds(before, afterId, limit, (forModerator ? "AND " : "AND NOT ")
                + HoldRepository.waitsForModerator(HoldGate.BLOG, "b.id", "blog_id"));
    }

    private List<Long> processingBlogIds(Instant before, long afterId, int limit, String only) {
        return jdbc.query("""
                SELECT b.id FROM blogs b JOIN users u ON u.id = b.author_id
                WHERE b.status = 'PROCESSING' AND b.created_at < ? AND b.id > ? AND u.status <> 'DELETED' %s
                ORDER BY b.id LIMIT ?""".formatted(only),
                (rs, i) -> rs.getLong(1), Timestamp.from(before), afterId, limit);
    }
}
