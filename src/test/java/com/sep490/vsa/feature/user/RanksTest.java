package com.sep490.vsa.feature.user;

import com.sep490.vsa.feature.user.Ranks.Rank;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ranks as a code constant (block K2, V36): exactly the rows the {@code ranks} table held (V1 seed), the same rank
 * for any number of points as {@code ORDER BY min_points DESC} + first reached, and the featured bonus SQL that replaces
 * {@code COALESCE((SELECT MAX(r.featured_bonus) FROM ranks r WHERE r.min_points <= p), 0)}. The same SQL is evaluated
 * by MySQL against the real table in {@code db.QuestPointsMigrationFlowTest}.
 */
class RanksTest {

    @Test
    void theRanksAreTheRowsOfTheV1Seed() {
        assertThat(Ranks.ALL).containsExactly(
                new Rank("Người mới", 0, 0),
                new Rank("Người chỉ đường", 100, 5),
                new Rank("Senpai tin cậy", 300, 10));
        assertThat(Ranks.highestFirst()).extracting(Rank::name)
                .containsExactly("Senpai tin cậy", "Người chỉ đường", "Người mới");
        assertThat(Ranks.DEFAULT_NAME).isEqualTo("Người mới");
    }

    @Test
    void theRankOfAnyNumberOfPoints() {
        Map<Integer, String> expected = Map.of(0, "Người mới", 99, "Người mới", 100, "Người chỉ đường",
                299, "Người chỉ đường", 300, "Senpai tin cậy", 10_000, "Senpai tin cậy");
        expected.forEach((points, name) -> {
            assertThat(Ranks.nameOf(points)).as("%d points", points).isEqualTo(name);
            assertThat(Ranks.nameOrDefault(points)).as("%d points", points).isEqualTo(name);
            assertThat(Ranks.of(points)).as("%d points", points).map(Rank::name).contains(name);
        });
        // Below the lowest rank (negative points, never stored): none, or the default for the callers that had it
        assertThat(Ranks.of(-1)).isEmpty();
        assertThat(Ranks.nameOf(-1)).isNull();
        assertThat(Ranks.nameOrDefault(-1)).isEqualTo("Người mới");
        assertThat(Ranks.nameOf(Integer.MIN_VALUE)).isNull();
        assertThat(Ranks.nameOf(Integer.MAX_VALUE)).isEqualTo("Senpai tin cậy");
    }

    @Test
    void theFeaturedBonusSqlIsOneCaseHighestThresholdFirst() {
        assertThat(Ranks.featuredBonusSql("u.points"))
                .isEqualTo("(CASE WHEN u.points >= 300 THEN 10 WHEN u.points >= 100 THEN 5 WHEN u.points >= 0 THEN 0"
                        + " ELSE 0 END)");
    }

    @Test
    void theFeaturedBonusSqlGivesWhatTheMaxOfTheTableGaveAroundEveryThreshold() {
        for (Rank rank : Ranks.ALL) {
            for (int points : List.of(rank.minPoints() - 1, rank.minPoints(), rank.minPoints() + 1)) {
                assertThat(evaluate(Ranks.featuredBonusSql("p"), points)).as("%d points", points)
                        .isEqualTo(maxOfTheTable(points));
            }
        }
        for (int points : List.of(Integer.MIN_VALUE, -1, 10_000, Integer.MAX_VALUE)) {
            assertThat(evaluate(Ranks.featuredBonusSql("p"), points)).as("%d points", points)
                    .isEqualTo(maxOfTheTable(points));
        }
    }

    /** {@code COALESCE((SELECT MAX(r.featured_bonus) FROM ranks r WHERE r.min_points <= points), 0)}. */
    private static int maxOfTheTable(int points) {
        return Ranks.ALL.stream().filter(r -> r.minPoints() <= points).mapToInt(Rank::featuredBonus).max().orElse(0);
    }

    /**
     * Evaluates the generated {@code (CASE WHEN p >= a THEN x WHEN p >= b THEN y ... ELSE z END)} for one value of
     * {@code p}, the way SQL does: the first branch whose condition holds.
     */
    private static int evaluate(String sql, int points) {
        assertThat(sql).startsWith("(CASE ").endsWith(" END)");
        String body = sql.substring("(CASE ".length(), sql.length() - " END)".length());
        String[] elseSplit = body.split(" ELSE ");
        for (String branch : elseSplit[0].split("(?= WHEN )|^WHEN ")) {
            String b = branch.trim();
            if (b.isEmpty()) {
                continue;
            }
            b = b.startsWith("WHEN ") ? b.substring(5) : b;
            String[] parts = b.split(" THEN ");
            int threshold = Integer.parseInt(parts[0].substring(parts[0].indexOf(">=") + 2).trim());
            if (points >= threshold) {
                return Integer.parseInt(parts[1].trim());
            }
        }
        return Integer.parseInt(elseSplit[1].trim());
    }
}
