package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Shifts (FR-02, FR-03, FR-09; BR-W02, BR-W08, BR-W09, BR-W18). Today is Wednesday 2026-12-16 12:00 in Japan. */
class WorkShiftFlowTest extends WorkTestSupport {

    private static final String SHIFTS = "/api/me/work/shifts";

    @Test
    void aPlannedShiftIsAnsweredWithTheContractFields() throws Exception {
        long me = member();
        long place = place(me, "Lawson Nippori");
        ResultActions created = postAs(me, SHIFTS, """
                {"workPlaceId":%d,"start":"2026-12-18T18:00","end":"2026-12-18T22:00","breakMinutes":15,
                 "note":"  Ca tối  "}""".formatted(place));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode shift = tree(created).at("/data/shift");
        assertThat(shift.get("id").asLong()).isPositive();
        assertThat(shift.get("workPlaceId").asLong()).isEqualTo(place);
        assertThat(shift.get("placeName").asText()).isEqualTo("Lawson Nippori");
        assertThat(shift.get("colorIndex").asInt()).isEqualTo(1);
        assertThat(shift.get("prohibited").asBoolean()).isFalse();
        assertThat(shift.get("status").asText()).isEqualTo("PLANNED");
        assertThat(shift.get("state").asText()).isEqualTo("PLANNED");
        assertThat(shift.get("plannedStart").asText()).isEqualTo("2026-12-18T18:00");
        assertThat(shift.get("plannedEnd").asText()).isEqualTo("2026-12-18T22:00");
        assertThat(shift.get("plannedBreakMinutes").asInt()).isEqualTo(15);
        assertThat(shift.get("actualStart").isNull()).isTrue();
        assertThat(shift.get("actualEnd").isNull()).isTrue();
        assertThat(shift.get("actualBreakMinutes").isNull()).isTrue();
        assertThat(shift.get("start").asText()).isEqualTo("2026-12-18T18:00");
        assertThat(shift.get("end").asText()).isEqualTo("2026-12-18T22:00");
        assertThat(shift.get("breakMinutes").asInt()).isEqualTo(15);
        assertThat(shift.get("minutes").asInt()).isEqualTo(225);
        assertThat(shift.get("crossesMidnight").asBoolean()).isFalse();
        assertThat(shift.get("note").asText()).isEqualTo("Ca tối");
        assertThat(shift.get("copiedFromId").isNull()).isTrue();
        assertThat(tree(created).at("/data/warnings").isArray()).isTrue();

        // Stored in UTC: 18:00 Japan = 09:00 UTC
        assertThat(jdbc.queryForObject("SELECT DATE_FORMAT(planned_start_at, '%H:%i') FROM work_shifts WHERE id = ?",
                String.class, shift.get("id").asLong())).isEqualTo("09:00");

        // A blank note is stored as nothing; a shift across midnight
        ResultActions night = postAs(me, SHIFTS, """
                {"workPlaceId":%d,"start":"2026-12-19T22:00","end":"2026-12-20T05:00","note":"   "}"""
                .formatted(place));
        JsonNode nightShift = tree(night).at("/data/shift");
        assertThat(nightShift.get("note").isNull()).isTrue();
        assertThat(nightShift.get("crossesMidnight").asBoolean()).isTrue();
        assertThat(nightShift.get("minutes").asInt()).isEqualTo(420);
        assertThat(nightShift.get("breakMinutes").asInt()).isZero();
    }

    @Test
    void aWorkedShiftIsSavedAsCompletedOnlyOnceItHasEnded() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        ResultActions done = postAs(me, SHIFTS, shiftJson(place, "2026-12-15T18:00", "2026-12-15T22:00", 0, true,
                null));
        assertThat(status(done)).as(body(done)).isEqualTo(201);
        JsonNode shift = tree(done).at("/data/shift");
        assertThat(shift.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(shift.get("state").asText()).isEqualTo("COMPLETED");
        assertThat(shift.get("actualStart").asText()).isEqualTo("2026-12-15T18:00");
        assertThat(shift.get("actualEnd").asText()).isEqualTo("2026-12-15T22:00");
        assertThat(shift.get("actualBreakMinutes").asInt()).isZero();

        // Ends 5 minutes from now: allowed; 6 minutes: not yet
        assertThat(status(postAs(me, SHIFTS, shiftJson(place, "2026-12-16T10:00", "2026-12-16T12:05", 0, true,
                null)))).isEqualTo(201);
        ResultActions early = postAs(me, SHIFTS, shiftJson(place, "2026-12-16T12:06", "2026-12-16T13:00", 0, true,
                null));
        assertThat(status(early)).isEqualTo(400);
        assertThat(tree(early).at("/data/end").asText()).isEqualTo("Ca chưa kết thúc thì chưa thể ghi là đã làm.");
    }

