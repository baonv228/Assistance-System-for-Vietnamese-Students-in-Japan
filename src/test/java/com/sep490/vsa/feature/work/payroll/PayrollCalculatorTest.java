package com.sep490.vsa.feature.work.payroll;

import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.payroll.Payroll.LineState;
import com.sep490.vsa.feature.work.payroll.Payroll.Status;
import com.sep490.vsa.feature.work.payroll.PayrollFixtures.Req;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.LABEL_2026;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.LABEL_2027;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.NA;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.RESIDENT;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.codes;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.deducted;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.deductions;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.kou;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.line;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.month;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.noWage;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.only;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.otsu;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.record;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.separate;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.slip;
import static com.sep490.vsa.feature.work.payroll.PayrollFixtures.undeclared;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.ABOVE_TABLE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.BASE_CLAMPED;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.COLUMN_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.DEPENDENTS_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.EMPLOYMENT_INSURANCE_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.HEALTH_INSURANCE_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_EMPLOYMENT_INSURANCE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_HEALTH_INSURANCE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_OTHER;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_PENSION_INSURANCE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_RESIDENT_TAX;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.LINE_WITHHOLDING_TAX;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.MULTIPLE_KOU;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.NEGATIVE_NET;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.NON_RESIDENT;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.NO_TABLE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.NO_WAGE;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.OTHER_DEDUCTION_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.PAY_MONTH_ASSUMED;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.PAY_PERIOD_OTHER;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.PAY_PERIOD_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.PENSION_INSURANCE_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.RESIDENCY_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.RESIDENT_TAX_UNKNOWN;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.TOO_MANY_DEPENDENTS;
import static com.sep490.vsa.feature.work.payroll.PayrollTexts.WORKING_STUDENT_UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Monthly payslip estimates (contract §2, §11; Phase 1 §11 TC-01, TC-11 … TC-18, TC-22, TC-23, TC-25 … TC-28).
 * Every tax value is an official cell of the 2026 (令和8年分) or 2027 (令和9年分) 月額表 (contract §9), cited next to it;
 * the fixture tables' bridge rows are never reached by an asserted amount.
 */
class PayrollCalculatorTest {

    private static final long A = 1;
    private static final long B = 2;
    private static final long C = 3;

    private static IncomeLine wageAndNoWage(String month, long place, long baseYen, int minutesWithoutWage) {
        return new IncomeLine(YearMonth.parse(month), place, 2, 120, 0, 0, 1, minutesWithoutWage, false, baseYen, 0,
                0, 0);
    }

    private static MemberTax member(TaxResidency residency, ResidentTaxStatus residentTax, Long separateYen,
                                    SeparateCost health, SeparateCost pension) {
        return new MemberTax(residency, residentTax, separateYen, health, pension);
    }

    // ================================================================== TC list of the Phase 1 report

    @Nested
    class PhaseOneCases {

        /** TC-01: no income → NO_INCOME, tax 0, net 0 (§11.1). */
        @Test
        void tc01NoIncome() {
            Payroll.Year year = new Req(2026).place(A, "Quán A", kou(0)).line(noWage("2026-03", A, 240)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.NO_INCOME);
            assertThat(slip.reasons()).isEmpty();
            assertThat(slip.grossYen()).isZero();
            assertThat(slip.taxableYen()).isZero();
            assertThat(slip.socialInsuranceYen()).isZero();
            assertThat(slip.withholdingBaseYen()).isZero();
            assertThat(slip.withholding()).isEqualTo(new Payroll.Withholding(LineState.NONE, 0L, null, null, null,
                    LABEL_2026));
            assertThat(line(slip, LINE_WITHHOLDING_TAX)).isEqualTo(new Payroll.Line(LINE_WITHHOLDING_TAX, LABEL_2026,
                    LineState.NONE, 0L, null));
            // the place declared every other item NOT_APPLICABLE: kept with its source
            for (String code : List.of(LINE_RESIDENT_TAX, LINE_HEALTH_INSURANCE, LINE_PENSION_INSURANCE,
                    LINE_EMPLOYMENT_INSURANCE, LINE_OTHER)) {
                assertThat(line(slip, code).state()).isEqualTo(LineState.NOT_APPLICABLE);
                assertThat(line(slip, code).source()).isEqualTo("SETTINGS");
                assertThat(line(slip, code).yen()).isNull();
            }
            assertThat(slip.totalDeductionsYen()).isZero();
            assertThat(slip.netEstimateYen()).isZero();
            assertThat(codes(slip.warnings())).containsExactly(NO_WAGE);
            Payroll.Summary march = month(year, 3).summary();
            assertThat(march).isEqualTo(new Payroll.Summary(Status.NO_INCOME, 0, 0L, 0L, 0L, null, 1));
        }

