package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.income.Yen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reference income thresholds (BR-W13, D-26, D-27, contract §6.3, §11): the 2026 rows seeded by V34 (NO_TAX_SALARY
 * 1,780,000; STUDENT_DEDUCTION_SALARY 1,630,000), BELOW / NEAR (from 90 %) / OVER, pay records replacing the estimate,
 * transport taken off up to 150,000 yen a month, never "miễn thuế".
 */
class Qa2ThresholdFlowTest extends Qa2Support {

    private static final String NO_TAX = "NO_TAX_SALARY";
    private static final String STUDENT = "STUDENT_DEDUCTION_SALARY";
    private static final String NO_TAX_LABEL = "Lương năm mà 国税庁 nêu là chưa phát sinh thuế thu nhập (chỉ có lương)";
    private static final String STUDENT_LABEL = "Giới hạn lương năm để được 勤労学生控除";
    private static final String QA_CODE = "QA2_UNVERIFIED_TEST";

    @AfterEach
    void removeAddedRows() {
        jdbc.update("DELETE FROM work_rules WHERE rule_code = ?", QA_CODE);
    }

    private static JsonNode status(JsonNode income, String code) {
        for (JsonNode s : income.at("/thresholds/statuses")) {
            if (code.equals(s.path("code").asText())) {
                return s;
            }
        }
        throw new AssertionError("no status " + code + " in " + income.path("thresholds"));
    }

    private void payRecord(long user, long place, String month, long gross, Long transport) throws Exception {
        ok(postAs(user, BASE + "/pay-records", js(obj("workPlaceId", place, "month", month, "grossYen", gross,
                "transportYen", transport))), 201);
    }

    private static String below(long x, String label, long a, long r) {
        return "Thu nhập ước tính để so mốc là " + Yen.format(x) + ", thấp hơn mốc tham khảo “" + label + "” ("
                + Yen.format(a) + ") " + Yen.format(r) + ".";
    }

    private static String near(long x, String label, long a, long r) {
        return "Thu nhập ước tính để so mốc là " + Yen.format(x) + ", sắp đạt mốc tham khảo “" + label + "” ("
                + Yen.format(a) + "), còn " + Yen.format(r) + ".";
    }

    private static String over(long x, String label, long a, long r) {
        return "Thu nhập ước tính để so mốc là " + Yen.format(x) + ", cao hơn mốc tham khảo “" + label + "” ("
                + Yen.format(a) + ") " + Yen.format(r) + ". Hãy hỏi nơi làm hoặc cơ quan thuế về nghĩa vụ thuế của bạn.";
    }

