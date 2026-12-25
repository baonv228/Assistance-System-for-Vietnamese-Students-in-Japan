package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.rules.RuleBook;

import java.util.List;
import java.util.Map;

/**
 * Everything {@link PayrollCalculator} needs for one pay year. FINAL (contract §3.4).
 *
 * @param year       the pay year (slips for pay months January … December of it)
 * @param lines      the FORECAST estimate lines (every non-cancelled shift) of the work months year−1-11 … year-12
 *                   ({@code WorkIncomeService.reports(...).forecast().lines()})
 * @param records    the member's pay records of the work months year−1-11 … year-12
 * @param places     payroll settings by place id, for every place of the member (a place missing here = EMPTY)
 * @param placeNames name of every place of the member, by id (archived ones too)
 * @param member     the member's general tax settings (EMPTY when never saved)
 * @param tables     the withholding tables
 * @param rules      the rule book (COMMUTE_NONTAX: non-taxable commuting pay per month)
 */
public record PayrollRequest(int year, List<IncomeLine> lines, List<RecordedPay> records,
                             Map<Long, PlacePayroll> places, Map<Long, String> placeNames, MemberTax member,
                             WithholdingTables tables, RuleBook rules) {
}
