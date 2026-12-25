package com.sep490.vsa.feature.work.payroll;

/**
 * The tax of one monthly payment looked up in a table. FINAL (contract §3.3).
 *
 * @param outcome  what happened
 * @param taxYen   the tax when {@link Outcome#ROW} or {@link Outcome#BELOW_FIRST_ROW}, else null
 * @param rowLower the row's 以上 (ROW), null otherwise
 * @param rowUpper the row's 未満 (ROW), null otherwise
 */
public record WithholdingResult(Outcome outcome, Long taxYen, Long rowLower, Long rowUpper) {

    public enum Outcome {
        /** Found in a row. */
        ROW,
        /** Below the first row: 甲 0, 乙 floor(base × 3.063 %). */
        BELOW_FIRST_ROW,
        /** base ≥ {@link WithholdingTable#supportedBelow()}: UNSUPPORTED (Q-12). */
        ABOVE_TABLE,
        /** 甲 with a count above {@link WithholdingTable#MAX_COUNT}: UNSUPPORTED. */
        TOO_MANY_DEPENDENTS
    }
}
