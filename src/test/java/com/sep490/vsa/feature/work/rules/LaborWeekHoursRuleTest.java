package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.replacing;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * LABOR_WEEK (Phase 2, D-13, INFO): 40 hours a Monday–Sunday week with every place added up, START_DAY only; the
 * engine covers whole weeks, never groups these warnings and never asks a confirmation for them.
 */
class LaborWeekHoursRuleTest {

    private static final String NOTE = "Tuần tính từ thứ Hai đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ ngày"
            + " khác.";

    private final WorkRuleEngine engine = new WorkRuleEngine();

    /**
     * A long vacation over the weeks of 14/12 and 21/12, so the term limit stays silent: 420 minutes on six dates
     * (2,520) is below VACATION_DAY (480) and LABOR_DAY (480) but over 40 hours.
     */
    private static WorkFixtures.Sheet holidayWeek(Kind kind) {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-07", "2027-01-10");
        for (int k = 0; k < 6; k++) {
            sheet.on(MON.plusDays(k), 420, kind);
        }
        return sheet;
    }

    @Test
    void fortyHoursAWeekWithEveryPlaceAddedUp() {
        Evaluation e = engine.evaluate(holidayWeek(Kind.PLANNED).ctx(), MON, SUN);
        assertThat(checks(e, RuleBook.LABOR_WEEK)).singleElement().satisfies(c -> {
            assertThat(c.from()).isEqualTo(MON);
            assertThat(c.to()).isEqualTo(SUN);
            assertThat(c.forecastMinutes()).isEqualTo(2520);
            assertThat(c.actualMinutes()).isZero();
            assertThat(c.limitMinutes()).isEqualTo(2400);
            assertThat(c.severity()).isEqualTo(Severity.INFO);
            assertThat(c.actualSeverity()).isEqualTo(Severity.NORMAL);
            assertThat(c.shiftId()).isNull();
            assertThat(c.includesUnconfirmed()).isFalse();
            assertThat(c.allocationSensitive()).isFalse();
        });
        assertThat(warnings(e, RuleBook.LABOR_WEEK)).singleElement().satisfies(w -> {
            assertThat(w.code()).isEqualTo("LABOR_WEEK_INFO");
            assertThat(w.severity()).isEqualTo(Severity.INFO);
            assertThat(w.actualSeverity()).isEqualTo(Severity.NORMAL);
            assertThat(w.message()).isEqualTo("Tuần 14–20/12 bạn làm 42 giờ ở tất cả nơi làm cộng lại, quá 40 giờ/tuần"
                    + " giờ chuẩn của Luật Lao động; phần vượt có thể được tính là làm thêm giờ.");
            assertThat(w.basis()).isEqualTo("PER_WEEK");
            assertThat(w.basisNote()).isEqualTo(NOTE);
            assertThat(w.from()).isEqualTo(MON);
            assertThat(w.to()).isEqualTo(SUN);
            assertThat(w.forecastMinutes()).isEqualTo(2520);
            assertThat(w.limitMinutes()).isEqualTo(2400);
            assertThat(w.remainingMinutes()).isZero();
            assertThat(w.exceededMinutes()).isEqualTo(120);
            assertThat(w.sourceUrl()).isEqualTo(RuleBook.LABOR_ACT_URL);
            assertThat(w.verification()).isEqualTo("VERIFIED");
            assertThat(w.windowCount()).isEqualTo(1);
            assertThat(w.allocationSensitive()).isFalse();
            assertThat(w.shiftId()).isNull();
        });
        assertThat(checks(e, RuleBook.LABOR_DAY)).isEmpty();
        assertThat(checks(e, RuleBook.VACATION_DAY)).isEmpty();
        assertThat(e.status()).as("a reminder is not a level").isEqualTo(Severity.NORMAL);
    }

