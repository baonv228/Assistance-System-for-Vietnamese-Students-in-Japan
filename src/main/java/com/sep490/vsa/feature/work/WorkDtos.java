package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.income.IncomeNotice;
import com.sep490.vsa.feature.work.payroll.Payroll;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WindowSummary;
import com.sep490.vsa.feature.work.rules.WorkWarning;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * JSON of "Sổ làm thêm" (contract §7; the page codes against these names). Japan local times are strings
 * {@code "yyyy-MM-dd'T'HH:mm"}, dates {@code LocalDate} ("2026-12-15"), durations whole minutes.
 */
public final class WorkDtos {

    private WorkDtos() {
    }

    // ---------------------------------------------------------------- places

    /**
     * One place. Phase 2: {@code wage} = the wage version in force today (null when none), {@code wageCount} = its
     * versions, {@code nextWage} = the earliest version starting after today (null when none).
     */
    public record Place(long id, String name, String prefectureCode, String prefectureName, String category,
                        String categoryLabel, boolean prohibited, int colorIndex, LocalDate startedOn,
                        LocalDate endedOn, boolean archived, int shiftCount, Wage wage, int wageCount,
                        Wage nextWage) {
    }

    public record Category(String code, String label, boolean prohibited) {
    }

    public record PlaceLimits(int activeMax, int totalMax, int nameMax) {
    }

    public record PlaceList(List<Place> places, List<Category> categories, int colors, PlaceLimits limits) {
    }

    public record PlaceSaved(Place place, List<WorkWarning> warnings, List<IncomeNotice> notices) {
    }

    public record PlaceUpdated(Place place, boolean changed, List<WorkWarning> warnings, List<IncomeNotice> notices) {
    }

    public record PlaceOnly(Place place) {
    }

    public record PlaceDeleted(int deletedShifts) {
    }

    // ---------------------------------------------------------------- wages (Phase 2, contract §6.1)

    /**
     * One wage version. {@code effectiveFrom} null = "từ đầu"; {@code endDate} = the last date it applies (inclusive),
     * null = still applies; {@code shiftCount} = non-cancelled shifts whose start date it covers; {@code current} = it
     * applies today.
     */
    public record Wage(long id, long workPlaceId, LocalDate effectiveFrom, LocalDate endDate, int hourlyWageYen,
                       int nightPremiumPct, int transportYenPerDay, int shiftCount, boolean current) {
    }

    public record WageLimits(int wageMin, int wageMax, int nightPctMin, int nightPctMax, int transportMax,
                             int versionsMax) {
    }

    /** The regional minimum wage of the place's prefecture on today (VERIFIED or not). */
    public record MinWageNow(String prefectureCode, String prefectureName, int hourlyYen, LocalDate effectiveFrom,
                             String sourceUrl, String verification, LocalDate verifiedOn) {
    }

    public record WageList(List<Wage> wages, WageLimits limits, Integer lawNightPremiumPct, MinWageNow minWage,
                           List<IncomeNotice> notices) {
    }

    public record WageSaved(Wage wage, List<IncomeNotice> notices) {
    }

    public record WageUpdated(Wage wage, boolean changed, List<IncomeNotice> notices) {
    }

    // ---------------------------------------------------------------- shifts

    /**
     * One shift. {@code start}, {@code end}, {@code breakMinutes} and {@code minutes} are the counted values (actual
     * when COMPLETED, planned otherwise); {@code state} adds PENDING_CONFIRMATION (PLANNED whose end has passed).
     */
    public record Shift(long id, long workPlaceId, String placeName, int colorIndex, boolean prohibited,
                        String status, String state, String plannedStart, String plannedEnd, int plannedBreakMinutes,
                        String actualStart, String actualEnd, Integer actualBreakMinutes, String start, String end,
                        int breakMinutes, int minutes, boolean crossesMidnight, String note, Long copiedFromId,
                        Integer plannedNightBreakMinutes, Integer actualNightBreakMinutes, Integer nightBreakMinutes,
                        int nightMinutes, boolean nightEstimated, Long templateId) {
    }

    public record ShiftList(List<Shift> shifts) {
    }

    public record ShiftSaved(Shift shift, List<WorkWarning> warnings) {
    }

    public record ShiftUpdated(Shift shift, boolean changed, List<WorkWarning> warnings) {
    }

    public record ShiftOnly(Shift shift) {
    }

    public record Deleted(boolean deleted) {
    }

    /** Something that stops the shift from being saved as it is (only OVERLAP in Phase 1). */
    public record Blocking(String code, String message, Long shiftId) {
    }

