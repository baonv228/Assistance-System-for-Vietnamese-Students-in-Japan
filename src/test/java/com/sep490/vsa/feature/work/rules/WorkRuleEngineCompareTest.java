package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.sep490.vsa.feature.work.rules.WorkFixtures.d;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.sheet;
import static com.sep490.vsa.feature.work.rules.WorkFixtures.without;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link WorkRuleEngine#compare}, {@link WorkRuleEngine#counts} and {@link WorkRuleEngine#warningsOf}: the simulation's
 * main result is a window or date the proposed shift counts in, read before and after under one allocation (QA report
 * 16/12/2026, BUG-W002 / BUG-W003).
 */
class WorkRuleEngineCompareTest {

    private final WorkRuleEngine engine = new WorkRuleEngine();

    @Test
    @DisplayName("Trước và sau được đọc theo cùng một cách tính, kể cả khi trước đó cách kia nặng hơn")
    void beforeIsReadUnderTheAllocationOfAfter() {
        // 26/12 already holds 360 minutes when split at midnight, 0 when counted on start dates
        WorkFixtures.Sheet base = sheet().vacation("2026-12-24", "2027-01-07")
                .shift("2026-12-25T22:00", "2026-12-26T06:00", 0, Kind.PLANNED);
        WorkContext baseline = base.ctx();
        ShiftSpan day = new ShiftSpan(0, 1, LocalDateTime.parse("2026-12-26T12:00"),
                LocalDateTime.parse("2026-12-27T12:00"), 0, Kind.PLANNED);
        WorkContext after = with(baseline, day);

        WindowComparison result = engine.compare(baseline, after, List.of(d("2026-12-26"), d("2026-12-27")));
        // 26/12 after: split 360 + 720 = 1080, on start dates 0 + 1440 = 1440 → START_DAY
        assertThat(result.allocation()).isEqualTo(Allocation.START_DAY);
        assertThat(result.after().to()).isEqualTo(d("2026-12-26"));
        assertThat(result.after().forecastMinutes()).isEqualTo(1440);
        // before under START_DAY: 0 (the 360 of the split reading would mix two ways of counting)
        assertThat(result.before().to()).isEqualTo(d("2026-12-26"));
        assertThat(result.before().forecastMinutes()).isZero();
        assertThat(result.before().severity()).isEqualTo(Severity.NORMAL);
        assertThat(result.addedMinutes()).isEqualTo(1440);
    }

    @Test
    @DisplayName("Ngày hay cửa sổ ca không có phút nào thì không bao giờ được chọn, dù nặng hơn")
    void windowsAndDatesWithoutTheShiftAreNeverTaken() {
        WorkContext baseline = sheet().vacation("2026-12-24", "2027-01-07")
                .on(d("2026-12-27"), 500, Kind.PLANNED)                  // 27/12 over its 8 hours
                .spread(d("2026-12-18"), 1740, Kind.PLANNED)             // 18–23/12: 1740 term minutes
                .ctx();
        ShiftSpan proposed = new ShiftSpan(0, 1, LocalDateTime.parse("2026-12-24T10:00"),
                LocalDateTime.parse("2026-12-24T12:00"), 0, Kind.PLANNED);
        WindowComparison result = engine.compare(baseline, with(baseline, proposed), List.of(d("2026-12-24")));
        assertThat(result.after().rule()).isEqualTo(RuleBook.VACATION_DAY);
        assertThat(result.after().to()).isEqualTo(d("2026-12-24"));
        assertThat(result.after().forecastMinutes()).isEqualTo(120);
        assertThat(result.before().forecastMinutes()).isZero();
        // the old "worst over the range" took the 18–24/12 window (term minutes only, 24/12 adds none)
        assertThat(engine.worst(with(baseline, proposed), d("2026-12-24"), d("2026-12-30")).rule())
                .isEqualTo(RuleBook.TERM_WEEK);
    }

