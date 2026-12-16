package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MIXED_WINDOW (BR-W05, D-02, UNVERIFIED): a window [e − 6, e] holding at least one term date and one long-vacation
 * date where the minutes of <b>all</b> its dates go over the TERM_WEEK limit on e while its term minutes do not (≤
 * limit). No official rule says how such a window counts, so this is INFO only (never the status). Needs a
 * MIXED_WINDOW version and a TERM_WEEK version with a limit on e. The check carries the minutes of all dates and no
 * limit (the MIXED_WINDOW version has none). Spring-free.
 */
public final class MixedWindowRule implements WorkRule {

    @Override
    public String code() {
        return RuleBook.MIXED_WINDOW;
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
            Optional<RuleVersion> version = ctx.rules().at(RuleBook.MIXED_WINDOW, end);
            Optional<Integer> termLimit = Levels.limit(ctx.rules(), RuleBook.TERM_WEEK, end);
            if (version.isEmpty() || termLimit.isEmpty()) {
                continue;
            }
            int i = sums.index(end);
            if (sums.termDates[i] == 0 || sums.vacationDates[i] == 0) {
                continue;
            }
            int limit = termLimit.get();
            if (!mixed(sums.allForecast[i], sums.termForecast[i], limit)) {
                continue;
            }
            Severity actualSeverity = mixed(sums.allActual[i], sums.termActual[i], limit) ? Severity.INFO
                    : Severity.NORMAL;
            out.add(new WindowCheck(RuleBook.MIXED_WINDOW, end.minusDays(6), end, null, sums.allActual[i],
                    sums.allForecast[i], version.get().limitMinutes(), Severity.INFO, actualSeverity,
                    sums.allPending[i] > 0, false));
        }
        return out;
    }

    private static boolean mixed(int allMinutes, int termMinutes, int limit) {
        return allMinutes > limit && termMinutes <= limit;
    }
}
