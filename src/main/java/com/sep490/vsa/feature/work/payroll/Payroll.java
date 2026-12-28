package com.sep490.vsa.feature.work.payroll;

import java.util.List;

/**
 * Results of {@link PayrollCalculator}: serialised as they are inside {@code GET /api/me/work/payroll} (contract §6.1),
 * so every month is a "yyyy-MM" string and every enum its name. FINAL (contract §3.5).
 */
public final class Payroll {

    private Payroll() {
    }

    /** Status of a slip or a month (contract §2.4). */
    public enum Status {
        COMPLETE, INCOMPLETE, UNSUPPORTED, NO_INCOME
    }

    /**
     * State of one deduction line (contract §2.5): AMOUNT (yen &gt; 0), NONE "Không phát sinh" (known and 0),
     * NOT_APPLICABLE "Không áp dụng", UNKNOWN "Chưa xác định", UNSUPPORTED "Chưa hỗ trợ".
     */
    public enum LineState {
        AMOUNT, NONE, NOT_APPLICABLE, UNKNOWN, UNSUPPORTED
    }

    /**
     * The pay year.
     *
     * @param year           pay year
     * @param months         12 entries, January first
     * @param separatelyPaid 3 entries: RESIDENT_TAX, NATIONAL_HEALTH_INSURANCE, NATIONAL_PENSION (contract §2.7)
     * @param notes          general explanations (contract §7.3), always the same list
     */
    public record Year(int year, List<Month> months, List<SeparateItem> separatelyPaid, List<Message> notes) {
    }

    /**
     * One pay month.
     *
     * @param payMonth "yyyy-MM"
     * @param taxYear  the year of payMonth
     * @param dataset  the table of taxYear, null when there is none
     * @param slips    one per pay source with something in this pay month, ordered by source place name then id
     * @param summary  all slips together
     */
    public record Month(String payMonth, int taxYear, Dataset dataset, List<Slip> slips, Summary summary) {
    }

    /**
     * Sums of a month (contract §2.6). Every sum is null as soon as one slip lacks the value.
     *
     * @param status          worst slip status (UNSUPPORTED &gt; INCOMPLETE &gt; COMPLETE &gt; NO_INCOME); NO_INCOME without slips
     * @param grossYen        Σ gross (always known)
     * @param withholdingYen  Σ estimated withholding tax
     * @param deductionsYen   Σ total payroll deductions
     * @param netEstimateYen  Σ estimated net, only when every slip is COMPLETE or NO_INCOME
     * @param recordedNetYen  Σ netYen of the pay records of the month's slips, null when none has one
     * @param slipCount       number of slips
     */
    public record Summary(Status status, long grossYen, Long withholdingYen, Long deductionsYen, Long netEstimateYen,
                          Long recordedNetYen, int slipCount) {
    }

    /**
     * The estimated payslip of one pay source in one pay month (contract §2.3).
     *
     * @param sourcePlaceId        the place whose payroll settings apply
     * @param sourceName           its name
     * @param places               the places paid on this slip (source first, then by name)
     * @param workMonths           work months ("yyyy-MM") paid on this slip, oldest first
     * @param basis                ESTIMATE (no pay record), RECORDED (every part has one), MIXED
     * @param status               contract §2.4
     * @param reasons              why INCOMPLETE or UNSUPPORTED (codes of contract §7.1), empty otherwise
     * @param settings             the settings the slip used
     * @param grossYen             Tổng lương trước thuế
     * @param transportYen         commuting pay inside the gross
     * @param nonTaxableYen        min(transport, COMMUTE_NONTAX cap) + recorded nontaxableOther, at most the gross
     * @param taxableYen           Thu nhập chịu thuế = gross − nonTaxable
     * @param socialInsuranceYen   健康保険 + 厚生年金 + 雇用保険 withheld, null when one is unknown
     * @param withholdingBaseYen   taxable − socialInsurance, at least 0; null when socialInsurance is null
     * @param withholding          the table lookup
     * @param lines                6 lines, always in this order: WITHHOLDING_TAX, RESIDENT_TAX, HEALTH_INSURANCE,
     *                             PENSION_INSURANCE, EMPLOYMENT_INSURANCE, OTHER
     * @param totalDeductionsYen   Σ the 6 lines, null when one has no amount (UNKNOWN / UNSUPPORTED)
     * @param netEstimateYen       gross − totalDeductions, only when status is COMPLETE (0 for NO_INCOME), else null
     * @param recorded             the pay records of this slip summed, null when none
     * @param warnings             non-blocking hints (contract §7.2)
     */
    public record Slip(long sourcePlaceId, String sourceName, List<PlaceRef> places, List<String> workMonths,
                       String basis, Status status, List<Message> reasons, SlipSettings settings, long grossYen,
                       long transportYen, long nonTaxableYen, long taxableYen, Long socialInsuranceYen,
                       Long withholdingBaseYen, Withholding withholding, List<Line> lines, Long totalDeductionsYen,
                       Long netEstimateYen, Recorded recorded, List<Message> warnings) {
    }

