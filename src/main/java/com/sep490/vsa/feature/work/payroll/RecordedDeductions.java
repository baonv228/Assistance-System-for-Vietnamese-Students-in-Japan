package com.sep490.vsa.feature.work.payroll;

/**
 * Deductions the member typed from a real payslip ({@code work_pay_records.deductions}, contract §4.3). Each field is
 * optional (null = not typed); every given value is 0 … 2,000,000. FINAL (contract §3.2).
 *
 * @param incomeTaxYen           所得税 (源泉所得税) on the payslip: shown beside the estimate, never used in it
 * @param residentTaxYen         住民税
 * @param healthInsuranceYen     健康保険料
 * @param pensionYen             厚生年金保険料
 * @param employmentInsuranceYen 雇用保険料
 * @param otherYen               other deductions (rent, meals…)
 * @param nontaxableOtherYen     non-taxable pay other than commuting (e.g. 非課税の手当) included in the gross
 */
public record RecordedDeductions(Long incomeTaxYen, Long residentTaxYen, Long healthInsuranceYen, Long pensionYen,
                                 Long employmentInsuranceYen, Long otherYen, Long nontaxableOtherYen) {

    /** True when no field is set. */
    public boolean isEmpty() {
        return incomeTaxYen == null && residentTaxYen == null && healthInsuranceYen == null && pensionYen == null
                && employmentInsuranceYen == null && otherYen == null && nontaxableOtherYen == null;
    }
}
