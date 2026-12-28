package com.sep490.vsa.feature.work.payroll;

/**
 * Monthly payslip estimates of one pay year (FR-01 … FR-07, contract §2 and §11). Spring-free, integer yen, no I/O.
 * The signature is FINAL (contract §3.4); the work is done by {@link PayrollRun}.
 * <p>
 * Each (work month, place) of the lines and records is paid by its source place in the work month + the source's
 * offset; the parts of one (pay month, source) form one slip, looked up once in the table of the pay month's year
 * (two sources are never added before the lookup, FR-07). Only the 12 pay months of the request year are returned.
 */
public final class PayrollCalculator {

    private PayrollCalculator() {
    }

    /**
     * The 12 pay months of {@code request.year()}, their slips, the separately paid items and the notes.
     *
     * @throws NullPointerException a null request, tables or rules (null lists and maps read as empty, a null member
     *                              as {@link MemberTax#EMPTY})
     */
    public static Payroll.Year compute(PayrollRequest request) {
        return new PayrollRun(request).compute();
    }
}