    /** A place on a slip. */
    public record PlaceRef(long id, String name) {
    }

    /**
     * The settings a slip used (the source place's; residency is the member's). Enum names or null.
     *
     * @param count 甲 count used = dependents + (workingStudent ? 1 : 0), null when unknown or 乙
     */
    public record SlipSettings(String residency, String payPeriod, Integer payMonthOffset,
                               boolean payMonthAssumed, String withholdingColumn, Integer dependents,
                               Boolean workingStudent, Integer count) {
    }

    /**
     * The withholding tax lookup.
     *
     * @param state    AMOUNT / NONE / UNKNOWN / UNSUPPORTED
     * @param yen      the tax, null unless AMOUNT or NONE
     * @param rowLower row 以上 when found in a row
     * @param rowUpper row 未満 when found in a row
     * @param rule     ROW, BELOW_FIRST_ROW, or null
     * @param label    the dataset's labelVi, or "Thuế thu nhập khấu trừ tại nguồn" without a dataset
     */
    public record Withholding(LineState state, Long yen, Long rowLower, Long rowUpper, String rule, String label) {
    }

    /**
     * One deduction line.
     *
     * @param code   WITHHOLDING_TAX, RESIDENT_TAX, HEALTH_INSURANCE, PENSION_INSURANCE, EMPLOYMENT_INSURANCE, OTHER
     * @param label  Vietnamese label (contract §7.4)
     * @param state  contract §2.5
     * @param yen    amount when AMOUNT or NONE (0), else null
     * @param source TABLE (withholding), SETTINGS (place settings), RECORDED (pay record), MEMBER (from the member's
     *               resident tax status), or null when UNKNOWN / UNSUPPORTED
     */
    public record Line(String code, String label, LineState state, Long yen, String source) {
    }

    /**
     * The real payslip numbers of a slip (pay records summed; a field is null when no record has it).
     */
    public record Recorded(int count, long grossYen, Long transportYen, Long netYen, Long incomeTaxYen,
                           Long residentTaxYen, Long healthInsuranceYen, Long pensionYen, Long employmentInsuranceYen,
                           Long otherYen, Long nontaxableOtherYen) {
    }

    /** One table the month uses (contract §6.1). */
    public record Dataset(int taxYear, String version, String titleJa, String labelVi, String sourceUrl,
                          String verifiedOn) {
    }

    /**
     * A thing paid apart from any payslip (contract §2.7).
     *
     * @param code  RESIDENT_TAX, NATIONAL_HEALTH_INSURANCE, NATIONAL_PENSION
     * @param state SEPARATE, PAYROLL (resident tax only), NONE, DEFERRED, NOT_APPLICABLE, UNKNOWN
     * @param yen   the amount the member typed, else null
     * @param per   MONTH, INSTALLMENT (resident tax), or null
     */
    public record SeparateItem(String code, String label, String state, Long yen, String per) {
    }

    /**
     * A reason, warning or note.
     *
     * @param code    contract §7
     * @param message Vietnamese text
     * @param fix     where the member fixes it: MEMBER_SETTINGS, PLACE_PAYROLL, PAY_RECORD, or null
     */
    public record Message(String code, String message, String fix) {
    }
}
