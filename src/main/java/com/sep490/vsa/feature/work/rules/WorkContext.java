package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.VacationCalendar;

import java.util.List;

/**
 * Everything the rules need about one member. The caller (service) loads every non-cancelled shift of the member whose
 * counted time overlaps [from − 8 days 00:00, to + 9 days 00:00) Japan time for an evaluation of [from, to], so the
 * engine has the 6 dates before the first window and the 6 dates after the last one (capacity), plus shifts crossing
 * midnight into them.
 *
 * @param warnMinutes product threshold of TERM_WEEK WARNING ({@code system_settings.work_warn_minutes}, default 1440)
 */
public record WorkContext(List<ShiftSpan> shifts, VacationCalendar vacations, RuleBook rules, int warnMinutes) {

    public WorkContext {
        shifts = List.copyOf(shifts);
    }
}
