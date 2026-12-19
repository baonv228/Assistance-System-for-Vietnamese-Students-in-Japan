package com.sep490.vsa.feature.blog;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.BlogDtos.Rating;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * "Đánh giá từ cộng đồng" (user decision 09/12/2026, V31): Members give 1–5 stars to a post, comment, answer or reply
 * of someone else (RATING rows of {@code interactions} since V42, the stars in {@code value}), and pages show the
 * average as what the members think of it: an opinion of the community, never a check of the information by Senpai
 * ơi. Questions are not rated (RT-05); their answers, comments and replies are. The rules, written once for every
 * page and the mobile app:
 * <ul>
 *   <li>Only ratings of ACTIVE accounts count ({@link #ACTIVE_RATER}); the average is never stored.</li>
 *   <li>The average (one decimal) shows only from {@code rating_min_count} ratings (Admin setting, default 3, kept
 *       within {@link #MIN_COUNT_FLOOR}–{@link #MIN_COUNT_CEILING}, "cần chốt"): with one or two ratings a single "1★"
 *       would brand a post "1,0 sao", and the bars would tell what one person gave. Until then the page says how many
 *       ratings are still {@code needed}.</li>
 *   <li>{@code level}: HIGH from 4.0, LOW under 3.0, MEDIUM between ("cần chốt"); read from the rounded average, so
 *       the label agrees with the number shown.</li>
 *   <li>"Đánh giá cao" (list sort): a weighted average, as if every item also had {@link #PRIOR_COUNT} ratings of
 *       {@link #PRIOR_STARS} stars, so three 5★ ratings do not outrank fifty ratings averaging 4.9.</li>
 *   <li>{@code stars} must be a JSON whole number 1–5 ({@link #parseStars}).</li>
 *   <li>One mailbox, one rating per item (RT-02): giving or changing stars is refused when the rater's mailbox
 *       ({@code AuthRules.mailboxOf}: "+tag" dropped, Gmail dots dropped) is the author's ({@link #OWN_CONTENT}) or
 *       another account of that mailbox already rated the item ({@link #SAME_MAILBOX}). Removing one's stars is never
 *       refused for it.</li>
 *   <li>Order of the comments and answers of a post or question ({@code CommentOrder}, decision of 11/12/2026,
 *       {@code docs/contribution/xep-hang-binh-luan.md}): after the best answer, a top-level comment with more
 *       ratings of {@link #HELPFUL_FROM} stars or more comes first, counted only once its average shows
 *       ({@link #helpfulForOrder}); rank, points and likes never count.</li>
 * </ul>
 */
public final class Ratings {

    public static final int DEFAULT_MIN_COUNT = 3;
    /** {@code rating_min_count} below 3 is read as 3 (RT-04: the bars of one or two ratings tell what someone gave). */
    public static final int MIN_COUNT_FLOOR = 3;
    public static final int MIN_COUNT_CEILING = 20;
    static final double HIGH_FROM = 4.0;
    static final double LOW_UNDER = 3.0;
    static final int PRIOR_COUNT = 3;
    static final int PRIOR_STARS = 3;
    /**
     * A rating of this many stars or more counts as "helpful" for the order of comments (BR-CR-01): the 4★ of an
     * answer reads "Đúng và hữu ích" and that of a comment "Bổ sung hữu ích" ({@code static/assets/js/lib/rating.js}).
     */
    static final int HELPFUL_FROM = 4;

    public static final String BAD_STARS = "Hãy chọn từ 1 đến 5 sao.";
    public static final String OWN_CONTENT = "Bạn không thể đánh giá nội dung của chính mình.";
    public static final String SAME_MAILBOX = "Một tài khoản khác dùng cùng hộp thư với bạn đã đánh giá nội dung này.";

    /** Join condition: the rater ({@code user_id}) of the rating row {@code r} is an ACTIVE account. */
    public static final String ACTIVE_RATER =
            "EXISTS (SELECT 1 FROM users ru WHERE ru.id = r.user_id AND ru.status = 'ACTIVE')";

    private Ratings() {
    }

    /**
     * Ratings of active accounts for one item: how many, their stars added up, and how many gave
     * {@link #HELPFUL_FROM} stars or more (read only for the comments of the post page; 0 elsewhere).
     */
    public record Sum(int count, long sum, int helpful) {

        /** Without the helpful count (post cards, one comment after rating it). */
        public Sum(int count, long sum) {
            this(count, sum, 0);
        }
    }

    /**
     * What a comment brings to the order of comments and answers (BR-CR-01..03): its ratings of {@link #HELPFUL_FROM}
     * stars or more, but 0 until its average shows ({@code count >= minCount}, as in {@link #of}), so one or two
     * ratings never move a comment and its place tells nothing the page hides (RT-04).
     *
     * @param sum      the comment's ratings of active accounts, or null when it has none
     * @param minCount {@code rating_min_count} as read ({@link #minCount})
     */
    public static int helpfulForOrder(Sum sum, int minCount) {
        if (sum == null || !(sum.count() > 0 && sum.count() >= minCount)) {
            return 0;
        }
        return sum.helpful();
    }

    /** The rating of the post page: from the number of ratings of each star (stars → ratings), with the bars. */
    public static Rating fromStars(Map<Integer, Integer> stars, int minCount, Integer mine) {
        int[] distribution = new int[5];
        int count = 0;
        long sum = 0;
        for (Map.Entry<Integer, Integer> e : stars.entrySet()) {
            if (validStars(e.getKey()) && e.getValue() != null) {
                distribution[e.getKey() - 1] += e.getValue();
                count += e.getValue();
                sum += (long) e.getKey() * e.getValue();
            }
        }
        return of(count, sum, minCount, mine, distribution);
    }

    /** The rating of a card or a comment, from its sum (none when absent). */
    public static Rating fromSum(Sum sum, int minCount, Integer mine) {
        return sum == null ? of(0, 0, minCount, mine, null) : of(sum.count(), sum.sum(), minCount, mine, null);
    }

    /** The Admin setting kept within 3–20, whatever is stored (a 1 or 2 saved before RT-04 is read as 3). */
    public static int minCount(int setting) {
        return Math.max(MIN_COUNT_FLOOR, Math.min(MIN_COUNT_CEILING, setting));
    }

    /** True for a whole number of stars from 1 to 5. */
    static boolean validStars(Integer stars) {
        return stars != null && stars >= 1 && stars <= 5;
    }

    /**
     * The {@code stars} of a request body, read strictly (RT-09): only a JSON whole number from 1 to 5. A decimal
     * ({@code 4.5}, {@code 5.0}, {@code 1e0}), a text ({@code "4"}), {@code true}, {@code null} or a missing value give
     * null, which the services answer with {@link #BAD_STARS}; Jackson's own leniency (4.9 read as 4, "4" as 4) is
     * left on for every other API.
     */
    public static Integer parseStars(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return null;
        }
        int stars = node.intValue();
        return validStars(stars) ? stars : null;
    }

    /**
     * @param count        ratings of active accounts
     * @param sum          their stars added up
     * @param mine         the viewer's own stars (null: guest, not rated, or a list card)
     * @param distribution ratings giving 1..5 stars (index 0 = 1 star), or null when the page does not show it
     */
    public static Rating of(int count, long sum, int minCount, Integer mine, int[] distribution) {
        boolean shown = count > 0 && count >= minCount;
        Double average = shown ? Math.round(sum * 10.0 / count) / 10.0 : null;
        List<Integer> bars = shown && distribution != null ? Arrays.stream(distribution).boxed().toList() : null;
        return new Rating(average, count, level(average), shown ? 0 : Math.max(0, minCount - count), mine, bars);
    }

    /**
     * "Lọc theo số sao" (user request 17/12/2026): the whole number of stars an average counts as, read from the
     * average as the pages show it (one decimal) and rounded half up, so 4.5 counts as 5 stars and 4.4 as 4 (one star
     * = averages from n − 0.5 to just under n + 0.5). Null when there is no average to show, or it is not one of 1–5.
     * The same rule in the pages: {@code static/assets/js/lib/star-filter.js}.
     */
    public static Integer roundedStars(Double average) {
        if (average == null || average.isNaN() || average < 1 || average > 5) {
            return null;
        }
        long tenths = Math.round(average * 10);
        return (int) Math.floorDiv(tenths + 5, 10);
    }

    /**
     * The stars an item counts as in the filter, from its ratings of active accounts: null until its average shows
     * ({@code count >= minCount}, as in {@link #of}), so the filter never tells what the page hides (RT-04).
     */
    public static Integer roundedStars(int count, long sum, int minCount) {
        return roundedStars(of(count, sum, minCount, null, null).average());
    }

    /**
     * SQL of {@link #roundedStars(int, long, int)} for the {@code blogs} row {@code b}: the stars the post counts as,
     * or NULL while it has fewer than {@code :ratingMin} ratings of active accounts. Whole-number arithmetic only, so
     * MySQL rounds exactly as Java: tenths = round(10 × sum / count) = (20 × sum + count) DIV (2 × count), then stars
     * = (tenths + 5) DIV 10 (never AVG or ROUND, whose decimals could carry 44.99995 over to 45). SUM is cast to a
     * whole number so both DIVs stay integer divisions whatever MySQL's DECIMAL rules are.
     */
    public static String blogStarsSql() {
        return "(SELECT CASE WHEN COUNT(*) >= :ratingMin AND COUNT(*) > 0 THEN ((20 * CAST(SUM(r.value) AS SIGNED) "
                + "+ COUNT(*)) DIV (2 * COUNT(*)) + 5) DIV 10 END FROM interactions r WHERE r.blog_id = b.id "
                + "AND r.kind = 'RATING' AND " + ACTIVE_RATER + ")";
    }

    /** No rating yet. */
    public static Rating none(int minCount) {
        return of(0, 0, minCount, null, null);
    }

    static String level(Double average) {
        if (average == null) {
            return null;
        }
        return average >= HIGH_FROM ? "HIGH" : average < LOW_UNDER ? "LOW" : "MEDIUM";
    }

    /**
     * ORDER BY of "Đánh giá cao" for the {@code blogs} row {@code b}: the weighted average, then the number of ratings,
     * then the newest. Unrated posts sit at {@link #PRIOR_STARS}, above posts rated lower.
     */
    public static String blogOrder() {
        String rated = "FROM interactions r WHERE r.blog_id = b.id AND r.kind = 'RATING' AND " + ACTIVE_RATER;
        return "(SELECT (COALESCE(SUM(r.value), 0) + " + PRIOR_COUNT * PRIOR_STARS + ") / (COUNT(*) + " + PRIOR_COUNT
                + ") " + rated + ") DESC, (SELECT COUNT(*) " + rated + ") DESC, b.created_at DESC, b.id DESC";
    }
}
