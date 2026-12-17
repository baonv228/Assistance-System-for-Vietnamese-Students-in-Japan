package com.sep490.vsa.feature.work.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * "Quy định làm thêm" of the Admin (contract §9, D-28): rule versions, minimum wages and income thresholds — list,
 * create, value kinds, field errors, the conflicts WMSG-19…22, the delete rules, {@code changed:false}, 404 WMSG-18,
 * the activity log, members 403 and guests 401. Rows made here start in 2090 or later (or carry a REG_TEST code) and
 * are removed after each test; the seeded rows of V32–V34 are only read or saved unchanged.
 */
class WorkRuleAdminFlowTest extends WorkTestSupport {

    private static final String SOURCE = "https://laws.e-gov.go.jp/law/322AC0000000049";

    @AfterEach
    void restoreTheRegulatoryRows() {
        jdbc.update("DELETE FROM work_rule_versions WHERE effective_from >= '2090-01-01'");
        jdbc.update("UPDATE work_rule_versions SET effective_to = NULL WHERE effective_to >= '2090-01-01'");
        jdbc.update("DELETE FROM work_min_wages WHERE effective_from >= '2090-01-01'");
        jdbc.update("DELETE FROM work_income_thresholds WHERE tax_year >= 2090 OR code LIKE 'REG\\_TEST%'");
    }

    // ================================================================ rule versions

