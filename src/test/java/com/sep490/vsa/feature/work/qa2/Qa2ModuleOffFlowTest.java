package com.sep490.vsa.feature.work.qa2;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code app.work.enabled=false} (contract §8 "apply app.work.enabled like WorkController"): every new member endpoint
 * answers 404 WMSG-00. Its own Spring context.
 */
@TestPropertySource(properties = "app.work.enabled=false")
class Qa2ModuleOffFlowTest extends Qa2Support {

    private static final String OFF = "Sổ làm thêm đang tạm tắt.";

    @Test
    void everyNewEndpointIsOffForMembers() throws Exception {
        long me = member();
        List<Object[]> calls = List.of(
                new Object[]{HttpMethod.GET, BASE + "/places/1/wages", null},
                new Object[]{HttpMethod.POST, BASE + "/places/1/wages", "{\"hourlyWageYen\":1000}"},
                new Object[]{HttpMethod.PUT, BASE + "/places/1/wages/1", "{\"hourlyWageYen\":1000}"},
                new Object[]{HttpMethod.DELETE, BASE + "/places/1/wages/1", null},
                new Object[]{HttpMethod.GET, BASE + "/income", null},
                new Object[]{HttpMethod.GET, BASE + "/templates", null},
                new Object[]{HttpMethod.POST, BASE + "/templates", "{}"},
                new Object[]{HttpMethod.POST, BASE + "/templates/apply", "{}"},
                new Object[]{HttpMethod.GET, BASE + "/pay-records", null},
                new Object[]{HttpMethod.POST, BASE + "/pay-records", "{}"},
                new Object[]{HttpMethod.GET, BASE + "/summary", null},
                new Object[]{HttpMethod.GET, BASE + "/settings", null},
                new Object[]{HttpMethod.PUT, BASE + "/settings", "{\"alertsEnabled\":true}"},
                new Object[]{HttpMethod.GET, BASE + "/calendar.ics", null});
        for (Object[] call : calls) {
            ResultActions answer = send((HttpMethod) call[0], (String) call[1], (String) call[2],
                    session(me, "USER"), true);
            assertThat(status(answer)).as(call[0] + " " + call[1]).isEqualTo(404);
            assertThat(tree(answer).path("message").asText()).as(call[0] + " " + call[1]).isEqualTo(OFF);
        }
        assertThat(count("work_member_settings", me)).isZero();
    }
}
