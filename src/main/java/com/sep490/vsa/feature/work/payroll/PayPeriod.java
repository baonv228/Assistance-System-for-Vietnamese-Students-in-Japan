package com.sep490.vsa.feature.work.payroll;

/** How a payer pays. Only MONTHLY is computed (月額表, Q-09). null = not declared. FINAL (contract §3.1). */
public enum PayPeriod {
    MONTHLY,
    /** Daily, weekly, semi-monthly…: UNSUPPORTED. */
    OTHER
}
