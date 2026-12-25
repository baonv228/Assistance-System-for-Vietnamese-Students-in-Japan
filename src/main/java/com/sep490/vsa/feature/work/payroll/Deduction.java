package com.sep490.vsa.feature.work.payroll;

/**
 * One item a payer may withhold monthly (resident tax, 健康保険, 厚生年金, 雇用保険, other). FINAL (contract §3.2).
 *
 * @param mode       null = not declared ("Chưa xác định")
 * @param monthlyYen the monthly amount, set only with {@link DeductionMode#DEDUCTED} (0 … 1,000,000), else null
 */
public record Deduction(DeductionMode mode, Long monthlyYen) {

    /** Not declared. */
    public static final Deduction UNKNOWN = new Deduction(null, null);
}