    @Test
    void the2026StatusesComeFromTheSeededRows() throws Exception {
        long me = member();
        JsonNode income = income(me, 2026);
        assertThat(income.at("/thresholds/comparableYen").asLong()).isZero();
        JsonNode student = status(income, STUDENT);
        JsonNode noTax = status(income, NO_TAX);
        assertThat(student.path("taxYear").asInt()).isEqualTo(2026);
        assertThat(student.path("amountYen").asLong()).isEqualTo(1_630_000);
        assertThat(student.path("appliesTo").asText()).isEqualTo("STUDENT");
        assertThat(student.path("label").asText()).isEqualTo(STUDENT_LABEL);
        assertThat(student.path("sourceUrl").asText())
                .isEqualTo("https://www.nta.go.jp/publication/pamph/gensen/nencho2026/qa.htm");
        assertThat(student.path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(student.path("verifiedOn").asText()).isEqualTo("2026-12-16");
        assertThat(student.path("note").asText()).isNotBlank();
        assertThat(student.path("level").asText()).isEqualTo("BELOW");
        assertThat(student.path("remainingYen").asLong()).isEqualTo(1_630_000);
        assertThat(student.path("message").asText()).isEqualTo(below(0, STUDENT_LABEL, 1_630_000, 1_630_000));
        assertThat(noTax.path("amountYen").asLong()).isEqualTo(1_780_000);
        assertThat(noTax.path("appliesTo").asText()).isEqualTo("ALL");
        assertThat(noTax.path("label").asText()).isEqualTo(NO_TAX_LABEL);
        assertThat(noTax.path("sourceUrl").asText()).isEqualTo("https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1800.htm");
        assertThat(noTax.path("level").asText()).isEqualTo("BELOW");
        // sorted by amount
        List<Long> amounts = new ArrayList<>();
        income.at("/thresholds/statuses").forEach(s -> amounts.add(s.path("amountYen").asLong()));
        assertThat(amounts).isSorted();
        income.at("/thresholds/statuses").forEach(s -> assertThat(s.path("taxYear").asInt()).isEqualTo(2026));

        JsonNode y2025 = income(me, 2025);
        assertThat(status(y2025, NO_TAX).path("amountYen").asLong()).isEqualTo(1_600_000);
        assertThat(status(y2025, STUDENT).path("amountYen").asLong()).isEqualTo(1_500_000);
    }

    @Test
    void aYearWithoutRowsHasNoStatuses() throws Exception {
        long me = member();
        JsonNode income = income(me, 2027);
        assertThat(income.at("/thresholds/statuses").isArray()).isTrue();
        assertThat(income.at("/thresholds/statuses")).isEmpty();
        assertThat(income.at("/thresholds/basis").asText()).isNotBlank();
    }

    /** NEAR from 90 % of the amount up to the amount itself; OVER past it. */
    @Test
    void belowNearAndOverAtTheirBoundaries() throws Exception {
        long[] grosses = {1_601_999, 1_602_000, 1_630_000, 1_630_001};
        for (long gross : grosses) {
            long me = member();
            long p = placeWithWage(me, "Lawson", 1000);
            payRecord(me, p, "2026-11", gross, null);
            JsonNode income = income(me, 2026);
            assertThat(income.at("/thresholds/comparableYen").asLong()).isEqualTo(gross);
            JsonNode noTax = status(income, NO_TAX);
            JsonNode student = status(income, STUDENT);
            String noTaxLevel = gross * 100 >= 1_780_000L * 90 ? "NEAR" : "BELOW";
            assertThat(noTax.path("level").asText()).as("no-tax at " + gross).isEqualTo(noTaxLevel);
            assertThat(noTax.path("remainingYen").asLong()).isEqualTo(1_780_000 - gross);
            assertThat(noTax.path("message").asText()).isEqualTo("NEAR".equals(noTaxLevel)
                    ? near(gross, NO_TAX_LABEL, 1_780_000, 1_780_000 - gross)
                    : below(gross, NO_TAX_LABEL, 1_780_000, 1_780_000 - gross));
            String studentLevel = gross > 1_630_000 ? "OVER" : "NEAR";
            assertThat(student.path("level").asText()).as("student at " + gross).isEqualTo(studentLevel);
            assertThat(student.path("remainingYen").asLong()).isEqualTo(1_630_000 - gross);
            assertThat(student.path("message").asText()).isEqualTo("OVER".equals(studentLevel)
                    ? over(gross, STUDENT_LABEL, 1_630_000, gross - 1_630_000)
                    : near(gross, STUDENT_LABEL, 1_630_000, 1_630_000 - gross));
        }
    }

    @Test
    void aPayRecordReplacesTheEstimateOfItsMonthAndPlaceOnly() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1000);
        long q = placeWithWage(me, "FamilyMart", 1000);
        for (int day = 2; day <= 6; day++) {
            done(me, p, LocalDateTime.of(2026, 11, day, 9, 0), LocalDateTime.of(2026, 11, day, 11, 0), 0);
        }
        done(me, q, LocalDateTime.of(2026, 11, 9, 9, 0), LocalDateTime.of(2026, 11, 9, 12, 0), 0);
        planned(me, p, LocalDateTime.of(2026, 12, 21, 9, 0), LocalDateTime.of(2026, 12, 21, 14, 0), 0);
        assertThat(income(me, 2026).at("/thresholds/comparableYen").asLong()).isEqualTo(10_000 + 3_000 + 5_000);

