package com.sep490.vsa.feature.work.income;

import java.time.LocalDate;

/**
 * One row of {@code work_income_thresholds} (Phase 3, BR-W13): a yearly income figure the member may compare their
 * estimate with, with its official source. A reference, never a statement about the member's tax. FINAL.
 *
 * @param appliesTo "ALL" or "STUDENT" (only with 勤労学生控除)
 * @param label     short Vietnamese name shown to members
 */
public record IncomeThreshold(long id, String code, int taxYear, long amountYen, String appliesTo, String label,
                              String sourceUrl, LocalDate verifiedOn, String verification, String note) {

    public boolean verified() {
        return "VERIFIED".equals(verification);
    }
}
