package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent QA of who may call the payroll endpoints (contract §6 head, Phase 1 TC-29): guests 401, staff 403 MSG18,
 * a locked or deleted member's session ends (401), CSRF on every write, another member's place 404 (in
 * {@link Qa3PlacePayrollFlowTest}), own data only (in {@link Qa3PayrollFlowTest}).
 */
class Qa3PayrollSecurityFlowTest extends Qa3Support {

    private record Call(HttpMethod method, String url, String body) {
        @Override
        public String toString() {
            return method + " " + url;
        }
    }

    private static List<Call> calls(long place) {
        return List.of(
                new Call(HttpMethod.GET, BASE + "/payroll?year=2026", null),
                new Call(HttpMethod.GET, BASE + "/places/" + place + "/payroll", null),
                new Call(HttpMethod.PUT, BASE + "/places/" + place + "/payroll", "{\"withholdingColumn\":\"KOU\"}"),
                new Call(HttpMethod.GET, BASE + "/tax-settings", null),
                new Call(HttpMethod.PUT, BASE + "/tax-settings", "{\"residency\":\"RESIDENT\"}"));
    }

    private ResultActions send(Call call, long user, String role, boolean csrf) throws Exception {
        return send(call.method(), call.url(), call.body(), user == 0 ? null : session(user, role), csrf);
    }

    @Test
    void guestsAreAskedToSignIn() throws Exception {
        long owner = member();
        long place = place(owner, "Lawson", null, null);
        for (Call call : calls(place)) {
            assertThat(status(send(call, 0, null, true))).as(call.toString()).isEqualTo(401);
        }
    }

    @Test
    void staffGetMsg18() throws Exception {
        long owner = member();
        long place = place(owner, "Lawson", null, null);
        for (String role : List.of("MODERATOR", "ADMIN", "ACADEMIC_MANAGER")) {
            long staff = user(role, "ACTIVE");
            for (Call call : calls(place)) {
                ResultActions answer = send(call, staff, role, true);
                assertThat(status(answer)).as(role + " " + call).isEqualTo(403);
                JsonNode body = tree(answer);
                assertThat(body.path("success").asBoolean(true)).as(role + " " + call).isFalse();
                assertThat(body.path("message").asText()).as(role + " " + call).isEqualTo(MSG18);
            }
        }
    }

    @Test
    void aLockedOrDeletedMembersSessionEnds() throws Exception {
        for (String status : List.of("LOCKED", "DELETED")) {
            long gone = user("USER", status);
            for (Call call : calls(1)) {
                assertThat(status(send(call, gone, "USER", true))).as(status + " " + call).isEqualTo(401);
            }
        }
    }

    @Test
    void writesWithoutTheCsrfTokenAreRefused() throws Exception {
        long me = member();
        long place = place(me, "Lawson", null, null);
        for (Call call : calls(place)) {
            if (call.method() != HttpMethod.GET) {
                ResultActions answer = send(call, me, "USER", false);
                assertThat(status(answer)).as(call.toString()).isEqualTo(403);
                assertThat(body(answer)).as(call.toString()).doesNotContain("\"success\":true");
            }
        }
    }

    /** Needs the payroll controller: the refused writes above stored nothing. */
    @Test
    void aRefusedWriteStoresNothing() throws Exception {
        long me = member();
        long place = place(me, "Lawson", null, null);
        for (Call call : calls(place)) {
            if (call.method() != HttpMethod.GET) {
                assertThat(status(send(call, me, "USER", false))).isEqualTo(403);
            }
        }
        assertThat(ok(getAs(me, BASE + "/tax-settings"), 200).path("saved").asBoolean(true)).isFalse();
        assertThat(getPlacePayroll(me, place).at("/settings/withholdingColumn").isNull()).isTrue();
    }
}
