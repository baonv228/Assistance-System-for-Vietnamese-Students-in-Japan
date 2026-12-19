package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.text.VietnameseText;

import java.util.List;
import java.util.Locale;

/**
 * Validated filters of the Blog Feed (SRS 6.1). The feed lists posts only (blog_type POST); questions have
 * their own list in feature/qa.
 *
 * @param keyword  search text already folded by {@link #fold(String)}; null when there is no search
 * @param topicIds selected topics (a post matches when it has at least one of them); empty = all topics
 * @param viewerId signed-in user, so they also see their own posts still in PROCESSING; null for a guest
 * @param stars    "Lọc theo số sao" (user request 17/12/2026): only posts whose shown average rounds half up to this
 *                 many stars ({@link Ratings#roundedStars(Double)}: 4.5 counts as 5, 4.4 as 4), so only posts with at
 *                 least {@code rating_min_count} ratings; null = every post
 */
public record BlogFeedQuery(String keyword, List<Long> topicIds, Sort sort, int page, int size, Long viewerId,
                            Integer stars) {

    public static final int KEYWORD_MAX = 100;
    public static final int DEFAULT_SIZE = 10;
    public static final int MAX_SIZE = 30;
    public static final String BAD_STARS = "Số sao để lọc phải là số nguyên từ 1 đến 5.";

    public enum Sort { NEWEST, LIKES, COMMENTS, RATING }

    /** Without the star filter. */
    public BlogFeedQuery(String keyword, List<Long> topicIds, Sort sort, int page, int size, Long viewerId) {
        this(keyword, topicIds, sort, page, size, viewerId, null);
    }

    /** Without the star filter (the site search and the callers written before it). */
    public static BlogFeedQuery of(String q, List<Long> topicIds, String sort, Integer page, Integer size,
                                   Long viewerId) {
        return of(q, topicIds, sort, page, size, viewerId, null);
    }

    /** @param stars the {@code stars} parameter as sent: blank = no filter, else a whole number 1–5 (400 otherwise) */
    public static BlogFeedQuery of(String q, List<Long> topicIds, String sort, Integer page, Integer size,
                                   Long viewerId, String stars) {
        String raw = q == null ? "" : q.strip();
        if (raw.length() > KEYWORD_MAX) {
            throw ApiException.badRequest("Từ khóa tìm kiếm tối đa " + KEYWORD_MAX + " ký tự.");
        }
        String folded = fold(raw);
        return new BlogFeedQuery(
                folded.isEmpty() ? null : folded,
                topicIds == null ? List.of() : topicIds.stream().filter(id -> id != null && id > 0).distinct().toList(),
                parse(Sort.class, sort, Sort.NEWEST),
                page == null ? 0 : Math.max(0, page),
                size == null ? DEFAULT_SIZE : Math.min(MAX_SIZE, Math.max(1, size)),
                viewerId,
                parseStars(stars));
    }

    /**
     * The {@code stars} filter: null or blank = none; otherwise exactly one digit 1–5 (spaces around it allowed).
     * Anything else ("0", "6", "4.5", "05", "bốn") is a 400, so a mistyped link never silently lists every post.
     */
    static Integer parseStars(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String digit = value.strip();
        if (digit.length() != 1 || digit.charAt(0) < '1' || digit.charAt(0) > '5') {
            throw ApiException.badRequest(BAD_STARS);
        }
        return digit.charAt(0) - '0';
    }

    /** True when the list is narrowed by a keyword, topic or number of stars (sorting alone does not count). */
    public boolean filtered() {
        return keyword != null || !topicIds.isEmpty() || stars != null;
    }

    public BlogFeedQuery withTopicIds(List<Long> ids) {
        return new BlogFeedQuery(keyword, ids, sort, page, size, viewerId, stars);
    }

    public BlogFeedQuery withPage(int newPage) {
        return new BlogFeedQuery(keyword, topicIds, sort, newPage, size, viewerId, stars);
    }

    /** The same list with another star filter (null = none): the counts of each number of stars ignore it. */
    public BlogFeedQuery withStars(Integer newStars) {
        return new BlogFeedQuery(keyword, topicIds, sort, page, size, viewerId, newStars);
    }

    /**
     * Lower case without Vietnamese diacritics, single spaces: "Phân loại RÁC  ở Đà" → "phan loai rac o da".
     * The database side gets the same folding (see {@link BlogFeedRepository}), so search ignores accents and case.
     */
    public static String fold(String text) {
        return VietnameseText.fold(text);
    }

    static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Giá trị lọc không hợp lệ: " + value);
        }
    }
}
