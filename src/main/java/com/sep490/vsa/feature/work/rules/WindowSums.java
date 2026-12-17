package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.DayTotals;
import com.sep490.vsa.feature.work.calc.RollingWindows;

import java.time.LocalDate;

/**
 * Sums of every 7-date window [e − 6, e] of one {@link DayTotals}, with prefix sums (O(n), BR-W04): minutes of term
 * dates only (dates outside a long vacation) and of all dates, number of term and vacation dates. Index = index of the
 * window's last date in the totals; the first 6 windows of the totals are partial, so callers read windows whose first
 * date lies in the totals. Spring-free.
 */
final class WindowSums {

    final DayTotals totals;
    final int[] termForecast;
    final int[] termActual;
    final int[] termPending;
    final int[] termDates;
    final int[] vacationDates;
    final int[] allForecast;
    final int[] allActual;
    final int[] allPending;

    private WindowSums(DayTotals totals) {
        this.totals = totals;
        int[] forecast = totals.forecastArray();
        int[] actual = totals.actualArray();
        int[] pending = totals.pendingArray();
        boolean[] vacation = totals.vacationArray();
        int n = forecast.length;
        int[] tf = new int[n];
        int[] ta = new int[n];
        int[] tp = new int[n];
        int[] term = new int[n];
        int[] vac = new int[n];
        for (int i = 0; i < n; i++) {
            if (vacation[i]) {
                vac[i] = 1;
            } else {
                tf[i] = forecast[i];
                ta[i] = actual[i];
                tp[i] = pending[i];
                term[i] = 1;
            }
        }
        int w = RollingWindows.WEEK;
        this.termForecast = RollingWindows.windowSums(tf, w);
        this.termActual = RollingWindows.windowSums(ta, w);
        this.termPending = RollingWindows.windowSums(tp, w);
        this.termDates = RollingWindows.windowSums(term, w);
        this.vacationDates = RollingWindows.windowSums(vac, w);
        this.allForecast = RollingWindows.windowSums(forecast, w);
        this.allActual = RollingWindows.windowSums(actual, w);
        this.allPending = RollingWindows.windowSums(pending, w);
    }

    static WindowSums of(DayTotals totals) {
        return new WindowSums(totals);
    }

    /** Index of the window ending on the date; the whole window must lie in the totals. */
    int index(LocalDate end) {
        Levels.requireCovered(totals, end.minusDays(RollingWindows.WEEK - 1), end);
        return totals.index(end);
    }
}
