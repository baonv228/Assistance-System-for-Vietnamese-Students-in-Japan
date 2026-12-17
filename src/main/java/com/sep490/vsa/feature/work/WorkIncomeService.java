package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.Income;
import com.sep490.vsa.feature.work.WorkDtos.IncomeMonth;
import com.sep490.vsa.feature.work.WorkDtos.IncomePlace;
import com.sep490.vsa.feature.work.WorkDtos.IncomeRules;
import com.sep490.vsa.feature.work.WorkDtos.Money;
import com.sep490.vsa.feature.work.WorkDtos.MoneyTotals;
import com.sep490.vsa.feature.work.WorkDtos.OverviewIncome;
import com.sep490.vsa.feature.work.WorkDtos.Recorded;
import com.sep490.vsa.feature.work.WorkDtos.ThresholdView;
import com.sep490.vsa.feature.work.WorkDtos.Thresholds;
import com.sep490.vsa.feature.work.WorkPayRecordRepository.PayRow;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.income.IncomeCalculator;
import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.income.IncomeNotice;
import com.sep490.vsa.feature.work.income.IncomeNotices;
import com.sep490.vsa.feature.work.income.IncomeReport;
import com.sep490.vsa.feature.work.income.IncomeShift;
import com.sep490.vsa.feature.work.income.IncomeThreshold;
import com.sep490.vsa.feature.work.income.MinWageTable;
import com.sep490.vsa.feature.work.income.ThresholdCheck;
import com.sep490.vsa.feature.work.income.ThresholdStatus;
import com.sep490.vsa.feature.work.income.WageTable;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Estimated income (contract §6.3, requirement §7, BR-W13, BR-W19, D-19…D-21, D-26, D-27): the shifts with the wage
 * version of their start date, through {@link IncomeCalculator}, once for the worked shifts ("đã làm", COMPLETED) and
 * once for every non-cancelled shift ("dự kiến"). Every figure is an estimate ("ước tính") before tax; nothing here
 * says what tax the member owes. Read-only; no log line holds an amount.
 */
@Service
public class WorkIncomeService {

    static final String BAD_YEAR = "Năm không hợp lệ.";
    static final int FIRST_YEAR = 2000;
    static final String NIGHT_WINDOW = "22:00–5:00";
    static final String BASIS = "Thu nhập để so mốc = lương ước tính cả năm (tháng nào bạn đã nhập bảng lương thì lấy số"
            + " trên bảng lương), trừ tiền đi lại tối đa 150.000 yên mỗi tháng. Chỉ là số tham khảo, không phải kết luận"
            + " về thuế của bạn.";

    private final MemberGuard guard;
    private final WorkShiftRepository shifts;
    private final WorkPlaceRepository places;
    private final WorkWageRepository wageRows;
    private final WorkWageService wages;
    private final WorkPayRecordRepository payRecords;
    private final WorkEvaluator evaluator;
    private final Clock clock;

