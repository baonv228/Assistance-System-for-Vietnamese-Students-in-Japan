package com.sep490.vsa.feature.work.income;

import java.time.LocalDate;

/**
 * One minimum wage of {@code work_rules} (BR-W12, REG-MW-01): the regional minimum wage of a prefecture from a date on, until
 * the next row of the same prefecture. FINAL.
 *
 * @param verification "VERIFIED" or "UNVERIFIED"; only VERIFIED rows produce a warning
 */
public record MinWage(long id, String prefectureCode, LocalDate effectiveFrom, int hourlyYen, Integer fiscalYear,
                      String sourceUrl, LocalDate verifiedOn, String verification, String note) {

    public boolean verified() {
        return "VERIFIED".equals(verification);
    }
}