    /**
     * "Kiểm tra nhận thêm ca": nothing is written. {@code after} = the worst window or date the proposed shift counts
     * in, {@code before} = that same one without it (an edit: without its old version too), both under
     * {@code allocation} (SPLIT or START_DAY), {@code addedMinutes} = after − before. {@code warnings} = the warnings of
     * the windows, dates and shift the proposed shift counts in; {@code otherWarnings} = the other warnings of the
     * dates around, which the shift does not change (QA report 16/12/2026, BUG-W002 / BUG-W003).
     */
    public record CheckResult(int minutes, boolean crossesMidnight, List<Blocking> blocking, WindowSummary before,
                              WindowSummary after, Integer addedMinutes, String allocation,
                              List<WorkWarning> warnings, List<WorkWarning> otherWarnings, boolean needsConfirmation,
                              Integer maxAdditionalMinutes, LocalDate maxAdditionalDate, String disclaimer) {
    }

    public record CopyItem(long sourceShiftId, long workPlaceId, String placeName, int colorIndex, String start,
                           String end, int breakMinutes, int minutes, String status, Long conflictShiftId,
                           Integer nightBreakMinutes) {
    }

    public record CopyPreview(LocalDate sourceWeekStart, LocalDate weekStart, List<CopyItem> items,
                              List<WorkWarning> warnings, boolean needsConfirmation, String previewToken) {
    }

    public record CopyApplied(int created, List<Shift> shifts, List<WorkWarning> warnings) {
    }

    // ---------------------------------------------------------------- vacations

    public record Vacation(long id, String name, LocalDate startDate, LocalDate endDate, int days, String note) {
    }

    public record VacationLimits(int maxDays, int nameMax) {
    }

    public record VacationList(List<Vacation> vacations, VacationLimits limits) {
    }

    public record VacationSaved(Vacation vacation, List<WorkWarning> warnings) {
    }

    public record VacationUpdated(Vacation vacation, boolean changed, List<WorkWarning> warnings) {
    }

    public record VacationDeleted(boolean deleted, List<WorkWarning> warnings) {
    }

    // ---------------------------------------------------------------- overview, statistics, rules

    public record VacationRef(long id, String name, LocalDate startDate, LocalDate endDate) {
    }

    /** One date of the week; {@code capacityMinutes} null when no limit applies on it. */
    public record Day(LocalDate date, boolean vacation, String vacationName, int actualMinutes, int plannedMinutes,
                      int forecastMinutes, int pendingMinutes, Integer capacityMinutes, List<Shift> shifts) {
    }

    public record Totals(int actualMinutes, int plannedMinutes, int forecastMinutes) {
    }

    public record MonthTotals(String month, int actualMinutes, int plannedMinutes, int forecastMinutes) {
    }

    public record PlaceMinutes(long workPlaceId, String name, int colorIndex, int actualMinutes, int plannedMinutes) {
    }

    /** One rule version; Phase 2 added {@code ratePct} (NIGHT_PREMIUM, OVERTIME_PREMIUM) and {@code amountYen}. */
    public record Rule(String code, Integer limitMinutes, String sourceUrl, String verification, LocalDate verifiedOn,
                       String note, Integer ratePct, Integer amountYen) {
    }

    public record Rules(List<Rule> rules, int warnMinutes, String disclaimer) {
    }

    /**
     * The week page. {@code current} = the 7 dates ending today (or today, a long-vacation date); {@code thisWeek} = the
     * TERM_WEEK numbers of this calendar week, Monday–Sunday, which the status card shows (user request 16/12/2026), and
     * {@code thisWeekWorst} = a worse window or date reaching into this week (a 7-day window across two weeks), else null.
     */
    public record Overview(LocalDate today, LocalDate date, LocalDate weekStart, LocalDate weekEnd, boolean hasPlaces,
                           Severity status, WindowSummary current, VacationRef currentVacation, WindowSummary thisWeek,
                           WindowSummary thisWeekWorst, List<Day> days,
                           Totals weekTotals, MonthTotals monthTotals, List<PlaceMinutes> byPlace,
                           List<Shift> pending, int pendingCount, List<WorkWarning> warnings, List<Rule> rules,
                           int warnMinutes, String disclaimer, OverviewIncome income) {
    }

    /** The money line of the status card (Phase 2): today's month, estimated ("ước tính"). */
    public record OverviewIncome(String month, long actualGrossYen, long forecastGrossYen, int minutesWithoutWage,
                                 boolean hasWages) {
    }

