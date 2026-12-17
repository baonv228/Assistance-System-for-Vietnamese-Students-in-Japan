package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Only the owner reads or changes the book (BR-W15/BR-W16): guests 401, staff 403 MSG18, another member's ids
 * answer like missing ones, the database refuses a shift at another member's place, and the page is for Members.
 */
class WorkSecurityFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";

    @Autowired
    private WorkController controller;

    @Test
    void guestsSignInFirstAndStaffAreRefused() throws Exception {
        assertThat(mvc.perform(get(BASE + "/overview")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post(BASE + "/places").cookie(new Cookie("XSRF-TOKEN", CSRF))
                .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);

        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long staff = user(role, "ACTIVE");
            for (String url : List.of("/overview", "/places", "/shifts", "/vacations", "/statistics", "/export",
                    "/rules")) {
                ResultActions read = getAs(staff, role, BASE + url);
                assertThat(status(read)).as(role + url).isEqualTo(403);
                assertThat(tree(read).get("message").asText()).as(role + url).isEqualTo(MSG18);
            }
            ResultActions write = postAs(staff, role, BASE + "/places", "{\"name\":\"Staff\"}");
            assertThat(status(write)).isEqualTo(403);
            assertThat(tree(write).get("message").asText()).isEqualTo(MSG18);
            assertThat(count("work_places", staff)).isZero();
        }
    }

    @Test
    void anotherMembersIdsAnswerLikeMissingOnes() throws Exception {
        long a = member();
        long b = member();
        long bPlace = place(b, "B's Lawson");
        long bShift = shift(b, bPlace, "2026-12-18T18:00", "2026-12-18T22:00");
        long bDone = shift(b, bPlace, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        long bVacation = tree(postAs(b, BASE + "/vacations",
                "{\"name\":\"B\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-05\"}")).at("/data/vacation/id").asLong();
        long aPlace = place(a, "A's Lawson");
        String shiftBody = shiftJson(aPlace, "2026-12-18T18:00", "2026-12-18T22:00", 0, false, null);

        expectNotFound(putAs(a, BASE + "/places/" + bPlace, "{\"name\":\"x\"}"), "Không tìm thấy nơi làm này.");
        expectNotFound(putAs(a, BASE + "/places/" + bPlace + "/archived", "{\"archived\":true}"),
                "Không tìm thấy nơi làm này.");
        expectNotFound(deleteAs(a, BASE + "/places/" + bPlace + "?confirm=true"), "Không tìm thấy nơi làm này.");
        expectNotFound(putAs(a, BASE + "/shifts/" + bShift, shiftBody), "Không tìm thấy ca làm này.");
        expectNotFound(deleteAs(a, BASE + "/shifts/" + bShift), "Không tìm thấy ca làm này.");
        expectNotFound(postAs(a, BASE + "/shifts/" + bShift + "/confirm", null), "Không tìm thấy ca làm này.");
        expectNotFound(postAs(a, BASE + "/shifts/" + bShift + "/cancel", null), "Không tìm thấy ca làm này.");
        expectNotFound(putAs(a, BASE + "/shifts/" + bDone, shiftBody), "Không tìm thấy ca làm này.");
        expectNotFound(putAs(a, BASE + "/vacations/" + bVacation,
                "{\"name\":\"x\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-02\"}"), "Không tìm thấy kỳ nghỉ này.");
        expectNotFound(deleteAs(a, BASE + "/vacations/" + bVacation), "Không tìm thấy kỳ nghỉ này.");

        // B's place in A's requests
        expectNotFound(postAs(a, BASE + "/shifts", shiftJson(bPlace, "2026-12-19T18:00", "2026-12-19T22:00", 0,
                false, null)), "Không tìm thấy nơi làm này.");
        expectNotFound(postAs(a, BASE + "/shifts/check", shiftJson(bPlace, "2026-12-19T18:00", "2026-12-19T22:00", 0,
                false, null)), "Không tìm thấy nơi làm này.");
        expectNotFound(postAs(a, BASE + "/shifts/check", "{\"workPlaceId\":" + aPlace
                + ",\"start\":\"2026-12-19T18:00\",\"end\":\"2026-12-19T22:00\",\"shiftId\":" + bShift + "}"),
                "Không tìm thấy ca làm này.");
        long aShift = shift(a, aPlace, "2026-12-19T09:00", "2026-12-19T10:00");
        expectNotFound(putAs(a, BASE + "/shifts/" + aShift, shiftJson(bPlace, "2026-12-19T09:00", "2026-12-19T10:00",
                0, false, null)), "Không tìm thấy nơi làm này.");

        // B's shifts are not A's last week: A's preview has nothing, and B's ids cannot be copied
        shift(b, bPlace, "2026-12-08T18:00", "2026-12-08T22:00", 0, true);
        JsonNode preview = tree(postAs(a, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}")).get("data");
        assertThat(preview.get("items")).isEmpty();
        ResultActions copy = postAs(a, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-14\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[" + bDone + "],\"previewToken\":\"" + preview.get("previewToken").asText() + "\"}");
        assertThat(status(copy)).isEqualTo(409);

        // A sees only A's rows; B's rows are untouched
        assertThat(tree(getAs(a, BASE + "/places")).at("/data/places")).hasSize(1);
        assertThat(tree(getAs(a, BASE + "/vacations")).at("/data/vacations")).isEmpty();
        assertThat(tree(getAs(a, BASE + "/shifts?from=2026-12-14&to=2026-12-20")).at("/data/shifts")).hasSize(1);
        assertThat(count("work_shifts", b)).isEqualTo(3);
        assertThat(count("work_places", b)).isEqualTo(1);
        assertThat(count("work_vacations", b)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM work_places WHERE id = ?", String.class, bPlace))
                .isEqualTo("B's Lawson");
        assertThat(jdbc.queryForObject("SELECT status FROM work_shifts WHERE id = ?", String.class, bShift))
                .isEqualTo("PLANNED");
    }

    private void expectNotFound(ResultActions result, String message) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(404);
        assertThat(tree(result).get("message").asText()).isEqualTo(message);
        assertThat(tree(result).get("data").isNull()).isTrue();
    }

    @Test
    void theDatabaseRefusesAShiftOfOneMemberAtAnothersPlace() throws Exception {
        long a = member();
        long b = member();
        long bPlace = place(b, "B's Lawson");
        assertThatThrownBy(() -> insertShift(a, bPlace, LocalDateTime.of(2026, 12, 18, 18, 0),
                LocalDateTime.of(2026, 12, 18, 22, 0), "PLANNED"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("work_shifts", a)).isZero();
    }

    @Test
    void aUserIdInTheBodyIsIgnored() throws Exception {
        long a = member();
        long b = member();
        ResultActions created = postAs(a, BASE + "/places", "{\"name\":\"Lawson\",\"userId\":" + b + "}");
        assertThat(status(created)).isEqualTo(201);
        assertThat(count("work_places", a)).isEqualTo(1);
        assertThat(count("work_places", b)).isZero();
    }

    @Test
    void aLockedMemberIsSignedOut() throws Exception {
        long locked = user("USER", "LOCKED");
        assertThat(status(getAs(locked, BASE + "/overview"))).isEqualTo(401);
        assertThat(status(postAs(locked, BASE + "/places", "{\"name\":\"Lawson\"}"))).isEqualTo(401);
        assertThat(count("work_places", locked)).isZero();
    }

    @Test
    void thePageIsForMembers() throws Exception {
        assertThat(mvc.perform(get("/work")).andReturn().getResponse().getRedirectedUrl())
                .isEqualTo("/login?next=%2Fwork");
        long member = member();
        assertThat(status(getAs(member, "/work"))).isEqualTo(200);
        long admin = user("ADMIN", "ACTIVE");
        assertThat(getAs(admin, "ADMIN", "/work").andReturn().getResponse().getRedirectedUrl()).isEqualTo("/admin");
        long moderator = user("MODERATOR", "ACTIVE");
        assertThat(getAs(moderator, "MODERATOR", "/work").andReturn().getResponse().getRedirectedUrl())
                .isEqualTo("/moderator");
    }

    @Test
    void theFeatureFlagTurnsEveryEndpointOff() throws Exception {
        long me = member();
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            for (String url : List.of("/overview", "/places", "/rules", "/export")) {
                ResultActions off = getAs(me, BASE + url);
                assertThat(status(off)).as(url).isEqualTo(404);
                assertThat(tree(off).get("message").asText()).isEqualTo("Sổ làm thêm đang tạm tắt.");
            }
            assertThat(status(postAs(me, BASE + "/places", "{\"name\":\"Lawson\"}"))).isEqualTo(404);
            assertThat(count("work_places", me)).isZero();
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
        assertThat(status(getAs(me, BASE + "/overview"))).isEqualTo(200);
    }
}