    @Test
    @DisplayName("Không có quy định nào áp dụng cho ngày của ca: không có kết quả chính")
    void noRuleNoResult() {
        WorkContext baseline = sheet().rules(without(RuleBook.TERM_WEEK)).ctx();
        ShiftSpan proposed = new ShiftSpan(0, 1, LocalDateTime.parse("2027-01-20T10:00"),
                LocalDateTime.parse("2027-01-20T12:00"), 0, Kind.PLANNED);
        WindowComparison result = engine.compare(baseline, with(baseline, proposed), List.of(d("2027-01-20")));
        assertThat(result.after()).isNull();
        assertThat(result.before()).isNull();
        assertThat(result.allocation()).isNull();
        assertThat(result.addedMinutes()).isNull();
    }

    @Test
    @DisplayName("counts: cửa sổ kỳ học cần một ngày học của ca, lời nhắc nghỉ theo đúng ca, quy định khác theo ngày")
    void whichChecksAShiftCountsIn() {
        WorkContext ctx = sheet().vacation("2026-12-24", "2027-01-07").ctx();
        List<LocalDate> vacationDate = List.of(d("2026-12-24"));
        WindowCheck term = check(RuleBook.TERM_WEEK, "2026-12-18", "2026-12-24", null);
        WindowCheck mixed = check(RuleBook.MIXED_WINDOW, "2026-12-18", "2026-12-24", null);
        WindowCheck day = check(RuleBook.VACATION_DAY, "2026-12-24", "2026-12-24", null);
        WindowCheck otherDay = check(RuleBook.VACATION_DAY, "2026-12-27", "2026-12-27", null);
        WindowCheck ownBreak = check(RuleBook.LABOR_BREAK, "2026-12-24", "2026-12-24", 0L);
        WindowCheck otherBreak = check(RuleBook.LABOR_BREAK, "2026-12-24", "2026-12-24", 7L);
        assertThat(WorkRuleEngine.counts(ctx, term, vacationDate, 0)).isFalse();
        assertThat(WorkRuleEngine.counts(ctx, mixed, vacationDate, 0)).isTrue();
        assertThat(WorkRuleEngine.counts(ctx, day, vacationDate, 0)).isTrue();
        assertThat(WorkRuleEngine.counts(ctx, otherDay, vacationDate, 0)).isFalse();
        assertThat(WorkRuleEngine.counts(ctx, ownBreak, vacationDate, 0)).isTrue();
        assertThat(WorkRuleEngine.counts(ctx, otherBreak, vacationDate, 0)).isFalse();
        // a night shift from the last vacation date into the term: its term part counts in the term windows
        List<LocalDate> night = List.of(d("2027-01-07"), d("2027-01-08"));
        assertThat(WorkRuleEngine.counts(ctx, check(RuleBook.TERM_WEEK, "2027-01-02", "2027-01-08", null), night, 0))
                .isTrue();
        assertThat(WorkRuleEngine.counts(ctx, check(RuleBook.TERM_WEEK, "2027-01-01", "2027-01-07", null), night, 0))
                .isFalse();
    }

    @Test
    @DisplayName("warningsOf trên mọi check của một lần đánh giá cho đúng danh sách cảnh báo của lần đánh giá đó")
    void warningsOfEveryCheckAreTheEvaluationsWarnings() {
        Random random = new Random(20261216L);
        for (int run = 0; run < 200; run++) {
            WorkContext ctx = WorkFixtures.randomContext(random, d("2026-12-01"), d("2027-01-31"), 1440);
            Evaluation evaluation = engine.evaluate(ctx, d("2026-12-10"), d("2027-01-20"));
            assertThat(engine.warningsOf(ctx, evaluation.checks())).isEqualTo(evaluation.warnings());
        }
    }