        payRecord(me, p, "2026-11", 20_000, 1_000L);
        assertThat(income(me, 2026).at("/thresholds/comparableYen").asLong())
                .as("Nov at Lawson recorded 20,000 − 1,000; Nov at FamilyMart and Dec estimated")
                .isEqualTo(19_000 + 3_000 + 5_000);
        payRecord(me, p, "2026-03", 7_000, null);      // a month only recorded
        assertThat(income(me, 2026).at("/thresholds/comparableYen").asLong()).isEqualTo(19_000 + 3_000 + 5_000 + 7_000);
    }

    @Test
    void transportIsTakenOffUpTo150000AMonthAllPlacesTogether() throws Exception {
        long me = member();
        long a = placeWithWage(me, "A", 1000);
        long b = placeWithWage(me, "B", 1000);
        payRecord(me, a, "2026-10", 300_000, 100_000L);
        payRecord(me, b, "2026-10", 300_000, 100_000L);
        payRecord(me, a, "2026-11", 100_000, 50_000L);
        assertThat(income(me, 2026).at("/thresholds/comparableYen").asLong())
                .isEqualTo(600_000 - 150_000 + 100_000 - 50_000);

        // the estimate's transport too: 20 days × 10,000 yen = 200,000 in December → 150,000 taken off
        long other = member();
        long p = place(other, "Xa nhà", null, 1000, 25, 10_000);
        for (int day = 1; day <= 20; day++) {
            planned(other, p, LocalDateTime.of(2026, 12, day, 9, 0), LocalDateTime.of(2026, 12, day, 10, 0), 0);
        }
        JsonNode income = income(other, 2026);
        assertMoney(month(income, "2026-12").path("forecast"), 20_000, 0, 0, 200_000);
        assertThat(income.at("/thresholds/comparableYen").asLong()).isEqualTo(220_000 - 150_000);
    }

    /** Today moved to 2031, a threshold row of that year added UNVERIFIED (and removed again). */
    @Test
    void anUnverifiedThresholdSaysSo() throws Exception {
        setJapanTime(LocalDate.of(2031, 6, 1), LocalTime.NOON);
        jdbc.update("""
                INSERT INTO work_rules (rule_code, year, effective_from, effective_to, amount_yen, applies_to, label,
                                        source_url, verified_on, verification, note)
                VALUES (?, 2031, '2031-01-01', '2032-01-01', 1000000, 'ALL', 'Mốc thử của QA', 'https://example.test/qa2', NULL, 'UNVERIFIED', NULL)""",
                QA_CODE);
        long me = member();
        JsonNode income = income(me, 2031);
        JsonNode qa = status(income, QA_CODE);
        assertThat(qa.path("verification").asText()).isEqualTo("UNVERIFIED");
        assertThat(qa.path("level").asText()).isEqualTo("BELOW");
        assertThat(qa.path("message").asText()).contains("(số liệu chưa xác minh)").contains("Mốc thử của QA");
    }

    @Test
    void noAnswerAboutIncomeSaysExemptOrSafe() throws Exception {
        long me = member();
        long p = place(me, "Lawson", TOKYO, 1000, 20, 500);
        done(me, p, LocalDateTime.of(2026, 12, 1, 18, 0), LocalDateTime.of(2026, 12, 2, 2, 0), 60);
        planned(me, p, LocalDateTime.of(2026, 12, 22, 9, 0), LocalDateTime.of(2026, 12, 22, 18, 0), 60);
        payRecord(me, p, "2026-10", 1_700_000, 10_000L);
        for (int year = 2025; year <= 2027; year++) {
            JsonNode answer = tree(getAs(me, BASE + "/income?year=" + year));
            assertNoBannedText(answer);
            assertThat(answer.toString().toLowerCase()).doesNotContain("thực nhận");
        }
        assertNoBannedText(tree(getAs(me, BASE + "/pay-records?year=2026")));
        assertNoBannedText(tree(getAs(me, BASE + "/places/" + p + "/wages")));
        assertNoBannedText(tree(getAs(me, BASE + "/overview")));
    }
}
