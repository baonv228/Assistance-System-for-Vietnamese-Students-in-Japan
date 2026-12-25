package com.sep490.vsa.feature.work.payroll;

/** The member's resident tax (住民税) as a whole (FR-04). null = "Chưa xác định". FINAL (contract §3.1). */
public enum ResidentTaxStatus {
    /** "Chưa phát sinh thuế cư trú". */
    NOT_YET,
    /** "Được khấu trừ trực tiếp qua lương": the payer and the amount are declared on the place (residentTax). */
    PAYROLL,
    /** "Được đóng riêng" (普通徴収): listed under "Đóng riêng", never in a slip. */
    SEPARATE
}
