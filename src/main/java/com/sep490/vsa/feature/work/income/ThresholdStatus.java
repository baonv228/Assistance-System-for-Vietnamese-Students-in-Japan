package com.sep490.vsa.feature.work.income;

/**
 * Where an income stands against one reference threshold. FINAL.
 *
 * @param level       BELOW (&lt; 90 %), NEAR (90 % ≤ income ≤ amount), OVER (&gt; amount)
 * @param remainingYen amount − income (negative when over)
 */
public record ThresholdStatus(IncomeThreshold threshold, long incomeYen, String level, long remainingYen,
                              String message) {
}
