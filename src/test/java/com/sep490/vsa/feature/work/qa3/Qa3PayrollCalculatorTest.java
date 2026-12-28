package com.sep490.vsa.feature.work.qa3;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.payroll.Deduction;
import com.sep490.vsa.feature.work.payroll.DeductionMode;
import com.sep490.vsa.feature.work.payroll.MemberTax;
import com.sep490.vsa.feature.work.payroll.PayPeriod;
import com.sep490.vsa.feature.work.payroll.Payroll;
import com.sep490.vsa.feature.work.payroll.PayrollCalculator;
import com.sep490.vsa.feature.work.payroll.PayrollRequest;
import com.sep490.vsa.feature.work.payroll.PlacePayroll;
import com.sep490.vsa.feature.work.payroll.RecordedDeductions;
import com.sep490.vsa.feature.work.payroll.RecordedPay;
import com.sep490.vsa.feature.work.payroll.ResidentTaxStatus;
import com.sep490.vsa.feature.work.payroll.SeparateCost;
import com.sep490.vsa.feature.work.payroll.SeparateStatus;
import com.sep490.vsa.feature.work.payroll.TaxResidency;
import com.sep490.vsa.feature.work.payroll.WithholdingColumn;
import com.sep490.vsa.feature.work.payroll.WithholdingTables;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.sep490.vsa.feature.work.payroll.Payroll.LineState.AMOUNT;
import static com.sep490.vsa.feature.work.payroll.Payroll.LineState.NONE;
import static com.sep490.vsa.feature.work.payroll.Payroll.LineState.NOT_APPLICABLE;
import static com.sep490.vsa.feature.work.payroll.Payroll.LineState.UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.Payroll.LineState.UNSUPPORTED;
import static com.sep490.vsa.feature.work.payroll.Payroll.Status.COMPLETE;
import static com.sep490.vsa.feature.work.payroll.Payroll.Status.INCOMPLETE;
import static com.sep490.vsa.feature.work.payroll.Payroll.Status.NO_INCOME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of {@link PayrollCalculator} (contract §2, §7, §11), black box from the contract only. Spring-free:
 * the requests are built by hand, the tables are the shipped ones ({@link WithholdingTables#fromClasspath()}), the rule
 * book is {@link RuleBook#defaults()} (COMMUTE_NONTAX 150,000 yen a month) unless a test says otherwise.
 * <p>
 * Expected taxes are official cells of the 国税庁 月額表 (2026 = 令和8年分, 2027 = 令和9年分) quoted by the contract
 * (§9, analysis §4.1 / §4.2); the row is named next to each value. Every other number is the contract's arithmetic on
 * them (§2.3). The test names start with the TC of the requirement or the § they enforce.
 */
class Qa3PayrollCalculatorTest {

    // ---------------------------------------------------------------- places and settings

    static final long A = 11;
    static final long B = 12;
    static final long C = 13;
    static final long D = 14;
    static final long E = 15;
    static final long F = 16;
    /** Names chosen so that a case-sensitive sort would give another order ('B' < 'a' < 'c' in UTF-16). */
    static final Map<Long, String> NAMES = Map.of(A, "a quán", B, "B quán", C, "c quán", D, "D quán", E, "e quán",
            F, "F quán");

    static final Deduction NA = new Deduction(DeductionMode.NOT_APPLICABLE, null);
    static final Deduction UNKNOWN_ITEM = new Deduction(null, null);

    static Deduction deducted(long yen) {
        return new Deduction(DeductionMode.DEDUCTED, yen);
    }

    /** A mutable builder of {@link PlacePayroll}; defaults = a complete monthly 甲 0-person payer with nothing else withheld. */
    static final class P {
        Long source;
        PayPeriod period = PayPeriod.MONTHLY;
        Integer offset = 0;
        WithholdingColumn column = WithholdingColumn.KOU;
        Integer dependents = 0;
        Boolean student = false;
        Deduction resident = NA;
        Deduction health = NA;
        Deduction pension = NA;
        Deduction employment = NA;
        Deduction other = NA;

        static P kou(int dependents, boolean student) {
            P p = new P();
            p.dependents = dependents;
            p.student = student;
            return p;
        }

        static P otsu() {
            P p = new P();
            p.column = WithholdingColumn.OTSU;
            p.dependents = null;
            p.student = null;
            return p;
        }

        P source(Long id) { source = id; return this; }
        P period(PayPeriod v) { period = v; return this; }
        P offset(Integer v) { offset = v; return this; }
        P column(WithholdingColumn v) { column = v; return this; }
        P dependents(Integer v) { dependents = v; return this; }
        P student(Boolean v) { student = v; return this; }
        P resident(Deduction v) { resident = v; return this; }
        P health(Deduction v) { health = v; return this; }
        P pension(Deduction v) { pension = v; return this; }
        P employment(Deduction v) { employment = v; return this; }
        P other(Deduction v) { other = v; return this; }

        PlacePayroll build() {
            return new PlacePayroll(source, period, offset, column, dependents, student, resident, health, pension,
                    employment, other);
        }
    }

    static final SeparateCost SEP_NA = new SeparateCost(SeparateStatus.NOT_APPLICABLE, null);
    /** A resident with no resident tax yet and no national insurance to list: nothing of the member is unknown. */
    static final MemberTax RESIDENT = new MemberTax(TaxResidency.RESIDENT, ResidentTaxStatus.NOT_YET, null, SEP_NA,
            SEP_NA);

    static MemberTax member(TaxResidency residency, ResidentTaxStatus resident, Long separateYen) {
        return new MemberTax(residency, resident, separateYen, SEP_NA, SEP_NA);
    }

    // ---------------------------------------------------------------- inputs

    /** An estimate line: base pay, commuting pay, minutes without a wage. */
    static IncomeLine est(String month, long place, long base, long transport, int minutesWithoutWage) {
        return new IncomeLine(YearMonth.parse(month), place, 1, 60, 0, 0, 1, minutesWithoutWage, false, base, 0, 0,
                transport);
    }

    static IncomeLine est(String month, long place, long base) {
        return est(month, place, base, 0, 0);
    }

    static long nextRecordId = 1000;

    static RecordedPay rec(String month, long place, long gross, Long transport, Long net, RecordedDeductions d) {
        return new RecordedPay(nextRecordId++, YearMonth.parse(month), place, gross, transport, net, d);
    }

    static RecordedPay rec(String month, long place, long gross) {
        return rec(month, place, gross, null, null, null);
    }

    static RecordedDeductions ded(Long incomeTax, Long resident, Long health, Long pension, Long employment,
                                  Long other, Long nontaxableOther) {
        return new RecordedDeductions(incomeTax, resident, health, pension, employment, other, nontaxableOther);
    }

    /** A request builder: the lines and records outside the year's work months are left out (PayrollRequest javadoc). */
    static final class Run {
        final List<IncomeLine> lines = new ArrayList<>();
        final List<RecordedPay> records = new ArrayList<>();
        final Map<Long, PlacePayroll> places = new HashMap<>();
        final Map<Long, String> names = new LinkedHashMap<>(NAMES);
        MemberTax member = RESIDENT;
        RuleBook rules = RuleBook.defaults();

        Run line(IncomeLine line) { lines.add(line); return this; }
        Run record(RecordedPay record) { records.add(record); return this; }
        Run place(long id, P p) { places.put(id, p.build()); return this; }
        Run member(MemberTax m) { member = m; return this; }
        Run rules(RuleBook r) { rules = r; return this; }
        Run name(long id, String name) { names.put(id, name); return this; }

        Payroll.Year year(int year) {
            YearMonth first = YearMonth.of(year - 1, 11);
            YearMonth last = YearMonth.of(year, 12);
            List<IncomeLine> l = lines.stream()
                    .filter(x -> !x.month().isBefore(first) && !x.month().isAfter(last)).toList();
            List<RecordedPay> r = records.stream()
                    .filter(x -> !x.workMonth().isBefore(first) && !x.workMonth().isAfter(last)).toList();
            return PayrollCalculator.compute(new PayrollRequest(year, l, r, places, names, member,
                    WithholdingTables.fromClasspath(), rules));
        }
    }

    // ---------------------------------------------------------------- lookups

    static Payroll.Month month(Payroll.Year year, String payMonth) {
        return year.months().stream().filter(m -> m.payMonth().equals(payMonth)).findFirst()
                .orElseThrow(() -> new AssertionError("no month " + payMonth));
    }

    static Payroll.Slip slip(Payroll.Year year, String payMonth, long source) {
        return month(year, payMonth).slips().stream().filter(s -> s.sourcePlaceId() == source).findFirst()
                .orElseThrow(() -> new AssertionError("no slip of " + source + " in " + payMonth + ": "
                        + month(year, payMonth).slips()));
    }

    static Payroll.Line line(Payroll.Slip slip, String code) {
        return slip.lines().stream().filter(l -> l.code().equals(code)).findFirst()
                .orElseThrow(() -> new AssertionError("no line " + code));
    }

    static List<String> codes(List<Payroll.Message> messages) {
        return messages.stream().map(Payroll.Message::code).toList();
    }

    static void assertLine(Payroll.Slip slip, String code, Payroll.LineState state, Long yen, String source) {
        Payroll.Line line = line(slip, code);
        assertThat(line.state()).as(code + " state of " + slip.sourceName()).isEqualTo(state);
        assertThat(line.yen()).as(code + " yen").isEqualTo(yen);
        assertThat(line.source()).as(code + " source").isEqualTo(source);
    }

    static void assertWithholding(Payroll.Slip slip, Payroll.LineState state, Long yen, Long lower, Long upper,
                                  String rule, String label) {
        Payroll.Withholding w = slip.withholding();
        assertThat(w.state()).as("withholding state of " + slip.sourceName()).isEqualTo(state);
        assertThat(w.yen()).as("withholding yen").isEqualTo(yen);
        assertThat(w.rowLower()).as("rowLower").isEqualTo(lower);
        assertThat(w.rowUpper()).as("rowUpper").isEqualTo(upper);
        assertThat(w.rule()).as("rule").isEqualTo(rule);
        assertThat(w.label()).as("label").isEqualTo(label);
        Payroll.Line taxLine = line(slip, "WITHHOLDING_TAX");
        assertThat(taxLine.label()).as("tax line label").isEqualTo(label);
        assertThat(taxLine.state()).as("tax line state").isEqualTo(state);
        assertThat(taxLine.yen()).as("tax line yen").isEqualTo(yen);
    }

    static void assertMessages(List<Payroll.Message> messages, Map<String, Qa3Texts.Text> texts, String... expected) {
        assertThat(codes(messages)).containsExactly(expected);
        for (Payroll.Message m : messages) {
            Qa3Texts.Text text = texts.get(m.code());
            if (text != null && !m.code().equals("NO_TABLE")) {
                assertThat(m.message()).as(m.code()).isEqualTo(text.message());
                assertThat(m.fix()).as(m.code() + " fix").isEqualTo(text.fix());
            }
        }
    }

    static void assertReasons(Payroll.Slip slip, String... expected) {
        assertMessages(slip.reasons(), Qa3Texts.REASONS, expected);
    }

    static void assertWarnings(Payroll.Slip slip, String... expected) {
        assertMessages(slip.warnings(), Qa3Texts.WARNINGS, expected);
    }

    /** Totals of a slip: total deductions and net (null = not given). */
    static void assertTotals(Payroll.Slip slip, Long total, Long net) {
        assertThat(slip.totalDeductionsYen()).as("total of " + slip.sourceName()).isEqualTo(total);
        assertThat(slip.netEstimateYen()).as("net of " + slip.sourceName()).isEqualTo(net);
    }

    /** The common case: one complete 2026 slip of A in 2026-11 with the given gross; returns it. */
    static Payroll.Slip only(Run run, String payMonth, long source, int year) {
        Payroll.Month m = month(run.year(year), payMonth);
        assertThat(m.slips()).as("slips of " + payMonth).hasSize(1);
        Payroll.Slip s = m.slips().get(0);
        assertThat(s.sourcePlaceId()).isEqualTo(source);
        return s;
    }

    // ================================================================= TC-01 / §11.1 / §11.7: no pay

    @Test
    void tc01_aYearWithoutPayHasTwelveEmptyMonthsAndTheFourNotes() {
        Payroll.Year y = new Run().year(2026);
        assertThat(y.year()).isEqualTo(2026);
        assertThat(y.months()).extracting(Payroll.Month::payMonth).containsExactly("2026-01", "2026-02", "2026-03",
                "2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12");
        for (Payroll.Month m : y.months()) {
            assertThat(m.taxYear()).isEqualTo(2026);
            assertThat(m.dataset()).as("dataset of " + m.payMonth()).isNotNull();
            assertThat(m.dataset().taxYear()).isEqualTo(2026);
            assertThat(m.dataset().labelVi()).isEqualTo(Qa3Texts.LABEL_2026);
            assertThat(m.slips()).isEmpty();
            // §11.7
            assertThat(m.summary()).isEqualTo(new Payroll.Summary(NO_INCOME, 0, 0L, 0L, 0L, null, 0));
        }
        // §7.3: always these four, in this order, fix null
        assertThat(y.notes()).extracting(Payroll.Message::code).containsExactlyElementsOf(Qa3Texts.NOTE_CODES);
        assertThat(y.notes()).extracting(Payroll.Message::message).containsExactlyElementsOf(Qa3Texts.NOTE_MESSAGES);
        assertThat(y.notes()).extracting(Payroll.Message::fix).containsOnlyNulls();
        // a member with nothing declared: the three separately paid items are UNKNOWN (§2.7, never DEFERRED by itself)
        Payroll.Year empty = new Run().member(MemberTax.EMPTY).year(2026);
        assertThat(empty.separatelyPaid()).extracting(Payroll.SeparateItem::code)
                .containsExactlyElementsOf(Qa3Texts.SEPARATE_CODES);
        for (Payroll.SeparateItem item : empty.separatelyPaid()) {
            assertThat(item).isEqualTo(new Payroll.SeparateItem(item.code(), Qa3Texts.SEPARATE_LABELS.get(item.code()),
                    "UNKNOWN", null, null));
        }
        // a year without a table: every month has a null dataset (2025, Q-07)
        assertThat(new Run().year(2025).months()).allSatisfy(m -> assertThat(m.dataset()).isNull());
    }

    @Test
    void tc01_aSlipWithoutPayIsNoIncome_11_1() {
        Run run = new Run()
                // A: nothing paid; offset not declared (PAY_MONTH_ASSUMED kept), health DEDUCTED, resident tax NOT
                // APPLICABLE, other UNKNOWN; the member's residency is unknown: none of it matters with gross 0
                .place(A, P.kou(0, false).offset(null).health(deducted(5_000)).other(UNKNOWN_ITEM))
                .record(rec("2026-11", A, 0))
                // B: shifts without a wage only (gross 0): NO_WAGE is kept
                .place(B, P.otsu())
                .line(est("2026-11", B, 0, 0, 240))
                .member(new MemberTax(null, ResidentTaxStatus.NOT_YET, null, SEP_NA, SEP_NA));
        Payroll.Year y = run.year(2026);
        Payroll.Slip a = slip(y, "2026-11", A);
        assertThat(a.status()).isEqualTo(NO_INCOME);
        assertThat(a.reasons()).isEmpty();
        assertThat(a.grossYen()).isZero();
        assertThat(a.taxableYen()).isZero();
        assertThat(a.socialInsuranceYen()).isEqualTo(0L);
        assertThat(a.withholdingBaseYen()).isEqualTo(0L);
        assertWithholding(a, NONE, 0L, null, null, null, Qa3Texts.LABEL_2026);
        assertLine(a, "WITHHOLDING_TAX", NONE, 0L, null);
        assertLine(a, "RESIDENT_TAX", NOT_APPLICABLE, null, "SETTINGS");
        assertLine(a, "HEALTH_INSURANCE", NONE, 0L, null);
        assertLine(a, "PENSION_INSURANCE", NOT_APPLICABLE, null, "SETTINGS");
        assertLine(a, "EMPLOYMENT_INSURANCE", NOT_APPLICABLE, null, "SETTINGS");
        assertLine(a, "OTHER", NONE, 0L, null);
        assertTotals(a, 0L, 0L);
        assertWarnings(a, "PAY_MONTH_ASSUMED");

        Payroll.Slip b = slip(y, "2026-11", B);
        assertThat(b.status()).isEqualTo(NO_INCOME);
        assertTotals(b, 0L, 0L);
        assertWarnings(b, "NO_WAGE");

        Payroll.Summary summary = month(y, "2026-11").summary();
        assertThat(summary.status()).isEqualTo(NO_INCOME);
        assertThat(summary.netEstimateYen()).isEqualTo(0L);
        assertThat(summary.slipCount()).isEqualTo(2);
    }

    @Test
    void noIncomeInAYearWithoutTableIsStillNoIncome_11_1() {
        Payroll.Year y = new Run().place(A, P.kou(0, false)).record(rec("2025-06", A, 0)).year(2025);
        Payroll.Slip a = slip(y, "2025-06", A);
        assertThat(a.status()).isEqualTo(NO_INCOME);
        assertThat(a.reasons()).isEmpty();
        assertWithholding(a, NONE, 0L, null, null, null, Qa3Texts.LABEL_NO_TABLE);
        assertThat(month(y, "2025-06").dataset()).isNull();
        assertTotals(a, 0L, 0L);
    }

    // ================================================================= TC-02 … TC-10, TC-19: one complete slip

    @Test
    void tc04_tc19_aCompleteKouSlipUsesTheTableAsItIs() {
        Payroll.Slip s = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026);
        assertThat(s.status()).isEqualTo(COMPLETE);
        assertThat(s.reasons()).isEmpty();
        assertThat(s.warnings()).isEmpty();
        assertThat(s.basis()).isEqualTo("ESTIMATE");
        assertThat(s.sourceName()).isEqualTo("a quán");
        assertThat(s.places()).containsExactly(new Payroll.PlaceRef(A, "a quán"));
        assertThat(s.workMonths()).containsExactly("2026-11");
        assertThat(s.settings()).isEqualTo(new Payroll.SlipSettings("RESIDENT", "MONTHLY", 0, false, "KOU", 0, false,
                0));
        assertThat(s.grossYen()).isEqualTo(150_000);
        assertThat(s.transportYen()).isZero();
        assertThat(s.nonTaxableYen()).isZero();
        assertThat(s.taxableYen()).isEqualTo(150_000);
        assertThat(s.socialInsuranceYen()).isEqualTo(0L);
        assertThat(s.withholdingBaseYen()).isEqualTo(150_000L);
        // 令和8年分 月額表 row 149,000–151,000 甲0 = 2,420; never 2,470 (× 1.021) nor 7,657 (× 5.105 %)
        assertWithholding(s, AMOUNT, 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertThat(line(s, "WITHHOLDING_TAX").source()).isEqualTo("TABLE");
        assertThat(s.lines()).extracting(Payroll.Line::code).containsExactlyElementsOf(Qa3Texts.LINE_CODES);
        for (String code : Qa3Texts.LINE_LABELS.keySet()) {
            assertThat(line(s, code).label()).as(code).isEqualTo(Qa3Texts.LINE_LABELS.get(code));
        }
        // resident tax: member NOT_YET is overridden by the place setting (§2.5 order): NOT_APPLICABLE from SETTINGS
        assertLine(s, "RESIDENT_TAX", NOT_APPLICABLE, null, "SETTINGS");
        assertTotals(s, 2_420L, 147_580L);
        assertThat(s.recorded()).isNull();
        Payroll.Summary sum = month(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000)).year(2026),
                "2026-11").summary();
        assertThat(sum).isEqualTo(new Payroll.Summary(COMPLETE, 150_000, 2_420L, 2_420L, 147_580L, null, 1));
    }

    @Test
    void tc02_tc03_belowTheFirstRowKouIsNoneNotUnknown() {
        // 2026 "105,000 円未満" 甲 0; 2027 "111,000 円未満" 甲 0
        Payroll.Slip s2026 = only(new Run().place(A, P.kou(0, false)).line(est("2026-05", A, 100_000)),
                "2026-05", A, 2026);
        assertWithholding(s2026, NONE, 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        assertThat(s2026.status()).isEqualTo(COMPLETE);
        assertTotals(s2026, 0L, 100_000L);
        Payroll.Slip s2027 = only(new Run().place(A, P.kou(0, false)).line(est("2027-05", A, 105_000)),
                "2027-05", A, 2027);
        assertWithholding(s2027, NONE, 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2027);
        assertTotals(s2027, 0L, 105_000L);
    }

    private record Case(int year, P settings, long gross, long tax, long lower, long upper, String source) {
    }

    @Test
    void tc05_tc06_tc07_officialRowsThroughWholeSlips() {
        List<Case> cases = List.of(
                new Case(2026, P.kou(0, false), 200_000, 4_340, 199_000, 201_000, "2026 199,000–201,000 甲0"),
                new Case(2026, P.otsu(), 200_000, 19_700, 199_000, 201_000, "2026 199,000–201,000 乙"),
                new Case(2026, P.kou(0, false), 300_000, 7_930, 299_000, 302_000, "2026 299,000–302,000 甲0"),
                new Case(2026, P.otsu(), 300_000, 53_600, 299_000, 302_000, "2026 299,000–302,000 乙"),
                new Case(2026, P.kou(1, false), 150_000, 810, 149_000, 151_000, "2026 149,000–151,000 甲1"),
                new Case(2026, P.otsu(), 150_000, 8_300, 149_000, 151_000, "2026 149,000–151,000 乙"),
                new Case(2026, P.kou(0, false), 105_000, 170, 105_000, 107_000, "2026 105,000–107,000 甲0"),
                new Case(2026, P.otsu(), 105_000, 3_800, 105_000, 107_000, "2026 105,000–107,000 乙"),
                new Case(2026, P.kou(2, false), 300_000, 4_700, 299_000, 302_000, "2026 299,000–302,000 甲2"),
                new Case(2027, P.kou(0, false), 150_000, 2_080, 149_000, 151_000, "2027 149,000–151,000 甲0"),
                new Case(2027, P.otsu(), 150_000, 8_100, 149_000, 151_000, "2027 149,000–151,000 乙"),
                new Case(2027, P.kou(1, false), 200_000, 2_550, 199_000, 201_000, "2027 199,000–201,000 甲1"),
                new Case(2027, P.kou(0, false), 111_000, 140, 111_000, 113_000, "2027 111,000–113,000 甲0"),
                new Case(2027, P.otsu(), 111_000, 4_000, 111_000, 113_000, "2027 111,000–113,000 乙"),
                new Case(2027, P.otsu(), 300_000, 53_200, 299_000, 302_000, "2027 299,000–302,000 乙"));
        for (Case c : cases) {
            String month = c.year() + "-03";
            Payroll.Slip s = only(new Run().place(A, c.settings()).line(est(month, A, c.gross())), month, A, c.year());
            assertThat(s.withholding().yen()).as(c.source()).isEqualTo(c.tax());
            assertThat(s.withholding().rowLower()).as(c.source()).isEqualTo(c.lower());
            assertThat(s.withholding().rowUpper()).as(c.source()).isEqualTo(c.upper());
            assertThat(s.withholding().label()).isEqualTo(c.year() == 2026 ? Qa3Texts.LABEL_2026 : Qa3Texts.LABEL_2027);
            assertTotals(s, c.tax(), c.gross() - c.tax());
            assertThat(s.settings().count()).as("count of " + c.source())
                    .isEqualTo(c.settings().column == WithholdingColumn.KOU ? c.settings().dependents : null);
        }
    }

    @Test
    void tc08_tc09_tc10_rowBoundaries() {
        long[][] cases = {
                // gross, tax, lower (−1 = below the first row) — 2026 甲0
                {104_999, 0, -1},              // below 105,000
                {105_000, 170, 105_000},       // 105,000–107,000 (以上)
                {105_001, 170, 105_000},
                {150_999, 2_420, 149_000},     // 149,000–151,000 (未満)
                {151_000, 2_520, 151_000},     // 151,000–153,000 (以上)
                {151_001, 2_520, 151_000}};
        for (long[] c : cases) {
            Payroll.Slip s = only(new Run().place(A, P.kou(0, false)).line(est("2026-07", A, c[0])), "2026-07", A, 2026);
            assertThat(s.withholding().yen()).as("base " + c[0]).isEqualTo(c[1]);
            assertThat(s.withholding().rowLower()).as("base " + c[0]).isEqualTo(c[2] < 0 ? null : c[2]);
            assertThat(s.withholding().rule()).as("base " + c[0]).isEqualTo(c[2] < 0 ? "BELOW_FIRST_ROW" : "ROW");
        }
    }

    @Test
    void v01_otsuBelowTheFirstRowIsFloored() {
        // Q-13 (pending V-01): 乙 below the first row = floor(base × 3.063 %)
        long[][] cases = {{50_000, 1_531}, {100_000, 3_063}, {104_999, 3_216}, {33, 1}, {32, 0}};
        for (long[] c : cases) {
            Payroll.Slip s = only(new Run().place(A, P.otsu()).line(est("2026-07", A, c[0])), "2026-07", A, 2026);
            assertWithholding(s, c[1] == 0 ? NONE : AMOUNT, c[1], null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        }
        Payroll.Slip s2027 = only(new Run().place(A, P.otsu()).line(est("2027-07", A, 50_000)), "2027-07", A, 2027);
        assertThat(s2027.withholding().yen()).isEqualTo(1_531L); // §9: 2027 乙 50,000 → 1,531
    }

    @Test
    void aboveTheTableIsUnsupportedAndExactly740000IsInIt() {
        Payroll.Slip at = only(new Run().place(A, P.kou(0, false)).line(est("2026-07", A, 740_000)), "2026-07", A, 2026);
        // 令和8年分 row "740,000 円" 甲0 71,680
        assertWithholding(at, AMOUNT, 71_680L, 740_000L, 740_001L, "ROW", Qa3Texts.LABEL_2026);
        Payroll.Slip above = only(new Run().place(A, P.kou(0, false)).line(est("2026-07", A, 740_001)), "2026-07", A,
                2026);
        assertThat(above.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(above, "ABOVE_TABLE");
        assertWithholding(above, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_2026);
        assertThat(line(above, "WITHHOLDING_TAX").source()).isNull();
        assertTotals(above, null, null);
        // 2027 row "740,000 円": 甲0 71,000, 乙 259,000
        assertThat(only(new Run().place(A, P.kou(0, false)).line(est("2027-07", A, 740_000)), "2027-07", A, 2027)
                .withholding().yen()).isEqualTo(71_000L);
        assertThat(only(new Run().place(A, P.otsu()).line(est("2027-07", A, 740_000)), "2027-07", A, 2027)
                .withholding().yen()).isEqualTo(259_000L);
    }

    // ================================================================= TC-11 / TC-12: payers

    @Test
    void tc11_twoPayersAreLookedUpApartNeverAddedFirst() {
        Run run = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 100_000))
                .place(B, P.otsu()).record(rec("2026-11", B, 50_000));
        Payroll.Month m = month(run.year(2026), "2026-11");
        // ordered by name, case-insensitive: "a quán" before "B quán"
        assertThat(m.slips()).extracting(Payroll.Slip::sourcePlaceId).containsExactly(A, B);
        // A: 甲0, 100,000 is below 105,000 → 0
        assertWithholding(m.slips().get(0), NONE, 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        // B: 乙, 50,000 below the first row → floor(1,531.5) = 1,531 (pending V-01)
        assertWithholding(m.slips().get(1), AMOUNT, 1_531L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        // adding first would give 150,000 → 2,420 (甲0) or 8,300 (乙)
        assertThat(m.summary()).isEqualTo(new Payroll.Summary(COMPLETE, 150_000, 1_531L, 1_531L, 148_469L, null, 2));
    }

    @Test
    void tc12_twoPlacesOfOnePayerAreLookedUpTogether() {
        Run run = new Run()
                .place(A, P.kou(0, false).resident(deducted(5_700)))
                .line(est("2026-11", A, 100_000))
                // B is paid on A's payslip: its own settings (乙, unknown items) are ignored
                .place(B, P.otsu().source(A).health(UNKNOWN_ITEM))
                .record(rec("2026-11", B, 50_000));
        Payroll.Month m = month(run.year(2026), "2026-11");
        assertThat(m.slips()).hasSize(1);
        Payroll.Slip s = m.slips().get(0);
        assertThat(s.sourcePlaceId()).isEqualTo(A);
        assertThat(s.places()).containsExactly(new Payroll.PlaceRef(A, "a quán"), new Payroll.PlaceRef(B, "B quán"));
        assertThat(s.basis()).isEqualTo("MIXED");
        assertThat(s.grossYen()).isEqualTo(150_000);
        assertThat(s.settings().withholdingColumn()).isEqualTo("KOU");
        // one lookup on 150,000: 2026 149,000–151,000 甲0 2,420; resident tax of the payslip once, not per place
        assertWithholding(s, AMOUNT, 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertLine(s, "RESIDENT_TAX", AMOUNT, 5_700L, "SETTINGS");
        assertThat(s.status()).isEqualTo(COMPLETE);
        assertTotals(s, 8_120L, 141_880L);
    }

    @Test
    void slipPlacesListTheSourceFirstThenByNameCaseInsensitiveThenId_11_3_11_34() {
        long z = 40;
        long b = 41;
        long upper = 42;
        long lower = 43;
        Run run = new Run().name(z, "Z quán").name(b, "b quán").name(upper, "A quán").name(lower, "a quán")
                .place(z, P.kou(0, false))
                .place(b, P.kou(0, false).source(z)).line(est("2026-11", b, 50_000))
                .place(upper, P.kou(0, false).source(z)).line(est("2026-11", upper, 50_000))
                .place(lower, P.kou(0, false).source(z)).line(est("2026-11", lower, 50_000));
        Payroll.Slip s = only(run, "2026-11", z, 2026);
        // the source first even without a part of its own (§11.3); "A quán" = "a quán" ignoring case → id order
        assertThat(s.places()).extracting(Payroll.PlaceRef::id).containsExactly(z, upper, lower, b);
        assertThat(s.grossYen()).isEqualTo(150_000);
        assertThat(s.withholding().yen()).isEqualTo(2_420L); // 2026 149,000–151,000 甲0
    }

    @Test
    void slipsAreOrderedByNameCaseInsensitiveThenId_2_9() {
        long first = 51;
        long second = 52;
        long third = 53;
        Run run = new Run().name(first, "a quán").name(second, "B quán").name(third, "A quán")
                .place(first, P.otsu()).record(rec("2026-11", first, 150_000))
                .place(second, P.otsu()).record(rec("2026-11", second, 150_000))
                .place(third, P.otsu()).record(rec("2026-11", third, 150_000));
        assertThat(month(run.year(2026), "2026-11").slips()).extracting(Payroll.Slip::sourcePlaceId)
                .containsExactly(first, third, second);
    }

    @Test
    void aSourceIsNeverFollowedFurtherAndMustBeAPlaceOfTheMember_11_2() {
        Run run = new Run()
                // A → B, but B is paid on C's payslip: A stays its own source (no chain)
                .place(A, P.kou(0, false).source(B)).line(est("2026-11", A, 150_000))
                .place(B, P.kou(0, false).source(C)).line(est("2026-11", B, 150_000))
                .place(C, P.otsu())
                // D → an id that is not a place of the member; E → itself
                .place(D, P.otsu().source(999L)).line(est("2026-11", D, 150_000))
                .place(E, P.kou(1, false).source(E)).line(est("2026-11", E, 150_000));
        Payroll.Year y = run.year(2026);
        assertThat(slip(y, "2026-11", A).withholding().yen()).isEqualTo(2_420L);   // A's own 甲0: 2,420
        Payroll.Slip c = slip(y, "2026-11", C);                                  // B on C's payslip: 乙 8,300
        assertThat(c.places()).extracting(Payroll.PlaceRef::id).containsExactly(C, B);
        assertThat(c.withholding().yen()).isEqualTo(8_300L);
        assertThat(slip(y, "2026-11", D).withholding().yen()).isEqualTo(8_300L);   // D's own 乙
        assertThat(slip(y, "2026-11", E).withholding().yen()).isEqualTo(810L);     // E's own 甲1 (149,000–151,000)
        assertThat(month(y, "2026-11").slips()).hasSize(4);
    }

    @Test
    void aPlaceWithoutNameOrSettingsIsItsOwnUndeclaredSource_11_2() {
        Run run = new Run().line(est("2026-11", 77, 150_000));
        Payroll.Slip s = only(run, "2026-11", 77, 2026);
        assertThat(s.sourceName()).isEqualTo("#77");
        assertThat(s.status()).isEqualTo(INCOMPLETE);
        assertThat(codes(s.reasons())).contains("PAY_PERIOD_UNKNOWN", "COLUMN_UNKNOWN");
        assertWarnings(s, "PAY_MONTH_ASSUMED");
    }

    // ================================================================= TC-28 / TC-22: pay month and table year

    @Test
    void tc28_tc22_theTableFollowsThePayMonthNotTheWorkMonth() {
        Run run = new Run().place(A, P.kou(0, false).offset(1))
                .line(est("2026-12", A, 150_000))
                .line(est("2025-12", A, 150_000));
        Payroll.Year y2026 = run.year(2026);
        // work 2025-12, paid 2026-01 → 2026 table 149,000–151,000 甲0 2,420 (by work month it would be NO_TABLE)
        Payroll.Slip jan2026 = slip(y2026, "2026-01", A);
        assertThat(jan2026.workMonths()).containsExactly("2025-12");
        assertWithholding(jan2026, AMOUNT, 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertThat(jan2026.status()).isEqualTo(COMPLETE);
        // work 2026-12 is paid in 2027-01: not in pay month 2026-12
        assertThat(month(y2026, "2026-12").slips()).isEmpty();
        Payroll.Year y2027 = run.year(2027);
        Payroll.Month jan = month(y2027, "2027-01");
        assertThat(jan.taxYear()).isEqualTo(2027);
        assertThat(jan.dataset().taxYear()).isEqualTo(2027);
        Payroll.Slip s = slip(y2027, "2027-01", A);
        assertThat(s.workMonths()).containsExactly("2026-12");
        assertThat(s.settings().payMonthOffset()).isEqualTo(1);
        assertThat(s.settings().payMonthAssumed()).isFalse();
        // 令和9年分 149,000–151,000 甲0 = 2,080 (by work month it would be 2,420)
        assertWithholding(s, AMOUNT, 2_080L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2027);
        assertTotals(s, 2_080L, 147_920L);
        // 乙: 8,300 (2026) → 8,100 (2027), same row
        Run otsu = new Run().place(A, P.otsu().offset(1)).line(est("2026-11", A, 150_000))
                .line(est("2026-12", A, 150_000));
        assertThat(slip(otsu.year(2026), "2026-12", A).withholding().yen()).isEqualTo(8_300L);
        assertThat(slip(otsu.year(2027), "2027-01", A).withholding().yen()).isEqualTo(8_100L);
    }

    @Test
    void payMonthOffsetTwoAndAnAssumedOffset() {
        Run two = new Run().place(A, P.kou(0, false).offset(2)).line(est("2026-10", A, 150_000))
                .line(est("2026-11", A, 150_000));
        assertThat(slip(two.year(2026), "2026-12", A).workMonths()).containsExactly("2026-10");
        assertThat(slip(two.year(2027), "2027-01", A).withholding().yen()).isEqualTo(2_080L); // 2027 甲0 149,000–151,000

        Payroll.Slip assumed = only(new Run().place(A, P.kou(0, false).offset(null)).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026);
        assertWarnings(assumed, "PAY_MONTH_ASSUMED");
        assertThat(assumed.settings().payMonthOffset()).isNull();
        assertThat(assumed.settings().payMonthAssumed()).isTrue();
        assertThat(assumed.status()).isEqualTo(COMPLETE);                               // a warning never blocks
        assertTotals(assumed, 2_420L, 147_580L);
    }

    // ================================================================= TC-23 / TC-25 / TC-27: statuses and reasons

    @Test
    void tc23_aPayYearWithoutTableIsUnsupportedButKeepsTheRecord() {
        Run run = new Run().place(A, P.kou(0, false))
                .record(rec("2025-06", A, 150_000, null, 145_000L, ded(2_000L, null, null, null, null, null, null)))
                .line(est("2028-01", A, 150_000));
        Payroll.Year y2025 = run.year(2025);
        Payroll.Month june = month(y2025, "2025-06");
        assertThat(june.dataset()).isNull();
        Payroll.Slip s = june.slips().get(0);
        assertThat(s.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(s, "NO_TABLE");
        assertThat(s.reasons().get(0)).isEqualTo(new Payroll.Message("NO_TABLE", Qa3Texts.noTable(2025).message(),
                null));
        assertWithholding(s, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_NO_TABLE);
        assertTotals(s, null, null);
        assertThat(s.recorded()).isNotNull();
        assertThat(s.recorded().grossYen()).isEqualTo(150_000);
        assertThat(s.recorded().netYen()).isEqualTo(145_000L);
        assertThat(s.recorded().incomeTaxYen()).isEqualTo(2_000L);
        assertThat(june.summary()).isEqualTo(new Payroll.Summary(Payroll.Status.UNSUPPORTED, 150_000, null, null, null,
                145_000L, 1));
        Payroll.Slip s2028 = slip(run.year(2028), "2028-01", A);
        assertThat(s2028.reasons()).containsExactly(new Payroll.Message("NO_TABLE", Qa3Texts.noTable(2028).message(),
                null));
    }

    @Test
    void tc25_aNonResidentIsUnsupported() {
        Payroll.Slip s = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .member(member(TaxResidency.NON_RESIDENT, ResidentTaxStatus.NOT_YET, null)), "2026-11", A, 2026);
        assertThat(s.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(s, "NON_RESIDENT");
        assertThat(s.settings().residency()).isEqualTo("NON_RESIDENT");
        assertWithholding(s, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_2026);
        assertTotals(s, null, null);
    }

    @Test
    void tc27_missingSettingsAreIncompleteAndNeverGuessed() {
        // column unknown (Q-04): INCOMPLETE, no number
        Payroll.Slip column = only(new Run().place(A, P.kou(0, false).column(null).dependents(null).student(null))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertThat(column.status()).isEqualTo(INCOMPLETE);
        assertReasons(column, "COLUMN_UNKNOWN");
        assertWithholding(column, UNKNOWN, null, null, null, null, Qa3Texts.LABEL_2026);
        assertThat(column.settings().count()).isNull();
        assertTotals(column, null, null);
        // 甲 without dependents / without the 勤労学生 answer
        assertReasons(only(new Run().place(A, P.kou(0, false).dependents(null)).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026), "DEPENDENTS_UNKNOWN");
        assertReasons(only(new Run().place(A, P.kou(0, false).student(null)).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026), "WORKING_STUDENT_UNKNOWN");
        // 乙 needs neither
        assertThat(only(new Run().place(A, P.otsu()).line(est("2026-11", A, 150_000)), "2026-11", A, 2026).status())
                .isEqualTo(COMPLETE);
        // pay period unknown / other
        assertReasons(only(new Run().place(A, P.kou(0, false).period(null)).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026), "PAY_PERIOD_UNKNOWN");
        Payroll.Slip other = only(new Run().place(A, P.kou(0, false).period(PayPeriod.OTHER))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertThat(other.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(other, "PAY_PERIOD_OTHER");
        assertWithholding(other, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_2026);
        // residency unknown
        Payroll.Slip residency = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .member(member(null, ResidentTaxStatus.NOT_YET, null)), "2026-11", A, 2026);
        assertReasons(residency, "RESIDENCY_UNKNOWN");
        assertWithholding(residency, UNKNOWN, null, null, null, null, Qa3Texts.LABEL_2026);
    }

    @Test
    void everyReasonIsCollectedInTheTableOrder_11_6() {
        // nothing declared at all: every INCOMPLETE reason, in the §2.4 row order, with its text and fix
        Payroll.Slip empty = only(new Run().line(est("2026-11", A, 150_000)).member(MemberTax.EMPTY), "2026-11", A,
                2026);
        assertThat(empty.status()).isEqualTo(INCOMPLETE);
        assertReasons(empty, "RESIDENCY_UNKNOWN", "PAY_PERIOD_UNKNOWN", "COLUMN_UNKNOWN", "RESIDENT_TAX_UNKNOWN",
                "HEALTH_INSURANCE_UNKNOWN", "PENSION_INSURANCE_UNKNOWN", "EMPLOYMENT_INSURANCE_UNKNOWN",
                "OTHER_DEDUCTION_UNKNOWN");
        for (String code : List.of("RESIDENT_TAX", "HEALTH_INSURANCE", "PENSION_INSURANCE", "EMPLOYMENT_INSURANCE",
                "OTHER")) {
            assertLine(empty, code, UNKNOWN, null, null);
        }
        assertThat(empty.socialInsuranceYen()).isNull();
        assertThat(empty.withholdingBaseYen()).isNull();
        assertWarnings(empty, "PAY_MONTH_ASSUMED");
        // UNSUPPORTED and INCOMPLETE reasons together: all listed, the slip is UNSUPPORTED
        Payroll.Slip mixed = only(new Run().place(A, P.kou(0, false).period(PayPeriod.OTHER).dependents(null)
                        .student(null).other(UNKNOWN_ITEM))
                .line(est("2025-11", A, 150_000))
                .member(member(TaxResidency.NON_RESIDENT, ResidentTaxStatus.NOT_YET, null)), "2025-11", A, 2025);
        assertThat(mixed.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(mixed, "NON_RESIDENT", "PAY_PERIOD_OTHER", "NO_TABLE", "DEPENDENTS_UNKNOWN",
                "WORKING_STUDENT_UNKNOWN", "OTHER_DEDUCTION_UNKNOWN");
        assertThat(mixed.reasons().get(2).message()).isEqualTo(Qa3Texts.noTable(2025).message());
        assertWithholding(mixed, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_NO_TABLE);
    }

    // ================================================================= TC-13 … TC-18: resident tax and insurance

    @Test
    void tc13_tc14_tc15_residentTax() {
        // TC-13: member NOT_YET, place undeclared → NONE 0 from the MEMBER
        Payroll.Slip notYet = only(new Run().place(A, P.kou(0, false).resident(UNKNOWN_ITEM))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertLine(notYet, "RESIDENT_TAX", NONE, 0L, "MEMBER");
        assertThat(notYet.status()).isEqualTo(COMPLETE);
        assertTotals(notYet, 2_420L, 147_580L);
        // TC-14: withheld 5,700 at this payer → 2,420 + 5,700 = 8,120, net 141,880
        Payroll.Slip deducted = only(new Run().place(A, P.kou(0, false).resident(deducted(5_700)))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertLine(deducted, "RESIDENT_TAX", AMOUNT, 5_700L, "SETTINGS");
        assertTotals(deducted, 8_120L, 141_880L);
        // DEDUCTED 0 = known and nothing: NONE
        assertLine(only(new Run().place(A, P.kou(0, false).resident(deducted(0))).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026), "RESIDENT_TAX", NONE, 0L, "SETTINGS");
        // TC-15: paid separately by the member, place undeclared → NOT_APPLICABLE in the slip, listed apart
        Run separate = new Run().place(A, P.kou(0, false).resident(UNKNOWN_ITEM)).line(est("2026-11", A, 150_000))
                .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, 9_000L));
        Payroll.Year y = separate.year(2026);
        Payroll.Slip sep = slip(y, "2026-11", A);
        assertLine(sep, "RESIDENT_TAX", NOT_APPLICABLE, null, "MEMBER");
        assertThat(sep.status()).isEqualTo(COMPLETE);
        assertTotals(sep, 2_420L, 147_580L);
        assertThat(y.separatelyPaid().get(0)).isEqualTo(new Payroll.SeparateItem("RESIDENT_TAX",
                Qa3Texts.SEPARATE_LABELS.get("RESIDENT_TAX"), "SEPARATE", 9_000L, "INSTALLMENT"));
        // member PAYROLL but the place does not say: UNKNOWN, never 0 (BR-TAX-16)
        Run payroll = new Run().place(A, P.kou(0, false).resident(UNKNOWN_ITEM)).line(est("2026-11", A, 150_000))
                .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.PAYROLL, null));
        Payroll.Year py = payroll.year(2026);
        Payroll.Slip unknown = slip(py, "2026-11", A);
        assertLine(unknown, "RESIDENT_TAX", UNKNOWN, null, null);
        assertReasons(unknown, "RESIDENT_TAX_UNKNOWN");
        assertTotals(unknown, null, null);
        assertThat(py.separatelyPaid().get(0)).isEqualTo(new Payroll.SeparateItem("RESIDENT_TAX",
                Qa3Texts.SEPARATE_LABELS.get("RESIDENT_TAX"), "PAYROLL", null, null));
        // §11.9: member SEPARATE but the place withholds 5,700 → the slip follows the place, the list the member
        Run both = new Run().place(A, P.kou(0, false).resident(deducted(5_700))).line(est("2026-11", A, 150_000))
                .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, null));
        Payroll.Year by = both.year(2026);
        assertLine(slip(by, "2026-11", A), "RESIDENT_TAX", AMOUNT, 5_700L, "SETTINGS");
        assertThat(slip(by, "2026-11", A).warnings()).isEmpty();
        assertThat(by.separatelyPaid().get(0).state()).isEqualTo("SEPARATE");
        assertThat(by.separatelyPaid().get(0).per()).isEqualTo("INSTALLMENT");             // §11.8, even yen null
        assertThat(by.separatelyPaid().get(0).yen()).isNull();
        // member NOT_YET but the place withholds 5,700 → the place wins
        assertLine(only(new Run().place(A, P.kou(0, false).resident(deducted(5_700))).line(est("2026-11", A, 150_000)),
                "2026-11", A, 2026), "RESIDENT_TAX", AMOUNT, 5_700L, "SETTINGS");
    }

    @Test
    void tc16_insuranceWithheldLowersTheLookupBase() {
        // gross 165,000, 健康保険 15,000 withheld → base 150,000 → 2026 149,000–151,000 甲0 2,420
        Payroll.Slip s = only(new Run().place(A, P.kou(0, false).health(deducted(15_000)))
                .line(est("2026-11", A, 165_000)), "2026-11", A, 2026);
        assertThat(s.taxableYen()).isEqualTo(165_000);
        assertThat(s.socialInsuranceYen()).isEqualTo(15_000L);
        assertThat(s.withholdingBaseYen()).isEqualTo(150_000L);
        assertWithholding(s, AMOUNT, 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertLine(s, "HEALTH_INSURANCE", AMOUNT, 15_000L, "SETTINGS");
        assertTotals(s, 17_420L, 147_580L);
        // the three insurances add up: 5,000 each
        Payroll.Slip three = only(new Run().place(A, P.kou(0, false).health(deducted(5_000)).pension(deducted(5_000))
                .employment(deducted(5_000))).line(est("2026-11", A, 165_000)), "2026-11", A, 2026);
        assertThat(three.socialInsuranceYen()).isEqualTo(15_000L);
        assertThat(three.withholding().yen()).isEqualTo(2_420L);
        assertTotals(three, 17_420L, 147_580L);
        // "other" deductions (rent…) are not insurance: they never lower the base
        Payroll.Slip other = only(new Run().place(A, P.kou(0, false).other(deducted(15_000)))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertThat(other.withholdingBaseYen()).isEqualTo(150_000L);
        assertThat(other.withholding().yen()).isEqualTo(2_420L);
        assertTotals(other, 17_420L, 132_580L);
    }

    @Test
    void baseClampedAndNegativeNet() {
        // gross 10,000, health 15,000 → base max(0, −5,000) = 0 → 甲 below the first row 0; net −5,000
        Payroll.Slip s = only(new Run().place(A, P.kou(0, false).health(deducted(15_000)))
                .line(est("2026-11", A, 10_000)), "2026-11", A, 2026);
        assertThat(s.withholdingBaseYen()).isEqualTo(0L);
        assertWithholding(s, NONE, 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        assertThat(s.status()).isEqualTo(COMPLETE);
        assertTotals(s, 15_000L, -5_000L);
        assertWarnings(s, "BASE_CLAMPED", "NEGATIVE_NET");
        // exactly 0: no warning
        Payroll.Slip zero = only(new Run().place(A, P.otsu().health(deducted(15_000)))
                .line(est("2026-11", A, 15_000)), "2026-11", A, 2026);
        assertThat(zero.withholdingBaseYen()).isEqualTo(0L);
        assertThat(zero.withholding().yen()).isEqualTo(0L);                              // floor(0 × 3.063 %)
        assertTotals(zero, 15_000L, 0L);
        assertThat(zero.warnings()).isEmpty();
    }

    @Test
    void notApplicableIsNotUnknownAndUnknownIsNeverZero() {
        // every item NOT_APPLICABLE: COMPLETE
        Payroll.Slip na = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        for (String code : List.of("RESIDENT_TAX", "HEALTH_INSURANCE", "PENSION_INSURANCE", "EMPLOYMENT_INSURANCE",
                "OTHER")) {
            assertLine(na, code, NOT_APPLICABLE, null, "SETTINGS");
        }
        assertThat(na.status()).isEqualTo(COMPLETE);
        assertTotals(na, 2_420L, 147_580L);
        // 健康保険 undeclared: social insurance, base and tax are unknown (BR-TAX-16)
        Payroll.Slip health = only(new Run().place(A, P.kou(0, false).health(UNKNOWN_ITEM))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertThat(health.status()).isEqualTo(INCOMPLETE);
        assertReasons(health, "HEALTH_INSURANCE_UNKNOWN");
        assertThat(health.socialInsuranceYen()).isNull();
        assertThat(health.withholdingBaseYen()).isNull();
        assertWithholding(health, UNKNOWN, null, null, null, null, Qa3Texts.LABEL_2026);
        assertTotals(health, null, null);
        // only "other" undeclared: the tax is known, the totals are not
        Payroll.Slip other = only(new Run().place(A, P.kou(0, false).other(UNKNOWN_ITEM))
                .line(est("2026-11", A, 150_000)), "2026-11", A, 2026);
        assertReasons(other, "OTHER_DEDUCTION_UNKNOWN");
        assertThat(other.withholding().yen()).isEqualTo(2_420L);
        assertLine(other, "OTHER", UNKNOWN, null, null);
        assertTotals(other, null, null);
    }

    @Test
    void tc17_tc18_separatelyPaidNeverEntersASlip() {
        MemberTax tax = new MemberTax(TaxResidency.RESIDENT, ResidentTaxStatus.NOT_YET, null,
                new SeparateCost(SeparateStatus.PAID_SEPARATELY, 2_000L),
                new SeparateCost(SeparateStatus.EXEMPTED_OR_DEFERRED, null));
        Payroll.Year y = new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000)).member(tax).year(2026);
        Payroll.Slip s = slip(y, "2026-11", A);
        assertThat(s.withholdingBaseYen()).isEqualTo(150_000L);                          // 国保 never lowers the base
        assertTotals(s, 2_420L, 147_580L);
        assertThat(y.separatelyPaid()).containsExactly(
                new Payroll.SeparateItem("RESIDENT_TAX", Qa3Texts.SEPARATE_LABELS.get("RESIDENT_TAX"), "NONE", null,
                        null),
                new Payroll.SeparateItem("NATIONAL_HEALTH_INSURANCE",
                        Qa3Texts.SEPARATE_LABELS.get("NATIONAL_HEALTH_INSURANCE"), "SEPARATE", 2_000L, "MONTH"),
                new Payroll.SeparateItem("NATIONAL_PENSION", Qa3Texts.SEPARATE_LABELS.get("NATIONAL_PENSION"),
                        "DEFERRED", null, null));
        // §11.8: SEPARATE without an amount keeps its "per"; NOT_APPLICABLE has neither
        MemberTax noAmounts = new MemberTax(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, null,
                new SeparateCost(SeparateStatus.PAID_SEPARATELY, null), SEP_NA);
        assertThat(new Run().member(noAmounts).year(2026).separatelyPaid()).containsExactly(
                new Payroll.SeparateItem("RESIDENT_TAX", Qa3Texts.SEPARATE_LABELS.get("RESIDENT_TAX"), "SEPARATE", null,
                        "INSTALLMENT"),
                new Payroll.SeparateItem("NATIONAL_HEALTH_INSURANCE",
                        Qa3Texts.SEPARATE_LABELS.get("NATIONAL_HEALTH_INSURANCE"), "SEPARATE", null, "MONTH"),
                new Payroll.SeparateItem("NATIONAL_PENSION", Qa3Texts.SEPARATE_LABELS.get("NATIONAL_PENSION"),
                        "NOT_APPLICABLE", null, null));
    }

    // ================================================================= TC-26 / §11.11: what is not taxed

    @Test
    void tc26_commutingAndOtherNonTaxablePayAreTakenOutBeforeTheLookup() {
        // gross 160,000 with 10,000 commuting pay → taxable 150,000 → 2,420
        Payroll.Slip commute = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 150_000, 10_000, 0)),
                "2026-11", A, 2026);
        assertThat(commute.grossYen()).isEqualTo(160_000);
        assertThat(commute.transportYen()).isEqualTo(10_000);
        assertThat(commute.nonTaxableYen()).isEqualTo(10_000);
        assertThat(commute.taxableYen()).isEqualTo(150_000);
        assertThat(commute.withholding().yen()).isEqualTo(2_420L);
        assertTotals(commute, 2_420L, 157_580L);
        // commuting pay above the 150,000 cap: 50,000 + 250,000 → non-taxable 150,000, taxable 150,000 → 2,420
        Payroll.Slip capped = only(new Run().place(A, P.kou(0, false)).line(est("2026-11", A, 50_000, 250_000, 0)),
                "2026-11", A, 2026);
        assertThat(capped.nonTaxableYen()).isEqualTo(150_000);
        assertThat(capped.taxableYen()).isEqualTo(150_000);
        assertThat(capped.withholding().yen()).isEqualTo(2_420L);
        // a record's non-taxable allowance (165,000 − transport 10,000 − other 5,000 = 150,000 → 2,420)
        Payroll.Slip recorded = only(new Run().place(A, P.kou(0, false))
                .record(rec("2026-11", A, 165_000, 10_000L, null, ded(null, null, null, null, null, null, 5_000L))),
                "2026-11", A, 2026);
        assertThat(recorded.transportYen()).isEqualTo(10_000);
        assertThat(recorded.nonTaxableYen()).isEqualTo(15_000);
        assertThat(recorded.taxableYen()).isEqualTo(150_000);
        assertThat(recorded.withholding().yen()).isEqualTo(2_420L);
        // never more than the gross
        Payroll.Slip all = only(new Run().place(A, P.kou(0, false))
                .record(rec("2026-11", A, 10_000, 10_000L, null, ded(null, null, null, null, null, null, 5_000L))),
                "2026-11", A, 2026);
        assertThat(all.nonTaxableYen()).isEqualTo(10_000);
        assertThat(all.taxableYen()).isZero();
    }

    @Test
    void theCommutingCapIsTheOneOfThePayMonth_11_11() {
        RuleBook fromDecember = new RuleBook(List.of(new RuleVersion(RuleBook.COMMUTE_NONTAX, LocalDate.of(2026, 12, 1),
                null, null, RuleBook.NTA_COMMUTE_URL, LocalDate.of(2026, 12, 15), "VERIFIED", "QA", null, 150_000)));
        // worked in November, paid in December: the December cap applies → taxable 150,000 → 2,420
        Payroll.Slip paidLater = slip(new Run().rules(fromDecember).place(A, P.kou(0, false).offset(1))
                .line(est("2026-11", A, 150_000, 10_000, 0)).year(2026), "2026-12", A);
        assertThat(paidLater.nonTaxableYen()).isEqualTo(10_000);
        assertThat(paidLater.taxableYen()).isEqualTo(150_000);
        assertThat(paidLater.withholding().yen()).isEqualTo(2_420L);
        // paid in November: no cap that month → nothing is non-taxable
        Payroll.Slip paidNow = slip(new Run().rules(fromDecember).place(A, P.kou(0, false))
                .line(est("2026-11", A, 150_000, 10_000, 0)).year(2026), "2026-11", A);
        assertThat(paidNow.nonTaxableYen()).isZero();
        assertThat(paidNow.taxableYen()).isEqualTo(160_000);
        // no rule at all → cap 0 (§2.3 "absent → 0"): 140,000 + 10,000 is all taxable
        Payroll.Slip noRule = slip(new Run().rules(new RuleBook(List.of())).place(A, P.kou(0, false))
                .line(est("2026-11", A, 140_000, 10_000, 0)).year(2026), "2026-11", A);
        assertThat(noRule.nonTaxableYen()).isZero();
        assertThat(noRule.taxableYen()).isEqualTo(150_000);
        assertThat(noRule.withholding().yen()).isEqualTo(2_420L);
    }

    // ================================================================= pay records

    @Test
    void aRecordReplacesTheEstimateAndItsIncomeTaxIsNeverUsed() {
        Run run = new Run().place(A, P.kou(0, false).resident(deducted(1_000)).health(UNKNOWN_ITEM))
                .line(est("2026-11", A, 999_000))
                .record(rec("2026-11", A, 150_000, null, 140_000L, ded(9_999L, 5_700L, 0L, null, null, null, null)));
        Payroll.Slip s = only(run, "2026-11", A, 2026);
        assertThat(s.basis()).isEqualTo("RECORDED");
        assertThat(s.grossYen()).isEqualTo(150_000);                                    // not the estimate's 999,000
        assertThat(s.transportYen()).isZero();
        // the recorded 所得税 9,999 is shown, never used: the table gives 2,420 (2026 149,000–151,000 甲0)
        assertWithholding(s, AMOUNT, 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertThat(line(s, "WITHHOLDING_TAX").source()).isEqualTo("TABLE");
        assertLine(s, "RESIDENT_TAX", AMOUNT, 5_700L, "RECORDED");                    // the record beats 1,000
        assertLine(s, "HEALTH_INSURANCE", NONE, 0L, "RECORDED");                       // a recorded 0 is known
        assertThat(s.status()).isEqualTo(COMPLETE);
        assertTotals(s, 8_120L, 141_880L);
        assertThat(s.recorded()).isEqualTo(new Payroll.Recorded(1, 150_000, null, 140_000L, 9_999L, 5_700L, 0L, null,
                null, null, null));
    }

    @Test
    void recordedSumsNeedEveryRecord_11_31() {
        Run run = new Run()
                .place(A, P.kou(0, false)).place(B, P.kou(0, false).source(A))
                .record(rec("2026-11", A, 100_000, null, 95_000L, ded(1_000L, 3_000L, null, null, null, null, null)))
                .record(rec("2026-11", B, 50_000, null, null, ded(500L, null, null, null, null, null, null)))
                .place(C, P.otsu())
                .record(rec("2026-10", C, 150_000, null, 140_000L, null))
                .place(D, P.otsu())
                .record(rec("2026-10", D, 150_000, null, 141_000L, null));
        Payroll.Year y = run.year(2026);
        Payroll.Slip s = slip(y, "2026-11", A);
        assertThat(s.recorded()).isEqualTo(new Payroll.Recorded(2, 150_000, null, null, 1_500L, null, null, null, null,
                null, null));
        // the resident tax line still takes the records that have it (§2.5 step 1)
        assertLine(s, "RESIDENT_TAX", AMOUNT, 3_000L, "RECORDED");
        assertThat(month(y, "2026-11").summary().recordedNetYen()).isNull();
        // October: two slips, both with a net → Σ
        assertThat(month(y, "2026-10").summary().recordedNetYen()).isEqualTo(281_000L);
        // a slip without any record makes the month's recorded net unknown
        Payroll.Year withEstimate = run.place(E, P.otsu()).line(est("2026-10", E, 150_000)).year(2026);
        assertThat(month(withEstimate, "2026-10").summary().recordedNetYen()).isNull();
    }

    @Test
    void noWageOnlyWhenTheEstimateIsUsed_11_5() {
        Run run = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000, 0, 120)).record(rec("2026-11", A, 150_000))
                .place(B, P.otsu()).line(est("2026-11", B, 150_000, 0, 120));
        Payroll.Year y = run.year(2026);
        assertThat(slip(y, "2026-11", A).warnings()).isEmpty();
        assertWarnings(slip(y, "2026-11", B), "NO_WAGE");
    }

    // ================================================================= MULTIPLE_KOU, counts

    @Test
    void multipleKouIsCountedOverEveryOwnSource_11_4() {
        Run run = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .place(B, P.kou(0, false))                                            // no pay at all
                .place(C, P.otsu()).line(est("2026-11", C, 150_000));
        Payroll.Year y = run.year(2026);
        assertWarnings(slip(y, "2026-11", A), "MULTIPLE_KOU");
        assertThat(slip(y, "2026-11", C).warnings()).isEmpty();
        // a 甲 place paid on another's payslip is not a source: no warning
        Run sourced = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .place(D, P.kou(0, false).source(A));
        assertThat(slip(sourced.year(2026), "2026-11", A).warnings()).isEmpty();
        // the §7.2 order: PAY_MONTH_ASSUMED, MULTIPLE_KOU, NO_WAGE
        Run order = new Run()
                .place(A, P.kou(0, false).offset(null)).line(est("2026-11", A, 150_000, 0, 60))
                .place(B, P.kou(0, false));
        assertWarnings(slip(order.year(2026), "2026-11", A), "PAY_MONTH_ASSUMED", "MULTIPLE_KOU", "NO_WAGE");
    }

    @Test
    void workingStudentCountsAsOneMorePerson_11_28() {
        // 甲 1 dependent + 勤労学生 → count 2 → 2026 199,000–201,000 甲2 1,100 (not 甲1 2,730)
        Payroll.Slip two = only(new Run().place(A, P.kou(1, true)).line(est("2026-11", A, 200_000)), "2026-11", A, 2026);
        assertThat(two.settings().count()).isEqualTo(2);
        assertThat(two.withholding().yen()).isEqualTo(1_100L);
        // 7 dependents: count 7, still in the table: [740000, 740001] 甲7 26,410 (§5.1 row)
        Payroll.Slip seven = only(new Run().place(A, P.kou(7, false)).line(est("2026-11", A, 740_000)), "2026-11", A,
                2026);
        assertThat(seven.withholding().yen()).isEqualTo(26_410L);
        // 7 + 勤労学生 = 8: UNSUPPORTED, never column 7
        Payroll.Slip eight = only(new Run().place(A, P.kou(7, true)).line(est("2026-11", A, 150_000)), "2026-11", A,
                2026);
        assertThat(eight.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(eight, "TOO_MANY_DEPENDENTS");
        assertThat(eight.settings().count()).isEqualTo(8);
        assertWithholding(eight, UNSUPPORTED, null, null, null, null, Qa3Texts.LABEL_2026);
        // §11.28: found even when the lookup cannot run (insurance unknown), never with ABOVE_TABLE
        Payroll.Slip both = only(new Run().place(A, P.kou(7, true).health(UNKNOWN_ITEM))
                .line(est("2026-11", A, 800_000)), "2026-11", A, 2026);
        assertThat(both.status()).isEqualTo(Payroll.Status.UNSUPPORTED);
        assertReasons(both, "HEALTH_INSURANCE_UNKNOWN", "TOO_MANY_DEPENDENTS");
        Payroll.Slip above = only(new Run().place(A, P.kou(7, true)).line(est("2026-11", A, 800_000)), "2026-11", A,
                2026);
        assertReasons(above, "TOO_MANY_DEPENDENTS");
    }

    // ================================================================= §2.6 summary

    @Test
    void theMonthSumsOnlyWhatEverySlipHas() {
        // A complete (甲0 150,000 → 2,420), B incomplete because of "other" (乙 200,000 → 19,700 known)
        Run incomplete = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .place(B, P.otsu().other(UNKNOWN_ITEM)).line(est("2026-11", B, 200_000));
        assertThat(month(incomplete.year(2026), "2026-11").summary())
                .isEqualTo(new Payroll.Summary(INCOMPLETE, 350_000, 22_120L, null, null, null, 2));
        // C pays daily: UNSUPPORTED wins and its tax is unknown
        Run unsupported = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .place(B, P.otsu().other(UNKNOWN_ITEM)).line(est("2026-11", B, 200_000))
                .place(C, P.otsu().period(PayPeriod.OTHER)).line(est("2026-11", C, 150_000));
        assertThat(month(unsupported.year(2026), "2026-11").summary())
                .isEqualTo(new Payroll.Summary(Payroll.Status.UNSUPPORTED, 500_000, null, null, null, null, 3));
        // NO_INCOME with COMPLETE: COMPLETE, the net adds 0
        Run noIncome = new Run()
                .place(A, P.kou(0, false)).line(est("2026-11", A, 150_000))
                .place(C, P.otsu()).record(rec("2026-11", C, 0));
        assertThat(month(noIncome.year(2026), "2026-11").summary())
                .isEqualTo(new Payroll.Summary(COMPLETE, 150_000, 2_420L, 2_420L, 147_580L, null, 2));
    }

    // ================================================================= §7.5 wording

    @Test
    void everyTextOfAYearIsCleanAndUsesTheContractLabels() {
        Run run = new Run()
                .place(A, P.kou(0, false).offset(null).health(UNKNOWN_ITEM)).line(est("2026-11", A, 150_000, 0, 30))
                .place(B, P.kou(7, true).period(PayPeriod.OTHER)).line(est("2026-11", B, 800_000))
                .place(C, P.otsu().health(deducted(20_000))).line(est("2026-11", C, 10_000))
                .member(new MemberTax(null, ResidentTaxStatus.SEPARATE, 1_000L,
                        new SeparateCost(SeparateStatus.EXEMPTED_OR_DEFERRED, null), SeparateCost.UNKNOWN));
        for (int year : new int[]{2025, 2026, 2027, 2028}) {
            Payroll.Year y = run.year(year);
            y.notes().forEach(n -> Qa3Texts.assertClean(n.message(), "note " + n.code()));
            y.separatelyPaid().forEach(i -> Qa3Texts.assertClean(i.label(), "separate " + i.code()));
            for (Payroll.Month m : y.months()) {
                for (Payroll.Slip s : m.slips()) {
                    Qa3Texts.assertClean(s.withholding().label(), "withholding");
                    s.lines().forEach(l -> Qa3Texts.assertClean(l.label(), "line " + l.code()));
                    for (Payroll.Message r : s.reasons()) {
                        Qa3Texts.assertClean(r.message(), "reason " + r.code());
                        if (!r.code().equals("NO_TABLE")) {
                            assertThat(r.message()).isEqualTo(Qa3Texts.reason(r.code()).message());
                        }
                    }
                    for (Payroll.Message w : s.warnings()) {
                        Qa3Texts.assertClean(w.message(), "warning " + w.code());
                        assertThat(w.message()).isEqualTo(Qa3Texts.warning(w.code()).message());
                    }
                }
            }
        }
    }
}
