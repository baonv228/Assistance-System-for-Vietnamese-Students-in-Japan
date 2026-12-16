package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import com.sep490.vsa.feature.work.rules.RuleBook;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.sep490.vsa.feature.work.income.IncomeFixtures.d;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.on;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.replacing;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.shift;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.version;
import static com.sep490.vsa.feature.work.income.IncomeFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Estimated overtime (BR-W11, D-17): daily beyond 8 h first (the later shifts of a date carry it), then weekly beyond
 * 40 h of regular minutes, Monday–Sunday, START_DAY; never a minute twice.
 */
class OvertimeMinutesTest {

    /** Monday 07/12/2026. */
    private static final LocalDate MON = d("2026-12-07");

    private static final RuleBook RULES = RuleBook.defaults();

    private static Map<Long, Integer> of(List<IncomeShift> shifts) {
        return OvertimeMinutes.of(shifts, RULES);
    }

    /** (a) 09:00–17:00 + 18:00–21:00 on one date: the second shift carries the 180 minutes past 8 h. */
    @Test
    void theLaterShiftOfADateCarriesTheDailyOvertime() {
        List<IncomeShift> shifts = List.of(
                shift(2, 2, "2026-12-08T18:00", "2026-12-08T21:00"),
                shift(1, 1, "2026-12-08T09:00", "2026-12-08T17:00"));
        assertThat(of(shifts)).containsExactly(entry(2L, 180));
        assertThat(OvertimeMinutes.perShift(shifts, RULES)).containsExactly(180, 0);
        // the Javadoc's example: 09:00–14:00 + 15:00–20:00, B has 120
        assertThat(of(List.of(shift(1, 1, "2026-12-08T09:00", "2026-12-08T14:00"),
                shift(2, 2, "2026-12-08T15:00", "2026-12-08T20:00")))).containsExactly(entry(2L, 120));
        // breaks are not work
        assertThat(of(List.of(shift(1, 1, "2026-12-08T09:00", "2026-12-08T18:00", 60, null, Kind.PLANNED))))
                .isEmpty();
    }