    @Test
    void everyProblemOfAShiftIsAnsweredAtOnce() throws Exception {
        long me = member();
        place(me, "Lawson");
        ResultActions refused = postAs(me, SHIFTS, """
                {"start":"abc","breakMinutes":-1,"note":"%s"}""".formatted("x".repeat(201)));
        assertThat(status(refused)).isEqualTo(400);
        JsonNode answer = tree(refused);
        assertThat(answer.get("message").asText()).isEqualTo("Thông tin chưa hợp lệ.");
        assertThat(answer.at("/data/workPlaceId").asText()).isEqualTo("Hãy chọn nơi làm.");
        assertThat(answer.at("/data/start").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(answer.at("/data/end").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(answer.at("/data/breakMinutes").isMissingNode()).isFalse();
        assertThat(answer.at("/data/note").asText()).isEqualTo("Ghi chú tối đa 200 ký tự.");
        assertThat(count("work_shifts", me)).isZero();

        // Impossible dates and seconds are not a time
        long place = place(me, "FamilyMart");
        assertThat(tree(postAs(me, SHIFTS, shiftJson(place, "2026-02-30T10:00", "2026-02-30T12:00", 0, false,
                null))).at("/data/start").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(tree(postAs(me, SHIFTS, shiftJson(place, "2026-12-18T10:00:00", "2026-12-18T12:00", 0, false,
                null))).at("/data/start").asText()).isEqualTo("Giờ không hợp lệ.");
    }

    @Test
    void theLengthAndTheBreakOfAShiftAreChecked() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        ResultActions backwards = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T18:00", "2026-12-18T17:00", 0,
                false, null));
        assertThat(tree(backwards).at("/data/end").asText()).isEqualTo("Giờ ra phải sau giờ vào.");
        ResultActions same = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T18:00", "2026-12-18T18:00", 0,
                false, null));
        assertThat(tree(same).at("/data/end").asText()).isEqualTo("Giờ ra phải sau giờ vào.");
        ResultActions tooLong = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T08:00", "2026-12-19T08:01", 0,
                false, null));
        assertThat(tree(tooLong).at("/data/end").asText()).isEqualTo("Một ca dài tối đa 24 giờ.");
        ResultActions breakTooLong = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T18:00", "2026-12-18T19:00", 60,
                false, null));
        assertThat(tree(breakTooLong).at("/data/breakMinutes").asText()).isEqualTo("Thời gian nghỉ phải ngắn hơn ca.");
        assertThat(count("work_shifts", me)).isZero();

        ResultActions fullDay = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T08:00", "2026-12-19T08:00", 59,
                false, null));
        // 23 h 1 min in one week: under the 24-hour reminder (work_warn_minutes 1440) and the 28-hour limit, so saved
        // without asking; the labour notes of the day and of the short break remain
        assertThat(status(fullDay)).as(body(fullDay)).isEqualTo(201);
        JsonNode saved = tree(fullDay).at("/data");
        List<String> codes = new ArrayList<>();
        saved.at("/warnings").forEach(w -> codes.add(w.at("/code").asText()));
        assertThat(codes).containsExactlyInAnyOrder("LABOR_DAY_INFO", "LABOR_BREAK_INFO");
        // The engine saw the new shift as the simulated shift 0; the answer names the saved one
        for (JsonNode w : saved.at("/warnings")) {
            if ("LABOR_BREAK_INFO".equals(w.at("/code").asText())) {
                assertThat(w.at("/shiftId").asLong()).isEqualTo(saved.at("/shift/id").asLong());
            }
        }
    }

    @Test
    void sixShiftsADayAndCancelledOnesDoNotCount() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long first = 0;
        for (int i = 0; i < 6; i++) {
            long id = shift(me, place, "2026-12-18T%02d:00".formatted(8 + i * 2), "2026-12-18T%02d:00"
                    .formatted(9 + i * 2));
            if (i == 0) {
                first = id;
            }
        }
        ResultActions seventh = postAs(me, SHIFTS, shiftJson(place, "2026-12-18T21:00", "2026-12-18T21:30", 0,
                false, null));
        assertThat(status(seventh)).isEqualTo(400);
        assertThat(tree(seventh).get("message").asText()).isEqualTo("Một ngày có tối đa 6 ca.");
        assertThat(tree(seventh).at("/data/start").asText()).isEqualTo("Một ngày có tối đa 6 ca.");

        assertThat(status(postAs(me, SHIFTS + "/" + first + "/cancel", null))).isEqualTo(200);
        assertThat(status(postAs(me, SHIFTS, shiftJson(place, "2026-12-18T21:00", "2026-12-18T21:30", 0, false,
                null)))).isEqualTo(201);
    }

    @Test
    void aShiftStartsBetweenThreeYearsAgoAndOneYearAhead() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        String window = "Ngày của ca phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.";
        ResultActions tooLate = postAs(me, SHIFTS, shiftJson(place, "2027-12-17T10:00", "2027-12-17T12:00", 0, false,
                null));
        assertThat(status(tooLate)).isEqualTo(400);
        assertThat(tree(tooLate).get("message").asText()).isEqualTo(window);
        assertThat(tree(tooLate).at("/data/start").asText()).isEqualTo(window);
        ResultActions tooEarly = postAs(me, SHIFTS, shiftJson(place, "2023-12-15T10:00", "2023-12-15T12:00", 0, true,
                null));
        assertThat(tree(tooEarly).at("/data/start").asText()).isEqualTo(window);
        assertThat(status(postAs(me, SHIFTS, shiftJson(place, "2027-12-16T10:00", "2027-12-16T12:00", 0, false,
                null)))).isEqualTo(201);
        assertThat(status(postAs(me, SHIFTS, shiftJson(place, "2023-12-16T10:00", "2023-12-16T12:00", 0, true,
                null)))).isEqualTo(201);
    }

    @Test
    void overlappingShiftsAreRefusedAdjacentOnesAreNot() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        long evening = shift(me, lawson, "2026-12-18T18:00", "2026-12-18T22:00");

        ResultActions overlap = postAs(me, SHIFTS, shiftJson(family, "2026-12-18T21:00", "2026-12-18T23:00", 0,
                false, null));
        assertThat(status(overlap)).isEqualTo(409);
        assertThat(tree(overlap).get("message").asText())
                .isEqualTo("Ca này trùng giờ với ca ở Lawson 18/12 18:00–22:00.");
        assertThat(tree(overlap).at("/data/code").asText()).isEqualTo("WMSG-04");
        assertThat(tree(overlap).at("/data/conflictShiftId").asLong()).isEqualTo(evening);

        // [start, end) half open: one ending at 22:00 and one starting at 22:00 do not overlap
        long late = shift(me, family, "2026-12-18T22:00", "2026-12-18T23:00");
        // Editing a shift does not meet its own old version
        assertThat(status(putAs(me, SHIFTS + "/" + evening, shiftJson(lawson, "2026-12-18T17:30", "2026-12-18T21:30",
                0, false, null)))).isEqualTo(200);
        // ...but meets the others
        ResultActions moved = putAs(me, SHIFTS + "/" + evening, shiftJson(lawson, "2026-12-18T18:00",
                "2026-12-18T22:30", 0, false, null));
        assertThat(status(moved)).isEqualTo(409);
        assertThat(tree(moved).at("/data/conflictShiftId").asLong()).isEqualTo(late);

        // A cancelled shift blocks nothing
        assertThat(status(postAs(me, SHIFTS + "/" + late + "/cancel", null))).isEqualTo(200);
        assertThat(status(postAs(me, SHIFTS, shiftJson(family, "2026-12-18T22:00", "2026-12-18T23:30", 0, false,
                null)))).isEqualTo(201);

        // Across midnight
        long night = shift(me, lawson, "2026-12-19T22:00", "2026-12-20T02:00");
        ResultActions early = postAs(me, SHIFTS, shiftJson(family, "2026-12-20T01:00", "2026-12-20T03:00", 0, false,
                null));
        assertThat(status(early)).isEqualTo(409);
        assertThat(tree(early).at("/data/conflictShiftId").asLong()).isEqualTo(night);
        assertThat(status(postAs(me, SHIFTS, shiftJson(family, "2026-12-20T02:00", "2026-12-20T03:00", 0, false,
                null)))).isEqualTo(201);
    }

    @Test
    void aPlannedShiftThatEndedWaitsForConfirmation() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long morning = shift(me, place, "2026-12-16T08:00", "2026-12-16T11:00");
        long evening = shift(me, place, "2026-12-16T18:00", "2026-12-16T22:00");
        JsonNode list = tree(getAs(me, SHIFTS + "?from=2026-12-16&to=2026-12-16")).at("/data/shifts");
        assertThat(list).hasSize(2);
        assertThat(list.at("/0/id").asLong()).isEqualTo(morning);
        assertThat(list.at("/0/status").asText()).isEqualTo("PLANNED");
        assertThat(list.at("/0/state").asText()).isEqualTo("PENDING_CONFIRMATION");
        assertThat(list.at("/1/state").asText()).isEqualTo("PLANNED");

        setJapanTime(TODAY, LocalTime.of(22, 0));
        JsonNode later = tree(getAs(me, SHIFTS + "?from=2026-12-16&to=2026-12-16")).at("/data/shifts");
        assertThat(later.at("/1/id").asLong()).isEqualTo(evening);
        assertThat(later.at("/1/state").asText()).isEqualTo("PENDING_CONFIRMATION");
    }

    @Test
    void confirmingKeepsTheScheduleUnlessTheMemberChangesIt() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long asPlanned = shift(me, place, "2026-12-15T18:00", "2026-12-15T22:00", 15, false);
        ResultActions confirmed = postAs(me, SHIFTS + "/" + asPlanned + "/confirm", null);
        assertThat(status(confirmed)).as(body(confirmed)).isEqualTo(200);
        JsonNode shift = tree(confirmed).at("/data/shift");
        assertThat(shift.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(shift.get("actualStart").asText()).isEqualTo("2026-12-15T18:00");
        assertThat(shift.get("actualEnd").asText()).isEqualTo("2026-12-15T22:00");
        assertThat(shift.get("actualBreakMinutes").asInt()).isEqualTo(15);
        assertThat(jdbc.queryForObject("SELECT confirmed_at IS NOT NULL FROM work_shifts WHERE id = ?",
                Boolean.class, asPlanned)).isTrue();

        long changed = shift(me, place, "2026-12-14T18:00", "2026-12-14T22:00");
        ResultActions other = postAs(me, SHIFTS + "/" + changed + "/confirm",
                "{\"end\":\"2026-12-14T22:30\",\"breakMinutes\":10,\"note\":\"Ở lại thêm\"}");
        JsonNode otherShift = tree(other).at("/data/shift");
        assertThat(otherShift.get("plannedEnd").asText()).isEqualTo("2026-12-14T22:00");
        assertThat(otherShift.get("actualStart").asText()).isEqualTo("2026-12-14T18:00");
        assertThat(otherShift.get("actualEnd").asText()).isEqualTo("2026-12-14T22:30");
        assertThat(otherShift.get("end").asText()).isEqualTo("2026-12-14T22:30");
        assertThat(otherShift.get("minutes").asInt()).isEqualTo(260);
        assertThat(otherShift.get("note").asText()).isEqualTo("Ở lại thêm");

        ResultActions again = postAs(me, SHIFTS + "/" + changed + "/confirm", null);
        assertThat(status(again)).isEqualTo(409);
        assertThat(tree(again).get("message").asText())
                .isEqualTo("Ca này không thể xác nhận ở trạng thái hiện tại.");
        assertThat(tree(again).at("/data/code").asText()).isEqualTo("WMSG-06");

        long future = shift(me, place, "2026-12-18T18:00", "2026-12-18T22:00");
        ResultActions notYet = postAs(me, SHIFTS + "/" + future + "/confirm", null);
        assertThat(status(notYet)).isEqualTo(400);
        assertThat(tree(notYet).at("/data/end").asText()).isEqualTo("Ca chưa kết thúc thì chưa thể ghi là đã làm.");
    }

    @Test
    void onlyAPlannedShiftIsCancelledAndACancelledOneIsNotEdited() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long planned = shift(me, place, "2026-12-18T18:00", "2026-12-18T22:00");
        ResultActions cancelled = postAs(me, SHIFTS + "/" + planned + "/cancel", null);
        assertThat(status(cancelled)).isEqualTo(200);
        assertThat(tree(cancelled).at("/data/shift/status").asText()).isEqualTo("CANCELLED");
        assertThat(tree(cancelled).at("/data/shift/state").asText()).isEqualTo("CANCELLED");

        ResultActions edit = putAs(me, SHIFTS + "/" + planned, shiftJson(place, "2026-12-18T18:00",
                "2026-12-18T21:00", 0, false, null));
        assertThat(status(edit)).isEqualTo(409);
        assertThat(tree(edit).get("message").asText()).isEqualTo("Ca này không thể sửa ở trạng thái hiện tại.");
        assertThat(status(postAs(me, SHIFTS + "/" + planned + "/cancel", null))).isEqualTo(409);

        long done = shift(me, place, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        ResultActions cancelDone = postAs(me, SHIFTS + "/" + done + "/cancel", null);
        assertThat(status(cancelDone)).isEqualTo(409);
        assertThat(tree(cancelDone).get("message").asText()).isEqualTo("Ca này không thể hủy ở trạng thái hiện tại.");
        assertThat(tree(cancelDone).at("/data/code").asText()).isEqualTo("WMSG-06");
    }

    @Test
    void editingAWorkedShiftChangesItsWorkedTimesAndAnUnchangedEditWritesNothing() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long done = shift(me, place, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        ResultActions edited = putAs(me, SHIFTS + "/" + done, shiftJson(place, "2026-12-15T18:30",
                "2026-12-15T22:00", 0, false, null));
        assertThat(status(edited)).isEqualTo(200);
        JsonNode shift = tree(edited).at("/data/shift");
        assertThat(tree(edited).at("/data/changed").asBoolean()).isTrue();
        assertThat(shift.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(shift.get("plannedStart").asText()).isEqualTo("2026-12-15T18:00");
        assertThat(shift.get("actualStart").asText()).isEqualTo("2026-12-15T18:30");
        assertThat(shift.get("start").asText()).isEqualTo("2026-12-15T18:30");

        Object updatedAt = jdbc.queryForObject("SELECT updated_at FROM work_shifts WHERE id = ?", Object.class, done);
        clock.advance(Duration.ofMinutes(3));
        ResultActions same = putAs(me, SHIFTS + "/" + done, shiftJson(place, "2026-12-15T18:30",
                "2026-12-15T22:00", 0, false, null));
        assertThat(status(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        assertThat(tree(same).at("/data/warnings")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT updated_at FROM work_shifts WHERE id = ?", Object.class, done))
                .isEqualTo(updatedAt);

        // A planned shift moved to another place
        long other = place(me, "FamilyMart");
        long planned = shift(me, place, "2026-12-18T18:00", "2026-12-18T22:00");
        ResultActions movedPlace = putAs(me, SHIFTS + "/" + planned, shiftJson(other, "2026-12-18T18:00",
                "2026-12-18T22:00", 0, false, null));
        assertThat(tree(movedPlace).at("/data/shift/placeName").asText()).isEqualTo("FamilyMart");
        assertThat(tree(movedPlace).at("/data/shift/plannedStart").asText()).isEqualTo("2026-12-18T18:00");
    }

    @Test
    void anyShiftIsDeletedForGood() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long done = shift(me, place, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        long planned = shift(me, place, "2026-12-18T18:00", "2026-12-18T22:00");
        long cancelled = shift(me, place, "2026-12-19T18:00", "2026-12-19T22:00");
        postAs(me, SHIFTS + "/" + cancelled + "/cancel", null);
        for (long id : new long[]{done, planned, cancelled}) {
            ResultActions deleted = deleteAs(me, SHIFTS + "/" + id);
            assertThat(status(deleted)).isEqualTo(200);
            assertThat(tree(deleted).at("/data/deleted").asBoolean()).isTrue();
        }
        assertThat(count("work_shifts", me)).isZero();
        ResultActions again = deleteAs(me, SHIFTS + "/" + done);
        assertThat(status(again)).isEqualTo(404);
        assertThat(tree(again).get("message").asText()).isEqualTo("Không tìm thấy ca làm này.");
    }

    @Test
    void theListHoldsEveryStatusOfTheRangeInStartOrder() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long sunday = shift(me, place, "2026-12-13T22:00", "2026-12-14T02:00");
        long monday = shift(me, place, "2026-12-14T18:00", "2026-12-14T22:00");
        long cancelled = shift(me, place, "2026-12-15T18:00", "2026-12-15T22:00");
        postAs(me, SHIFTS + "/" + cancelled + "/cancel", null);
        long nextMonday = shift(me, place, "2026-12-21T18:00", "2026-12-21T22:00");

        JsonNode week = tree(getAs(me, SHIFTS)).at("/data/shifts");
        assertThat(week).hasSize(3);
        assertThat(week.at("/0/id").asLong()).isEqualTo(sunday);   // overlaps Monday 00:00–02:00
        assertThat(week.at("/1/id").asLong()).isEqualTo(monday);
        assertThat(week.at("/2/state").asText()).isEqualTo("CANCELLED");
        assertThat(tree(getAs(me, SHIFTS + "?from=2026-12-21&to=2026-12-21")).at("/data/shifts/0/id").asLong())
                .isEqualTo(nextMonday);

        ResultActions tooLong = getAs(me, SHIFTS + "?from=2026-01-01&to=2026-12-31");
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 93 ngày.");
        assertThat(status(getAs(me, SHIFTS + "?from=2026-12-20&to=2026-12-14"))).isEqualTo(400);
        assertThat(status(getAs(me, SHIFTS + "?from=hôm-nay"))).isEqualTo(400);
    }
}
