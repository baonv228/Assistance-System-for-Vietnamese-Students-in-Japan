package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Regulatory configuration for Admins (contract §9, D-28): rule versions, minimum wages and income thresholds, each
 * change in the activity log. The rows this class adds are far in the future (2031+), marked by their source
 * "https://example.test/qa2…"; the rule versions and Tottori's minimum wages it may touch are restored after each test.
 */
class Qa2AdminRulesFlowTest extends Qa2Support {

    private static final String ADMIN_BASE = "/api/admin/work";
    private static final String SOURCE = "https://example.test/qa2-admin";
    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";
    private static final String NOT_FOUND = "Không tìm thấy dòng quy định này.";
    private static final String SOURCE_MESSAGE = "Hãy nhập đường dẫn nguồn chính thức.";
    private static final String VERIFIED_MESSAGE = "Số liệu đã xác minh cần ngày kiểm tra.";
    private static final List<String> TOUCHED_CODES = List.of("OVERTIME_PREMIUM", "TERM_WEEK", "COMMUTE_NONTAX",
            "PROHIBITED_WORKPLACE", "NIGHT_PREMIUM");
    private static final String TOTTORI = "31";
    private static final String COLUMNS = "id, rule_code, effective_from, effective_to, limit_minutes, rate_pct,"
            + " amount_yen, source_url, verified_on, verification, note";
    private static final String MW_COLUMNS = "id, prefecture_code, effective_from, hourly_yen, fiscal_year, source_url,"
            + " verified_on, verification, note";

    private List<Map<String, Object>> ruleSnapshot;
    private List<Map<String, Object>> wageSnapshot;
    private long admin;

    @BeforeEach
    void snapshot() {
        ruleSnapshot = jdbc.queryForList("SELECT " + COLUMNS + " FROM work_rule_versions WHERE rule_code IN ("
                + "'OVERTIME_PREMIUM','TERM_WEEK','COMMUTE_NONTAX','PROHIBITED_WORKPLACE','NIGHT_PREMIUM')");
        wageSnapshot = jdbc.queryForList("SELECT " + MW_COLUMNS + " FROM work_min_wages WHERE prefecture_code = ?",
                TOTTORI);
        admin = user("ADMIN", "ACTIVE");
    }

    @AfterEach
    void restore() {
        jdbc.update("DELETE FROM work_rule_versions WHERE rule_code IN ('OVERTIME_PREMIUM','TERM_WEEK','COMMUTE_NONTAX',"
                + "'PROHIBITED_WORKPLACE','NIGHT_PREMIUM')");
        for (Map<String, Object> r : ruleSnapshot) {
            jdbc.update("INSERT INTO work_rule_versions (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    r.get("id"), r.get("rule_code"), r.get("effective_from"), r.get("effective_to"),
                    r.get("limit_minutes"), r.get("rate_pct"), r.get("amount_yen"), r.get("source_url"),
                    r.get("verified_on"), r.get("verification"), r.get("note"));
        }
        jdbc.update("DELETE FROM work_min_wages WHERE prefecture_code = ? OR source_url LIKE 'https://example.test/qa2%'",
                TOTTORI);
        for (Map<String, Object> r : wageSnapshot) {
            jdbc.update("INSERT INTO work_min_wages (" + MW_COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?)",
                    r.get("id"), r.get("prefecture_code"), r.get("effective_from"), r.get("hourly_yen"),
                    r.get("fiscal_year"), r.get("source_url"), r.get("verified_on"), r.get("verification"),
                    r.get("note"));
        }
        jdbc.update("DELETE FROM work_income_thresholds WHERE code LIKE 'QA2\\_%' OR source_url LIKE 'https://example.test/qa2%'");
        jdbc.update("DELETE FROM activity_logs WHERE actor_id = ?", admin);
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions adminGet(String path) throws Exception {
        return getAs(admin, "ADMIN", ADMIN_BASE + path);
    }

    private ResultActions adminPost(String path, Object body) throws Exception {
        return postAs(admin, "ADMIN", ADMIN_BASE + path, js(body));
    }

    private ResultActions adminPut(String path, Object body) throws Exception {
        return putAs(admin, "ADMIN", ADMIN_BASE + path, js(body));
    }

