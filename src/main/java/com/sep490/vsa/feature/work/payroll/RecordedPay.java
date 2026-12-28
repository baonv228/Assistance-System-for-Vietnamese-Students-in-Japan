package com.sep490.vsa.feature.work.payroll;

import java.time.YearMonth;

/**
 * One pay record of the member ({@code work_pay_records}): the pay for the shifts of {@code workMonth} at one place, as
 * written on the payslip. FINAL (contract §3.2).
 *
 * @param id           pay record id
 * @param workMonth    {@code work_pay_records.work_month} (the month worked, not the month paid)
 * @param placeId      the place
 * @param grossYen     支給額合計
 * @param transportYen commuting pay inside the gross, null = not typed (counts 0)
 * @param netYen       差引支給額, null = not typed
 * @param deductions   null = not typed
 */
public record RecordedPay(long id, YearMonth workMonth, long placeId, long grossYen, Long transportYen, Long netYen,
                          RecordedDeductions deductions) {
}
