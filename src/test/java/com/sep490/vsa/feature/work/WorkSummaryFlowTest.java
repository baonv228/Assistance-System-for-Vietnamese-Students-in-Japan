package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The member Home's card "Giờ làm tuần này" (contract §6.6): today's window and status, the shifts waiting for
 * confirmation, the next shift; only {@code hasPlaces:false} without places; hours only, never money.
 */
class WorkSummaryFlowTest extends WorkTestSupport {

    private static final String SUMMARY = "/api/me/work/summary";

    @Autowired
    private WorkController controller;

    @Test
    void withoutPlacesOnlyThatIsSaid() throws Exception {
        long me = member();
        ResultActions read = getAs(me, SUMMARY);
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        JsonNode data = tree(read).get("data");
        List<String> names = new ArrayList<>();
        data.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactly("hasPlaces");
        assertThat(data.get("hasPlaces").asBoolean()).isFalse();
    }

    @Test
    void todaysWindowPendingShiftsAndTheNextShift() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // worked Monday, a Tuesday shift not confirmed yet, tonight and Friday still to come
        shift(me, lawson, "2026-12-14T18:00", "2026-12-14T22:00", 0, true);
        shift(me, lawson, "2026-12-15T18:00", "2026-12-15T22:00");
        shift(me, lawson, "2026-12-18T18:00", "2026-12-18T22:00");
        long tonight = shift(me, lawson, "2026-12-16T17:00", "2026-12-16T21:30");
        // a cancelled shift before it is never "next"
        long cancelled = shift(me, lawson, "2026-12-16T13:00", "2026-12-16T14:00");
        assertThat(status(postAs(me, "/api/me/work/shifts/" + cancelled + "/cancel", "{}"))).isEqualTo(200);

        ResultActions read = getAs(me, SUMMARY);
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        JsonNode data = tree(read).get("data");
        assertThat(data.get("hasPlaces").asBoolean()).isTrue();
        assertThat(data.get("today").asText()).isEqualTo("2026-12-16");
        assertThat(data.get("status").asText()).isEqualTo("NORMAL");
        assertThat(data.at("/current/rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(data.at("/current/to").asText()).isEqualTo("2026-12-16");
        assertThat(data.at("/current/actualMinutes").asInt()).isEqualTo(240);
        assertThat(data.at("/current/forecastMinutes").asInt()).isEqualTo(240 + 240 + 270);
        assertThat(data.at("/current/limitMinutes").asInt()).isEqualTo(1680);
        assertThat(data.get("pendingCount").asInt()).isEqualTo(1);
        assertThat(data.at("/nextShift/start").asText()).isEqualTo("2026-12-16T17:00");
        assertThat(data.at("/nextShift/end").asText()).isEqualTo("2026-12-16T21:30");
        assertThat(data.at("/nextShift/placeName").asText()).isEqualTo("Lawson");
        assertThat(data.at("/nextShift/colorIndex").asInt()).isEqualTo(1);
        assertThat(data.get("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        // hours only: nothing about money
        assertThat(body(read)).doesNotContain("Yen").doesNotContain("yên");
        assertThat(tonight).isPositive();
    }

    @Test
    void theStatusFollowsTheLimits() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // 30 hours in the 7 dates up to today: over the 28 hours of term time
        for (int day = 10; day <= 15; day++) {
            insertShift(me, lawson, LocalDate.of(2026, 12, day).atTime(9, 0), LocalDate.of(2026, 12, day).atTime(14, 0),
                    "COMPLETED");
        }
        JsonNode data = tree(getAs(me, SUMMARY)).get("data");
        assertThat(data.get("status").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(data.at("/current/exceededMinutes").asInt()).isEqualTo(120);
        assertThat(data.get("pendingCount").asInt()).isZero();
        assertThat(data.get("nextShift").isNull()).isTrue();

        // a long-vacation date: the window is that date's
        assertThat(status(postAs(me, "/api/me/work/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-16\",\"endDate\":\"2027-01-05\"}"))).isEqualTo(201);
        JsonNode vacation = tree(getAs(me, SUMMARY)).get("data");
        assertThat(vacation.at("/current/rule").asText()).isEqualTo("VACATION_DAY");
        assertThat(vacation.at("/current/from").asText()).isEqualTo("2026-12-16");
    }

    @Test
    void anotherMembersShiftsAreNotCounted() throws Exception {
        long me = member();
        long other = member();
        place(me, "Lawson");
        long theirs = place(other, "B's Lawson");
        shift(other, theirs, "2026-12-15T18:00", "2026-12-15T22:00");
        shift(other, theirs, "2026-12-17T18:00", "2026-12-17T22:00");
        JsonNode data = tree(getAs(me, SUMMARY)).get("data");
        assertThat(data.get("pendingCount").asInt()).isZero();
        assertThat(data.get("nextShift").isNull()).isTrue();
        assertThat(data.at("/current/forecastMinutes").asInt()).isZero();
    }

    @Test
    void guestsStaffAndTheSwitch() throws Exception {
        long me = member();
        assertThat(mvc.perform(get(SUMMARY)).andReturn().getResponse().getStatus()).isEqualTo(401);
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            ResultActions staff = getAs(user(role, "ACTIVE"), role, SUMMARY);
            assertThat(status(staff)).as(role).isEqualTo(403);
            assertThat(tree(staff).get("message").asText()).isEqualTo("Bạn không có quyền thực hiện thao tác này.");
        }
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions off = getAs(me, SUMMARY);
            assertThat(status(off)).isEqualTo(404);
            assertThat(tree(off).get("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
    }
}
