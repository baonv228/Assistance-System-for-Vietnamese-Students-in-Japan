package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * "Lọc theo số sao" without Spring (user request 17/12/2026): {@link Ratings#roundedStars} rounds the shown one-decimal
 * average half up (4.5 → 5 stars, 4.4 → 4), nothing counts before {@code rating_min_count} ratings, and
 * {@link BlogFeedQuery} reads the {@code stars} parameter strictly. The same rule in SQL is checked against the database
 * by {@code StarFilterFlowTest}, the same rule in the pages by {@code src/test/js/star-filter.test.mjs}.
 */
class RatingStarsTest {

    // ---------------------------------------------------------------- the rounding rule

    @ParameterizedTest(name = "{0} → {1} sao")
    @CsvSource({
            "5.0, 5", "4.9, 5", "4.6, 5", "4.5, 5",           // the example of the request: from 4.5 up
            "4.4, 4", "4.0, 4", "3.6, 4", "3.5, 4",           // under 4.5 down (and 3.5 up to 4)
            "3.4, 3", "2.5, 3", "2.4, 2", "1.5, 2", "1.4, 1", "1.0, 1"
    })
    void theShownAverageIsRoundedHalfUp(double average, int stars) {
        assertThat(Ratings.roundedStars(average)).isEqualTo(stars);
    }

    @Test
    void everyTenthFromOneToFiveLandsInTheStarWhoseRangeHoldsIt() {
        for (int tenths = 10; tenths <= 50; tenths++) {
            int stars = Ratings.roundedStars(tenths / 10.0);
            double low = Math.max(1.0, stars - 0.5);
            double high = Math.min(5.0, stars + 0.4);
            assertThat(tenths / 10.0).as("%d tenths", tenths).isBetween(low - 1e-9, high + 1e-9);
        }
    }

    @Test
    void noAverageOrAValueOutsideOneToFiveCountsAsNoStar() {
        assertThat(Ratings.roundedStars((Double) null)).isNull();
        for (double value : new double[] {Double.NaN, 0, 0.94, 5.01, 6, -1, Double.POSITIVE_INFINITY}) {
            assertThat(Ratings.roundedStars(value)).as("%s", value).isNull();
        }
    }

    @Test
    void theStarsOfAnItemShowOnlyFromTheMinimumNumberOfRatings() {
        // 5 + 4 = 9 over 2 ratings: no average shown, so no star (RT-04)
        assertThat(Ratings.roundedStars(2, 9, 3)).isNull();
        assertThat(Ratings.roundedStars(0, 0, 3)).isNull();
        // 5 + 4 + 4 = 13 / 3 = 4.33 → 4.3 → 4
        assertThat(Ratings.roundedStars(3, 13, 3)).isEqualTo(4);
        // 5 + 5 + 4 + 4 = 18 / 4 = 4.5 → 5
        assertThat(Ratings.roundedStars(4, 18, 3)).isEqualTo(5);
        // with the Admin minimum at 5, four ratings are not enough
        assertThat(Ratings.roundedStars(4, 18, 5)).isNull();
    }

    @Test
    void anAverageRoundedToFourPointFiveCountsAsFiveAsThePageShowsIt() {
        // 4.45 is shown as "4,5" (Ratings.of rounds half up to one decimal): the filter puts it under 5 stars
        // 89 / 20 = 4.45
        assertThat(Ratings.of(20, 89, 3, null, null).average()).isEqualTo(4.5);
        assertThat(Ratings.roundedStars(20, 89, 3)).isEqualTo(5);
        // 4449 / 1000 = 4.449 → "4,4" → 4 stars
        assertThat(Ratings.roundedStars(1000, 4449, 3)).isEqualTo(4);
    }

    @Test
    void theWholeNumberArithmeticOfTheSqlAgreesWithJavaForEveryCountAndSum() {
        // blogStarsSql: tenths = (20 × sum + count) DIV (2 × count); stars = (tenths + 5) DIV 10
        for (int count = 3; count <= 300; count++) {
            for (long sum = count; sum <= 5L * count; sum++) {
                long tenths = (20 * sum + count) / (2L * count);
                long sqlStars = (tenths + 5) / 10;
                assertThat(sqlStars).as("count %d, sum %d", count, sum)
                        .isEqualTo((long) Ratings.roundedStars(count, sum, 3));
            }
        }
    }

    @Test
    void theSqlReadsActiveRatersOnlyAndCastsTheSumToAWholeNumber() {
        String sql = Ratings.blogStarsSql();
        assertThat(sql).contains(Ratings.ACTIVE_RATER).contains(":ratingMin").contains("r.blog_id = b.id")
                .contains("CAST(SUM(r.value) AS SIGNED)").contains("r.kind = 'RATING'").contains(" DIV ").doesNotContain("ROUND(").doesNotContain("AVG(");
    }

    // ---------------------------------------------------------------- the stars parameter

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\t"})
    void noStarsParameterMeansNoFilter(String value) {
        BlogFeedQuery query = BlogFeedQuery.of(null, null, null, null, null, null, value);
        assertThat(query.stars()).isNull();
        assertThat(query.filtered()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "2, 2", "3, 3", "4, 4", "5, 5", "' 4 ', 4"})
    void aDigitFromOneToFiveFilters(String value, int stars) {
        BlogFeedQuery query = BlogFeedQuery.of(null, null, null, null, null, null, value);
        assertThat(query.stars()).isEqualTo(stars);
        assertThat(query.filtered()).isTrue();             // the empty list then says "không có bài nào khớp"
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "6", "9", "-1", "4.5", "4,5", "05", "45", "4 5", "bốn", "four", "４", "1e0", "+4"})
    void anythingElseIsABadRequest(String value) {
        assertThatThrownBy(() -> BlogFeedQuery.of(null, null, null, null, null, null, value))
                .isInstanceOf(ApiException.class)
                .hasMessage(BlogFeedQuery.BAD_STARS);
    }

    @Test
    void theStarFilterSurvivesTopicAndPageChangesAndCanBeDropped() {
        BlogFeedQuery query = BlogFeedQuery.of("ramen", List.of(2L), "RATING", 1, 10, 7L, "4");
        assertThat(query.withPage(0).stars()).isEqualTo(4);
        assertThat(query.withTopicIds(List.of()).stars()).isEqualTo(4);
        BlogFeedQuery all = query.withStars(null);
        assertThat(all.stars()).isNull();
        assertThat(all.keyword()).isEqualTo("ramen");
        assertThat(all.topicIds()).containsExactly(2L);
        assertThat(all.sort()).isEqualTo(BlogFeedQuery.Sort.RATING);
        assertThat(all.viewerId()).isEqualTo(7L);
        // the callers written before the filter (site search) keep their six arguments
        assertThat(BlogFeedQuery.of("ramen", null, null, 0, 5, null).stars()).isNull();
        assertThat(new BlogFeedQuery(null, List.of(), BlogFeedQuery.Sort.NEWEST, 0, 10, null).stars()).isNull();
    }

    @Test
    void theCountsAreAlwaysFiveNumbers() {
        assertThat(BlogFeedService.fiveCounts(List.of(1L, 2L, 3L, 4L, 5L))).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(BlogFeedService.fiveCounts(List.of())).containsExactly(0L, 0L, 0L, 0L, 0L);
        assertThat(BlogFeedService.fiveCounts(null)).containsExactly(0L, 0L, 0L, 0L, 0L);
        assertThat(BlogFeedService.fiveCounts(Arrays.asList(1L, null, 3L))).containsExactly(1L, 0L, 3L, 0L, 0L);
        assertThat(BlogFeedService.fiveCounts(List.of(1L, 2L, 3L, 4L, 5L, 6L))).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(new BlogDtos.BlogPage(List.of(), 0, 10, 0, 1, false).starCounts()).containsExactly(0L, 0L, 0L, 0L, 0L);
    }
}
