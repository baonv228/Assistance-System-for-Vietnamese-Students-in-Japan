package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * One non-cancelled shift as the income calculation sees it (Phase 2). Same counted times as {@link ShiftSpan} (actual
 * of a COMPLETED shift, planned otherwise), plus the break minutes the member said fell inside 22:00–5:00. FINAL.
 *
 * @param id                shift id (0 or negative for a simulated shift)
 * @param placeId           work place id
 * @param start             counted start, Japan local time, whole minutes
 * @param end               counted end, after start, at most 1,440 minutes later
 * @param breakMinutes      0 ≤ breakMinutes &lt; end − start
 * @param nightBreakMinutes break minutes inside 22:00–5:00 as declared, or null when the member did not say (BR-W10);
 *                          when not null: 0 ≤ nightBreakMinutes ≤ min(breakMinutes, {@link NightMinutes#span})
 * @param kind              ACTUAL, PLANNED or PENDING (as {@link ShiftSpan.Kind})
 */
public record IncomeShift(long id, long placeId, LocalDateTime start, LocalDateTime end, int breakMinutes,
                          Integer nightBreakMinutes, ShiftSpan.Kind kind) {

    public IncomeShift {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(kind, "kind");
        int duration = ShiftMinutes.duration(start, end);
        if (duration <= 0 || duration > ShiftMinutes.MAX_SHIFT_MINUTES) {
            throw new IllegalArgumentException("A shift lasts 1.." + ShiftMinutes.MAX_SHIFT_MINUTES + " minutes");
        }
        if (breakMinutes < 0 || breakMinutes >= duration) {
            throw new IllegalArgumentException("The break must be 0 or more and shorter than the shift");
        }
        if (nightBreakMinutes != null && (nightBreakMinutes < 0 || nightBreakMinutes > breakMinutes)) {
            throw new IllegalArgumentException("The night break must be between 0 and the break");
        }
    }

    /** Worked minutes: (end − start) − break. */
    public int minutes() {
        return ShiftMinutes.worked(start, end, breakMinutes);
    }

    /** The Japan date the shift starts on (START_DAY: months, days of transport and daily overtime use it). */
    public LocalDate startDate() {
        return start.toLocalDate();
    }

    /** True for COMPLETED shifts (the "đã làm" figures); PLANNED and PENDING only enter the forecast. */
    public boolean actual() {
        return kind == ShiftSpan.Kind.ACTUAL;
    }

    /** The same shift as the hour rules see it. */
    public ShiftSpan span() {
        return new ShiftSpan(id, placeId, start, end, breakMinutes, kind);
    }
}