    @Test
    void ruleVersionsList() throws Exception {
        long admin = admin();
        ResultActions result = getAs(admin, "ADMIN", "/api/admin/work/rule-versions");
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        JsonNode data = tree(result).path("data");
        assertThat(data.path("codes")).hasSize(10);
        assertThat(kindOf(data, "TERM_WEEK")).isEqualTo("MINUTES");
        assertThat(kindOf(data, "LABOR_WEEK")).isEqualTo("MINUTES");
        assertThat(kindOf(data, "NIGHT_PREMIUM")).isEqualTo("PERCENT");
        assertThat(kindOf(data, "OVERTIME_PREMIUM")).isEqualTo("PERCENT");
        assertThat(kindOf(data, "COMMUTE_NONTAX")).isEqualTo("YEN");
        assertThat(kindOf(data, "LABOR_BREAK")).isEqualTo("NONE");
        for (JsonNode code : data.path("codes")) {
            assertThat(code.path("label").asText()).isNotBlank();
        }
        JsonNode termWeek = version(data, "TERM_WEEK", "2000-01-01");
        assertThat(termWeek.path("limitMinutes").asInt()).isEqualTo(1680);
        assertThat(termWeek.path("current").asBoolean()).isTrue();
        assertThat(termWeek.path("effectiveTo").isNull()).isTrue();
        assertThat(termWeek.path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(version(data, "NIGHT_PREMIUM", "2000-01-01").path("ratePct").asInt()).isEqualTo(25);
        assertThat(version(data, "COMMUTE_NONTAX", "2000-01-01").path("amountYen").asInt()).isEqualTo(150000);
    }

    @Test
    void aNewVersionStartsAfterTheLatestAndCanBeDeletedAgain() throws Exception {
        long admin = admin();
        ResultActions created = postAs(admin, "ADMIN", "/api/admin/work/rule-versions",
                rule("LABOR_WEEK", "2091-01-01", 2160));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode row = tree(created).path("data");
        long id = row.path("id").asLong();
        assertThat(row.path("limitMinutes").asInt()).isEqualTo(2160);
        assertThat(row.path("ratePct").isNull()).isTrue();
        assertThat(row.path("current").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT effective_to FROM work_rule_versions WHERE rule_code = 'LABOR_WEEK'
                  AND effective_from = '2000-01-01'""", LocalDate.class)).isEqualTo(LocalDate.of(2091, 1, 1));
        assertThat(logs(admin, "WORK_RULE_CREATED", "WORK_RULE", id)).isEqualTo(1);

        // not after the latest one
        for (String from : new String[]{"2091-01-01", "2090-06-01"}) {
            ResultActions early = postAs(admin, "ADMIN", "/api/admin/work/rule-versions",
                    rule("LABOR_WEEK", from, 2000));
            assertThat(status(early)).isEqualTo(409);
            assertThat(tree(early).path("message").asText())
                    .isEqualTo("Phiên bản mới phải bắt đầu sau phiên bản mới nhất (01/01/2091).");
            assertThat(tree(early).at("/data/code").asText()).isEqualTo("WMSG-19");
        }

        // the earlier version is not the latest: refused
        long seeded = jdbc.queryForObject("""
                SELECT id FROM work_rule_versions WHERE rule_code = 'LABOR_WEEK' AND effective_from = '2000-01-01'""",
                Long.class);
        ResultActions refused = deleteAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + seeded);
        assertThat(status(refused)).isEqualTo(409);
        assertThat(tree(refused).at("/data/code").asText()).isEqualTo("WMSG-20");
        assertThat(tree(refused).path("message").asText()).isEqualTo(WorkRuleAdminService.DELETE_REFUSED);

        // the latest: deleted, the earlier one applies again
        assertThat(status(deleteAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + id))).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_rule_versions WHERE id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT effective_to FROM work_rule_versions WHERE id = ?", LocalDate.class,
                seeded)).isNull();
        assertThat(logs(admin, "WORK_RULE_DELETED", "WORK_RULE", id)).isEqualTo(1);
    }

    @Test
    void theOnlyVersionOfARuleCannotBeDeleted() throws Exception {
        long admin = admin();
        long only = jdbc.queryForObject("""
                SELECT id FROM work_rule_versions WHERE rule_code = 'MIXED_WINDOW' AND effective_from = '2000-01-01'""",
                Long.class);
        ResultActions refused = deleteAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + only);
        assertThat(status(refused)).isEqualTo(409);
        assertThat(tree(refused).at("/data/code").asText()).isEqualTo("WMSG-20");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_rule_versions WHERE id = ?", Integer.class, only))
                .isEqualTo(1);
    }

    @Test
    void valuesFollowTheKindOfTheRule() throws Exception {
        long admin = admin();
        Object[][] bad = {
                {"LABOR_WEEK", 0}, {"LABOR_WEEK", 10081}, {"LABOR_WEEK", "abc"}, {"LABOR_WEEK", 4.5},
                {"LABOR_WEEK", null}, {"LABOR_WEEK", "2400"},
                {"NIGHT_PREMIUM", -1}, {"NIGHT_PREMIUM", 1001},
                {"COMMUTE_NONTAX", 10_000_001}, {"COMMUTE_NONTAX", -5},
                {"MIXED_WINDOW", 5}, {"LABOR_BREAK", 0}
        };
        for (Object[] c : bad) {
            ResultActions result = postAs(admin, "ADMIN", "/api/admin/work/rule-versions",
                    rule((String) c[0], "2095-01-01", c[1]));
            assertThat(status(result)).as("%s %s", c[0], c[1]).isEqualTo(400);
            assertThat(tree(result).at("/data/value").asText()).as("%s %s", c[0], c[1]).isNotBlank();
        }
        Object[][] good = {
                {"LABOR_WEEK", 10080, "limitMinutes"}, {"NIGHT_PREMIUM", 0, "ratePct"},
                {"OVERTIME_PREMIUM", 1000, "ratePct"}, {"COMMUTE_NONTAX", 10_000_000, "amountYen"},
                {"MIXED_WINDOW", null, null}
        };
        for (Object[] c : good) {
            ResultActions result = postAs(admin, "ADMIN", "/api/admin/work/rule-versions",
                    rule((String) c[0], "2095-01-01", c[1]));
            assertThat(status(result)).as("%s %s: %s", c[0], c[1], body(result)).isEqualTo(201);
            JsonNode row = tree(result).path("data");
            for (String column : new String[]{"limitMinutes", "ratePct", "amountYen"}) {
                if (column.equals(c[2])) {
                    assertThat(row.path(column).asInt()).isEqualTo(c[1]);
                } else {
                    assertThat(row.path(column).isNull()).as(column).isTrue();
                }
            }
        }
    }

    @Test
    void ruleFieldErrors() throws Exception {
        long admin = admin();
        Map<String, Object> unknown = ruleMap("NOT_A_RULE", "2095-01-01", 10);
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(unknown)), "ruleCode");

        Map<String, Object> noDate = ruleMap("LABOR_WEEK", null, 10);
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(noDate)), "effectiveFrom");
        Map<String, Object> badDate = ruleMap("LABOR_WEEK", "01/01/2095", 10);
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(badDate)), "effectiveFrom");
        Map<String, Object> farDate = ruleMap("LABOR_WEEK", "2101-01-01", 10);
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(farDate)), "effectiveFrom");

        for (Object url : new Object[]{null, "", "ftp://example.org/x", "javascript:alert(1)", "https://",
                "https://example.org/" + "a".repeat(500)}) {
            Map<String, Object> body = ruleMap("LABOR_WEEK", "2095-01-01", 10);
            body.put("sourceUrl", url);
            ResultActions result = postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(body));
            assertField(result, "sourceUrl");
            assertThat(tree(result).at("/data/sourceUrl").asText()).isEqualTo("Hãy nhập đường dẫn nguồn chính thức.");
        }

        Map<String, Object> noCheck = ruleMap("LABOR_WEEK", "2095-01-01", 10);
        noCheck.put("verifiedOn", null);
        ResultActions verifiedWithoutDate = postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(noCheck));
        assertField(verifiedWithoutDate, "verifiedOn");
        assertThat(tree(verifiedWithoutDate).at("/data/verifiedOn").asText())
                .isEqualTo("Số liệu đã xác minh cần ngày kiểm tra.");
        Map<String, Object> future = ruleMap("LABOR_WEEK", "2095-01-01", 10);
        future.put("verifiedOn", TODAY.plusDays(1).toString());
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(future)), "verifiedOn");

        Map<String, Object> badState = ruleMap("LABOR_WEEK", "2095-01-01", 10);
        badState.put("verification", "MAYBE");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(badState)), "verification");

        Map<String, Object> longNote = ruleMap("LABOR_WEEK", "2095-01-01", 10);
        longNote.put("note", "x".repeat(501));
        assertField(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(longNote)), "note");

        // UNVERIFIED without a check date is fine
        Map<String, Object> unverified = ruleMap("LABOR_WEEK", "2095-01-01", 2400);
        unverified.put("verification", "UNVERIFIED");
        unverified.put("verifiedOn", null);
        ResultActions ok = postAs(admin, "ADMIN", "/api/admin/work/rule-versions", write(unverified));
        assertThat(status(ok)).as(body(ok)).isEqualTo(201);
        assertThat(tree(ok).at("/data/verifiedOn").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_rule_versions WHERE effective_from >= '2090-01-01'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void editingAVersionNeverMovesItsDatesAndAnUnchangedSaveIsNotLogged() throws Exception {
        long admin = admin();
        long id = tree(postAs(admin, "ADMIN", "/api/admin/work/rule-versions", rule("NIGHT_PREMIUM", "2092-04-01", 25)))
                .at("/data/id").asLong();

        Map<String, Object> same = ruleMap("NIGHT_PREMIUM", "2092-04-01", 25);
        ResultActions unchanged = putAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + id, write(same));
        assertThat(status(unchanged)).as(body(unchanged)).isEqualTo(200);
        assertThat(tree(unchanged).at("/data/changed").asBoolean()).isFalse();
        assertThat(logs(admin, "WORK_RULE_UPDATED", "WORK_RULE", id)).isZero();

        Map<String, Object> changed = ruleMap("OVERTIME_PREMIUM", "2093-01-01", 30);
        changed.put("note", "Tăng phụ cấp làm đêm.");
        ResultActions saved = putAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + id, write(changed));
        assertThat(status(saved)).as(body(saved)).isEqualTo(200);
        JsonNode row = tree(saved).at("/data/row");
        assertThat(tree(saved).at("/data/changed").asBoolean()).isTrue();
        assertThat(row.path("ratePct").asInt()).isEqualTo(30);
        assertThat(row.path("ruleCode").asText()).isEqualTo("NIGHT_PREMIUM");
        assertThat(row.path("effectiveFrom").asText()).isEqualTo("2092-04-01");
        assertThat(row.path("note").asText()).isEqualTo("Tăng phụ cấp làm đêm.");
        assertThat(logs(admin, "WORK_RULE_UPDATED", "WORK_RULE", id)).isEqualTo(1);

        // a seeded row saved with its own values: nothing written
        long seeded = jdbc.queryForObject("""
                SELECT id FROM work_rule_versions WHERE rule_code = 'TERM_WEEK' AND effective_from = '2000-01-01'""",
                Long.class);
        JsonNode termWeek = version(tree(getAs(admin, "ADMIN", "/api/admin/work/rule-versions")).path("data"),
                "TERM_WEEK", "2000-01-01");
        Map<String, Object> asStored = new LinkedHashMap<>();
        asStored.put("value", termWeek.path("limitMinutes").asInt());
        asStored.put("sourceUrl", termWeek.path("sourceUrl").asText());
        asStored.put("verifiedOn", termWeek.path("verifiedOn").asText());
        asStored.put("verification", termWeek.path("verification").asText());
        asStored.put("note", termWeek.path("note").asText());
        ResultActions seededSave = putAs(admin, "ADMIN", "/api/admin/work/rule-versions/" + seeded, write(asStored));
        assertThat(status(seededSave)).as(body(seededSave)).isEqualTo(200);
        assertThat(tree(seededSave).at("/data/changed").asBoolean()).isFalse();
        assertThat(logs(admin, "WORK_RULE_UPDATED", "WORK_RULE", seeded)).isZero();
    }

    @Test
    void unknownRowsAnswer404() throws Exception {
        long admin = admin();
        for (String path : new String[]{"rule-versions", "min-wages", "income-thresholds"}) {
            ResultActions put = putAs(admin, "ADMIN", "/api/admin/work/" + path + "/987654321", "{}");
            assertThat(status(put)).as(path).isEqualTo(404);
            assertThat(tree(put).path("message").asText()).isEqualTo(WorkRuleAdminService.NOT_FOUND);
            ResultActions gone = deleteAs(admin, "ADMIN", "/api/admin/work/" + path + "/987654321");
            assertThat(status(gone)).as(path).isEqualTo(404);
            assertThat(tree(gone).path("message").asText()).isEqualTo("Không tìm thấy dòng quy định này.");
        }
    }

    // ================================================================ minimum wages

    @Test
    void minWagesList() throws Exception {
        long admin = admin();
        JsonNode data = tree(getAs(admin, "ADMIN", "/api/admin/work/min-wages")).path("data");
        assertThat(data.path("prefectures")).hasSize(47);
        assertThat(data.path("rows").size()).isGreaterThanOrEqualTo(188);

        JsonNode tokyo = tree(getAs(admin, "ADMIN", "/api/admin/work/min-wages?prefecture=13")).path("data");
        JsonNode rows = tokyo.path("rows");
        assertThat(rows.size()).isGreaterThanOrEqualTo(4);
        for (JsonNode row : rows) {
            assertThat(row.path("prefectureCode").asText()).isEqualTo("13");
            assertThat(row.path("prefectureName").asText()).isNotBlank();
        }
        JsonNode now = wage(rows, "2026-10-01");
        assertThat(now.path("hourlyYen").asInt()).isEqualTo(1280);
        assertThat(now.path("current").asBoolean()).isTrue();
        assertThat(now.path("endDate").isNull()).isTrue();
        JsonNode before = wage(rows, "2025-10-03");
        assertThat(before.path("hourlyYen").asInt()).isEqualTo(1226);
        assertThat(before.path("current").asBoolean()).isFalse();
        assertThat(before.path("endDate").asText()).isEqualTo("2026-09-30");
        assertThat(before.path("fiscalYear").asInt()).isEqualTo(2025);

        assertField(getAs(admin, "ADMIN", "/api/admin/work/min-wages?prefecture=99"), "prefecture");
    }

    @Test
    void minWageCreateEditDelete() throws Exception {
        long admin = admin();
        ResultActions created = postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", "2090-10-01", 1500,
                null));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode row = tree(created).path("data");
        long id = row.path("id").asLong();
        assertThat(row.path("fiscalYear").asInt()).isEqualTo(2090);
        assertThat(row.path("current").asBoolean()).isFalse();
        assertThat(logs(admin, "WORK_MIN_WAGE_CREATED", "WORK_MIN_WAGE", id)).isEqualTo(1);
        // the row before it now ends the day before
        JsonNode tokyo = tree(getAs(admin, "ADMIN", "/api/admin/work/min-wages?prefecture=13")).at("/data/rows");
        assertThat(wage(tokyo, "2026-10-01").path("endDate").asText()).isEqualTo("2090-09-30");

        // the same prefecture and date again
        ResultActions twice = postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", "2090-10-01", 1600,
                2090));
        assertThat(status(twice)).isEqualTo(409);
        assertThat(tree(twice).path("message").asText()).isEqualTo("Tỉnh này đã có mức lương tối thiểu từ 01/10/2090.");
        assertThat(tree(twice).at("/data/code").asText()).isEqualTo("WMSG-21");

        // unchanged
        ResultActions same = putAs(admin, "ADMIN", "/api/admin/work/min-wages/" + id, wageJson("13", "2090-10-01",
                1500, 2090));
        assertThat(tree(same).at("/data/changed").asBoolean()).as(body(same)).isFalse();
        assertThat(logs(admin, "WORK_MIN_WAGE_UPDATED", "WORK_MIN_WAGE", id)).isZero();
        // changed
        ResultActions saved = putAs(admin, "ADMIN", "/api/admin/work/min-wages/" + id, wageJson("13", "2090-10-01",
                1550, 2090));
        assertThat(tree(saved).at("/data/changed").asBoolean()).as(body(saved)).isTrue();
        assertThat(tree(saved).at("/data/row/hourlyYen").asInt()).isEqualTo(1550);
        assertThat(logs(admin, "WORK_MIN_WAGE_UPDATED", "WORK_MIN_WAGE", id)).isEqualTo(1);
        // moved onto a date the prefecture already has
        ResultActions onto = putAs(admin, "ADMIN", "/api/admin/work/min-wages/" + id, wageJson("13", "2026-10-01",
                1550, 2026));
        assertThat(status(onto)).isEqualTo(409);
        assertThat(tree(onto).path("message").asText()).isEqualTo("Tỉnh này đã có mức lương tối thiểu từ 01/10/2026.");

        assertThat(status(deleteAs(admin, "ADMIN", "/api/admin/work/min-wages/" + id))).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_min_wages WHERE id = ?", Integer.class, id)).isZero();
        assertThat(logs(admin, "WORK_MIN_WAGE_DELETED", "WORK_MIN_WAGE", id)).isEqualTo(1);
    }

    @Test
    void minWageFieldErrors() throws Exception {
        long admin = admin();
        assertField(postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("99", "2090-10-01", 1500, null)),
                "prefectureCode");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", "2090-10-01", 0, null)),
                "hourlyYen");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", "2090-10-01", 10001, null)),
                "hourlyYen");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", "2090-10-01", 1500, 1999)),
                "fiscalYear");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/min-wages", wageJson("13", null, 1500, null)),
                "effectiveFrom");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_min_wages WHERE effective_from >= '2090-01-01'",
                Integer.class)).isZero();
    }

    // ================================================================ income thresholds

    @Test
    void thresholdsList() throws Exception {
        long admin = admin();
        JsonNode rows = tree(getAs(admin, "ADMIN", "/api/admin/work/income-thresholds")).at("/data/rows");
        JsonNode y2026 = threshold(rows, "NO_TAX_SALARY", 2026);
        assertThat(y2026.path("amountYen").asLong()).isEqualTo(1_780_000);
        assertThat(y2026.path("current").asBoolean()).isTrue();
        assertThat(y2026.path("appliesTo").asText()).isEqualTo("ALL");
        assertThat(threshold(rows, "NO_TAX_SALARY", 2025).path("current").asBoolean()).isFalse();
        assertThat(threshold(rows, "STUDENT_DEDUCTION_SALARY", 2026).path("appliesTo").asText()).isEqualTo("STUDENT");
    }

    @Test
    void thresholdCreateEditDelete() throws Exception {
        long admin = admin();
        ResultActions created = postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_SALARY", 2090, 1_900_000, "STUDENT", "Mốc tham khảo thử"));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        long id = tree(created).at("/data/id").asLong();
        assertThat(tree(created).at("/data/appliesTo").asText()).isEqualTo("STUDENT");
        assertThat(logs(admin, "WORK_THRESHOLD_CREATED", "WORK_THRESHOLD", id)).isEqualTo(1);

        ResultActions twice = postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_SALARY", 2090, 2_000_000, "ALL", "Mốc khác"));
        assertThat(status(twice)).isEqualTo(409);
        assertThat(tree(twice).path("message").asText()).isEqualTo("Mốc này đã có cho năm 2090.");
        assertThat(tree(twice).at("/data/code").asText()).isEqualTo("WMSG-22");

        ResultActions same = putAs(admin, "ADMIN", "/api/admin/work/income-thresholds/" + id,
                thresholdJson("REG_TEST_SALARY", 2090, 1_900_000, "STUDENT", "Mốc tham khảo thử"));
        assertThat(tree(same).at("/data/changed").asBoolean()).as(body(same)).isFalse();
        ResultActions saved = putAs(admin, "ADMIN", "/api/admin/work/income-thresholds/" + id,
                thresholdJson("REG_TEST_SALARY", 2091, 1_950_000, "ALL", "Mốc tham khảo thử, sửa"));
        assertThat(tree(saved).at("/data/changed").asBoolean()).as(body(saved)).isTrue();
        assertThat(tree(saved).at("/data/row/taxYear").asInt()).isEqualTo(2091);
        assertThat(logs(admin, "WORK_THRESHOLD_UPDATED", "WORK_THRESHOLD", id)).isEqualTo(1);

        assertThat(status(deleteAs(admin, "ADMIN", "/api/admin/work/income-thresholds/" + id))).isEqualTo(200);
        assertThat(logs(admin, "WORK_THRESHOLD_DELETED", "WORK_THRESHOLD", id)).isEqualTo(1);
    }

    @Test
    void thresholdFieldErrorsAndWording() throws Exception {
        long admin = admin();
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("ab", 2090, 1, "ALL", "Mốc")), "code");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST-1", 2090, 1, "ALL", "Mốc")), "code");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 1999, 1, "ALL", "Mốc")), "taxYear");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2101, 1, "ALL", "Mốc")), "taxYear");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2090, -1, "ALL", "Mốc")), "amountYen");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2090, 100_000_001, "ALL", "Mốc")), "amountYen");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2090, 1, "EVERYONE", "Mốc")), "appliesTo");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2090, 1, "ALL", " ")), "label");
        assertField(postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                thresholdJson("REG_TEST_A", 2090, 1, "ALL", "x".repeat(201))), "label");
        for (String label : new String[]{"Lương năm được Miễn thuế", "Mức an toàn", "Chắc chắn không phải nộp thuế",
                "Tuân thủ luật", "Thu nhập hợp pháp"}) {
            ResultActions result = postAs(admin, "ADMIN", "/api/admin/work/income-thresholds",
                    thresholdJson("REG_TEST_A", 2090, 1, "ALL", label));
            assertField(result, "label");
            assertThat(tree(result).at("/data/label").asText()).startsWith("Nội dung mốc không được dùng cụm từ");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_income_thresholds WHERE code LIKE 'REG\\_TEST%'",
                Integer.class)).isZero();
    }

    // ================================================================ who may call

    @Test
    void membersAndStaffGet403AndGuests401() throws Exception {
        long me = member();
        long moderator = user("MODERATOR", "ACTIVE");
        for (String path : new String[]{"rule-versions", "min-wages", "income-thresholds"}) {
            String url = "/api/admin/work/" + path;
            assertThat(status(getAs(me, url))).as(url).isEqualTo(403);
            assertThat(status(getAs(moderator, "MODERATOR", url))).as(url).isEqualTo(403);
            assertThat(status(postAs(me, url, "{}"))).as(url).isEqualTo(403);
            assertThat(status(putAs(me, url + "/1", "{}"))).as(url).isEqualTo(403);
            assertThat(status(deleteAs(me, url + "/1"))).as(url).isEqualTo(403);
            assertThat(mvc.perform(get(url)).andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
            assertThat(mvc.perform(post(url).cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", CSRF))
                    .header("X-XSRF-TOKEN", CSRF).contentType("application/json").content("{}"))
                    .andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
            assertThat(mvc.perform(delete(url + "/1").cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", CSRF))
                    .header("X-XSRF-TOKEN", CSRF)).andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
        }
    }

    // ================================================================ helpers

    private long admin() {
        return user("ADMIN", "ACTIVE");
    }

    private int logs(long admin, String action, String targetType, long targetId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = ? AND target_type = ?
                  AND target_id = ?""", Integer.class, admin, action, targetType, targetId);
    }

    private void assertField(ResultActions result, String field) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        assertThat(tree(result).path("message").asText()).isEqualTo(WorkRuleAdminService.INVALID);
        assertThat(tree(result).at("/data/" + field).asText()).as(body(result)).isNotBlank();
    }

