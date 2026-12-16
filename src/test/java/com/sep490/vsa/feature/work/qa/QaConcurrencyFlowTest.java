package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Races (QA): two sessions of one member, copy-week against a create, a place deleted while a shift is added, two
 * overlapping vacations, account deletion against writes. Whatever the order, no overlap, no orphan, no 500.
 */
class QaConcurrencyFlowTest extends QaSupport {

    private int send(Callable<ResultActions> call) {
        try {
            return status(call.call());
        } catch (Exception e) {
            return 500;
        }
    }

    @Test
    void overlappingCreatesFromTwoSessionsSaveOne() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long a = place(me, "Lawson");
            long b = place(me, "FamilyMart");
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                long placeId = i % 2 == 0 ? a : b;
                LocalDateTime start = LocalDateTime.of(2026, 12, 22, 22, 0).plusMinutes(i * 10L);
                String body = shiftBody(placeId, start, start.plusHours(8), 0, false, null, null);
                calls.add(() -> send(() -> postAs(me, BASE + "/shifts", body)));
            }
            List<Integer> statuses = together(calls);
            assertThat(statuses).as("round " + round).doesNotContain(500);
            assertThat(statuses.stream().filter(s -> s == 201).count()).as(statuses.toString()).isEqualTo(1);
            assertThat(overlappingPairs(me)).isZero();
        }
    }

    @Test
    void copyWeekApplyRacingACreateInTheTargetWeekLeavesNoOverlap() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long place = place(me, "Lawson");
            long source = saveShiftId(me, place, LocalDateTime.of(2026, 12, 15, 8, 0),
                    LocalDateTime.of(2026, 12, 15, 16, 0), 30);
            JsonNode preview = tree(postAs(me, BASE + "/shifts/copy-week",
                    "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}")).get("data");
            String apply = "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\",\"sourceShiftIds\":[" + source
                    + "],\"previewToken\":\"" + preview.get("previewToken").asText() + "\"}";
            String create = shiftBody(place, LocalDateTime.of(2026, 12, 22, 12, 0), LocalDateTime.of(2026, 12, 22, 18, 0),
                    0, false, null, null);
            List<Integer> statuses = together(List.of(
                    () -> send(() -> postAs(me, BASE + "/shifts/copy-week", apply)),
                    () -> send(() -> postAs(me, BASE + "/shifts", create))));
            assertThat(statuses).as("round " + round).doesNotContain(500);
            assertThat(overlappingPairs(me)).as("round %d %s", round, statuses).isZero();
            assertThat(statuses.stream().filter(s -> s == 200 || s == 201).count()).as(statuses.toString())
                    .isEqualTo(1);
        }
    }

    @Test
    void aPlaceDeletedWhileShiftsAreAddedLeavesNoShiftWithoutItsPlace() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long doomed = place(me, "Sắp xóa");
            saveShift(me, doomed, LocalDateTime.of(2026, 12, 15, 8, 0), LocalDateTime.of(2026, 12, 15, 9, 0), 0);
            List<Callable<Integer>> calls = new ArrayList<>();
            calls.add(() -> send(() -> deleteAs(me, BASE + "/places/" + doomed + "?confirm=true")));
            for (int i = 0; i < 4; i++) {
                LocalDateTime start = LocalDateTime.of(2026, 12, 22 + i, 8, 0);
                String body = shiftBody(doomed, start, start.plusHours(2), 0, false, null, null);
                calls.add(() -> send(() -> postAs(me, BASE + "/shifts", body)));
            }
            List<Integer> statuses = together(calls);
            assertThat(statuses).as("round " + round).doesNotContain(500);
            assertThat(statuses.get(0)).isEqualTo(200);
            assertThat(count("work_places", me)).isZero();
            assertThat(count("work_shifts", me)).as(statuses.toString()).isZero();
        }
    }

    @Test
    void twoOverlappingVacationsSentTogetherSaveOne() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            List<Integer> statuses = together(List.of(
                    () -> send(() -> postAs(me, BASE + "/vacations",
                            "{\"name\":\"Hè\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-20\"}")),
                    () -> send(() -> postAs(me, BASE + "/vacations",
                            "{\"name\":\"Xuân\",\"startDate\":\"2027-02-20\",\"endDate\":\"2027-03-10\"}")),
                    () -> send(() -> postAs(me, BASE + "/vacations",
                            "{\"name\":\"Giữa\",\"startDate\":\"2027-02-15\",\"endDate\":\"2027-02-22\"}"))));
            assertThat(statuses).as("round " + round).doesNotContain(500);
            assertThat(statuses.stream().filter(s -> s == 201).count()).as(statuses.toString()).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM work_vacations a JOIN work_vacations b
                      ON a.user_id = b.user_id AND a.id < b.id AND a.start_date <= b.end_date AND a.end_date >= b.start_date
                    WHERE a.user_id = ?""", Integer.class, me)).isZero();
        }
    }

    @Test
    void writesRacingAccountDeletionLeaveNoWorkRow() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long place = place(me, "Lawson");
            vacation(me, "Nghỉ", LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 5));
            MockHttpSession session = session(me, "USER");
            List<Callable<Integer>> calls = new ArrayList<>();
            calls.add(() -> send(() -> mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .delete("/api/me").session(session)
                    .cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))));
            for (int i = 0; i < 3; i++) {
                LocalDateTime start = LocalDateTime.of(2026, 12, 22 + i, 8, 0);
                String body = shiftBody(place, start, start.plusHours(2), 0, false, null, null);
                calls.add(() -> send(() -> postAs(me, BASE + "/shifts", body)));
            }
            calls.add(() -> send(() -> postAs(me, BASE + "/places", "{\"name\":\"Mới\",\"category\":\"KONBINI\"}")));
            calls.add(() -> send(() -> postAs(me, BASE + "/vacations",
                    "{\"name\":\"Hè\",\"startDate\":\"2027-03-01\",\"endDate\":\"2027-03-05\"}")));
            List<Integer> statuses = together(calls);
            assertThat(statuses).as("round " + round).doesNotContain(500);
            assertThat(statuses.get(0)).isEqualTo(200);
            assertThat(count("work_shifts", me)).as(statuses.toString()).isZero();
            assertThat(count("work_places", me)).as(statuses.toString()).isZero();
            assertThat(count("work_vacations", me)).as(statuses.toString()).isZero();
        }
    }
}
