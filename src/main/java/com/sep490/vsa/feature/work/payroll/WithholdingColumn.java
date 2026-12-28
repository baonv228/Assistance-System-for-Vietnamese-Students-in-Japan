package com.sep490.vsa.feature.work.payroll;

/** Column of the monthly withholding table (月額表) a payer uses. FINAL (contract §3.1). */
public enum WithholdingColumn {
    /** 甲: the member gave this payer the 給与所得者の扶養控除等申告書 (one payer at most). */
    KOU,
    /** 乙: every other payer. */
    OTSU
}
