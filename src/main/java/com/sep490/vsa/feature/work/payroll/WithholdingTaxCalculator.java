package com.sep490.vsa.feature.work.payroll;

import java.util.List;

/**
 * 源泉所得税 (with its surtax) of one monthly payment: a lookup, never a percentage of the gross (BR-TAX-02, BR-TAX-04).
 * Spring-free, integer yen only. The signature is FINAL (contract §3.3).
 * <p>
 * Order (contract §2.4, §11.28): 甲 with a count above {@link WithholdingTable#MAX_COUNT} → TOO_MANY_DEPENDENTS (no
 * lookup at all, so never ABOVE_TABLE with it); base ≥ {@link WithholdingTable#supportedBelow()} → ABOVE_TABLE; base
 * below the first row → BELOW_FIRST_ROW (甲 0, 乙 floor(base × otsuPer100000 / 100,000)); else the row with lower ≤
 * base &lt; upper. The rows already hold the surtax: nothing is multiplied by 1.021 (TC-19).
 */
public final class WithholdingTaxCalculator {

    private WithholdingTaxCalculator() {
    }

    /**
     * @param table   the table of the payment's year (caller picks it by the pay month's year)
     * @param column  甲 or 乙 (not null)
     * @param count   甲: 扶養親族等の数 including the 勤労学生 addition (≥ 0); ignored for 乙
     * @param baseYen 社会保険料等控除後の給与等の金額 (≥ 0; the caller clamps a negative base to 0)
     * @throws IllegalArgumentException a null table or column, a negative count or a negative base (§11.13)
     */
    public static WithholdingResult compute(WithholdingTable table, WithholdingColumn column, int count, long baseYen) {
        if (table == null || column == null) {
            throw new IllegalArgumentException("table and column are required");
        }
        if (count < 0 || baseYen < 0) {
            throw new IllegalArgumentException("count and baseYen must not be negative");
        }
        boolean kou = column == WithholdingColumn.KOU;
        if (kou && count > WithholdingTable.MAX_COUNT) {
            return new WithholdingResult(WithholdingResult.Outcome.TOO_MANY_DEPENDENTS, null, null, null);
        }
        if (baseYen >= table.supportedBelow()) {
            return new WithholdingResult(WithholdingResult.Outcome.ABOVE_TABLE, null, null, null);
        }
        if (baseYen < table.firstLower()) {
            // 甲: belowFirstRow.kou is all zeros (checked at load); 乙: 3.063 % rounded down (V-01, Q-13).
            long tax = kou ? 0 : Math.multiplyExact(baseYen, table.otsuPer100000()) / 100_000;
            return new WithholdingResult(WithholdingResult.Outcome.BELOW_FIRST_ROW, tax, null, null);
        }
        WithholdingTable.Row row = rowOf(table, baseYen);
        long tax = kou ? row.kou().get(count) : row.otsu();
        return new WithholdingResult(WithholdingResult.Outcome.ROW, tax, row.lower(), row.upper());
    }

    /** The row with lower ≤ base &lt; upper (binary search over the contiguous rows). */
    private static WithholdingTable.Row rowOf(WithholdingTable table, long baseYen) {
        List<WithholdingTable.Row> rows = table.rows();
        int low = 0;
        int high = rows.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            WithholdingTable.Row row = rows.get(mid);
            if (baseYen < row.lower()) {
                high = mid - 1;
            } else if (baseYen >= row.upper()) {
                low = mid + 1;
            } else {
                return row;
            }
        }
        throw new IllegalStateException("No row of the " + table.taxYear() + " table holds the amount");
    }
}
