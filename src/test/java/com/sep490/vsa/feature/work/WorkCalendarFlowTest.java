package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.WorkCalendarRepository.CalendarShift;
import com.sep490.vsa.feature.work.calc.IcsEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8, D-25): the download (range, no note, another member's shifts
 * never in it, module off) and the removed private link (user decision 22/12/2026: nothing makes, reads or lists one).
 * <p>
 * Assertions on the iCalendar text unfold the lines first (RFC 5545 §3.1). They need the real {@code IcsWriter}: with
 * the stub of the baseline they fail, the others pass.
 */
class WorkCalendarFlowTest extends WorkTestSupport {

    private static final String NOTE = "Ghi chú riêng: mã tủ đồ 4821";

    @Autowired
    private WorkCalendarController controller;

    // ---------------------------------------------------------------- download

    @Test
    void downloadHeaders() throws Exception {
        long me = member();
        ResultActions result = getAs(me, "/api/me/work/calendar.ics");
        MockHttpServletResponse response = result.andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo("text/calendar;charset=UTF-8");
        assertThat(response.getHeader("Content-Disposition")).isEqualTo("attachment; filename=\"so-lam-them.ics\"");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store, private");
    }

    @Test
    void downloadHoldsTheShiftsButNeverTheNote() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        long planned = shift(me, placeId, "2026-12-18T10:00", "2026-12-18T15:00", 30, false);
        jdbc.update("UPDATE work_shifts SET note = ? WHERE id = ?", NOTE, planned);
        long done = insertShift(me, placeId, LocalDateTime.of(2026, 12, 15, 9, 0),
                LocalDateTime.of(2026, 12, 15, 13, 0), "COMPLETED");
        long pending = insertShift(me, placeId, LocalDateTime.of(2026, 12, 14, 18, 0),
                LocalDateTime.of(2026, 12, 14, 22, 0), "PLANNED");
        long cancelled = insertShift(me, placeId, LocalDateTime.of(2026, 12, 17, 10, 0),
                LocalDateTime.of(2026, 12, 17, 12, 0), "CANCELLED");

        String ics = unfold(body(getAs(me, "/api/me/work/calendar.ics")));

