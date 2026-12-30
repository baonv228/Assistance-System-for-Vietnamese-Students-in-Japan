package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Minimum wage and night premium notices (BR-W12, D-22, contract §6.1, §6.3, §11): Tokyo 1,226 yen from 03/10/2025 and
 * 1,280 from 01/10/2026 (seeded, VERIFIED); a wage below it warns, never blocks; no prefecture → a hint; a night premium
 * under 25 % → an INFO; UNVERIFIED rows never warn (rows added for 2031 and removed again).
 */
class Qa2MinimumWageFlowTest extends Qa2Support {

    private static final String SHIMANE = "32";
    private static final String QA_NOTE = "QA2 minimum wage test row";

    @AfterEach
    void removeAddedRows() {
        jdbc.update("DELETE FROM work_rules WHERE note = ?", QA_NOTE);
    }

    private static String message(int wage, String place, LocalDate from, LocalDate to, String prefecture,
                                  String minimum, LocalDate rowFrom) {
        return "Lương giờ " + yen(wage) + " ở “" + place + "” từ " + dmy(from) + " đến " + dmy(to)
                + " thấp hơn lương tối thiểu của " + prefecture + " (" + minimum + "/giờ từ " + dmy(rowFrom)
                + "). Hãy xem lại hợp đồng hoặc hỏi nơi làm.";
    }

    static String yen(long amount) {
        return com.sep490.vsa.feature.work.income.Yen.format(amount);
    }

    static String dmy(LocalDate day) {
        return String.format("%02d/%02d/%04d", day.getDayOfMonth(), day.getMonthValue(), day.getYear());
    }

    private static JsonNode only(List<JsonNode> list, LocalDate from) {
        for (JsonNode n : list) {
            if (from.toString().equals(n.path("from").asText())) {
                return n;
            }
        }
        throw new AssertionError("no notice from " + from + " in " + list);
    }

