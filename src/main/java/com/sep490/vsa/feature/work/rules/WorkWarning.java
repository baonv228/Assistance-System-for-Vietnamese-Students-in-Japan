package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;

/**
 * A warning as the API sends it (design §10.3); serialised by Jackson as is (LocalDate → "2026-12-15").
 * <p>
 * Codes: TERM_WEEK_WARNING, TERM_WEEK_REACHED, TERM_WEEK_EXCEEDED, VACATION_DAY_REACHED, VACATION_DAY_EXCEEDED,
 * MIXED_WINDOW_INFO, LABOR_DAY_INFO, LABOR_BREAK_INFO, PROHIBITED_WORKPLACE; Phase 2: LABOR_WEEK_INFO (from = Monday,
 * to = Sunday of the week).
 *
 * @param message      Vietnamese sentence for the page; never claims the member is "legal" or "safe" (BR-W15)
 * @param basis        TERM_WEEK: "ROLLING_7_DAYS"; VACATION_DAY / LABOR_DAY: "PER_DAY"; LABOR_BREAK: "PER_SHIFT";
 *                     LABOR_WEEK: "PER_WEEK"; else null
 * @param basisNote    e.g. "Cách tính thận trọng: xét mọi 7 ngày liên tiếp."; null when none
 * @param verification "VERIFIED" or "UNVERIFIED" (from the rule version)
 * @param windowCount  how many consecutive windows / dates of the same rule and level this warning stands for (≥ 1);
 *                     from/to and the numbers are those of the worst one
 * @param shiftId      LABOR_BREAK_INFO only
 */
public record WorkWarning(String code, Severity severity, Severity actualSeverity, String ruleCode, String message,
                          LocalDate from, LocalDate to, Integer actualMinutes, Integer forecastMinutes,
                          Integer limitMinutes, Integer remainingMinutes, Integer exceededMinutes, String sourceUrl,
                          String verification, String basis, String basisNote, boolean includesUnconfirmed,
                          boolean allocationSensitive, int windowCount, Long shiftId) {
}
