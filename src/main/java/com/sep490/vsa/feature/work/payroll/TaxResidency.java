package com.sep490.vsa.feature.work.payroll;

/** Tax residency the member declares. null = not declared ("Chưa xác định"). FINAL (contract §3.1). */
public enum TaxResidency {
    /** 居住者: living in Japan for one year or more (or expected to). */
    RESIDENT,
    /** 非居住者: not supported (Q-06), the slip says so and shows no tax. */
    NON_RESIDENT
}
