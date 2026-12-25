package com.sep490.vsa.feature.work.payroll;

/**
 * 国民健康保険 / 国民年金 of the member (FR-05): never withheld from pay, only listed under "Đóng riêng". null =
 * "Chưa xác định". Never set automatically because the member is a student. FINAL (contract §3.1).
 */
public enum SeparateStatus {
    /** "Đóng riêng", optionally with a monthly amount. */
    PAID_SEPARATELY,
    /** "Được miễn hoặc hoãn" (e.g. 学生納付特例 the member applied for). */
    EXEMPTED_OR_DEFERRED,
    /** "Không áp dụng" (e.g. under 20, or covered by 厚生年金 / 健康保険 of a payer). */
    NOT_APPLICABLE
}
