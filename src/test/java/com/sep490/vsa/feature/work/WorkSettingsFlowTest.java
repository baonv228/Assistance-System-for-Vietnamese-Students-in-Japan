package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * "Cài đặt" of "Sổ làm thêm" (contract §8): {@code GET|PUT /api/me/work/settings} — defaults without a row, the
 * reminders switch (upsert), the calendar link's state, field errors, guests 401, staff 403, the module off 404.
 */
class WorkSettingsFlowTest extends WorkTestSupport {

    @Autowired
    private WorkSettingsController controller;

    @Test
    void defaultsWithoutARow() throws Exception {
        long me = member();
        ResultActions result = getAs(me, "/api/me/work/settings");
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        JsonNode data = tree(result).path("data");
        assertThat(data.path("alertsEnabled").asBoolean()).isTrue();
        assertThat(data.at("/calendar/enabled").asBoolean()).isFalse();
        assertThat(data.at("/calendar/createdAt").isNull()).isTrue();
        assertThat(data.at("/calendar/lastUsedAt").isNull()).isTrue();
        assertThat(count("work_member_settings", me)).isZero();
    }

    @Test
    void remindersCanBeTurnedOffAndOnAgain() throws Exception {
        long me = member();
        ResultActions off = putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":false}");
        assertThat(status(off)).as(body(off)).isEqualTo(200);
        assertThat(tree(off).at("/data/alertsEnabled").asBoolean()).isFalse();
        assertThat(tree(getAs(me, "/api/me/work/settings")).at("/data/alertsEnabled").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT alerts_enabled FROM work_member_settings WHERE user_id = ?",
                Boolean.class, me)).isFalse();

        // the same value again: still one row
        assertThat(status(putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":false}"))).isEqualTo(200);
        ResultActions on = putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":true}");
        assertThat(tree(on).at("/data/alertsEnabled").asBoolean()).isTrue();
        assertThat(count("work_member_settings", me)).isEqualTo(1);
    }

    @Test
    void theCalendarLinkShowsInTheSettings() throws Exception {
        long me = member();
        assertThat(status(postAs(me, "/api/me/work/calendar-feed", null))).isEqualTo(201);
        JsonNode calendar = tree(getAs(me, "/api/me/work/settings")).at("/data/calendar");
        assertThat(calendar.path("enabled").asBoolean()).isTrue();
        assertThat(calendar.path("createdAt").asText()).isEqualTo("2026-12-16T12:00");
        assertThat(calendar.path("lastUsedAt").isNull()).isTrue();
        // the settings never hold the link
        assertThat(body(getAs(me, "/api/me/work/settings"))).doesNotContain("work-calendar");

        assertThat(status(deleteAs(me, "/api/me/work/calendar-feed"))).isEqualTo(200);
        assertThat(tree(getAs(me, "/api/me/work/settings")).at("/data/calendar/enabled").asBoolean()).isFalse();
    }

    @Test
    void onlyABooleanIsTaken() throws Exception {
        long me = member();
        for (String bad : new String[]{"{}", "{\"alertsEnabled\":\"false\"}", "{\"alertsEnabled\":0}",
                "{\"alertsEnabled\":null}"}) {
            ResultActions result = putAs(me, "/api/me/work/settings", bad);
            assertThat(status(result)).as(bad).isEqualTo(400);
            assertThat(tree(result).at("/data/alertsEnabled").asText()).isEqualTo(WorkSettingsService.ALERTS_INVALID);
        }
        assertThat(count("work_member_settings", me)).isZero();
    }

    @Test
    void guestsStaffAndTheModuleSwitch() throws Exception {
        assertThat(mvc.perform(get("/api/me/work/settings")).andReturn().getResponse().getStatus()).isEqualTo(401);
        long moderator = user("MODERATOR", "ACTIVE");
        assertThat(status(getAs(moderator, "MODERATOR", "/api/me/work/settings"))).isEqualTo(403);
        long admin = user("ADMIN", "ACTIVE");
        assertThat(status(putAs(admin, "ADMIN", "/api/me/work/settings", "{\"alertsEnabled\":false}")))
                .isEqualTo(403);

        long me = member();
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions result = getAs(me, "/api/me/work/settings");
            assertThat(status(result)).isEqualTo(404);
            assertThat(tree(result).path("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
            assertThat(status(putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":false}"))).isEqualTo(404);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
        assertThat(count("work_member_settings", me)).isZero();
    }
}
