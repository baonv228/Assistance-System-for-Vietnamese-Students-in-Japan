package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The break minutes inside 22:00–5:00 (contract §6.2, BR-W10, D-18) on every way a shift is written: create, edit,
 * confirm, "Kiểm tra nhận thêm ca" and "Chép tuần trước"; the new Shift JSON fields; the check against the break and the
 * shift's night minutes.
 */
class WorkNightBreakFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String SHIFTS = BASE + "/shifts";
    private static final String TOO_LONG = "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút"
            + " của ca trong khung đêm.";

    private static String night(long placeId, String start, String end, int breakMinutes, String nightBreak,
                                boolean completed) {
        return """
                {"workPlaceId":%d,"start":"%s","end":"%s","breakMinutes":%d%s,"completed":%s}""".formatted(placeId,
                start, end, breakMinutes, nightBreak == null ? "" : ",\"nightBreakMinutes\":" + nightBreak, completed);
    }

    private JsonNode created(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return tree(result).at("/data/shift");
    }

    @Test
    void theShiftJsonSaysHowManyMinutesAreAtNight() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // 18:00–02:00 with an hour of break: 240 minutes of the shift lie in 22:00–5:00
        JsonNode declared = created(postAs(me, SHIFTS,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "60", false)));
        assertThat(declared.get("plannedNightBreakMinutes").asInt()).isEqualTo(60);
        assertThat(declared.get("actualNightBreakMinutes").isNull()).isTrue();
        assertThat(declared.get("nightBreakMinutes").asInt()).isEqualTo(60);
        assertThat(declared.get("nightMinutes").asInt()).isEqualTo(180);
        assertThat(declared.get("nightEstimated").asBoolean()).isFalse();
        assertThat(declared.get("templateId").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT planned_night_break_minutes FROM work_shifts WHERE id = ?",
                Integer.class, declared.get("id").asLong())).isEqualTo(60);

        JsonNode unsaid = created(postAs(me, SHIFTS,
                night(lawson, "2026-12-21T18:00", "2026-12-22T02:00", 60, null, false)));
        assertThat(unsaid.get("plannedNightBreakMinutes").isNull()).isTrue();
        assertThat(unsaid.get("nightBreakMinutes").isNull()).isTrue();
        assertThat(unsaid.get("nightMinutes").asInt()).isEqualTo(240);
        assertThat(unsaid.get("nightEstimated").asBoolean()).isTrue();

        JsonNode none = created(postAs(me, SHIFTS,
                night(lawson, "2026-12-22T18:00", "2026-12-23T02:00", 60, "0", false)));
        assertThat(none.get("nightBreakMinutes").asInt()).isZero();
        assertThat(none.get("nightMinutes").asInt()).isEqualTo(240);
        assertThat(none.get("nightEstimated").asBoolean()).isFalse();

        // a worked shift keeps it as its actual night break too
        JsonNode worked = created(postAs(me, SHIFTS,
                night(lawson, "2026-12-14T18:00", "2026-12-15T02:00", 60, "30", true)));
        assertThat(worked.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(worked.get("plannedNightBreakMinutes").asInt()).isEqualTo(30);
        assertThat(worked.get("actualNightBreakMinutes").asInt()).isEqualTo(30);
        assertThat(worked.get("nightMinutes").asInt()).isEqualTo(210);

        // a day shift has no night minutes
        JsonNode day = created(postAs(me, SHIFTS,
                night(lawson, "2026-12-24T10:00", "2026-12-24T14:00", 30, null, false)));
        assertThat(day.get("nightMinutes").asInt()).isZero();
        assertThat(day.get("nightEstimated").asBoolean()).isFalse();
    }

    @Test
    void theNightBreakFitsTheBreakAndTheNightMinutes() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions aboveBreak = postAs(me, SHIFTS,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "61", false));
        assertThat(status(aboveBreak)).isEqualTo(400);
        assertThat(tree(aboveBreak).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        // 21:00–23:00: one hour at night, a break of an hour and a half
        ResultActions aboveNight = postAs(me, SHIFTS,
                night(lawson, "2026-12-18T21:00", "2026-12-18T23:00", 90, "61", false));
        assertThat(status(aboveNight)).isEqualTo(400);
        assertThat(tree(aboveNight).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        ResultActions dayShift = postAs(me, SHIFTS,
                night(lawson, "2026-12-18T10:00", "2026-12-18T14:00", 30, "10", false));
        assertThat(status(dayShift)).isEqualTo(400);
        assertThat(tree(dayShift).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        ResultActions negative = postAs(me, SHIFTS,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "-1", false));
        assertThat(status(negative)).isEqualTo(400);
        assertThat(tree(negative).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        ResultActions word = postAs(me, SHIFTS,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "\"x\"", false));
        assertThat(status(word)).isEqualTo(400);
        assertThat(tree(word).at("/data/nightBreakMinutes").asText()).isEqualTo("Thời gian nghỉ không hợp lệ.");
        // all problems at once: a bad end and a night break
        ResultActions both = postAs(me, SHIFTS, night(lawson, "2026-12-18T18:00", "x", 60, "61", false));
        assertThat(status(both)).isEqualTo(400);
        assertThat(tree(both).at("/data/end").asText()).isNotBlank();
        assertThat(tree(both).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        assertThat(count("work_shifts", me)).isZero();
        // the edge: the whole break at night
        assertThat(status(postAs(me, SHIFTS,
                night(lawson, "2026-12-18T21:00", "2026-12-18T23:30", 60, "60", false)))).isEqualTo(201);
    }

    @Test
    void editingConfirmingAndCheckingCarryIt() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long id = created(postAs(me, SHIFTS, night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "60", false)))
                .get("id").asLong();
        ResultActions same = putAs(me, SHIFTS + "/" + id,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "60", false));
        assertThat(status(same)).as(body(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        ResultActions changed = putAs(me, SHIFTS + "/" + id,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "30", false));
        assertThat(status(changed)).as(body(changed)).isEqualTo(200);
        assertThat(tree(changed).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(changed).at("/data/shift/nightBreakMinutes").asInt()).isEqualTo(30);
        // missing on an edit = not said
        ResultActions dropped = putAs(me, SHIFTS + "/" + id,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, null, false));
        assertThat(tree(dropped).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(dropped).at("/data/shift/plannedNightBreakMinutes").isNull()).isTrue();
        ResultActions refused = putAs(me, SHIFTS + "/" + id,
                night(lawson, "2026-12-18T18:00", "2026-12-19T02:00", 60, "90", false));
        assertThat(status(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);

        // confirming: the planned value unless the body says otherwise
        long past = created(postAs(me, SHIFTS, night(lawson, "2026-12-14T18:00", "2026-12-15T02:00", 60, "45", false)))
                .get("id").asLong();
        ResultActions confirmed = postAs(me, SHIFTS + "/" + past + "/confirm", null);
        assertThat(status(confirmed)).as(body(confirmed)).isEqualTo(200);
        assertThat(tree(confirmed).at("/data/shift/actualNightBreakMinutes").asInt()).isEqualTo(45);
        assertThat(tree(confirmed).at("/data/shift/nightMinutes").asInt()).isEqualTo(195);
        long other = created(postAs(me, SHIFTS, night(lawson, "2026-12-15T18:00", "2026-12-16T02:00", 60, "45", false)))
                .get("id").asLong();
        ResultActions told = postAs(me, SHIFTS + "/" + other + "/confirm", """
                {"start":"2026-12-15T18:00","end":"2026-12-16T02:00","breakMinutes":60,"nightBreakMinutes":0}""");
        assertThat(status(told)).as(body(told)).isEqualTo(200);
        assertThat(tree(told).at("/data/shift/actualNightBreakMinutes").asInt()).isZero();
        assertThat(tree(told).at("/data/shift/plannedNightBreakMinutes").asInt()).isEqualTo(45);
        assertThat(jdbc.queryForObject("SELECT actual_night_break_minutes FROM work_shifts WHERE id = ?",
                Integer.class, other)).isZero();

        ResultActions check = postAs(me, SHIFTS + "/check", """
                {"workPlaceId":%d,"start":"2026-12-25T18:00","end":"2026-12-26T02:00","breakMinutes":30,
                 "nightBreakMinutes":31}""".formatted(lawson));
        assertThat(status(check)).isEqualTo(400);
        assertThat(tree(check).at("/data/nightBreakMinutes").asText()).isEqualTo(TOO_LONG);
        ResultActions fine = postAs(me, SHIFTS + "/check", """
                {"workPlaceId":%d,"start":"2026-12-25T18:00","end":"2026-12-26T02:00","breakMinutes":30,
                 "nightBreakMinutes":30}""".formatted(lawson));
        assertThat(status(fine)).as(body(fine)).isEqualTo(200);
    }

    @Test
    void copyingAWeekCopiesIt() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        created(postAs(me, SHIFTS, night(lawson, "2026-12-17T18:00", "2026-12-18T02:00", 60, "45", false)));
        JsonNode preview = tree(postAs(me, SHIFTS + "/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}"))
                .get("data");
        assertThat(preview.at("/items/0/nightBreakMinutes").asInt()).isEqualTo(45);
        long source = preview.at("/items/0/sourceShiftId").asLong();
        ResultActions applied = postAs(me, SHIFTS + "/copy-week", """
                {"weekStart":"2026-12-21","mode":"APPLY","sourceShiftIds":[%d],"previewToken":"%s"}"""
                .formatted(source, preview.get("previewToken").asText()));
        assertThat(status(applied)).as(body(applied)).isEqualTo(200);
        assertThat(tree(applied).at("/data/shifts/0/plannedNightBreakMinutes").asInt()).isEqualTo(45);
        assertThat(jdbc.queryForObject("""
                SELECT planned_night_break_minutes FROM work_shifts
                WHERE user_id = ? AND copied_from_id = ?""", Integer.class, me, source)).isEqualTo(45);
    }
}
