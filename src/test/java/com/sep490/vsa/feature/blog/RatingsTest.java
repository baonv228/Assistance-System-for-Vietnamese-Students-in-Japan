package com.sep490.vsa.feature.blog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.blog.BlogDtos.Rating;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rules of {@link Ratings} without Spring: the average rounded to one decimal decides the level (HIGH from 4.0, LOW
 * under 3.0), nothing but the number of ratings shows below {@code rating_min_count} (kept within 3–20), and the stars
 * must be a JSON whole number from 1 to 5 (RT-09).
 */
class RatingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    // ---------------------------------------------------------------- rounding and levels

    @Test
    void anAverageOfThreePointNineFiveIsShownAsFourAndIsHigh() {
        // 19 × 4★ + 1 × 3★ = 79 / 20 = 3.95
        Rating rating = Ratings.of(20, 79, 3, null, new int[] {0, 0, 1, 19, 0});
        assertThat(rating.average()).isEqualTo(4.0);
        assertThat(rating.level()).isEqualTo("HIGH");
    }

    @Test
    void anAverageJustBelowThreePointNineFiveStaysMedium() {
        // 949 × 4★ + 51 × 3★ = 3949 / 1000 = 3.949
        Rating rating = Ratings.of(1000, 3949, 3, null, new int[] {0, 0, 51, 949, 0});
        assertThat(rating.average()).isEqualTo(3.9);
        assertThat(rating.level()).isEqualTo("MEDIUM");
        assertThat(rating.needed()).isZero();               // far past the minimum: never negative
    }

    @Test
    void anAverageOfTwoPointNineFiveIsShownAsThreeAndIsMedium() {
        // 19 × 3★ + 1 × 2★ = 59 / 20 = 2.95
        Rating rating = Ratings.of(20, 59, 3, null, new int[] {0, 1, 19, 0, 0});
        assertThat(rating.average()).isEqualTo(3.0);
        assertThat(rating.level()).isEqualTo("MEDIUM");
    }

    @Test
    void anAverageOfTwoPointNineFourIsShownAsTwoPointNineAndIsLow() {
        // 47 × 3★ + 3 × 2★ = 147 / 50 = 2.94
        Rating rating = Ratings.of(50, 147, 3, null, new int[] {0, 3, 47, 0, 0});
        assertThat(rating.average()).isEqualTo(2.9);
        assertThat(rating.level()).isEqualTo("LOW");
    }

    @Test
    void exactlyFourIsHighAndExactlyThreeIsMedium() {
        Rating four = Ratings.of(3, 12, 3, null, new int[] {0, 0, 0, 3, 0});
        assertThat(four.average()).isEqualTo(4.0);
        assertThat(four.level()).isEqualTo("HIGH");

        Rating three = Ratings.of(3, 9, 3, null, new int[] {0, 0, 3, 0, 0});
        assertThat(three.average()).isEqualTo(3.0);
        assertThat(three.level()).isEqualTo("MEDIUM");

        Rating five = Ratings.of(3, 15, 3, null, new int[] {0, 0, 0, 0, 3});
        assertThat(five.average()).isEqualTo(5.0);
        assertThat(five.level()).isEqualTo("HIGH");

        Rating one = Ratings.of(3, 3, 3, null, new int[] {3, 0, 0, 0, 0});
        assertThat(one.average()).isEqualTo(1.0);
        assertThat(one.level()).isEqualTo("LOW");
    }

    // ---------------------------------------------------------------- threshold

    @Test
    void belowTheMinimumOnlyTheCountAndTheRatingsStillNeededShow() {
        Rating two = Ratings.of(2, 10, 3, 5, new int[] {0, 0, 0, 0, 2});
        assertThat(two.count()).isEqualTo(2);
        assertThat(two.needed()).isEqualTo(1);
        assertThat(two.average()).isNull();
        assertThat(two.level()).isNull();
        assertThat(two.distribution()).isNull();
        assertThat(two.mine()).isEqualTo(5);                 // the rater still sees their own stars

        Rating none = Ratings.of(0, 0, 3, null, new int[] {0, 0, 0, 0, 0});
        assertThat(none.count()).isZero();
        assertThat(none.needed()).isEqualTo(3);
        assertThat(none.average()).isNull();
        assertThat(none.level()).isNull();
        assertThat(none.distribution()).isNull();
        assertThat(none.mine()).isNull();

        Rating four = Ratings.of(4, 4, 5, null, new int[] {4, 0, 0, 0, 0});
        assertThat(four.needed()).isEqualTo(1);
        assertThat(four.average()).isNull();
        assertThat(four.level()).isNull();

        Rating nineteen = Ratings.of(19, 95, 20, null, new int[] {0, 0, 0, 0, 19});
        assertThat(nineteen.needed()).isEqualTo(1);
        assertThat(nineteen.average()).isNull();
        assertThat(nineteen.distribution()).isNull();
    }

    @Test
    void atTheMinimumTheAverageLevelAndBarsShow() {
        Rating three = Ratings.of(3, 13, 3, 4, new int[] {0, 0, 0, 2, 1});
        assertThat(three.count()).isEqualTo(3);
        assertThat(three.needed()).isZero();
        assertThat(three.average()).isEqualTo(4.3);
        assertThat(three.level()).isEqualTo("HIGH");
        assertThat(three.mine()).isEqualTo(4);
        assertThat(three.distribution()).containsExactly(0, 0, 0, 2, 1);

        Rating twenty = Ratings.of(20, 100, 20, null, new int[] {0, 0, 0, 0, 20});
        assertThat(twenty.needed()).isZero();
        assertThat(twenty.average()).isEqualTo(5.0);
        assertThat(twenty.distribution()).containsExactly(0, 0, 0, 0, 20);
    }

    @Test
    void theMinimumCountIsKeptWithinThreeToTwenty() {
        assertThat(Ratings.DEFAULT_MIN_COUNT).isEqualTo(3);
        assertThat(Ratings.MIN_COUNT_FLOOR).isEqualTo(3);
        assertThat(Ratings.MIN_COUNT_CEILING).isEqualTo(20);

        assertThat(Ratings.minCount(1)).isEqualTo(3);
        assertThat(Ratings.minCount(2)).isEqualTo(3);
        assertThat(Ratings.minCount(3)).isEqualTo(3);
        assertThat(Ratings.minCount(5)).isEqualTo(5);
        assertThat(Ratings.minCount(20)).isEqualTo(20);
        assertThat(Ratings.minCount(21)).isEqualTo(20);
        assertThat(Ratings.minCount(0)).isEqualTo(3);
        assertThat(Ratings.minCount(-1)).isEqualTo(3);
        assertThat(Ratings.minCount(Integer.MIN_VALUE)).isEqualTo(3);
        assertThat(Ratings.minCount(Integer.MAX_VALUE)).isEqualTo(20);
    }

    // ---------------------------------------------------------------- helpful ratings for the order of comments

    @Test
    void helpfulRatingsStartAtFourStars() {
        assertThat(Ratings.HELPFUL_FROM).isEqualTo(4);
    }

    @Test
    void aSumWithoutTheHelpfulCountHasNone() {
        Ratings.Sum sum = new Ratings.Sum(4, 17);
        assertThat(sum.count()).isEqualTo(4);
        assertThat(sum.sum()).isEqualTo(17);
        assertThat(sum.helpful()).isZero();
        assertThat(sum).isEqualTo(new Ratings.Sum(4, 17, 0));
    }

    @Test
    void helpfulRatingsCountForTheOrderOnlyOnceTheAverageShows() {
        assertThat(Ratings.helpfulForOrder(null, 3)).as("no rating").isZero();
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(0, 0, 0), 3)).as("count 0").isZero();
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(2, 10, 2), 3)).as("count < min").isZero();
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(3, 9, 2), 3)).as("count == min").isEqualTo(2);
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(7, 30, 5), 3)).as("count > min").isEqualTo(5);
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(4, 20, 4), 5)).as("count < raised min").isZero();
        assertThat(Ratings.helpfulForOrder(new Ratings.Sum(3, 3, 0), 3)).as("only 1★").isZero();
        // The same condition as the average shown on the page
        for (int count = 0; count <= 6; count++) {
            Ratings.Sum sum = new Ratings.Sum(count, 5L * count, count);
            boolean shown = Ratings.fromSum(sum, 4, null).average() != null;
            assertThat(Ratings.helpfulForOrder(sum, 4)).as("count %d", count).isEqualTo(shown ? count : 0);
        }
    }

    // ---------------------------------------------------------------- stars (RT-09)

    @Test
    void wholeJsonNumbersFromOneToFiveAreStars() throws Exception {
        for (int stars = 1; stars <= 5; stars++) {
            assertThat(Ratings.parseStars(stars("{\"stars\":" + stars + "}"))).as("%d", stars).isEqualTo(stars);
        }
    }

    @Test
    void anythingElseIsNoStars() throws Exception {
        List<String> bodies = List.of(
                "{\"stars\":0}",
                "{\"stars\":6}",
                "{\"stars\":-1}",
                "{\"stars\":4.5}",
                "{\"stars\":5.0}",
                "{\"stars\":1e0}",
                "{\"stars\":\"4\"}",
                "{\"stars\":true}",
                "{\"stars\":null}",
                "{\"stars\":[4]}",
                "{\"stars\":{\"value\":4}}",
                "{\"stars\":9999999999}",
                "{\"stars\":99999999999999999999}",
                // 2^32 + 1 and 2^32 + 5: a long cut down to an int would read 1 and 5
                "{\"stars\":4294967297}",
                "{\"stars\":4294967301}");
        for (String body : bodies) {
            assertThat(Ratings.parseStars(stars(body))).as(body).isNull();
        }
    }

    @Test
    void aMissingStarsFieldIsNoStars() throws Exception {
        JsonNode empty = JSON.readTree("{}");
        assertThat(Ratings.parseStars(empty.get("stars"))).isNull();      // Java null
        assertThat(Ratings.parseStars(empty.path("stars"))).isNull();     // MissingNode
        assertThat(Ratings.parseStars((JsonNode) null)).isNull();
    }

    @Test
    void theMessagesAreTheAgreedOnes() {
        assertThat(Ratings.BAD_STARS).isEqualTo("Hãy chọn từ 1 đến 5 sao.");
        assertThat(Ratings.OWN_CONTENT).isEqualTo("Bạn không thể đánh giá nội dung của chính mình.");
        assertThat(Ratings.SAME_MAILBOX)
                .isEqualTo("Một tài khoản khác dùng cùng hộp thư với bạn đã đánh giá nội dung này.");
    }

    /** The "stars" node of a JSON text, as Jackson hands it to the controller. */
    private static JsonNode stars(String json) throws Exception {
        return JSON.readTree(json).get("stars");
    }
}