    private static String kindOf(JsonNode data, String code) {
        for (JsonNode c : data.path("codes")) {
            if (c.path("code").asText().equals(code)) {
                return c.path("valueKind").asText();
            }
        }
        throw new AssertionError("no code " + code);
    }

    private static JsonNode version(JsonNode data, String code, String from) {
        for (JsonNode v : data.path("versions")) {
            if (v.path("ruleCode").asText().equals(code) && v.path("effectiveFrom").asText().equals(from)) {
                return v;
            }
        }
        throw new AssertionError("no version " + code + " " + from);
    }

    private static JsonNode wage(JsonNode rows, String from) {
        for (JsonNode r : rows) {
            if (r.path("effectiveFrom").asText().equals(from)) {
                return r;
            }
        }
        throw new AssertionError("no wage from " + from);
    }

    private static JsonNode threshold(JsonNode rows, String code, int year) {
        for (JsonNode r : rows) {
            if (r.path("code").asText().equals(code) && r.path("taxYear").asInt() == year) {
                return r;
            }
        }
        throw new AssertionError("no threshold " + code + " " + year);
    }

    private Map<String, Object> ruleMap(String code, String from, Object value) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ruleCode", code);
        body.put("effectiveFrom", from);
        body.put("value", value);
        body.put("sourceUrl", SOURCE);
        body.put("verifiedOn", "2026-12-15");
        body.put("verification", "VERIFIED");
        body.put("note", null);
        return body;
    }

    private String rule(String code, String from, Object value) throws Exception {
        return write(ruleMap(code, from, value));
    }

    private String wageJson(String prefecture, String from, int hourly, Integer fiscalYear) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("prefectureCode", prefecture);
        body.put("effectiveFrom", from);
        body.put("hourlyYen", hourly);
        body.put("fiscalYear", fiscalYear);
        body.put("sourceUrl", "https://www.mhlw.go.jp/stf/seisakunitsuite/bunya/koyou_roudou/roudoukijun/minimumichiran/");
        body.put("verifiedOn", "2026-12-16");
        body.put("verification", "VERIFIED");
        body.put("note", "Mức thử.");
        return write(body);
    }

    private String thresholdJson(String code, int year, long amount, String appliesTo, String label)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("taxYear", year);
        body.put("amountYen", amount);
        body.put("appliesTo", appliesTo);
        body.put("label", label);
        body.put("sourceUrl", "https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1800.htm");
        body.put("verifiedOn", null);
        body.put("verification", "UNVERIFIED");
        body.put("note", null);
        return write(body);
    }

    private String write(Map<String, Object> body) throws Exception {
        return json.writeValueAsString(body);
    }
}
