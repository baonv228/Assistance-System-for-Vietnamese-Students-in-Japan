package com.sep490.vsa.feature.work.payroll;

import java.time.LocalDate;
import java.util.List;

/**
 * The monthly withholding table (源泉徴収税額表 月額表) of one tax year, as read from
 * {@code work/tax/withholding-<year>.json} (format: contract §5). Immutable. The tax of every row already includes the
 * surtax of its year (復興特別所得税, from 2027 also 防衛特別所得税): never add 2.1 % (BR-TAX-04).
 * SKELETON: the core agent implements it; public signatures are FINAL (contract §3.3).
 *
 * @param taxYear       the year of the payments the table is for
 * @param version       data version, e.g. "2026.1"
 * @param titleJa       e.g. "令和8年分 源泉徴収税額表 月額表"
 * @param labelVi       the name of the tax line on screen, e.g. "Thuế thu nhập và thuế phục hưng" (Q-03)
 * @param surtax        "RECONSTRUCTION" (2026), "RECONSTRUCTION", "DEFENSE" (from 2027)
 * @param paymentsFrom  first payment date the table applies to (1 January)
 * @param paymentsTo    last payment date (31 December)
 * @param sourceUrl     the official PDF
 * @param sheetUrl      the official spreadsheet the rows were cross-checked with
 * @param legalBasis    the basis printed on the official table, e.g. "令和8年4月30日財務省告示第127号別表第一"
 * @param verifiedOn    ISO date the rows were checked against both official files
 * @param otsuPer100000 乙 below the first row = floor(base × otsuPer100000 / 100000) (3,063 = 3.063 %)
 * @param rows          contiguous rows [lower, upper), lower inclusive (以上), upper exclusive (未満); the last row is
 *                      [740000, 740001) = "exactly 740,000"
 */
public record WithholdingTable(int taxYear, String version, String titleJa, String labelVi, List<String> surtax,
                               LocalDate paymentsFrom, LocalDate paymentsTo, String sourceUrl, String sheetUrl,
                               String legalBasis, String verifiedOn, long otsuPer100000, List<Row> rows) {

    /** Highest 甲 count of the table (columns 0 … 7). */
    public static final int MAX_COUNT = 7;

    /**
     * One row.
     *
     * @param lower 以上
     * @param upper 未満
     * @param kou   甲 tax for 扶養親族等の数 0 … 7 (8 values)
     * @param otsu  乙 tax
     */
    public record Row(long lower, long upper, List<Long> kou, long otsu) {
    }

    /** First amount the rows cover; below it 甲 = 0 and 乙 = {@link #otsuPer100000}. */
    public long firstLower() {
        return rows.get(0).lower();
    }

    /** First amount not covered (740,001): from there the slip is UNSUPPORTED (Q-12). */
    public long supportedBelow() {
        return rows.get(rows.size() - 1).upper();
    }
}
