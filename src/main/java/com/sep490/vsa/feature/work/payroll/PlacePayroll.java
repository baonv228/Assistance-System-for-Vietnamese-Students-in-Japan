package com.sep490.vsa.feature.work.payroll;

/**
 * Payroll settings of one place ({@code work_places.payroll_settings}, contract §4.1). Every field may be null = not
 * declared. When {@code paySourcePlaceId} is set, the place is paid on the same payslip as that place and every other
 * field here is ignored by the calculation (the source place's settings apply). FINAL (contract §3.2).
 *
 * @param paySourcePlaceId    another place of the same member that pays this place's work on its payslip, else null
 * @param payPeriod           MONTHLY / OTHER
 * @param payMonthOffset      0 = paid in the month worked, 1 = the month after, 2 = two months after
 * @param withholdingColumn   甲 / 乙
 * @param dependents          扶養親族等の数 on the 申告書 without the 勤労学生 addition, 0 … 7 (甲 only)
 * @param workingStudent      the member claims 勤労学生 on the 申告書 (甲 only; adds 1 to the count)
 * @param residentTax         住民税 withheld here
 * @param healthInsurance     健康保険 withheld here
 * @param pensionInsurance    厚生年金 withheld here
 * @param employmentInsurance 雇用保険 withheld here
 * @param otherDeduction      anything else withheld here (rent, meals…)
 */
public record PlacePayroll(Long paySourcePlaceId, PayPeriod payPeriod, Integer payMonthOffset,
                           WithholdingColumn withholdingColumn, Integer dependents, Boolean workingStudent,
                           Deduction residentTax, Deduction healthInsurance, Deduction pensionInsurance,
                           Deduction employmentInsurance, Deduction otherDeduction) {

    /** Nothing declared (a place whose column is NULL). */
    public static final PlacePayroll EMPTY = new PlacePayroll(null, null, null, null, null, null, Deduction.UNKNOWN,
            Deduction.UNKNOWN, Deduction.UNKNOWN, Deduction.UNKNOWN, Deduction.UNKNOWN);

    /** Null deductions read as {@link Deduction#UNKNOWN}. */
    public PlacePayroll {
        residentTax = residentTax == null ? Deduction.UNKNOWN : residentTax;
        healthInsurance = healthInsurance == null ? Deduction.UNKNOWN : healthInsurance;
        pensionInsurance = pensionInsurance == null ? Deduction.UNKNOWN : pensionInsurance;
        employmentInsurance = employmentInsurance == null ? Deduction.UNKNOWN : employmentInsurance;
        otherDeduction = otherDeduction == null ? Deduction.UNKNOWN : otherDeduction;
    }

    /** The same settings with another tax column. */
    public PlacePayroll withColumn(WithholdingColumn column) {
        return new PlacePayroll(paySourcePlaceId, payPeriod, payMonthOffset, column, dependents, workingStudent,
                residentTax, healthInsurance, pensionInsurance, employmentInsurance, otherDeduction);
    }
}
