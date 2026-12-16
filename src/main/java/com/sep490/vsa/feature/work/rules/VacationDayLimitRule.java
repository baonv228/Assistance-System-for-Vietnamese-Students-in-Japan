package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * VACATION_DAY (BR-W05, D-12): every long-vacation date d in [from, to] with a VACATION_DAY version on d: the date's
 * minutes (every place added up) against the version's limit (480). = limit → LIMIT_REACHED, &gt; limit →
 * LIMIT_EXCEEDED, below nothing (no WARNING level for a date). Vacation boundaries are inclusive. Spring-free.
 */
public final class VacationDayLimitRule implements WorkRule {

    @Override
    public String code() {
        return RuleBook.VACATION_DAY;
    }

    @Override
    public List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from,
                                   LocalDate to) {
        List<WindowCheck> out = new ArrayList<>();
        if (to.isBefore(from)) {
            return out;
        }
        Levels.requireCovered(totals, from, to);
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!totals.vacation(day)) {
                continue;
            }
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.VACATION_DAY, day);
            if (limit.isEmpty()) {
                continue;
            }
            int forecast = totals.forecast(day);
            Severity severity = Levels.day(forecast, limit.get());
            if (severity == Severity.NORMAL) {
                continue;
            }
            int actual = totals.actual(day);
            out.add(new WindowCheck(RuleBook.VACATION_DAY, day, day, null, actual, forecast, limit.get(), severity,
                    Levels.day(actual, limit.get()), totals.pending(day) > 0, false));
        }
        return out;
    }
}
