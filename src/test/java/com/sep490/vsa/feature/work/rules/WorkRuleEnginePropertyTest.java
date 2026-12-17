package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Randomized check (fixed seed) of the rolling-window term rule and the vacation rule against a naive recomputation:
 * per-date minutes summed shift by shift, every window summed date by date (O(n·7)), both allocations, the worse kept.
 * Then the conservative property of design §5: every calendar week (whatever its first weekday) whose term minutes go
 * over the limit is reported as an exceeded TERM_WEEK window.
 */
class WorkRuleEnginePropertyTest {

    private static final int LIMIT = 1680;
    private static final int DAY_LIMIT = 480;

    private final WorkRuleEngine engine = new WorkRuleEngine();

    /** Naive per-date numbers of one allocation: [actual, forecast, pending]. */
    private static Map<LocalDate, int[]> naiveDates(WorkContext ctx, Allocation allocation) {
        Map<LocalDate, int[]> out = new HashMap<>();
        for (ShiftSpan shift : ctx.shifts()) {
            ShiftMinutes.perDay(shift.start(), shift.end(), shift.breakMinutes(), allocation).forEach((day, m) -> {
                int[] v = out.computeIfAbsent(day, k -> new int[3]);
                if (shift.kind() == ShiftSpan.Kind.ACTUAL) {
                    v[0] += m;
                }
                v[1] += m;
                if (shift.kind() == ShiftSpan.Kind.PENDING) {
                    v[2] += m;
                }
            });
        }
        return out;
    }

    /** [termActual, termForecast, termPending, termDates] of the window ending on {@code end}. */
    private static int[] naiveWindow(WorkContext ctx, Map<LocalDate, int[]> dates, LocalDate end) {
        int[] out = new int[4];
        for (int k = 0; k < 7; k++) {
            LocalDate day = end.minusDays(k);
            if (ctx.vacations().contains(day)) {
                continue;
            }
            int[] v = dates.getOrDefault(day, new int[3]);
            out[0] += v[0];
            out[1] += v[1];
            out[2] += v[2];
            out[3]++;
        }
        return out;
    }

    private static Severity term(int minutes, int warn) {
        if (minutes > LIMIT) {
            return Severity.LIMIT_EXCEEDED;
        }
        if (minutes == LIMIT) {
            return Severity.LIMIT_REACHED;
        }
        return minutes >= Math.max(1, warn) && warn < LIMIT ? Severity.WARNING : Severity.NORMAL;
    }

    private static Severity day(int minutes) {
        return minutes > DAY_LIMIT ? Severity.LIMIT_EXCEEDED
                : minutes == DAY_LIMIT ? Severity.LIMIT_REACHED : Severity.NORMAL;
    }

