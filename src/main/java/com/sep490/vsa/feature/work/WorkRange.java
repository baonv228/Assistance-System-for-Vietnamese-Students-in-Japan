package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.WorkInput.Problems;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** A range of dates from the query string ({@code from}, {@code to}, both included), checked (contract §7). */
record WorkRange(LocalDate from, LocalDate to) {

    static final String BAD_DATE = "Ngày không hợp lệ.";
    static final String TO_BEFORE_FROM = "Ngày cuối phải từ ngày đầu trở đi.";
    /** WMSG-07 of a date to write outside {@link #inWindow}. */
    static final String DATE_WINDOW = "Ngày phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.";
    /**
     * First date a read may ask for: the {@code effective_from} of the seeded rules (V32), long before any shift the
     * module accepts, so what a member saved stays readable and exportable as it ages.
     */
    static final LocalDate READ_FROM = LocalDate.of(2000, 1, 1);
    /** WMSG-07 of a date to read outside {@link #inReadWindow}. */
    static final String READ_WINDOW = "Ngày phải trong khoảng 01/01/2000 đến 1 năm sau hôm nay.";

    /** WMSG-07: "Khoảng ngày tối đa {n} ngày." */
    static String tooLong(int maxDays) {
        return "Khoảng ngày tối đa " + maxDays + " ngày.";
    }

    /**
     * The dates the module writes: [today − 3 years, today + 1 year], the window of a shift's or a vacation's date
     * (contract §6) and of the week "Chép tuần trước" copies into.
     */
    static boolean inWindow(LocalDate day, LocalDate today) {
        return !day.isBefore(today.minusYears(3)) && !day.isAfter(today.plusYears(1));
    }

    /**
     * The dates the module reads (list, statistics, CSV, overview): [{@link #READ_FROM}, today + 1 year]. Dates asked
     * for outside it are refused (400), so with the padding of the reads (a few weeks, a month) no query or evaluation
     * comes near a date MySQL's DATETIME cannot hold (years 1000–9999).
     */
    static boolean inReadWindow(LocalDate day, LocalDate today) {
        return !day.isBefore(READ_FROM) && !day.isAfter(today.plusYears(1));
    }

    /**
     * The range of {@code fromText} and {@code toText} to read, each defaulting to the given date when missing; 400
     * when a date is malformed or outside {@link #inReadWindow} ({@code today}), {@code to} is before {@code from} or
     * the range holds more than {@code maxDays} dates.
     */
    static WorkRange parse(String fromText, String toText, LocalDate defaultFrom, LocalDate defaultTo, int maxDays,
                           LocalDate today) {
        Problems problems = new Problems();
        LocalDate from = date(fromText, defaultFrom, "from", problems);
        LocalDate to = date(toText, defaultTo, "to", problems);
        if (from != null && !inReadWindow(from, today)) {
            problems.limit("from", READ_WINDOW);
        }
        if (to != null && !inReadWindow(to, today)) {
            problems.limit("to", READ_WINDOW);
        }
        if (from != null && to != null && !problems.any()) {
            if (to.isBefore(from)) {
                problems.add("to", TO_BEFORE_FROM);
            } else if (ChronoUnit.DAYS.between(from, to) + 1 > maxDays) {
                problems.limit("to", tooLong(maxDays));
            }
        }
        problems.throwIfAny();
        return new WorkRange(from, to);
    }

    static LocalDate date(String text, LocalDate fallback, String field, Problems problems) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        LocalDate day = WorkTime.parseDate(text.strip());
        if (day == null) {
            problems.add(field, BAD_DATE);
        }
        return day;
    }

    int days() {
        return (int) ChronoUnit.DAYS.between(from, to) + 1;
    }
}
