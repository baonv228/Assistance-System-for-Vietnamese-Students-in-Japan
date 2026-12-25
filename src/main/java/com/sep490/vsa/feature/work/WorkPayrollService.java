package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.PayrollLabels;
import com.sep490.vsa.feature.work.WorkDtos.PayrollView;
import com.sep490.vsa.feature.work.WorkPayRecordRepository.PayRow;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.payroll.Payroll;
import com.sep490.vsa.feature.work.payroll.PayrollCalculator;
import com.sep490.vsa.feature.work.payroll.PayrollRequest;
import com.sep490.vsa.feature.work.payroll.PayrollTexts;
import com.sep490.vsa.feature.work.payroll.PlacePayroll;
import com.sep490.vsa.feature.work.payroll.RecordedPay;
import com.sep490.vsa.feature.work.payroll.WithholdingTables;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "Bảng lương tháng (ước tính)": {@code GET /api/me/work/payroll?year=} (after-tax contract §6.1). Gathers the
 * forecast estimate lines and pay records of the work months (year−1)-11 … year-12, the settings of every place of the
 * member (archived too) and the member's tax settings, and hands them to {@link PayrollCalculator}. Read-only, one
 * transaction; 503 WMSG-11 on a database without V45. Nothing of a member is logged.
 */
@Service
public class WorkPayrollService {

    /** The words of the codes (§6.1, §11.12), from the core's texts. */
    static final PayrollLabels LABELS = new PayrollLabels(PayrollTexts.NET_ESTIMATE_LABEL, PayrollTexts.STATES,
            PayrollTexts.STATUSES, PayrollTexts.SEPARATE_STATES);

    private final MemberGuard guard;
    private final WorkPayrollSchema schema;
    private final WorkPlaceRepository places;
    private final WorkPayRecordRepository payRecords;
    private final WorkSettingsRepository settings;
    private final WorkIncomeService income;
    private final WorkWageService wages;
    private final WorkEvaluator evaluator;
    private final WithholdingTables tables;
    private final Clock clock;

    public WorkPayrollService(MemberGuard guard, WorkPayrollSchema schema, WorkPlaceRepository places,
                              WorkPayRecordRepository payRecords, WorkSettingsRepository settings,
                              WorkIncomeService income, WorkWageService wages, WorkEvaluator evaluator,
                              WithholdingTables tables, Clock clock) {
        this.guard = guard;
        this.schema = schema;
        this.places = places;
        this.payRecords = payRecords;
        this.settings = settings;
        this.income = income;
        this.wages = wages;
        this.evaluator = evaluator;
        this.tables = tables;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PayrollView payroll(AppUserPrincipal me, String yearText) {
        long userId = guard.member(me);
        schema.requireReady();
        LocalDate today = WorkTime.today(clock);
        int year = WorkIncomeService.year(yearText, today);
        YearMonth firstWork = YearMonth.of(year - 1, 11);
        YearMonth lastWork = YearMonth.of(year, 12);

        RuleBook rules = evaluator.ruleBook();
        List<IncomeLine> lines = income.reports(userId, firstWork.atDay(1), lastWork.atEndOfMonth(),
                wages.book(userId).table(), rules, clock.instant()).forecast().lines();
        List<RecordedPay> records = payRecords.listMonths(userId, firstWork, lastWork, true).stream()
                .map(WorkPayrollService::recorded).toList();

        Map<Long, String> placeNames = new LinkedHashMap<>();
        for (PlaceRow row : places.list(userId, null)) {
            placeNames.put(row.id(), row.name());
        }
        Map<Long, PlacePayroll> placeSettings = new LinkedHashMap<>();
        places.payrollSettings(userId).forEach((id, json) -> placeSettings.put(id, WorkPayrollJson.place(json)));
        String tax = settings.taxSettings(userId, false);

        Payroll.Year result = PayrollCalculator.compute(new PayrollRequest(year, lines, records, placeSettings,
                placeNames, WorkPayrollJson.member(tax), tables, rules));
        List<Payroll.Dataset> datasets = tables.all().stream()
                .map(t -> new Payroll.Dataset(t.taxYear(), t.version(), t.titleJa(), t.labelVi(), t.sourceUrl(),
                        t.verifiedOn()))
                .toList();
        return new PayrollView(year, today, result.months(), result.separatelyPaid(), result.notes(), datasets,
                tax != null, LABELS, WorkWarnings.DISCLAIMER, WorkWarnings.PAYROLL_DISCLAIMER);
    }

    private static RecordedPay recorded(PayRow row) {
        return new RecordedPay(row.id(), row.month(), row.placeId(), row.grossYen(), row.transportYen(), row.netYen(),
                row.deductions());
    }
}
