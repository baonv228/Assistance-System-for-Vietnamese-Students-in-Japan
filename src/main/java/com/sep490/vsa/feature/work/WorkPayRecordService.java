package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.Deleted;
import com.sep490.vsa.feature.work.WorkDtos.PayDeductions;
import com.sep490.vsa.feature.work.WorkDtos.PayEstimate;
import com.sep490.vsa.feature.work.WorkDtos.PayRecord;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordLimits;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordList;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordSaved;
import com.sep490.vsa.feature.work.WorkDtos.PayRecordUpdated;
import com.sep490.vsa.feature.work.WorkIncomeService.Reports;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPayRecordRepository.PayFields;
import com.sep490.vsa.feature.work.WorkPayRecordRepository.PayRow;
import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.income.IncomeReport;
import com.sep490.vsa.feature.work.income.WageTable;
import com.sep490.vsa.feature.work.payroll.RecordedDeductions;
import com.sep490.vsa.feature.work.rules.RuleBook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * "Bảng lương" (contract §6.5, Phase 3, D-27): what a place paid for a month, typed by the member from the pay slip,
 * next to the estimate of the same month and place from its worked shifts. A record replaces the estimate in the
 * comparison with the reference thresholds ({@link WorkIncomeService}). Archived places allowed. Writes lock the users
 * row first (READ COMMITTED); no log line holds an amount or a note.
 */
@Service
public class WorkPayRecordService {

    static final long GROSS_MAX = 2_000_000;
    static final int NOTE_MAX = 200;

    static final String BAD_MONTH = "Tháng không hợp lệ.";
    static final String BAD_GROSS = "Tổng lương từ 0 đến 2.000.000 yên.";
    static final String ABOVE_GROSS = "Không được lớn hơn tổng lương.";
    static final String NOTE_TOO_LONG = "Ghi chú tối đa 200 ký tự.";
    static final String BAD_NOTE = "Ghi chú không hợp lệ.";
    static final String PLACE_MISSING = "Hãy chọn nơi làm.";
    /** After-tax contract §6.4. */
    static final String BAD_DEDUCTION = "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên.";
    static final String DEDUCTIONS_ABOVE_GROSS = "Tổng các khoản khấu trừ lớn hơn tổng lương.";
    static final String NONTAXABLE_ABOVE_GROSS = "Tiền đi lại và khoản không chịu thuế lớn hơn tổng lương.";
    static final String BAD_DEDUCTIONS = "Giá trị không hợp lệ.";
    static final String DEDUCTIONS = "deductions";

    static final PayRecordLimits LIMITS = new PayRecordLimits((int) GROSS_MAX, NOTE_MAX);

    private final MemberGuard guard;
    private final WorkPayRecordRepository records;
    private final WorkPlaceRepository places;
    private final WorkWageRepository wageRows;
    private final WorkIncomeService income;
    private final WorkEvaluator evaluator;
    private final WorkPayrollSchema payrollSchema;
    private final Clock clock;

    public WorkPayRecordService(MemberGuard guard, WorkPayRecordRepository records, WorkPlaceRepository places,
                                WorkWageRepository wageRows, WorkIncomeService income, WorkEvaluator evaluator,
                                WorkPayrollSchema payrollSchema, Clock clock) {
        this.guard = guard;
        this.records = records;
        this.places = places;
        this.wageRows = wageRows;
        this.income = income;
        this.evaluator = evaluator;
        this.payrollSchema = payrollSchema;
        this.clock = clock;
    }

    /** The fields of a request, with its deductions ({@code deductionsSent}: the key was in the body). */
    private record Input(PayFields fields, boolean deductionsSent, RecordedDeductions deductions) {
    }

