package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code GET /api/me/work/payroll?year=} end to end (after-tax contract §6.1, §9: TC-14, TC-20, TC-21, TC-23, TC-28):
 * settings and shifts written through the API or straight into the tables, the numbers expected from the official
 * rows of contract §9 (2026 table: 149,000–151,000 甲0 2,420 / 乙 8,300; 151,000–153,000 甲0 2,520; 2027: 150,000 甲0
 * 2,080), never from the code under test.
 */
class WorkPayrollFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    /** Monthly, paid in the month worked, 甲 with nobody, resident tax 5,700 withheld, no insurance. */
    private static final String KOU0 = """
            {"payPeriod":"MONTHLY","payMonthOffset":%d,"withholdingColumn":"%s","dependents":0,"workingStudent":false,
             "residentTax":{"mode":"DEDUCTED","monthlyYen":5700},"healthInsurance":{"mode":"NOT_APPLICABLE"},
             "pensionInsurance":{"mode":"NOT_APPLICABLE"},"employmentInsurance":{"mode":"NOT_APPLICABLE"},
             "otherDeduction":{"mode":"NOT_APPLICABLE"}}""";

    private long placeWithWage(long me, String name, int wage) throws Exception {
        ResultActions created = postAs(me, BASE + "/places", """
                {"name":"%s","category":"KONBINI","wage":{"hourlyWageYen":%d}}""".formatted(name, wage));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/place/id").asLong();
    }

    private void placeSettings(long me, long place, int offset, String column) throws Exception {
        ResultActions saved = putAs(me, BASE + "/places/" + place + "/payroll", KOU0.formatted(offset, column));
        assertThat(status(saved)).as(body(saved)).isEqualTo(200);
    }

    private void resident(long me) throws Exception {
        ResultActions saved = putAs(me, BASE + "/tax-settings", """
                {"residency":"RESIDENT","residentTax":{"status":"PAYROLL"},
                 "nationalHealthInsurance":{"status":"NOT_APPLICABLE"},"nationalPension":{"status":"NOT_APPLICABLE"}}""");
        assertThat(status(saved)).as(body(saved)).isEqualTo(200);
    }

    /**
     * Twenty-five 4-hour shifts of the month at 09:00–13:00, skipping the 7th, 14th, 21st, 28th and 30th, so no 7-date
     * window reaches 28 hours and no week 40: at 1,500 yen exactly 150,000 yen, no night, no overtime.
     */
    private void twentyFiveShifts(long me, long place, YearMonth month, String status) {
        int made = 0;
        for (int day = 1; made < 25; day++) {
            if (Set.of(7, 14, 21, 28, 30).contains(day)) {
                continue;
            }
            LocalDate date = month.atDay(day);
            insertShift(me, place, date.atTime(9, 0), date.atTime(13, 0), status);
            made++;
        }
    }

    private JsonNode payroll(long me, int year) throws Exception {
        ResultActions result = getAs(me, BASE + "/payroll?year=" + year);
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        JsonNode data = tree(result).get("data");
        assertThat(data.get("year").asInt()).isEqualTo(year);
        assertThat(data.get("months")).hasSize(12);
        return data;
    }

    private static JsonNode month(JsonNode data, int month) {
        return data.get("months").get(month - 1);
    }

    private static List<String> codes(JsonNode list) {
        return StreamSupport.stream(list.spliterator(), false).map(n -> n.get("code").asText()).toList();
    }

    /** A member, resident, one place at 1,500 yen with {@code column}, 150,000 yen worked in November 2026. */
    private long[] november150000(String column) throws Exception {
        long me = member();
        resident(me);
        long lawson = placeWithWage(me, "Lawson", 1500);
        placeSettings(me, lawson, 0, column);
        twentyFiveShifts(me, lawson, YearMonth.of(2026, 11), "COMPLETED");
        return new long[]{me, lawson};
    }

    // ---------------------------------------------------------------- TC-14

    @Test
    void tc14Kou0WithResidentTaxGives2420And141880() throws Exception {
        long[] book = november150000("KOU");
        long me = book[0];
        JsonNode data = payroll(me, 2026);
        assertThat(data.get("today").asText()).isEqualTo("2026-12-16");
        assertThat(data.get("memberSettingsSaved").asBoolean()).isTrue();

        JsonNode november = month(data, 11);
        assertThat(november.get("payMonth").asText()).isEqualTo("2026-11");
        assertThat(november.get("taxYear").asInt()).isEqualTo(2026);
        assertThat(november.at("/dataset/taxYear").asInt()).isEqualTo(2026);
        assertThat(november.get("slips")).hasSize(1);
        JsonNode slip = november.at("/slips/0");
        assertThat(slip.get("sourcePlaceId").asLong()).isEqualTo(book[1]);
        assertThat(slip.get("sourceName").asText()).isEqualTo("Lawson");
        assertThat(slip.get("workMonths").toString()).isEqualTo("[\"2026-11\"]");
        assertThat(slip.get("basis").asText()).isEqualTo("ESTIMATE");
        assertThat(slip.get("status").asText()).isEqualTo("COMPLETE");
        assertThat(slip.get("reasons")).isEmpty();
        assertThat(slip.get("grossYen").asLong()).isEqualTo(150_000);
        assertThat(slip.get("taxableYen").asLong()).isEqualTo(150_000);
        assertThat(slip.get("socialInsuranceYen").asLong()).isZero();
        assertThat(slip.get("withholdingBaseYen").asLong()).isEqualTo(150_000);
        assertThat(slip.at("/settings/count").asInt()).isZero();
        JsonNode withholding = slip.get("withholding");
        assertThat(withholding.get("state").asText()).isEqualTo("AMOUNT");
        assertThat(withholding.get("yen").asLong()).isEqualTo(2_420);
        assertThat(withholding.get("rowLower").asLong()).isEqualTo(149_000);
        assertThat(withholding.get("rowUpper").asLong()).isEqualTo(151_000);
        assertThat(withholding.get("rule").asText()).isEqualTo("ROW");
        JsonNode lines = slip.get("lines");
        assertThat(codes(lines)).containsExactly("WITHHOLDING_TAX", "RESIDENT_TAX", "HEALTH_INSURANCE",
                "PENSION_INSURANCE", "EMPLOYMENT_INSURANCE", "OTHER");
        assertThat(lines.at("/0/yen").asLong()).isEqualTo(2_420);
        assertThat(lines.at("/0/source").asText()).isEqualTo("TABLE");
        assertThat(lines.at("/1/state").asText()).isEqualTo("AMOUNT");
        assertThat(lines.at("/1/yen").asLong()).isEqualTo(5_700);
        assertThat(lines.at("/1/source").asText()).isEqualTo("SETTINGS");
        for (int i = 2; i < 6; i++) {
            assertThat(lines.get(i).get("state").asText()).as(lines.get(i).toString()).isEqualTo("NOT_APPLICABLE");
        }
        assertThat(slip.get("totalDeductionsYen").asLong()).isEqualTo(8_120);
        assertThat(slip.get("netEstimateYen").asLong()).isEqualTo(141_880);
        assertThat(slip.get("recorded").isNull()).isTrue();
        assertThat(slip.get("warnings")).isEmpty();

        JsonNode summary = november.get("summary");
        assertThat(summary.get("status").asText()).isEqualTo("COMPLETE");
        assertThat(summary.get("grossYen").asLong()).isEqualTo(150_000);
        assertThat(summary.get("withholdingYen").asLong()).isEqualTo(2_420);
        assertThat(summary.get("deductionsYen").asLong()).isEqualTo(8_120);
        assertThat(summary.get("netEstimateYen").asLong()).isEqualTo(141_880);
        assertThat(summary.get("recordedNetYen").isNull()).isTrue();
        assertThat(summary.get("slipCount").asInt()).isEqualTo(1);

        // a month without work
        JsonNode december = month(data, 12);
        assertThat(december.get("slips")).isEmpty();
        assertThat(december.at("/summary/status").asText()).isEqualTo("NO_INCOME");
        assertThat(december.at("/summary/slipCount").asInt()).isZero();
    }

    @Test
    void theAnswerHasEveryPartOfTheContract() throws Exception {
        long me = member();
        JsonNode data = payroll(me, 2026);
        assertThat(data.get("memberSettingsSaved").asBoolean()).isFalse();
        for (int m = 1; m <= 12; m++) {
            assertThat(month(data, m).get("payMonth").asText()).isEqualTo(YearMonth.of(2026, m).toString());
            assertThat(month(data, m).at("/summary/status").asText()).isEqualTo("NO_INCOME");
        }
        assertThat(codes(data.get("separatelyPaid"))).containsExactly("RESIDENT_TAX", "NATIONAL_HEALTH_INSURANCE",
                "NATIONAL_PENSION");
        assertThat(codes(data.get("notes"))).containsExactly("OVER_WITHHOLDING", "PAY_DATE", "TREATY", "NOT_INCLUDED");
        List<Integer> years = StreamSupport.stream(data.get("datasets").spliterator(), false)
                .map(n -> n.get("taxYear").asInt()).toList();
        assertThat(years).contains(2026, 2027).isSorted();
        assertThat(data.at("/labels/netEstimate").asText()).isEqualTo("Lương thực nhận dự kiến");
        assertThat(data.at("/labels/states").toString()).isEqualTo("{\"NONE\":\"Không phát sinh\","
                + "\"NOT_APPLICABLE\":\"Không áp dụng\",\"UNKNOWN\":\"Chưa xác định\",\"UNSUPPORTED\":\"Chưa hỗ trợ\"}");
        assertThat(data.at("/labels/statuses").toString()).isEqualTo("{\"COMPLETE\":\"Đủ thông tin\","
                + "\"INCOMPLETE\":\"Chưa đủ thông tin\",\"UNSUPPORTED\":\"Chưa hỗ trợ\","
                + "\"NO_INCOME\":\"Không có thu nhập\"}");
        assertThat(data.at("/labels/separateStates").toString()).isEqualTo("{\"SEPARATE\":\"Đóng riêng\","
                + "\"PAYROLL\":\"Trừ qua lương\",\"NONE\":\"Không phát sinh\",\"DEFERRED\":\"Được miễn hoặc hoãn\","
                + "\"NOT_APPLICABLE\":\"Không áp dụng\",\"UNKNOWN\":\"Chưa xác định\"}");
        assertThat(data.get("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        assertThat(data.get("payrollDisclaimer").asText()).isEqualTo(WorkWarnings.PAYROLL_DISCLAIMER);

        // the year as /income: blank = this year, 2000 … next year, else 400 on "year"
        assertThat(tree(getAs(me, BASE + "/payroll")).at("/data/year").asInt()).isEqualTo(2026);
        assertThat(status(getAs(me, BASE + "/payroll?year=2027"))).isEqualTo(200);
        for (String bad : List.of("2028", "1999", "26", "abcd", "2026.0")) {
            ResultActions refused = getAs(me, BASE + "/payroll?year=" + bad);
            assertThat(status(refused)).as(bad).isEqualTo(400);
            assertThat(tree(refused).at("/data/year").asText()).as(bad).isEqualTo("Năm không hợp lệ.");
        }
    }

    // ---------------------------------------------------------------- TC-20

    @Test
    void tc20TheTaxFollowsTheRowWhenAShiftIsAddedThenDeleted() throws Exception {
        long[] book = november150000("KOU");
        long me = book[0];
        assertThat(month(payroll(me, 2026), 11).at("/slips/0/withholding/yen").asLong()).isEqualTo(2_420);

        // one more hour at 1,500 yen: 151,500 → the row 151,000–153,000
        ResultActions added = postAs(me, BASE + "/shifts", shiftJson(book[1], "2026-11-30T10:00", "2026-11-30T11:00",
                0, true, null));
        if (status(added) == 409) {
            added = postAs(me, BASE + "/shifts", shiftJson(book[1], "2026-11-30T10:00", "2026-11-30T11:00", 0, true,
                    tree(added).at("/data/confirmToken").asText()));
        }
        assertThat(status(added)).as(body(added)).isEqualTo(201);
        long shiftId = tree(added).at("/data/shift/id").asLong();
        JsonNode slip = month(payroll(me, 2026), 11).at("/slips/0");
        assertThat(slip.get("grossYen").asLong()).isEqualTo(151_500);
        assertThat(slip.at("/withholding/yen").asLong()).isEqualTo(2_520);
        assertThat(slip.at("/withholding/rowLower").asLong()).isEqualTo(151_000);
        assertThat(slip.at("/withholding/rowUpper").asLong()).isEqualTo(153_000);
        assertThat(slip.get("netEstimateYen").asLong()).isEqualTo(151_500 - 2_520 - 5_700);

        ResultActions deleted = deleteAs(me, BASE + "/shifts/" + shiftId);
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        slip = month(payroll(me, 2026), 11).at("/slips/0");
        assertThat(slip.get("grossYen").asLong()).isEqualTo(150_000);
        assertThat(slip.at("/withholding/yen").asLong()).isEqualTo(2_420);
        assertThat(slip.get("netEstimateYen").asLong()).isEqualTo(141_880);
    }

    // ---------------------------------------------------------------- TC-21

    @Test
    void tc21TheSamePayUnderOtsuGives8300() throws Exception {
        long[] book = november150000("OTSU");
        JsonNode slip = month(payroll(book[0], 2026), 11).at("/slips/0");
        assertThat(slip.get("status").asText()).isEqualTo("COMPLETE");
        assertThat(slip.at("/settings/withholdingColumn").asText()).isEqualTo("OTSU");
        assertThat(slip.at("/settings/count").isNull()).isTrue();
        assertThat(slip.at("/withholding/yen").asLong()).isEqualTo(8_300);
        assertThat(slip.get("totalDeductionsYen").asLong()).isEqualTo(8_300 + 5_700);
        assertThat(slip.get("netEstimateYen").asLong()).isEqualTo(150_000 - 8_300 - 5_700);

        // switching the place back to 甲 changes it back at once
        placeSettings(book[0], book[1], 0, "KOU");
        assertThat(month(payroll(book[0], 2026), 11).at("/slips/0/withholding/yen").asLong()).isEqualTo(2_420);
    }

    // ---------------------------------------------------------------- TC-23

    @Test
    void tc23APayYearWithoutATableIsUnsupportedButRecordsStillShow() throws Exception {
        long me = member();
        resident(me);
        long lawson = placeWithWage(me, "Lawson", 1500);
        placeSettings(me, lawson, 0, "KOU");
        // October 2025: estimated only
        for (int day = 6; day <= 9; day++) {
            LocalDate date = LocalDate.of(2025, 10, day);
            insertShift(me, lawson, date.atTime(9, 0), date.atTime(13, 0), "COMPLETED");
        }
        // November 2025: the payslip was typed
        ResultActions record = postAs(me, BASE + "/pay-records", """
                {"workPlaceId":%d,"month":"2025-11","grossYen":150000,"netYen":141000,
                 "deductions":{"incomeTaxYen":2400,"residentTaxYen":5700}}""".formatted(lawson));
        assertThat(status(record)).as(body(record)).isEqualTo(201);

        JsonNode data = payroll(me, 2025);
        JsonNode october = month(data, 10);
        assertThat(october.get("taxYear").asInt()).isEqualTo(2025);
        assertThat(october.get("dataset").isNull()).isTrue();
        JsonNode slip = october.at("/slips/0");
        assertThat(slip.get("grossYen").asLong()).isEqualTo(24_000);
        assertThat(slip.get("status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(codes(slip.get("reasons"))).containsExactly("NO_TABLE");
        assertThat(slip.at("/reasons/0/message").asText())
                .isEqualTo("Chưa có bảng thuế cho lương trả trong năm 2025, nên chưa ước tính được thuế của tháng này.");
        assertThat(slip.at("/withholding/state").asText()).isEqualTo("UNSUPPORTED");
        assertThat(slip.at("/withholding/yen").isNull()).isTrue();
        assertThat(slip.at("/withholding/label").asText()).isEqualTo("Thuế thu nhập khấu trừ tại nguồn");
        assertThat(slip.get("netEstimateYen").isNull()).isTrue();
        assertThat(october.at("/summary/status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(october.at("/summary/withholdingYen").isNull()).isTrue();
        assertThat(october.at("/summary/netEstimateYen").isNull()).isTrue();

        JsonNode november = month(data, 11);
        JsonNode recorded = november.at("/slips/0");
        assertThat(recorded.get("basis").asText()).isEqualTo("RECORDED");
        assertThat(recorded.get("status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(recorded.at("/withholding/yen").isNull()).isTrue();
        assertThat(recorded.at("/recorded/grossYen").asLong()).isEqualTo(150_000);
        assertThat(recorded.at("/recorded/netYen").asLong()).isEqualTo(141_000);
        assertThat(recorded.at("/recorded/incomeTaxYen").asLong()).isEqualTo(2_400);
        assertThat(recorded.at("/lines/1/yen").asLong()).isEqualTo(5_700);
        assertThat(recorded.at("/lines/1/source").asText()).isEqualTo("RECORDED");
        assertThat(november.at("/summary/grossYen").asLong()).isEqualTo(150_000);
        assertThat(november.at("/summary/recordedNetYen").asLong()).isEqualTo(141_000);
        assertThat(november.at("/summary/netEstimateYen").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- TC-28

    @Test
    void tc28DecemberWorkPaidInJanuaryUsesTheTableOfTheNextYear() throws Exception {
        long me = member();
        resident(me);
        long lawson = placeWithWage(me, "Lawson", 1500);
        placeSettings(me, lawson, 1, "KOU");
        twentyFiveShifts(me, lawson, YearMonth.of(2026, 12), "PLANNED");

        JsonNode january = month(payroll(me, 2027), 1);
        assertThat(january.get("payMonth").asText()).isEqualTo("2027-01");
        assertThat(january.get("taxYear").asInt()).isEqualTo(2027);
        assertThat(january.at("/dataset/taxYear").asInt()).isEqualTo(2027);
        JsonNode slip = january.at("/slips/0");
        assertThat(slip.get("workMonths").toString()).isEqualTo("[\"2026-12\"]");
        assertThat(slip.get("grossYen").asLong()).isEqualTo(150_000);
        assertThat(slip.at("/withholding/yen").asLong()).isEqualTo(2_080);
        assertThat(slip.get("netEstimateYen").asLong()).isEqualTo(150_000 - 2_080 - 5_700);

        // nothing of it in December 2026
        JsonNode december = month(payroll(me, 2026), 12);
        assertThat(december.get("slips")).isEmpty();
        assertThat(december.at("/summary/slipCount").asInt()).isZero();
    }
}
