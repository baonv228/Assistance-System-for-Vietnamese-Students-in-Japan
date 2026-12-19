package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;

/**
 * The main result of a simulation ("Kiểm tra nhận thêm ca", the live preview of the shift form): one TERM_WEEK window
 * or VACATION_DAY date the proposed shift counts in, before and after, both read under one {@link Allocation}, so
 * {@code after.forecastMinutes = before.forecastMinutes + addedMinutes} (QA report 16/12/2026, BUG-W002 / BUG-W003).
 * All fields null when no rule applies to any date of the shift.
 *
 * @param before     the same window or date without the proposed shift (and, for an edit, without the shift's old
 *                   version)
 * @param after      the worst window or date holding the proposed shift, with it
 * @param allocation the allocation of {@code after}: the one with the higher forecast there (BR-W03), SPLIT on a tie
 */
public record WindowComparison(WindowSummary before, WindowSummary after, Allocation allocation) {

    static final WindowComparison NONE = new WindowComparison(null, null, null);

    /** after − before: what the proposed shift adds to that window or date; null without a summary. */
    public Integer addedMinutes() {
        return after == null || before == null ? null : after.forecastMinutes() - before.forecastMinutes();
    }
}
