package com.sep490.vsa.feature.work.calc;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * The member's long vacations (長期休業 as set by the school's 学則), dates inclusive at both ends (BR-W05). Periods do
 * not overlap (the service refuses overlapping ones). Spring-free.
 * <p>
 * CONTRACT (owned by the core agent; signatures fixed).
 */
public final class VacationCalendar {

    /** One declared long vacation, start and end included. */
    public record Period(long id, String name, LocalDate start, LocalDate end) {
        public boolean contains(LocalDate day) {
            return !day.isBefore(start) && !day.isAfter(end);
        }
    }

    private final List<Period> periods;

    public VacationCalendar(List<Period> periods) {
        this.periods = List.copyOf(periods);
    }

    public static VacationCalendar none() {
        return new VacationCalendar(List.of());
    }

    public List<Period> periods() {
        return periods;
    }

    /** True when the date lies in a declared long vacation. */
    public boolean contains(LocalDate day) {
        return at(day).isPresent();
    }

    /** The period holding the date, if any. */
    public Optional<Period> at(LocalDate day) {
        return periods.stream().filter(p -> p.contains(day)).findFirst();
    }
}
