package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;

/**
 * One checked window, date or shift with a level of INFO or higher (NORMAL ones are not kept). After the engine merges
 * the two allocations there is one check per {@link #key()}, with the worse level and that allocation's numbers.
 *
 * @param ruleCode            {@link RuleBook} code
 * @param from                first date (TERM_WEEK / MIXED_WINDOW: to − 6; others: the date)
 * @param to                  last date (the window's end)
 * @param shiftId             LABOR_BREAK only, else null
 * @param actualMinutes       minutes of COMPLETED shifts that count for the rule
 * @param forecastMinutes     actual + planned minutes that count for the rule
 * @param limitMinutes        the rule's limit, null for rules without one
 * @param severity            level by forecast
 * @param actualSeverity      level by actual minutes alone
 * @param includesUnconfirmed PENDING minutes count in this window or date
 * @param allocationSensitive SPLIT and START_DAY give different levels here (BR-W03)
 */
public record WindowCheck(String ruleCode, LocalDate from, LocalDate to, Long shiftId, int actualMinutes,
                          int forecastMinutes, Integer limitMinutes, Severity severity, Severity actualSeverity,
                          boolean includesUnconfirmed, boolean allocationSensitive) {

    /** Identity of the window across evaluations: rule, last date and (LABOR_BREAK) shift. */
    public String key() {
        return ruleCode + "|" + to + (shiftId == null ? "" : "|" + shiftId);
    }
}
