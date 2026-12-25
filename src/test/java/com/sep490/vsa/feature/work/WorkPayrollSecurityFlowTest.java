package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Who reaches the payslip estimate (after-tax contract §6, §0.8; TC-29): guests 401, staff 403 MSG18, another
 * member's place 404 like a missing one, a member reads only their own data, the module switch answers 404 WMSG-00,
 * and nothing of a member reaches the log.
 */
@ExtendWith(OutputCaptureExtension.class)
class WorkPayrollSecurityFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";

    @Autowired
    private WorkPayrollController payrollController;
    @Autowired
    private WorkController workController;

    private void expect404(ResultActions result, String message) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(404);
        assertThat(tree(result).get("success").asBoolean()).isFalse();
        assertThat(tree(result).get("message").asText()).isEqualTo(message);
        assertThat(tree(result).get("data").isNull()).isTrue();
    }

    @Test
    void guestsSignInFirst() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        for (String url : List.of("/payroll", "/payroll?year=2026", "/tax-settings", "/places/" + lawson + "/payroll")) {
            assertThat(mvc.perform(get(BASE + url)).andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
        }
        for (String url : List.of("/tax-settings", "/places/" + lawson + "/payroll")) {
            assertThat(mvc.perform(put(BASE + url).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus())
                    .as(url).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT payroll_settings FROM work_places WHERE id = ?", String.class, lawson))
                .isNull();
    }

    @Test
    void staffGetMsg18() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long staff = user(role, "ACTIVE");
            for (String url : List.of("/payroll", "/tax-settings", "/places/" + lawson + "/payroll")) {
                ResultActions read = getAs(staff, role, BASE + url);
                assertThat(status(read)).as(role + " " + url).isEqualTo(403);
                assertThat(tree(read).get("message").asText()).as(role + " " + url).isEqualTo(MSG18);
            }
            for (String url : List.of("/tax-settings", "/places/" + lawson + "/payroll")) {
                ResultActions write = putAs(staff, role, BASE + url, "{\"residency\":\"RESIDENT\"}");
                assertThat(status(write)).as(role + " " + url).isEqualTo(403);
                assertThat(tree(write).get("message").asText()).as(role + " " + url).isEqualTo(MSG18);
            }
            assertThat(count("work_member_settings", staff)).isZero();
        }
    }

    @Test
    void tc29AnotherMembersPlaceIsNotFoundAndEachMemberReadsOnlyTheirOwn(CapturedOutput output) throws Exception {
        long me = member();
        long mine = place(me, "Lawson Ueno");
        ResultActions saved = putAs(me, BASE + "/places/" + mine + "/payroll", """
                {"payPeriod":"MONTHLY","payMonthOffset":0,"withholdingColumn":"KOU","dependents":3,
                 "workingStudent":true,"residentTax":{"mode":"DEDUCTED","monthlyYen":864209}}""");
        assertThat(status(saved)).as(body(saved)).isEqualTo(200);
        assertThat(status(putAs(me, BASE + "/tax-settings", """
                {"residency":"RESIDENT","residentTax":{"status":"SEPARATE","separateYen":913579}}"""))).isEqualTo(200);
        jdbc.update("""
                INSERT INTO work_pay_records (user_id, work_place_id, work_month, gross_yen, net_yen, note, deductions,
                                              created_at, updated_at)
                VALUES (?, ?, ?, 1975313, 1864207, 'ghi chu bi mat', '{"incomeTaxYen": 135791}', NOW(), NOW())""",
                me, mine, LocalDate.of(2026, 11, 1));
        long recordId = jdbc.queryForObject("SELECT MAX(id) FROM work_pay_records WHERE user_id = ?", Long.class, me);

        long other = member();
        long hers = place(other, "FamilyMart");
        // her calls on my place: 404 like a missing one, nothing changed
        expect404(getAs(other, BASE + "/places/" + mine + "/payroll"), WorkException.PLACE_NOT_FOUND);
        expect404(putAs(other, BASE + "/places/" + mine + "/payroll", "{}"), WorkException.PLACE_NOT_FOUND);
        expect404(getAs(me, BASE + "/places/999999999/payroll"), WorkException.PLACE_NOT_FOUND);
        assertThat(status(putAs(other, BASE + "/pay-records/" + recordId,
                "{\"workPlaceId\":" + hers + ",\"month\":\"2026-11\",\"grossYen\":1,\"deductions\":null}")))
                .isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT CAST(JSON_EXTRACT(payroll_settings, '$.dependents') AS UNSIGNED) FROM work_places "
                + "WHERE id = ?", Integer.class, mine)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT deductions IS NOT NULL FROM work_pay_records WHERE id = ?",
                Boolean.class, recordId)).isTrue();

        // she reads her own (empty) settings and payroll: nothing of mine
        JsonNode herTax = tree(getAs(other, BASE + "/tax-settings")).get("data");
        assertThat(herTax.get("saved").asBoolean()).isFalse();
        assertThat(herTax.at("/settings/residency").isNull()).isTrue();
        ResultActions herPayroll = getAs(other, BASE + "/payroll?year=2026");
        assertThat(status(herPayroll)).as(body(herPayroll)).isEqualTo(200);
        assertThat(tree(herPayroll).at("/data/memberSettingsSaved").asBoolean()).isFalse();
        String herAnswer = body(herPayroll);
        assertThat(herAnswer).doesNotContain("Lawson Ueno").doesNotContain("1975313").doesNotContain("1864207")
                .doesNotContain("864209").doesNotContain("135791");
        JsonNode herPlace = tree(getAs(other, BASE + "/places/" + hers + "/payroll")).get("data");
        assertThat(herPlace.get("sourceOptions")).isEmpty();
        assertThat(herPlace.get("otherKouSources")).isEmpty();
        // my place cannot be her payslip source
        ResultActions refused = putAs(other, BASE + "/places/" + hers + "/payroll", "{\"paySourcePlaceId\":" + mine + "}");
        assertThat(status(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/paySourcePlaceId").asText())
                .isEqualTo("Nơi làm này không có trong sổ của bạn.");

        // I read mine
        ResultActions myPayroll = getAs(me, BASE + "/payroll?year=2026");
        assertThat(status(myPayroll)).as(body(myPayroll)).isEqualTo(200);
        assertThat(tree(myPayroll).at("/data/memberSettingsSaved").asBoolean()).isTrue();

        // nothing of either member in the log
        assertThat(output.getAll()).doesNotContain("Lawson Ueno").doesNotContain("ghi chu bi mat")
                .doesNotContain("1975313").doesNotContain("913579").doesNotContain("864209");
    }

    @Test
    void theModuleSwitchClosesThePayrollToo() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ReflectionTestUtils.setField(payrollController, "enabled", false);
        ReflectionTestUtils.setField(workController, "enabled", false);
        try {
            for (String url : List.of("/payroll", "/tax-settings", "/places/" + lawson + "/payroll")) {
                expect404(getAs(me, BASE + url), WorkException.FEATURE_OFF);
            }
            expect404(putAs(me, BASE + "/tax-settings", "{}"), WorkException.FEATURE_OFF);
            expect404(putAs(me, BASE + "/places/" + lawson + "/payroll", "{}"), WorkException.FEATURE_OFF);
            expect404(postAs(me, BASE + "/pay-records", "{\"workPlaceId\":" + lawson
                    + ",\"month\":\"2026-11\",\"grossYen\":1,\"deductions\":{\"incomeTaxYen\":1}}"),
                    WorkException.FEATURE_OFF);
        } finally {
            ReflectionTestUtils.setField(payrollController, "enabled", true);
            ReflectionTestUtils.setField(workController, "enabled", true);
        }
        assertThat(count("work_member_settings", me)).isZero();
        assertThat(count("work_pay_records", me)).isZero();
        assertThat(status(getAs(me, BASE + "/tax-settings"))).isEqualTo(200);
    }
}
