package com.sep490.vsa.feature.work.calc;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Objects;
import java.util.Set;

/**
 * One item of {@code work_places.templates} (Phase 2, "Ca mẫu định kỳ"): a shift that repeats on some weekdays. FINAL.
 *
 * @param weekdaysMask bit 0 = Monday … bit 6 = Sunday (1–127)
 * @param start        start time (Japan), whole minutes
 * @param end          end time; end ≤ start means the next date (end == start = 24 hours)
 * @param breakMinutes 0 ≤ break &lt; {@link #durationMinutes()}
 * @param nightBreakMinutes null or 0..breakMinutes (as {@code IncomeShift})
 */
public record ShiftTemplate(long id, long placeId, int weekdaysMask, LocalTime start, LocalTime end, int breakMinutes,
                            Integer nightBreakMinutes, boolean active) {

    public ShiftTemplate {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (weekdaysMask < 1 || weekdaysMask > 127) {
            throw new IllegalArgumentException("weekdaysMask 1..127");
        }
    }

    /** Minutes from start to end, the next date when end ≤ start: 18:00–22:00 → 240, 22:00–06:00 → 480, 9:00–9:00 → 1440. */
    public int durationMinutes() {
        int s = start.getHour() * 60 + start.getMinute();
        int e = end.getHour() * 60 + end.getMinute();
        return e > s ? e - s : e + 1440 - s;
    }

    public boolean on(DayOfWeek day) {
        return (weekdaysMask & (1 << (day.getValue() - 1))) != 0;
    }

    public static int mask(Set<DayOfWeek> days) {
        int mask = 0;
        for (DayOfWeek d : days) {
            mask |= 1 << (d.getValue() - 1);
        }
        return mask;
    }
}