    public WorkIncomeService(MemberGuard guard, WorkShiftRepository shifts, WorkPlaceRepository places,
                             WorkWageRepository wageRows, WorkWageService wages, WorkPayRecordRepository payRecords,
                             WorkEvaluator evaluator, Clock clock) {
        this.guard = guard;
        this.shifts = shifts;
        this.places = places;
        this.wageRows = wageRows;
        this.wages = wages;
        this.payRecords = payRecords;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    /** The two estimates of some dates: worked shifts only, and every non-cancelled shift. */
    record Reports(IncomeReport actual, IncomeReport forecast) {
    }

    // ---------------------------------------------------------------- GET /income

    @Transactional(readOnly = true)
    public Income income(AppUserPrincipal me, String yearText) {
        long userId = guard.member(me);
        LocalDate today = WorkTime.today(clock);
        int year = year(yearText, today);
        Instant now = clock.instant();
        LocalDate first = LocalDate.of(year, 1, 1);
        LocalDate last = LocalDate.of(year, 12, 31);

        List<PlaceRow> placeRows = places.list(userId, null);
        WorkWageBook book = wages.book(userId);
        RuleBook rules = evaluator.ruleBook();
        Reports reports = reports(userId, first, last, book.table(), rules, now);
        List<PayRow> records = payRecords.listYear(userId, year);

        List<IncomeMonth> months = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            YearMonth month = YearMonth.of(year, m);
            months.add(new IncomeMonth(month.toString(), money(reports.actual().month(month)),
                    money(reports.forecast().month(month)), recorded(records, month)));
        }

        Set<Long> shown = new LinkedHashSet<>();
        for (IncomeLine line : reports.forecast().lines()) {
            shown.add(line.placeId());
        }
        for (IncomeLine line : reports.actual().lines()) {
            shown.add(line.placeId());
        }
        List<IncomePlace> byPlace = new ArrayList<>();
        for (PlaceRow place : placeRows) {
            if (shown.contains(place.id())) {
                byPlace.add(incomePlace(place, book, reports, today));
            }
        }
        for (PlaceRow place : placeRows) {
            if (!shown.contains(place.id()) && !book.of(place.id()).isEmpty()) {
                byPlace.add(incomePlace(place, book, reports, today));
            }
        }

        Map<String, Long> recordedGross = new HashMap<>();
        Map<String, Long> recordedTransport = new HashMap<>();
        for (PayRow record : records) {
            String key = IncomeCalculator.key(record.month(), record.placeId());
            recordedGross.put(key, record.grossYen());
            if (record.transportYen() != null) {
                recordedTransport.put(key, record.transportYen());
            }
        }
        long comparable = IncomeCalculator.comparable(reports.forecast().lines(), recordedGross, recordedTransport,
                rules);
        List<IncomeThreshold> thresholds = wageRows.thresholds(year);
        List<ThresholdView> statuses = ThresholdCheck.compare(comparable, thresholds).stream()
                .map(WorkIncomeService::threshold).toList();

        LocalDate reference = today.isBefore(first) ? first : today.isAfter(last) ? last : today;
        IncomeRules incomeRules = new IncomeRules(rules.rateAt(RuleBook.NIGHT_PREMIUM, reference).orElse(null),
                rules.rateAt(RuleBook.OVERTIME_PREMIUM, reference).orElse(null),
                rules.amountAt(RuleBook.COMMUTE_NONTAX, reference).orElse(null), NIGHT_WINDOW,
                WorkViews.incomeRules(rules, reference));
        IncomeLine forecastTotal = IncomeReport.sum(reports.forecast().lines());
        return new Income(year, today, months, byPlace,
                new MoneyTotals(money(reports.actual().lines()), money(reports.forecast().lines())),
                new Thresholds(comparable, BASIS, statuses),
                notices(placeRows, book, rules, today, first, last, forecastTotal, reports.forecast().lines()),
                incomeRules, WorkWarnings.DISCLAIMER, WorkWarnings.INCOME_DISCLAIMER);
    }

    // ---------------------------------------------------------------- shared with the overview and pay records

    /** The money line of the overview's status card: today's month (contract §6.3). */
    OverviewIncome overviewIncome(long userId, LocalDate today, Instant now) {
        YearMonth month = YearMonth.from(today);
        Reports reports = reports(userId, month.atDay(1), month.atEndOfMonth(), new WageTable(wageRows.list(userId)),
                evaluator.ruleBook(), now);
        IncomeLine actual = IncomeReport.sum(reports.actual().lines());
        IncomeLine forecast = IncomeReport.sum(reports.forecast().lines());
        return new OverviewIncome(month.toString(), actual.grossYen(), forecast.grossYen(),
                forecast.minutesWithoutWage(), wageRows.hasAny(userId));
    }

    /**
     * Both estimates of the shifts starting in [from, to], computed over the whole Monday–Sunday weeks around them (the
     * weekly overtime needs every shift of a week).
     */
    Reports reports(long userId, LocalDate from, LocalDate to, WageTable table, RuleBook rules, Instant now) {
        LocalDate loadFrom = WorkTime.monday(from);
        LocalDate loadTo = WorkTime.monday(to).plusDays(6);
        List<IncomeShift> all = new ArrayList<>();
        List<IncomeShift> worked = new ArrayList<>();
        for (ShiftRow row : shifts.startingIn(userId, WorkTime.startOf(loadFrom), WorkTime.startOf(loadTo.plusDays(1)),
                true, false)) {
            row.income(now).ifPresent(shift -> {
                all.add(shift);
                if (shift.kind() == ShiftSpan.Kind.ACTUAL) {
                    worked.add(shift);
                }
            });
        }
        return new Reports(IncomeCalculator.compute(worked, table, rules, from, to),
                IncomeCalculator.compute(all, table, rules, from, to));
    }