        assertThat(ics).startsWith("BEGIN:VCALENDAR\r\n").contains("X-WR-CALNAME:Sổ làm thêm\r\n");
        assertThat(ics).contains("UID:work-shift-" + planned + "@senpaioi\r\n",
                "UID:work-shift-" + done + "@senpaioi\r\n", "UID:work-shift-" + pending + "@senpaioi\r\n");
        assertThat(ics).doesNotContain("work-shift-" + cancelled + "@");
        assertThat(ics).contains("SUMMARY:Làm thêm · Lawson Ueno\r\n");
        assertThat(ics).contains("DESCRIPTION:Nghỉ 30 phút\\nTừ Sổ làm thêm\\, Senpai ơi\r\n");
        assertThat(ics).contains("DESCRIPTION:Nghỉ 0 phút\\nĐã làm\\nTừ Sổ làm thêm\\, Senpai ơi\r\n");
        assertThat(ics).contains("DESCRIPTION:Nghỉ 0 phút\\nChờ xác nhận\\nTừ Sổ làm thêm\\, Senpai ơi\r\n");
        // 10:00–15:00 Japan = 01:00–06:00 UTC
        assertThat(ics).contains("DTSTART:20261218T010000Z\r\n", "DTEND:20261218T060000Z\r\n");
        assertThat(ics).doesNotContain(NOTE).doesNotContain("4821").doesNotContain("yên").doesNotContain("¥");
    }

    @Test
    void downloadRange() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        long inside = insertShift(me, placeId, LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");
        long outside = insertShift(me, placeId, LocalDateTime.of(2026, 12, 19, 10, 0),
                LocalDateTime.of(2026, 12, 19, 12, 0), "PLANNED");

        String ics = unfold(body(getAs(me, "/api/me/work/calendar.ics?from=2026-12-18&to=2026-12-18")));
        assertThat(ics).contains("UID:work-shift-" + inside + "@senpaioi");
        assertThat(ics).doesNotContain("work-shift-" + outside + "@");

        assertThat(status(getAs(me, "/api/me/work/calendar.ics?from=2026-12-20&to=2026-12-18"))).isEqualTo(400);
        assertThat(status(getAs(me, "/api/me/work/calendar.ics?from=2025-01-01&to=2026-12-31"))).isEqualTo(400);
        assertThat(status(getAs(me, "/api/me/work/calendar.ics?from=18-12-2026"))).isEqualTo(400);
    }

    /** What every event holds, read before IcsWriter writes it (passes with the stub too). */
    @Test
    void eventsOfShifts() {
        Instant now = Instant.parse("2026-12-16T03:00:00Z");
        Instant updated = Instant.parse("2026-12-10T08:30:45Z");
        List<IcsEvent> events = WorkCalendarService.events(List.of(
                new CalendarShift(7, "Lawson, Ueno; 2F", "PLANNED", Instant.parse("2026-12-18T01:00:00Z"),
                        Instant.parse("2026-12-18T06:00:00Z"), 30, Instant.parse("2026-12-18T06:00:00Z"), updated),
                new CalendarShift(8, "Lawson", "PLANNED", Instant.parse("2026-12-14T09:00:00Z"),
                        Instant.parse("2026-12-14T13:00:00Z"), 0, Instant.parse("2026-12-14T13:00:00Z"), updated),
                new CalendarShift(9, "Lawson", "COMPLETED", Instant.parse("2026-12-15T00:00:00Z"),
                        Instant.parse("2026-12-15T04:00:00Z"), 15, Instant.parse("2026-12-15T05:00:00Z"), updated)),
                now);

        assertThat(events).hasSize(3);
        IcsEvent first = events.get(0);
        assertThat(first.uid()).isEqualTo("work-shift-7@senpaioi");
        assertThat(first.summary()).isEqualTo("Làm thêm · Lawson, Ueno; 2F");
        assertThat(first.description()).isEqualTo("Nghỉ 30 phút\nTừ Sổ làm thêm, Senpai ơi");
        assertThat(first.start()).isEqualTo(Instant.parse("2026-12-18T01:00:00Z"));
        assertThat(first.end()).isEqualTo(Instant.parse("2026-12-18T06:00:00Z"));
        assertThat(first.cancelled()).isFalse();
        assertThat(first.sequence()).isEqualTo(updated.getEpochSecond() / 60);
        assertThat(events.get(1).description()).isEqualTo("Nghỉ 0 phút\nChờ xác nhận\nTừ Sổ làm thêm, Senpai ơi");
        assertThat(events.get(2).description()).isEqualTo("Nghỉ 15 phút\nĐã làm\nTừ Sổ làm thêm, Senpai ơi");
    }

    @Test
    void aDownloadHoldsOnlyTheMembersOwnShifts() throws Exception {
        long me = member();
        long other = member();
        long mine = insertShift(me, place(me, "Lawson Ueno"), LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");
        long theirs = insertShift(other, place(other, "7-Eleven Bí mật"), LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");

        String ics = unfold(body(getAs(me, "/api/me/work/calendar.ics")));
        assertThat(ics).contains("work-shift-" + mine + "@");
        assertThat(ics).doesNotContain("work-shift-" + theirs + "@").doesNotContain("Bí mật");
    }

    @Test
    void guestsStaffAndTheModuleSwitch() throws Exception {
        assertThat(mvc.perform(get("/api/me/work/calendar.ics")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        long moderator = user("MODERATOR", "ACTIVE");
        assertThat(status(getAs(moderator, "MODERATOR", "/api/me/work/calendar.ics"))).isEqualTo(403);
        long me = member();
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            assertThat(status(getAs(me, "/api/me/work/calendar.ics"))).isEqualTo(404);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
        assertThat(status(getAs(me, "/api/me/work/calendar.ics"))).isEqualTo(200);
    }

    // ---------------------------------------------------------------- the private link (removed)

    /** A link made before the removal: its hash is still in the row, and it opens nothing any more. */
    @Test
    void aLinkMadeBeforeOpensNothing() throws Exception {
        long me = member();
        insertShift(me, place(me, "Lawson Ueno"), LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");
        String token = "OldCalendarLinkOldCalendarLinkOldCalendarLi";
        jdbc.update("INSERT INTO work_member_settings (user_id, alerts_enabled, calendar_token_hash, calendar_created_at)"
                + " VALUES (?, TRUE, SHA2(?, 256), NOW())", me, token);

        MockHttpServletResponse guest = mvc.perform(get("/api/work-calendar/" + token + ".ics")).andReturn()
                .getResponse();
        assertThat(guest.getStatus()).isEqualTo(404);
        assertThat(guest.getContentAsString()).doesNotContain("VCALENDAR").doesNotContain("Lawson");
        ResultActions owner = getAs(me, "/api/work-calendar/" + token + ".ics");
        assertThat(status(owner)).isEqualTo(404);
        assertThat(body(owner)).doesNotContain("VCALENDAR").doesNotContain("Lawson");
    }

    @Test
    void noLinkCanBeMadeOrRevoked() throws Exception {
        long me = member();
        assertThat(status(postAs(me, "/api/me/work/calendar-feed", null))).isEqualTo(404);
        assertThat(status(deleteAs(me, "/api/me/work/calendar-feed"))).isEqualTo(404);
        assertThat(count("work_member_settings", me)).isZero();
    }

    // ---------------------------------------------------------------- helpers

    /** RFC 5545 unfolding: a CRLF followed by one space or tab continues the line. */
    private static String unfold(String ics) {
        return ics.replace("\r\n ", "").replace("\r\n\t", "");
    }
}
