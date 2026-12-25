package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.rules.RuleBook;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared test data of the payroll core. The tables are the fixtures of {@code src/test/resources/work/tax-fixtures/}:
 * only their OFFICIAL rows (contract §9, Phase 1 §4.1/§4.2) are ever asserted; their BRIDGE rows and unknown cells
 * (listed in each file's "_note") only keep the rows contiguous. Never the provisional files of
 * {@code src/main/resources/work/tax/}.
 */
final class PayrollFixtures {

    static final String DIR = "work/tax-fixtures";
    static final WithholdingTable T2026 = table("valid-2026.json");
    static final WithholdingTable T2027 = table("valid-2027.json");
    static final WithholdingTables TABLES = WithholdingTables.of(List.of(T2026, T2027));
    static final RuleBook RULES = RuleBook.defaults();

    static final Deduction NA = new Deduction(DeductionMode.NOT_APPLICABLE, null);
    static final MemberTax RESIDENT = new MemberTax(TaxResidency.RESIDENT, null, null, null, null);

    static final String LABEL_2026 = "Thuế thu nhập và thuế phục hưng";
    static final String LABEL_2027 = "Thuế thu nhập, thuế phục hưng và thuế quốc phòng";

    private PayrollFixtures() {
    }

    static String resource(String path) {
        try (InputStream in = PayrollFixtures.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static WithholdingTable table(String file) {
        return WithholdingTables.parse(file, resource(DIR + "/" + file));
    }

    static Deduction deducted(long yen) {
        return new Deduction(DeductionMode.DEDUCTED, yen);
    }

    /** An estimate line of {@code month} at the place: base pay + commuting pay, every minute with a wage. */
    static IncomeLine line(String month, long placeId, long baseYen, long transportYen) {
        return new IncomeLine(YearMonth.parse(month), placeId, 1, 60, 0, 0, 1, 0, false, baseYen, 0, 0, transportYen);
    }

    /** An estimate line whose shifts have no wage: gross 0, {@code minutes} without a wage. */
    static IncomeLine noWage(String month, long placeId, int minutes) {
        return new IncomeLine(YearMonth.parse(month), placeId, 1, minutes, 0, 0, 0, minutes, false, 0, 0, 0, 0);
    }

    static RecordedPay record(long id, String month, long placeId, long gross, Long transport, Long net,
                              RecordedDeductions deductions) {
        return new RecordedPay(id, YearMonth.parse(month), placeId, gross, transport, net, deductions);
    }

    /** incomeTax, residentTax, health, pension, employment, other, nontaxableOther. */
    static RecordedDeductions deductions(Long incomeTax, Long residentTax, Long health, Long pension, Long employment,
                                         Long other, Long nontaxableOther) {
        return new RecordedDeductions(incomeTax, residentTax, health, pension, employment, other, nontaxableOther);
    }

    /** 甲, monthly, paid in the month worked, the given dependents, no 勤労学生, nothing else withheld. */
    static Place kou(int dependents) {
        return new Place().dependents(dependents);
    }

    /** 乙, monthly, paid in the month worked, nothing else withheld. */
    static Place otsu() {
        return new Place().column(WithholdingColumn.OTSU).dependents(null).student(null);
    }

    /** Nothing declared (PlacePayroll.EMPTY). */
    static Place undeclared() {
        return new Place().period(null).offset(null).column(null).dependents(null).student(null)
                .resident(null).health(null).pension(null).employment(null).other(null);
    }

    /** Builder of PlacePayroll; starts as 甲0, MONTHLY, offset 0, every deduction NOT_APPLICABLE. */
    static final class Place {
        private Long source;
        private PayPeriod period = PayPeriod.MONTHLY;
        private Integer offset = 0;
        private WithholdingColumn column = WithholdingColumn.KOU;
        private Integer dependents = 0;
        private Boolean student = false;
        private Deduction resident = NA;
        private Deduction health = NA;
        private Deduction pension = NA;
        private Deduction employment = NA;
        private Deduction other = NA;

        Place source(Long id) {
            source = id;
            return this;
        }

        Place period(PayPeriod value) {
            period = value;
            return this;
        }

        Place offset(Integer value) {
            offset = value;
            return this;
        }

        Place column(WithholdingColumn value) {
            column = value;
            return this;
        }

        Place dependents(Integer value) {
            dependents = value;
            return this;
        }

        Place student(Boolean value) {
            student = value;
            return this;
        }

        Place resident(Deduction value) {
            resident = value;
            return this;
        }

        Place health(Deduction value) {
            health = value;
            return this;
        }

        Place pension(Deduction value) {
            pension = value;
            return this;
        }

        Place employment(Deduction value) {
            employment = value;
            return this;
        }

        Place other(Deduction value) {
            other = value;
            return this;
        }

        PlacePayroll build() {
            return new PlacePayroll(source, period, offset, column, dependents, student, resident, health, pension,
                    employment, other);
        }
    }

    /** A request under construction: the fixture tables, RuleBook.defaults() and a RESIDENT member by default. */
    static final class Req {
        private final int year;
        private final List<IncomeLine> lines = new ArrayList<>();
        private final List<RecordedPay> records = new ArrayList<>();
        private final Map<Long, PlacePayroll> places = new HashMap<>();
        private final Map<Long, String> names = new HashMap<>();
        private MemberTax member = RESIDENT;
        private WithholdingTables tables = TABLES;
        private RuleBook rules = RULES;

        Req(int year) {
            this.year = year;
        }

        Req place(long id, String name, Place settings) {
            names.put(id, name);
            if (settings != null) {
                places.put(id, settings.build());
            }
            return this;
        }

        /** A place with raw settings (out-of-range values). */
        Req place(long id, String name, PlacePayroll settings) {
            names.put(id, name);
            places.put(id, settings);
            return this;
        }

        /** Settings without a name: the place is not "of the member" (§11.2). */
        Req settingsOnly(long id, Place settings) {
            places.put(id, settings.build());
            return this;
        }

        Req line(IncomeLine line) {
            lines.add(line);
            return this;
        }

        Req line(String month, long placeId, long baseYen) {
            return line(PayrollFixtures.line(month, placeId, baseYen, 0));
        }

        Req record(RecordedPay record) {
            records.add(record);
            return this;
        }

        Req member(MemberTax value) {
            member = value;
            return this;
        }

        Req tables(WithholdingTables value) {
            tables = value;
            return this;
        }

        Req rules(RuleBook value) {
            rules = value;
            return this;
        }

        PayrollRequest request() {
            return new PayrollRequest(year, List.copyOf(lines), List.copyOf(records), Map.copyOf(places),
                    Map.copyOf(names), member, tables, rules);
        }

        Payroll.Year run() {
            return PayrollCalculator.compute(request());
        }
    }

    static Payroll.Month month(Payroll.Year year, int month) {
        return year.months().get(month - 1);
    }

    static Payroll.Slip slip(Payroll.Year year, int month, long sourcePlaceId) {
        return month(year, month).slips().stream().filter(s -> s.sourcePlaceId() == sourcePlaceId).findFirst()
                .orElseThrow(() -> new AssertionError("no slip of source " + sourcePlaceId + " in month " + month
                        + ": " + month(year, month).slips()));
    }

    /** The only slip of the month. */
    static Payroll.Slip only(Payroll.Year year, int month) {
        List<Payroll.Slip> slips = month(year, month).slips();
        if (slips.size() != 1) {
            throw new AssertionError("expected one slip in month " + month + ", got " + slips);
        }
        return slips.get(0);
    }

    static Payroll.Line line(Payroll.Slip slip, String code) {
        return slip.lines().stream().filter(l -> l.code().equals(code)).findFirst()
                .orElseThrow(() -> new AssertionError("no line " + code));
    }

    static List<String> codes(List<Payroll.Message> messages) {
        return messages.stream().map(Payroll.Message::code).toList();
    }

    static Payroll.SeparateItem separate(Payroll.Year year, String code) {
        return year.separatelyPaid().stream().filter(s -> s.code().equals(code)).findFirst()
                .orElseThrow(() -> new AssertionError("no separately paid " + code));
    }
}
