package com.sep490.vsa.feature.work.payroll;

/**
 * 国民健康保険 or 国民年金 of the member. FINAL (contract §3.2).
 *
 * @param status     null = not declared
 * @param monthlyYen optional, only with {@link SeparateStatus#PAID_SEPARATELY} (0 … 200,000), else null
 */
public record SeparateCost(SeparateStatus status, Long monthlyYen) {

    public static final SeparateCost UNKNOWN = new SeparateCost(null, null);
}