    @Test
    void tokyoAt1200IsBelowTheMinimumWithItsSourceAndStillSaves() throws Exception {
        long me = member();
        JsonNode created = ok(postAs(me, BASE + "/places", js(obj("name", "Tokyo Lawson", "category", "KONBINI",
                "prefectureCode", TOKYO, "wage", obj("hourlyWageYen", 1200)))), 201);
        long p = created.at("/place/id").asLong();
        String prefectureName = created.at("/place/prefectureName").asText();
        assertThat(notices(created.path("notices"), "MIN_WAGE_BELOW")).as("save answer: " + created.path("notices"))
                .isNotEmpty();

        JsonNode data = wages(me, p);
        JsonNode now = data.path("minWage");
        assertThat(now.path("prefectureCode").asText()).isEqualTo(TOKYO);
        assertThat(now.path("prefectureName").asText()).isEqualTo(prefectureName);
        assertThat(now.path("hourlyYen").asInt()).isEqualTo(1280);
        assertThat(now.path("effectiveFrom").asText()).isEqualTo("2026-10-01");
        assertThat(now.path("sourceUrl").asText()).isEqualTo(MHLW_FY2026);
        assertThat(now.path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(now.path("verifiedOn").asText()).isEqualTo("2026-12-16");

        // over [today − 3 years, today + 1 year] = [16/12/2023, 16/12/2027]: 1,113 and 1,163 are not above 1,200
        List<JsonNode> below = notices(data.path("notices"), "MIN_WAGE_BELOW");
        assertThat(below).as(data.path("notices").toString()).hasSize(2);
        JsonNode fy2025 = only(below, LocalDate.of(2025, 10, 3));
        assertThat(fy2025.path("to").asText()).isEqualTo("2026-09-30");
        assertThat(fy2025.path("referenceYen").asLong()).isEqualTo(1226);
        assertThat(fy2025.path("sourceUrl").asText()).isEqualTo(MHLW_FY2025);
        JsonNode fy2026 = only(below, LocalDate.of(2026, 10, 1));
        assertThat(fy2026.path("to").asText()).isEqualTo("2027-12-16");
        assertThat(fy2026.path("severity").asText()).isEqualTo("WARNING");
        assertThat(fy2026.path("placeId").asLong()).isEqualTo(p);
        assertThat(fy2026.path("amountYen").asLong()).isEqualTo(1200);
        assertThat(fy2026.path("referenceYen").asLong()).isEqualTo(1280);
        assertThat(fy2026.path("sourceUrl").asText()).isEqualTo(MHLW_FY2026);
        assertThat(fy2026.path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(fy2026.path("verifiedOn").asText()).isEqualTo("2026-12-16");
        assertThat(fy2026.path("message").asText()).isEqualTo(message(1200, "Tokyo Lawson", LocalDate.of(2026, 10, 1),
                LocalDate.of(2027, 12, 16), prefectureName, yen(1280), LocalDate.of(2026, 10, 1)));
        assertThat(below.get(0).path("from").asText()).as("sorted by from").isEqualTo("2025-10-03");

        // the year's income page: the year ∩ the window, one stretch per minimum
        List<JsonNode> inYear = notices(income(me, 2026).path("notices"), "MIN_WAGE_BELOW");
        assertThat(inYear).hasSize(2);
        JsonNode early = only(inYear, LocalDate.of(2026, 1, 1));
        assertThat(early.path("to").asText()).isEqualTo("2026-09-30");
        assertThat(early.path("message").asText()).isEqualTo(message(1200, "Tokyo Lawson", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 9, 30), prefectureName, yen(1226), LocalDate.of(2025, 10, 3)));
        JsonNode late = only(inYear, LocalDate.of(2026, 10, 1));
        assertThat(late.path("to").asText()).isEqualTo("2026-12-31");
        assertThat(late.path("referenceYen").asLong()).isEqualTo(1280);
        assertThat(inYear.get(0).path("from").asText()).as("minimum wage first, sorted").isEqualTo("2026-01-01");
    }

    @Test
    void aWageAtOrAboveTheMinimumMakesNoWarning() throws Exception {
        long me = member();
        long at1300 = place(me, "Trên mức", TOKYO, 1300, null, null);
        long at1280 = place(me, "Đúng mức", TOKYO, 1280, null, null);
        long at1226 = place(me, "Đúng mức cũ", TOKYO, 1226, null, null);
        assertThat(notices(wages(me, at1300).path("notices"), "MIN_WAGE_BELOW")).isEmpty();
        assertThat(notices(wages(me, at1280).path("notices"), "MIN_WAGE_BELOW")).isEmpty();
        assertThat(wages(me, at1300).at("/minWage/hourlyYen").asInt()).isEqualTo(1280);
        List<JsonNode> below = notices(income(me, 2026).path("notices"), "MIN_WAGE_BELOW");
        assertThat(below).as("only 1,226 from 01/10/2026: " + below).hasSize(1);
        assertThat(below.get(0).path("placeId").asLong()).isEqualTo(at1226);
        assertThat(below.get(0).path("from").asText()).isEqualTo("2026-10-01");
        assertThat(below.get(0).path("to").asText()).isEqualTo("2026-12-31");
    }

    @Test
    void anOldVersionBelowTheMinimumWarnsOnlyForItsOwnDates() throws Exception {
        long me = member();
        long p = place(me, "Tăng lương", TOKYO, 1000, null, null);
        addWage(me, p, LocalDate.of(2026, 6, 1), 1300, null, null);
        List<JsonNode> below = notices(income(me, 2026).path("notices"), "MIN_WAGE_BELOW");
        assertThat(below).as(below.toString()).hasSize(1);
        assertThat(below.get(0).path("from").asText()).isEqualTo("2026-01-01");
        assertThat(below.get(0).path("to").asText()).isEqualTo("2026-05-31");
        assertThat(below.get(0).path("amountYen").asLong()).isEqualTo(1000);
        assertThat(below.get(0).path("referenceYen").asLong()).isEqualTo(1226);
    }

    @Test
    void withoutAPrefectureTheBookAsksForOne() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Không rõ tỉnh", 900);
        long bare = place(me, "Không tỉnh không lương", null, null, null, null);
        JsonNode data = wages(me, p);
        assertThat(data.path("minWage").isNull()).isTrue();
        List<JsonNode> hint = notices(data.path("notices"), "NO_PREFECTURE");
        assertThat(hint).as(data.path("notices").toString()).hasSize(1);
        assertThat(hint.get(0).path("severity").asText()).isEqualTo("INFO");
        assertThat(hint.get(0).path("message").asText())
                .isEqualTo("Chọn tỉnh của “Không rõ tỉnh” để sổ so lương giờ với lương tối thiểu.");
        assertThat(notices(data.path("notices"), "MIN_WAGE_BELOW")).isEmpty();
        assertThat(notices(wages(me, bare).path("notices"), "NO_PREFECTURE")).as("no wage, no hint").isEmpty();
        List<JsonNode> inYear = notices(income(me, 2026).path("notices"), "NO_PREFECTURE");
        assertThat(inYear).hasSize(1);
        assertThat(inYear.get(0).path("placeId").asLong()).isEqualTo(p);
    }