    /** (b) Monday–Friday 8 h + Saturday 4 h: Saturday is weekly overtime, no daily. */
    @Test
    void aSaturdayAfterFortyHoursIsWeeklyOvertime() {
        List<IncomeShift> shifts = new ArrayList<>();
        for (int k = 0; k < 5; k++) {
            shifts.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.ACTUAL));
        }
        shifts.add(on(6, 1, MON.plusDays(5), 240, Kind.ACTUAL));
        OvertimeMinutes.Breakdown b = OvertimeMinutes.breakdown(shifts, RULES);
        assertThat(b.daily()).containsOnly(0);
        assertThat(b.weekly()).containsExactly(0, 0, 0, 0, 0, 240);
        assertThat(of(shifts)).containsExactly(entry(6L, 240));

        // the Javadoc's example: Monday–Saturday 7 h a day → Saturday 120 weekly
        List<IncomeShift> seven = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            seven.add(on(k + 1, 1, MON.plusDays(k), 420, Kind.PLANNED));
        }
        assertThat(of(seven)).containsExactly(entry(6L, 120));
    }

    /** (c) One 10-hour day in a week of 5 × 8 h: 120 daily on it, no weekly (the regular minutes are 40 h). */
    @Test
    void aLongDayInsideFortyRegularHoursIsDailyOnly() {
        List<IncomeShift> shifts = new ArrayList<>();
        shifts.add(on(1, 1, MON, 600, Kind.ACTUAL));
        for (int k = 1; k < 5; k++) {
            shifts.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.ACTUAL));
        }
        OvertimeMinutes.Breakdown b = OvertimeMinutes.breakdown(shifts, RULES);
        assertThat(b.daily()).containsExactly(120, 0, 0, 0, 0);
        assertThat(b.weekly()).containsOnly(0);
        assertThat(of(shifts)).containsExactly(entry(1L, 120));

        // the Javadoc's other case: Mon–Thu 8 h, Fri 4 h, Sat 10 h → Saturday 120 daily + 240 of the weekly
        List<IncomeShift> week = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            week.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.PLANNED));
        }
        week.add(on(5, 1, MON.plusDays(4), 240, Kind.PLANNED));
        week.add(on(6, 1, MON.plusDays(5), 600, Kind.PLANNED));
        OvertimeMinutes.Breakdown w = OvertimeMinutes.breakdown(week, RULES);
        assertThat(w.daily()[5]).isEqualTo(120);
        assertThat(w.weekly()[5]).isEqualTo(240);
        assertThat(of(week)).containsExactly(entry(6L, 360));
    }

    /** (d) 22:00–07:00 from Sunday into Monday belongs to Sunday's date and week. */
    @Test
    void aNightShiftBelongsToTheWeekOfItsStartDate() {
        List<IncomeShift> shifts = new ArrayList<>();
        for (int k = 0; k < 5; k++) {
            shifts.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.PLANNED));
        }
        shifts.add(shift(6, 1, "2026-12-13T22:00", "2026-12-14T07:00"));   // Sunday → Monday, 540
        shifts.add(shift(7, 1, "2026-12-14T09:00", "2026-12-14T17:00"));   // next Monday, 480
        OvertimeMinutes.Breakdown b = OvertimeMinutes.breakdown(shifts, RULES);
        assertThat(b.daily()[5]).as("540 on Sunday's date").isEqualTo(60);
        assertThat(b.weekly()[5]).as("its regular 480 past 40 h of the week").isEqualTo(480);
        assertThat(b.daily()[6]).as("Monday holds only its own 480").isZero();
        assertThat(b.weekly()[6]).as("a new week").isZero();
        assertThat(of(shifts)).containsExactly(entry(6L, 540));
        assertThat(OvertimeMinutes.mondayOf(d("2026-12-13"))).isEqualTo(MON);
        assertThat(OvertimeMinutes.mondayOf(d("2026-12-14"))).isEqualTo(d("2026-12-14"));
    }

    /** (e) A rule without a version gives no part. */
    @Test
    void noVersionNoOvertime() {
        List<IncomeShift> shifts = new ArrayList<>();
        for (int k = 0; k < 5; k++) {
            shifts.add(on(k + 1, 1, MON.plusDays(k), 600, Kind.PLANNED));
        }
        assertThat(OvertimeMinutes.of(shifts, without(RuleBook.LABOR_DAY, RuleBook.LABOR_WEEK))).isEmpty();
        // daily only: 120 a date
        assertThat(OvertimeMinutes.perShift(shifts, without(RuleBook.LABOR_WEEK))).containsOnly(120);
        // weekly only: 3,000 regular minutes, Friday goes 600 past 2,400
        assertThat(OvertimeMinutes.perShift(shifts, without(RuleBook.LABOR_DAY))).containsExactly(0, 0, 0, 0, 600);
        // both: 120 daily each, then 2,400 regular minutes, no weekly
        assertThat(OvertimeMinutes.perShift(shifts, RULES)).containsOnly(120);
    }

    /** (f) The actual set (COMPLETED only) and the forecast set (all) give different figures. */
    @Test
    void actualAndForecastSetsDiffer() {
        List<IncomeShift> all = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            all.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.ACTUAL));
        }
        all.add(on(5, 1, MON.plusDays(4), 480, Kind.PLANNED));
        all.add(on(6, 1, MON.plusDays(5), 240, Kind.ACTUAL));
        List<IncomeShift> actual = all.stream().filter(IncomeShift::actual).toList();
        assertThat(of(actual)).as("32 h + 4 h").isEmpty();
        assertThat(of(all)).as("40 h + 4 h").containsExactly(entry(6L, 240));
    }

    @Test
    void eachWeekAndDateUsesItsOwnVersion() {
        // LABOR_WEEK 2,400 until Thursday 10/12 (exclusive), 1,200 from then: the week of 07/12 keeps Monday's 2,400
        RuleBook book = replacing(RuleBook.LABOR_WEEK,
                version(RuleBook.LABOR_WEEK, "2000-01-01", "2026-12-10", 2400, null, null),
                version(RuleBook.LABOR_WEEK, "2026-12-10", null, 1200, null, null));
        List<IncomeShift> shifts = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            shifts.add(on(k + 1, 1, MON.plusDays(k), 480, Kind.PLANNED));        // 1,920 in the week of 07/12
        }
        for (int k = 0; k < 3; k++) {
            shifts.add(on(k + 11, 1, MON.plusDays(7 + k), 480, Kind.PLANNED));   // 1,440 in the week of 14/12
        }
        assertThat(OvertimeMinutes.of(shifts, book)).containsExactly(entry(13L, 240));

        // LABOR_DAY 480 until 09/12, 300 from then: 08/12 nothing, 09/12 180
        RuleBook days = replacing(RuleBook.LABOR_DAY,
                version(RuleBook.LABOR_DAY, "2000-01-01", "2026-12-09", 480, null, null),
                version(RuleBook.LABOR_DAY, "2026-12-09", null, 300, null, null));
        assertThat(OvertimeMinutes.of(List.of(on(1, 1, d("2026-12-08"), 480, Kind.PLANNED),
                on(2, 1, d("2026-12-09"), 480, Kind.PLANNED)), days)).containsExactly(entry(2L, 180));
    }

    @Test
    void shiftsAreWalkedByStartThenId() {
        // two shifts starting together (two places, e.g. simulated): the lower id first
        List<IncomeShift> shifts = List.of(
                shift(7, 2, "2026-12-08T09:00", "2026-12-08T14:00"),
                shift(3, 1, "2026-12-08T09:00", "2026-12-08T14:00"));
        assertThat(OvertimeMinutes.of(shifts, RULES)).containsExactly(entry(7L, 120));
        // the given order does not matter
        assertThat(OvertimeMinutes.of(List.of(shifts.get(1), shifts.get(0)), RULES)).containsExactly(entry(7L, 120));
        // shifts sharing an id add up in the map, and stay apart in perShift
        List<IncomeShift> simulated = List.of(
                shift(0, 1, "2026-12-08T09:00", "2026-12-08T17:00"),
                shift(0, 1, "2026-12-08T18:00", "2026-12-08T20:00"),
                shift(0, 1, "2026-12-08T20:00", "2026-12-08T21:00"));
        assertThat(OvertimeMinutes.of(simulated, RULES)).containsExactly(entry(0L, 180));
        assertThat(OvertimeMinutes.perShift(simulated, RULES)).containsExactly(0, 120, 60);
    }

    @Test
    void edges() {
        assertThat(OvertimeMinutes.of(List.of(), RULES)).isEmpty();
        assertThat(OvertimeMinutes.perShift(List.of(), RULES)).isEmpty();
        // a 24-hour shift: 1,440 − 60 break = 1,380, 900 past 8 h
        IncomeShift day = shift(1, 1, "2026-12-08T09:00", "2026-12-09T09:00", 60, null, Kind.PLANNED);
        assertThat(OvertimeMinutes.of(List.of(day), RULES)).containsExactly(entry(1L, 900));
        // a week across two months and years: Mon 28/12/2026 … Sun 03/01/2027
        List<IncomeShift> newYear = new ArrayList<>();
        for (int k = 0; k < 7; k++) {
            newYear.add(on(k + 1, 1, d("2026-12-28").plusDays(k), 360, Kind.PLANNED));
        }
        // 2,520 in the week, Sunday 03/01 has 120 past 2,400
        assertThat(OvertimeMinutes.of(newYear, RULES)).containsExactly(entry(7L, 120));
    }

    /**
     * Random shifts over a few weeks: 0 ≤ overtime ≤ worked per shift; per date the daily part is max(0, total − 480);
     * per week the weekly part is max(0, regular − 2,400) and the week's overtime is at least max(0, total − 2,400);
     * Σ overtime ≤ Σ worked; daily and weekly never take the same minute.
     */
    @Test
    void propertyNoMinuteIsCountedTwice() {
        Random random = new Random(17L);
        int dailySeen = 0;
        int weeklySeen = 0;
        for (int round = 0; round < 400; round++) {
            LocalDate lo = d("2026-01-05").plusDays(random.nextInt(700));
            int count = random.nextInt(45);
            List<IncomeShift> shifts = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                LocalDateTime start = lo.atStartOfDay().plusMinutes(15L * random.nextInt(35 * 96));
                int duration = 30 + random.nextInt(random.nextInt(8) == 0 ? 1411 : 691);
                int breakMinutes = random.nextInt(3) == 0 ? 0 : random.nextInt(Math.min(91, duration));
                shifts.add(new IncomeShift(i + 1, 1 + random.nextInt(3), start, start.plusMinutes(duration),
                        breakMinutes, null, Kind.values()[random.nextInt(3)]));
            }
            OvertimeMinutes.Breakdown b = OvertimeMinutes.breakdown(shifts, RULES);
            int[] total = OvertimeMinutes.perShift(shifts, RULES);
            Map<Long, Integer> byId = OvertimeMinutes.of(shifts, RULES);
            long sumOvertime = 0;
            long sumWorked = 0;
            Map<LocalDate, int[]> dates = new HashMap<>();    // [worked, daily]
            Map<LocalDate, int[]> weeks = new HashMap<>();    // [worked, regular, weekly, overtime]
            for (int i = 0; i < shifts.size(); i++) {
                IncomeShift s = shifts.get(i);
                int worked = s.minutes();
                assertThat(b.daily()[i]).isGreaterThanOrEqualTo(0);
                assertThat(b.weekly()[i]).isGreaterThanOrEqualTo(0);
                assertThat(total[i]).isEqualTo(b.daily()[i] + b.weekly()[i]).isBetween(0, worked);
                assertThat(byId.getOrDefault(s.id(), 0)).isEqualTo(total[i]);
                sumOvertime += total[i];
                sumWorked += worked;
                int[] date = dates.computeIfAbsent(s.startDate(), k -> new int[2]);
                date[0] += worked;
                date[1] += b.daily()[i];
                LocalDate monday = s.startDate().with(java.time.temporal.TemporalAdjusters
                        .previousOrSame(DayOfWeek.MONDAY));
                int[] week = weeks.computeIfAbsent(monday, k -> new int[4]);
                week[0] += worked;
                week[1] += worked - b.daily()[i];
                week[2] += b.weekly()[i];
                week[3] += total[i];
            }
            assertThat(sumOvertime).isLessThanOrEqualTo(sumWorked);
            for (Map.Entry<LocalDate, int[]> date : dates.entrySet()) {
                assertThat(date.getValue()[1]).as("daily part of " + date.getKey())
                        .isEqualTo(Math.max(0, date.getValue()[0] - 480));
                if (date.getValue()[1] > 0) {
                    dailySeen++;
                }
            }
            for (Map.Entry<LocalDate, int[]> week : weeks.entrySet()) {
                int[] w = week.getValue();
                assertThat(w[2]).as("weekly part of the week of " + week.getKey())
                        .isEqualTo(Math.max(0, w[1] - 2400));
                assertThat(w[3]).as("overtime of the week of " + week.getKey())
                        .isGreaterThanOrEqualTo(Math.max(0, w[0] - 2400));
                if (w[2] > 0) {
                    weeklySeen++;
                }
            }
        }
        assertThat(dailySeen).as("the generator must reach daily overtime").isGreaterThan(200);
        assertThat(weeklySeen).as("the generator must reach weekly overtime").isGreaterThan(50);
    }
}
