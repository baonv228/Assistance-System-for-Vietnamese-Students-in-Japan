package com.sep490.vsa.feature.work.payroll;

/** Whether a payer withholds an item from the pay. null = not declared ("Chưa xác định"). FINAL (contract §3.1). */
public enum DeductionMode {
    /** Withheld from the pay at this payer ("Trừ qua lương"), with a monthly amount. */
    DEDUCTED,
    /** Not withheld at this payer ("Không áp dụng"). */
    NOT_APPLICABLE
}
