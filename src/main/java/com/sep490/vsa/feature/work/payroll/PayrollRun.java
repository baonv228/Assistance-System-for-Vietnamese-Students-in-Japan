package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.income.IncomeReport;
import com.sep490.vsa.feature.work.rules.RuleBook;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * One run of {@link PayrollCalculator#compute} (contract §2 and §11). Spring-free, integer yen, no I/O, nothing logged.
 * <p>
 * Reading of the settings (§11.2, §11.10): a place of the member = a key of {@code placeNames}; a place missing from
 * {@code places} reads {@link PlacePayroll#EMPTY}; an offset outside 0…2 or a dependents count outside 0…7 reads as not
 * declared. A place P "has a source of its own" when its {@code paySourcePlaceId} names another place of the member;
 * the source of P is that place when it has no source of its own, else P itself (never a chain).
 */
final class PayrollRun {

    static final String BASIS_ESTIMATE = "ESTIMATE";
    static final String BASIS_RECORDED = "RECORDED";
    static final String BASIS_MIXED = "MIXED";
    static final String SOURCE_TABLE = "TABLE";
    static final String SOURCE_SETTINGS = "SETTINGS";
    static final String SOURCE_RECORDED = "RECORDED";
    static final String SOURCE_MEMBER = "MEMBER";

    /** Status order of a month (§2.6): UNSUPPORTED &gt; INCOMPLETE &gt; COMPLETE &gt; NO_INCOME. */
    private static final List<Payroll.Status> WORST_LAST = List.of(Payroll.Status.NO_INCOME, Payroll.Status.COMPLETE,
            Payroll.Status.INCOMPLETE, Payroll.Status.UNSUPPORTED);

    /** The five items a payer may withhold besides the tax (§2.5), in the order of the slip's lines. */
    private enum Item {
        RESIDENT_TAX(PayrollTexts.LINE_RESIDENT_TAX, PayrollTexts.RESIDENT_TAX_UNKNOWN, PlacePayroll::residentTax,
                RecordedDeductions::residentTaxYen),
        HEALTH_INSURANCE(PayrollTexts.LINE_HEALTH_INSURANCE, PayrollTexts.HEALTH_INSURANCE_UNKNOWN,
                PlacePayroll::healthInsurance, RecordedDeductions::healthInsuranceYen),
        PENSION_INSURANCE(PayrollTexts.LINE_PENSION_INSURANCE, PayrollTexts.PENSION_INSURANCE_UNKNOWN,
                PlacePayroll::pensionInsurance, RecordedDeductions::pensionYen),
        EMPLOYMENT_INSURANCE(PayrollTexts.LINE_EMPLOYMENT_INSURANCE, PayrollTexts.EMPLOYMENT_INSURANCE_UNKNOWN,
                PlacePayroll::employmentInsurance, RecordedDeductions::employmentInsuranceYen),
        OTHER(PayrollTexts.LINE_OTHER, PayrollTexts.OTHER_DEDUCTION_UNKNOWN, PlacePayroll::otherDeduction,
                RecordedDeductions::otherYen);

        final String code;
        final String unknownReason;
        final Function<PlacePayroll, Deduction> setting;
        final Function<RecordedDeductions, Long> recorded;

        Item(String code, String unknownReason, Function<PlacePayroll, Deduction> setting,
             Function<RecordedDeductions, Long> recorded) {
            this.code = code;
            this.unknownReason = unknownReason;
            this.setting = setting;
            this.recorded = recorded;
        }

        boolean insurance() {
            return this == HEALTH_INSURANCE || this == PENSION_INSURANCE || this == EMPLOYMENT_INSURANCE;
        }
    }

    /** One (work month, place) with its estimate lines and pay records (§2.2.1). */
    private static final class Part {
        final YearMonth workMonth;
        final long placeId;
        final List<IncomeLine> lines = new ArrayList<>();
        final List<RecordedPay> records = new ArrayList<>();

        Part(YearMonth workMonth, long placeId) {
            this.workMonth = workMonth;
            this.placeId = placeId;
        }

        boolean recorded() {
            return !records.isEmpty();
        }

        IncomeLine estimate() {
            return lines.size() == 1 ? lines.get(0) : IncomeReport.sum(lines);
        }
    }

    private final int year;
    private final List<IncomeLine> lines;
    private final List<RecordedPay> records;
    private final Map<Long, PlacePayroll> places;
    private final Map<Long, String> names;
    private final MemberTax member;
    private final WithholdingTables tables;
    private final RuleBook rules;
    private final Map<Long, PlacePayroll> settingsCache = new HashMap<>();
    private final boolean multipleKou;

    PayrollRun(PayrollRequest request) {
        Objects.requireNonNull(request, "request");
        this.tables = Objects.requireNonNull(request.tables(), "tables");
        this.rules = Objects.requireNonNull(request.rules(), "rules");
        this.year = request.year();
        this.lines = request.lines() == null ? List.of() : request.lines();
        this.records = request.records() == null ? List.of() : request.records();
        this.places = request.places() == null ? Map.of() : request.places();
        this.names = request.placeNames() == null ? Map.of() : request.placeNames();
        this.member = request.member() == null ? MemberTax.EMPTY : request.member();
        this.multipleKou = kouSources() >= 2;
    }

    Payroll.Year compute() {
        // pay month → source place → parts
        Map<YearMonth, Map<Long, List<Part>>> slips = new TreeMap<>();
        for (Part part : parts()) {
            long source = sourceOf(part.placeId);
            Integer offset = settings(source).payMonthOffset();
            YearMonth payMonth = part.workMonth.plusMonths(offset == null ? 0 : offset);
            if (payMonth.getYear() != year) {
                continue;
            }
            slips.computeIfAbsent(payMonth, k -> new TreeMap<>()).computeIfAbsent(source, k -> new ArrayList<>())
                    .add(part);
        }
        Optional<WithholdingTable> table = tables.forYear(year);
        Payroll.Dataset dataset = table.map(t -> new Payroll.Dataset(t.taxYear(), t.version(), t.titleJa(),
                t.labelVi(), t.sourceUrl(), t.verifiedOn())).orElse(null);
        List<Payroll.Month> months = new ArrayList<>(12);
        for (int m = 1; m <= 12; m++) {
            YearMonth payMonth = YearMonth.of(year, m);
            List<Payroll.Slip> monthSlips = new ArrayList<>();
            slips.getOrDefault(payMonth, Map.of())
                    .forEach((source, parts) -> monthSlips.add(slip(payMonth, source, parts, table)));
            monthSlips.sort(Comparator.comparing(Payroll.Slip::sourceName, String.CASE_INSENSITIVE_ORDER)
                    .thenComparingLong(Payroll.Slip::sourcePlaceId));
            months.add(new Payroll.Month(payMonth.toString(), year, dataset, List.copyOf(monthSlips),
                    summary(monthSlips)));
        }
        return new Payroll.Year(year, List.copyOf(months), separatelyPaid(), PayrollTexts.NOTES);
    }

    // ------------------------------------------------------------------ places, sources, settings

    /** The place's settings with out-of-range values read as not declared (§11.10). */
    private PlacePayroll settings(long placeId) {
        return settingsCache.computeIfAbsent(placeId, id -> {
            PlacePayroll raw = places.get(id);
            if (raw == null) {
                return PlacePayroll.EMPTY;
            }
            Integer offset = raw.payMonthOffset();
            if (offset != null && (offset < 0 || offset > 2)) {
                offset = null;
            }
            Integer dependents = raw.dependents();
            if (dependents != null && (dependents < 0 || dependents > WithholdingTable.MAX_COUNT)) {
                dependents = null;
            }
            return new PlacePayroll(raw.paySourcePlaceId(), raw.payPeriod(), offset, raw.withholdingColumn(),
                    dependents, raw.workingStudent(), raw.residentTax(), raw.healthInsurance(),
                    raw.pensionInsurance(), raw.employmentInsurance(), raw.otherDeduction());
        });
    }

    /** True when the place's paySourcePlaceId names another place of the member. */
    private boolean hasOwnSource(long placeId) {
        Long pointer = settings(placeId).paySourcePlaceId();
        return pointer != null && pointer != placeId && names.containsKey(pointer);
    }

    /** §2.2.2 / §11.2: the named place when it has no source of its own, else the place itself (no chain). */
    private long sourceOf(long placeId) {
        if (!hasOwnSource(placeId)) {
            return placeId;
        }
        long pointer = settings(placeId).paySourcePlaceId();
        return hasOwnSource(pointer) ? placeId : pointer;
    }

    /** §11.4: places of the member that are their own source and whose column is 甲. */
    private long kouSources() {
        return names.keySet().stream()
                .filter(Objects::nonNull)
                .filter(id -> sourceOf(id) == id && settings(id).withholdingColumn() == WithholdingColumn.KOU)
                .count();
    }

    private String nameOf(long placeId) {
        String name = names.get(placeId);
        return name == null ? "#" + placeId : name;
    }

    /** Every (work month, place) with an estimate line or a pay record (§2.2.1). */
    private List<Part> parts() {
        Map<String, Part> parts = new TreeMap<>();
        for (IncomeLine line : lines) {
            if (line != null && line.month() != null) {
                part(parts, line.month(), line.placeId()).lines.add(line);
            }
        }
        for (RecordedPay record : records) {
            if (record != null && record.workMonth() != null) {
                part(parts, record.workMonth(), record.placeId()).records.add(record);
            }
        }
        return new ArrayList<>(parts.values());
    }

    private static Part part(Map<String, Part> parts, YearMonth month, long placeId) {
        return parts.computeIfAbsent(month + ":" + placeId, k -> new Part(month, placeId));
    }

    // ------------------------------------------------------------------ one slip (§2.3 – §2.5, §2.8)

    private Payroll.Slip slip(YearMonth payMonth, long sourceId, List<Part> parts, Optional<WithholdingTable> table) {
        PlacePayroll s = settings(sourceId);
        List<RecordedPay> slipRecords = new ArrayList<>();
        long gross = 0;
        long transport = 0;
        int recordedParts = 0;
        boolean noWage = false;
        for (Part part : parts) {
            if (part.recorded()) {
                // §2.2.5: the record replaces the estimate of this (work month, place).
                recordedParts++;
                for (RecordedPay record : part.records) {
                    slipRecords.add(record);
                    gross = Math.addExact(gross, record.grossYen());
                    transport = Math.addExact(transport, orZero(record.transportYen()));
                }
            } else {
                IncomeLine estimate = part.estimate();
                gross = Math.addExact(gross, estimate.grossYen());
                transport = Math.addExact(transport, estimate.transportYen());
                noWage |= estimate.minutesWithoutWage() > 0; // §11.5: only when the estimate is used
            }
        }
        String basis = recordedParts == 0 ? BASIS_ESTIMATE
                : recordedParts == parts.size() ? BASIS_RECORDED : BASIS_MIXED;

        // §2.3, §11.11: the commuting cap of the pay month; other non-taxable pay only from the records.
        long cap = rules.amountAt(RuleBook.COMMUTE_NONTAX, payMonth.atDay(1)).map(Integer::longValue).orElse(0L);
        long nontaxableOther = 0;
        for (RecordedPay record : slipRecords) {
            if (record.deductions() != null) {
                nontaxableOther = Math.addExact(nontaxableOther, positive(record.deductions().nontaxableOtherYen()));
            }
        }
        long nonTaxable = Math.max(0, Math.min(gross, Math.addExact(Math.min(transport, cap), nontaxableOther)));
        long taxable = gross - nonTaxable;

        List<Payroll.Line> itemLines = new ArrayList<>(Item.values().length);
        List<String> unknownItems = new ArrayList<>();
        Long socialInsurance = 0L;
        for (Item item : Item.values()) {
            Payroll.Line line = resolve(item, s, slipRecords);
            itemLines.add(line);
            if (line.state() == Payroll.LineState.UNKNOWN) {
                unknownItems.add(item.unknownReason);
            }
            if (item.insurance()) {
                socialInsurance = line.state() == Payroll.LineState.UNKNOWN || socialInsurance == null ? null
                        : Math.addExact(socialInsurance, orZero(line.yen()));
            }
        }
        Long base = null;
        boolean clamped = false;
        if (socialInsurance != null) {
            long raw = taxable - socialInsurance;
            clamped = raw < 0;
            base = Math.max(0, raw);
        }

        // §2.4 checks, all collected in the row order of the table (§11.6).
        TaxResidency residency = member.residency();
        WithholdingColumn column = s.withholdingColumn();
        boolean kou = column == WithholdingColumn.KOU;
        Integer count = kou && s.dependents() != null && s.workingStudent() != null
                ? s.dependents() + (s.workingStudent() ? 1 : 0) : null;
        boolean tooMany = count != null && count > WithholdingTable.MAX_COUNT;
        List<String> codes = new ArrayList<>();
        if (residency == null) {
            codes.add(PayrollTexts.RESIDENCY_UNKNOWN);
        }
        if (residency == TaxResidency.NON_RESIDENT) {
            codes.add(PayrollTexts.NON_RESIDENT);
        }
        if (s.payPeriod() == null) {
            codes.add(PayrollTexts.PAY_PERIOD_UNKNOWN);
        }
        if (s.payPeriod() == PayPeriod.OTHER) {
            codes.add(PayrollTexts.PAY_PERIOD_OTHER);
        }
        if (table.isEmpty()) {
            codes.add(PayrollTexts.NO_TABLE);
        }
        if (column == null) {
            codes.add(PayrollTexts.COLUMN_UNKNOWN);
        }
        if (kou && s.dependents() == null) {
            codes.add(PayrollTexts.DEPENDENTS_UNKNOWN);
        }
        if (kou && s.workingStudent() == null) {
            codes.add(PayrollTexts.WORKING_STUDENT_UNKNOWN);
        }
        codes.addAll(unknownItems);
        WithholdingResult result = null;
        boolean canLookUp = residency == TaxResidency.RESIDENT && s.payPeriod() == PayPeriod.MONTHLY
                && table.isPresent() && column != null && (!kou || count != null) && !tooMany && base != null;
        if (canLookUp) {
            result = WithholdingTaxCalculator.compute(table.get(), column, kou ? count : 0, base);
            if (result.outcome() == WithholdingResult.Outcome.ABOVE_TABLE) {
                codes.add(PayrollTexts.ABOVE_TABLE);
            }
        }
        if (tooMany) {
            // §11.28: a settings problem, reported even when the lookup cannot run; the lookup never runs with it.
            codes.add(PayrollTexts.TOO_MANY_DEPENDENTS);
        }

        String taxLabel = PayrollTexts.lineLabel(PayrollTexts.LINE_WITHHOLDING_TAX,
                table.map(WithholdingTable::labelVi).orElse(null));
        boolean unsupported = codes.stream().anyMatch(PayrollTexts.UNSUPPORTED_REASONS::contains);
        Payroll.Withholding withholding;
        if (result != null && result.taxYen() != null) {
            long tax = result.taxYen();
            withholding = new Payroll.Withholding(tax > 0 ? Payroll.LineState.AMOUNT : Payroll.LineState.NONE, tax,
                    result.rowLower(), result.rowUpper(), result.outcome().name(), taxLabel);
        } else {
            withholding = new Payroll.Withholding(unsupported ? Payroll.LineState.UNSUPPORTED
                    : Payroll.LineState.UNKNOWN, null, null, null, null, taxLabel);
        }

        Payroll.Status status;
        if (gross == 0) {
            status = Payroll.Status.NO_INCOME;
        } else if (unsupported) {
            status = Payroll.Status.UNSUPPORTED;
        } else if (!codes.isEmpty()) {
            status = Payroll.Status.INCOMPLETE;
        } else {
            status = Payroll.Status.COMPLETE;
        }

        List<Payroll.Line> allLines = new ArrayList<>(6);
        Long total;
        Long net;
        List<Payroll.Message> reasons;
        if (status == Payroll.Status.NO_INCOME) {
            // §11.1: nothing to withhold from; NOT_APPLICABLE lines keep their source, every other line is NONE 0.
            withholding = new Payroll.Withholding(Payroll.LineState.NONE, 0L, null, null, null, taxLabel);
            allLines.add(new Payroll.Line(PayrollTexts.LINE_WITHHOLDING_TAX, taxLabel, Payroll.LineState.NONE, 0L,
                    null));
            for (Payroll.Line line : itemLines) {
                allLines.add(line.state() == Payroll.LineState.NOT_APPLICABLE ? line
                        : new Payroll.Line(line.code(), line.label(), Payroll.LineState.NONE, 0L, null));
            }
            socialInsurance = 0L;
            base = 0L;
            clamped = false;
            total = 0L;
            net = 0L;
            reasons = List.of();
        } else {
            allLines.add(new Payroll.Line(PayrollTexts.LINE_WITHHOLDING_TAX, taxLabel, withholding.state(),
                    withholding.yen(), withholding.yen() == null ? null : SOURCE_TABLE));
            allLines.addAll(itemLines);
            total = total(allLines);
            net = status == Payroll.Status.COMPLETE ? gross - total : null;
            List<Payroll.Message> messages = new ArrayList<>(codes.size());
            for (String code : codes) {
                messages.add(PayrollTexts.reason(code, payMonth.getYear()));
            }
            reasons = List.copyOf(messages);
        }

        List<Payroll.Message> warnings = new ArrayList<>();
        if (s.payMonthOffset() == null) {
            warnings.add(PayrollTexts.warning(PayrollTexts.PAY_MONTH_ASSUMED));
        }
        if (kou && multipleKou) {
            warnings.add(PayrollTexts.warning(PayrollTexts.MULTIPLE_KOU));
        }
        if (noWage) {
            warnings.add(PayrollTexts.warning(PayrollTexts.NO_WAGE));
        }
        if (clamped) {
            warnings.add(PayrollTexts.warning(PayrollTexts.BASE_CLAMPED));
        }
        if (net != null && net < 0) {
            warnings.add(PayrollTexts.warning(PayrollTexts.NEGATIVE_NET));
        }

        Payroll.SlipSettings slipSettings = new Payroll.SlipSettings(residency == null ? null : residency.name(),
                s.payPeriod() == null ? null : s.payPeriod().name(), s.payMonthOffset(), s.payMonthOffset() == null,
                column == null ? null : column.name(), s.dependents(), s.workingStudent(), count);

        Set<String> workMonths = new TreeSet<>();
        for (Part part : parts) {
            workMonths.add(part.workMonth.toString());
        }
        return new Payroll.Slip(sourceId, nameOf(sourceId), placesOf(sourceId, parts), List.copyOf(workMonths), basis,
                status, reasons, slipSettings, gross, transport, nonTaxable, taxable, socialInsurance, base,
                withholding, List.copyOf(allLines), total, net, recorded(slipRecords), List.copyOf(warnings));
    }

    /** §2.5: recorded → place setting → (resident tax) the member → UNKNOWN. */
    private Payroll.Line resolve(Item item, PlacePayroll s, List<RecordedPay> slipRecords) {
        String label = PayrollTexts.lineLabel(item.code, null);
        Long recorded = null;
        for (RecordedPay record : slipRecords) {
            Long value = record.deductions() == null ? null : item.recorded.apply(record.deductions());
            if (value != null && value >= 0) {
                recorded = recorded == null ? value : Math.addExact(recorded, value);
            }
        }
        if (recorded != null) {
            return amount(item.code, label, recorded, SOURCE_RECORDED);
        }
        Deduction setting = item.setting.apply(s);
        if (setting.mode() == DeductionMode.DEDUCTED) {
            Long monthly = setting.monthlyYen();
            if (monthly != null && monthly >= 0) {
                return amount(item.code, label, monthly, SOURCE_SETTINGS);
            }
            // A DEDUCTED item without an amount cannot be stored; read defensively as not declared.
            return new Payroll.Line(item.code, label, Payroll.LineState.UNKNOWN, null, null);
        }
        if (setting.mode() == DeductionMode.NOT_APPLICABLE) {
            return new Payroll.Line(item.code, label, Payroll.LineState.NOT_APPLICABLE, null, SOURCE_SETTINGS);
        }
        if (item == Item.RESIDENT_TAX && member.residentTax() == ResidentTaxStatus.NOT_YET) {
            return new Payroll.Line(item.code, label, Payroll.LineState.NONE, 0L, SOURCE_MEMBER);
        }
        if (item == Item.RESIDENT_TAX && member.residentTax() == ResidentTaxStatus.SEPARATE) {
            return new Payroll.Line(item.code, label, Payroll.LineState.NOT_APPLICABLE, null, SOURCE_MEMBER);
        }
        return new Payroll.Line(item.code, label, Payroll.LineState.UNKNOWN, null, null);
    }

    private static Payroll.Line amount(String code, String label, long yen, String source) {
        return new Payroll.Line(code, label, yen > 0 ? Payroll.LineState.AMOUNT : Payroll.LineState.NONE, yen,
                source);
    }

    /** Σ of the 6 lines (NOT_APPLICABLE = 0) when every line is AMOUNT, NONE or NOT_APPLICABLE, else null. */
    private static Long total(List<Payroll.Line> lines) {
        long total = 0;
        for (Payroll.Line line : lines) {
            switch (line.state()) {
                case AMOUNT, NONE -> total = Math.addExact(total, line.yen());
                case NOT_APPLICABLE -> {
                }
                default -> {
                    return null;
                }
            }
        }
        return total;
    }

    /** §2.9 / §11.3 / §11.34: the source first (even without a part of its own), then by name, then by id. */
    private List<Payroll.PlaceRef> placesOf(long sourceId, List<Part> parts) {
        Set<Long> others = new LinkedHashSet<>();
        for (Part part : parts) {
            if (part.placeId != sourceId) {
                others.add(part.placeId);
            }
        }
        List<Payroll.PlaceRef> rest = new ArrayList<>();
        for (long id : others) {
            rest.add(new Payroll.PlaceRef(id, nameOf(id)));
        }
        rest.sort(Comparator.comparing(Payroll.PlaceRef::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(Payroll.PlaceRef::id));
        List<Payroll.PlaceRef> all = new ArrayList<>(rest.size() + 1);
        all.add(new Payroll.PlaceRef(sourceId, nameOf(sourceId)));
        all.addAll(rest);
        return List.copyOf(all);
    }

    /**
     * The slip's pay records summed, null without any (§11.31): count and gross always; every other field is the Σ
     * only when every record of the slip has it, else null.
     */
    private static Payroll.Recorded recorded(List<RecordedPay> slipRecords) {
        if (slipRecords.isEmpty()) {
            return null;
        }
        long gross = 0;
        for (RecordedPay record : slipRecords) {
            gross = Math.addExact(gross, record.grossYen());
        }
        return new Payroll.Recorded(slipRecords.size(), gross,
                sumOfEvery(slipRecords, RecordedPay::transportYen),
                sumOfEvery(slipRecords, RecordedPay::netYen),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::incomeTaxYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::residentTaxYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::healthInsuranceYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::pensionYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::employmentInsuranceYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::otherYen)),
                sumOfEvery(slipRecords, deduction(RecordedDeductions::nontaxableOtherYen)));
    }

    private static Function<RecordedPay, Long> deduction(Function<RecordedDeductions, Long> field) {
        return record -> record.deductions() == null ? null : field.apply(record.deductions());
    }

    private static <T> Long sumOfEvery(List<T> items, Function<T, Long> field) {
        long sum = 0;
        for (T item : items) {
            Long value = field.apply(item);
            if (value == null) {
                return null;
            }
            sum = Math.addExact(sum, value);
        }
        return sum;
    }

    // ------------------------------------------------------------------ month summary (§2.6, §11.7, §11.31)

    private static Payroll.Summary summary(List<Payroll.Slip> slips) {
        if (slips.isEmpty()) {
            return new Payroll.Summary(Payroll.Status.NO_INCOME, 0, 0L, 0L, 0L, null, 0);
        }
        Payroll.Status status = Payroll.Status.NO_INCOME;
        long gross = 0;
        for (Payroll.Slip slip : slips) {
            if (WORST_LAST.indexOf(slip.status()) > WORST_LAST.indexOf(status)) {
                status = slip.status();
            }
            gross = Math.addExact(gross, slip.grossYen());
        }
        Long net = slips.stream().allMatch(s -> s.status() == Payroll.Status.COMPLETE
                || s.status() == Payroll.Status.NO_INCOME) ? sumOfEvery(slips, Payroll.Slip::netEstimateYen) : null;
        return new Payroll.Summary(status, gross, sumOfEvery(slips, s -> s.withholding().yen()),
                sumOfEvery(slips, Payroll.Slip::totalDeductionsYen), net,
                sumOfEvery(slips, s -> s.recorded() == null ? null : s.recorded().netYen()), slips.size());
    }

    // ------------------------------------------------------------------ separately paid (§2.7, §11.8)

    private List<Payroll.SeparateItem> separatelyPaid() {
        return List.of(residentTaxItem(),
                insuranceItem(PayrollTexts.SEPARATE_NATIONAL_HEALTH_INSURANCE, member.nationalHealthInsurance()),
                insuranceItem(PayrollTexts.SEPARATE_NATIONAL_PENSION, member.nationalPension()));
    }

    private Payroll.SeparateItem residentTaxItem() {
        String code = PayrollTexts.SEPARATE_RESIDENT_TAX;
        String label = PayrollTexts.separateLabel(code);
        ResidentTaxStatus status = member.residentTax();
        if (status == null) {
            return new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_UNKNOWN, null, null);
        }
        return switch (status) {
            case SEPARATE -> new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_SEPARATE,
                    nonNegative(member.residentTaxSeparateYen()), PayrollTexts.PER_INSTALLMENT);
            case PAYROLL -> new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_PAYROLL, null, null);
            case NOT_YET -> new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_NONE, null, null);
        };
    }

    private static Payroll.SeparateItem insuranceItem(String code, SeparateCost cost) {
        String label = PayrollTexts.separateLabel(code);
        SeparateStatus status = cost == null ? null : cost.status();
        if (status == null) {
            return new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_UNKNOWN, null, null);
        }
        return switch (status) {
            case PAID_SEPARATELY -> new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_SEPARATE,
                    nonNegative(cost.monthlyYen()), PayrollTexts.PER_MONTH);
            case EXEMPTED_OR_DEFERRED -> new Payroll.SeparateItem(code, label, PayrollTexts.SEPARATE_STATE_DEFERRED,
                    null, null);
            case NOT_APPLICABLE -> new Payroll.SeparateItem(code, label,
                    PayrollTexts.SEPARATE_STATE_NOT_APPLICABLE, null, null);
        };
    }

    // ------------------------------------------------------------------ small helpers

    private static long orZero(Long yen) {
        return yen == null ? 0 : yen;
    }

    /** A recorded amount that counts: null or negative counts 0 (stored values are 0 … 2,000,000). */
    private static long positive(Long yen) {
        return yen == null || yen < 0 ? 0 : yen;
    }

    private static Long nonNegative(Long yen) {
        return yen == null || yen < 0 ? null : yen;
    }
}
