package com.sep490.vsa.feature.work.qa3;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code app.work.enabled=false} (contract §6 head, §11.21: the new controller has its own check): every payroll
 * endpoint answers 404 WMSG-00 to a member, and nothing is written. Its own Spring context.
 */
@TestPropertySource(properties = "app.work.enabled=false")
class Qa3PayrollModuleOffFlowTest extends Qa3Support {

    @Test
    void everyPayrollEndpointIsOff() throws Exception {
        long me = member();
        jdbc.update("INSERT INTO work_places (user_id, name, category, color_index) VALUES (?, 'Lawson', 'KONBINI', 1)",
                me);
        long place = jdbc.queryForObject("SELECT MAX(id) FROM work_places WHERE user_id = ?", Long.class, me);
        List<Object[]> calls = List.of(
                new Object[]{HttpMethod.GET, BASE + "/payroll", null},
                new Object[]{HttpMethod.GET, BASE + "/payroll?year=2026", null},
                new Object[]{HttpMethod.GET, BASE + "/places/" + place + "/payroll", null},
                new Object[]{HttpMethod.PUT, BASE + "/places/" + place + "/payroll", "{\"withholdingColumn\":\"KOU\"}"},
                new Object[]{HttpMethod.GET, BASE + "/tax-settings", null},
                new Object[]{HttpMethod.PUT, BASE + "/tax-settings", "{\"residency\":\"RESIDENT\"}"},
                new Object[]{HttpMethod.POST, BASE + "/pay-records",
                        "{\"workPlaceId\":" + place + ",\"month\":\"2026-11\",\"grossYen\":1000,"
                                + "\"deductions\":{\"incomeTaxYen\":10}}"});
        for (Object[] call : calls) {
            ResultActions answer = send((HttpMethod) call[0], (String) call[1], (String) call[2],
                    session(me, "USER"), true);
            assertThat(status(answer)).as(call[0] + " " + call[1]).isEqualTo(404);
            assertThat(tree(answer).path("message").asText()).as(call[0] + " " + call[1]).isEqualTo(WMSG00);
        }
        assertThat(count("work_member_settings", me)).isZero();
        assertThat(count("work_pay_records", me)).isZero();
    }
}
