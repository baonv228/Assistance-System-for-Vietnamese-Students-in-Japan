package com.sep490.vsa.feature.work.income;

import java.time.YearMonth;
import java.util.List;

/**
 * The result of {@link IncomeCalculator#compute}: one line per (month, place) that has at least one counted shift,
 * sorted by month then placeId. Totals are sums of the lines (each line was rounded once). FINAL.
 */
public record IncomeReport(List<IncomeLine> lines) {

    public static IncomeReport empty() {
        return new IncomeReport(List.of());
    }

    public List<IncomeLine> month(YearMonth month) {
        return lines.stream().filter(l -> l.month().equals(month)).toList();
    }

    public List<IncomeLine> place(long placeId) {
        return lines.stream().filter(l -> l.placeId() == placeId).toList();
    }

    /** The sum of some lines as one line (month and placeId of the first, or null / 0 when empty). */
    public static IncomeLine sum(List<IncomeLine> lines) {
        YearMonth month = lines.isEmpty() ? null : lines.get(0).month();
        long place = lines.isEmpty() ? 0 : lines.get(0).placeId();
        int shifts = 0, minutes = 0, night = 0, overtime = 0, days = 0, without = 0;
        boolean estimated = false;
        long base = 0, nightYen = 0, overtimeYen = 0, transport = 0;
        for (IncomeLine l : lines) {
            shifts += l.shifts();
            minutes += l.minutes();
            night += l.nightMinutes();
            overtime += l.overtimeMinutes();
            days += l.workDays();
            without += l.minutesWithoutWage();
            estimated |= l.nightEstimated();
            base += l.baseYen();
            nightYen += l.nightYen();
            overtimeYen += l.overtimeYen();
            transport += l.transportYen();
        }
        return new IncomeLine(month, place, shifts, minutes, night, overtime, days, without, estimated, base, nightYen,
                overtimeYen, transport);
    }
}