    private ResultActions adminDelete(String path) throws Exception {
        return deleteAs(admin, "ADMIN", ADMIN_BASE + path);
    }

    /** Status check without the member wording scan (Admin pages show the sources' own notes). */
    private JsonNode data(ResultActions result, int expected) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(expected);
        return tree(result).path("data");
    }

    private JsonNode adminFields(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        return tree(result).path("data");
    }

    private JsonNode version(String code, String from) throws Exception {
        for (JsonNode v : data(adminGet("/rule-versions"), 200).path("versions")) {
            if (code.equals(v.path("ruleCode").asText()) && from.equals(v.path("effectiveFrom").asText())) {
                return v;
            }
        }
        return null;
    }

    private JsonNode minWage(String from) throws Exception {
        for (JsonNode r : data(adminGet("/min-wages?prefecture=" + TOTTORI), 200).path("rows")) {
            if (from.equals(r.path("effectiveFrom").asText())) {
                return r;
            }
        }
        return null;
    }

    private JsonNode threshold(String code, int year) throws Exception {
        for (JsonNode r : data(adminGet("/income-thresholds"), 200).path("rows")) {
            if (code.equals(r.path("code").asText()) && r.path("taxYear").asInt() == year) {
                return r;
            }
        }
        return null;
    }

    private List<Map<String, Object>> logs() {
        return jdbc.queryForList("SELECT action, target_type, target_id FROM activity_logs WHERE actor_id = ? ORDER BY id",
                admin);
    }

    private static void assertLog(Map<String, Object> log, String targetType, String suffix, long id) {
        assertThat(log.get("target_type")).as(log.toString()).isEqualTo(targetType);
        assertThat((String) log.get("action")).as(log.toString()).endsWith(suffix);
        assertThat(((Number) log.get("target_id")).longValue()).as(log.toString()).isEqualTo(id);
    }

    private static Map<String, Object> rule(String code, String from, Object value, String source, String verifiedOn,
                                            String verification, String note) {
        return obj("ruleCode", code, "effectiveFrom", from, "value", value, "sourceUrl", source, "verifiedOn",
                verifiedOn, "verification", verification, "note", note);
    }

    // ---------------------------------------------------------------- access

    @Test
    void onlyAdminsReachTheApiAndThePage() throws Exception {
        long member = member();
        long moderator = user("MODERATOR", "ACTIVE");
        for (String path : new String[]{"/rule-versions", "/min-wages", "/income-thresholds"}) {
            for (Object[] who : new Object[][]{{member, "USER"}, {moderator, "MODERATOR"}}) {
                ResultActions refused = getAs((long) who[0], (String) who[1], ADMIN_BASE + path);
                assertThat(status(refused)).as(who[1] + " " + path).isEqualTo(403);
                assertThat(tree(refused).path("message").asText()).isEqualTo(MSG18);
                assertThat(status(postAs((long) who[0], (String) who[1], ADMIN_BASE + path, "{}"))).isEqualTo(403);
            }
            assertThat(status(send(HttpMethod.GET, ADMIN_BASE + path, null, null, false))).as("guest " + path)
                    .isEqualTo(401);
            assertThat(status(adminGet(path))).as("admin " + path).isEqualTo(200);
            assertThat(status(send(HttpMethod.POST, ADMIN_BASE + path, "{}", session(admin, "ADMIN"), false)))
                    .as("no CSRF token").isEqualTo(403);
        }

        MockHttpServletResponse guest = mvc.perform(get("/admin/work-rules")).andReturn().getResponse();
        assertThat(guest.getRedirectedUrl()).isEqualTo("http://localhost/login");
        MockHttpServletResponse asMember = mvc.perform(get("/admin/work-rules").session(session(member, "USER")))
                .andReturn().getResponse();
        assertThat(asMember.getRedirectedUrl()).isEqualTo("/");
        MockHttpServletResponse asAdmin = mvc.perform(get("/admin/work-rules").session(session(admin, "ADMIN")))
                .andReturn().getResponse();
        assertThat(asAdmin.getStatus()).as(String.valueOf(asAdmin.getRedirectedUrl())).isEqualTo(200);
        assertThat(asAdmin.getForwardedUrl()).isEqualTo("/pages/admin/work-rules.html");
    }

    // ---------------------------------------------------------------- rule versions

    @Test
    void theRuleListNamesEachCodeWithItsKindOfValue() throws Exception {
        JsonNode data = data(adminGet("/rule-versions"), 200);
        Map<String, String> kinds = new java.util.HashMap<>();
        data.path("codes").forEach(c -> kinds.put(c.path("code").asText(), c.path("valueKind").asText()));
        assertThat(kinds).containsEntry("TERM_WEEK", "MINUTES").containsEntry("VACATION_DAY", "MINUTES")
                .containsEntry("LABOR_DAY", "MINUTES").containsEntry("LABOR_WEEK", "MINUTES")
                .containsEntry("NIGHT_PREMIUM", "PERCENT").containsEntry("OVERTIME_PREMIUM", "PERCENT")
                .containsEntry("COMMUTE_NONTAX", "YEN").containsEntry("PROHIBITED_WORKPLACE", "NONE");
        data.path("codes").forEach(c -> assertThat(c.path("label").asText()).isNotBlank());
        JsonNode termWeek = version("TERM_WEEK", "2000-01-01");
        assertThat(termWeek).isNotNull();
        assertThat(termWeek.path("limitMinutes").asInt()).isEqualTo(1680);
        assertThat(termWeek.path("current").asBoolean()).isTrue();
        assertThat(termWeek.path("effectiveTo").isNull()).isTrue();
        assertThat(version("NIGHT_PREMIUM", "2000-01-01").path("ratePct").asInt()).isEqualTo(25);
        assertThat(version("COMMUTE_NONTAX", "2000-01-01").path("amountYen").asLong()).isEqualTo(150_000);
    }

    @Test
    void aNewRuleVersionClosesTheOpenOneAndCanBeEditedAndDeleted() throws Exception {
        int logsBefore = logs().size();
        data(adminPost("/rule-versions", rule("OVERTIME_PREMIUM", "2031-01-01", 30, SOURCE + "/rule", "2026-12-01",
                "VERIFIED", "QA2")), 201);
        JsonNode created = version("OVERTIME_PREMIUM", "2031-01-01");
        assertThat(created).isNotNull();
        assertThat(created.path("ratePct").asInt()).isEqualTo(30);
        assertThat(created.path("effectiveTo").isNull()).isTrue();
        assertThat(created.path("current").asBoolean(true)).isFalse();
        assertThat(created.path("sourceUrl").asText()).isEqualTo(SOURCE + "/rule");
        assertThat(created.path("verifiedOn").asText()).isEqualTo("2026-12-01");
        JsonNode seed = version("OVERTIME_PREMIUM", "2000-01-01");
        assertThat(seed.path("effectiveTo").asText()).as("exclusive end = new start").isEqualTo("2031-01-01");
        assertThat(seed.path("current").asBoolean()).isTrue();
        long id = created.path("id").asLong();
        List<Map<String, Object>> logs = logs();
        assertThat(logs).hasSize(logsBefore + 1);
        assertLog(logs.get(logs.size() - 1), "WORK_RULE", "_CREATED", id);

        // not after the latest version
        for (String from : new String[]{"2030-06-01", "2031-01-01"}) {
            JsonNode conflict = conflict(adminPost("/rule-versions", rule("OVERTIME_PREMIUM", from, 40,
                    SOURCE + "/rule", null, "UNVERIFIED", null)), "WMSG-19");
            assertThat(conflict.path("message").asText())
                    .isEqualTo("Phiên bản mới phải bắt đầu sau phiên bản mới nhất (01/01/2031).");
        }

        // edit: value, source, check date, verification, note; never the dates
        Map<String, Object> edit = obj("effectiveFrom", "2035-01-01", "value", 35, "sourceUrl", SOURCE + "/rule2",
                "verifiedOn", null, "verification", "UNVERIFIED", "note", "QA2 sửa");
        JsonNode changed = data(adminPut("/rule-versions/" + id, edit), 200);
        assertThat(changed.path("changed").asBoolean()).as(changed.toString()).isTrue();
        JsonNode after = version("OVERTIME_PREMIUM", "2031-01-01");
        assertThat(after).as("the start date never moves").isNotNull();
        assertThat(after.path("ratePct").asInt()).isEqualTo(35);
        assertThat(after.path("verification").asText()).isEqualTo("UNVERIFIED");
        assertThat(after.path("note").asText()).isEqualTo("QA2 sửa");
        assertLog(logs().get(logs().size() - 1), "WORK_RULE", "_UPDATED", id);
        int logsNow = logs().size();
        assertThat(data(adminPut("/rule-versions/" + id, edit), 200).path("changed").asBoolean(true)).isFalse();
        assertThat(logs()).as("unchanged: no log").hasSize(logsNow);

        // only the latest version of a code with an earlier one can go
        conflict(adminDelete("/rule-versions/" + seed.path("id").asLong()), "WMSG-20");
        data(adminDelete("/rule-versions/" + id), 200);
        assertThat(version("OVERTIME_PREMIUM", "2031-01-01")).isNull();
        assertThat(version("OVERTIME_PREMIUM", "2000-01-01").path("effectiveTo").isNull()).as("open again").isTrue();
        assertLog(logs().get(logs().size() - 1), "WORK_RULE", "_DELETED", id);
        JsonNode only = conflict(adminDelete("/rule-versions/" + seed.path("id").asLong()), "WMSG-20");
        assertThat(only.path("message").asText())
                .isEqualTo("Không thể xóa phiên bản duy nhất hoặc không phải mới nhất của quy định này.");

        ResultActions missing = adminDelete("/rule-versions/" + id);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).path("message").asText()).isEqualTo(NOT_FOUND);
        assertThat(status(adminPut("/rule-versions/" + id, edit))).isEqualTo(404);
    }

    @Test
    void ruleValuesFollowTheirKindAndTheCommonFieldsAreChecked() throws Exception {
        Object[][] bad = {
                {"OVERTIME_PREMIUM", 1001}, {"OVERTIME_PREMIUM", -1}, {"OVERTIME_PREMIUM", 1.5},
                {"OVERTIME_PREMIUM", null}, {"TERM_WEEK", 0}, {"TERM_WEEK", 10_081},
                {"COMMUTE_NONTAX", 10_000_001}, {"COMMUTE_NONTAX", -1}, {"PROHIBITED_WORKPLACE", 5},
        };
        for (Object[] c : bad) {
            JsonNode fields = adminFields(adminPost("/rule-versions", rule((String) c[0], "2032-01-01", c[1],
                    SOURCE, null, "UNVERIFIED", null)));
            assertThat(fields.has("value")).as(c[0] + " = " + c[1] + ": " + fields).isTrue();
        }
        assertThat(adminFields(adminPost("/rule-versions", rule("KHONG_CO", "2032-01-01", 1, SOURCE, null,
                "UNVERIFIED", null))).has("ruleCode")).isTrue();
        for (String url : new String[]{null, "", "ftp://example.test/a", "example.test/a",
                "https://example.test/" + "a".repeat(480)}) {
            assertThat(adminFields(adminPost("/rule-versions", rule("TERM_WEEK", "2032-01-01", 1680, url, null,
                    "UNVERIFIED", null))).path("sourceUrl").asText()).as("url " + url).isEqualTo(SOURCE_MESSAGE);
        }
        for (String day : new String[]{null, "2026-12-17"}) {
            assertThat(adminFields(adminPost("/rule-versions", rule("TERM_WEEK", "2032-01-01", 1680, SOURCE, day,
                    "VERIFIED", null))).path("verifiedOn").asText()).as("verifiedOn " + day).isEqualTo(VERIFIED_MESSAGE);
        }
        assertThat(adminFields(adminPost("/rule-versions", rule("TERM_WEEK", "2032-01-01", 1680, SOURCE, null,
                "CHẮC", null))).has("verification")).isTrue();
        assertThat(adminFields(adminPost("/rule-versions", rule("TERM_WEEK", "2032-01-01", 1680, SOURCE, null,
                "UNVERIFIED", "n".repeat(501)))).has("note")).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_rule_versions WHERE effective_from >= '2031-01-01'",
                Integer.class)).as("nothing written").isZero();

        // the bounds are accepted; NONE takes no value; a check date of today is fine
        data(adminPost("/rule-versions", rule("TERM_WEEK", "2032-01-01", 10_080, SOURCE, "2026-12-16", "VERIFIED",
                null)), 201);
        data(adminPost("/rule-versions", rule("COMMUTE_NONTAX", "2032-01-01", 0, SOURCE, null, "UNVERIFIED", null)),
                201);
        data(adminPost("/rule-versions", rule("NIGHT_PREMIUM", "2032-01-01", 1000, SOURCE, null, "UNVERIFIED", null)),
                201);
        data(adminPost("/rule-versions", rule("PROHIBITED_WORKPLACE", "2032-01-01", null, SOURCE, null, "UNVERIFIED",
                null)), 201);
        assertThat(version("TERM_WEEK", "2032-01-01").path("limitMinutes").asInt()).isEqualTo(10_080);
    }

    // ---------------------------------------------------------------- minimum wages

    @Test
    void minimumWagesOfAPrefecture() throws Exception {
        JsonNode list = data(adminGet("/min-wages?prefecture=" + TOTTORI), 200);
        assertThat(list.path("prefectures")).hasSizeGreaterThanOrEqualTo(47);
        list.path("rows").forEach(r -> assertThat(r.path("prefectureCode").asText()).isEqualTo(TOTTORI));
        JsonNode fy2026 = minWage("2026-10-03");
        assertThat(fy2026.path("hourlyYen").asInt()).isEqualTo(1090);
        assertThat(fy2026.path("current").asBoolean()).isTrue();
        assertThat(fy2026.path("endDate").isNull()).isTrue();
        assertThat(minWage("2025-10-04").path("endDate").asText()).as("the day before the next row")
                .isEqualTo("2026-10-02");

        int logsBefore = logs().size();
        Map<String, Object> body = obj("prefectureCode", TOTTORI, "effectiveFrom", "2032-10-01", "hourlyYen", 1500,
                "fiscalYear", 2032, "sourceUrl", SOURCE + "/mw", "verifiedOn", "2026-12-01", "verification", "VERIFIED",
                "note", "QA2");
        data(adminPost("/min-wages", body), 201);
        JsonNode created = minWage("2032-10-01");
        assertThat(created).isNotNull();
        assertThat(created.path("hourlyYen").asInt()).isEqualTo(1500);
        assertThat(created.path("fiscalYear").asInt()).isEqualTo(2032);
        assertThat(created.path("current").asBoolean(true)).isFalse();
        assertThat(created.path("prefectureName").asText()).isNotBlank();
        assertThat(minWage("2026-10-03").path("endDate").asText()).isEqualTo("2032-09-30");
        long id = created.path("id").asLong();
        assertLog(logs().get(logsBefore), "WORK_MIN_WAGE", "_CREATED", id);

        JsonNode conflict = conflict(adminPost("/min-wages", body), "WMSG-21");
        assertThat(conflict.path("message").asText()).isEqualTo("Tỉnh này đã có mức lương tối thiểu từ 01/10/2032.");
        for (Object yen : new Object[]{0, 10_001, 1.5, null}) {
            Map<String, Object> bad = new java.util.LinkedHashMap<>(body);
            bad.put("effectiveFrom", "2033-10-01");
            bad.put("hourlyYen", yen);
            assertThat(adminFields(adminPost("/min-wages", bad)).has("hourlyYen")).as("hourlyYen " + yen).isTrue();
        }
        Map<String, Object> noSource = new java.util.LinkedHashMap<>(body);
        noSource.put("effectiveFrom", "2033-10-01");
        noSource.put("sourceUrl", "javascript:alert(1)");
        assertThat(adminFields(adminPost("/min-wages", noSource)).path("sourceUrl").asText()).isEqualTo(SOURCE_MESSAGE);
        Map<String, Object> unknownPrefecture = new java.util.LinkedHashMap<>(body);
        unknownPrefecture.put("prefectureCode", "99");
        assertThat(status(adminPost("/min-wages", unknownPrefecture))).isEqualTo(400);

        Map<String, Object> edit = new java.util.LinkedHashMap<>(body);
        edit.put("hourlyYen", 1550);
        assertThat(data(adminPut("/min-wages/" + id, edit), 200).path("changed").asBoolean()).isTrue();
        assertThat(minWage("2032-10-01").path("hourlyYen").asInt()).isEqualTo(1550);
        assertLog(logs().get(logs().size() - 1), "WORK_MIN_WAGE", "_UPDATED", id);
        int logsNow = logs().size();
        assertThat(data(adminPut("/min-wages/" + id, edit), 200).path("changed").asBoolean(true)).isFalse();
        assertThat(logs()).hasSize(logsNow);

        data(adminDelete("/min-wages/" + id), 200);
        assertThat(minWage("2032-10-01")).isNull();
        assertThat(minWage("2026-10-03").path("endDate").isNull()).isTrue();
        assertLog(logs().get(logs().size() - 1), "WORK_MIN_WAGE", "_DELETED", id);
        ResultActions missing = adminDelete("/min-wages/" + id);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).path("message").asText()).isEqualTo(NOT_FOUND);
    }

    // ---------------------------------------------------------------- thresholds

    @Test
    void incomeThresholds() throws Exception {
        int logsBefore = logs().size();
        // Codes are [A-Z_]{3,40} (contract §9): no digits, so not "QA2_…".
        Map<String, Object> body = obj("code", "QAB_TEST_LINE", "taxYear", 2031, "amountYen", 1_000_000,
                "appliesTo", "ALL", "label", "Mốc tham khảo thử của QA", "sourceUrl", SOURCE + "/th",
                "verifiedOn", null, "verification", "UNVERIFIED", "note", null);
        data(adminPost("/income-thresholds", body), 201);
        JsonNode created = threshold("QAB_TEST_LINE", 2031);
        assertThat(created).isNotNull();
        assertThat(created.path("amountYen").asLong()).isEqualTo(1_000_000);
        long id = created.path("id").asLong();
        assertLog(logs().get(logsBefore), "WORK_THRESHOLD", "_CREATED", id);
        assertThat(threshold("NO_TAX_SALARY", 2026).path("amountYen").asLong()).isEqualTo(1_780_000);

        JsonNode conflict = conflict(adminPost("/income-thresholds", body), "WMSG-22");
        assertThat(conflict.path("message").asText()).isEqualTo("Mốc này đã có cho năm 2031.");

        Object[][] bad = {
                {"code", "qa2_lower"}, {"code", "AB"}, {"code", "QA2-DASH"}, {"code", "Q".repeat(41)},
                {"taxYear", 1999}, {"taxYear", 2101}, {"amountYen", -1}, {"amountYen", 100_000_001},
                {"appliesTo", "EVERYONE"}, {"label", ""}, {"label", "x".repeat(201)},
                {"label", "Thu nhập dưới mốc này được miễn thuế"}, {"label", "Dưới mốc này là an toàn"},
                {"label", "Mốc HỢP PHÁP"},
        };
        for (Object[] c : bad) {
            Map<String, Object> wrong = new java.util.LinkedHashMap<>(body);
            wrong.put("code", "QAB_OTHER");
            wrong.put((String) c[0], c[1]);
            assertThat(adminFields(adminPost("/income-thresholds", wrong)).has((String) c[0]))
                    .as(c[0] + " = " + c[1]).isTrue();
        }
        Map<String, Object> bounds = new java.util.LinkedHashMap<>(body);
        bounds.put("code", "QAB_" + "B".repeat(36));
        bounds.put("taxYear", 2100);
        bounds.put("amountYen", 100_000_000);
        bounds.put("appliesTo", "STUDENT");
        data(adminPost("/income-thresholds", bounds), 201);

        Map<String, Object> edit = new java.util.LinkedHashMap<>(body);
        edit.put("amountYen", 1_100_000);
        assertThat(data(adminPut("/income-thresholds/" + id, edit), 200).path("changed").asBoolean()).isTrue();
        assertThat(threshold("QAB_TEST_LINE", 2031).path("amountYen").asLong()).isEqualTo(1_100_000);
        int logsNow = logs().size();
        assertThat(data(adminPut("/income-thresholds/" + id, edit), 200).path("changed").asBoolean(true)).isFalse();
        assertThat(logs()).hasSize(logsNow);
        data(adminDelete("/income-thresholds/" + id), 200);
        assertThat(threshold("QAB_TEST_LINE", 2031)).isNull();
        List<String> actions = new ArrayList<>();
        logs().forEach(l -> actions.add(l.get("target_type") + " " + l.get("action")));
        assertThat(actions.get(actions.size() - 1)).startsWith("WORK_THRESHOLD ").endsWith("_DELETED");
        ResultActions missing = adminPut("/income-thresholds/" + id, edit);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).path("message").asText()).isEqualTo(NOT_FOUND);
    }
}
