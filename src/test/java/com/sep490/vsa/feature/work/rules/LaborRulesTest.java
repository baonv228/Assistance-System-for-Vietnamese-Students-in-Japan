package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.check;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Labour Standards Act reminders (D-13, INFO): LABOR_DAY = 8 hours a date with every place added up, START_DAY only,
 * not on dates the vacation limit already speaks for; LABOR_BREAK = art. 34 breaks, once per shift.
 */
class LaborRulesTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    @Test
    void eightHoursADateWithEveryPlaceAddedUp() {
        WorkContext ctx = sheet()
                .shift(1, "2026-12-15T08:00", "2026-12-15T13:00", 0, Kind.ACTUAL)
                .shift(2, "2026-12-15T14:00", "2026-12-15T17:01", 0, Kind.PLANNED)
                .shift(1, "2026-12-16T08:00", "2026-12-16T13:00", 0, Kind.ACTUAL)
                .shift(2, "2026-12-16T14:00", "2026-12-16T17:00", 0, Kind.PLANNED)
                .ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-15"), d("2026-12-16"));
        assertThat(checks(e, RuleBook.LABOR_DAY)).as("480 is not over 8 hours").extracting(WindowCheck::to)
                .containsExactly(d("2026-12-15"));
        WindowCheck check = check(e, RuleBook.LABOR_DAY, d("2026-12-15"));
        assertThat(check.severity()).isEqualTo(Severity.INFO);
        assertThat(check.actualSeverity()).isEqualTo(Severity.NORMAL);
        assertThat(check.forecastMinutes()).isEqualTo(481);
        assertThat(check.actualMinutes()).isEqualTo(300);
        assertThat(check.allocationSensitive()).isFalse();
        WorkWarning warning = warnings(e, RuleBook.LABOR_DAY).get(0);
        assertThat(warning.code()).isEqualTo("LABOR_DAY_INFO");
        assertThat(warning.message()).isEqualTo("Ngày 15/12 bạn làm 8 giờ 1 phút ở tất cả nơi làm cộng lại, quá 8"
                + " giờ/ngày giờ chuẩn của Luật Lao động; phần vượt có thể được tính là làm thêm giờ.");
        assertThat(warning.basis()).isEqualTo("PER_DAY");
        assertThat(warning.sourceUrl()).isEqualTo(RuleBook.LABOR_ACT_URL);
        assertThat(warning.verification()).isEqualTo("VERIFIED");
        assertThat(warning.windowCount()).isEqualTo(1);
        assertThat(e.status()).as("a reminder is not a level").isEqualTo(Severity.NORMAL);
    }

    @Test
    void laborDayCountsAShiftOnTheDateItStarted() {
        WorkContext ctx = sheet()
                .shift("2026-12-15T08:00", "2026-12-15T12:00", 0, Kind.PLANNED)
                .shift("2026-12-15T20:00", "2026-12-16T04:00", 60, Kind.PLANNED)
                .shift("2026-12-16T10:00", "2026-12-16T14:30", 0, Kind.PLANNED)
                .ctx();
        // START_DAY: 15/12 = 240 + 420 = 660, 16/12 = 270; SPLIT would give 15/12 = 450, 16/12 = 480
        Evaluation e = engine.evaluate(ctx, d("2026-12-15"), d("2026-12-16"));
        assertThat(checks(e, RuleBook.LABOR_DAY)).singleElement().satisfies(c -> {
            assertThat(c.to()).isEqualTo(d("2026-12-15"));
            assertThat(c.forecastMinutes()).isEqualTo(660);
            assertThat(c.allocationSensitive()).isFalse();
        });
        LaborDayHoursRule rule = new LaborDayHoursRule();
        assertThat(rule.allocations()).containsExactly(Allocation.START_DAY);
    }

    @Test
    void notOnVacationDatesThatHaveTheVacationCheck() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-24", "2026-12-26")
                .on(d("2026-12-25"), 500, Kind.PLANNED)
                .on(d("2026-12-27"), 500, Kind.PLANNED);
        Evaluation e = engine.evaluate(sheet.ctx(), d("2026-12-24"), d("2026-12-27"));
        assertThat(check(e, RuleBook.VACATION_DAY, d("2026-12-25")).severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        assertThat(checks(e, RuleBook.LABOR_DAY)).extracting(WindowCheck::to).containsExactly(d("2026-12-27"));
        // without a VACATION_DAY version the vacation date has no vacation check, so the reminder shows
        Evaluation noVacationRule = engine.evaluate(sheet.rules(without(RuleBook.VACATION_DAY)).ctx(),
                d("2026-12-24"), d("2026-12-27"));
        assertThat(checks(noVacationRule, RuleBook.LABOR_DAY)).extracting(WindowCheck::to)
                .containsExactly(d("2026-12-25"), d("2026-12-27"));
    }

    @Test
    void consecutiveLabourDatesAreNotGrouped() {
        WorkContext ctx = sheet().on(d("2026-12-15"), 500, Kind.ACTUAL).on(d("2026-12-16"), 500, Kind.ACTUAL).ctx();
        Evaluation e = engine.evaluate(ctx, d("2026-12-15"), d("2026-12-16"));
        assertThat(warnings(e, RuleBook.LABOR_DAY)).hasSize(2).allMatch(w -> w.windowCount() == 1)
                .allMatch(w -> w.actualSeverity() == Severity.INFO);
    }

    @Test
    void breakBoundaries() {
        WorkFixtures.Sheet sheet = sheet();
        sheet.shift("2026-12-14T08:00", "2026-12-14T14:00", 0, Kind.PLANNED);    // 360 / 0
        long noBreakAt360 = sheet.lastId();
        sheet.shift("2026-12-15T08:00", "2026-12-15T14:45", 44, Kind.PLANNED);   // 361 / 44
        long short361 = sheet.lastId();
        sheet.shift("2026-12-16T08:00", "2026-12-16T14:46", 45, Kind.PLANNED);   // 361 / 45
        sheet.shift("2026-12-17T08:00", "2026-12-17T16:45", 45, Kind.PLANNED);   // 480 / 45
        sheet.shift("2026-12-18T08:00", "2026-12-18T17:00", 59, Kind.ACTUAL);    // 481 / 59
        long short481 = sheet.lastId();
        sheet.shift("2026-12-19T08:00", "2026-12-19T17:01", 60, Kind.PENDING);   // 481 / 60
        Evaluation e = engine.evaluate(sheet.ctx(), d("2026-12-14"), d("2026-12-20"));
        assertThat(checks(e, RuleBook.LABOR_BREAK)).extracting(WindowCheck::shiftId)
                .containsExactly(short361, short481)
                .doesNotContain(noBreakAt360);
        WindowCheck recorded = checks(e, RuleBook.LABOR_BREAK).get(1);
        assertThat(recorded.actualSeverity()).isEqualTo(Severity.INFO);
        assertThat(recorded.actualMinutes()).isEqualTo(481);
        assertThat(recorded.limitMinutes()).isNull();

        WorkWarning warning = warnings(e, RuleBook.LABOR_BREAK).get(0);
        assertThat(warning.code()).isEqualTo("LABOR_BREAK_INFO");
        assertThat(warning.shiftId()).isEqualTo(short361);
        assertThat(warning.basis()).isEqualTo("PER_SHIFT");
        assertThat(warning.remainingMinutes()).isNull();
        assertThat(warning.message()).isEqualTo("Ca 15/12 08:00 làm 6 giờ 1 phút nhưng chỉ nghỉ 44 phút; Luật Lao động"
                + " yêu cầu nghỉ ít nhất 45 phút khi làm quá 6 giờ, 60 phút khi quá 8 giờ.");
        assertThat(warnings(e, RuleBook.LABOR_BREAK).get(1).message()).startsWith("Ca 18/12 08:00 làm 8 giờ 1 phút"
                + " nhưng chỉ nghỉ 59 phút;");

        assertThat(BreakRule.breakTooShort(360, 0)).isFalse();
        assertThat(BreakRule.breakTooShort(361, 44)).isTrue();
        assertThat(BreakRule.breakTooShort(481, 59)).isTrue();
        assertThat(BreakRule.breakTooShort(481, 60)).isFalse();
    }

    @Test
    void aShiftAcrossMidnightIsReportedOnceOnItsStartDate() {
        WorkFixtures.Sheet sheet = sheet().shift("2026-12-15T22:00", "2026-12-16T07:00", 30, Kind.PENDING);
        long id = sheet.lastId();
        Evaluation e = engine.evaluate(sheet.ctx(), d("2026-12-14"), d("2026-12-20"));
        assertThat(checks(e, RuleBook.LABOR_BREAK)).singleElement().satisfies(c -> {
            assertThat(c.shiftId()).isEqualTo(id);
            assertThat(c.from()).isEqualTo(d("2026-12-15"));
            assertThat(c.to()).isEqualTo(d("2026-12-15"));
            assertThat(c.forecastMinutes()).isEqualTo(510);
            assertThat(c.actualMinutes()).isZero();
            assertThat(c.includesUnconfirmed()).isTrue();
            assertThat(c.allocationSensitive()).isFalse();
            assertThat(c.key()).isEqualTo("LABOR_BREAK|2026-12-15|" + id);
        });
        assertThat(warnings(e, RuleBook.LABOR_BREAK).get(0).message())
                .startsWith("Ca 15/12 22:00 làm 8 giờ 30 phút nhưng chỉ nghỉ 30 phút;");
        // only shifts starting in the range are checked
        assertThat(checks(engine.evaluate(sheet.ctx(), d("2026-12-16"), d("2026-12-20")), RuleBook.LABOR_BREAK))
                .isEmpty();
        assertThat(checks(engine.evaluate(sheet.ctx(), d("2026-12-10"), d("2026-12-15")), RuleBook.LABOR_BREAK))
                .hasSize(1);
    }

    @Test
    void theBreakRuleRunsOnceAndNeedsItsVersion() {
        BreakRule rule = new BreakRule();
        assertThat(rule.allocations()).containsExactly(Allocation.START_DAY);
        WorkFixtures.Sheet sheet = sheet().shift("2026-12-15T08:00", "2026-12-15T18:00", 0, Kind.PLANNED);
        assertThat(checks(engine.evaluate(sheet.ctx(), d("2026-12-15"), d("2026-12-15")), RuleBook.LABOR_BREAK))
                .hasSize(1);
        assertThat(checks(engine.evaluate(sheet.rules(without(RuleBook.LABOR_BREAK)).ctx(), d("2026-12-15"),
                d("2026-12-15")), RuleBook.LABOR_BREAK)).isEmpty();
        // an engine given only the labour rules still answers
        WorkRuleEngine labour = new WorkRuleEngine(List.of(new LaborDayHoursRule(), new BreakRule()));
        Evaluation e = labour.evaluate(sheet().shift("2026-12-15T08:00", "2026-12-15T18:00", 0, Kind.PLANNED).ctx(),
                d("2026-12-15"), d("2026-12-15"));
        assertThat(e.checks()).extracting(WindowCheck::ruleCode)
                .containsExactly(RuleBook.LABOR_BREAK, RuleBook.LABOR_DAY);
        assertThat(e.status()).isEqualTo(Severity.NORMAL);
    }
}