    @Test
    void aNightPremiumUnder25PercentIsPointedOut() throws Exception {
        long me = member();
        long low = place(me, "Đêm thấp", TOKYO, 1400, 20, null);
        long fine = place(me, "Đêm đủ", TOKYO, 1400, 25, null);
        List<JsonNode> notice = notices(wages(me, low).path("notices"), "NIGHT_PREMIUM_LOW");
        assertThat(notice).hasSize(1);
        assertThat(notice.get(0).path("severity").asText()).isEqualTo("INFO");
        assertThat(notice.get(0).path("placeId").asLong()).isEqualTo(low);
        assertThat(notice.get(0).path("sourceUrl").asText()).isEqualTo(LABOR_ACT_URL);
        assertThat(notice.get(0).path("message").asText()).isEqualTo("Phụ cấp làm đêm bạn nhập cho “Đêm thấp” (20%)"
                + " thấp hơn mức tối thiểu 25% của Luật Lao động cho giờ làm từ 22:00 đến 5:00.");
        assertThat(notices(wages(me, fine).path("notices"), "NIGHT_PREMIUM_LOW")).isEmpty();
        // one per version under the rate
        addWage(me, low, LocalDate.of(2026, 11, 1), 1400, 25, null);
        addWage(me, low, LocalDate.of(2027, 1, 1), 1400, 10, null);
        assertThat(notices(wages(me, low).path("notices"), "NIGHT_PREMIUM_LOW")).hasSize(2);
        List<JsonNode> inYear = notices(income(me, 2026).path("notices"), "NIGHT_PREMIUM_LOW");
        assertThat(inYear).as("every version of every place").isNotEmpty();
        inYear.forEach(n -> assertThat(n.path("placeId").asLong()).isEqualTo(low));
    }

    /**
     * Today moved to 01/06/2031; Shimane gets an UNVERIFIED row from 01/04/2031 and a VERIFIED one from 01/10/2031
     * (both added here). A wage of 100 yen is under every row: only the VERIFIED stretches warn.
     */
    @Test
    void unverifiedRowsNeverWarn() throws Exception {
        setJapanTime(LocalDate.of(2031, 6, 1), LocalTime.NOON);
        jdbc.update("""
                INSERT INTO work_rules (rule_code, prefecture_code, effective_from, amount_yen, year, source_url,
                                        verified_on, verification, note)
                VALUES ('MIN_WAGE', ?, '2031-04-01', 9000, NULL, 'https://example.test/qa2-unverified', NULL, 'UNVERIFIED', ?),
                       ('MIN_WAGE', ?, '2031-10-01', 1500, NULL, 'https://example.test/qa2-verified', '2031-05-01', 'VERIFIED', ?)""",
                SHIMANE, QA_NOTE, SHIMANE, QA_NOTE);
        long me = member();
        long p = place(me, "Shimane", SHIMANE, 100, null, null);

        JsonNode data = wages(me, p);
        assertThat(data.at("/minWage/hourlyYen").asInt()).as("the row on today, verified or not").isEqualTo(9000);
        assertThat(data.at("/minWage/verification").asText()).isEqualTo("UNVERIFIED");
        List<JsonNode> window = notices(data.path("notices"), "MIN_WAGE_BELOW");
        assertThat(window).as(window.toString()).hasSize(2);
        assertThat(only(window, LocalDate.of(2028, 6, 1)).path("to").asText()).isEqualTo("2031-03-31");
        assertThat(only(window, LocalDate.of(2028, 6, 1)).path("referenceYen").asLong()).isEqualTo(1092);
        assertThat(only(window, LocalDate.of(2031, 10, 1)).path("to").asText()).isEqualTo("2032-06-01");
        assertThat(only(window, LocalDate.of(2031, 10, 1)).path("sourceUrl").asText())
                .isEqualTo("https://example.test/qa2-verified");

        List<JsonNode> year = notices(income(me, 2031).path("notices"), "MIN_WAGE_BELOW");
        assertThat(year).as(year.toString()).hasSize(2);
        assertThat(only(year, LocalDate.of(2031, 1, 1)).path("to").asText()).isEqualTo("2031-03-31");
        assertThat(only(year, LocalDate.of(2031, 10, 1)).path("to").asText()).isEqualTo("2031-12-31");
        for (JsonNode n : year) {
            assertThat(n.path("referenceYen").asLong()).as("never the UNVERIFIED 9,000").isNotEqualTo(9000);
        }
    }
}
