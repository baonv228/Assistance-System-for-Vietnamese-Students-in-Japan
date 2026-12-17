package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.LIMIT;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.check;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * TERM_WEEK (BR-W04, BR-W06): 28 hours in any 7 consecutive dates during term, every place added up; the level
 * boundaries with warn 1,440 / limit 1,680, forecast vs actual, the design's 40-hour example, windows across months and
 * years, and the grouping of overlapping windows.
 */
class TermWeekLimitRuleTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    @ParameterizedTest(name = "{0} minutes → {1}")
    @CsvSource({"1439, NORMAL", "1440, WARNING", "1679, WARNING", "1680, LIMIT_REACHED", "1681, LIMIT_EXCEEDED"})
    void levelsAtTheBoundaries(int minutes, Severity expected) {
        Evaluation planned = engine.evaluate(sheet().spread(MON.plusDays(1), minutes, Kind.PLANNED).ctx(), SUN, SUN);
        WindowCheck check = check(planned, RuleBook.TERM_WEEK, SUN);
        assertThat(planned.status()).isEqualTo(expected);
        if (expected == Severity.NORMAL) {
            assertThat(check).isNull();
            assertThat(planned.warnings()).isEmpty();
            return;
        }
        assertThat(check.severity()).isEqualTo(expected);
        assertThat(check.actualSeverity()).as("nothing recorded yet").isEqualTo(Severity.NORMAL);
        assertThat(check.forecastMinutes()).isEqualTo(minutes);
        assertThat(check.actualMinutes()).isZero();
        assertThat(check.limitMinutes()).isEqualTo(LIMIT);
        assertThat(check.from()).isEqualTo(MON);
        assertThat(check.to()).isEqualTo(SUN);
        assertThat(check.includesUnconfirmed()).isFalse();
        assertThat(check.allocationSensitive()).isFalse();
        WorkWarning warning = warnings(planned, RuleBook.TERM_WEEK).get(0);
        assertThat(warning.code()).isEqualTo(WarningTexts.code(RuleBook.TERM_WEEK, expected));
        assertThat(warning.message()).contains("dự kiến");
        assertThat(warning.remainingMinutes()).isEqualTo(Math.max(0, LIMIT - minutes));
        assertThat(warning.exceededMinutes()).isEqualTo(Math.max(0, minutes - LIMIT));

        Evaluation recorded = engine.evaluate(sheet().spread(MON.plusDays(1), minutes, Kind.ACTUAL).ctx(), SUN, SUN);
        WindowCheck actual = check(recorded, RuleBook.TERM_WEEK, SUN);
        assertThat(actual.severity()).isEqualTo(expected);
        assertThat(actual.actualSeverity()).isEqualTo(expected);
        assertThat(actual.actualMinutes()).isEqualTo(minutes);
        assertThat(warnings(recorded, RuleBook.TERM_WEEK).get(0).message()).contains("đã ghi nhận");
    }

    @Test
    void actualSeverityFollowsTheCompletedMinutesAlone() {
        // 1,500 recorded + 200 planned: forecast exceeded, recorded only at WARNING
        Evaluation e = engine.evaluate(sheet().spread(MON.plusDays(1), 1500, Kind.ACTUAL)
                .on(SUN, 200, Kind.PLANNED).ctx(), SUN, SUN);
        WindowCheck check = check(e, RuleBook.TERM_WEEK, SUN);
        assertThat(check.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(check.actualSeverity()).isEqualTo(Severity.WARNING);
        assertThat(check.forecastMinutes()).isEqualTo(1700);
        assertThat(check.actualMinutes()).isEqualTo(1500);
        assertThat(warnings(e, RuleBook.TERM_WEEK).get(0).message()).startsWith("Tổng giờ dự kiến");
    }

    @Test
    void aWarnThresholdAtOrAboveTheLimitNeverWarns() {
        for (int warn : new int[] {1680, 1681, 5000}) {
            assertThat(check(engine.evaluate(sheet().warn(warn).spread(MON, 1679, Kind.PLANNED).ctx(), SUN, SUN),
                    RuleBook.TERM_WEEK, SUN)).as("warn " + warn).isNull();
            assertThat(check(engine.evaluate(sheet().warn(warn).spread(MON, 1680, Kind.PLANNED).ctx(), SUN, SUN),
                    RuleBook.TERM_WEEK, SUN).severity()).isEqualTo(Severity.LIMIT_REACHED);
        }
        // a low threshold warns from there on
        assertThat(check(engine.evaluate(sheet().warn(60).on(MON, 59, Kind.PLANNED).ctx(), SUN, SUN),
                RuleBook.TERM_WEEK, SUN)).isNull();
        assertThat(check(engine.evaluate(sheet().warn(60).on(MON, 60, Kind.PLANNED).ctx(), SUN, SUN),
                RuleBook.TERM_WEEK, SUN).severity()).isEqualTo(Severity.WARNING);
        // a threshold below 1 never turns an empty window into a warning
        assertThat(engine.evaluate(sheet().warn(0).ctx(), MON, SUN).checks()).isEmpty();
    }

    /**
     * Design §5 / [2]: Thu 6 h, Fri 6 h, Sat 8 h, Sun 8 h, Mon 6 h, Tue 6 h. Monday–Sunday weeks would show 28 h then
     * 12 h; the 7 dates Wed–Tue hold 40 h.
     */
    @Test
    void theFortyHourExampleIsCaughtByTheRollingWindow() {
        WorkContext ctx = sheet()
                .on(d("2026-12-10"), 360, Kind.ACTUAL)    // Thu
                .on(d("2026-12-11"), 360, Kind.ACTUAL)    // Fri
                .on(d("2026-12-12"), 480, Kind.ACTUAL)    // Sat
                .on(d("2026-12-13"), 480, Kind.ACTUAL)    // Sun
                .on(d("2026-12-14"), 360, Kind.ACTUAL)    // Mon
                .on(d("2026-12-15"), 360, Kind.ACTUAL)    // Tue
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-07"), d("2026-12-27"));
        // Calendar weeks for comparison: 07–13/12 = 28 h (only reached), 14–20/12 = 12 h
        assertThat(check(e, RuleBook.TERM_WEEK, d("2026-12-13")).severity()).isEqualTo(Severity.LIMIT_REACHED);
        assertThat(check(e, RuleBook.TERM_WEEK, d("2026-12-20"))).isNull();

        WindowCheck worst = check(e, RuleBook.TERM_WEEK, d("2026-12-15"));
        assertThat(worst.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(worst.forecastMinutes()).isEqualTo(2400);
        assertThat(checks(e, RuleBook.TERM_WEEK)).extracting(WindowCheck::to, WindowCheck::forecastMinutes)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-13"), 1680),
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-14"), 2040),
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-15"), 2400),
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-16"), 2400),
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-17"), 2040),
                        org.assertj.core.groups.Tuple.tuple(d("2026-12-18"), 1680));

        List<WorkWarning> term = warnings(e, RuleBook.TERM_WEEK);
        assertThat(term).hasSize(3);
        WorkWarning exceeded = term.get(0);
        assertThat(exceeded.code()).isEqualTo("TERM_WEEK_EXCEEDED");
        assertThat(exceeded.windowCount()).isEqualTo(4);
        assertThat(exceeded.from()).as("the earliest of the worst windows").isEqualTo(d("2026-12-09"));
        assertThat(exceeded.to()).isEqualTo(d("2026-12-15"));
        assertThat(exceeded.forecastMinutes()).isEqualTo(2400);
        assertThat(exceeded.exceededMinutes()).isEqualTo(720);
        assertThat(exceeded.remainingMinutes()).isZero();
        assertThat(exceeded.basis()).isEqualTo("ROLLING_7_DAYS");
        assertThat(exceeded.message()).isEqualTo("Tổng giờ đã ghi nhận của 7 ngày 09–15/12 là 40 giờ, vượt 12 giờ"
                + " so với giới hạn 28 giờ. (4 khoảng 7 ngày liên tiếp ở mức này.)");
        // the reached windows on both sides are not next to each other: two warnings, sorted by date
        assertThat(term.subList(1, 3)).extracting(WorkWarning::code, WorkWarning::to, WorkWarning::windowCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("TERM_WEEK_REACHED", d("2026-12-13"), 1),
                        org.assertj.core.groups.Tuple.tuple("TERM_WEEK_REACHED", d("2026-12-18"), 1));
        assertThat(e.status()).isEqualTo(Severity.LIMIT_EXCEEDED);
    }

    @Test
    void windowsRunAcrossMonthsAndYears() {
        Evaluation newYear = engine.evaluate(sheet().spread(d("2026-12-29"), 1800, Kind.PLANNED).ctx(),
                d("2027-01-02"), d("2027-01-02"));
        WorkWarning warning = warnings(newYear, RuleBook.TERM_WEEK).get(0);
        assertThat(warning.from()).isEqualTo(d("2026-12-27"));
        assertThat(warning.forecastMinutes()).isEqualTo(1800);
        assertThat(warning.message()).isEqualTo("Tổng giờ dự kiến của 7 ngày 27/12/2026–02/01/2027 là 30 giờ, vượt"
                + " 2 giờ so với giới hạn 28 giờ.");

        Evaluation monthEnd = engine.evaluate(sheet().spread(d("2026-11-28"), 1700, Kind.PLANNED).ctx(),
                d("2026-12-02"), d("2026-12-02"));
        assertThat(warnings(monthEnd, RuleBook.TERM_WEEK).get(0).message())
                .startsWith("Tổng giờ dự kiến của 7 ngày 26/11–02/12 là 28 giờ 20 phút");
    }

    @Test
    void placesOfTheSameDateAreAddedUp() {
        WorkContext ctx = sheet()
                .shift(1, "2026-12-15T06:00", "2026-12-15T12:00", 0, Kind.PLANNED)
                .shift(2, "2026-12-15T13:00", "2026-12-15T19:00", 0, Kind.PLANNED)
                .shift(3, "2026-12-15T20:00", "2026-12-15T22:01", 0, Kind.PLANNED)
                .shift(1, "2026-12-16T06:00", "2026-12-16T12:00", 0, Kind.PLANNED)
                .shift(2, "2026-12-16T13:00", "2026-12-16T19:00", 0, Kind.PLANNED)
                .shift(3, "2026-12-16T20:00", "2026-12-16T22:00", 0, Kind.PLANNED)
                .ctx();
        WindowCheck check = check(engine.evaluate(ctx, SUN, SUN), RuleBook.TERM_WEEK, SUN);
        assertThat(check.forecastMinutes()).isEqualTo(1681);
        assertThat(check.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
    }

    @Test
    void groupsBreakOnAGapAndOnAChangeOfLevel() {
        // two exceedances five weeks apart → two warnings; inside each, the level changes at the edges
        WorkContext ctx = sheet()
                .spread(d("2026-12-01"), 1700, Kind.PLANNED)
                .spread(d("2027-01-05"), 1700, Kind.PLANNED)
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-11-25"), d("2027-01-20"));
        List<WorkWarning> exceeded = warnings(e, w -> w.code().equals("TERM_WEEK_EXCEEDED"));
        assertThat(exceeded).hasSize(2);
        assertThat(exceeded).allMatch(w -> w.windowCount() == 3, "windows ending on the last date .. 6 days later");
        assertThat(exceeded.get(0).to()).isEqualTo(d("2026-12-05"));
        assertThat(exceeded.get(1).to()).isEqualTo(d("2027-01-09"));
        // the WARNING window right before each EXCEEDED group (24 h, next date 28 h 20) is a group of its own
        assertThat(warnings(e, w -> w.code().equals("TERM_WEEK_WARNING")))
                .extracting(WorkWarning::to, WorkWarning::windowCount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(d("2026-12-04"), 1),
                        org.assertj.core.groups.Tuple.tuple(d("2027-01-08"), 1));
        assertThat(e.warnings().get(0).code()).isEqualTo("TERM_WEEK_EXCEEDED");
        assertThat(e.warnings().get(0).from()).isEqualTo(d("2026-11-29"));
    }

    @Test
    void pendingMinutesOnTermDatesMarkTheWindow() {
        Evaluation e = engine.evaluate(sheet().spread(MON, 1440, Kind.ACTUAL).on(SUN, 300, Kind.PENDING).ctx(), SUN,
                SUN);
        WindowCheck check = check(e, RuleBook.TERM_WEEK, SUN);
        assertThat(check.includesUnconfirmed()).isTrue();
        assertThat(check.forecastMinutes()).isEqualTo(1740);
        assertThat(check.actualMinutes()).isEqualTo(1440);
        assertThat(warnings(e, RuleBook.TERM_WEEK).get(0).includesUnconfirmed()).isTrue();

        // the same minutes PLANNED (not ended yet) do not
        Evaluation planned = engine.evaluate(sheet().spread(MON, 1440, Kind.ACTUAL).on(SUN, 300, Kind.PLANNED).ctx(),
                SUN, SUN);
        assertThat(check(planned, RuleBook.TERM_WEEK, SUN).includesUnconfirmed()).isFalse();

        // pending minutes on a vacation date of the window do not count for the term window
        Evaluation onVacation = engine.evaluate(sheet().vacation("2026-12-20", "2026-12-31")
                .spread(MON, 1500, Kind.ACTUAL).on(SUN, 300, Kind.PENDING).ctx(), SUN, SUN);
        WindowCheck term = check(onVacation, RuleBook.TERM_WEEK, SUN);
        assertThat(term.forecastMinutes()).isEqualTo(1500);
        assertThat(term.includesUnconfirmed()).isFalse();
    }

    @Test
    void theRuleNeedsTheWholeWindowInItsTotals() {
        TermWeekLimitRule rule = new TermWeekLimitRule();
        assertThat(rule.code()).isEqualTo(RuleBook.TERM_WEEK);
        WorkContext ctx = sheet().spread(MON, 1700, Kind.PLANNED).ctx();
        DayTotals tooShort = DayTotals.of(MON, SUN, ctx.shifts(), Allocation.SPLIT, ctx.vacations());
        assertThatThrownBy(() -> rule.check(ctx, tooShort, Allocation.SPLIT, MON, SUN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(rule.check(ctx, tooShort, Allocation.SPLIT, SUN, SUN)).singleElement()
                .extracting(WindowCheck::forecastMinutes).isEqualTo(1700);
        assertThat(rule.check(ctx, tooShort, Allocation.SPLIT, SUN, SUN.minusDays(1))).isEmpty();
        LocalDate first = MON.minusDays(7);
        DayTotals enough = DayTotals.of(first, SUN.plusDays(7), ctx.shifts(), Allocation.SPLIT, ctx.vacations());
        assertThat(rule.check(ctx, enough, Allocation.SPLIT, MON, SUN)).allMatch(c -> !c.allocationSensitive());
    }
}
