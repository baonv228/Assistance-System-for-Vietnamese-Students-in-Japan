package com.sep490.vsa.feature.work.calc;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Minutes of one shift (BR-W02, BR-W03). Whole minutes only, never fractional hours. Spring-free.
 * <p>
 * CONTRACT (owned by the core agent; signatures fixed, bodies to be implemented and unit tested).
 */
public final class ShiftMinutes {

    /** Longest shift accepted: 24 hours. */
    public static final int MAX_SHIFT_MINUTES = 1440;

    private ShiftMinutes() {
    }

    /** Minutes between start and end (may be ≤ 0 for invalid input; callers validate). */
    public static int duration(LocalDateTime start, LocalDateTime end) {
        return (int) Duration.between(start, end).toMinutes();
    }

    /** (end − start) − break, in minutes. */
    public static int worked(LocalDateTime start, LocalDateTime end, int breakMinutes) {
        return duration(start, end) - breakMinutes;
    }

    /**
     * Worked minutes per Japan date, in date order. SPLIT: one entry per date the shift touches with a part longer
     * than 0 minutes (a shift ending exactly at 00:00 does not touch the next date); the break is shared in proportion
     * to the parts' lengths, rounded by largest remainder (ties: the earlier date gets the extra minute), so the values
     * add up to {@link #worked}. START_DAY: one entry, the start date, with every minute.
     * <p>
     * SPLIT needs a valid shift (end after start, 0 ≤ break ≤ end − start), else IllegalArgumentException; START_DAY
     * takes the values as they are. An entry may be 0 when the break's share covers its whole part.
     */
    public static SortedMap<LocalDate, Integer> perDay(LocalDateTime start, LocalDateTime end, int breakMinutes,
                                                      Allocation allocation) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(allocation, "allocation");
        SortedMap<LocalDate, Integer> out = new TreeMap<>();
        if (allocation == Allocation.START_DAY) {
            out.put(start.toLocalDate(), worked(start, end, breakMinutes));
            return out;
        }
        int total = duration(start, end);
        if (total <= 0) {
            throw new IllegalArgumentException("The end must be after the start");
        }
        if (breakMinutes < 0 || breakMinutes > total) {
            throw new IllegalArgumentException("The break must be 0 or more and not longer than the shift");
        }
        // Parts cut at 00:00 Japan time; the last part takes what is left, so the parts always add up to the total.
        List<LocalDate> dates = new ArrayList<>(2);
        List<Integer> lengths = new ArrayList<>(2);
        int used = 0;
        LocalDateTime cursor = start;
        while (cursor.isBefore(end)) {
            LocalDateTime midnight = cursor.toLocalDate().plusDays(1).atStartOfDay();
            boolean last = !midnight.isBefore(end);
            int length = last ? total - used : duration(cursor, midnight);
            if (length > 0) {
                dates.add(cursor.toLocalDate());
                lengths.add(length);
                used += length;
            }
            cursor = last ? end : midnight;
        }
        int[] breakShare = shareByLargestRemainder(breakMinutes, lengths, total);
        for (int i = 0; i < dates.size(); i++) {
            out.put(dates.get(i), lengths.get(i) - breakShare[i]);
        }
        return out;
    }

    /**
     * {@code amount} shared in proportion to {@code weights} (which add up to {@code total}): each gets the floor of
     * its exact share, the minutes left go one each to the largest remainders, the earlier index first on a tie.
     */
    private static int[] shareByLargestRemainder(int amount, List<Integer> weights, int total) {
        int n = weights.size();
        int[] share = new int[n];
        long[] remainder = new long[n];
        int given = 0;
        for (int i = 0; i < n; i++) {
            long exact = (long) amount * weights.get(i);
            share[i] = (int) (exact / total);
            remainder[i] = exact % total;
            given += share[i];
        }
        int left = amount - given;
        if (left > 0) {
            List<Integer> order = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                order.add(i);
            }
            order.sort(Comparator.<Integer>comparingLong(i -> remainder[i]).reversed().thenComparingInt(i -> i));
            for (int k = 0; k < left; k++) {
                share[order.get(k)]++;
            }
        }
        return share;
    }

    /** True when the shift has minutes on more than one date (it crosses 00:00). */
    public static boolean crossesMidnight(LocalDateTime start, LocalDateTime end) {
        return end.toLocalDate().isAfter(start.toLocalDate()) && end.isAfter(start.toLocalDate().plusDays(1).atStartOfDay());
    }
}
