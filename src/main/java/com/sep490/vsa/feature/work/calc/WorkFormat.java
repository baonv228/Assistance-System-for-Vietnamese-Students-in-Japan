package com.sep490.vsa.feature.work.calc;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Vietnamese wording of durations and dates in warnings and CSV (the page has the same rules in lib/work-view.js).
 * Spring-free.
 * <p>
 * CONTRACT (owned by the core agent; signatures fixed, bodies to be implemented and unit tested):
 * <ul>
 *   <li>{@code minutes(0)} = "0 phút", {@code minutes(45)} = "45 phút", {@code minutes(1680)} = "28 giờ",
 *       {@code minutes(435)} = "7 giờ 15 phút", negative values get a leading "-".</li>
 *   <li>{@code clock(435)} = "7:15", {@code clock(1680)} = "28:00" (h:mm, hours not wrapped).</li>
 *   <li>{@code date(2026-12-05)} = "05/12".</li>
 *   <li>{@code range(15/12, 21/12)} = "15–21/12"; across months "28/11–04/12"; across years "29/12/2026–04/01/2027";
 *       one date = "15/12". The dash is an en dash (U+2013).</li>
 * </ul>
 */
public final class WorkFormat {

    private WorkFormat() {
    }

    /** En dash used between the two ends of a range. */
    public static final String DASH = "–";

    public static String minutes(int minutes) {
        long value = minutes;
        String sign = value < 0 ? "-" : "";
        value = Math.abs(value);
        long hours = value / 60;
        long rest = value % 60;
        if (hours == 0) {
            return sign + rest + " phút";
        }
        if (rest == 0) {
            return sign + hours + " giờ";
        }
        return sign + hours + " giờ " + rest + " phút";
    }

    public static String clock(int minutes) {
        long value = minutes;
        String sign = value < 0 ? "-" : "";
        value = Math.abs(value);
        return sign + (value / 60) + ":" + twoDigits((int) (value % 60));
    }

    public static String date(LocalDate day) {
        return twoDigits(day.getDayOfMonth()) + "/" + twoDigits(day.getMonthValue());
    }

    public static String range(LocalDate from, LocalDate to) {
        if (from.equals(to)) {
            return date(from);
        }
        if (from.getYear() != to.getYear()) {
            return date(from) + "/" + from.getYear() + DASH + date(to) + "/" + to.getYear();
        }
        if (from.getMonthValue() != to.getMonthValue()) {
            return date(from) + DASH + date(to);
        }
        return twoDigits(from.getDayOfMonth()) + DASH + date(to);
    }

    /** "HH:mm" of a time of day (Japan time), e.g. "08:05". */
    public static String time(LocalDateTime at) {
        return twoDigits(at.getHour()) + ":" + twoDigits(at.getMinute());
    }

    private static String twoDigits(int value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }
}
