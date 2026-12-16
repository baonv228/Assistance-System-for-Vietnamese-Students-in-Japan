package com.sep490.vsa.feature.work.calc;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;

/**
 * Worked minutes per Japan date over [from, to] (inclusive) for one {@link Allocation}: actual (COMPLETED), planned
 * (PLANNED + PENDING) and pending alone, plus which dates are long-vacation dates. Minutes a shift has outside
 * [from, to] are ignored. Arrays are indexed from {@code from} (index 0 = from). Spring-free.
 * <p>
 * CONTRACT (owned by the core agent; signatures fixed, bodies to be implemented and unit tested).
 */
public final class DayTotals {

    private final LocalDate from;
    private final LocalDate to;
    private final int[] actual;
    private final int[] planned;
    private final int[] pending;
    private final boolean[] vacation;

    private DayTotals(LocalDate from, LocalDate to, int[] actual, int[] planned, int[] pending, boolean[] vacation) {
        this.from = from;
        this.to = to;
        this.actual = actual;
        this.planned = planned;
        this.pending = pending;
        this.vacation = vacation;
    }

    /** Totals of the given shifts over [from, to]; from ≤ to (else IllegalArgumentException). */
    public static DayTotals of(LocalDate from, LocalDate to, Collection<ShiftSpan> shifts, Allocation allocation,
                               VacationCalendar vacations) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(shifts, "shifts");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(vacations, "vacations");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("from " + from + " is after to " + to);
        }
        int n = Math.toIntExact(ChronoUnit.DAYS.between(from, to) + 1);
        int[] actual = new int[n];
        int[] planned = new int[n];
        int[] pending = new int[n];
        boolean[] vacation = new boolean[n];
        for (ShiftSpan shift : shifts) {
            // A shift only has minutes on the dates from its start date to its end date.
            if (shift.end().toLocalDate().isBefore(from) || shift.start().toLocalDate().isAfter(to)) {
                continue;
            }
            Map<LocalDate, Integer> perDay =
                    ShiftMinutes.perDay(shift.start(), shift.end(), shift.breakMinutes(), allocation);
            for (Map.Entry<LocalDate, Integer> part : perDay.entrySet()) {
                LocalDate day = part.getKey();
                if (day.isBefore(from) || day.isAfter(to)) {
                    continue;
                }
                int i = (int) ChronoUnit.DAYS.between(from, day);
                int minutes = part.getValue();
                switch (shift.kind()) {
                    case ACTUAL -> actual[i] += minutes;
                    case PLANNED -> planned[i] += minutes;
                    case PENDING -> {
                        planned[i] += minutes;
                        pending[i] += minutes;
                    }
                }
            }
        }
        for (VacationCalendar.Period period : vacations.periods()) {
            LocalDate first = period.start().isBefore(from) ? from : period.start();
            LocalDate last = period.end().isAfter(to) ? to : period.end();
            for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
                vacation[(int) ChronoUnit.DAYS.between(from, day)] = true;
            }
        }
        return new DayTotals(from, to, actual, planned, pending, vacation);
    }

    public LocalDate from() {
        return from;
    }

    public LocalDate to() {
        return to;
    }

    /** Number of dates covered. */
    public int days() {
        return actual.length;
    }

    public boolean contains(LocalDate day) {
        return !day.isBefore(from) && !day.isAfter(to);
    }

    /** Index of the date (0 = from); IllegalArgumentException outside the range. */
    public int index(LocalDate day) {
        if (!contains(day)) {
            throw new IllegalArgumentException(day + " outside " + from + ".." + to);
        }
        return (int) ChronoUnit.DAYS.between(from, day);
    }

    public int actual(LocalDate day) {
        return actual[index(day)];
    }

    /** PLANNED + PENDING minutes. */
    public int planned(LocalDate day) {
        return planned[index(day)];
    }

    /** PENDING minutes alone (already inside {@link #planned}). */
    public int pending(LocalDate day) {
        return pending[index(day)];
    }

    /** actual + planned. */
    public int forecast(LocalDate day) {
        return actual(day) + planned(day);
    }

    public boolean vacation(LocalDate day) {
        return vacation[index(day)];
    }

    /** Copies of the per-date arrays, index 0 = from. */
    public int[] actualArray() {
        return actual.clone();
    }

    public int[] plannedArray() {
        return planned.clone();
    }

    public int[] pendingArray() {
        return pending.clone();
    }

    public int[] forecastArray() {
        int[] out = new int[actual.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = actual[i] + planned[i];
        }
        return out;
    }

    public boolean[] vacationArray() {
        return vacation.clone();
    }
}
