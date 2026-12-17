package com.sep490.vsa.feature.work.calc;

/**
 * Sums over windows of consecutive dates with prefix sums, O(n) (BR-W04). Spring-free.
 * <p>
 * CONTRACT (owned by the core agent; signatures fixed, bodies to be implemented and unit tested).
 */
public final class RollingWindows {

    /** Window length of the immigration weekly limit: 7 consecutive dates. */
    public static final int WEEK = 7;

    private RollingWindows() {
    }

    /** prefix[0] = 0, prefix[i + 1] = values[0] + … + values[i]. Length values.length + 1. */
    public static long[] prefix(int[] values) {
        long[] prefix = new long[values.length + 1];
        for (int i = 0; i < values.length; i++) {
            prefix[i + 1] = prefix[i] + values[i];
        }
        return prefix;
    }

    /**
     * sums[i] = values[i − length + 1] + … + values[i], indexes below 0 left out (so the first length − 1 sums cover
     * fewer dates: callers pad the range with length − 1 dates before the first window they read). length ≥ 1, else
     * IllegalArgumentException; a sum beyond the int range throws ArithmeticException.
     */
    public static int[] windowSums(int[] values, int length) {
        if (length < 1) {
            throw new IllegalArgumentException("A window holds at least one date");
        }
        long[] prefix = prefix(values);
        int[] sums = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            sums[i] = Math.toIntExact(prefix[i + 1] - prefix[Math.max(0, i - length + 1)]);
        }
        return sums;
    }
}