    @Test
    void exactlyFortyHoursIsNotOver() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-07", "2027-01-10");
        for (int k = 0; k < 5; k++) {
            sheet.on(MON.plusDays(k), 480, Kind.PLANNED);
        }
        assertThat(checks(engine.evaluate(sheet.ctx(), MON, SUN), RuleBook.LABOR_WEEK)).isEmpty();
        sheet.on(SUN, 1, Kind.PLANNED);
        assertThat(checks(engine.evaluate(sheet.ctx(), MON, SUN), RuleBook.LABOR_WEEK)).singleElement()
                .satisfies(c -> assertThat(c.forecastMinutes()).isEqualTo(2401));
    }

    @Test
    void actualLevelAndUnconfirmedMinutes() {
        assertThat(checks(engine.evaluate(holidayWeek(Kind.ACTUAL).ctx(), MON, SUN), RuleBook.LABOR_WEEK))
                .singleElement().satisfies(c -> {
                    assertThat(c.actualMinutes()).isEqualTo(2520);
                    assertThat(c.actualSeverity()).isEqualTo(Severity.INFO);
                    assertThat(c.includesUnconfirmed()).isFalse();
                });
        assertThat(checks(engine.evaluate(holidayWeek(Kind.PENDING).ctx(), MON, SUN), RuleBook.LABOR_WEEK))
                .singleElement().satisfies(c -> {
                    assertThat(c.actualMinutes()).isZero();
                    assertThat(c.includesUnconfirmed()).isTrue();
                });
        Evaluation e = engine.evaluate(holidayWeek(Kind.PENDING).ctx(), MON, SUN);
        assertThat(warnings(e, RuleBook.LABOR_WEEK).get(0).includesUnconfirmed()).isTrue();
    }

    @Test
    void aWeekCountsWhenItMeetsTheRange() {
        WorkContext ctx = holidayWeek(Kind.PLANNED).ctx();
        // one date of the week is enough, its Sunday may lie after `to` and its Monday before `from`
        for (LocalDate day = MON; !day.isAfter(SUN); day = day.plusDays(1)) {
            assertThat(checks(engine.evaluate(ctx, day, day), RuleBook.LABOR_WEEK)).as(day.toString())
                    .singleElement().satisfies(c -> {
                        assertThat(c.from()).isEqualTo(MON);
                        assertThat(c.to()).isEqualTo(SUN);
                        assertThat(c.forecastMinutes()).isEqualTo(2520);
                    });
        }
        assertThat(checks(engine.evaluate(ctx, d("2026-12-10"), MON), RuleBook.LABOR_WEEK)).hasSize(1);
        assertThat(checks(engine.evaluate(ctx, SUN, d("2026-12-25")), RuleBook.LABOR_WEEK)).hasSize(1);
        // the weeks before and after are under 40 hours
        assertThat(checks(engine.evaluate(ctx, d("2026-12-07"), d("2026-12-13")), RuleBook.LABOR_WEEK)).isEmpty();
        assertThat(checks(engine.evaluate(ctx, d("2026-12-21"), d("2026-12-31")), RuleBook.LABOR_WEEK)).isEmpty();
    }

    @Test
    void aShiftCountsInTheWeekOfItsStartDate() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-07", "2027-01-10");
        for (int k = 0; k < 6; k++) {
            sheet.on(MON.plusDays(k), 360, Kind.PLANNED);                         // 2,160
        }
        sheet.shift("2026-12-20T22:00", "2026-12-21T07:00", 0, Kind.PLANNED);    // Sunday → Monday, 540
        Evaluation e = engine.evaluate(sheet.ctx(), MON, d("2026-12-27"));
        // START_DAY: 2,700 in the week of 14/12, 0 in the next; SPLIT would have given 2,280 and 420
        assertThat(checks(e, RuleBook.LABOR_WEEK)).singleElement().satisfies(c -> {
            assertThat(c.from()).isEqualTo(MON);
            assertThat(c.forecastMinutes()).isEqualTo(2700);
            assertThat(c.allocationSensitive()).isFalse();
        });
        assertThat(new LaborWeekHoursRule().allocations()).containsExactly(Allocation.START_DAY);
        assertThat(new LaborWeekHoursRule().wholeWeeks()).isTrue();
        assertThat(new LaborDayHoursRule().wholeWeeks()).isFalse();
    }

    @Test
    void consecutiveWeeksAreNeverGrouped() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-07", "2027-01-10");
        for (int k = 0; k < 13; k++) {
            if (k != 6) {
                sheet.on(MON.plusDays(k), 420, Kind.PLANNED);
            }
        }
        Evaluation e = engine.evaluate(sheet.ctx(), MON, d("2026-12-27"));
        assertThat(warnings(e, RuleBook.LABOR_WEEK)).hasSize(2)
                .allSatisfy(w -> assertThat(w.windowCount()).isEqualTo(1))
                .extracting(WorkWarning::from).containsExactly(MON, d("2026-12-21"));
    }

    @Test
    void neverAConfirmationNorAStatus() {
        Evaluation e = engine.evaluate(holidayWeek(Kind.PLANNED).ctx(), MON, SUN);
        assertThat(checks(e, RuleBook.LABOR_WEEK)).hasSize(1);
        assertThat(WorkRuleEngine.needsConfirmation(null, e)).isFalse();
        assertThat(WorkRuleEngine.confirmToken(e)).isEmpty();
        assertThat(e.status()).isEqualTo(Severity.NORMAL);

        // in term the same week also goes over the term limit: only that one asks, and the token is the same as
        // without the weekly rule
        WorkFixtures.Sheet term = sheet();
        for (int k = 0; k < 6; k++) {
            term.on(MON.plusDays(k), 420, Kind.PLANNED);
        }
        Evaluation withWeek = engine.evaluate(term.ctx(), MON, SUN);
        List<WorkRule> others = WorkRuleEngine.defaultRules().stream()
                .filter(r -> !r.code().equals(RuleBook.LABOR_WEEK)).toList();
        Evaluation withoutWeek = new WorkRuleEngine(others).evaluate(term.ctx(), MON, SUN);
        assertThat(checks(withWeek, RuleBook.LABOR_WEEK)).hasSize(1);
        assertThat(WorkRuleEngine.needsConfirmation(null, withWeek)).isTrue();
        assertThat(WorkRuleEngine.confirmToken(withWeek)).isEqualTo(WorkRuleEngine.confirmToken(withoutWeek));
        assertThat(withWeek.status()).isEqualTo(withoutWeek.status());
        assertThat(withWeek.checks().stream().filter(c -> !c.ruleCode().equals(RuleBook.LABOR_WEEK)).toList())
                .isEqualTo(withoutWeek.checks());
        // the weekly INFO is listed after the levels
        assertThat(withWeek.warnings().get(withWeek.warnings().size() - 1).severity()).isEqualTo(Severity.INFO);
    }

    @Test
    void theVersionOnTheMondayCounts() {
        RuleVersion old = new RuleVersion(RuleBook.LABOR_WEEK, d("2000-01-01"), d("2026-12-16"), 2400,
                "https://example.test/old", d("2026-12-15"), "VERIFIED", "test");
        RuleVersion relaxed = new RuleVersion(RuleBook.LABOR_WEEK, d("2026-12-16"), null, 3000,
                "https://example.test/new", d("2026-12-15"), "UNVERIFIED", "test");
        WorkFixtures.Sheet sheet = holidayWeek(Kind.PLANNED).rules(replacing(RuleBook.LABOR_WEEK, old, relaxed));
        for (int k = 0; k < 6; k++) {
            sheet.on(MON.plusDays(7 + k), 420, Kind.PLANNED);
        }
        Evaluation e = engine.evaluate(sheet.ctx(), d("2026-12-16"), d("2026-12-27"));
        // the week of 14/12 keeps 2,400 (its Monday) though the range starts under the new version; the week of 21/12
        // has 3,000 and 2,520 stays below
        assertThat(warnings(e, RuleBook.LABOR_WEEK)).singleElement().satisfies(w -> {
            assertThat(w.from()).isEqualTo(MON);
            assertThat(w.limitMinutes()).isEqualTo(2400);
            assertThat(w.sourceUrl()).isEqualTo("https://example.test/old");
            assertThat(w.verification()).isEqualTo("VERIFIED");
        });
        // a week whose Monday has no version is not checked
        RuleVersion fromTuesday = new RuleVersion(RuleBook.LABOR_WEEK, d("2026-12-15"), null, 2400,
                "https://example.test/x", d("2026-12-15"), "VERIFIED", "test");
        Evaluation none = engine.evaluate(holidayWeek(Kind.PLANNED).rules(replacing(RuleBook.LABOR_WEEK, fromTuesday))
                .ctx(), MON, SUN);
        assertThat(checks(none, RuleBook.LABOR_WEEK)).isEmpty();
        // no version at all
        Evaluation noRule = engine.evaluate(holidayWeek(Kind.PLANNED).rules(WorkFixtures.without(RuleBook.LABOR_WEEK))
                .ctx(), MON, SUN);
        assertThat(checks(noRule, RuleBook.LABOR_WEEK)).isEmpty();
    }

    @Test
    void aWeekAcrossTheYear() {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-21", "2027-01-15");
        LocalDate monday = d("2026-12-28");
        for (int k = 0; k < 7; k++) {
            sheet.on(monday.plusDays(k), 360, Kind.PLANNED);                     // 2,520
        }
        Evaluation e = engine.evaluate(sheet.ctx(), d("2027-01-01"), d("2027-01-31"));
        assertThat(warnings(e, RuleBook.LABOR_WEEK)).singleElement().satisfies(w -> {
            assertThat(w.from()).isEqualTo(monday);
            assertThat(w.to()).isEqualTo(d("2027-01-03"));
            assertThat(w.message()).startsWith("Tuần 28/12/2026–03/01/2027 bạn làm 42 giờ ");
        });
        Evaluation december = engine.evaluate(sheet.ctx(), d("2026-12-01"), d("2026-12-28"));
        assertThat(checks(december, RuleBook.LABOR_WEEK)).hasSize(1);
    }

    @Test
    void theEngineCoversWholeWeeksOnItsOwn() {
        WorkRuleEngine weekOnly = new WorkRuleEngine(List.of(new LaborWeekHoursRule()));
        WorkContext ctx = holidayWeek(Kind.PLANNED).ctx();
        assertThat(weekOnly.evaluate(ctx, SUN, SUN).checks()).singleElement()
                .satisfies(c -> assertThat(c.from()).isEqualTo(MON));
        assertThat(weekOnly.evaluate(ctx, MON, MON).checks()).singleElement()
                .satisfies(c -> assertThat(c.to()).isEqualTo(SUN));
    }

    @Test
    void messagesStayWithinTheWordingRules() {
        Random random = new Random(7);
        int seen = 0;
        for (int round = 0; round < 60; round++) {
            WorkContext ctx = WorkFixtures.randomContext(random, d("2026-11-02"), d("2027-01-31"), 1440);
            Evaluation e = engine.evaluate(ctx, d("2026-11-02"), d("2027-01-31"));
            for (WorkWarning w : warnings(e, RuleBook.LABOR_WEEK)) {
                seen++;
                for (String text : new String[] {w.message(), w.basisNote()}) {
                    String lower = text.toLowerCase(Locale.ROOT);
                    for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
                        assertThat(lower).as(text).doesNotContain(phrase);
                    }
                    assertThat(lower).doesNotContain("miễn thuế").doesNotContain("thực nhận");
                }
                assertThat(w.from().getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
                assertThat(w.to()).isEqualTo(w.from().plusDays(6));
                assertThat(w.windowCount()).isEqualTo(1);
            }
        }
        assertThat(seen).as("random sheets must reach the weekly reminder").isGreaterThan(20);
    }
}