    static Money money(List<IncomeLine> lines) {
        IncomeLine sum = IncomeReport.sum(lines);
        return new Money(sum.shifts(), sum.minutes(), sum.nightMinutes(), sum.overtimeMinutes(), sum.workDays(),
                sum.minutesWithoutWage(), sum.nightEstimated(), sum.baseYen(), sum.nightYen(), sum.overtimeYen(),
                sum.transportYen(), sum.grossYen());
    }

    // ---------------------------------------------------------------- helpers

    /** 2000 … today's year + 1; missing or blank = today's year (Japan); else 400 on {@code year}. */
    static int year(String text, LocalDate today) {
        if (text == null || text.isBlank()) {
            return today.getYear();
        }
        String digits = text.strip();
        if (!digits.matches("\\d{4}")) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("year", BAD_YEAR));
        }
        int year = Integer.parseInt(digits);
        if (year < FIRST_YEAR || year > today.getYear() + 1) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("year", BAD_YEAR));
        }
        return year;
    }

    private static IncomePlace incomePlace(PlaceRow place, WorkWageBook book, Reports reports, LocalDate today) {
        return new IncomePlace(place.id(), place.name(), place.colorIndex(), place.archived(), place.prefectureCode(),
                place.prefectureName(), book.place(place.id(), today).current(),
                money(reports.actual().place(place.id())), money(reports.forecast().place(place.id())));
    }

    /** The member's pay records of the month summed; null when there is none. */
    private static Recorded recorded(List<PayRow> records, YearMonth month) {
        long gross = 0;
        long transport = 0;
        Long net = null;
        int count = 0;
        for (PayRow record : records) {
            if (!record.month().equals(month)) {
                continue;
            }
            count++;
            gross += record.grossYen();
            transport += record.transportYen() == null ? 0 : record.transportYen();
            if (record.netYen() != null) {
                net = (net == null ? 0 : net) + record.netYen();
            }
        }
        return count == 0 ? null : new Recorded(gross, transport, net, count);
    }

    private static ThresholdView threshold(ThresholdStatus status) {
        IncomeThreshold t = status.threshold();
        return new ThresholdView(t.code(), t.taxYear(), t.amountYen(), t.appliesTo(), t.label(), t.sourceUrl(),
                t.verification(), t.verifiedOn(), t.note(), status.level(), status.remainingYen(), status.message());
    }

    /**
     * The minimum wage of every place over the year within [today − 3 years, today + 1 year] (all of them first), the
     * night premium of every place, then the hints of the forecast: minutes without a wage, night minutes resting on an
     * assumed break, possible overtime.
     */
    private List<IncomeNotice> notices(List<PlaceRow> placeRows, WorkWageBook book, RuleBook rules, LocalDate today,
                                       LocalDate first, LocalDate last, IncomeLine forecastTotal,
                                       List<IncomeLine> forecastLines) {
        LocalDate from = first.isBefore(today.minusYears(3)) ? today.minusYears(3) : first;
        LocalDate to = last.isAfter(today.plusYears(1)) ? today.plusYears(1) : last;
        MinWageTable minWages = wages.minWages(placeRows);
        List<IncomeNotice> out = new ArrayList<>();
        if (!from.isAfter(to)) {
            for (PlaceRow place : placeRows) {
                out.addAll(IncomeNotices.minimumWage(place.id(), place.name(), place.prefectureCode(),
                        place.prefectureName(), book.of(place.id()), minWages, from, to));
            }
        }
        for (PlaceRow place : placeRows) {
            out.addAll(IncomeNotices.nightPremium(place.id(), place.name(), book.of(place.id()), rules, today));
        }
        out.add(IncomeNotices.noWage(forecastTotal.minutesWithoutWage()));
        if (forecastLines.stream().anyMatch(IncomeLine::nightEstimated)) {
            out.add(IncomeNotices.nightEstimated());
        }
        out.add(IncomeNotices.overtimeEstimated(forecastTotal.overtimeMinutes()));
        return out.stream().filter(Objects::nonNull).toList();
    }
}
