package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * States of a shift and the "Vẫn lưu" question (QA): every transition the contract forbids answers 409 (never 500),
 * a worked shift cannot end in the future, a confirmation token is worth only the schedule it was given for, and
 * "Chép tuần trước" asks like a single save does.
 */
class QaStateMachineFlowTest extends QaSupport {

    private long completedShift(long me, long place) throws Exception {
        return saveShift(me, place, LocalDateTime.of(2026, 12, 14, 8, 0), LocalDateTime.of(2026, 12, 14, 12, 0), 0,
                true, null).at("/data/shift/id").asLong();
    }

    private long cancelledShift(long me, long place) throws Exception {
        long id = saveShiftId(me, place, LocalDateTime.of(2026, 12, 18, 8, 0), LocalDateTime.of(2026, 12, 18, 12, 0), 0);
        assertThat(status(postAs(me, BASE + "/shifts/" + id + "/cancel", "{}"))).isEqualTo(200);
        return id;
    }

    @Test
    void forbiddenTransitionsAnswer409AndChangeNothing() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long done = completedShift(me, place);
        long cancelled = cancelledShift(me, place);
        String move = shiftBody(place, LocalDateTime.of(2026, 12, 19, 8, 0), LocalDateTime.of(2026, 12, 19, 10, 0), 0,
                false, null, null);
        List<ResultActions> answers = List.of(
                postAs(me, BASE + "/shifts/" + done + "/confirm", "{}"),
                postAs(me, BASE + "/shifts/" + done + "/cancel", "{}"),
                postAs(me, BASE + "/shifts/" + cancelled + "/confirm", "{}"),
                postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"),
                putAs(me, BASE + "/shifts/" + cancelled, move));
        for (ResultActions answer : answers) {
            assertThat(status(answer)).as(body(answer)).isEqualTo(409);
            assertThat(tree(answer).at("/data/code").asText()).isEqualTo("WMSG-06");
            assertWording(tree(answer));
        }
        assertThat(jdbc.queryForObject("SELECT status FROM work_shifts WHERE id = ?", String.class, done))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM work_shifts WHERE id = ?", String.class, cancelled))
                .isEqualTo("CANCELLED");
        // deleting is allowed in every state
        assertThat(status(deleteAs(me, BASE + "/shifts/" + cancelled))).isEqualTo(200);
        assertThat(status(deleteAs(me, BASE + "/shifts/" + done))).isEqualTo(200);
        assertThat(status(deleteAs(me, BASE + "/shifts/" + done))).isEqualTo(404);
    }

    @Test
    void aShiftCannotBeConfirmedBeforeItEnds() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        // today 12:00; the shift 10:00–12:06 ends 6 minutes from now: refused; 12:05 is within the 5 minutes allowed
        long later = saveShiftId(me, place, LocalDateTime.of(2026, 12, 16, 10, 0),
                LocalDateTime.of(2026, 12, 16, 12, 6), 0);
        ResultActions early = postAs(me, BASE + "/shifts/" + later + "/confirm", "{}");
        assertThat(status(early)).as(body(early)).isEqualTo(400);
        assertThat(tree(early).at("/data/end").isTextual()).isTrue();
        ResultActions moved = postAs(me, BASE + "/shifts/" + later + "/confirm", "{\"end\":\"2026-12-16T12:05\"}");
        assertThat(status(moved)).as(body(moved)).isEqualTo(200);
        assertThat(tree(moved).at("/data/shift/status").asText()).isEqualTo("COMPLETED");
        // a worked shift cannot be edited into the future either
        ResultActions future = putAs(me, BASE + "/shifts/" + later, shiftBody(place,
                LocalDateTime.of(2026, 12, 16, 10, 0), LocalDateTime.of(2026, 12, 16, 14, 0), 0, false, null, null));
        assertThat(status(future)).as(body(future)).isEqualTo(400);
        // nor created as worked
        ResultActions created = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2026, 12, 16, 13, 0),
                LocalDateTime.of(2026, 12, 16, 15, 0), 0, true, null, null));
        assertThat(status(created)).as(body(created)).isEqualTo(400);
    }

    @Test
    void aConfirmationTokenIsWorthOnlyTheScheduleItWasGivenFor() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        for (int d = 21; d <= 26; d++) {
            saveShift(me, place, LocalDateTime.of(2026, 12, d, 8, 0), LocalDateTime.of(2026, 12, d, 12, 40), 0);
        }
        // 6 × 280 = 1680; one more hour on the 27th asks
        String body = shiftBody(place, LocalDateTime.of(2026, 12, 27, 8, 0), LocalDateTime.of(2026, 12, 27, 9, 0), 0,
                false, null, null);
        ResultActions asked = postAs(me, BASE + "/shifts", body);
        assertThat(status(asked)).isEqualTo(409);
        String token = tree(asked).at("/data/confirmToken").asText();
        // meanwhile the 26th gets 30 minutes longer (asks too, confirmed with its own token)
        long sixth = jdbc.queryForObject("SELECT MAX(id) FROM work_shifts WHERE user_id = ?", Long.class, me);
        String longer = shiftBody(place, LocalDateTime.of(2026, 12, 26, 8, 0), LocalDateTime.of(2026, 12, 26, 13, 10),
                0, false, null, null);
        ResultActions editAsked = putAs(me, BASE + "/shifts/" + sixth, longer);
        assertThat(status(editAsked)).as(body(editAsked)).isEqualTo(409);
        String editToken = tree(editAsked).at("/data/confirmToken").asText();
        assertThat(editToken).isNotEqualTo(token);
        assertThat(status(putAs(me, BASE + "/shifts/" + sixth, longer.replace("}",
                ",\"confirmToken\":\"" + editToken + "\"}")))).isEqualTo(200);
        // the first token no longer matches the schedule: asked again, nothing saved
        ResultActions reused = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2026, 12, 27, 8, 0),
                LocalDateTime.of(2026, 12, 27, 9, 0), 0, false, null, token));
        assertThat(status(reused)).as(body(reused)).isEqualTo(409);
        assertThat(tree(reused).at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(count("work_shifts", me)).isEqualTo(6);
        // a token of another operation (the edit) does not open this one either
        ResultActions other = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2026, 12, 27, 8, 0),
                LocalDateTime.of(2026, 12, 27, 9, 0), 0, false, null, editToken));
        assertThat(status(other)).as(body(other)).isEqualTo(409);
        assertThat(count("work_shifts", me)).isEqualTo(6);
    }

    @Test
    void checkingAShiftNeverWritesAndReportsTheOverlap() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long first = saveShiftId(me, place, LocalDateTime.of(2026, 12, 21, 22, 0),
                LocalDateTime.of(2026, 12, 22, 6, 0), 0);
        ResultActions check = postAs(me, BASE + "/shifts/check", shiftBody(place,
                LocalDateTime.of(2026, 12, 22, 5, 59), LocalDateTime.of(2026, 12, 22, 9, 0), 0, false, null, null));
        assertThat(status(check)).as(body(check)).isEqualTo(200);
        assertThat(tree(check).at("/data/blocking/0/shiftId").asLong()).isEqualTo(first);
        assertThat(count("work_shifts", me)).isEqualTo(1);
        // the same request saved is refused with WMSG-04 and the conflicting id
        ResultActions saved = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2026, 12, 22, 5, 59),
                LocalDateTime.of(2026, 12, 22, 9, 0), 0, false, null, null));
        assertThat(status(saved)).isEqualTo(409);
        assertThat(tree(saved).at("/data/conflictShiftId").asLong()).isEqualTo(first);
    }

    /**
     * BR-W07: a save that makes a 7-date window go over the limit asks first. A single save of the copied shift asks;
     * the same shift brought by "Chép tuần trước" must ask too. The copied night shift (Sun 27/12 22:00 – Mon 28/12
     * 06:00) puts 6 hours on Monday 28/12, and the window 28/12–03/01 (weekStart + 7 … weekStart + 13) already holds
     * 23 hours on Sunday 03/01: 29 hours.
     */
    @Test
    void copyWeekAsksBeforeTheCopiedNightShiftPutsTheNextWeekOverTheLimit() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        LocalDate weekStart = LocalDate.of(2026, 12, 21);
        long source = saveShiftId(me, place, LocalDateTime.of(2026, 12, 20, 22, 0),
                LocalDateTime.of(2026, 12, 21, 6, 0), 0);
        // 23 hours on Sunday 03/01 (under the 24-hour reminder on its own)
        saveShift(me, place, LocalDateTime.of(2027, 1, 3, 0, 0), LocalDateTime.of(2027, 1, 3, 23, 0), 0);

        // a single save of the copy asks
        ResultActions single = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2026, 12, 27, 22, 0),
                LocalDateTime.of(2026, 12, 28, 6, 0), 0, false, null, null));
        assertThat(status(single)).as(body(single)).isEqualTo(409);
        assertThat(tree(single).at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(tree(single).at("/data/warnings/0/to").asText()).isEqualTo("2027-01-03");
        assertThat(count("work_shifts", me)).isEqualTo(2);

        ResultActions preview = postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"" + weekStart + "\",\"mode\":\"PREVIEW\"}");
        JsonNode p = tree(preview);
        assertThat(p.at("/data/items/0/status").asText()).isEqualTo("OK");
        ResultActions apply = postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"" + weekStart
                + "\",\"mode\":\"APPLY\",\"sourceShiftIds\":[" + source + "],\"previewToken\":\""
                + p.at("/data/previewToken").asText() + "\"}");
        JsonNode applied = tree(apply);
        int shiftsAfter = count("work_shifts", me);
        JsonNode next = overview(me, LocalDate.of(2026, 12, 28));
        boolean overAfterCopy = warnings(next.get("warnings"), "TERM_WEEK").stream()
                .anyMatch(w -> w.get("severity").asText().equals("LIMIT_EXCEEDED"));
        assertThat(status(apply)).as("APPLY saved without asking (preview needsConfirmation %s; shifts now %d; "
                        + "TERM_WEEK_EXCEEDED on the page after: %s): %s",
                p.at("/data/needsConfirmation").asBoolean(), shiftsAfter, overAfterCopy, applied).isEqualTo(409);
        assertThat(p.at("/data/needsConfirmation").asBoolean())
                .as("preview says no question although the copy puts 28/12–03/01 over: " + p).isTrue();
        assertThat(applied.at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(shiftsAfter).isEqualTo(2);
    }

    @Test
    void copyApplyIsAllOrNothingAndRefusesAStaleOrForeignSelection() throws Exception {
        long me = member();
        long other = member();
        long place = place(me, "Lawson");
        long otherPlace = place(other, "Seven");
        long a = saveShiftId(me, place, LocalDateTime.of(2026, 12, 15, 8, 0), LocalDateTime.of(2026, 12, 15, 12, 0), 0);
        long b = saveShiftId(me, place, LocalDateTime.of(2026, 12, 16, 8, 0), LocalDateTime.of(2026, 12, 16, 12, 0), 0);
        long foreign = saveShiftId(other, otherPlace, LocalDateTime.of(2026, 12, 15, 8, 0),
                LocalDateTime.of(2026, 12, 15, 12, 0), 0);
        String token = tree(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}"))
                .at("/data/previewToken").asText();
        // one foreign id among good ones: nothing is copied
        ResultActions mixed = postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[" + a + "," + foreign + "," + b + "],\"previewToken\":\"" + token + "\"}");
        assertThat(status(mixed)).isEqualTo(409);
        assertThat(count("work_shifts", me)).isEqualTo(2);
        assertThat(count("work_shifts", other)).isEqualTo(1);
        // the schedule changes after the preview: the old token is refused
        saveShift(me, place, LocalDateTime.of(2026, 12, 23, 8, 0), LocalDateTime.of(2026, 12, 23, 9, 0), 0);
        ResultActions stale = postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[" + a + "],\"previewToken\":\"" + token + "\"}");
        assertThat(status(stale)).isEqualTo(409);
        assertThat(tree(stale).at("/data/code").asText()).isEqualTo("WMSG-08");
        assertThat(count("work_shifts", me)).isEqualTo(3);
        // a Tuesday as weekStart, an empty selection, no token
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-22\",\"mode\":\"PREVIEW\"}")))
                .isEqualTo(400);
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[],\"previewToken\":\"x\"}"))).isEqualTo(400);
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\","
                + "\"sourceShiftIds\":[" + a + "]}"))).isEqualTo(409);
        setJapanTime(TODAY, LocalTime.NOON);
    }
}
