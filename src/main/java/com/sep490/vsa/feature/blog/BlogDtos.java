package com.sep490.vsa.feature.blog;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.BlogDetailDtos.Media;

import java.time.Instant;
import java.util.List;

/** JSON shapes of the Blog Feed screen (UC-09 View Blog List). */
public final class BlogDtos {

    private BlogDtos() {
    }

    public record Tag(String name, String color) {
    }

    public record Author(Long id, String displayName, String avatarUrl, List<Tag> tags) {
    }

    public record TopicRef(Long id, String name) {
    }

    /**
     * A linked place. The position (null for places saved from Google Maps without one) puts it on the small map of
     * the post page (Leaflet + OpenStreetMap tiles). {@code osmId} ("N772389775", null for team, pin and Google places)
     * lets the page link the place on openstreetmap.org.
     */
    public record PlaceRef(Long id, String name, String category, String address, Double lat, Double lng,
                           String osmId) {
    }

    /**
     * One card in the list.
     *
     * @param type   POST (the feed shows posts only; QA questions are listed by feature/qa)
     * @param status PUBLISHED, or PROCESSING when the author views their own post while its media is scanned
     * @param media  photos and videos the viewer may see, in the post's order (the rule of the post page: scan
     *               PASSED, or still scanned on the viewer's own post); the page draws them as a photo grid
     * @param liked  the signed-in viewer likes the post (always false for a guest and in "Bài nổi bật")
     * @param saved  the signed-in viewer saved the post ("Lưu bài viết" / "Bỏ lưu bài viết" in the card's "…" menu;
     *               always false for a guest and in "Bài nổi bật")
     * @param rating the stars members gave the post ({@link Ratings}; no {@code mine} or {@code distribution} on cards)
     */
    public record BlogCard(Long id, String type, String status, boolean pinned, boolean answered, String title,
                           String excerpt, Author author, List<TopicRef> topics, List<PlaceRef> places,
                           int likeCount, int commentCount, Instant createdAt, List<Media> media, boolean liked,
                           boolean saved, Rating rating) {
    }

    /**
     * "Đánh giá từ cộng đồng" of a post, comment, answer or reply: 1–5 stars from Members ({@link Ratings}), what the
     * members think of it, not a check of the information. Questions are not rated (their {@code rating} is null).
     *
     * @param average      mean stars of active accounts, one decimal; null until {@code count} reaches the minimum
     *                     (Admin setting {@code rating_min_count})
     * @param count        ratings of active accounts
     * @param level        HIGH (from 4.0), MEDIUM, LOW (under 3.0); null while {@code average} is null
     * @param needed       ratings still missing before the average shows (0 once it shows)
     * @param mine         the signed-in viewer's own stars; null for a guest, when not rated yet, and on list cards
     * @param distribution how many ratings gave 1, 2, 3, 4 and 5 stars; only on the post page, once the average shows
     */
    public record Rating(Double average, int count, String level, int needed, Integer mine,
                         List<Integer> distribution) {
    }

    /**
     * "Đánh giá": the stars to give. Kept as the JSON value itself, so {@link Ratings#parseStars} can refuse anything
     * but a whole number 1–5 (Jackson would turn 4.9 into 4 and "4" into 4 for an Integer).
     */
    public record RatingRequest(JsonNode stars) {
    }

    /**
     * @param filtered   true when a keyword, topic or star filter is applied; the page uses it to choose
     *                   between "no posts yet" (MSG32) and "no posts match" (MSG33)
     * @param starCounts "Lọc theo số sao": how many posts of the list without its star filter (same search and
     *                   topics) count as 1, 2, 3, 4 and 5 stars (index 0 = 1 star), so the menu shows what each
     *                   choice holds; posts whose average does not show yet count nowhere
     */
    public record BlogPage(List<BlogCard> items, int page, int size, long totalItems, int totalPages,
                           boolean filtered, List<Long> starCounts) {

        /** Without the counts of each number of stars. */
        public BlogPage(List<BlogCard> items, int page, int size, long totalItems, int totalPages, boolean filtered) {
            this(items, page, size, totalItems, totalPages, filtered, List.of(0L, 0L, 0L, 0L, 0L));
        }
    }

    /** @param period WEEK or MONTH; null when no post qualifies */
    public record Featured(String period, List<BlogCard> posts) {
    }

    public record TopicCount(Long id, String name, long postCount) {
    }

    public record Writer(Author author, long postCount) {
    }

    /** Everything on the screen that does not depend on the filters. */
    public record Overview(Featured featured, List<TopicRef> topics, List<TopicCount> popularTopics,
                           List<Writer> topWriters, int topWritersDays) {
    }
}
