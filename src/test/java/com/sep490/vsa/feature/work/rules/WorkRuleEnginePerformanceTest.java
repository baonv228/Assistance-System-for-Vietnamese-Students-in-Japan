package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.calc.VacationCalendar.Period;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract §5: one evaluation of 400 dates with 2,000 shifts runs in well under 50 ms on a laptop. The bound here is
 * generous (500 ms, best of several runs after a warm-up) so a busy build machine does not fail it.
 */
class WorkRuleEnginePerformanceTest {

    @Test
    void fourHundredDatesAndTwoThousandShifts() {
        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate to = from.plusDays(WorkRuleEngine.MAX_RANGE_DAYS - 1);
        Random random = new Random(1);
        List<ShiftSpan> shifts = new ArrayList<>();
        ShiftSpan.Kind[] kinds = ShiftSpan.Kind.values();
        for (int i = 0; i < 2_000; i++) {
            LocalDateTime start = from.minusDays(8).atStartOfDay().plusMinutes(15L * random.nextInt(416 * 96));
            int duration = 60 + random.nextInt(600);
            shifts.add(new ShiftSpan(i + 1, 1 + random.nextInt(5), start, start.plusMinutes(duration),
                    random.nextInt(60), kinds[random.nextInt(kinds.length)]));
        }
        VacationCalendar vacations = new VacationCalendar(List.of(
                new Period(1, "Nghỉ xuân", LocalDate.of(2026, 2, 10), LocalDate.of(2026, 4, 5)),
                new Period(2, "Nghỉ hè", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 20)),
                new Period(3, "Nghỉ đông", LocalDate.of(2026, 12, 24), LocalDate.of(2027, 1, 7))));
        WorkContext ctx = new WorkContext(shifts, vacations, RuleBook.defaults(), 1440);
        WorkRuleEngine engine = new WorkRuleEngine();

        Evaluation e = null;
        for (int i = 0; i < 5; i++) {
            e = engine.evaluate(ctx, from, to);
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            long started = System.nanoTime();
            e = engine.evaluate(ctx, from, to);
            best = Math.min(best, System.nanoTime() - started);
        }
        long capacitiesStarted = System.nanoTime();
        engine.capacities(ctx, from, to);
        long capacities = System.nanoTime() - capacitiesStarted;
        System.out.printf("Work rule engine: evaluate(400 dates, 2000 shifts) best %.1f ms, capacities %.1f ms,"
                + " %d warnings%n", best / 1e6, capacities / 1e6, e.warnings().size());
        assertThat(e.checks()).isNotEmpty();
        assertThat(best / 1_000_000).isLessThan(500);
        assertThat(capacities / 1_000_000).isLessThan(500);
    }
}
