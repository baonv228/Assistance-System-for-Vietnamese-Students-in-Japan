package com.sep490.vsa.feature.work.payroll;

/**
 * The member's general tax settings ({@code work_member_settings.tax_settings}, contract §4.2). FINAL (contract §3.2).
 *
 * @param residency               null = not declared
 * @param residentTax             null = not declared
 * @param residentTaxSeparateYen  amount of one installment (期) when {@link ResidentTaxStatus#SEPARATE}, optional
 *                                (0 … 1,000,000), else null
 * @param nationalHealthInsurance 国民健康保険
 * @param nationalPension         国民年金
 */
public record MemberTax(TaxResidency residency, ResidentTaxStatus residentTax, Long residentTaxSeparateYen,
                        SeparateCost nationalHealthInsurance, SeparateCost nationalPension) {

    public static final MemberTax EMPTY = new MemberTax(null, null, null, SeparateCost.UNKNOWN, SeparateCost.UNKNOWN);

    /** Null costs read as {@link SeparateCost#UNKNOWN}. */
    public MemberTax {
        nationalHealthInsurance = nationalHealthInsurance == null ? SeparateCost.UNKNOWN : nationalHealthInsurance;
        nationalPension = nationalPension == null ? SeparateCost.UNKNOWN : nationalPension;
    }
}
