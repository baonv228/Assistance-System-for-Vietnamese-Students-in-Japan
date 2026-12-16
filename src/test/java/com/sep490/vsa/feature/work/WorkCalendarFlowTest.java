package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkCalendarRepository.CalendarShift;
import com.sep490.vsa.feature.work.calc.IcsEvent;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * "Lịch cá nhân" of "Sổ làm thêm" (Phase 3, contract §8, D-25): the download, the private link (made, replaced,
 * revoked, its token stored only as a hash) and the public feed (token form, revoked, locked or staff account, module
 * off, 30 a minute, headers, range, no note, another member's shifts never in it).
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
    void addressesOfTheLink() {
        String token = "A".repeat(43);
        assertThat(WorkCalendarService.feedUrl(Optional.of("https://senpaioi.com"), "http://10.0.0.5:8080", token))
                .isEqualTo("https://senpaioi.com/api/work-calendar/" + token + ".ics");
        assertThat(WorkCalendarService.feedUrl(Optional.empty(), "http://localhost:8080/", token))
                .isEqualTo("http://localhost:8080/api/work-calendar/" + token + ".ics");
        assertThat(WorkCalendarService.webcal("https://senpaioi.com/api/work-calendar/x.ics"))
                .isEqualTo("webcal://senpaioi.com/api/work-calendar/x.ics");
        assertThat(WorkCalendarService.webcal("http://localhost/x.ics")).isEqualTo("webcal://localhost/x.ics");
    }

    // ---------------------------------------------------------------- the private link

    @Test
    void aLinkIsMadeShownOnceAndStoredAsAHash() throws Exception {
        long me = member();
        ResultActions result = postAs(me, "/api/me/work/calendar-feed", null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        JsonNode data = tree(result).path("data");
        String url = data.path("url").asText();
        assertThat(url).matches("http://localhost(:\\d+)?/api/work-calendar/[A-Za-z0-9_-]{43}\\.ics");
        assertThat(data.path("webcalUrl").asText()).isEqualTo(url.replaceFirst("^http://", "webcal://"));
        assertThat(data.path("createdAt").asText()).isEqualTo("2026-12-16T12:00");

        String token = token(url);
        String stored = jdbc.queryForObject("SELECT calendar_token_hash FROM work_member_settings WHERE user_id = ?",
                String.class, me);
        assertThat(stored).isEqualTo(WorkWarnings.sha256(token)).isNotEqualTo(token).hasSize(64);
    }

    @Test
    void theFeedAnswersWithPrivateHeadersAndNotesTheUse() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        long planned = shift(me, placeId, "2026-12-18T10:00", "2026-12-18T15:00", 30, false);
        jdbc.update("UPDATE work_shifts SET note = ? WHERE id = ?", NOTE, planned);
        String path = feedPath(me);

        MockHttpServletResponse response = feed(path);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo("text/calendar;charset=UTF-8");
        assertPrivate(response);
        assertThat(usedAt(me)).isEqualTo(clock.instant());

        // within the hour: not written again
        clock.advance(Duration.ofMinutes(10));
        assertThat(feed(path).getStatus()).isEqualTo(200);
        assertThat(usedAt(me)).isEqualTo(clock.instant().minus(Duration.ofMinutes(10)));
        // an hour later: written again, and shown in the settings
        clock.advance(Duration.ofMinutes(51));
        assertThat(feed(path).getStatus()).isEqualTo(200);
        assertThat(usedAt(me)).isEqualTo(clock.instant());
        assertThat(tree(getAs(me, "/api/me/work/settings")).at("/data/calendar/lastUsedAt").asText())
                .isEqualTo("2026-12-16T13:01");

        String ics = unfold(feed(path).getContentAsString(StandardCharsets.UTF_8));
        assertThat(ics).contains("UID:work-shift-" + planned + "@senpaioi").doesNotContain(NOTE);
    }

    @Test
    void aNewLinkReplacesTheOldOneAndRevokingEndsIt() throws Exception {
        long me = member();
        String first = feedPath(me);
        assertThat(feed(first).getStatus()).isEqualTo(200);

        String second = feedPath(me);
        assertThat(second).isNotEqualTo(first);
        assertGone(feed(first));
        assertThat(feed(second).getStatus()).isEqualTo(200);

        ResultActions off = deleteAs(me, "/api/me/work/calendar-feed");
        assertThat(status(off)).isEqualTo(200);
        assertThat(tree(off).at("/data/enabled").asBoolean()).isFalse();
        assertGone(feed(second));
        assertThat(jdbc.queryForObject("SELECT calendar_token_hash FROM work_member_settings WHERE user_id = ?",
                String.class, me)).isNull();
        // revoking without a link is fine
        assertThat(status(deleteAs(me, "/api/me/work/calendar-feed"))).isEqualTo(200);
    }

    @Test
    void malformedOrUnknownLinksAnswer404() throws Exception {
        for (String file : new String[]{"abc.ics", "A".repeat(42) + ".ics", "A".repeat(44) + ".ics", "A".repeat(43),
                "A".repeat(43) + ".ICS", "A".repeat(43) + ".txt", "B".repeat(43) + ".ics"}) {
            assertGone(feed("/api/work-calendar/" + file));
        }
    }

    @Test
    void lockedDeletedOrStaffAccountsLoseTheFeed() throws Exception {
        for (String change : new String[]{"status = 'LOCKED'", "status = 'DELETED'", "role = 'MODERATOR'"}) {
            long me = member();
            String path = feedPath(me);
            assertThat(feed(path).getStatus()).isEqualTo(200);
            jdbc.update("UPDATE users SET " + change + " WHERE id = ?", me);
            assertGone(feed(path));
            jdbc.update("UPDATE users SET status = 'ACTIVE', role = 'USER' WHERE id = ?", me);
            assertThat(feed(path).getStatus()).as("back to an active Member").isEqualTo(200);
        }
    }

    @Test
    void theModuleSwitchClosesEveryCalendar() throws Exception {
        long me = member();
        String path = feedPath(me);
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            assertGone(feed(path));
            assertThat(status(getAs(me, "/api/me/work/calendar.ics"))).isEqualTo(404);
            assertThat(status(postAs(me, "/api/me/work/calendar-feed", null))).isEqualTo(404);
            assertThat(status(deleteAs(me, "/api/me/work/calendar-feed"))).isEqualTo(404);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
        assertThat(feed(path).getStatus()).isEqualTo(200);
    }

    @Test
    void thirtyRequestsAMinutePerLink() throws Exception {
        long me = member();
        setJapanTime(TODAY, LocalTime.of(12, 30));
        String path = feedPath(me);
        for (int i = 0; i < WorkCalendarService.FEED_PER_MINUTE; i++) {
            assertThat(feed(path).getStatus()).as("request %d", i + 1).isEqualTo(200);
        }
        MockHttpServletResponse busy = feed(path);
        assertThat(busy.getStatus()).isEqualTo(429);
        assertThat(busy.getHeader("Retry-After")).isEqualTo("60");
        assertThat(busy.getContentType()).isEqualTo("text/plain;charset=UTF-8");
        assertPrivate(busy);
        // another link is not slowed down by this one
        long other = member();
        assertThat(feed(feedPath(other)).getStatus()).isEqualTo(200);
        // the next minute
        clock.advance(Duration.ofMinutes(1));
        assertThat(feed(path).getStatus()).isEqualTo(200);
    }

    @Test
    void theFeedShowsSixtyDaysBackAndOneHundredEightyAhead() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        long tooOld = insertShift(me, placeId, TODAY.minusDays(61).atTime(10, 0), TODAY.minusDays(61).atTime(12, 0),
                "COMPLETED");
        long oldest = insertShift(me, placeId, TODAY.minusDays(60).atTime(10, 0), TODAY.minusDays(60).atTime(12, 0),
                "COMPLETED");
        long latest = insertShift(me, placeId, TODAY.plusDays(180).atTime(10, 0), TODAY.plusDays(180).atTime(12, 0),
                "PLANNED");
        long tooLate = insertShift(me, placeId, TODAY.plusDays(181).atTime(10, 0), TODAY.plusDays(181).atTime(12, 0),
                "PLANNED");

        String ics = unfold(feed(feedPath(me)).getContentAsString(StandardCharsets.UTF_8));
        assertThat(ics).contains("UID:work-shift-" + oldest + "@senpaioi", "UID:work-shift-" + latest + "@senpaioi");
        assertThat(ics).doesNotContain("work-shift-" + tooOld + "@").doesNotContain("work-shift-" + tooLate + "@");
    }

    @Test
    void aLinkShowsOnlyItsOwnersShifts() throws Exception {
        long me = member();
        long other = member();
        long mine = insertShift(me, place(me, "Lawson Ueno"), LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");
        long theirs = insertShift(other, place(other, "7-Eleven Bí mật"), LocalDateTime.of(2026, 12, 18, 10, 0),
                LocalDateTime.of(2026, 12, 18, 12, 0), "PLANNED");

        String ics = unfold(feed(feedPath(me)).getContentAsString(StandardCharsets.UTF_8));
        assertThat(ics).contains("work-shift-" + mine + "@");
        assertThat(ics).doesNotContain("work-shift-" + theirs + "@").doesNotContain("Bí mật");
        String download = unfold(body(getAs(me, "/api/me/work/calendar.ics")));
        assertThat(download).doesNotContain("work-shift-" + theirs + "@");
    }

    @Test
    void guestsAndStaffCannotMakeALink() throws Exception {
        assertThat(mvc.perform(get("/api/me/work/calendar.ics")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        long moderator = user("MODERATOR", "ACTIVE");
        assertThat(status(postAs(moderator, "MODERATOR", "/api/me/work/calendar-feed", null))).isEqualTo(403);
        assertThat(status(getAs(moderator, "MODERATOR", "/api/me/work/calendar.ics"))).isEqualTo(403);
        assertThat(count("work_member_settings", moderator)).isZero();
    }

    // ---------------------------------------------------------------- helpers

    /** A new link of the member; the path of its address. */
    private String feedPath(long userId) throws Exception {
        ResultActions result = postAs(userId, "/api/me/work/calendar-feed", null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        String url = tree(result).at("/data/url").asText();
        return url.substring(url.indexOf("/api/work-calendar/"));
    }

    private static String token(String url) {
        String file = url.substring(url.lastIndexOf('/') + 1);
        return file.substring(0, file.length() - ".ics".length());
    }

    /** The public feed, without a session or cookie (a calendar application). */
    private MockHttpServletResponse feed(String path) throws Exception {
        return mvc.perform(get(path)).andReturn().getResponse();
    }

    private static void assertPrivate(MockHttpServletResponse response) {
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store, private");
        assertThat(response.getHeader("X-Robots-Tag")).isEqualTo("noindex, nofollow");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    }

    private static void assertGone(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentType()).isEqualTo("text/plain;charset=UTF-8");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(WorkCalendarService.LINK_GONE);
        assertPrivate(response);
    }

    private Instant usedAt(long userId) {
        Timestamp used = jdbc.queryForObject("SELECT calendar_used_at FROM work_member_settings WHERE user_id = ?",
                Timestamp.class, userId);
        return used == null ? null : used.toInstant();
    }

    /** RFC 5545 unfolding: a CRLF followed by one space or tab continues the line. */
    private static String unfold(String ics) {
        return ics.replace("\r\n ", "").replace("\r\n\t", "");
    }
}
