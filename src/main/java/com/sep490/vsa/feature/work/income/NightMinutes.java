package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftMinutes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;

/**
 * Night work minutes (BR-W10, D-10, D-18): Labour Standards Act art. 37 (4), 22:00–5:00 Japan time (VERIFIED
 * 2026-12-15; the window is written in the law itself, so it is a constant here, the premium rate is data). Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests; signatures fixed):
 * <ul>
 *   <li>{@link #span}: minutes of [start, end) that fall inside 22:00–5:00 of any date. 18:00–02:00 → 240;
 *       21:00–23:00 → 60; 04:00–06:00 → 60; 22:00–05:00 → 420; 05:00–22:00 → 0; 23:00–23:00 (+1 day, 1,440 min)
 *       → 420.</li>
 *   <li>{@link #assumedNightBreak}: the night break counted: the declared one when not null; otherwise (not declared)
 *       the break is put outside the night window as far as it fits: max(0, break − (duration − span)).</li>
 *   <li>{@link #worked}: span − assumedNightBreak, never below 0.</li>
 *   <li>{@link #estimated}: true when the member did not declare it and it matters: nightBreakMinutes null,
 *       breakMinutes &gt; 0 and span &gt; 0 (then the page says the night figure is an estimate).</li>
 * </ul>
 * Example (requirement §7.2): 18:00–02:00, break 60: declared 0 → 240; declared 60 → 180; not declared → 240,
 * estimated.
 * <p>
 * Implementation note (core agent): only (duration − span) minutes of a shift lie outside the window, so at least
 * {@link #forcedNightBreak} minutes of its break lie inside it whatever the member says. A declared night break below
 * that minimum (e.g. 0 for a 22:00–05:00 shift with a 60-minute break, which the API's checks let through) counts as
 * the minimum, so the night minutes never exceed the shift's worked minutes. A consistent declaration counts as typed.
 */
public final class NightMinutes {

    /** Start of the night window (inclusive). */
    public static final LocalTime NIGHT_START = LocalTime.of(22, 0);
    /** End of the night window (exclusive), on the next date. */
    public static final LocalTime NIGHT_END = LocalTime.of(5, 0);

    private NightMinutes() {
    }

    /** Minutes of [start, end) inside 22:00–5:00 of any date; 0 when end is not after start. */
    public static int span(LocalDateTime start, LocalDateTime end) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!end.isAfter(start)) {
            return 0;
        }
        long minutes = 0;
        // The window opening on date d runs [d 22:00, d+1 05:00); the one of the day before the start may reach into it.
        for (LocalDate day = start.toLocalDate().minusDays(1); !day.isAfter(end.toLocalDate()); day = day.plusDays(1)) {
            LocalDateTime windowStart = day.atTime(NIGHT_START);
            LocalDateTime windowEnd = day.plusDays(1).atTime(NIGHT_END);
            LocalDateTime from = start.isAfter(windowStart) ? start : windowStart;
            LocalDateTime to = end.isBefore(windowEnd) ? end : windowEnd;
            if (to.isAfter(from)) {
                minutes += ShiftMinutes.duration(from, to);
            }
        }
        return Math.toIntExact(minutes);
    }

    /** Minutes of the shift inside 22:00–5:00 ({@link #span} of its counted times). */
    public static int span(IncomeShift shift) {
        return span(shift.start(), shift.end());
    }

    /**
     * The part of the break that cannot lie outside the night window: max(0, break − (duration − span)). Also the night
     * break assumed when the member did not declare one.
     */
    public static int forcedNightBreak(IncomeShift shift) {
        int duration = ShiftMinutes.duration(shift.start(), shift.end());
        return Math.max(0, shift.breakMinutes() - (duration - span(shift)));
    }

    /**
     * The night break that counts: the declared one (never below {@link #forcedNightBreak}), or, not declared, the
     * break put outside the night window as far as it fits ({@link #forcedNightBreak}). Always 0..breakMinutes.
     */
    public static int assumedNightBreak(IncomeShift shift) {
        int forced = forcedNightBreak(shift);
        Integer declared = shift.nightBreakMinutes();
        return declared == null ? forced : Math.max(declared, forced);
    }

    /** Worked night minutes of the shift: span − assumedNightBreak, never below 0. */
    public static int worked(IncomeShift shift) {
        return Math.max(0, span(shift) - assumedNightBreak(shift));
    }

    /** True when the night figure rests on an assumption about the break: not declared, break &gt; 0, span &gt; 0. */
    public static boolean estimated(IncomeShift shift) {
        return shift.nightBreakMinutes() == null && shift.breakMinutes() > 0 && span(shift) > 0;
    }
}
