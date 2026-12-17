package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;

/**
 * Numbers of one TERM_WEEK window (term dates only) or one VACATION_DAY date, for the status card and the simulation's
 * "before / after". Numbers are those of the allocation with the higher forecast.
 *
 * @param rule             TERM_WEEK or VACATION_DAY
 * @param remainingMinutes max(0, limit − forecast)
 * @param exceededMinutes  max(0, forecast − limit)
 * @param mixed            TERM_WEEK window that also holds long-vacation dates (their minutes are not counted here)
 */
public record WindowSummary(String rule, LocalDate from, LocalDate to, int limitMinutes, int actualMinutes,
                            int plannedMinutes, int forecastMinutes, int remainingMinutes, int exceededMinutes,
                            Severity severity, Severity actualSeverity, boolean includesUnconfirmed,
                            boolean allocationSensitive, boolean mixed) {
}
