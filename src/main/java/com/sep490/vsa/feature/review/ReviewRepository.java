package com.sep490.vsa.feature.review;

import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.moderation.hold.HoldGate;
import com.sep490.vsa.feature.moderation.hold.HoldRepository;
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
 * Plain SQL on {@code reviews}, their files ({@code media} rows with a {@code review_id}) and the daily counters of new
 * accounts ({@code usage_counters} through {@link UsageCounters}).
 */
@Repository
public class ReviewRepository {

    private final JdbcTemplate jdbc;

    public ReviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- author and place

    public record Account(long id, String role, String status, Instant createdAt) {
    }

    public Optional<Account> account(long userId) {
        return jdbc.query("SELECT id, role, status, created_at FROM users WHERE id = ? AND deleted_at IS NULL",
                (rs, i) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()),
                userId).stream().findFirst();
    }

    public String displayName(long userId) {
        return jdbc.queryForObject("SELECT display_name FROM users WHERE id = ?", String.class, userId);
    }

    public record PlaceRef(long id, String name, String status, Long mergedIntoId) {
    }

    public Optional<PlaceRef> place(long placeId) {
        return jdbc.query("SELECT id, name_vi, status, merged_into_id FROM places WHERE id = ?",
                (rs, i) -> new PlaceRef(rs.getLong(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4)),
                placeId).stream().findFirst();
    }

    /** The user's review of the place (any status but REMOVED: a removed review waits for an appeal). */
    public Optional<Long> reviewOf(long placeId, long authorId) {
        return jdbc.query("SELECT id FROM reviews WHERE place_id = ? AND author_id = ? AND status <> 'REMOVED'",
                (rs, i) -> rs.getLong(1), placeId, authorId).stream().findFirst();
    }

    /** True when the user has any review of the place, even a REMOVED one (the UNIQUE key counts it too). */
    public boolean anyReviewOf(long placeId, long authorId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE place_id = ? AND author_id = ?",
                Integer.class, placeId, authorId);
        return n != null && n > 0;
    }

    // ------------------------------------- daily counters in usage_counters (the DAY row and POSTS shared with posts)

    public record Usage(int posts, int videos) {
    }

    public Usage usage(long userId, LocalDate day) {
        return usage(UsageCounters.read(jdbc, userId, day, UsageCounters.POSTS, UsageCounters.VIDEOS));
    }

    /**
     * Today's counters, locked until the transaction ends (the member's DAY row first, then these counters): two
     * reviews sent at once cannot both slip through.
     */
    public Usage lockUsage(long userId, LocalDate day) {
        return usage(UsageCounters.lockDayAndCounters(jdbc, userId, day, UsageCounters.POSTS, UsageCounters.VIDEOS));
    }

    /** Counts a new review and a video; 0 adds nothing. After {@link #lockUsage} in the same transaction. */
    public void addUsage(long userId, LocalDate day, int posts, int videos) {
        UsageCounters.add(jdbc, userId, day, UsageCounters.POSTS, posts);
        UsageCounters.add(jdbc, userId, day, UsageCounters.VIDEOS, videos);
    }

    private static Usage usage(Map<String, Integer> counters) {
        return new Usage(counters.get(UsageCounters.POSTS), counters.get(UsageCounters.VIDEOS));
    }

    // ---------------------------------------------------------------- reviews

    public long insert(long authorId, long placeId, int rating, String content, String status, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        Timestamp at = Timestamp.from(now);
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO reviews (author_id, place_id, rating, content, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, authorId);
            ps.setLong(2, placeId);
            ps.setInt(3, rating);
            ps.setString(4, content);
            ps.setString(5, status);
            ps.setTimestamp(6, at);
            ps.setTimestamp(7, at);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public record ReviewRow(long id, long authorId, Long placeId, int rating, String content, String status) {
    }

    /**
     * @param lock {@code SELECT … FOR UPDATE}, for edits, deletes and publishing (READ COMMITTED). The place is locked
     *             first, shared: a new status needs that lock anyway (the foreign key lies on idx_reviews_place, which
     *             holds the status), and a Moderator who rejects a pin or merges places locks the place, then its reviews
     */
    public Optional<ReviewRow> review(long reviewId, boolean lock) {
        if (lock) {
            jdbc.queryForList("SELECT p.id FROM reviews r JOIN places p ON p.id = r.place_id WHERE r.id = ? FOR SHARE OF p",
                    Long.class, reviewId);
        }
        return jdbc.query("SELECT id, author_id, place_id, rating, content, status FROM reviews WHERE id = ?"
                        + (lock ? " FOR UPDATE" : ""),
                (rs, i) -> new ReviewRow(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getInt(4),
                        rs.getString(5), rs.getString(6)),
                reviewId).stream().findFirst();
    }

    public void update(long reviewId, int rating, String content, String status, Instant now) {
        jdbc.update("""
                UPDATE reviews SET rating = ?, content = ?, status = ?, is_edited = TRUE, updated_at = ?
                WHERE id = ?""", rating, content, status, Timestamp.from(now), reviewId);
    }

    public void delete(long reviewId) {
        jdbc.update("DELETE FROM reviews WHERE id = ?", reviewId);
    }

    public boolean setStatus(long reviewId, String from, String to) {
        return jdbc.update("UPDATE reviews SET status = ?, updated_at = updated_at WHERE id = ? AND status = ?",
                to, reviewId, from) > 0;
    }

    public String status(long reviewId) {
        return jdbc.query("SELECT status FROM reviews WHERE id = ?", (rs, i) -> rs.getString(1), reviewId)
                .stream().findFirst().orElse(null);
    }

    /**
     * Place reviews still PROCESSING since before {@code before}, after id {@code afterId}, oldest first (picked up by
     * the retry job page by page, so reviews that wait long never keep the others from being looked at). Event reviews
     * are left to {@code EventReviewPublishService}; nothing is done any more for a deleted account.
     */
    public List<Long> processingIds(Instant before, long afterId, int limit) {
        return processingIds(before, afterId, limit, "");
    }

    /**
     * The same in two halves, so reviews that wait for a Moderator for days take no place among the others (V46 only).
     *
     * @param forModerator true = those only a Moderator's decision is missing for, false = all the others
     */
    public List<Long> processingIds(Instant before, long afterId, int limit, boolean forModerator) {
        return processingIds(before, afterId, limit, (forModerator ? "AND " : "AND NOT ")
                + HoldRepository.waitsForModerator(HoldGate.REVIEW, "r.id", "review_id"));
    }

    private List<Long> processingIds(Instant before, long afterId, int limit, String only) {
        return jdbc.query("""
                SELECT r.id FROM reviews r JOIN users u ON u.id = r.author_id
                WHERE r.status = 'PROCESSING' AND r.event_id IS NULL AND r.updated_at < ? AND r.id > ?
                  AND u.status <> 'DELETED' %s
                ORDER BY r.id LIMIT ?""".formatted(only),
                (rs, i) -> rs.getLong(1), Timestamp.from(before), afterId, limit);
    }

    public boolean awarded(long reviewId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM point_transactions WHERE ref_type = 'REVIEW' AND ref_id = ? AND reason = 'REVIEW_CREATED'""",
                Integer.class, reviewId);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- new pin (UC-U19)

    public List<ReviewDtos.PinCategory> categories() {
        return jdbc.query("SELECT id, name_vi, icon FROM place_categories ORDER BY sort_order, id",
                (rs, i) -> new ReviewDtos.PinCategory(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    public int pinsToday(long userId, LocalDate day) {
        return UsageCounters.read(jdbc, userId, day, UsageCounters.PINS).get(UsageCounters.PINS);
    }

    /** Today's pins, the member's DAY row and the PINS counter locked until the transaction ends. */
    public int lockPins(long userId, LocalDate day) {
        return UsageCounters.lockDayAndCounters(jdbc, userId, day, UsageCounters.PINS).get(UsageCounters.PINS);
    }

    /** Counts a new pin. After {@link #lockPins} in the same transaction. */
    public void addPin(long userId, LocalDate day) {
        UsageCounters.add(jdbc, userId, day, UsageCounters.PINS, 1);
    }

    public record NearPlace(long id, String nameVi, String nameJa, String nameEn, String categoryName, double lat,
                            double lng) {
    }

    /** Approved places in a box of about {@code metres} around the point (the caller measures the real distance). */
    public List<NearPlace> activeAround(double lat, double lng, double metres) {
        double dLat = metres / 111_320;
        double dLng = metres / (111_320 * Math.max(0.1, Math.cos(Math.toRadians(lat))));
        return jdbc.query("""
                SELECT p.id, p.name_vi, p.name_ja, p.name_en, c.name_vi, p.lat, p.lng
                FROM places p JOIN place_categories c ON c.id = p.category_id
                WHERE p.status = 'ACTIVE' AND p.lat BETWEEN ? AND ? AND p.lng BETWEEN ? AND ?""",
                (rs, i) -> new NearPlace(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getDouble(6), rs.getDouble(7)),
                lat - dLat, lat + dLat, lng - dLng, lng + dLng);
    }

    public boolean categoryExists(String id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM place_categories WHERE id = ?", Integer.class, id);
        return n != null && n > 0;
    }

    /** True for a place with a position outside Japan; an old Google place without a position does not count. */
    public boolean outsideJapan(long placeId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM places p WHERE p.id = ? AND p.lat IS NOT NULL AND p.lng IS NOT NULL
                  AND NOT (%s)""".formatted(com.sep490.vsa.feature.area.AreaService.PLACE_IN_JAPAN),
                Integer.class, placeId);
        return n != null && n > 0;
    }

    /** The member holds the top rank ("Senpai tin cậy", 300 points), whose new pins need no Moderator. */
    public int points(long userId) {
        Integer points = jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
        return points == null ? 0 : points;
    }

    /**
     * How many of this member's pins went on the map without a Moderator between {@code from} and {@code to} (a Japan
     * day): "AUTO" now, "TOP_RANK" for the rule before it (their PIN_APPROVED rows in {@code activity_logs}, block K5).
     */
    public int autoApprovedBetween(long userId, Instant from, Instant to) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs
                WHERE actor_id = ? AND action = 'PIN_APPROVED' AND target_type = 'PLACE'
                  AND created_at >= ? AND created_at < ?
                  AND JSON_UNQUOTE(JSON_EXTRACT(history_detail, '$.via')) IN ('AUTO', 'TOP_RANK')""",
                Integer.class, userId, Timestamp.from(from), Timestamp.from(to));
        return n == null ? 0 : n;
    }

    /**
     * A pin approved by the Moderators' rule ({@code pin_auto_*} settings) goes on the map at once; no Moderator took
     * part, so reviewed_by stays empty and the history says "via AUTO" (the PIN_APPROVED row PinService writes).
     */
    public void approveOwnPin(long placeId, Instant now) {
        Timestamp at = Timestamp.from(now);
        jdbc.update("UPDATE places SET status = 'ACTIVE', reviewed_at = ?, updated_at = ? WHERE id = ?", at, at, placeId);
    }

    /**
     * The community pin, PENDING until a Moderator approves it (only its author sees it meanwhile); {@code areaId}
     * worked out before the transaction ({@code AreaService.areaIdAt}).
     */
    public long insertPin(long userId, String nameVi, String nameJa, String nameEn, String categoryId, String address,
                          double lat, double lng, Long areaId, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        Timestamp at = Timestamp.from(now);
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO places (name_vi, name_ja, name_en, category_id, address, lat, lng, area_id, source,
                                        status, created_by, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'USER', 'PENDING', ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, nameVi);
            ps.setString(2, nameJa);
            ps.setString(3, nameEn);
            ps.setString(4, categoryId);
            ps.setString(5, address);
            ps.setBigDecimal(6, java.math.BigDecimal.valueOf(lat).setScale(6, java.math.RoundingMode.HALF_UP));
            ps.setBigDecimal(7, java.math.BigDecimal.valueOf(lng).setScale(6, java.math.RoundingMode.HALF_UP));
            ps.setObject(8, areaId, java.sql.Types.BIGINT);
            ps.setLong(9, userId);
            ps.setTimestamp(10, at);
            ps.setTimestamp(11, at);
            return ps;
        }, key);
        // Its PIN_CREATED row in activity_logs is written by PinService (block K5)
        return key.getKey().longValue();
    }

    // ---------------------------------------------------------------- media

    public record AttachedMedia(long id, String type, String storageKey, String scanStatus) {
    }

    /** Photos and the video of the review that were not deleted, in order. */
    public List<AttachedMedia> media(long reviewId) {
        return jdbc.query("""
                SELECT m.id, m.media_type, m.storage_key, m.scan_status FROM media m
                WHERE m.review_id = ? AND m.deleted_at IS NULL ORDER BY m.sort_order, m.id""",
                (rs, i) -> new AttachedMedia(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                reviewId);
    }

    public List<Long> allMediaIds(long reviewId) {
        return jdbc.query("SELECT id FROM media WHERE review_id = ?", (rs, i) -> rs.getLong(1), reviewId);
    }

    /**
     * Attaches a file {@code MediaService.save} just stored to the review. A file belongs to at most one post or
     * review (V43): one already attached to something is never moved, the review is rolled back instead.
     */
    public void linkMedia(long reviewId, long mediaId, int order) {
        int n = jdbc.update("""
                UPDATE media SET review_id = ?, sort_order = ? WHERE id = ? AND blog_id IS NULL AND review_id IS NULL""",
                reviewId, order, mediaId);
        if (n != 1) {
            throw new IllegalStateException("Media " + mediaId + " is already attached to a post or review");
        }
    }

    public void setMediaOrder(long reviewId, long mediaId, int order) {
        jdbc.update("UPDATE media SET sort_order = ? WHERE id = ? AND review_id = ?",
                order, mediaId, reviewId);
    }

    public void unlinkMedia(long reviewId, List<Long> mediaIds) {
        for (Long id : mediaIds) {
            jdbc.update("UPDATE media SET review_id = NULL WHERE review_id = ? AND id = ?", reviewId, id);
        }
    }
}
