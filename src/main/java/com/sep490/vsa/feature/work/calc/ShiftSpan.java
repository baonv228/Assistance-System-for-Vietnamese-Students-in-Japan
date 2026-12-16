package com.sep490.vsa.feature.work.calc;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * One non-cancelled shift as the calculations see it. Times are Japan local times (Asia/Tokyo has no daylight saving,
 * so LocalDateTime arithmetic is exact). The times are the "counted" ones: actual times of a COMPLETED shift, planned
 * times otherwise. CANCELLED shifts never become a ShiftSpan.
 *
 * @param id           shift id (0 for a shift that is only being simulated)
 * @param placeId      work place id
 * @param start        counted start, Japan local time, whole minutes
 * @param end          counted end, after start, at most {@link ShiftMinutes#MAX_SHIFT_MINUTES} later
 * @param breakMinutes 0 ≤ breakMinutes &lt; end − start
 * @param kind         ACTUAL (COMPLETED), PLANNED (not ended yet) or PENDING (planned, ended, not confirmed)
 */
public record ShiftSpan(long id, long placeId, LocalDateTime start, LocalDateTime end, int breakMinutes, Kind kind) {

    /** ACTUAL counts as "đã làm"; PLANNED and PENDING count as "đã lên lịch" (forecast only, BR-W20). */
    public enum Kind { ACTUAL, PLANNED, PENDING }

    public ShiftSpan {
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
    }

    /** Worked minutes: (end − start) − break. */
    public int minutes() {
        return ShiftMinutes.worked(start, end, breakMinutes);
    }

    /** True for PLANNED and PENDING (not yet confirmed). */
    public boolean planned() {
        return kind != Kind.ACTUAL;
    }
}
