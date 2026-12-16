package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.check;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * VACATION_DAY (BR-W05) and how long vacations change TERM_WEEK: 8 hours a date during a declared long vacation
 * (inclusive bounds), vacation dates left out of the term minutes, a window fully in a vacation has no TERM_WEEK.
 */
class VacationDayLimitRuleTest {

    private static final LocalDate XMAS = d("2026-12-25");

    private final WorkRuleEngine engine = new WorkRuleEngine();

    @ParameterizedTest(name = "{0} minutes on a vacation date → {1}")
    @CsvSource({"479, NORMAL", "480, LIMIT_REACHED", "481, LIMIT_EXCEEDED"})
    void eightHoursADate(int minutes, Severity expected) {
        Evaluation e = engine.evaluate(sheet().vacation("2026-12-20", "2027-01-05").on(XMAS, minutes, Kind.PLANNED)
                .ctx(), XMAS, XMAS);
        WindowCheck check = check(e, RuleBook.VACATION_DAY, XMAS);
        assertThat(e.status()).isEqualTo(expected);
        assertThat(check(e, RuleBook.TERM_WEEK, XMAS)).as("the vacation date is not a term minute").isNull();
        assertThat(check(e, RuleBook.LABOR_DAY, XMAS)).as("the stricter vacation check speaks for the date").isNull();
        if (expected == Severity.NORMAL) {
            assertThat(check).isNull();
            return;
        }
        assertThat(check.severity()).isEqualTo(expected);
        assertThat(check.from()).isEqualTo(XMAS);
        assertThat(check.limitMinutes()).isEqualTo(480);
        assertThat(check.forecastMinutes()).isEqualTo(minutes);
        WorkWarning warning = warnings(e, RuleBook.VACATION_DAY).get(0);
        assertThat(warning.basis()).isEqualTo("PER_DAY");
        assertThat(warning.verification()).isEqualTo("VERIFIED");
        assertThat(warning.sourceUrl()).isEqualTo(RuleBook.ISA_PERMISSION_URL);
        assertThat(warning.basisNote()).isNull();
        assertThat(warning.message()).isEqualTo(expected == Severity.LIMIT_REACHED
                ? "Ngày 25/12 (kỳ nghỉ dài): tổng giờ dự kiến đạt đúng giới hạn 8 giờ/ngày."
                : "Ngày 25/12 (kỳ nghỉ dài): tổng giờ dự kiến là 8 giờ 1 phút, vượt 1 phút so với giới hạn 8 giờ/ngày.");
    }

    @Test
    void consecutiveDatesOfOneLevelAreOneWarning() {
        Evaluation e = engine.evaluate(sheet().vacation("2026-12-20", "2027-01-05")
                .on(d("2026-12-25"), 500, Kind.ACTUAL)
                .on(d("2026-12-26"), 520, Kind.ACTUAL)
                .on(d("2026-12-27"), 490, Kind.ACTUAL)
                .on(d("2026-12-29"), 600, Kind.ACTUAL)
                .ctx(), d("2026-12-20"), d("2026-12-31"));
        assertThat(warnings(e, RuleBook.VACATION_DAY)).extracting(WorkWarning::to, WorkWarning::windowCount,
                WorkWarning::forecastMinutes).containsExactly(
                org.assertj.core.groups.Tuple.tuple(d("2026-12-26"), 3, 520),
                org.assertj.core.groups.Tuple.tuple(d("2026-12-29"), 1, 600));
        assertThat(warnings(e, RuleBook.VACATION_DAY).get(0).message()).isEqualTo("Ngày 26/12 (kỳ nghỉ dài): tổng giờ"
                + " đã ghi nhận là 8 giờ 40 phút, vượt 40 phút so với giới hạn 8 giờ/ngày. (3 ngày liên tiếp ở mức này.)");
    }

    @Test
    void vacationBoundsAreInclusive() {
        WorkContext ctx = sheet().vacation("2026-12-18", "2026-12-20")
                .on(d("2026-12-17"), 481, Kind.PLANNED)
                .on(d("2026-12-18"), 481, Kind.PLANNED)
                .on(d("2026-12-20"), 481, Kind.PLANNED)
                .on(d("2026-12-21"), 481, Kind.PLANNED)
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-16"), d("2026-12-22"));
        assertThat(checks(e, RuleBook.VACATION_DAY)).extracting(WindowCheck::to)
                .containsExactly(d("2026-12-18"), d("2026-12-20"));
        // the term dates on both sides get the labour reminder instead
        assertThat(checks(e, RuleBook.LABOR_DAY)).extracting(WindowCheck::to)
                .containsExactly(d("2026-12-17"), d("2026-12-21"));
    }

    @Test
    void aVacationStartingInTheWindowLeavesItsDatesOutOfTheTermMinutes() {
        WorkContext ctx = sheet().vacation("2026-12-18", "2026-12-31").spread(MON, 7 * 360, Kind.PLANNED).ctx();
        Evaluation e = engine.evaluate(ctx, SUN, SUN);
        WindowCheck term = check(e, RuleBook.TERM_WEEK, SUN);
        assertThat(term.forecastMinutes()).as("14–17/12 only").isEqualTo(1440);
        assertThat(term.severity()).isEqualTo(Severity.WARNING);
        WindowSummary summary = engine.termWindow(ctx, SUN);
        assertThat(summary.mixed()).isTrue();
        assertThat(summary.forecastMinutes()).isEqualTo(1440);
    }

    @Test
    void aVacationEndingInTheWindowLeavesItsDatesOutOfTheTermMinutes() {
        WorkContext ctx = sheet().vacation("2026-12-08", "2026-12-16").spread(MON, 7 * 360, Kind.PLANNED).ctx();
        WindowCheck term = check(engine.evaluate(ctx, SUN, SUN), RuleBook.TERM_WEEK, SUN);
        assertThat(term.forecastMinutes()).as("17–20/12 only").isEqualTo(1440);
        assertThat(term.severity()).isEqualTo(Severity.WARNING);
    }

    @Test
    void aWindowFullyInAVacationHasNoTermCheck() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-10", "2026-12-24");
        for (LocalDate day = MON; !day.isAfter(SUN); day = day.plusDays(1)) {
            sheet.on(day, 480, Kind.PLANNED);
        }
        WorkContext built = sheet.ctx();
        Evaluation e = engine.evaluate(built, SUN, SUN);
        assertThat(checks(e, RuleBook.TERM_WEEK)).isEmpty();
        assertThat(checks(e, RuleBook.MIXED_WINDOW)).isEmpty();
        assertThat(check(e, RuleBook.VACATION_DAY, SUN).severity()).isEqualTo(Severity.LIMIT_REACHED);
        assertThat(engine.termWindow(built, SUN)).isNull();
        assertThat(engine.vacationDay(built, SUN).severity()).isEqualTo(Severity.LIMIT_REACHED);
    }

    @Test
    void pendingMinutesOfTheDateMarkIt() {
        Evaluation e = engine.evaluate(sheet().vacation("2026-12-20", "2027-01-05")
                .on(XMAS, 300, Kind.ACTUAL).shift("2026-12-25T18:00", "2026-12-25T21:01", 0, Kind.PENDING).ctx(),
                XMAS, XMAS);
        WindowCheck check = check(e, RuleBook.VACATION_DAY, XMAS);
        assertThat(check.severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(check.actualSeverity()).isEqualTo(Severity.NORMAL);
        assertThat(check.includesUnconfirmed()).isTrue();
    }
}