    public record Bucket(LocalDate start, LocalDate end, String label, int actualMinutes, int plannedMinutes,
                         int forecastMinutes, int vacationDays) {
    }

    public record Statistics(LocalDate from, LocalDate to, String by, List<Bucket> buckets,
                             List<PlaceMinutes> byPlace, Totals totals, Integer limitMinutes) {
    }

    // ---------------------------------------------------------------- income (Phase 2/3, contract §6.3)

    /** Estimated money of some {@code IncomeLine}s summed ("ước tính"). */
    public record Money(int shifts, int minutes, int nightMinutes, int overtimeMinutes, int workDays,
                        int minutesWithoutWage, boolean nightEstimated, long baseYen, long nightYen, long overtimeYen,
                        long transportYen, long grossYen) {
    }

    /** What the member's pay records of a month say (null transport / net = not typed on any record). */
    public record Recorded(long grossYen, long transportYen, Long netYen, int places) {
    }

    public record IncomeMonth(String month, Money actual, Money forecast, Recorded recorded) {
    }

    public record IncomePlace(long workPlaceId, String name, int colorIndex, boolean archived, String prefectureCode,
                              String prefectureName, Wage wage, Money actual, Money forecast) {
    }

    public record MoneyTotals(Money actual, Money forecast) {
    }

    public record ThresholdView(String code, int taxYear, long amountYen, String appliesTo, String label,
                                String sourceUrl, String verification, LocalDate verifiedOn, String note, String level,
                                long remainingYen, String message) {
    }

    public record Thresholds(long comparableYen, String basis, List<ThresholdView> statuses) {
    }

    public record IncomeRules(Integer nightPremiumPct, Integer overtimePremiumPct, Integer commuteNontaxYen,
                              String nightWindow, List<Rule> sources) {
    }

    public record Income(int year, LocalDate today, List<IncomeMonth> months, List<IncomePlace> byPlace,
                         MoneyTotals totals, Thresholds thresholds, List<IncomeNotice> notices, IncomeRules rules,
                         String disclaimer, String incomeDisclaimer) {
    }

    // ---------------------------------------------------------------- templates (Phase 2, contract §6.4)

    /** "Ca mẫu định kỳ": {@code weekdays} ISO (Monday = 1), ascending; times "HH:mm" Japan. */
    public record Template(long id, long workPlaceId, String placeName, int colorIndex, boolean placeArchived,
                           String name, List<Integer> weekdays, String start, String end, boolean crossesMidnight,
                           int breakMinutes, Integer nightBreakMinutes, int minutes, boolean active) {
    }

    public record TemplateLimits(int max, int nameMax, int applyMaxDays) {
    }

    public record TemplateList(List<Template> templates, TemplateLimits limits) {
    }

    public record TemplateSaved(Template template) {
    }

    public record TemplateUpdated(Template template, boolean changed) {
    }

    /** One shift "Áp dụng ca mẫu" would make; {@code key} = "{templateId}:{yyyy-MM-dd}". */
    public record ApplyItem(String key, long templateId, String templateName, long workPlaceId, String placeName,
                            int colorIndex, LocalDate date, String start, String end, int breakMinutes,
                            Integer nightBreakMinutes, int minutes, String status, Long conflictShiftId,
                            String conflictKey) {
    }

    public record ApplyPreview(LocalDate from, LocalDate to, List<ApplyItem> items, List<WorkWarning> warnings,
                               boolean needsConfirmation, String confirmToken, String previewToken) {
    }

    // ---------------------------------------------------------------- pay records (Phase 3, contract §6.5)

    /** The estimate of the same month and place, from its COMPLETED shifts ("ước tính"). */
    public record PayEstimate(long grossYen, long transportYen, int minutesWithoutWage, int shifts) {
    }

    /**
     * {@code deductions} (after-tax contract §6.4): what the member typed from the payslip's deduction lines, null when
     * nothing was typed (and always null on a database without V45).
     */
    public record PayRecord(long id, long workPlaceId, String placeName, int colorIndex, String month, long grossYen,
                            Long transportYen, Long netYen, String note, PayEstimate estimate, long differenceYen,
                            PayDeductions deductions) {
    }

    /** The deductions of a pay record (after-tax contract §4.3); a field is null when not typed. */
    public record PayDeductions(Long incomeTaxYen, Long residentTaxYen, Long healthInsuranceYen, Long pensionYen,
                                Long employmentInsuranceYen, Long otherYen, Long nontaxableOtherYen) {
    }

