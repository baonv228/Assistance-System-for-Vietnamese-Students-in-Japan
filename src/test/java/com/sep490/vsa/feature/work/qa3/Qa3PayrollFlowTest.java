package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of {@code GET /api/me/work/payroll} end to end (contract §6.1, Phase 1 TC-01, 11, 12, 14, 20, 21, 23,
 * 25, 26, 27, 28): shifts, pay records and settings go in through the API, the slips come out as JSON. Expected taxes
 * are official cells of the 国税庁 月額表 (row named next to each value); every other number is the contract's
 * arithmetic (§2.3) on them.
 */
class Qa3PayrollFlowTest extends Qa3Support {

    /** Monday 2 November 2026 (work month 2026-11). */
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);

    private static void assertWithholding(JsonNode slip, String state, Long yen, Long lower, Long upper, String rule,
                                          String label) {
        JsonNode w = slip.path("withholding");
        assertThat(w.path("state").asText()).as("withholding of " + slip).isEqualTo(state);
        assertThat(yen(w.path("yen"))).as("withholding yen of " + slip).isEqualTo(yen);
        assertThat(yen(w.path("rowLower"))).as("rowLower").isEqualTo(lower);
        assertThat(yen(w.path("rowUpper"))).as("rowUpper").isEqualTo(upper);
        assertThat(w.path("rule").isNull() ? null : w.path("rule").asText()).as("rule").isEqualTo(rule);
        assertThat(w.path("label").asText()).isEqualTo(label);
        JsonNode taxLine = line(slip, "WITHHOLDING_TAX");
        assertThat(taxLine.path("label").asText()).isEqualTo(label);
        assertThat(taxLine.path("state").asText()).isEqualTo(state);
        assertThat(yen(taxLine.path("yen"))).isEqualTo(yen);
    }

    private static void assertLine(JsonNode slip, String code, String state, Long yen, String source) {
        JsonNode l = line(slip, code);
        assertThat(l.path("state").asText()).as(code + " of " + slip).isEqualTo(state);
        assertThat(yen(l.path("yen"))).as(code + " yen").isEqualTo(yen);
        assertThat(l.path("source").isNull() ? null : l.path("source").asText()).as(code + " source")
                .isEqualTo(source);
    }

    private static void assertTotals(JsonNode slip, Long total, Long net) {
        assertThat(yen(slip.path("totalDeductionsYen"))).as("total of " + slip).isEqualTo(total);
        assertThat(yen(slip.path("netEstimateYen"))).as("net of " + slip).isEqualTo(net);
    }

    private static void assertMessages(JsonNode messages, Map<String, Qa3Texts.Text> texts, String... expected) {
        assertThat(codes(messages)).containsExactly(expected);
        for (JsonNode m : messages) {
            Qa3Texts.Text text = texts.get(m.path("code").asText());
            if (!"NO_TABLE".equals(m.path("code").asText())) {
                assertThat(m.path("message").asText()).isEqualTo(text.message());
                assertThat(m.path("fix").isNull() ? null : m.path("fix").asText()).isEqualTo(text.fix());
            }
        }
    }

    /** A member who declared the general tax information (resident, nothing paid apart). */
    private long declaredMember() throws Exception {
        long me = member();
        putTax(me, resident());
        return me;
    }

    /** PUT a shift of the day from {@code fromHour}:00 to {@code toHour}:00 (a 409 WMSG-05 is confirmed). */
    private void editShift(long me, long id, long place, LocalDate day, int fromHour, int toHour) throws Exception {
        Map<String, Object> body = obj("workPlaceId", place, "start", day.atTime(fromHour, 0).format(MINUTE),
                "end", day.atTime(toHour, 0).format(MINUTE), "breakMinutes", 0, "completed", true);
        ResultActions first = putAs(me, BASE + "/shifts/" + id, js(body));
        JsonNode answer = tree(first);
        if (status(first) == 409 && "WMSG-05".equals(answer.at("/data/code").asText())) {
            body.put("confirmToken", answer.at("/data/confirmToken").asText());
            first = putAs(me, BASE + "/shifts/" + id, js(body));
        }
        ok(first, 200);
    }

    // ================================================================= §6.1 shape

    @Test
    void anEmptyYearHasTheWholeShape() throws Exception {
        long me = member();
        JsonNode p = payroll(me, 2026);
        assertThat(p.path("year").asInt()).isEqualTo(2026);
        assertThat(p.path("today").asText()).isEqualTo("2026-12-16");                  // the test clock (Japan)
        assertThat(p.path("months")).hasSize(12);
        for (int i = 0; i < 12; i++) {
            JsonNode m = p.path("months").get(i);
            assertThat(m.path("payMonth").asText()).isEqualTo(String.format("2026-%02d", i + 1));
            assertThat(m.path("taxYear").asInt()).isEqualTo(2026);
            assertThat(m.at("/dataset/taxYear").asInt()).isEqualTo(2026);
            assertThat(m.at("/dataset/labelVi").asText()).isEqualTo(Qa3Texts.LABEL_2026);
            assertThat(m.path("slips")).isEmpty();
            // §11.7
            JsonNode s = m.path("summary");
            assertThat(s.path("status").asText()).isEqualTo("NO_INCOME");
            assertThat(s.path("grossYen").asLong()).isZero();
            assertThat(yen(s.path("withholdingYen"))).isEqualTo(0L);
            assertThat(yen(s.path("deductionsYen"))).isEqualTo(0L);
            assertThat(yen(s.path("netEstimateYen"))).isEqualTo(0L);
            assertThat(s.path("recordedNetYen").isNull()).isTrue();
            assertThat(s.path("slipCount").asInt()).isZero();
        }
        assertThat(codes(p.path("separatelyPaid"))).containsExactlyElementsOf(Qa3Texts.SEPARATE_CODES);
        for (JsonNode item : p.path("separatelyPaid")) {
            assertThat(item.path("label").asText()).isEqualTo(Qa3Texts.SEPARATE_LABELS.get(item.path("code").asText()));
            assertThat(item.path("state").asText()).isEqualTo("UNKNOWN");
            assertThat(item.path("yen").isNull()).isTrue();
            assertThat(item.path("per").isNull()).isTrue();
        }
        assertThat(codes(p.path("notes"))).containsExactlyElementsOf(Qa3Texts.NOTE_CODES);
        for (int i = 0; i < 4; i++) {
            assertThat(p.at("/notes/" + i + "/message").asText()).isEqualTo(Qa3Texts.NOTE_MESSAGES.get(i));
            assertThat(p.at("/notes/" + i + "/fix").isNull()).isTrue();
        }
        JsonNode datasets = p.path("datasets");
        assertThat(datasets).hasSize(2);
        assertThat(datasets.at("/0/taxYear").asInt()).isEqualTo(2026);                   // oldest first
        assertThat(datasets.at("/0/labelVi").asText()).isEqualTo(Qa3Texts.LABEL_2026);
        assertThat(datasets.at("/0/titleJa").asText()).isEqualTo("令和8年分 源泉徴収税額表 月額表");
        assertThat(datasets.at("/0/sourceUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf");
        assertThat(datasets.at("/1/taxYear").asInt()).isEqualTo(2027);
        assertThat(datasets.at("/1/labelVi").asText()).isEqualTo(Qa3Texts.LABEL_2027);
        assertThat(p.path("memberSettingsSaved").asBoolean(true)).isFalse();
        JsonNode labels = p.path("labels");
        assertThat(labels.path("netEstimate").asText()).isEqualTo(Qa3Texts.NET_ESTIMATE);
        assertThat(json.convertValue(labels.path("states"), Map.class)).isEqualTo(Qa3Texts.STATES);
        assertThat(json.convertValue(labels.path("statuses"), Map.class)).isEqualTo(Qa3Texts.STATUSES);
        assertThat(json.convertValue(labels.path("separateStates"), Map.class)).isEqualTo(Qa3Texts.SEPARATE_STATES);
        assertThat(p.path("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        assertThat(p.path("payrollDisclaimer").asText()).isEqualTo(Qa3Texts.PAYROLL_DISCLAIMER);

        // a year without a table: no dataset in any month (Q-07)
        for (JsonNode m : payroll(me, 2025).path("months")) {
            assertThat(m.path("dataset").isNull()).as(m.toString()).isTrue();
            assertThat(m.path("taxYear").asInt()).isEqualTo(2025);
        }
        // the 2027 months use the 2027 table
        assertThat(month(payroll(me, 2027), "2027-01").at("/dataset/labelVi").asText()).isEqualTo(Qa3Texts.LABEL_2027);
    }

    @Test
    void theYearIsCheckedLikeIncome() throws Exception {
        long me = member();
        assertThat(ok(getAs(me, BASE + "/payroll"), 200).path("year").asInt()).isEqualTo(2026);
        assertThat(ok(getAs(me, BASE + "/payroll?year="), 200).path("year").asInt()).isEqualTo(2026);
        assertThat(payroll(me, 2000).path("year").asInt()).isEqualTo(2000);
        assertThat(payroll(me, 2027).path("year").asInt()).isEqualTo(2027);           // next Japan year
        for (String bad : List.of("1999", "2028", "abc", "20266", "-2026", "2026.0")) {
            assertField(getAs(me, BASE + "/payroll?year=" + bad), "year", "Năm không hợp lệ.");
        }
    }

    // ================================================================= TC-14, TC-20, TC-21 through shifts

    @Test
    void tc14_aShiftOf150000WithResidentTaxWithheld() throws Exception {
        long me = declaredMember();
        long a = placeWithWage(me, "Lawson Ueno");
        putPlacePayroll(me, a, with(kou(0), "residentTax", deducted(5_700)));
        shift150k(me, a, NOV_2);
        JsonNode m = month(payroll(me, 2026), "2026-11");
        JsonNode s = slip(m, a);
        assertThat(s.path("basis").asText()).isEqualTo("ESTIMATE");
        assertThat(s.path("status").asText()).isEqualTo("COMPLETE");
        assertThat(s.path("reasons")).isEmpty();
        assertThat(s.path("warnings")).isEmpty();
        assertThat(s.path("sourceName").asText()).isEqualTo("Lawson Ueno");
        assertThat(ids(s.path("places"))).containsExactly(a);
        assertThat(s.path("workMonths").toString()).isEqualTo("[\"2026-11\"]");
        assertThat(s.path("grossYen").asLong()).isEqualTo(150_000);                    // 7.5 h × 20,000
        assertThat(s.path("taxableYen").asLong()).isEqualTo(150_000);
        assertThat(yen(s.path("socialInsuranceYen"))).isEqualTo(0L);
        assertThat(yen(s.path("withholdingBaseYen"))).isEqualTo(150_000L);
        // 令和8年分 月額表 row 149,000–151,000 甲0 = 2,420
        assertWithholding(s, "AMOUNT", 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertThat(line(s, "WITHHOLDING_TAX").path("source").asText()).isEqualTo("TABLE");
        assertLine(s, "RESIDENT_TAX", "AMOUNT", 5_700L, "SETTINGS");
        assertLine(s, "HEALTH_INSURANCE", "NOT_APPLICABLE", null, "SETTINGS");
        assertTotals(s, 8_120L, 141_880L);                                              // TC-14
        assertThat(s.path("recorded").isNull()).isTrue();
        JsonNode settings = s.path("settings");
        assertThat(settings.path("residency").asText()).isEqualTo("RESIDENT");
        assertThat(settings.path("payPeriod").asText()).isEqualTo("MONTHLY");
        assertThat(settings.path("payMonthOffset").asInt()).isZero();
        assertThat(settings.path("payMonthAssumed").asBoolean(true)).isFalse();
        assertThat(settings.path("withholdingColumn").asText()).isEqualTo("KOU");
        assertThat(settings.path("count").asInt()).isZero();
        JsonNode sum = m.path("summary");
        assertThat(sum.path("status").asText()).isEqualTo("COMPLETE");
        assertThat(sum.path("grossYen").asLong()).isEqualTo(150_000);
        assertThat(yen(sum.path("withholdingYen"))).isEqualTo(2_420L);
        assertThat(yen(sum.path("deductionsYen"))).isEqualTo(8_120L);
        assertThat(yen(sum.path("netEstimateYen"))).isEqualTo(141_880L);
        assertThat(sum.path("slipCount").asInt()).isEqualTo(1);
    }

    @Test
    void tc20_addingAndDeletingAShiftMovesTheRow() throws Exception {
        long me = declaredMember();
        long a = placeWithWage(me, "Lawson");
        putPlacePayroll(me, a, kou(0));
        shift150k(me, a, NOV_2);
        assertThat(slip(month(payroll(me, 2026), "2026-11"), a).at("/withholding/yen").asLong())
                .isEqualTo(2_420L);                                                      // 2026 149,000–151,000 甲0
        long extra = shift50k(me, a, NOV_2.plusDays(1));
        JsonNode more = slip(month(payroll(me, 2026), "2026-11"), a);
        assertThat(more.path("grossYen").asLong()).isEqualTo(200_000);
        assertWithholding(more, "AMOUNT", 4_340L, 199_000L, 201_000L, "ROW", Qa3Texts.LABEL_2026); // 甲0 4,340
        assertTotals(more, 4_340L, 195_660L);
        ok(deleteAs(me, BASE + "/shifts/" + extra), 200);
        JsonNode back = slip(month(payroll(me, 2026), "2026-11"), a);
        assertThat(back.path("grossYen").asLong()).isEqualTo(150_000);
        assertWithholding(back, "AMOUNT", 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
    }

    @Test
    void tc20_editingAShiftDownBelowTheFirstRow() throws Exception {
        long me = declaredMember();
        long a = placeWithWage(me, "Lawson");
        putPlacePayroll(me, a, kou(0));
        long id = shift150k(me, a, NOV_2);
        editShift(me, id, a, NOV_2, 9, 14);                                             // 5 h × 20,000 = 100,000
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertThat(s.path("grossYen").asLong()).isEqualTo(100_000);
        // 2026 "105,000 円未満" 甲 0
        assertWithholding(s, "NONE", 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026);
        assertTotals(s, 0L, 100_000L);
    }

    @Test
    void tc21_switchingKouToOtsu() throws Exception {
        long me = declaredMember();
        long a = placeWithWage(me, "Lawson");
        putPlacePayroll(me, a, kou(0));
        shift150k(me, a, NOV_2);
        assertThat(slip(month(payroll(me, 2026), "2026-11"), a).at("/withholding/yen").asLong())
                .isEqualTo(2_420L);                                                      // 2026 149,000–151,000 甲0
        putPlacePayroll(me, a, otsu());
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertWithholding(s, "AMOUNT", 8_300L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026); // 乙 8,300
        assertThat(s.at("/settings/count").isNull()).isTrue();
        assertTotals(s, 8_300L, 141_700L);
    }

    @Test
    void tc26_commutingPayIsTakenOutBeforeTheLookup() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", WAGE, 10_000);
        putPlacePayroll(me, a, kou(0));
        shift150k(me, a, NOV_2);
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertThat(s.path("grossYen").asLong()).isEqualTo(160_000);
        assertThat(s.path("transportYen").asLong()).isEqualTo(10_000);
        assertThat(s.path("nonTaxableYen").asLong()).isEqualTo(10_000);              // cap 150,000 (V33 row)
        assertThat(s.path("taxableYen").asLong()).isEqualTo(150_000);
        assertWithholding(s, "AMOUNT", 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertTotals(s, 2_420L, 157_580L);
    }

    @Test
    void tc01_shiftsWithoutAWageAreNoIncome() throws Exception {
        long me = declaredMember();
        long a = place(me, "Chưa có lương", null, null);
        shift150k(me, a, NOV_2);
        JsonNode m = month(payroll(me, 2026), "2026-11");
        JsonNode s = slip(m, a);
        assertThat(s.path("grossYen").asLong()).isZero();
        assertThat(s.path("status").asText()).isEqualTo("NO_INCOME");
        assertThat(s.path("reasons")).isEmpty();
        assertWithholding(s, "NONE", 0L, null, null, null, Qa3Texts.LABEL_2026);
        assertTotals(s, 0L, 0L);
        assertThat(yen(s.path("socialInsuranceYen"))).isEqualTo(0L);
        assertThat(yen(s.path("withholdingBaseYen"))).isEqualTo(0L);
        assertMessages(s.path("warnings"), Qa3Texts.WARNINGS, "PAY_MONTH_ASSUMED", "NO_WAGE");
        assertThat(m.at("/summary/status").asText()).isEqualTo("NO_INCOME");
    }

    // ================================================================= TC-11, TC-12 through pay records

    @Test
    void tc11_twoPayersAreLookedUpApart() throws Exception {
        long me = declaredMember();
        long a = place(me, "a Lawson", null, null);
        long b = place(me, "B FamilyMart", null, null);
        putPlacePayroll(me, a, kou(0));
        putPlacePayroll(me, b, otsu());
        record(me, a, "2026-11", 100_000, null, null, null);
        record(me, b, "2026-11", 50_000, null, null, null);
        JsonNode m = month(payroll(me, 2026), "2026-11");
        assertThat(m.path("slips").findValuesAsText("sourceName")).containsExactly("a Lawson", "B FamilyMart");
        JsonNode sa = slip(m, a);
        JsonNode sb = slip(m, b);
        assertThat(sa.path("basis").asText()).isEqualTo("RECORDED");
        assertWithholding(sa, "NONE", 0L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026); // 2026 甲 < 105,000
        assertWithholding(sb, "AMOUNT", 1_531L, null, null, "BELOW_FIRST_ROW", Qa3Texts.LABEL_2026); // 乙 floor 1,531.5
        JsonNode sum = m.path("summary");
        assertThat(sum.path("grossYen").asLong()).isEqualTo(150_000);
        assertThat(yen(sum.path("withholdingYen"))).isEqualTo(1_531L);               // never 2,420 / 8,300
        assertThat(yen(sum.path("netEstimateYen"))).isEqualTo(148_469L);
        assertThat(sum.path("recordedNetYen").isNull()).isTrue();                      // no netYen typed
        assertThat(sum.path("slipCount").asInt()).isEqualTo(2);
    }

    @Test
    void tc12_twoPlacesOnOnePayslip() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", null, null);
        long b = place(me, "Lawson kho", null, null);
        putPlacePayroll(me, a, kou(0));
        putPlacePayroll(me, b, with(otsu(), "paySourcePlaceId", a));
        record(me, a, "2026-11", 100_000, null, 95_000L, null);
        record(me, b, "2026-11", 50_000, null, 48_000L, null);
        JsonNode m = month(payroll(me, 2026), "2026-11");
        assertThat(m.path("slips")).hasSize(1);
        JsonNode s = slip(m, a);
        assertThat(ids(s.path("places"))).containsExactly(a, b);
        assertThat(s.path("grossYen").asLong()).isEqualTo(150_000);
        assertWithholding(s, "AMOUNT", 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026); // one lookup 甲0
        assertThat(s.at("/recorded/count").asInt()).isEqualTo(2);
        assertThat(yen(s.at("/recorded/netYen"))).isEqualTo(143_000L);
        assertThat(yen(m.at("/summary/recordedNetYen"))).isEqualTo(143_000L);
        JsonNode aSettings = getPlacePayroll(me, a);
        assertThat(ids(aSettings.path("sharedBy"))).containsExactly(b);
    }

    @Test
    void recordedDeductionsReplaceSettingsButTheRecordedIncomeTaxIsNeverUsed() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, with(kou(0), "residentTax", deducted(1_000), "healthInsurance", obj("mode", null)));
        record(me, a, "2026-11", 150_000, null, 140_000L, deductions(9_999L, 5_700L, 0L, null, null, null, null));
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertWithholding(s, "AMOUNT", 2_420L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2026);
        assertLine(s, "RESIDENT_TAX", "AMOUNT", 5_700L, "RECORDED");
        assertLine(s, "HEALTH_INSURANCE", "NONE", 0L, "RECORDED");
        assertThat(s.path("status").asText()).isEqualTo("COMPLETE");
        assertTotals(s, 8_120L, 141_880L);
        assertThat(yen(s.at("/recorded/incomeTaxYen"))).isEqualTo(9_999L);
        assertThat(yen(s.at("/recorded/residentTaxYen"))).isEqualTo(5_700L);
        assertThat(yen(s.at("/recorded/netYen"))).isEqualTo(140_000L);
    }

    // ================================================================= statuses

    @Test
    void tc23_aPayYearWithoutTableIsUnsupportedButShowsTheRecord() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, kou(0));
        record(me, a, "2025-06", 150_000, null, 145_000L, deductions(2_000L, null, null, null, null, null, null));
        JsonNode m = month(payroll(me, 2025), "2025-06");
        assertThat(m.path("dataset").isNull()).isTrue();
        JsonNode s = slip(m, a);
        assertThat(s.path("status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(codes(s.path("reasons"))).containsExactly("NO_TABLE");
        assertThat(s.at("/reasons/0/message").asText()).isEqualTo(Qa3Texts.noTable(2025).message());
        assertThat(s.at("/reasons/0/fix").isNull()).isTrue();
        assertWithholding(s, "UNSUPPORTED", null, null, null, null, Qa3Texts.LABEL_NO_TABLE);
        assertTotals(s, null, null);
        assertThat(yen(s.at("/recorded/netYen"))).isEqualTo(145_000L);
        assertThat(yen(s.at("/recorded/incomeTaxYen"))).isEqualTo(2_000L);
        assertThat(m.at("/summary/status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(yen(m.at("/summary/recordedNetYen"))).isEqualTo(145_000L);
        assertThat(m.at("/summary/netEstimateYen").isNull()).isTrue();
    }

    @Test
    void tc25_aNonResidentIsUnsupported() throws Exception {
        long me = member();
        putTax(me, with(resident(), "residency", "NON_RESIDENT"));
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, kou(0));
        record(me, a, "2026-11", 150_000, null, null, null);
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertThat(s.path("status").asText()).isEqualTo("UNSUPPORTED");
        assertMessages(s.path("reasons"), Qa3Texts.REASONS, "NON_RESIDENT");
        assertWithholding(s, "UNSUPPORTED", null, null, null, null, Qa3Texts.LABEL_2026);
        assertTotals(s, null, null);
    }

    @Test
    void tc27_nothingDeclaredIsIncompleteAndListsEveryReason() throws Exception {
        long me = member();
        long a = place(me, "Lawson", null, null);
        record(me, a, "2026-11", 150_000, null, null, null);
        JsonNode p = payroll(me, 2026);
        assertThat(p.path("memberSettingsSaved").asBoolean(true)).isFalse();
        JsonNode s = slip(month(p, "2026-11"), a);
        assertThat(s.path("status").asText()).isEqualTo("INCOMPLETE");
        assertMessages(s.path("reasons"), Qa3Texts.REASONS, "RESIDENCY_UNKNOWN", "PAY_PERIOD_UNKNOWN",
                "COLUMN_UNKNOWN", "RESIDENT_TAX_UNKNOWN", "HEALTH_INSURANCE_UNKNOWN", "PENSION_INSURANCE_UNKNOWN",
                "EMPLOYMENT_INSURANCE_UNKNOWN", "OTHER_DEDUCTION_UNKNOWN");
        assertMessages(s.path("warnings"), Qa3Texts.WARNINGS, "PAY_MONTH_ASSUMED");
        assertWithholding(s, "UNKNOWN", null, null, null, null, Qa3Texts.LABEL_2026);
        assertTotals(s, null, null);
        assertThat(s.path("socialInsuranceYen").isNull()).isTrue();
        assertThat(s.path("withholdingBaseYen").isNull()).isTrue();
        // declaring the general information removes RESIDENCY_UNKNOWN and RESIDENT_TAX_UNKNOWN (NOT_YET)
        putTax(me, resident());
        JsonNode after = payroll(me, 2026);
        assertThat(after.path("memberSettingsSaved").asBoolean()).isTrue();
        JsonNode s2 = slip(month(after, "2026-11"), a);
        assertThat(codes(s2.path("reasons"))).containsExactly("PAY_PERIOD_UNKNOWN", "COLUMN_UNKNOWN",
                "HEALTH_INSURANCE_UNKNOWN", "PENSION_INSURANCE_UNKNOWN", "EMPLOYMENT_INSURANCE_UNKNOWN",
                "OTHER_DEDUCTION_UNKNOWN");
        assertLine(s2, "RESIDENT_TAX", "NONE", 0L, "MEMBER");
    }

    @Test
    void tc28_workedInDecemberPaidInJanuaryUsesThe2027Table() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, with(kou(0), "payMonthOffset", 1));
        record(me, a, "2026-12", 150_000, null, null, null);
        assertThat(month(payroll(me, 2026), "2026-12").path("slips")).isEmpty();
        JsonNode jan = month(payroll(me, 2027), "2027-01");
        assertThat(jan.path("taxYear").asInt()).isEqualTo(2027);
        JsonNode s = slip(jan, a);
        assertThat(s.path("workMonths").toString()).isEqualTo("[\"2026-12\"]");
        // 令和9年分 月額表 row 149,000–151,000 甲0 = 2,080 (the 2026 table would give 2,420)
        assertWithholding(s, "AMOUNT", 2_080L, 149_000L, 151_000L, "ROW", Qa3Texts.LABEL_2027);
        assertTotals(s, 2_080L, 147_920L);
        // 乙: 2027 149,000–151,000 = 8,100
        putPlacePayroll(me, a, with(otsu(), "payMonthOffset", 1));
        assertThat(slip(month(payroll(me, 2027), "2027-01"), a).at("/withholding/yen").asLong()).isEqualTo(8_100L);
    }

    @Test
    void multipleKouSourcesWarnOnEachSlip() throws Exception {
        long me = declaredMember();
        long a = place(me, "Lawson", null, null);
        long b = place(me, "FamilyMart", null, null);
        long c = place(me, "Kho", null, null);
        putPlacePayroll(me, a, kou(0));
        putPlacePayroll(me, b, kou(0));
        putPlacePayroll(me, c, kou(0));
        archive(me, c);                                                                 // §11.4: archived counts
        record(me, a, "2026-11", 150_000, null, null, null);
        JsonNode s = slip(month(payroll(me, 2026), "2026-11"), a);
        assertMessages(s.path("warnings"), Qa3Texts.WARNINGS, "MULTIPLE_KOU");
        assertThat(s.path("status").asText()).isEqualTo("COMPLETE");                    // a warning never blocks
        assertThat(ids(getPlacePayroll(me, a).path("otherKouSources"))).containsExactlyInAnyOrder(b, c);
        // one 甲 left: no warning
        putPlacePayroll(me, b, otsu());
        putPlacePayroll(me, c, otsu());
        assertThat(slip(month(payroll(me, 2026), "2026-11"), a).path("warnings")).isEmpty();
    }

    @Test
    void separatelyPaidFollowsTheMember() throws Exception {
        long me = member();
        putTax(me, taxSettings("RESIDENT", obj("status", "SEPARATE", "separateYen", 9_000),
                obj("status", "PAID_SEPARATELY", "monthlyYen", 2_000), obj("status", "EXEMPTED_OR_DEFERRED")));
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, with(kou(0), "residentTax", obj("mode", null)));
        record(me, a, "2026-11", 150_000, null, null, null);
        JsonNode p = payroll(me, 2026);
        JsonNode items = p.path("separatelyPaid");
        assertThat(items.at("/0/state").asText()).isEqualTo("SEPARATE");
        assertThat(items.at("/0/yen").asLong()).isEqualTo(9_000);
        assertThat(items.at("/0/per").asText()).isEqualTo("INSTALLMENT");
        assertThat(items.at("/1/state").asText()).isEqualTo("SEPARATE");
        assertThat(items.at("/1/yen").asLong()).isEqualTo(2_000);
        assertThat(items.at("/1/per").asText()).isEqualTo("MONTH");
        assertThat(items.at("/2/state").asText()).isEqualTo("DEFERRED");
        assertThat(items.at("/2/yen").isNull()).isTrue();
        assertThat(items.at("/2/per").isNull()).isTrue();
        JsonNode s = slip(month(p, "2026-11"), a);
        assertLine(s, "RESIDENT_TAX", "NOT_APPLICABLE", null, "MEMBER");             // TC-15
        assertThat(yen(s.path("withholdingBaseYen"))).isEqualTo(150_000L);           // TC-17: 国保 never lowers it
        assertTotals(s, 2_420L, 147_580L);                                              // 2026 149,000–151,000 甲0
    }

    @Test
    void eachMemberSeesOnlyTheirOwnSlips() throws Exception {
        long me = declaredMember();
        long other = declaredMember();
        long a = place(me, "Lawson", null, null);
        putPlacePayroll(me, a, kou(0));
        record(me, a, "2026-11", 150_000, null, null, null);
        for (JsonNode m : payroll(other, 2026).path("months")) {
            assertThat(m.path("slips")).as(m.path("payMonth").asText()).isEmpty();
        }
        assertThat(month(payroll(me, 2026), "2026-11").path("slips")).hasSize(1);
    }
}