        /** TC-11: two payers → two lookups, never 150,000 looked up once. */
        @Test
        void tc11TwoPayersTwoLookups() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).place(B, "B", otsu())
                    .line("2026-03", A, 100_000).line("2026-03", B, 50_000).run();
            Payroll.Slip a = slip(year, 3, A);
            Payroll.Slip b = slip(year, 3, B);
            // 2026 甲0 below 105,000 → 0
            assertThat(a.withholding().state()).isEqualTo(LineState.NONE);
            assertThat(a.withholding().yen()).isZero();
            assertThat(a.withholding().rule()).isEqualTo("BELOW_FIRST_ROW");
            // 2026 乙 below 105,000: floor(50,000 × 3.063 %) = floor(1,531.5) = 1,531
            assertThat(b.withholding().state()).isEqualTo(LineState.AMOUNT);
            assertThat(b.withholding().yen()).isEqualTo(1_531);
            assertThat(a.status()).isEqualTo(Status.COMPLETE);
            assertThat(b.status()).isEqualTo(Status.COMPLETE);
            Payroll.Summary summary = month(year, 3).summary();
            assertThat(summary.slipCount()).isEqualTo(2);
            assertThat(summary.grossYen()).isEqualTo(150_000);
            assertThat(summary.withholdingYen()).isEqualTo(1_531).isNotEqualTo(2_420);
            assertThat(summary.netEstimateYen()).isEqualTo(150_000 - 1_531);
        }

        /** TC-12: two places paid on one payslip are added before the one lookup. */
        @Test
        void tc12TwoPlacesOneSource() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .place(B, "B", new PayrollFixtures.Place().source(A).column(WithholdingColumn.OTSU).offset(2))
                    .line("2026-03", A, 100_000).line("2026-03", B, 50_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.sourcePlaceId()).isEqualTo(A);
            assertThat(slip.places()).containsExactly(new Payroll.PlaceRef(A, "A"), new Payroll.PlaceRef(B, "B"));
            assertThat(slip.grossYen()).isEqualTo(150_000);
            // 2026 row 149,000–151,000 甲0 (B's own 乙 and offset are ignored while it shares A's payslip)
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(slip.withholding().rowLower()).isEqualTo(149_000);
            assertThat(slip.withholding().rowUpper()).isEqualTo(151_000);
            assertThat(slip.withholding().rule()).isEqualTo("ROW");
            assertThat(slip.basis()).isEqualTo("ESTIMATE");
            assertThat(slip.workMonths()).containsExactly("2026-03");
            assertThat(slip.netEstimateYen()).isEqualTo(147_580);
        }

        /** TC-13: resident tax not yet due → "Không phát sinh", 0 in the total. */
        @Test
        void tc13ResidentTaxNotYet() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(Deduction.UNKNOWN))
                    .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.NOT_YET, null, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.NONE, 0L, "MEMBER"));
            assertThat(slip.status()).isEqualTo(Status.COMPLETE);
            assertThat(slip.totalDeductionsYen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(slip.netEstimateYen()).isEqualTo(147_580);
            assertThat(separate(year, "RESIDENT_TAX").state()).isEqualTo("NONE");
        }

        /** TC-14: resident tax withheld at the place: 2,420 + 5,700 = 8,120; net 141,880. */
        @Test
        void tc14ResidentTaxWithheld() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(deducted(5_700)))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_WITHHOLDING_TAX).yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(line(slip, LINE_WITHHOLDING_TAX).source()).isEqualTo("TABLE");
            assertThat(line(slip, LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.AMOUNT, 5_700L, "SETTINGS"));
            assertThat(slip.totalDeductionsYen()).isEqualTo(8_120);
            assertThat(slip.netEstimateYen()).isEqualTo(141_880);
            assertThat(slip.socialInsuranceYen()).isZero(); // resident tax is no insurance
            assertThat(slip.withholdingBaseYen()).isEqualTo(150_000);
        }

        /** TC-15: resident tax paid apart → not in the slip, listed under "Đóng riêng". */
        @Test
        void tc15ResidentTaxPaidApart() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(Deduction.UNKNOWN))
                    .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, 9_000L, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.NOT_APPLICABLE, null, "MEMBER"));
            assertThat(slip.totalDeductionsYen()).isEqualTo(2_420);
            assertThat(slip.status()).isEqualTo(Status.COMPLETE);
            assertThat(separate(year, "RESIDENT_TAX")).isEqualTo(new Payroll.SeparateItem("RESIDENT_TAX",
                    "Thuế cư trú tự nộp (住民税・普通徴収)", "SEPARATE", 9_000L, "INSTALLMENT"));
        }

        /** TC-16: 165,000 − insurance 15,000 = base 150,000 → 2,420; total 17,420. */
        @Test
        void tc16InsuranceWithheld() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).health(deducted(15_000)))
                    .line("2026-03", A, 165_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.grossYen()).isEqualTo(165_000);
            assertThat(slip.nonTaxableYen()).isZero();
            assertThat(slip.taxableYen()).isEqualTo(165_000);
            assertThat(slip.socialInsuranceYen()).isEqualTo(15_000);
            assertThat(slip.withholdingBaseYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(line(slip, LINE_HEALTH_INSURANCE).yen()).isEqualTo(15_000);
            assertThat(slip.totalDeductionsYen()).isEqualTo(17_420);
            assertThat(slip.netEstimateYen()).isEqualTo(147_580);
            assertThat(slip.status()).isEqualTo(Status.COMPLETE);
        }

        /** TC-16 with the 15,000 split over the three insurances. */
        @Test
        void tc16ThreeInsurancesAddUp() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).health(deducted(8_000)).pension(deducted(5_000))
                    .employment(deducted(2_000))).line("2026-03", A, 165_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.socialInsuranceYen()).isEqualTo(15_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(slip.totalDeductionsYen()).isEqualTo(17_420);
        }

        /** TC-17: 国民健康保険 paid by the member does not lower the base; listed apart. */
        @Test
        void tc17NationalHealthInsuranceDoesNotLowerTheBase() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .member(member(TaxResidency.RESIDENT, null, null,
                            new SeparateCost(SeparateStatus.PAID_SEPARATELY, 2_000L), null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.withholdingBaseYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(separate(year, "NATIONAL_HEALTH_INSURANCE")).isEqualTo(new Payroll.SeparateItem(
                    "NATIONAL_HEALTH_INSURANCE", "Bảo hiểm y tế quốc dân (国民健康保険)", "SEPARATE", 2_000L,
                    "MONTH"));
        }

        /** TC-18 (contract §2.7 wins): deferred pension = DEFERRED; never set because nothing was declared. */
        @Test
        void tc18PensionDeferredOnlyWhenDeclared() {
            Payroll.Year declared = new Req(2026).member(member(TaxResidency.RESIDENT, null, null, null,
                    new SeparateCost(SeparateStatus.EXEMPTED_OR_DEFERRED, null))).run();
            assertThat(separate(declared, "NATIONAL_PENSION")).isEqualTo(new Payroll.SeparateItem("NATIONAL_PENSION",
                    "Lương hưu quốc dân (国民年金)", "DEFERRED", null, null));
            Payroll.Year nothing = new Req(2026).member(MemberTax.EMPTY).run();
            assertThat(nothing.separatelyPaid()).extracting(Payroll.SeparateItem::state)
                    .containsExactly("UNKNOWN", "UNKNOWN", "UNKNOWN");
            assertThat(nothing.separatelyPaid()).allSatisfy(item -> {
                assertThat(item.yen()).isNull();
                assertThat(item.per()).isNull();
            });
        }

        /** TC-22: the pay month's year picks the table. */
        @Test
        void tc22TheYearOfThePaymentPicksTheTable() {
            Req req2026 = new Req(2026).place(A, "A", kou(0)).place(B, "B", otsu())
                    .line("2026-12", A, 150_000).line("2026-12", B, 150_000);
            Payroll.Year y2026 = req2026.run();
            assertThat(slip(y2026, 12, A).withholding().yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(slip(y2026, 12, B).withholding().yen()).isEqualTo(8_300); // 2026 149,000–151,000 乙
            assertThat(slip(y2026, 12, A).withholding().label()).isEqualTo(LABEL_2026);
            Payroll.Year y2027 = new Req(2027).place(A, "A", kou(0)).place(B, "B", otsu())
                    .line("2027-01", A, 150_000).line("2027-01", B, 150_000).run();
            assertThat(slip(y2027, 1, A).withholding().yen()).isEqualTo(2_080); // 2027 149,000–151,000 甲0
            assertThat(slip(y2027, 1, B).withholding().yen()).isEqualTo(8_100); // 2027 149,000–151,000 乙
            assertThat(slip(y2027, 1, A).withholding().label()).isEqualTo(LABEL_2027);
            assertThat(line(slip(y2027, 1, A), LINE_WITHHOLDING_TAX).label()).isEqualTo(LABEL_2027);
        }

        /** TC-23: a pay year without a table: UNSUPPORTED without a number; the record's numbers still show. */
        @Test
        void tc23AYearWithoutATable() {
            Payroll.Year year = new Req(2025).place(A, "A", kou(0)).line("2025-06", A, 150_000)
                    .record(record(31, "2025-07", A, 150_000, null, 140_000L,
                            deductions(2_420L, null, null, null, null, null, null)))
                    .run();
            assertThat(month(year, 6).dataset()).isNull();
            assertThat(month(year, 6).taxYear()).isEqualTo(2025);
            Payroll.Slip june = only(year, 6);
            assertThat(june.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(june.reasons()).containsExactly(new Payroll.Message(NO_TABLE,
                    "Chưa có bảng thuế cho lương trả trong năm 2025, nên chưa ước tính được thuế của tháng này.",
                    null));
            assertThat(june.withholding()).isEqualTo(new Payroll.Withholding(LineState.UNSUPPORTED, null, null, null,
                    null, "Thuế thu nhập khấu trừ tại nguồn"));
            assertThat(line(june, LINE_WITHHOLDING_TAX).source()).isNull();
            assertThat(june.totalDeductionsYen()).isNull();
            assertThat(june.netEstimateYen()).isNull();
            Payroll.Slip july = only(year, 7);
            assertThat(july.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(july.basis()).isEqualTo("RECORDED");
            assertThat(july.recorded().netYen()).isEqualTo(140_000);
            assertThat(july.recorded().incomeTaxYen()).isEqualTo(2_420);
            assertThat(month(year, 7).summary().recordedNetYen()).isEqualTo(140_000);
            assertThat(month(year, 7).summary().netEstimateYen()).isNull();
        }

        /** TC-25: a non-resident is UNSUPPORTED, no number. */
        @Test
        void tc25NonResident() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .member(member(TaxResidency.NON_RESIDENT, null, null, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(slip.reasons()).containsExactly(PayrollTexts.reason(NON_RESIDENT, 2026));
            assertThat(slip.reasons().get(0).fix()).isEqualTo("MEMBER_SETTINGS");
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNSUPPORTED);
            assertThat(slip.withholding().yen()).isNull();
            assertThat(slip.totalDeductionsYen()).isNull();
            assertThat(slip.netEstimateYen()).isNull();
            assertThat(slip.settings().residency()).isEqualTo("NON_RESIDENT");
        }

        /** TC-26: 160,000 holding 10,000 commuting pay → taxable 150,000 → 2,420. */
        @Test
        void tc26CommutingPayIsNotTaxed() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).line(line("2026-03", A, 150_000, 10_000)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.grossYen()).isEqualTo(160_000);
            assertThat(slip.transportYen()).isEqualTo(10_000);
            assertThat(slip.nonTaxableYen()).isEqualTo(10_000);
            assertThat(slip.taxableYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(slip.netEstimateYen()).isEqualTo(157_580);
        }

        /** TC-27: the column not declared → INCOMPLETE, no net, the reason says where to fill it. */
        @Test
        void tc27ColumnNotDeclared() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).column(null)).line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(slip.reasons()).containsExactly(new Payroll.Message(COLUMN_UNKNOWN,
                    "Chưa khai nơi làm khấu trừ thuế theo cột 甲 hay cột 乙.", "PLACE_PAYROLL"));
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNKNOWN);
            assertThat(slip.withholding().yen()).isNull();
            assertThat(slip.totalDeductionsYen()).isNull();
            assertThat(slip.netEstimateYen()).isNull();
            assertThat(slip.settings().withholdingColumn()).isNull();
            assertThat(slip.settings().count()).isNull();
        }

        /** TC-28: worked in December 2026, paid in January 2027 → the 2027 table. */
        @Test
        void tc28PaidTheMonthAfter() {
            Req req = new Req(2026).place(A, "A", kou(0).offset(1)).line("2026-12", A, 150_000);
            Payroll.Year y2026 = req.run();
            assertThat(y2026.months()).allSatisfy(m -> assertThat(m.slips()).isEmpty());
            Payroll.Year y2027 = new Req(2027).place(A, "A", kou(0).offset(1)).line("2026-12", A, 150_000).run();
            Payroll.Month january = month(y2027, 1);
            assertThat(january.payMonth()).isEqualTo("2027-01");
            assertThat(january.taxYear()).isEqualTo(2027);
            assertThat(january.dataset().version()).isEqualTo("fixture-2027");
            Payroll.Slip slip = only(y2027, 1);
            assertThat(slip.workMonths()).containsExactly("2026-12");
            assertThat(slip.withholding().yen()).isEqualTo(2_080); // 2027 149,000–151,000 甲0
            assertThat(slip.settings().payMonthOffset()).isEqualTo(1);
            assertThat(slip.settings().payMonthAssumed()).isFalse();
            assertThat(slip.netEstimateYen()).isEqualTo(147_920);
        }
    }

    // ================================================================== grouping, offsets, sources

    @Nested
    class Grouping {

        @Test
        void offsetsMoveWorkMonthsAcrossTheYear() {
            Payroll.Year year = new Req(2026)
                    .place(A, "A", kou(0).offset(2)).place(B, "B", kou(0).offset(1)).place(C, "C", kou(0))
                    .line("2025-11", A, 150_000)   // + 2 → 2026-01
                    .line("2025-12", A, 105_000)   // + 2 → 2026-02
                    .line("2025-10", A, 200_000)   // + 2 → 2025-12, not this year
                    .line("2026-11", A, 300_000)   // + 2 → 2027-01, not this year
                    .line("2025-12", B, 151_000)   // + 1 → 2026-01
                    .line("2026-12", B, 199_000)   // + 1 → 2027-01, not this year
                    .line("2025-12", C, 107_000)   // + 0 → 2025-12, not this year
                    .line("2026-05", C, 299_000)   // + 0 → 2026-05
                    .run();
            assertThat(slip(year, 1, A).workMonths()).containsExactly("2025-11");
            assertThat(slip(year, 1, A).withholding().yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(slip(year, 2, A).withholding().yen()).isEqualTo(170);   // 2026 105,000–107,000 甲0
            assertThat(slip(year, 1, B).workMonths()).containsExactly("2025-12");
            assertThat(slip(year, 1, B).withholding().yen()).isEqualTo(2_520); // 2026 151,000–153,000 甲0
            assertThat(slip(year, 5, C).withholding().yen()).isEqualTo(7_930); // 2026 299,000–302,000 甲0
            long slips = year.months().stream().mapToLong(m -> m.slips().size()).sum();
            assertThat(slips).isEqualTo(4);
            assertThat(month(year, 1).slips()).hasSize(2);
        }

        @Test
        void anOffsetNotDeclaredOrOutOfRangeIsAssumedZero() {
            for (Integer offset : new Integer[]{null, 3, -1, 99}) {
                Payroll.Year year = new Req(2026).place(A, "A", kou(0).offset(offset))
                        .line("2026-04", A, 150_000).run();
                Payroll.Slip slip = only(year, 4);
                assertThat(slip.settings().payMonthOffset()).as("offset %s", offset).isNull();
                assertThat(slip.settings().payMonthAssumed()).isTrue();
                assertThat(codes(slip.warnings())).containsExactly(PAY_MONTH_ASSUMED);
                assertThat(slip.warnings().get(0).fix()).isEqualTo("PLACE_PAYROLL");
                assertThat(slip.status()).isEqualTo(Status.COMPLETE); // an assumption, not a missing fact
            }
        }

        @Test
        void twoLinesOfOneMonthAndPlaceAreOnePart() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .line("2026-03", A, 100_000).line("2026-03", A, 50_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.grossYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(slip.places()).hasSize(1);
        }

        /** §11.2: no chain; an unknown, own or chained pointer leaves the place its own source. */
        @Test
        void sourceResolutionNeverChains() {
            // A → B → C: B is paid with C; A (pointing to a place that has its own source) pays itself
            Payroll.Year year = new Req(2026)
                    .place(A, "A", new PayrollFixtures.Place().source(B))
                    .place(B, "B", new PayrollFixtures.Place().source(C))
                    .place(C, "C", kou(0))
                    .line("2026-03", A, 150_000).line("2026-03", B, 100_000).line("2026-03", C, 50_000).run();
            assertThat(month(year, 3).slips()).extracting(Payroll.Slip::sourcePlaceId).containsExactly(A, C);
            assertThat(slip(year, 3, A).places()).extracting(Payroll.PlaceRef::id).containsExactly(A);
            assertThat(slip(year, 3, C).places()).extracting(Payroll.PlaceRef::id).containsExactly(C, B);
            assertThat(slip(year, 3, A).withholding().yen()).isEqualTo(2_420); // 2026 149,000–151,000 甲0
            assertThat(slip(year, 3, C).withholding().yen()).isEqualTo(2_420); // 100,000 + 50,000
        }

        @Test
        void anInvalidPointerIsIgnored() {
            long d = 4;
            Payroll.Year year = new Req(2026)
                    .place(A, "A", kou(0).source(A))            // itself
                    .place(B, "B", kou(0).source(99L))          // not a place of the member
                    .place(C, "C", kou(0).source(d))            // a place with settings but no name: not "of the member"
                    .settingsOnly(d, kou(0))
                    .line("2026-03", A, 150_000).line("2026-03", B, 150_000).line("2026-03", C, 150_000).run();
            assertThat(month(year, 3).slips()).extracting(Payroll.Slip::sourcePlaceId).containsExactly(A, B, C);
        }

        @Test
        void aPlacePointingToItselfCanStillBeASource() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).source(A))
                    .place(B, "B", new PayrollFixtures.Place().source(A))
                    .line("2026-03", A, 100_000).line("2026-03", B, 50_000).run();
            assertThat(only(year, 3).places()).extracting(Payroll.PlaceRef::id).containsExactly(A, B);
            assertThat(only(year, 3).withholding().yen()).isEqualTo(2_420);
        }

        @Test
        void twoPlacesPointingToEachOtherPayThemselves() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).source(B)).place(B, "B", otsu().source(A))
                    .line("2026-03", A, 150_000).line("2026-03", B, 150_000).run();
            assertThat(slip(year, 3, A).withholding().yen()).isEqualTo(2_420); // 甲0
            assertThat(slip(year, 3, B).withholding().yen()).isEqualTo(8_300); // 乙, 2026 149,000–151,000
        }

        /** §11.3: the source is named first even when only another place worked. */
        @Test
        void theSourceIsListedEvenWithoutAPartOfItsOwn() {
            Payroll.Year year = new Req(2026).place(A, "Trả lương chính", kou(0))
                    .place(B, "Kho", new PayrollFixtures.Place().source(A)).line("2026-03", B, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.sourcePlaceId()).isEqualTo(A);
            assertThat(slip.sourceName()).isEqualTo("Trả lương chính");
            assertThat(slip.places()).containsExactly(new Payroll.PlaceRef(A, "Trả lương chính"),
                    new Payroll.PlaceRef(B, "Kho"));
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
        }

        @Test
        void aPlaceWithoutANameIsShownByItsId() {
            Payroll.Year year = new Req(2026).settingsOnly(7, kou(0)).line("2026-03", 7, 150_000).run();
            assertThat(only(year, 3).sourceName()).isEqualTo("#7");
            assertThat(only(year, 3).places()).containsExactly(new Payroll.PlaceRef(7, "#7"));
            assertThat(only(year, 3).withholding().yen()).isEqualTo(2_420);
        }

        /** A place missing from the settings map reads EMPTY. */
        @Test
        void aPlaceWithoutSettingsReadsEmpty() {
            Payroll.Year year = new Req(2026).line("2026-03", 9, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(codes(slip.reasons())).containsExactly(PAY_PERIOD_UNKNOWN, COLUMN_UNKNOWN,
                    RESIDENT_TAX_UNKNOWN, HEALTH_INSURANCE_UNKNOWN, PENSION_INSURANCE_UNKNOWN,
                    EMPLOYMENT_INSURANCE_UNKNOWN, OTHER_DEDUCTION_UNKNOWN);
        }
    }

    // ================================================================== pay records

    @Nested
    class Records {

        @Test
        void aRecordReplacesTheEstimateOfItsPart() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(deducted(5_700)))
                    .line(line("2026-03", A, 150_000, 10_000))
                    .record(record(1, "2026-03", A, 170_000, 20_000L, 150_000L,
                            deductions(9_999L, 6_000L, null, null, null, null, null)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.basis()).isEqualTo("RECORDED");
            assertThat(slip.grossYen()).isEqualTo(170_000);
            assertThat(slip.transportYen()).isEqualTo(20_000);
            assertThat(slip.nonTaxableYen()).isEqualTo(20_000);
            assertThat(slip.taxableYen()).isEqualTo(150_000);
            // the recorded income tax is never used; the estimate stays the table's 2,420 (149,000–151,000 甲0)
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            // the recorded resident tax wins over the place's 5,700
            assertThat(line(slip, LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.AMOUNT, 6_000L, "RECORDED"));
            assertThat(slip.totalDeductionsYen()).isEqualTo(8_420);
            assertThat(slip.netEstimateYen()).isEqualTo(161_580);
            assertThat(slip.recorded()).isEqualTo(new Payroll.Recorded(1, 170_000, 20_000L, 150_000L, 9_999L, 6_000L,
                    null, null, null, null, null));
        }

        @Test
        void aRecordedZeroIsNoneAndBeatsThePlaceSetting() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).health(deducted(15_000)))
                    .record(record(1, "2026-03", A, 150_000, null, null,
                            deductions(null, null, 0L, null, null, null, null)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_HEALTH_INSURANCE)).isEqualTo(new Payroll.Line(LINE_HEALTH_INSURANCE,
                    "Bảo hiểm y tế (健康保険)", LineState.NONE, 0L, "RECORDED"));
            assertThat(slip.withholdingBaseYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
        }

        @Test
        void otherNonTaxablePayFromTheRecordIsTakenOff() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .record(record(1, "2026-03", A, 170_000, 10_000L, null,
                            deductions(null, null, null, null, null, null, 10_000L)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.nonTaxableYen()).isEqualTo(20_000);
            assertThat(slip.taxableYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
        }

        /** MIXED: one place recorded, the other estimated; NO_WAGE only from the estimate used (§11.5). */
        @Test
        void aMixedSlip() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .place(B, "B", new PayrollFixtures.Place().source(A))
                    .line(wageAndNoWage("2026-03", A, 90_000, 60)) // replaced by A's record: no NO_WAGE from it
                    .record(record(1, "2026-03", A, 100_000, null, 95_000L, null))
                    .line(wageAndNoWage("2026-03", B, 50_000, 30))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.basis()).isEqualTo("MIXED");
            assertThat(slip.grossYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(codes(slip.warnings())).containsExactly(NO_WAGE);
            assertThat(slip.recorded()).isEqualTo(new Payroll.Recorded(1, 100_000, null, 95_000L, null, null, null,
                    null, null, null, null));
        }

        @Test
        void noWageIsNotRaisedWhenTheRecordReplacedTheEstimate() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).line(noWage("2026-03", A, 120))
                    .record(record(1, "2026-03", A, 150_000, null, null, null)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.warnings()).isEmpty();
            assertThat(slip.status()).isEqualTo(Status.COMPLETE);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
        }

        @Test
        void aRecordWithoutAnEstimateLineIsAPart() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .record(record(1, "2026-08", A, 200_000, null, null, null)).run();
            Payroll.Slip slip = only(year, 8);
            assertThat(slip.basis()).isEqualTo("RECORDED");
            assertThat(slip.withholding().yen()).isEqualTo(4_340); // 2026 199,000–201,000 甲0
        }

        /**
         * §2.5: a line is the Σ of the records that hold the item; §11.31: a field of {@code recorded} is a Σ only
         * when every record of the slip holds it.
         */
        @Test
        void recordedSumsNeedEveryRecord() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).place(B, "B", new PayrollFixtures.Place().source(A))
                    .record(record(1, "2026-03", A, 100_000, 5_000L, 90_000L,
                            deductions(1_000L, 3_000L, 5_000L, null, 0L, null, null)))
                    .record(record(2, "2026-03", B, 50_000, 1_000L, null,
                            deductions(500L, null, 2_000L, null, 0L, null, null)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_RESIDENT_TAX).yen()).isEqualTo(3_000);
            assertThat(line(slip, LINE_RESIDENT_TAX).source()).isEqualTo("RECORDED");
            assertThat(line(slip, LINE_HEALTH_INSURANCE).yen()).isEqualTo(7_000);
            assertThat(line(slip, LINE_EMPLOYMENT_INSURANCE).state()).isEqualTo(LineState.NONE);
            // pension: no record holds it → the place's NOT_APPLICABLE
            assertThat(line(slip, LINE_PENSION_INSURANCE).state()).isEqualTo(LineState.NOT_APPLICABLE);
            Payroll.Recorded recorded = slip.recorded();
            assertThat(recorded.count()).isEqualTo(2);
            assertThat(recorded.grossYen()).isEqualTo(150_000);
            assertThat(recorded.transportYen()).isEqualTo(6_000);
            assertThat(recorded.netYen()).isNull();             // B has none
            assertThat(recorded.incomeTaxYen()).isEqualTo(1_500);
            assertThat(recorded.residentTaxYen()).isNull();     // B has none
            assertThat(recorded.healthInsuranceYen()).isEqualTo(7_000);
            assertThat(recorded.pensionYen()).isNull();
            assertThat(recorded.employmentInsuranceYen()).isZero();
            assertThat(recorded.otherYen()).isNull();
            assertThat(recorded.nontaxableOtherYen()).isNull();
            assertThat(month(year, 3).summary().recordedNetYen()).isNull();
        }

        /** §11.31: a record without deductions makes every deduction field of recorded null. */
        @Test
        void aRecordWithoutDeductionsEmptiesTheRecordedDeductions() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).place(B, "B", new PayrollFixtures.Place().source(A))
                    .record(record(1, "2026-03", A, 100_000, 0L, 90_000L,
                            deductions(1_000L, 3_000L, 0L, 0L, 0L, 0L, 0L)))
                    .record(record(2, "2026-03", B, 50_000, 0L, 45_000L, null))
                    .run();
            Payroll.Recorded recorded = only(year, 3).recorded();
            assertThat(recorded).isEqualTo(new Payroll.Recorded(2, 150_000, 0L, 135_000L, null, null, null, null,
                    null, null, null));
            assertThat(month(year, 3).summary().recordedNetYen()).isEqualTo(135_000);
        }

        /** §11.31: the month's recordedNetYen needs every slip to have one. */
        @Test
        void theMonthsRecordedNetNeedsEverySlip() {
            Req req = new Req(2026).place(A, "A", kou(0)).place(B, "B", otsu())
                    .record(record(1, "2026-03", A, 150_000, null, 140_000L, null))
                    .line("2026-03", B, 50_000);
            assertThat(month(req.run(), 3).summary().recordedNetYen()).isNull();
            req.record(record(2, "2026-03", B, 50_000, null, 48_000L, null));
            Payroll.Summary summary = month(req.run(), 3).summary();
            assertThat(summary.recordedNetYen()).isEqualTo(188_000);
            assertThat(summary.slipCount()).isEqualTo(2);
        }
    }

    // ================================================================== commuting cap (§2.3, §11.11)

    @Nested
    class CommutingCap {

        @Test
        void commutingPayAboveTheCapIsTaxed() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).line(line("2026-03", A, 150_000, 200_000)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.grossYen()).isEqualTo(350_000);
            assertThat(slip.nonTaxableYen()).isEqualTo(150_000); // RuleBook COMMUTE_NONTAX 150,000
            assertThat(slip.taxableYen()).isEqualTo(200_000);
            assertThat(slip.withholding().yen()).isEqualTo(4_340); // 2026 199,000–201,000 甲0
        }

        @Test
        void withoutACapEveryYenIsTaxed() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).rules(new RuleBook(List.of()))
                    .line(line("2026-03", A, 140_000, 10_000)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.nonTaxableYen()).isZero();
            assertThat(slip.taxableYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
        }

        /** The cap is the one of the pay month (rule numbers made up for the test, not tax numbers). */
        @Test
        void theCapOfThePayMonthApplies() {
            RuleBook rules = new RuleBook(List.of(
                    new RuleVersion(RuleBook.COMMUTE_NONTAX, LocalDate.of(2000, 1, 1), LocalDate.of(2027, 1, 1), null,
                            RuleBook.NTA_COMMUTE_URL, LocalDate.of(2026, 12, 22), "VERIFIED", "test", null, 150_000),
                    new RuleVersion(RuleBook.COMMUTE_NONTAX, LocalDate.of(2027, 1, 1), null, null,
                            RuleBook.NTA_COMMUTE_URL, LocalDate.of(2026, 12, 22), "VERIFIED", "test", null, 50_000)));
            Payroll.Year year = new Req(2027).place(A, "A", kou(0).offset(1)).rules(rules)
                    .line(line("2026-12", A, 100_000, 100_000)).run();
            Payroll.Slip slip = only(year, 1);
            assertThat(slip.nonTaxableYen()).isEqualTo(50_000); // the cap of 2027-01-01, not of the work month
            assertThat(slip.taxableYen()).isEqualTo(150_000);
            assertThat(slip.withholding().yen()).isEqualTo(2_080); // 2027 149,000–151,000 甲0
        }

        @Test
        void theNonTaxablePartNeverExceedsTheGross() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .record(record(1, "2026-03", A, 5_000, 8_000L, null,
                            deductions(null, null, null, null, null, null, 4_000L)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.nonTaxableYen()).isEqualTo(5_000);
            assertThat(slip.taxableYen()).isZero();
            assertThat(slip.withholding().state()).isEqualTo(LineState.NONE);
        }
    }

    // ================================================================== reasons and statuses (§2.4, §11.6, §11.28)

    @Nested
    class Statuses {

        @Test
        void everyReasonIsListedInTheTablesOrder() {
            Payroll.Year year = new Req(2026).place(A, "A", undeclared()).member(MemberTax.EMPTY)
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(codes(slip.reasons())).containsExactly(RESIDENCY_UNKNOWN, PAY_PERIOD_UNKNOWN, COLUMN_UNKNOWN,
                    RESIDENT_TAX_UNKNOWN, HEALTH_INSURANCE_UNKNOWN, PENSION_INSURANCE_UNKNOWN,
                    EMPLOYMENT_INSURANCE_UNKNOWN, OTHER_DEDUCTION_UNKNOWN);
            assertThat(slip.reasons().get(0).fix()).isEqualTo("MEMBER_SETTINGS");
            assertThat(slip.reasons().subList(1, 8)).allSatisfy(m -> assertThat(m.fix()).isEqualTo("PLACE_PAYROLL"));
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNKNOWN);
            assertThat(slip.socialInsuranceYen()).isNull();
            assertThat(slip.withholdingBaseYen()).isNull();
            assertThat(slip.lines()).extracting(Payroll.Line::state).containsExactly(LineState.UNKNOWN,
                    LineState.UNKNOWN, LineState.UNKNOWN, LineState.UNKNOWN, LineState.UNKNOWN, LineState.UNKNOWN);
            assertThat(slip.lines()).allSatisfy(l -> assertThat(l.source()).isNull());
            assertThat(slip.totalDeductionsYen()).isNull();
            assertThat(slip.netEstimateYen()).isNull();
            assertThat(codes(slip.warnings())).containsExactly(PAY_MONTH_ASSUMED);
        }

        @Test
        void kouNeedsDependentsAndWorkingStudent() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).dependents(null).student(null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(codes(slip.reasons())).containsExactly(DEPENDENTS_UNKNOWN, WORKING_STUDENT_UNKNOWN);
            assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNKNOWN);
            // 乙 needs neither
            Payroll.Year otsu = new Req(2026).place(A, "A", otsu()).line("2026-03", A, 150_000).run();
            assertThat(only(otsu, 3).status()).isEqualTo(Status.COMPLETE);
            assertThat(only(otsu, 3).settings().count()).isNull();
        }

        @Test
        void unsupportedAndIncompleteReasonsAreCollectedTogether() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).column(null).health(Deduction.UNKNOWN))
                    .member(member(TaxResidency.NON_RESIDENT, null, null, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(codes(slip.reasons())).containsExactly(NON_RESIDENT, COLUMN_UNKNOWN, HEALTH_INSURANCE_UNKNOWN);
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNSUPPORTED);
        }

        @Test
        void otherPayPeriodsAreUnsupported() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).period(PayPeriod.OTHER))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(codes(slip.reasons())).containsExactly(PAY_PERIOD_OTHER);
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNSUPPORTED);
            assertThat(slip.settings().payPeriod()).isEqualTo("OTHER");
        }

        /** Only the resident tax unknown: the tax is known, the total and the net are not. */
        @Test
        void anUnknownResidentTaxKeepsTheTaxButNotTheNet() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(Deduction.UNKNOWN))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(codes(slip.reasons())).containsExactly(RESIDENT_TAX_UNKNOWN);
            assertThat(slip.withholding().yen()).isEqualTo(2_420);
            assertThat(slip.totalDeductionsYen()).isNull();
            assertThat(slip.netEstimateYen()).isNull();
            Payroll.Summary summary = month(year, 3).summary();
            assertThat(summary.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(summary.withholdingYen()).isEqualTo(2_420);
            assertThat(summary.deductionsYen()).isNull();
            assertThat(summary.netEstimateYen()).isNull();
        }

        /** K3 (b): the member says "through payroll" but the place declared no amount. */
        @Test
        void residentTaxThroughPayrollNeedsThePlacesAmount() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(Deduction.UNKNOWN))
                    .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.PAYROLL, null, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_RESIDENT_TAX).state()).isEqualTo(LineState.UNKNOWN);
            assertThat(codes(slip.reasons())).containsExactly(RESIDENT_TAX_UNKNOWN);
            assertThat(separate(year, "RESIDENT_TAX")).isEqualTo(new Payroll.SeparateItem("RESIDENT_TAX",
                    "Thuế cư trú tự nộp (住民税・普通徴収)", "PAYROLL", null, null));
        }

        /** §11.9: the slip follows the place, the separately paid list follows the member. */
        @Test
        void aPlaceDeductingResidentTaxWinsOnTheSlip() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).resident(deducted(5_700)))
                    .member(member(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, null, null, null))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_RESIDENT_TAX).yen()).isEqualTo(5_700);
            assertThat(line(slip, LINE_RESIDENT_TAX).source()).isEqualTo("SETTINGS");
            assertThat(slip.warnings()).isEmpty();
            assertThat(separate(year, "RESIDENT_TAX")).isEqualTo(new Payroll.SeparateItem("RESIDENT_TAX",
                    "Thuế cư trú tự nộp (住民税・普通徴収)", "SEPARATE", null, "INSTALLMENT"));
        }

        /** K3 (d): NOT_APPLICABLE at the place, nothing from the member. */
        @Test
        void notApplicableAtThePlace() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).member(new MemberTax(TaxResidency.RESIDENT, null,
                    null, null, null)).line("2026-03", A, 150_000).run();
            assertThat(line(only(year, 3), LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.NOT_APPLICABLE, null, "SETTINGS"));
            assertThat(separate(year, "RESIDENT_TAX").state()).isEqualTo("UNKNOWN");
        }

        @Test
        void aDeductedItemWithoutAnAmountIsUnknown() {
            Payroll.Year year = new Req(2026)
                    .place(A, "A", kou(0).other(new Deduction(DeductionMode.DEDUCTED, null))
                            .pension(new Deduction(DeductionMode.DEDUCTED, -1L)))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(line(slip, LINE_OTHER).state()).isEqualTo(LineState.UNKNOWN);
            assertThat(line(slip, LINE_PENSION_INSURANCE).state()).isEqualTo(LineState.UNKNOWN);
            assertThat(codes(slip.reasons())).containsExactly(PENSION_INSURANCE_UNKNOWN, OTHER_DEDUCTION_UNKNOWN);
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNKNOWN); // the base needs the pension
        }

        /** Q-12 B: 740,000 is the last row; 740,001 is UNSUPPORTED. */
        @Test
        void aboveTheTable() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).line("2026-03", A, 740_000)
                    .line("2026-04", A, 740_001).run();
            Payroll.Slip march = only(year, 3);
            assertThat(march.status()).isEqualTo(Status.COMPLETE);
            assertThat(march.withholding().yen()).isEqualTo(71_680); // 2026 row "exactly 740,000" 甲0
            assertThat(march.netEstimateYen()).isEqualTo(740_000 - 71_680);
            Payroll.Slip april = only(year, 4);
            assertThat(april.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(april.reasons()).containsExactly(new Payroll.Message(ABOVE_TABLE,
                    "Lương sau bảo hiểm từ 740.001 yên trở lên trong một tháng: chưa hỗ trợ.", null));
            assertThat(april.withholding().state()).isEqualTo(LineState.UNSUPPORTED);
            assertThat(april.withholding().yen()).isNull();
            assertThat(april.netEstimateYen()).isNull();
            assertThat(month(year, 4).summary().withholdingYen()).isNull();
        }

        /** §11.28: TOO_MANY_DEPENDENTS is a settings problem, reported even when the lookup cannot run. */
        @Test
        void tooManyDependentsIsReportedWithoutALookup() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(7).student(true)).line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(slip.reasons()).containsExactly(new Payroll.Message(TOO_MANY_DEPENDENTS,
                    "Số người phụ thuộc (tính cả 勤労学生) lớn hơn 7: chưa hỗ trợ.", "PLACE_PAYROLL"));
            assertThat(slip.settings().count()).isEqualTo(8);
            assertThat(slip.withholding().state()).isEqualTo(LineState.UNSUPPORTED);

            // with an unknown insurance (no base): still UNSUPPORTED, both reasons in table order
            Payroll.Year unknownInsurance = new Req(2026).place(A, "A", kou(7).student(true)
                    .health(Deduction.UNKNOWN)).line("2026-03", A, 150_000).run();
            Payroll.Slip noBase = only(unknownInsurance, 3);
            assertThat(noBase.status()).isEqualTo(Status.UNSUPPORTED);
            assertThat(codes(noBase.reasons())).containsExactly(HEALTH_INSURANCE_UNKNOWN, TOO_MANY_DEPENDENTS);
            assertThat(noBase.withholding().state()).isEqualTo(LineState.UNSUPPORTED);

            // above the table: no lookup, so no ABOVE_TABLE with it
            Payroll.Year above = new Req(2026).place(A, "A", kou(7).student(true)).line("2026-03", A, 740_001).run();
            assertThat(codes(only(above, 3).reasons())).containsExactly(TOO_MANY_DEPENDENTS);

            // a year without a table: both
            Payroll.Year noTable = new Req(2028).place(A, "A", kou(7).student(true)).line("2028-03", A, 150_000).run();
            assertThat(codes(only(noTable, 3).reasons())).containsExactly(NO_TABLE, TOO_MANY_DEPENDENTS);
        }

        @Test
        void sevenPersonsUseTheLastColumn() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(7)).line("2026-03", A, 740_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.settings().count()).isEqualTo(7);
            assertThat(slip.withholding().yen()).isEqualTo(26_410); // 2026 row "exactly 740,000" 甲7 (contract §5.1)
        }

        /** K1: a 勤労学生 adds one to the count (2026 149,000–151,000 甲1 = 810). */
        @Test
        void aWorkingStudentAddsOne() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).student(true)).line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.settings().count()).isEqualTo(1);
            assertThat(slip.settings().workingStudent()).isTrue();
            assertThat(slip.withholding().yen()).isEqualTo(810);
        }

        /** §11.10: a stored dependents count outside 0…7 reads as not declared. */
        @Test
        void dependentsOutOfRangeReadAsNotDeclared() {
            for (int dependents : new int[]{8, -1}) {
                PlacePayroll raw = new PlacePayroll(null, PayPeriod.MONTHLY, 0, WithholdingColumn.KOU, dependents,
                        false, NA, NA, NA, NA, NA);
                Payroll.Year year = new Req(2026).place(A, "A", raw).line("2026-03", A, 150_000).run();
                Payroll.Slip slip = only(year, 3);
                assertThat(codes(slip.reasons())).containsExactly(DEPENDENTS_UNKNOWN);
                assertThat(slip.settings().dependents()).isNull();
                assertThat(slip.status()).isEqualTo(Status.INCOMPLETE);
            }
        }

        @Test
        void aYearWithoutATableUsesTheFallbackLabel() {
            Payroll.Year year = new Req(2028).place(A, "A", kou(0)).line("2028-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.reasons()).containsExactly(PayrollTexts.reason(NO_TABLE, 2028));
            assertThat(slip.reasons().get(0).message()).contains("năm 2028");
            assertThat(line(slip, LINE_WITHHOLDING_TAX).label()).isEqualTo("Thuế thu nhập khấu trừ tại nguồn");
            assertThat(month(year, 3).dataset()).isNull();
        }
    }

    // ================================================================== NO_INCOME (§11.1)

    @Nested
    class NoIncome {

        @Test
        void nothingDeclaredAndNoIncomeIsStillNoIncome() {
            Payroll.Year year = new Req(2026).place(A, "A", undeclared()).member(MemberTax.EMPTY)
                    .line(noWage("2026-03", A, 60)).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.NO_INCOME);
            assertThat(slip.reasons()).isEmpty();
            assertThat(slip.lines()).allSatisfy(l -> {
                assertThat(l.state()).isEqualTo(LineState.NONE);
                assertThat(l.yen()).isZero();
                assertThat(l.source()).isNull();
            });
            assertThat(slip.withholding()).isEqualTo(new Payroll.Withholding(LineState.NONE, 0L, null, null, null,
                    LABEL_2026));
            assertThat(slip.socialInsuranceYen()).isZero();
            assertThat(slip.withholdingBaseYen()).isZero();
            assertThat(slip.totalDeductionsYen()).isZero();
            assertThat(slip.netEstimateYen()).isZero();
            assertThat(codes(slip.warnings())).containsExactly(PAY_MONTH_ASSUMED, NO_WAGE);
        }

        @Test
        void recordedAmountsOfAZeroSlipBecomeNone() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).health(deducted(15_000)))
                    .record(record(1, "2026-03", A, 0, null, 0L, deductions(null, 0L, null, null, null, null, null)))
                    .run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.NO_INCOME);
            assertThat(line(slip, LINE_RESIDENT_TAX)).isEqualTo(new Payroll.Line(LINE_RESIDENT_TAX,
                    "Thuế cư trú (住民税)", LineState.NONE, 0L, null));
            assertThat(line(slip, LINE_HEALTH_INSURANCE)).isEqualTo(new Payroll.Line(LINE_HEALTH_INSURANCE,
                    "Bảo hiểm y tế (健康保険)", LineState.NONE, 0L, null));
            assertThat(line(slip, LINE_PENSION_INSURANCE).state()).isEqualTo(LineState.NOT_APPLICABLE);
            assertThat(slip.warnings()).isEmpty(); // no BASE_CLAMPED although the insurance is above the gross
            assertThat(slip.totalDeductionsYen()).isZero();
            assertThat(slip.netEstimateYen()).isZero();
        }

        @Test
        void aNoIncomeSlipOfANonResidentHasNoReasons() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .member(member(TaxResidency.NON_RESIDENT, null, null, null, null))
                    .line(noWage("2026-03", A, 60)).run();
            assertThat(only(year, 3).status()).isEqualTo(Status.NO_INCOME);
            assertThat(only(year, 3).reasons()).isEmpty();
        }
    }

    // ================================================================== warnings (§2.8, §11.4, §11.6)

    @Nested
    class Warnings {

        @Test
        void baseClampedAndNegativeNet() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).health(deducted(15_000)))
                    .line("2026-03", A, 10_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.status()).isEqualTo(Status.COMPLETE);
            assertThat(slip.withholdingBaseYen()).isZero();
            assertThat(slip.withholding().state()).isEqualTo(LineState.NONE); // 2026 甲0 below 105,000
            assertThat(slip.totalDeductionsYen()).isEqualTo(15_000);
            assertThat(slip.netEstimateYen()).isEqualTo(-5_000);
            assertThat(codes(slip.warnings())).containsExactly(BASE_CLAMPED, NEGATIVE_NET);
            assertThat(slip.warnings().get(1).fix()).isEqualTo("PAY_RECORD");
            // 乙 with a clamped base: floor(0 × 3.063 %) = 0
            Payroll.Year otsu = new Req(2026).place(A, "A", otsu().health(deducted(15_000)))
                    .line("2026-03", A, 10_000).run();
            assertThat(only(otsu, 3).withholding().state()).isEqualTo(LineState.NONE);
            assertThat(only(otsu, 3).withholding().yen()).isZero();
        }

        @Test
        void negativeNetWithoutClamping() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).other(deducted(200_000)))
                    .line("2026-03", A, 150_000).run();
            Payroll.Slip slip = only(year, 3);
            assertThat(slip.totalDeductionsYen()).isEqualTo(202_420); // 2,420: 2026 149,000–151,000 甲0
            assertThat(slip.netEstimateYen()).isEqualTo(-52_420);
            assertThat(codes(slip.warnings())).containsExactly(NEGATIVE_NET);
            assertThat(month(year, 3).summary().netEstimateYen()).isEqualTo(-52_420);
        }

        /** §11.4: every place of the member that is its own source, archived or idle ones too. */
        @Test
        void multipleKouCountsEverySourcePlace() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).place(B, "B", otsu())
                    .place(C, "C (đã nghỉ)", kou(1)) // no shift this year
                    .line("2026-03", A, 150_000).line("2026-03", B, 150_000).run();
            assertThat(slip(year, 3, A).warnings()).containsExactly(PayrollTexts.warning(MULTIPLE_KOU));
            assertThat(slip(year, 3, B).warnings()).isEmpty();
            assertThat(slip(year, 3, A).status()).isEqualTo(Status.COMPLETE); // a hint, not a reason
        }

        @Test
        void aSharingPlaceWithKouIsNoSource() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).place(B, "B", kou(0).source(A))
                    .line("2026-03", A, 150_000).run();
            assertThat(only(year, 3).warnings()).isEmpty();
        }

        @Test
        void warningsFollowTheOrderOfTheTable() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0).offset(null).health(deducted(15_000)))
                    .place(C, "C", kou(0)).line(wageAndNoWage("2026-03", A, 10_000, 60)).run();
            assertThat(codes(only(year, 3).warnings())).containsExactly(PAY_MONTH_ASSUMED, MULTIPLE_KOU, NO_WAGE,
                    BASE_CLAMPED, NEGATIVE_NET);
        }
    }

    // ================================================================== months, ordering, summary, edges

    @Nested
    class YearShape {

        @Test
        void twelveMonthsWithTheirTableAndTheNotes() {
            Payroll.Year year = new Req(2026).run();
            assertThat(year.year()).isEqualTo(2026);
            assertThat(year.months()).hasSize(12);
            assertThat(year.months()).extracting(Payroll.Month::payMonth).containsExactly("2026-01", "2026-02",
                    "2026-03", "2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09", "2026-10",
                    "2026-11", "2026-12");
            assertThat(year.months()).allSatisfy(m -> {
                assertThat(m.taxYear()).isEqualTo(2026);
                assertThat(m.dataset()).isEqualTo(new Payroll.Dataset(2026, "fixture-2026",
                        "令和8年分 源泉徴収税額表 月額表", LABEL_2026,
                        "https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf", "2026-12-22"));
                assertThat(m.slips()).isEmpty();
                assertThat(m.summary()).isEqualTo(new Payroll.Summary(Status.NO_INCOME, 0, 0L, 0L, 0L, null, 0));
            });
            assertThat(codes(year.notes())).containsExactly("OVER_WITHHOLDING", "PAY_DATE", "TREATY", "NOT_INCLUDED");
            assertThat(year.notes()).allSatisfy(n -> assertThat(n.fix()).isNull());
            assertThat(year.separatelyPaid()).extracting(Payroll.SeparateItem::code)
                    .containsExactly("RESIDENT_TAX", "NATIONAL_HEALTH_INSURANCE", "NATIONAL_PENSION");
        }

        @Test
        void linesAreAlwaysTheSixInOrderWithTheirLabels() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0)).line("2026-03", A, 150_000).run();
            assertThat(only(year, 3).lines()).extracting(Payroll.Line::code).containsExactly(LINE_WITHHOLDING_TAX,
                    LINE_RESIDENT_TAX, LINE_HEALTH_INSURANCE, LINE_PENSION_INSURANCE, LINE_EMPLOYMENT_INSURANCE,
                    LINE_OTHER);
            assertThat(only(year, 3).lines()).extracting(Payroll.Line::label).containsExactly(LABEL_2026,
                    "Thuế cư trú (住民税)", "Bảo hiểm y tế (健康保険)", "Bảo hiểm hưu trí (厚生年金)",
                    "Bảo hiểm thất nghiệp (雇用保険)", "Các khoản khấu trừ khác");
        }

        @Test
        void slipsAreOrderedByNameIgnoringCaseThenId() {
            Payroll.Year year = new Req(2026).place(1, "banh mi", kou(0).column(WithholdingColumn.OTSU))
                    .place(3, "akiya", otsu()).place(2, "Akiya", otsu()).place(4, "Cafe", otsu())
                    .line("2026-03", 1, 150_000).line("2026-03", 2, 150_000).line("2026-03", 3, 150_000)
                    .line("2026-03", 4, 150_000).run();
            assertThat(month(year, 3).slips()).extracting(Payroll.Slip::sourcePlaceId).containsExactly(2L, 3L, 1L, 4L);
        }

        /** §11.34: the source first, then by name ignoring case, then by id. */
        @Test
        void placesOfASlipAreOrdered() {
            Payroll.Year year = new Req(2026).place(10, "Zeta", kou(0))
                    .place(11, "beta", new PayrollFixtures.Place().source(10L))
                    .place(13, "alpha", new PayrollFixtures.Place().source(10L))
                    .place(12, "Alpha", new PayrollFixtures.Place().source(10L))
                    .line("2026-03", 11, 10_000).line("2026-03", 13, 10_000).line("2026-03", 12, 10_000)
                    .line("2026-03", 10, 10_000).run();
            assertThat(only(year, 3).places()).extracting(Payroll.PlaceRef::id).containsExactly(10L, 12L, 13L, 11L);
        }

        @Test
        void theMonthSummary() {
            Req req = new Req(2026).place(A, "A", kou(0).resident(deducted(5_700))).place(B, "B", otsu())
                    .place(C, "C", otsu()).line("2026-03", A, 150_000).line("2026-03", B, 200_000)
                    .line(noWage("2026-03", C, 60));
            Payroll.Summary summary = month(req.run(), 3).summary();
            // A: 2,420 (2026 149,000–151,000 甲0) + 5,700; B: 19,700 (2026 199,000–201,000 乙); C: nothing
            assertThat(summary).isEqualTo(new Payroll.Summary(Status.COMPLETE, 350_000, 22_120L, 27_820L,
                    350_000L - 27_820L, null, 3));
            // a fourth, INCOMPLETE slip: the sums it lacks become null
            long d = 4;
            req.place(d, "D", kou(0).column(null)).line("2026-03", d, 150_000);
            Payroll.Summary withIncomplete = month(req.run(), 3).summary();
            assertThat(withIncomplete.status()).isEqualTo(Status.INCOMPLETE);
            assertThat(withIncomplete.grossYen()).isEqualTo(500_000);
            assertThat(withIncomplete.withholdingYen()).isNull();
            assertThat(withIncomplete.deductionsYen()).isNull();
            assertThat(withIncomplete.netEstimateYen()).isNull();
            assertThat(withIncomplete.slipCount()).isEqualTo(4);
            // a fifth, UNSUPPORTED one wins
            long e = 5;
            req.place(e, "E", kou(0).period(PayPeriod.OTHER)).line("2026-03", e, 150_000);
            assertThat(month(req.run(), 3).summary().status()).isEqualTo(Status.UNSUPPORTED);
        }

        @Test
        void nullPartsOfTheRequestReadAsEmpty() {
            Payroll.Year year = PayrollCalculator.compute(new PayrollRequest(2026, null, null, null, null, null,
                    PayrollFixtures.TABLES, PayrollFixtures.RULES));
            assertThat(year.months()).hasSize(12);
            assertThat(year.separatelyPaid()).extracting(Payroll.SeparateItem::state)
                    .containsExactly("UNKNOWN", "UNKNOWN", "UNKNOWN");
            Payroll.Year noMember = PayrollCalculator.compute(new PayrollRequest(2026,
                    List.of(line("2026-03", A, 150_000, 0)), List.of(), null, null, null, PayrollFixtures.TABLES,
                    PayrollFixtures.RULES));
            assertThat(codes(only(noMember, 3).reasons())).startsWith(RESIDENCY_UNKNOWN);
            assertThatThrownBy(() -> PayrollCalculator.compute(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> PayrollCalculator.compute(new PayrollRequest(2026, null, null, null, null, null,
                    null, PayrollFixtures.RULES))).isInstanceOf(NullPointerException.class);
        }

        @Test
        void separatelyPaidItems() {
            Payroll.Year year = new Req(2026).member(member(TaxResidency.RESIDENT, ResidentTaxStatus.SEPARATE, null,
                    new SeparateCost(SeparateStatus.PAID_SEPARATELY, null),
                    new SeparateCost(SeparateStatus.NOT_APPLICABLE, null))).run();
            assertThat(year.separatelyPaid()).containsExactly(
                    new Payroll.SeparateItem("RESIDENT_TAX", "Thuế cư trú tự nộp (住民税・普通徴収)", "SEPARATE", null,
                            "INSTALLMENT"),
                    new Payroll.SeparateItem("NATIONAL_HEALTH_INSURANCE", "Bảo hiểm y tế quốc dân (国民健康保険)",
                            "SEPARATE", null, "MONTH"),
                    new Payroll.SeparateItem("NATIONAL_PENSION", "Lương hưu quốc dân (国民年金)", "NOT_APPLICABLE", null,
                            null));
            Payroll.Year withAmounts = new Req(2026).member(member(TaxResidency.RESIDENT, ResidentTaxStatus.NOT_YET,
                    7_000L, new SeparateCost(SeparateStatus.EXEMPTED_OR_DEFERRED, 2_000L),
                    new SeparateCost(SeparateStatus.PAID_SEPARATELY, 17_510L))).run();
            assertThat(withAmounts.separatelyPaid()).containsExactly(
                    new Payroll.SeparateItem("RESIDENT_TAX", "Thuế cư trú tự nộp (住民税・普通徴収)", "NONE", null, null),
                    new Payroll.SeparateItem("NATIONAL_HEALTH_INSURANCE", "Bảo hiểm y tế quốc dân (国民健康保険)",
                            "DEFERRED", null, null),
                    new Payroll.SeparateItem("NATIONAL_PENSION", "Lương hưu quốc dân (国民年金)", "SEPARATE", 17_510L,
                            "MONTH"));
        }

        @Test
        void slipSettingsShowWhatWasUsed() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(2).student(true).offset(0))
                    .line("2026-03", A, 200_000).run();
            assertThat(only(year, 3).settings()).isEqualTo(new Payroll.SlipSettings("RESIDENT", "MONTHLY", 0, false,
                    "KOU", 2, true, 3));
            // 2026 199,000–201,000: 甲3 is not an official cell of the fixture, so no tax is asserted here
        }

        @Test
        void linesAndRecordsWithoutAMonthAreSkipped() {
            Payroll.Year year = new Req(2026).place(A, "A", kou(0))
                    .line(new IncomeLine(null, A, 1, 60, 0, 0, 1, 0, false, 150_000, 0, 0, 0))
                    .record(new RecordedPay(1, null, A, 150_000, null, null, null)).run();
            assertThat(year.months()).allSatisfy(m -> assertThat(m.slips()).isEmpty());
        }
    }
}