    public record PayRecordLimits(int grossMax, int noteMax) {
    }

    public record PayRecordList(int year, List<PayRecord> records, PayRecordLimits limits) {
    }

    public record PayRecordSaved(PayRecord record) {
    }

    public record PayRecordUpdated(PayRecord record, boolean changed) {
    }

    // ---------------------------------------------------------------- payslip after tax (after-tax contract §6)

    /** {@code GET /payroll?year=} (§6.1); {@code Payroll.*} serialise as their record components. */
    public record PayrollView(int year, LocalDate today, List<Payroll.Month> months,
                              List<Payroll.SeparateItem> separatelyPaid, List<Payroll.Message> notes,
                              List<Payroll.Dataset> datasets, boolean memberSettingsSaved, PayrollLabels labels,
                              String disclaimer, String payrollDisclaimer) {
    }

    /** The words the page shows for the codes of {@link PayrollView} (§6.1). */
    public record PayrollLabels(String netEstimate, Map<String, String> states, Map<String, String> statuses,
                                Map<String, String> separateStates) {
    }

    /** A place offered or listed by the place payroll form. */
    public record PlaceChoice(long id, String name) {
    }

    /** One item a place may withhold (§4.1); {@code mode} DEDUCTED / NOT_APPLICABLE / null. */
    public record DeductionSetting(String mode, Long monthlyYen) {
    }

    /** The §4.1 object with every key; a key is null when not declared, items are always objects (§11.30). */
    public record PlacePayrollSettings(Long paySourcePlaceId, String payPeriod, Integer payMonthOffset,
                                       String withholdingColumn, Integer dependents, Boolean workingStudent,
                                       DeductionSetting residentTax, DeductionSetting healthInsurance,
                                       DeductionSetting pensionInsurance, DeductionSetting employmentInsurance,
                                       DeductionSetting otherDeduction) {
    }

    /**
     * {@code GET /places/{id}/payroll} (§6.2). {@code activeKouSources}: the {@code otherKouSources} still in use, empty
     * for an archived place; while it names a place the form folds the 扶養控除等申告書 question (§8.2, 22/12/2026).
     */
    public record PlacePayrollView(long placeId, String placeName, boolean archived, PlacePayrollSettings settings,
                                   List<PlaceChoice> sharedBy, List<PlaceChoice> sourceOptions,
                                   List<PlaceChoice> otherKouSources, List<PlaceChoice> activeKouSources) {
    }

    /** {@code PUT /places/{id}/payroll}: the GET shape + {@code changed}. */
    public record PlacePayrollUpdated(long placeId, String placeName, boolean archived, PlacePayrollSettings settings,
                                      List<PlaceChoice> sharedBy, List<PlaceChoice> sourceOptions,
                                      List<PlaceChoice> otherKouSources, List<PlaceChoice> activeKouSources,
                                      boolean changed) {
    }

    /** The member's resident tax (§4.2); {@code separateYen} only with SEPARATE. */
    public record ResidentTaxSetting(String status, Long separateYen) {
    }

    /** 国民健康保険 / 国民年金 (§4.2); {@code monthlyYen} only with PAID_SEPARATELY. */
    public record SeparateSetting(String status, Long monthlyYen) {
    }

    /** The §4.2 object with every key (§11.30). */
    public record TaxSettings(String residency, ResidentTaxSetting residentTax,
                              SeparateSetting nationalHealthInsurance, SeparateSetting nationalPension) {
    }

    /** {@code GET /tax-settings} (§6.3): {@code saved} = the member has saved them once (§11.32). */
    public record TaxSettingsView(TaxSettings settings, boolean saved) {
    }

    /** {@code PUT /tax-settings}. */
    public record TaxSettingsUpdated(TaxSettings settings, boolean saved, boolean changed) {
    }

    // ---------------------------------------------------------------- Home summary (contract §6.6)

    public record NextShift(String start, String end, String placeName, int colorIndex) {
    }

    /** For the member Home: hours only, never money. {@code thisWeek} / {@code thisWeekWorst} as in {@link Overview}. */
    public record Summary(boolean hasPlaces, LocalDate today, Severity status, WindowSummary current,
                          WindowSummary thisWeek, WindowSummary thisWeekWorst, int pendingCount, NextShift nextShift,
                          String disclaimer) {
    }

    /** The Home summary of a member without places: only {@code hasPlaces:false}. */
    public record NoSummary(boolean hasPlaces) {
    }
}
