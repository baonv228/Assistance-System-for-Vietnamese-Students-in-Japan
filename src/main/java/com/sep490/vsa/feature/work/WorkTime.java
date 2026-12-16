package com.sep490.vsa.feature.work;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Pattern;

/**
 * Time of "Sổ làm thêm" (contract §3): every date the rules see is a Japan date (Asia/Tokyo, no daylight saving), the
 * API takes and gives Japan local times as {@code "yyyy-MM-dd'T'HH:mm"} (seconds refused) and dates as
 * {@code "yyyy-MM-dd"}, the database keeps instants as UTC DATETIME ({@code Timestamp.from(instant)}).
 */
public final class WorkTime {

    public static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    private static final Pattern MINUTE_TEXT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}");
    private static final Pattern DATE_TEXT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final DateTimeFormatter MINUTE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");

    private WorkTime() {
    }

    /** A Japan local time "yyyy-MM-ddTHH:mm"; null when missing or in another form (seconds, offset, 24:00…). */
    public static LocalDateTime parseMinute(String text) {
        if (text == null || !MINUTE_TEXT.matcher(text).matches()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text, MINUTE);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** A date "yyyy-MM-dd"; null when missing or in another form. */
    public static LocalDate parseDate(String text) {
        if (text == null || !DATE_TEXT.matcher(text).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(text, DATE);
        } catch (DateTimeException e) {
            return null;
        }
    }

    public static String format(LocalDateTime time) {
        return time == null ? null : time.format(MINUTE);
    }

    public static String format(LocalDate day) {
        return day == null ? null : day.format(DATE);
    }

    /** "HH:mm". */
    public static String clock(LocalDateTime time) {
        return time.format(CLOCK);
    }

    /** "dd/MM". */
    public static String dayMonth(LocalDate day) {
        return day.format(DAY_MONTH);
    }

    /** "yyyy-MM-dd HH:mm" of an instant, Japan time (CSV "Xuất lúc"). */
    public static String stamp(Instant instant) {
        return japan(instant).format(STAMP);
    }

    public static Instant instant(LocalDateTime japanTime) {
        return japanTime.atZone(JAPAN).toInstant();
    }

    public static LocalDateTime japan(Instant instant) {
        return LocalDateTime.ofInstant(instant, JAPAN);
    }

    /** 00:00 of the Japan date as an instant. */
    public static Instant startOf(LocalDate day) {
        return day.atStartOfDay(JAPAN).toInstant();
    }

    public static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    public static Timestamp timestamp(LocalDateTime japanTime) {
        return japanTime == null ? null : Timestamp.from(instant(japanTime));
    }

    public static LocalDateTime japan(Timestamp timestamp) {
        return timestamp == null ? null : japan(timestamp.toInstant());
    }

    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(JAPAN));
    }

    public static LocalDate monday(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** The Japan dates a shift has minutes on: its start date to the date of its last minute. */
    public static LocalDate lastDate(LocalDateTime start, LocalDateTime end) {
        LocalDate last = end.minusMinutes(1).toLocalDate();
        return last.isBefore(start.toLocalDate()) ? start.toLocalDate() : last;
    }

    /** Short Vietnamese weekday of the CSV: "T2" … "T7", "CN". */
    public static String weekday(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SUNDAY ? "CN" : "T" + (day.getDayOfWeek().getValue() + 1);
    }
}
