package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * TERM_WEEK (BR-W04, BR-W06): for every window [e − 6, e] with e in [from, to] and a TERM_WEEK version on e, the
 * minutes of its term dates (dates outside a long vacation, every place added up) against the version's limit (1,680).
 * Any 7 consecutive dates, across weeks, months and years: the conservative reading (design §5). A window without a
 * term date is skipped. Levels: forecast &lt; warn → none; warn ≤ forecast &lt; limit → WARNING; = limit →
 * LIMIT_REACHED; &gt; limit → LIMIT_EXCEEDED; the same scale with the actual minutes gives actualSeverity.
 * includesUnconfirmed = PENDING minutes on the window's term dates. Spring-free.
 */
public final class TermWeekLimitRule implements WorkRule {

    @Override
    public String code() {
        return RuleBook.TERM_WEEK;
    }

    @Override
    public List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from,
                                   LocalDate to) {
        List<WindowCheck> out = new ArrayList<>();
        if (to.isBefore(from)) {
            return out;
        }
        WindowSums sums = WindowSums.of(totals);
        for (LocalDate end = from; !end.isAfter(to); end = end.plusDays(1)) {
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.TERM_WEEK, end);
            if (limit.isEmpty()) {
                continue;
            }
            int i = sums.index(end);
            if (sums.termDates[i] == 0) {
                continue;
            }
            int forecast = sums.termForecast[i];
            int actual = sums.termActual[i];
            Severity severity = Levels.term(forecast, ctx.warnMinutes(), limit.get());
            if (severity == Severity.NORMAL) {
                continue;
            }
            out.add(new WindowCheck(RuleBook.TERM_WEEK, end.minusDays(6), end, null, actual, forecast, limit.get(),
                    severity, Levels.term(actual, ctx.warnMinutes(), limit.get()), sums.termPending[i] > 0, false));
        }
        return out;
    }
}
