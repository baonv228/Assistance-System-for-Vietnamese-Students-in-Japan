package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Night break minutes on shifts (contract §6.2, BR-W10, D-18): stored, counted, estimated when not said, validated on
 * create, edit, confirm and check, copied by "Chép tuần trước", part of "unchanged".
 */
class Qa2NightBreakFlowTest extends Qa2Support {

    private static final String TOO_BIG = "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút của"
            + " ca trong khung đêm.";

    private static final LocalDateTime EVENING = LocalDateTime.of(2026, 12, 21, 18, 0);
    private static final LocalDateTime TWO_AM = LocalDateTime.of(2026, 12, 22, 2, 0);

    private Map<String, Object> body(long place, LocalDateTime start, LocalDateTime end, int brk, Object night) {
        Map<String, Object> body = obj("workPlaceId", place, "start", at(start), "end", at(end), "breakMinutes", brk);
        if (night != NONE) {
            body.put("nightBreakMinutes", night);
        }
        return body;
    }

    /** Marker: leave the field out of the body. */
    private static final Object NONE = new Object();

    @Test
    void aDeclaredNightBreakIsStoredAndCounted() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        JsonNode shift = ok(postAs(me, BASE + "/shifts", js(body(p, EVENING, TWO_AM, 60, 30))), 201).path("shift");
        assertThat(shift.path("plannedNightBreakMinutes").asInt()).as(shift.toString()).isEqualTo(30);
        assertThat(shift.path("actualNightBreakMinutes").isNull()).isTrue();
        assertThat(shift.path("nightBreakMinutes").asInt()).isEqualTo(30);
        assertThat(shift.path("nightMinutes").asInt()).isEqualTo(240 - 30);
        assertThat(shift.path("nightEstimated").asBoolean(true)).isFalse();
        assertThat(shift.has("templateId")).isTrue();
        assertThat(shift.path("templateId").isNull()).isTrue();
        long id = shift.path("id").asLong();
        assertThat(jdbc.queryForObject("SELECT planned_night_break_minutes FROM work_shifts WHERE id = ?",
                Integer.class, id)).isEqualTo(30);
        JsonNode listed = ok(getAs(me, BASE + "/shifts?from=2026-12-21&to=2026-12-22"), 200).at("/shifts/0");
        assertThat(listed.path("nightMinutes").asInt()).isEqualTo(210);
        assertThat(listed.path("plannedNightBreakMinutes").asInt()).isEqualTo(30);
    }

    /** Not said: the break goes outside 22:00–5:00 as far as it fits (D-18), and the figure is an estimate. */
    @Test
    void anUndeclaredNightBreakIsPutOutsideTheNightAsFarAsItFits() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        Object[][] cases = {
                // start, end, break, expected night minutes, estimated
                {EVENING, TWO_AM, 60, 240, true},
                {LocalDateTime.of(2026, 12, 23, 22, 0), LocalDateTime.of(2026, 12, 24, 5, 0), 60, 360, true},
                {LocalDateTime.of(2026, 12, 25, 21, 0), LocalDateTime.of(2026, 12, 26, 5, 0), 90, 390, true},
                {LocalDateTime.of(2026, 12, 27, 18, 0), LocalDateTime.of(2026, 12, 28, 2, 0), 0, 240, false},
                {LocalDateTime.of(2026, 12, 29, 9, 0), LocalDateTime.of(2026, 12, 29, 17, 0), 60, 0, false},
        };
        for (Object[] c : cases) {
            JsonNode shift = ok(postAs(me, BASE + "/shifts", js(body(p, (LocalDateTime) c[0], (LocalDateTime) c[1],
                    (int) c[2], NONE))), 201).path("shift");
            assertThat(shift.path("plannedNightBreakMinutes").isNull()).as(shift.toString()).isTrue();
            assertThat(shift.path("nightMinutes").asInt()).as(shift.toString()).isEqualTo((int) c[3]);
            assertThat(shift.path("nightEstimated").asBoolean()).as(shift.toString()).isEqualTo((boolean) c[4]);
        }
    }

    @Test
    void aNightBreakLongerThanTheBreakOrTheNightPartIsRefusedEverywhere() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        LocalDateTime six = LocalDateTime.of(2026, 12, 21, 18, 0);
        LocalDateTime eleven = LocalDateTime.of(2026, 12, 21, 23, 0);
        Object[][] bad = {
                {EVENING, TWO_AM, 30, 31},       // more than the break
                {six, eleven, 90, 70},           // 18:00–23:00 has only 60 night minutes
                {EVENING, TWO_AM, 60, -1},
                {EVENING, TWO_AM, 60, 1.5},
                {EVENING, TWO_AM, 60, "đêm"},
                {LocalDateTime.of(2026, 12, 21, 9, 0), LocalDateTime.of(2026, 12, 21, 17, 0), 60, 1},  // no night part
        };
        for (Object[] c : bad) {
            String request = js(body(p, (LocalDateTime) c[0], (LocalDateTime) c[1], (int) c[2], c[3]));
            JsonNode fields = fields(postAs(me, BASE + "/shifts", request));
            assertThat(fields.has("nightBreakMinutes")).as(request + " → " + fields).isTrue();
            if (c[3] instanceof Integer n && n >= 0) {
                assertThat(fields.path("nightBreakMinutes").asText()).isEqualTo(TOO_BIG);
            }
            assertThat(fields(postAs(me, BASE + "/shifts/check", request)).has("nightBreakMinutes"))
                    .as("check " + request).isTrue();
        }
        assertThat(count("work_shifts", me)).isZero();
        // the edges are fine: night break = break, night break = night part
        ok(postAs(me, BASE + "/shifts", js(body(p, six, eleven, 90, 60))), 201);
        ok(postAs(me, BASE + "/shifts", js(body(p, EVENING.plusDays(2), TWO_AM.plusDays(2), 60, 60))), 201);
        ok(postAs(me, BASE + "/shifts/check", js(body(p, EVENING.plusDays(4), TWO_AM.plusDays(4), 60, 0))), 200);

        long id = ok(postAs(me, BASE + "/shifts", js(body(p, EVENING.plusDays(6), TWO_AM.plusDays(6), 60, 10))), 201)
                .at("/shift/id").asLong();
        assertThat(fields(putAs(me, BASE + "/shifts/" + id,
                js(body(p, EVENING.plusDays(6), TWO_AM.plusDays(6), 60, 61)))).path("nightBreakMinutes").asText())
                .isEqualTo(TOO_BIG);
    }

    @Test
    void confirmKeepsThePlannedNightBreakUnlessGivenAnother() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        LocalDateTime start = LocalDateTime.of(2026, 12, 13, 18, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 14, 2, 0);
        long a = ok(postAs(me, BASE + "/shifts", js(body(p, start, end, 60, 30))), 201).at("/shift/id").asLong();
        long b = ok(postAs(me, BASE + "/shifts", js(body(p, start.plusDays(1), end.plusDays(1), 60, 30))), 201)
                .at("/shift/id").asLong();
        JsonNode same = ok(postAs(me, BASE + "/shifts/" + a + "/confirm", "{}"), 200).path("shift");
        assertThat(same.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(same.path("actualNightBreakMinutes").asInt()).as(same.toString()).isEqualTo(30);
        assertThat(same.path("nightMinutes").asInt()).isEqualTo(210);

        assertThat(fields(postAs(me, BASE + "/shifts/" + b + "/confirm", "{\"nightBreakMinutes\":61}"))
                .path("nightBreakMinutes").asText()).isEqualTo(TOO_BIG);
        JsonNode zero = ok(postAs(me, BASE + "/shifts/" + b + "/confirm", "{\"nightBreakMinutes\":0}"), 200)
                .path("shift");
        assertThat(zero.path("actualNightBreakMinutes").asInt()).as(zero.toString()).isZero();
        assertThat(zero.path("nightMinutes").asInt()).isEqualTo(240);
        assertThat(zero.path("nightEstimated").asBoolean(true)).isFalse();
    }

    @Test
    void theNightBreakIsPartOfUnchanged() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        long id = ok(postAs(me, BASE + "/shifts", js(body(p, EVENING, TWO_AM, 60, 30))), 201).at("/shift/id").asLong();
        ResultActions same = putAs(me, BASE + "/shifts/" + id, js(body(p, EVENING, TWO_AM, 60, 30)));
        assertThat(ok(same, 200).path("changed").asBoolean(true)).isFalse();
        JsonNode other = ok(putAs(me, BASE + "/shifts/" + id, js(body(p, EVENING, TWO_AM, 60, 45))), 200);
        assertThat(other.path("changed").asBoolean()).isTrue();
        assertThat(other.at("/shift/plannedNightBreakMinutes").asInt()).isEqualTo(45);
        JsonNode cleared = ok(putAs(me, BASE + "/shifts/" + id, js(body(p, EVENING, TWO_AM, 60, NONE))), 200);
        assertThat(cleared.path("changed").asBoolean()).as("missing = null on update").isTrue();
        assertThat(cleared.at("/shift/plannedNightBreakMinutes").isNull()).isTrue();
        assertThat(cleared.at("/shift/nightEstimated").asBoolean()).isTrue();
    }

    @Test
    void copyWeekCopiesTheNightBreak() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        long source = ok(postAs(me, BASE + "/shifts", js(body(p, LocalDateTime.of(2026, 12, 17, 18, 0),
                LocalDateTime.of(2026, 12, 18, 2, 0), 60, 45))), 201).at("/shift/id").asLong();
        String token = ok(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}"),
                200).path("previewToken").asText();
        JsonNode applied = ok(postAs(me, BASE + "/shifts/copy-week", js(obj("weekStart", "2026-12-21",
                "mode", "APPLY", "sourceShiftIds", new long[]{source}, "previewToken", token))), 200);
        assertThat(applied.path("created").asInt()).isEqualTo(1);
        JsonNode copy = applied.at("/shifts/0");
        assertThat(copy.path("plannedStart").asText()).isEqualTo("2026-12-24T18:00");
        assertThat(copy.path("plannedNightBreakMinutes").asInt()).as(copy.toString()).isEqualTo(45);
        assertThat(copy.path("nightMinutes").asInt()).isEqualTo(195);
    }
}
