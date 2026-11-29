package com.sep490.vsa.feature.blog;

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
     */
    public record BlogCard(Long id, String type, String status, boolean pinned, boolean answered, String title,
                           String excerpt, Author author, List<TopicRef> topics, List<PlaceRef> places,
                           int likeCount, int commentCount, Instant createdAt, List<Media> media, boolean liked,
                           boolean saved) {
    }

    /**
     * @param filtered true when a keyword or topic filter is applied; the page uses it to choose
     *                 between "no posts yet" (MSG32) and "no posts match" (MSG33)
     */
    public record BlogPage(List<BlogCard> items, int page, int size, long totalItems, int totalPages,
                           boolean filtered) {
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
