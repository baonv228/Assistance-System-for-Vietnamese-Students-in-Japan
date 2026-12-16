package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.SortedMap;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.check;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.replacing;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.version;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The engine around the rules: both allocations merged (BR-W03), confirmation before saving (BR-W07), capacity per
 * date, window summaries, effective-dated rule versions (BR-W24), argument checks and the order of warnings.
 */
class WorkRuleEngineTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    // ------------------------------------------------------------ allocations

    @Test
    void aShiftAcrossMidnightIntoAVacationIsWorseOnItsStartDate() {
        // 1,300 term minutes on 14–17/12, vacation from 19/12; 18/12 20:00 – 19/12 04:00 (480):
        // SPLIT puts 240 on 18/12 (term) and 240 on 19/12 (vacation), START_DAY puts 480 on 18/12
        WorkContext ctx = sheet().vacation("2026-12-19", "2026-12-31")
                .on(d("2026-12-14"), 360, Kind.PLANNED).on(d("2026-12-15"), 360, Kind.PLANNED)
                .on(d("2026-12-16"), 360, Kind.PLANNED).on(d("2026-12-17"), 220, Kind.PLANNED)
                .shift("2026-12-18T20:00", "2026-12-19T04:00", 0, Kind.PLANNED)
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-15"), d("2026-12-22"));
        // SPLIT 1,540 (WARNING) vs START_DAY 1,780 (EXCEEDED): the worse wins
        assertThat(checks(e, RuleBook.TERM_WEEK)).extracting(WindowCheck::to).containsExactly(d("2026-12-18"),
                d("2026-12-19"), d("2026-12-20"));
        assertThat(checks(e, RuleBook.TERM_WEEK)).allSatisfy(c -> {
            assertThat(c.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
            assertThat(c.forecastMinutes()).isEqualTo(1780);
            assertThat(c.allocationSensitive()).isTrue();
        });
        WorkWarning warning = warnings(e, RuleBook.TERM_WEEK).get(0);
        assertThat(warning.allocationSensitive()).isTrue();
        assertThat(warning.windowCount()).isEqualTo(3);
        assertThat(warning.basisNote()).isEqualTo("Cách tính thận trọng: xét mọi 7 ngày liên tiếp. Kết quả phụ thuộc"
                + " cách tính ca qua nửa đêm.");
        WindowSummary summary = engine.termWindow(ctx, d("2026-12-18"));
        assertThat(summary.forecastMinutes()).isEqualTo(1780);
        assertThat(summary.allocationSensitive()).isTrue();
        assertThat(summary.mixed()).isFalse();
        assertThat(engine.termWindow(ctx, d("2026-12-19")).mixed()).isTrue();
    }

    @Test
    void aVacationDateCanBeWorseUnderEitherAllocation() {
        // vacation 24–27/12; 25/12 22:00 – 26/12 06:00 (480) + 26/12 08:00–10:30 (150)
        WorkContext ctx = sheet().vacation("2026-12-24", "2026-12-27")
                .shift("2026-12-25T22:00", "2026-12-26T06:00", 0, Kind.PLANNED)
                .shift("2026-12-26T08:00", "2026-12-26T10:30", 0, Kind.PLANNED)
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-24"), d("2026-12-27"));
        // START_DAY: 25/12 = 480 (reached), SPLIT: 25/12 = 120
        WindowCheck christmas = check(e, RuleBook.VACATION_DAY, d("2026-12-25"));
        assertThat(christmas.severity()).isEqualTo(Severity.LIMIT_REACHED);
        assertThat(christmas.forecastMinutes()).isEqualTo(480);
        assertThat(christmas.allocationSensitive()).isTrue();
        // SPLIT: 26/12 = 360 + 150 = 510 (exceeded), START_DAY: 150
        WindowCheck boxingDay = check(e, RuleBook.VACATION_DAY, d("2026-12-26"));
        assertThat(boxingDay.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(boxingDay.forecastMinutes()).isEqualTo(510);
        assertThat(boxingDay.allocationSensitive()).isTrue();
        assertThat(warnings(e, RuleBook.VACATION_DAY)).allSatisfy(w -> {
            assertThat(w.allocationSensitive()).isTrue();
            assertThat(w.basisNote()).isEqualTo("Kết quả phụ thuộc cách tính ca qua nửa đêm.");
        });
        assertThat(engine.vacationDay(ctx, d("2026-12-26")).forecastMinutes()).isEqualTo(510);
        assertThat(engine.vacationDay(ctx, d("2026-12-25")).allocationSensitive()).isTrue();
        assertThat(e.status()).isEqualTo(Severity.LIMIT_EXCEEDED);
    }

    @Test
    void sameLevelUnderBothAllocationsIsNotSensitive() {
        // a long night shift in term: both allocations exceed, with different minutes on each date
        WorkContext ctx = sheet().spread(MON, 1500, Kind.PLANNED)
                .shift("2026-12-18T22:00", "2026-12-19T06:00", 60, Kind.PLANNED).ctx();
        WindowCheck c = check(engine.evaluate(ctx, SUN, SUN), RuleBook.TERM_WEEK, SUN);
        assertThat(c.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(c.allocationSensitive()).isFalse();
        assertThat(c.forecastMinutes()).isEqualTo(1920);
        assertThat(warnings(engine.evaluate(ctx, SUN, SUN), RuleBook.TERM_WEEK).get(0).basisNote())
                .isEqualTo("Cách tính thận trọng: xét mọi 7 ngày liên tiếp.");
    }

    // ------------------------------------------------------------ order and status

    @Test
    void warningsAreSortedBySeverityThenDateThenCode() {
        WorkContext ctx = sheet().vacation("2027-01-04", "2027-01-10")
                .spread(d("2026-12-01"), 1500, Kind.PLANNED)              // WARNING windows
                .spread(d("2026-12-20"), 1700, Kind.PLANNED)              // EXCEEDED windows
                .on(d("2027-01-05"), 480, Kind.PLANNED)                   // VACATION_DAY reached
                .shift("2026-12-10T08:00", "2026-12-10T18:00", 0, Kind.PLANNED) // labour reminders
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-01"), d("2027-01-10"));
        List<WorkWarning> all = e.warnings();
        assertThat(all).isSortedAccordingTo((a, b) -> b.severity().compareTo(a.severity()));
        assertThat(all.get(0).code()).isEqualTo("TERM_WEEK_EXCEEDED");
        assertThat(all).extracting(WorkWarning::code).contains("VACATION_DAY_REACHED", "TERM_WEEK_WARNING",
                "LABOR_BREAK_INFO", "LABOR_DAY_INFO");
        List<WorkWarning> info = warnings(e, w -> w.severity() == Severity.INFO);
        // 10/12: 600 minutes without a break (both reminders, LABOR_BREAK first by code); 05/01: 480 without a break
        assertThat(info).extracting(WorkWarning::code, WorkWarning::from).containsExactly(
                org.assertj.core.groups.Tuple.tuple("LABOR_BREAK_INFO", d("2026-12-10")),
                org.assertj.core.groups.Tuple.tuple("LABOR_DAY_INFO", d("2026-12-10")),
                org.assertj.core.groups.Tuple.tuple("LABOR_BREAK_INFO", d("2027-01-05")));
        assertThat(e.status()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(e.from()).isEqualTo(d("2026-12-01"));
        assertThat(e.to()).isEqualTo(d("2027-01-10"));
    }

    @Test
    void nothingToWarnAbout() {
        Evaluation e = engine.evaluate(sheet().ctx(), MON, SUN);
        assertThat(e.warnings()).isEmpty();
        assertThat(e.checks()).isEmpty();
        assertThat(e.status()).isEqualTo(Severity.NORMAL);
        assertThat(WorkRuleEngine.confirmToken(e)).isEmpty();
        assertThat(engine.rules()).extracting(WorkRule::code).containsExactly(RuleBook.TERM_WEEK,
                RuleBook.VACATION_DAY, RuleBook.MIXED_WINDOW, RuleBook.LABOR_DAY, RuleBook.LABOR_BREAK, RuleBook.LABOR_WEEK);
    }

    // ------------------------------------------------------------ confirmation (BR-W07)

    @Test
    void aNewlyExceededWindowNeedsConfirmation() {
        Evaluation before = engine.evaluate(sheet().spread(MON, 1600, Kind.PLANNED).ctx(), SUN, SUN);
        Evaluation after = engine.evaluate(sheet().spread(MON, 1700, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.needsConfirmation(before, after)).isTrue();
        assertThat(WorkRuleEngine.needsConfirmation(null, after)).isTrue();
        assertThat(WorkRuleEngine.needsConfirmation(before, before)).isFalse();
    }

    @Test
    void anAlreadyExceededWindowNeedsItOnlyWhenItGrows() {
        Evaluation at1700 = engine.evaluate(sheet().spread(MON, 1700, Kind.PLANNED).ctx(), SUN, SUN);
        Evaluation at1760 = engine.evaluate(sheet().spread(MON, 1760, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.needsConfirmation(at1700, at1760)).as("bigger").isTrue();
        assertThat(WorkRuleEngine.needsConfirmation(at1760, at1700)).as("smaller").isFalse();
        assertThat(WorkRuleEngine.needsConfirmation(at1700, at1700)).as("equal").isFalse();
    }

    @Test
    void reachingTheLimitOrAReminderNeverNeedsIt() {
        Evaluation empty = engine.evaluate(sheet().ctx(), SUN, SUN);
        Evaluation reached = engine.evaluate(sheet().spread(MON, 1680, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.needsConfirmation(empty, reached)).isFalse();
        Evaluation reminders = engine.evaluate(sheet().on(SUN, 900, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(reminders.checks()).isNotEmpty();
        assertThat(WorkRuleEngine.needsConfirmation(empty, reminders)).isFalse();
        assertThat(WorkRuleEngine.confirmToken(reminders)).isEmpty();
    }

    @Test
    void anExceededVacationDateNeedsIt() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-20", "2026-12-31");
        Evaluation before = engine.evaluate(sheet.ctx(), d("2026-12-25"), d("2026-12-25"));
        sheet.on(d("2026-12-25"), 481, Kind.PLANNED);
        Evaluation after = engine.evaluate(sheet.ctx(), d("2026-12-25"), d("2026-12-25"));
        assertThat(WorkRuleEngine.needsConfirmation(before, after)).isTrue();
        assertThat(WorkRuleEngine.confirmToken(after)).isEqualTo(WorkWarnings.sha256("VACATION_DAY|2026-12-25|481"));
    }

    @Test
    void aDifferentExceededWindowNeedsIt() {
        Evaluation before = engine.evaluate(sheet().spread(MON, 1700, Kind.PLANNED).ctx(), MON, d("2027-01-10"));
        Evaluation after = engine.evaluate(sheet().spread(MON, 1700, Kind.PLANNED)
                .spread(d("2027-01-01"), 1700, Kind.PLANNED).ctx(), MON, d("2027-01-10"));
        assertThat(WorkRuleEngine.needsConfirmation(before, after)).isTrue();
    }

    @Test
    void theConfirmTokenNamesTheExceededChecks() {
        Evaluation one = engine.evaluate(sheet().spread(MON, 1681, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.confirmToken(one)).isEqualTo(WorkWarnings.sha256("TERM_WEEK|2026-12-20|1681"))
                .matches("[0-9a-f]{64}");
        Evaluation same = engine.evaluate(sheet().spread(MON, 1681, Kind.ACTUAL).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.confirmToken(same)).as("same state, same token")
                .isEqualTo(WorkRuleEngine.confirmToken(one));
        Evaluation more = engine.evaluate(sheet().spread(MON, 1682, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(WorkRuleEngine.confirmToken(more)).isNotEqualTo(WorkRuleEngine.confirmToken(one));

        // several lines, sorted (the window ending 22/12 holds 16–20/12 = 1,340 term minutes: not exceeded)
        WorkContext ctx = sheet().vacation("2026-12-21", "2026-12-31").spread(d("2026-12-15"), 1700, Kind.PLANNED)
                .on(d("2026-12-22"), 500, Kind.PLANNED).ctx();
        Evaluation many = engine.evaluate(ctx, d("2026-12-19"), d("2026-12-22"));
        assertThat(WorkRuleEngine.confirmToken(many)).isEqualTo(WorkWarnings.sha256(String.join("\n",
                "TERM_WEEK|2026-12-19|1700", "TERM_WEEK|2026-12-20|1700", "TERM_WEEK|2026-12-21|1700",
                "VACATION_DAY|2026-12-22|500")));
    }

    // ------------------------------------------------------------ capacity

    @Test
    void capacityOfATermDateIsTheSmallestRoomOfTheSevenWindowsHoldingIt() {
        WorkContext ctx = sheet().spread(MON, 1440, Kind.PLANNED).on(d("2026-12-22"), 300, Kind.PLANNED).ctx();
        assertThat(engine.capacity(ctx, d("2026-12-18"))).isEqualTo(240);
        assertThat(engine.capacity(ctx, d("2026-12-21"))).as("15–21/12 holds 1,080").isEqualTo(600);
        assertThat(engine.capacity(ctx, d("2026-12-14"))).isEqualTo(240);
        assertThat(engine.capacity(ctx, d("2027-01-15"))).isEqualTo(1680);
        SortedMap<LocalDate, Integer> all = engine.capacities(ctx, d("2026-12-10"), d("2026-12-31"));
        assertThat(all).hasSize(22);
        all.forEach((day, room) -> assertThat(room).as(day.toString()).isEqualTo(engine.capacity(ctx, day)));
    }

    @Test
    void capacityOfAVacationDateIsItsOwnRoom() {
        WorkContext ctx = sheet().vacation("2026-12-24", "2026-12-26").on(d("2026-12-25"), 300, Kind.PLANNED)
                .spread(MON, 1680, Kind.PLANNED).ctx();
        assertThat(engine.capacity(ctx, d("2026-12-25"))).isEqualTo(180);
        assertThat(engine.capacity(ctx, d("2026-12-24"))).as("the full term week next to it does not count")
                .isEqualTo(480);
    }

    @Test
    void capacityTakesTheSmallerOfBothAllocations() {
        // vacation 24–26/12; 24/12 22:00 – 25/12 04:00: SPLIT 120 / 240, START_DAY 360 / 0
        WorkContext ctx = sheet().vacation("2026-12-24", "2026-12-26")
                .shift("2026-12-24T22:00", "2026-12-25T04:00", 0, Kind.PLANNED).ctx();
        assertThat(engine.capacity(ctx, d("2026-12-24"))).isEqualTo(120);
        assertThat(engine.capacity(ctx, d("2026-12-25"))).isEqualTo(240);
    }

    @Test
    void capacityIsNeverNegativeAndUnlimitedWithoutARule() {
        WorkContext over = sheet().spread(MON, 2000, Kind.PLANNED).ctx();
        assertThat(engine.capacity(over, d("2026-12-16"))).isZero();
        WorkContext noTermRule = sheet().rules(without(RuleBook.TERM_WEEK)).spread(MON, 2000, Kind.PLANNED).ctx();
        assertThat(engine.capacity(noTermRule, d("2026-12-16"))).isEqualTo(Integer.MAX_VALUE);
        WorkContext noVacationRule = sheet().rules(without(RuleBook.VACATION_DAY)).vacation("2026-12-24", "2026-12-26")
                .ctx();
        assertThat(engine.capacity(noVacationRule, d("2026-12-25"))).isEqualTo(Integer.MAX_VALUE);
        assertThat(engine.capacity(noVacationRule, d("2026-12-23"))).as("a term date still has its windows")
                .isEqualTo(1680);
    }

    /**
     * Design §10.2: recorded 18 h + planned 6 h in 15–21/12; a new shift of 5 h on 20/12 makes 29 h, 1 h over;
     * at most 4 h could still be added on 20/12.
     */
    @Test
    void theDesignSimulationExample() {
        WorkFixtures.Sheet sheet = sheet()
                .on(d("2026-12-15"), 360, Kind.ACTUAL).on(d("2026-12-16"), 360, Kind.ACTUAL)
                .on(d("2026-12-17"), 360, Kind.ACTUAL)
                .on(d("2026-12-19"), 360, Kind.PLANNED);
        WorkContext before = sheet.ctx();
        assertThat(engine.capacity(before, d("2026-12-20"))).isEqualTo(240);
        WindowSummary beforeWorst = engine.worst(before, d("2026-12-20"), d("2026-12-26"));
        assertThat(beforeWorst.forecastMinutes()).isEqualTo(1440);
        assertThat(beforeWorst.severity()).isEqualTo(Severity.WARNING);

        sheet.shift("2026-12-20T17:00", "2026-12-20T22:00", 0, Kind.PLANNED);
        WorkContext after = sheet.ctx();
        WindowSummary window = engine.termWindow(after, d("2026-12-21"));
        assertThat(window.from()).isEqualTo(d("2026-12-15"));
        assertThat(window.actualMinutes()).isEqualTo(1080);
        assertThat(window.plannedMinutes()).isEqualTo(660);
        assertThat(window.forecastMinutes()).isEqualTo(1740);
        assertThat(window.exceededMinutes()).isEqualTo(60);
        assertThat(window.remainingMinutes()).isZero();
        assertThat(window.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(window.actualSeverity()).isEqualTo(Severity.NORMAL);
        Evaluation beforeEval = engine.evaluate(before, d("2026-12-20"), d("2026-12-26"));
        Evaluation afterEval = engine.evaluate(after, d("2026-12-20"), d("2026-12-26"));
        assertThat(WorkRuleEngine.needsConfirmation(beforeEval, afterEval)).isTrue();
        assertThat(engine.capacity(after, d("2026-12-20"))).isZero();
    }

    // ------------------------------------------------------------ summaries

    @Test
    void termWindowAndVacationDayNumbers() {
        WorkContext ctx = sheet().vacation("2026-12-19", "2026-12-31")
                .spread(MON, 1200, Kind.ACTUAL)
                .on(d("2026-12-18"), 240, Kind.PENDING)
                .on(d("2026-12-19"), 300, Kind.PLANNED)
                .ctx();
        WindowSummary term = engine.termWindow(ctx, d("2026-12-19"));
        assertThat(term.rule()).isEqualTo(RuleBook.TERM_WEEK);
        assertThat(term.from()).isEqualTo(d("2026-12-13"));
        assertThat(term.limitMinutes()).isEqualTo(1680);
        assertThat(term.actualMinutes()).isEqualTo(1200);
        assertThat(term.plannedMinutes()).isEqualTo(240);
        assertThat(term.forecastMinutes()).isEqualTo(1440);
        assertThat(term.remainingMinutes()).isEqualTo(240);
        assertThat(term.exceededMinutes()).isZero();
        assertThat(term.severity()).isEqualTo(Severity.WARNING);
        assertThat(term.actualSeverity()).isEqualTo(Severity.NORMAL);
        assertThat(term.includesUnconfirmed()).isTrue();
        assertThat(term.allocationSensitive()).isFalse();
        assertThat(term.mixed()).isTrue();

        WindowSummary day = engine.vacationDay(ctx, d("2026-12-19"));
        assertThat(day.rule()).isEqualTo(RuleBook.VACATION_DAY);
        assertThat(day.from()).isEqualTo(day.to());
        assertThat(day.limitMinutes()).isEqualTo(480);
        assertThat(day.forecastMinutes()).isEqualTo(300);
        assertThat(day.plannedMinutes()).isEqualTo(300);
        assertThat(day.remainingMinutes()).isEqualTo(180);
        assertThat(day.severity()).isEqualTo(Severity.NORMAL);
        assertThat(day.mixed()).isFalse();
        assertThat(engine.vacationDay(ctx, d("2026-12-18"))).as("a term date").isNull();
        assertThat(engine.termWindow(sheet().rules(without(RuleBook.TERM_WEEK)).ctx(), SUN)).isNull();
        assertThat(engine.vacationDay(sheet().rules(without(RuleBook.VACATION_DAY)).vacation("2026-12-19",
                "2026-12-31").ctx(), d("2026-12-20"))).isNull();
    }

    @Test
    void worstPicksTheHighestLevelThenTheLargestOvershoot() {
        WorkContext ctx = sheet().vacation("2026-12-28", "2027-01-03")
                .spread(MON, 1700, Kind.PLANNED)
                .on(d("2026-12-30"), 600, Kind.PLANNED)
                .ctx();
        // TERM_WEEK 1,700 (20 over) vs VACATION_DAY 600 (120 over), both EXCEEDED → the vacation date
        WindowSummary worst = engine.worst(ctx, MON, d("2027-01-03"));
        assertThat(worst.rule()).isEqualTo(RuleBook.VACATION_DAY);
        assertThat(worst.to()).isEqualTo(d("2026-12-30"));
        // only the term exceedance in range
        WindowSummary term = engine.worst(ctx, MON, d("2026-12-27"));
        assertThat(term.rule()).isEqualTo(RuleBook.TERM_WEEK);
        assertThat(term.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(term.to()).as("earliest of the equal windows").isEqualTo(d("2026-12-18"));
        // nothing worked: the earliest window, at NORMAL
        WindowSummary quiet = engine.worst(sheet().ctx(), MON, SUN);
        assertThat(quiet.severity()).isEqualTo(Severity.NORMAL);
        assertThat(quiet.to()).isEqualTo(MON);
        assertThat(quiet.forecastMinutes()).isZero();
        // no rule applies
        RuleBook none = new RuleBook(List.of());
        assertThat(engine.worst(sheet().rules(none).ctx(), MON, SUN)).isNull();
    }

    // ------------------------------------------------------------ effective dating (BR-W24)

    @Test
    void aWindowUsesTheVersionInForceOnItsLastDate() {
        RuleBook book = replacing(RuleBook.TERM_WEEK,
                version(RuleBook.TERM_WEEK, "2000-01-01", "2027-01-01", 1680),
                version(RuleBook.TERM_WEEK, "2027-01-01", null, 1200));
        WorkContext ctx = sheet().rules(book).spread(d("2026-12-26"), 1300, Kind.PLANNED).ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-26"), d("2027-01-08"));
        assertThat(checks(e, RuleBook.TERM_WEEK)).singleElement().satisfies(c -> {
            assertThat(c.to()).as("first date of the new version (effectiveTo is exclusive)")
                    .isEqualTo(d("2027-01-01"));
            assertThat(c.limitMinutes()).isEqualTo(1200);
            assertThat(c.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        });
        assertThat(warnings(e, RuleBook.TERM_WEEK).get(0).sourceUrl()).isEqualTo("https://example.test/TERM_WEEK");
        // windows of the old version holding the same 1,300 minutes are below its warn threshold
        assertThat(check(e, RuleBook.TERM_WEEK, d("2026-12-31"))).isNull();
        // the capacity of a date uses each window's own limit
        assertThat(engine.capacity(ctx, d("2026-12-29"))).isZero();
        assertThat(engine.capacity(ctx, d("2026-12-24"))).isEqualTo(380);
    }

    @Test
    void aRuleWithoutAVersionIsNotChecked() {
        WorkContext ctx = sheet().rules(without(RuleBook.TERM_WEEK)).spread(MON, 2000, Kind.PLANNED).ctx();
        Evaluation e = engine.evaluate(ctx, MON, SUN);
        assertThat(checks(e, RuleBook.TERM_WEEK)).isEmpty();
        assertThat(e.status()).isEqualTo(Severity.NORMAL);

        RuleBook ended = replacing(RuleBook.VACATION_DAY,
                version(RuleBook.VACATION_DAY, "2000-01-01", "2026-12-25", 480));
        WorkContext vacation = sheet().rules(ended).vacation("2026-12-20", "2026-12-31")
                .on(d("2026-12-24"), 500, Kind.PLANNED).on(d("2026-12-25"), 500, Kind.PLANNED).ctx();
        assertThat(checks(engine.evaluate(vacation, d("2026-12-20"), d("2026-12-31")), RuleBook.VACATION_DAY))
                .extracting(WindowCheck::to).containsExactly(d("2026-12-24"));
    }

    // ------------------------------------------------------------ arguments

    @Test
    void rangesAreChecked() {
        WorkContext ctx = sheet().ctx();
        assertThatThrownBy(() -> engine.evaluate(ctx, SUN, MON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.evaluate(ctx, MON, MON.plusDays(WorkRuleEngine.MAX_RANGE_DAYS)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(engine.evaluate(ctx, MON, MON.plusDays(WorkRuleEngine.MAX_RANGE_DAYS - 1)).status())
                .isEqualTo(Severity.NORMAL);
        assertThatThrownBy(() -> engine.capacities(ctx, MON, MON.plusDays(WorkRuleEngine.MAX_RANGE_DAYS)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.worst(ctx, SUN, MON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.evaluate(null, MON, SUN)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> engine.evaluate(new WorkContext(List.of(), null, RuleBook.defaults(), 1440), MON,
                SUN)).isInstanceOf(NullPointerException.class);
        assertThat(engine.capacities(ctx, MON, MON)).containsOnlyKeys(MON);
    }
}
