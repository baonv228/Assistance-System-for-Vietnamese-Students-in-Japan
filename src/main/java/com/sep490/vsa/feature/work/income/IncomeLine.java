package com.sep490.vsa.feature.work.income;

import java.time.YearMonth;

/**
 * The estimate of one month at one place (D-19, D-20, D-21). FINAL.
 *
 * @param month              calendar month of the shifts' start dates (Japan); payroll closing dates (締め日) are not
 *                           modelled
 * @param shifts             counted shifts started in the month at the place
 * @param minutes            their worked minutes (with or without a wage)
 * @param nightMinutes       worked night minutes ({@link NightMinutes#worked}) of the shifts with a wage
 * @param overtimeMinutes    estimated overtime minutes ({@link OvertimeMinutes}) of the shifts with a wage
 * @param workDays           distinct start dates with a shift that has a wage (transport days)
 * @param minutesWithoutWage worked minutes of shifts with no wage version on their start date (not in the money)
 * @param nightEstimated     some night minutes rest on an assumed break ({@link NightMinutes#estimated})
 * @param baseYen            Σ wage × minutes / 60, rounded once half up
 * @param nightYen           Σ wage × nightMinutes × nightPremiumPct / 6,000, rounded once half up
 * @param overtimeYen        Σ wage × overtimeMinutes × OVERTIME_PREMIUM % on the shift's date / 6,000, rounded once
 * @param transportYen       Σ over workDays of the version's transportYenPerDay (no rounding)
 */
public record IncomeLine(YearMonth month, long placeId, int shifts, int minutes, int nightMinutes, int overtimeMinutes,
                         int workDays, int minutesWithoutWage, boolean nightEstimated, long baseYen, long nightYen,
                         long overtimeYen, long transportYen) {

    /** Estimated gross pay before any deduction: base + night + overtime + transport. */
    public long grossYen() {
        return baseYen + nightYen + overtimeYen + transportYen;
    }
}