    @Test
    void theEngineMatchesANaiveRecomputationAndIsConservative() {
        Random random = new Random(20261215L);
        int windowsChecked = 0;
        int exceededWeeks = 0;
        for (int round = 0; round < 300; round++) {
            LocalDate from = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(800));
            LocalDate to = from.plusDays(random.nextInt(90));
            int warn = random.nextBoolean() ? 1440 : 60 + random.nextInt(1700);
            WorkContext ctx = WorkFixtures.randomContext(random, from.minusDays(8), to.plusDays(8), warn);
            Evaluation e = engine.evaluate(ctx, from, to);
            Map<String, WindowCheck> byKey = new HashMap<>();
            e.checks().forEach(c -> byKey.put(c.key(), c));

            Map<Allocation, Map<LocalDate, int[]>> naive = new EnumMap<>(Allocation.class);
            for (Allocation a : Allocation.values()) {
                naive.put(a, naiveDates(ctx, a));
            }
            for (LocalDate end = from; !end.isAfter(to); end = end.plusDays(1)) {
                windowsChecked++;
                // TERM_WEEK
                int[] s = naiveWindow(ctx, naive.get(Allocation.SPLIT), end);
                int[] d = naiveWindow(ctx, naive.get(Allocation.START_DAY), end);
                WindowCheck check = byKey.get(RuleBook.TERM_WEEK + "|" + end);
                if (s[3] == 0) {
                    assertThat(check).as("no term date on " + end).isNull();
                } else {
                    Severity bySplit = term(s[1], warn);
                    Severity byStartDay = term(d[1], warn);
                    Severity expected = Severity.worse(bySplit, byStartDay);
                    if (expected == Severity.NORMAL) {
                        assertThat(check).as("window ending " + end).isNull();
                    } else {
                        int[] kept = d[1] > s[1] || (d[1] == s[1] && d[0] > s[0]) ? d : s;
                        assertThat(check).as("window ending " + end).isNotNull();
                        assertThat(check.severity()).isEqualTo(expected);
                        assertThat(check.forecastMinutes()).isEqualTo(Math.max(s[1], d[1]));
                        assertThat(check.actualMinutes()).isEqualTo(kept[0]);
                        assertThat(check.actualSeverity()).isEqualTo(term(kept[0], warn));
                        assertThat(check.includesUnconfirmed()).isEqualTo(kept[2] > 0);
                        assertThat(check.allocationSensitive()).isEqualTo(bySplit != byStartDay);
                    }
                }
                // VACATION_DAY
                WindowCheck vacation = byKey.get(RuleBook.VACATION_DAY + "|" + end);
                if (!ctx.vacations().contains(end)) {
                    assertThat(vacation).isNull();
                } else {
                    int splitDay = naive.get(Allocation.SPLIT).getOrDefault(end, new int[3])[1];
                    int startDay = naive.get(Allocation.START_DAY).getOrDefault(end, new int[3])[1];
                    Severity expected = Severity.worse(day(splitDay), day(startDay));
                    if (expected == Severity.NORMAL) {
                        assertThat(vacation).isNull();
                    } else {
                        assertThat(vacation.severity()).isEqualTo(expected);
                        assertThat(vacation.forecastMinutes()).isEqualTo(Math.max(splitDay, startDay));
                    }
                }
            }

            // Conservative property: a calendar week starting on any weekday whose term minutes go over the limit
            // (under either allocation) is an exceeded window ending on its last date (within [end, end + 6]).
            for (DayOfWeek first : DayOfWeek.values()) {
                for (LocalDate end = from; !end.isAfter(to); end = end.plusDays(1)) {
                    LocalDate start = end.minusDays(6);
                    if (start.getDayOfWeek() != first) {
                        continue;
                    }
                    int split = naiveWindow(ctx, naive.get(Allocation.SPLIT), end)[1];
                    int startDay = naiveWindow(ctx, naive.get(Allocation.START_DAY), end)[1];
                    if (Math.max(split, startDay) <= LIMIT) {
                        continue;
                    }
                    exceededWeeks++;
                    LocalDate weekEnd = end;
                    assertThat(e.checks()).as("week " + start + "–" + end).anyMatch(c ->
                            c.ruleCode().equals(RuleBook.TERM_WEEK) && c.severity() == Severity.LIMIT_EXCEEDED
                                    && !c.to().isBefore(start) && !c.to().isAfter(weekEnd.plusDays(6)));
                    assertThat(byKey.get(RuleBook.TERM_WEEK + "|" + end).severity())
                            .isEqualTo(Severity.LIMIT_EXCEEDED);
                    assertThat(e.status()).isEqualTo(Severity.LIMIT_EXCEEDED);
                }
            }

            // capacity agrees with the definition on a few dates
            for (int k = 0; k < 3; k++) {
                LocalDate dayOf = from.plusDays(random.nextInt((int) (to.toEpochDay() - from.toEpochDay()) + 1));
                assertThat(engine.capacity(ctx, dayOf)).isEqualTo(naiveCapacity(ctx, naive, dayOf));
            }
        }
        assertThat(windowsChecked).isGreaterThan(5_000);
        assertThat(exceededWeeks).as("the generator must produce exceeded weeks").isGreaterThan(100);
    }

    private static int naiveCapacity(WorkContext ctx, Map<Allocation, Map<LocalDate, int[]>> naive, LocalDate day) {
        long room = Long.MAX_VALUE;
        for (Allocation a : Allocation.values()) {
            if (ctx.vacations().contains(day)) {
                room = Math.min(room, DAY_LIMIT - naive.get(a).getOrDefault(day, new int[3])[1]);
            } else {
                for (int k = 0; k < 7; k++) {
                    room = Math.min(room, LIMIT - naiveWindow(ctx, naive.get(a), day.plusDays(k))[1]);
                }
            }
        }
        return (int) Math.max(0, room);
    }
}
