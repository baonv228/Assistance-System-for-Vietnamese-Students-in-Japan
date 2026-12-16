package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.rules.RuleBook;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Estimated overtime minutes (BR-W11, D-17). Labour Standards Act art. 32/38: beyond 8 hours a date or 40 hours a week,
 * the hours of every employer added up. Which employer owes the premium depends on the order of the contracts, so the
 * figure is an estimate ("tùy hợp đồng và nơi trả"). Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests; signature fixed):
 * <ol>
 *   <li>Every date counts with START_DAY (a shift belongs to the date it starts on). Shifts sorted by start, then id.</li>
 *   <li><b>Daily</b>: for each date d with a LABOR_DAY limit L on d ({@link RuleBook#limitAt}), walk its shifts in
 *       order adding their worked minutes; the minutes of a shift past L (cumulative) are its daily overtime. The
 *       later shifts of the day carry it (A 09:00–14:00 + B 15:00–20:00, no break: B has 120).</li>
 *   <li><b>Weekly</b>: weeks are Monday–Sunday. For each week with a LABOR_WEEK limit W on its Monday, walk its shifts
 *       in order adding their <i>regular</i> minutes (worked − daily overtime); the regular minutes of a shift past W
 *       (cumulative) are its weekly overtime. A minute is never counted twice (daily first, then weekly on what is
 *       left): Mon–Sat 7 h a day → Saturday has 120 weekly minutes; a 10-hour day inside a 42-hour week of regular
 *       minutes counts 120 daily + its share of weekly.</li>
 *   <li>Overtime of a shift = daily + weekly, 0 ≤ overtime ≤ worked minutes. A rule without a version → that part is
 *       0. The 60-hours-a-month 50 % rate is not modelled (stated in the rule's note).</li>
 * </ol>
 * The caller passes every counted shift of the whole Monday–Sunday weeks it reports on (else the weekly part is too
 * low), and calls it once for the actual set (COMPLETED only) and once for the forecast set (all).
 */
public final class OvertimeMinutes {

    /** Shifts in the order the rules walk them: start, then id (then the given order). */
    static final Comparator<IncomeShift> WALK_ORDER =
            Comparator.comparing(IncomeShift::start).thenComparingLong(IncomeShift::id);

    private OvertimeMinutes() {
    }

    /**
     * Overtime minutes per shift id (shifts with 0 are left out of the map). Shifts sharing an id (e.g. several
     * simulated shifts with id 0) add up under it; {@link #perShift} keeps them apart.
     */
    public static Map<Long, Integer> of(List<IncomeShift> shifts, RuleBook rules) {
        Breakdown breakdown = breakdown(shifts, rules);
        Map<Long, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < shifts.size(); i++) {
            int overtime = breakdown.total(i);
            if (overtime > 0) {
                out.merge(shifts.get(i).id(), overtime, Integer::sum);
            }
        }
        return out;
    }

    /** Overtime minutes of each shift, index for index with {@code shifts}. */
    public static int[] perShift(List<IncomeShift> shifts, RuleBook rules) {
        Breakdown breakdown = breakdown(shifts, rules);
        int[] out = new int[shifts.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = breakdown.total(i);
        }
        return out;
    }

    /** The Monday of the Monday–Sunday week holding the date. */
    public static LocalDate mondayOf(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** Daily and weekly overtime of each shift, index for index with the list given to {@link #breakdown}. */
    record Breakdown(int[] daily, int[] weekly) {

        int total(int index) {
            return daily[index] + weekly[index];
        }
    }

    static Breakdown breakdown(List<IncomeShift> shifts, RuleBook rules) {
        Objects.requireNonNull(shifts, "shifts");
        Objects.requireNonNull(rules, "rules");
        int n = shifts.size();
        int[] daily = new int[n];
        int[] weekly = new int[n];
        List<Integer> order = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing((Integer i) -> shifts.get(i), WALK_ORDER).thenComparingInt(i -> i));

        // Daily: per start date, cumulative worked minutes past the LABOR_DAY limit of that date.
        Map<LocalDate, List<Integer>> byDate = new TreeMap<>();
        for (int i : order) {
            byDate.computeIfAbsent(shifts.get(i).startDate(), k -> new ArrayList<>()).add(i);
        }
        Map<LocalDate, Optional<Integer>> dayLimits = new HashMap<>();
        for (Map.Entry<LocalDate, List<Integer>> date : byDate.entrySet()) {
            Optional<Integer> limit = dayLimits.computeIfAbsent(date.getKey(),
                    d -> rules.limitAt(RuleBook.LABOR_DAY, d));
            if (limit.isEmpty()) {
                continue;
            }
            long cumulative = 0;
            for (int i : date.getValue()) {
                int worked = shifts.get(i).minutes();
                daily[i] = past(cumulative, worked, limit.get());
                cumulative += worked;
            }
        }

        // Weekly: per Monday–Sunday week, cumulative regular minutes (worked − daily) past the LABOR_WEEK limit.
        Map<LocalDate, List<Integer>> byWeek = new TreeMap<>();
        for (int i : order) {
            byWeek.computeIfAbsent(mondayOf(shifts.get(i).startDate()), k -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<LocalDate, List<Integer>> week : byWeek.entrySet()) {
            Optional<Integer> limit = rules.limitAt(RuleBook.LABOR_WEEK, week.getKey());
            if (limit.isEmpty()) {
                continue;
            }
            long cumulative = 0;
            for (int i : week.getValue()) {
                int regular = shifts.get(i).minutes() - daily[i];
                weekly[i] = past(cumulative, regular, limit.get());
                cumulative += regular;
            }
        }
        return new Breakdown(daily, weekly);
    }

    /** Minutes of [before, before + amount) that lie at or past {@code limit}. */
    private static int past(long before, int amount, int limit) {
        long after = before + amount;
        long over = after - Math.max(before, limit);
        return (int) Math.max(0, Math.min(amount, over));
    }
}
