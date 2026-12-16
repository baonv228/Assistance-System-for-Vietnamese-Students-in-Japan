package com.sep490.vsa.feature.work.income;

import java.time.LocalDate;

/**
 * One row of {@code work_place_wages} (BR-W19, D-09 option B): what a place pays from a date on, until the next version
 * of the same place starts. FINAL.
 *
 * @param effectiveFrom      first Japan date it applies; {@link #FROM_START} = "từ đầu" (before any shift)
 * @param hourlyWageYen      1–20,000 (the service checks; the table allows up to 100,000)
 * @param nightPremiumPct    0–100, what the member's contract pays extra for 22:00–5:00 (default 25)
 * @param transportYenPerDay 0–10,000 commuting allowance per working day at the place (0 = none)
 */
public record WageVersion(long id, long placeId, LocalDate effectiveFrom, int hourlyWageYen, int nightPremiumPct,
                          int transportYenPerDay) {

    /** "Từ đầu": the date stored for a wage that applies before any shift (same sentinel as work_rule_versions). */
    public static final LocalDate FROM_START = LocalDate.of(2000, 1, 1);

    public boolean fromStart() {
        return FROM_START.equals(effectiveFrom);
    }
}
