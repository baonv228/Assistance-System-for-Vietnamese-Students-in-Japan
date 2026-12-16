package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * LABOR_DAY (D-13, INFO): Labour Standards Act art. 32/38, 8 hours a day with the hours of every employer added up.
 * Counted with START_DAY only (labour practice: a continuous shift belongs to the date it started), so the rule runs
 * once and is never allocation-sensitive. Date d in [from, to] with a LABOR_DAY version and forecast &gt; its limit
 * (480). The engine drops the dates that already have a VACATION_DAY check. Spring-free.
 */
public final class LaborDayHoursRule implements WorkRule {

    @Override
    public String code() {
        return RuleBook.LABOR_DAY;
    }

    @Override
    public Set<Allocation> allocations() {
        return Set.of(Allocation.START_DAY);
    }

    @Override
    public List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from,
                                   LocalDate to) {
        List<WindowCheck> out = new ArrayList<>();
        if (allocation != Allocation.START_DAY || to.isBefore(from)) {
            return out;
        }
        Levels.requireCovered(totals, from, to);
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.LABOR_DAY, day);
            if (limit.isEmpty()) {
                continue;
            }
            int forecast = totals.forecast(day);
            if (forecast <= limit.get()) {
                continue;
            }
            int actual = totals.actual(day);
            out.add(new WindowCheck(RuleBook.LABOR_DAY, day, day, null, actual, forecast, limit.get(), Severity.INFO,
                    actual > limit.get() ? Severity.INFO : Severity.NORMAL, totals.pending(day) > 0, false));
        }
        return out;
    }
}
