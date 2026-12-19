package com.sep490.vsa.feature.user;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * The three ranks of the points ("hạng"), a constant since block K2 (V36, docs/database/rut-gon-50-bang README 4.14):
 * exactly the rows the {@code ranks} table held (V1 seed), which no code ever changed and which the contract step
 * drops. A new threshold, name or featured bonus is a code change and a deploy.
 * <p>
 * Every caller keeps the fallback it had with the table: "Người mới" (post detail, member Home, quest wallet) or
 * {@code null} (events, Map reviews, public profile, Admin account detail) when no rank is reached, which only happens
 * for negative points ({@code users.points} is kept ≥ 0 by {@code PointService}).
 */
public final class Ranks {

    /** One rank: reached from {@code minPoints}; {@code featuredBonus} is added to the "Bài nổi bật" score. */
    public record Rank(String name, int minPoints, int featuredBonus) {
    }

    /** Lowest first, as {@code ORDER BY min_points} read them. */
    public static final List<Rank> ALL = List.of(
            new Rank("Người mới", 0, 0),
            new Rank("Người chỉ đường", 100, 5),
            new Rank("Senpai tin cậy", 300, 10));

    /** The rank shown when none is reached by the table's rule, for the callers that had this fallback. */
    public static final String DEFAULT_NAME = "Người mới";

    private Ranks() {
    }

    /** The highest rank whose {@code minPoints} the points reach; empty below the lowest one. */
    public static Optional<Rank> of(int points) {
        Rank reached = null;
        for (Rank rank : ALL) {
            if (rank.minPoints() <= points && (reached == null || rank.minPoints() > reached.minPoints())) {
                reached = rank;
            }
        }
        return Optional.ofNullable(reached);
    }

    /** The name of {@link #of(int)}, or {@code null} below the lowest rank. */
    public static String nameOf(int points) {
        return of(points).map(Rank::name).orElse(null);
    }

    /** The name of {@link #of(int)}, or {@link #DEFAULT_NAME} below the lowest rank. */
    public static String nameOrDefault(int points) {
        return of(points).map(Rank::name).orElse(DEFAULT_NAME);
    }

    /** Highest first, as {@code ORDER BY min_points DESC} read them. */
    public static List<Rank> highestFirst() {
        List<Rank> ranks = new ArrayList<>(ALL);
        ranks.sort((a, b) -> Integer.compare(b.minPoints(), a.minPoints()));
        return Collections.unmodifiableList(ranks);
    }

    /**
     * SQL giving what {@code COALESCE((SELECT MAX(r.featured_bonus) FROM ranks r WHERE r.min_points <= <points>), 0)}
     * gave: the largest featured bonus among the ranks the points reach, 0 when none. A {@code CASE} with one branch per
     * threshold, highest first, each giving the largest bonus of the ranks at or below it (a running maximum, so it
     * stays right even if a lower rank had the larger bonus). {@code pointsExpr} must be a trusted SQL expression (a
     * column such as {@code u.points}), never user input.
     */
    public static String featuredBonusSql(String pointsExpr) {
        List<Rank> ascending = new ArrayList<>(ALL);
        ascending.sort((a, b) -> Integer.compare(a.minPoints(), b.minPoints()));
        List<String> branches = new ArrayList<>();
        int best = Integer.MIN_VALUE;
        for (Rank rank : ascending) {
            best = Math.max(best, rank.featuredBonus());
            branches.add("WHEN " + pointsExpr + " >= " + rank.minPoints() + " THEN " + best);
        }
        Collections.reverse(branches);
        return "(CASE " + String.join(" ", branches) + " ELSE 0 END)";
    }
}
