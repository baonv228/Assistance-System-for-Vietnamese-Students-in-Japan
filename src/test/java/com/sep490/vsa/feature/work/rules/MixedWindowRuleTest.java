package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.Test;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.MON;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.SUN;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.check;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.checks;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.warnings;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * MIXED_WINDOW (D-02, UNVERIFIED, INFO): a 7-date window with term and vacation dates whose total of all dates goes over
 * 28 hours while its term part does not.
 */
class MixedWindowRuleTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    /** 14–17/12 term with {@code term} minutes, 18/12 (vacation from 18/12) with {@code vacation} minutes. */
    private static WorkFixtures.Sheet mixed(int term, int vacation) {
        WorkFixtures.Sheet sheet = sheet().vacation("2026-12-18", "2026-12-31");
        for (int i = 0; i < 4; i++) {
            sheet.on(MON.plusDays(i), term / 4 + (i < term % 4 ? 1 : 0), Kind.PLANNED);
        }
        return sheet.on(d("2026-12-18"), vacation, Kind.PLANNED);
    }

    @Test
    void allDatesOverTheLimitButTheTermPartNot() {
        Evaluation e = engine.evaluate(mixed(1440, 300).ctx(), SUN, SUN);
        WindowCheck check = check(e, RuleBook.MIXED_WINDOW, SUN);
        assertThat(check.severity()).isEqualTo(Severity.INFO);
        assertThat(check.forecastMinutes()).isEqualTo(1740);
        assertThat(check.limitMinutes()).isNull();
        assertThat(check.from()).isEqualTo(MON);
        assertThat(check(e, RuleBook.TERM_WEEK, SUN).severity()).isEqualTo(Severity.WARNING);
        assertThat(e.status()).as("INFO never sets the status").isEqualTo(Severity.WARNING);

        WorkWarning warning = warnings(e, RuleBook.MIXED_WINDOW).get(0);
        assertThat(warning.code()).isEqualTo("MIXED_WINDOW_INFO");
        assertThat(warning.message()).isEqualTo("7 ngày 14–20/12 có cả ngày học và ngày nghỉ dài, tổng cộng 29 giờ."
                + " Quy định không nói rõ cách tính trường hợp này; hãy hỏi nhà trường.");
        assertThat(warning.verification()).isEqualTo("UNVERIFIED");
        assertThat(warning.limitMinutes()).isNull();
        assertThat(warning.remainingMinutes()).isNull();
        assertThat(warning.exceededMinutes()).isNull();
        assertThat(warning.basis()).isNull();
        assertThat(warning.basisNote()).isNull();
    }

    @Test
    void consecutiveMixedWindowsAreOneWarning() {
        // windows ending 18, 19 and 20/12 all hold 14–18/12
        Evaluation e = engine.evaluate(mixed(1440, 300).ctx(), d("2026-12-15"), d("2026-12-24"));
        assertThat(checks(e, RuleBook.MIXED_WINDOW)).extracting(WindowCheck::to)
                .containsExactly(d("2026-12-18"), d("2026-12-19"), d("2026-12-20"));
        WorkWarning warning = warnings(e, RuleBook.MIXED_WINDOW).get(0);
        assertThat(warning.windowCount()).isEqualTo(3);
        assertThat(warning.to()).isEqualTo(d("2026-12-18"));
        assertThat(warning.message()).endsWith(" (3 khoảng 7 ngày liên tiếp ở mức này.)");
    }

    @Test
    void notWhenTheWholeWindowIsWithinTheLimit() {
        assertThat(checks(engine.evaluate(mixed(1440, 240).ctx(), SUN, SUN), RuleBook.MIXED_WINDOW)).isEmpty();
        assertThat(checks(engine.evaluate(mixed(1440, 241).ctx(), SUN, SUN), RuleBook.MIXED_WINDOW)).hasSize(1);
    }

    @Test
    void notWhenTheTermPartAloneGoesOver() {
        Evaluation e = engine.evaluate(mixed(1681, 100).ctx(), SUN, SUN);
        assertThat(checks(e, RuleBook.MIXED_WINDOW)).isEmpty();
        assertThat(check(e, RuleBook.TERM_WEEK, SUN).severity()).isEqualTo(Severity.LIMIT_EXCEEDED);
        // exactly at the limit, the term part does not go over: both show
        Evaluation reached = engine.evaluate(mixed(1680, 100).ctx(), SUN, SUN);
        assertThat(check(reached, RuleBook.MIXED_WINDOW, SUN)).isNotNull();
        assertThat(check(reached, RuleBook.TERM_WEEK, SUN).severity()).isEqualTo(Severity.LIMIT_REACHED);
    }

    @Test
    void onlyWindowsHoldingBothKindsOfDates() {
        // no vacation date in the window: the term rule alone speaks
        Evaluation term = engine.evaluate(sheet().spread(MON, 1800, Kind.PLANNED).ctx(), SUN, SUN);
        assertThat(checks(term, RuleBook.MIXED_WINDOW)).isEmpty();
        // no term date in the window
        WorkFixtures.Sheet all = sheet().vacation("2026-12-01", "2026-12-31");
        for (int i = 0; i < 7; i++) {
            all.on(MON.plusDays(i), 300, Kind.PLANNED);
        }
        assertThat(checks(engine.evaluate(all.ctx(), SUN, SUN), RuleBook.MIXED_WINDOW)).isEmpty();
    }

    @Test
    void needsItsOwnVersionAndTheTermLimit() {
        assertThat(checks(engine.evaluate(mixed(1440, 300).rules(without(RuleBook.MIXED_WINDOW)).ctx(), SUN, SUN),
                RuleBook.MIXED_WINDOW)).isEmpty();
        assertThat(checks(engine.evaluate(mixed(1440, 300).rules(without(RuleBook.TERM_WEEK)).ctx(), SUN, SUN),
                RuleBook.MIXED_WINDOW)).isEmpty();
    }

    @Test
    void actualLevelAndUnconfirmedMinutes() {
        WorkContext recorded = sheet().vacation("2026-12-18", "2026-12-31").spread(MON, 1440, Kind.ACTUAL)
                .on(d("2026-12-18"), 300, Kind.ACTUAL).ctx();
        WindowCheck actual = check(engine.evaluate(recorded, SUN, SUN), RuleBook.MIXED_WINDOW, SUN);
        assertThat(actual.actualSeverity()).isEqualTo(Severity.INFO);
        assertThat(actual.actualMinutes()).isEqualTo(1740);
        assertThat(actual.includesUnconfirmed()).isFalse();

        WorkContext pending = sheet().vacation("2026-12-18", "2026-12-31").spread(MON, 1440, Kind.ACTUAL)
                .on(d("2026-12-18"), 300, Kind.PENDING).ctx();
        WindowCheck mixed = check(engine.evaluate(pending, SUN, SUN), RuleBook.MIXED_WINDOW, SUN);
        assertThat(mixed.actualSeverity()).isEqualTo(Severity.NORMAL);
        assertThat(mixed.includesUnconfirmed()).as("pending minutes on the vacation date count here").isTrue();
    }
}