    @Transactional(readOnly = true)
    public PayRecordList list(AppUserPrincipal me, String yearText) {
        long userId = guard.member(me);
        LocalDate today = WorkTime.today(clock);
        int year = WorkIncomeService.year(yearText, today);
        List<PayRow> rows = records.listYear(userId, year, payrollSchema.ready());
        List<PayRecord> out = new ArrayList<>();
        if (!rows.isEmpty()) {
            Reports reports = income.reports(userId, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31),
                    new WageTable(wageRows.list(userId)), evaluator.ruleBook(), clock.instant());
            for (PayRow row : rows) {
                out.add(view(row, reports.actual()));
            }
        }
        return new PayRecordList(year, out, LIMITS);
    }

    /**
     * After-tax contract §6.4: an optional {@code deductions} object is stored with the record. On a database without
     * V45 a {@code deductions} object holding a value answers 503 WMSG-11 before any check (§11.24); without one the
     * record is saved as before.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PayRecordSaved create(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        boolean withDeductions = deductionsColumn(body);
        Input input = read(userId, body, null);
        PayFields fields = input.fields();
        refuseDuplicate(userId, fields, 0);
        Instant now = clock.instant();
        long id = records.insert(userId, fields, now);
        if (withDeductions && input.deductions() != null) {
            records.setDeductions(userId, id, WorkPayrollJson.deductionsJson(input.deductions()), now);
        }
        return new PayRecordSaved(view(userId, id));
    }

    /**
     * Without the {@code deductions} key the stored deductions are kept (and checked again against the new gross and
     * transport, §11.23); {@code null}, {@code {}} or an object of nulls clears them.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PayRecordUpdated update(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        boolean withDeductions = deductionsColumn(body);
        PayRow row = records.find(userId, id, withDeductions).orElseThrow(WorkException::payRecordNotFound);
        Input input = read(userId, body, row.deductions());
        PayFields fields = input.fields();
        boolean changed = fields.placeId() != row.placeId() || !fields.month().equals(row.month())
                || fields.grossYen() != row.grossYen() || !Objects.equals(fields.transportYen(), row.transportYen())
                || !Objects.equals(fields.netYen(), row.netYen()) || !Objects.equals(fields.note(), row.note());
        boolean deductionsChanged = withDeductions && input.deductionsSent()
                && !Objects.equals(input.deductions(), row.deductions());
        Instant now = clock.instant();
        if (changed) {
            refuseDuplicate(userId, fields, id);
            records.update(userId, id, fields, now);
        }
        if (deductionsChanged) {
            records.setDeductions(userId, id, WorkPayrollJson.deductionsJson(input.deductions()), now);
        }
        return new PayRecordUpdated(view(userId, id), changed || deductionsChanged);
    }

    /**
     * Whether this request reads and writes the V45 column: true when the database has it; else false, or 503 WMSG-11
     * when the body holds a {@code deductions} object with at least one non-null known field (§6.6, §11.24).
     */
    private boolean deductionsColumn(JsonNode body) {
        if (payrollSchema.ready()) {
            return true;
        }
        JsonNode node = body == null ? null : body.get(DEDUCTIONS);
        if (node != null && node.isObject()) {
            for (String field : WorkPayrollJson.DEDUCTION_FIELDS) {
                if (WorkPayrollJson.given(node, field)) {
                    throw WorkException.notMigrated();
                }
            }
        }
        return false;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(AppUserPrincipal me, long id) {
        long userId = guard.lockMember(me);
        records.find(userId, id).orElseThrow(WorkException::payRecordNotFound);
        records.delete(userId, id);
        return new Deleted(true);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * {@code workPlaceId} (the member's, 404 WMSG-01 otherwise; archived allowed), {@code month} "yyyy-MM" in [month of
     * today − 3 years, month of today + 1 month], {@code grossYen} 0–2,000,000, {@code transportYen} / {@code netYen}
     * null or 0 … gross, {@code note} ≤ 200, {@code deductions} (after-tax contract §6.4; {@code kept} = the stored
     * ones, checked again when the key is absent); every problem at once.
     */
    private Input read(long userId, JsonNode body, RecordedDeductions kept) {
        Problems problems = new Problems();
        Long placeId = WorkInput.longValue(body, "workPlaceId", problems, PLACE_MISSING);
        if (placeId == null) {
            problems.add("workPlaceId", PLACE_MISSING);
        } else {
            places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
        }
        LocalDate today = WorkTime.today(clock);
        YearMonth month = null;
        String monthText = WorkInput.trimmed(WorkInput.text(body, "month", problems, BAD_MONTH));
        if (monthText == null) {
            problems.add("month", BAD_MONTH);
        } else {
            month = month(monthText);
            YearMonth first = YearMonth.from(today.minusYears(3));
            YearMonth last = YearMonth.from(today).plusMonths(1);
            if (month == null || month.isBefore(first) || month.isAfter(last)) {
                problems.add("month", BAD_MONTH);
            }
        }
        Long gross = WorkInput.longValue(body, "grossYen", problems, BAD_GROSS);
        if (gross == null || gross < 0 || gross > GROSS_MAX) {
            problems.add("grossYen", BAD_GROSS);
        }
        Long transport = part(body, "transportYen", gross, problems);
        Long net = part(body, "netYen", gross, problems);
        String note = WorkInput.trimmed(WorkInput.text(body, "note", problems, BAD_NOTE));
        if (note != null && WorkInput.length(note) > NOTE_MAX) {
            problems.add("note", NOTE_TOO_LONG);
        }
        boolean sent = body != null && body.has(DEDUCTIONS);
        RecordedDeductions deductions = sent ? deductions(body.get(DEDUCTIONS), problems) : kept;
        if (deductions != null && !problems.has(DEDUCTIONS) && !problems.has("grossYen")
                && !problems.has("transportYen")) {
            checkAgainstGross(deductions, gross, transport, problems);
        }
        problems.throwIfAny();
        return new Input(new PayFields(placeId, month, gross, transport, net, note), sent, deductions);
    }

    /**
     * {@code deductions}: JSON null, or an object whose seven fields are each null or a JSON integer 0 … 2,000,000
     * (key {@code deductions.<field>}); anything else "Giá trị không hợp lệ." on {@code deductions}. Null when nothing
     * is set (stored NULL). Unknown keys are ignored.
     */
    private static RecordedDeductions deductions(JsonNode node, Problems problems) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            problems.add(DEDUCTIONS, BAD_DEDUCTIONS);
            return null;
        }
        Long[] values = new Long[WorkPayrollJson.DEDUCTION_FIELDS.length];
        boolean valid = true;
        for (int i = 0; i < values.length; i++) {
            String field = WorkPayrollJson.DEDUCTION_FIELDS[i];
            String key = DEDUCTIONS + "." + field;
            values[i] = WorkPayrollJson.whole(node, field, 0, WorkPayrollJson.DEDUCTION_MAX, problems, key,
                    BAD_DEDUCTION);
            valid &= !problems.has(key);
        }
        if (!valid) {
            return null;   // the request is refused anyway; no sum is checked over a wrong field
        }
        RecordedDeductions d = WorkPayrollJson.deductions(values);
        return d.isEmpty() ? null : d;
    }

    /**
     * Σ (income tax, resident tax, 健康保険, 厚生年金, 雇用保険, other) ≤ gross on {@code deductions}; transport (0 when
     * null) + non-taxable other ≤ gross on {@code deductions.nontaxableOtherYen}.
     */
    private static void checkAgainstGross(RecordedDeductions d, Long gross, Long transport, Problems problems) {
        if (gross == null || gross < 0 || gross > GROSS_MAX) {
            return;
        }
        Long[] v = WorkPayrollJson.values(d);
        long withheld = 0;
        for (int i = 0; i < 6; i++) {
            withheld += v[i] == null ? 0 : v[i];
        }
        if (withheld > gross) {
            problems.add(DEDUCTIONS, DEDUCTIONS_ABOVE_GROSS);
        }
        if (d.nontaxableOtherYen() != null
                && (transport == null ? 0 : transport) + d.nontaxableOtherYen() > gross) {
            problems.add(DEDUCTIONS + ".nontaxableOtherYen", NONTAXABLE_ABOVE_GROSS);
        }
    }

    /** {@code transportYen} / {@code netYen}: null, or 0 … gross ("Không được lớn hơn tổng lương."). */
    private static Long part(JsonNode body, String field, Long gross, Problems problems) {
        Long value = WorkInput.longValue(body, field, problems, ABOVE_GROSS);
        if (value != null && (value < 0 || gross != null && gross >= 0 && gross <= GROSS_MAX && value > gross)) {
            problems.add(field, ABOVE_GROSS);
        }
        return value;
    }

    private static YearMonth month(String text) {
        if (!text.matches("\\d{4}-\\d{2}")) {
            return null;
        }
        try {
            return YearMonth.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** WMSG-16 when the place already has a record for the month (another one when updating). */
    private void refuseDuplicate(long userId, PayFields fields, long exceptId) {
        records.findAt(userId, fields.placeId(), fields.month()).filter(other -> other.id() != exceptId)
                .ifPresent(other -> {
                    throw WorkException.payRecordExists(other.month(), other.placeName(), other.id());
                });
    }

    private PayRecord view(long userId, long id) {
        PayRow row = records.find(userId, id, payrollSchema.ready()).orElseThrow(WorkException::payRecordNotFound);
        YearMonth month = row.month();
        Instant now = clock.instant();
        RuleBook rules = evaluator.ruleBook();
        Reports reports = income.reports(userId, month.atDay(1), month.atEndOfMonth(),
                new WageTable(wageRows.list(userId)), rules, now);
        return view(row, reports.actual());
    }

    /** The record with the estimate of its month and place from the worked shifts. */
    private static PayRecord view(PayRow row, IncomeReport actual) {
        List<IncomeLine> lines = actual.lines().stream()
                .filter(l -> l.month().equals(row.month()) && l.placeId() == row.placeId()).toList();
        IncomeLine sum = IncomeReport.sum(lines);
        PayEstimate estimate = new PayEstimate(sum.grossYen(), sum.transportYen(), sum.minutesWithoutWage(),
                sum.shifts());
        return new PayRecord(row.id(), row.placeId(), row.placeName(), row.colorIndex(), row.month().toString(),
                row.grossYen(), row.transportYen(), row.netYen(), row.note(), estimate,
                row.grossYen() - estimate.grossYen(), deductions(row.deductions()));
    }

    /** The JSON of a record's deductions; null when none. */
    static PayDeductions deductions(RecordedDeductions d) {
        return d == null ? null : new PayDeductions(d.incomeTaxYen(), d.residentTaxYen(), d.healthInsuranceYen(),
                d.pensionYen(), d.employmentInsuranceYen(), d.otherYen(), d.nontaxableOtherYen());
    }
}