    /**
     * Random sheets and proposed shifts (fixed seed): the result is a window or date the shift has minutes in, the worst
     * of those after the change, and after − before is exactly the shift's minutes there under the allocation used.
     */
    @Test
    @DisplayName("Ngẫu nhiên: sau = trước + phần của ca, và là cửa sổ/ngày nặng nhất trong các cửa sổ/ngày chứa ca")
    void afterIsBeforePlusTheShiftsShareAndTheWorstHoldingIt() {
        Random random = new Random(1612L);
        int compared = 0;
        for (int run = 0; run < 1500; run++) {
            WorkContext baseline = WorkFixtures.randomContext(random, d("2026-12-01"), d("2027-01-31"), 1440);
            LocalDateTime start = d("2026-12-05").atStartOfDay().plusMinutes(15L * random.nextInt(50 * 96));
            int duration = 30 + random.nextInt(ShiftMinutes.MAX_SHIFT_MINUTES - 30);
            int breakMinutes = random.nextInt(Math.min(91, duration));
            ShiftSpan proposed = new ShiftSpan(0, 1, start, start.plusMinutes(duration), breakMinutes,
                    random.nextBoolean() ? Kind.PLANNED : Kind.ACTUAL);
            WorkContext after = with(baseline, proposed);
            List<LocalDate> dates = new ArrayList<>(ShiftMinutes.perDay(proposed.start(), proposed.end(),
                    proposed.breakMinutes(), Allocation.SPLIT).keySet());

            WindowComparison result = engine.compare(baseline, after, dates);
            List<WindowSummary> holding = holding(after, dates);
            if (holding.isEmpty()) {
                assertThat(result.after()).isNull();
                continue;
            }
            compared++;
            WindowSummary got = result.after();
            assertThat(got).isNotNull();
            assertThat(result.before().rule()).isEqualTo(got.rule());
            assertThat(result.before().to()).isEqualTo(got.to());
            assertThat(result.addedMinutes()).as("run %d", run)
                    .isEqualTo(share(after, proposed, result.allocation(), got));
            for (WindowSummary candidate : holding) {
                int bySeverity = candidate.severity().compareTo(got.severity());
                assertThat(bySeverity).as("run %d: %s worse than %s", run, candidate, got).isLessThanOrEqualTo(0);
                if (bySeverity == 0) {
                    assertThat(candidate.forecastMinutes() - candidate.limitMinutes())
                            .isLessThanOrEqualTo(got.forecastMinutes() - got.limitMinutes());
                }
            }
        }
        assertThat(compared).isGreaterThan(1000);
    }

    // ---------------------------------------------------------------- helpers

    private static WorkContext with(WorkContext ctx, ShiftSpan shift) {
        List<ShiftSpan> shifts = new ArrayList<>(ctx.shifts());
        shifts.add(shift);
        return new WorkContext(shifts, ctx.vacations(), ctx.rules(), ctx.warnMinutes());
    }

    private static WindowCheck check(String rule, String from, String to, Long shiftId) {
        return new WindowCheck(rule, d(from), d(to), shiftId, 0, 600, 480, Severity.INFO, Severity.NORMAL, false,
                false);
    }

    /** Every TERM_WEEK window holding a term date of the shift and every vacation date of it, as the engine reads them. */
    private List<WindowSummary> holding(WorkContext ctx, List<LocalDate> dates) {
        List<WindowSummary> out = new ArrayList<>();
        for (LocalDate day : dates) {
            if (ctx.vacations().at(day).isPresent()) {
                WindowSummary summary = engine.vacationDay(ctx, day);
                if (summary != null) {
                    out.add(summary);
                }
            } else {
                for (int k = 0; k < 7; k++) {
                    WindowSummary summary = engine.termWindow(ctx, day.plusDays(k));
                    if (summary != null) {
                        out.add(summary);
                    }
                }
            }
        }
        return out;
    }

    /** The shift's minutes in the window or date of {@code summary} under {@code allocation}. */
    private static int share(WorkContext ctx, ShiftSpan shift, Allocation allocation, WindowSummary summary) {
        Map<LocalDate, Integer> perDay = ShiftMinutes.perDay(shift.start(), shift.end(), shift.breakMinutes(),
                allocation);
        int sum = 0;
        for (Map.Entry<LocalDate, Integer> part : perDay.entrySet()) {
            LocalDate day = part.getKey();
            boolean inside = !day.isBefore(summary.from()) && !day.isAfter(summary.to());
            boolean counted = RuleBook.VACATION_DAY.equals(summary.rule()) || ctx.vacations().at(day).isEmpty();
            if (inside && counted) {
                sum += part.getValue();
            }
        }
        return sum;
    }
}
