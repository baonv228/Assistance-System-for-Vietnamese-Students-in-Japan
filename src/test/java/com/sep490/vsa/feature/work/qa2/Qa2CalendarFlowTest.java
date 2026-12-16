package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Lịch cá nhân" (contract §8 calendar, D-25): the .ics download, the private feed link and its public endpoint. The
 * file is checked as RFC 5545 text (CRLF, folding at 75 octets, escaping), never holding a note or a wage.
 */
class Qa2CalendarFlowTest extends Qa2Support {

    private static final String GONE = "Liên kết lịch không còn dùng được.";
    private static final Pattern FEED = Pattern.compile("/api/work-calendar/([A-Za-z0-9_-]{43})\\.ics$");

    private static String text(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static MockHttpServletResponse response(ResultActions result) {
        return result.andReturn().getResponse();
    }

    /** The raw file is well formed: CRLF only, lines ≤ 75 octets; answers the unfolded content lines. */
    private static List<String> lines(String ics) {
        assertThat(ics).isNotEmpty();
        for (int i = 0; i < ics.length(); i++) {
            if (ics.charAt(i) == '\n') {
                assertThat(i > 0 && ics.charAt(i - 1) == '\r').as("bare LF at " + i).isTrue();
            }
            if (ics.charAt(i) == '\r') {
                assertThat(i + 1 < ics.length() && ics.charAt(i + 1) == '\n').as("bare CR at " + i).isTrue();
            }
        }
        assertThat(ics).endsWith("\r\n");
        for (String physical : ics.split("\r\n")) {
            assertThat(physical.getBytes(StandardCharsets.UTF_8).length).as("octets of: " + physical)
                    .isLessThanOrEqualTo(75);
        }
        String unfolded = ics.replace("\r\n ", "").replace("\r\n\t", "");
        List<String> out = new ArrayList<>(List.of(unfolded.split("\r\n")));
        return out;
    }

    private static List<List<String>> events(List<String> lines) {
        List<List<String>> out = new ArrayList<>();
        List<String> current = null;
        for (String l : lines) {
            if (l.equals("BEGIN:VEVENT")) {
                current = new ArrayList<>();
            } else if (l.equals("END:VEVENT")) {
                out.add(current);
                current = null;
            } else if (current != null) {
                current.add(l);
            }
        }
        return out;
    }

    private static String prop(List<String> event, String name) {
        for (String l : event) {
            if (l.startsWith(name + ":")) {
                return l.substring(name.length() + 1);
            }
        }
        return null;
    }

    private static List<String> event(List<List<String>> events, long shiftId) {
        for (List<String> e : events) {
            if (("work-shift-" + shiftId + "@senpaioi").equals(prop(e, "UID"))) {
                return e;
            }
        }
        throw new AssertionError("no event for shift " + shiftId + " in " + events);
    }

    private String token(JsonNode created) {
        Matcher m = FEED.matcher(created.path("url").asText());
        assertThat(m.find()).as("feed url " + created).isTrue();
        return m.group(1);
    }

    private ResultActions publicGet(String file) throws Exception {
        return send(HttpMethod.GET, "/api/work-calendar/" + file, null, null, false);
    }

    private void assertGone(ResultActions result) throws Exception {
        assertThat(status(result)).isEqualTo(404);
        assertThat(response(result).getContentType()).startsWith("text/plain");
        assertThat(text(result)).contains(GONE);
    }

    // ---------------------------------------------------------------- settings

    @Test
    void settingsStartOnAndWithoutALink() throws Exception {
        long me = member();
        JsonNode settings = ok(getAs(me, BASE + "/settings"), 200);
        assertThat(settings.path("alertsEnabled").asBoolean()).isTrue();
        assertThat(settings.at("/calendar/enabled").asBoolean(true)).isFalse();
        assertThat(settings.at("/calendar/createdAt").isNull()).isTrue();
        assertThat(settings.at("/calendar/lastUsedAt").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- download

    @Test
    void theDownloadIsAWellFormedCalendarOfTheShifts() throws Exception {
        long me = member();
        long p = place(me, "Bánh mì; Phở, Cơm\\Tấm", null, 1200, null, null);
        long future = saveShift(me, p, LocalDateTime.of(2026, 12, 18, 18, 0), LocalDateTime.of(2026, 12, 18, 22, 0),
                30, null, false, "Ghi chú riêng tư bí mật").at("/shift/id").asLong();
        long pending = planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 15);
        long completed = done(me, p, LocalDateTime.of(2026, 12, 10, 22, 0), LocalDateTime.of(2026, 12, 11, 3, 0), 45);
        long cancelled = planned(me, p, LocalDateTime.of(2026, 12, 20, 9, 0), LocalDateTime.of(2026, 12, 20, 12, 0), 0);
        ok(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"), 200);
        long longName = place(me, "Nhà hàng Việt Nam ở Shinjuku – món ăn quê hương đậm đà hương vị miền Trung", null,
                null, null, null);
        long folded = planned(me, longName, LocalDateTime.of(2026, 12, 19, 9, 0), LocalDateTime.of(2026, 12, 19, 10, 0),
                10);

        ResultActions download = getAs(me, BASE + "/calendar.ics");
        assertThat(status(download)).isEqualTo(200);
        MockHttpServletResponse response = response(download);
        // The same media type with or without a space after ";" (optional whitespace in HTTP).
        assertThat(MediaType.parseMediaType(response.getContentType()))
                .isEqualTo(MediaType.parseMediaType("text/calendar; charset=UTF-8"));
        assertThat(response.getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"so-lam-them.ics\"");
        assertThat(response.getHeader("Cache-Control")).contains("no-store").contains("private");

        String ics = text(download);
        List<String> lines = lines(ics);
        assertThat(lines.get(0)).isEqualTo("BEGIN:VCALENDAR");
        assertThat(lines).contains("VERSION:2.0", "PRODID:-//Senpai oi//So lam them//VI", "CALSCALE:GREGORIAN",
                "METHOD:PUBLISH", "X-WR-CALNAME:Sổ làm thêm", "X-WR-TIMEZONE:Asia/Tokyo",
                "REFRESH-INTERVAL;VALUE=DURATION:PT6H", "X-PUBLISHED-TTL:PT6H");
        assertThat(lines.get(lines.size() - 1)).isEqualTo("END:VCALENDAR");
        assertThat(ics).doesNotContain("Ghi chú riêng tư").doesNotContain("bí mật")
                .doesNotContain("1.200").doesNotContain("yên").doesNotContain(WorkWarnings.DISCLAIMER);

        List<List<String>> events = events(lines);
        assertThat(events).as("cancelled shifts are left out").hasSize(4);
        events.forEach(e -> assertThat(prop(e, "UID")).isNotEqualTo("work-shift-" + cancelled + "@senpaioi"));

        String escapedName = "Bánh mì\\; Phở\\, Cơm\\\\Tấm";
        List<String> a = event(events, future);
        assertThat(prop(a, "DTSTART")).isEqualTo("20261218T090000Z");
        assertThat(prop(a, "DTEND")).isEqualTo("20261218T130000Z");
        assertThat(prop(a, "SUMMARY")).isEqualTo("Làm thêm · " + escapedName);
        assertThat(prop(a, "DESCRIPTION")).isEqualTo("Nghỉ 30 phút\\nTừ Sổ làm thêm\\, Senpai ơi");
        assertThat(prop(a, "STATUS")).isEqualTo("CONFIRMED");
        assertThat(prop(a, "TRANSP")).isEqualTo("OPAQUE");
        assertThat(prop(a, "DTSTAMP")).matches("\\d{8}T\\d{6}Z");
        assertThat(prop(a, "SEQUENCE")).matches("\\d+");
        assertThat(prop(event(events, pending), "DESCRIPTION"))
                .isEqualTo("Nghỉ 15 phút\\nChờ xác nhận\\nTừ Sổ làm thêm\\, Senpai ơi");
        List<String> c = event(events, completed);
        assertThat(prop(c, "DESCRIPTION")).isEqualTo("Nghỉ 45 phút\\nĐã làm\\nTừ Sổ làm thêm\\, Senpai ơi");
        assertThat(prop(c, "DTSTART")).isEqualTo("20261210T130000Z");
        assertThat(prop(c, "DTEND")).isEqualTo("20261210T180000Z");
        assertThat(prop(event(events, folded), "SUMMARY")).isEqualTo("Làm thêm · Nhà hàng Việt Nam ở Shinjuku – món"
                + " ăn quê hương đậm đà hương vị miền Trung");
        assertThat(ics).as("the long summary is folded").contains("\r\n ");
    }

    @Test
    void theDownloadRangeIsChecked() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        long old = planned(me, p, LocalDateTime.of(2026, 11, 10, 9, 0), LocalDateTime.of(2026, 11, 10, 10, 0), 0);
        long inside = planned(me, p, LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 1, 10, 0), 0);
        List<List<String>> byDefault = events(lines(text(getAs(me, BASE + "/calendar.ics"))));
        assertThat(byDefault).hasSize(1);
        assertThat(prop(byDefault.get(0), "UID")).isEqualTo("work-shift-" + inside + "@senpaioi");
        List<List<String>> wide = events(lines(text(getAs(me, BASE + "/calendar.ics?from=2026-11-01&to=2026-12-31"))));
        assertThat(wide).hasSize(2);
        assertThat(old).isPositive();
        assertThat(status(getAs(me, BASE + "/calendar.ics?from=2026-01-01&to=2027-02-05"))).as("401 dates").isEqualTo(400);
        assertThat(status(getAs(me, BASE + "/calendar.ics?from=2026-12-31&to=2026-12-01"))).isEqualTo(400);
        assertThat(status(getAs(me, BASE + "/calendar.ics?from=hôm-nay"))).isEqualTo(400);
        assertThat(status(getAs(me, BASE + "/calendar.ics?from=2026-01-01&to=2027-02-04"))).as("400 dates").isEqualTo(200);
    }

    // ---------------------------------------------------------------- feed link

    @Test
    void theFeedLinkWorksUntilItIsReplacedOrTurnedOff() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        long shift = planned(me, p, LocalDateTime.of(2026, 12, 22, 9, 0), LocalDateTime.of(2026, 12, 22, 12, 0), 15);

        JsonNode created = ok(postAs(me, BASE + "/calendar-feed", "{}"), 201);
        String token = token(created);
        assertThat(created.path("webcalUrl").asText()).startsWith("webcal://").endsWith("/api/work-calendar/" + token
                + ".ics");
        assertThat(created.path("createdAt").asText()).isNotBlank();
        String stored = jdbc.queryForObject("SELECT calendar_token_hash FROM work_member_settings WHERE user_id = ?",
                String.class, me);
        assertThat(stored).isEqualTo(WorkWarnings.sha256(token)).doesNotContain(token);

        JsonNode settings = ok(getAs(me, BASE + "/settings"), 200).path("calendar");
        assertThat(settings.path("enabled").asBoolean()).isTrue();
        assertThat(settings.path("createdAt").asText()).isNotBlank();
        assertThat(settings.has("url")).as("the url is shown only once").isFalse();
        assertThat(ok(getAs(me, BASE + "/settings"), 200).toString()).doesNotContain(token);

        ResultActions feed = publicGet(token + ".ics");
        assertThat(status(feed)).as(text(feed)).isEqualTo(200);
        MockHttpServletResponse response = response(feed);
        assertThat(response.getContentType()).startsWithIgnoringCase("text/calendar");
        assertThat(response.getHeader("Cache-Control")).contains("no-store").contains("private");
        assertThat(response.getHeader("X-Robots-Tag")).isEqualTo("noindex, nofollow");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        List<List<String>> events = events(lines(text(feed)));
        assertThat(events).hasSize(1);
        assertThat(prop(events.get(0), "UID")).isEqualTo("work-shift-" + shift + "@senpaioi");
        assertThat(ok(getAs(me, BASE + "/settings"), 200).at("/calendar/lastUsedAt").asText()).isNotBlank();

        // a new link: the old one stops at once
        String second = token(ok(postAs(me, BASE + "/calendar-feed", "{}"), 201));
        assertThat(second).isNotEqualTo(token);
        assertGone(publicGet(token + ".ics"));
        assertThat(status(publicGet(second + ".ics"))).isEqualTo(200);

        assertThat(ok(deleteAs(me, BASE + "/calendar-feed"), 200).path("enabled").asBoolean(true)).isFalse();
        assertGone(publicGet(second + ".ics"));
        assertThat(ok(getAs(me, BASE + "/settings"), 200).at("/calendar/enabled").asBoolean(true)).isFalse();
    }

    @Test
    void theFeedCoversSixtyDaysBackAndHundredEightyOn() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        long tooOld = insertShift(me, p, LocalDateTime.of(2026, 10, 16, 9, 0), LocalDateTime.of(2026, 10, 16, 10, 0),
                "COMPLETED");                                                      // today − 61
        long oldest = insertShift(me, p, LocalDateTime.of(2026, 10, 17, 9, 0), LocalDateTime.of(2026, 10, 17, 10, 0),
                "COMPLETED");                                                      // today − 60
        long last = planned(me, p, LocalDateTime.of(2027, 6, 14, 9, 0), LocalDateTime.of(2027, 6, 14, 10, 0), 0); // +180
        long tooLate = planned(me, p, LocalDateTime.of(2027, 6, 15, 9, 0), LocalDateTime.of(2027, 6, 15, 10, 0), 0);
        String token = token(ok(postAs(me, BASE + "/calendar-feed", "{}"), 201));
        List<String> uids = new ArrayList<>();
        events(lines(text(publicGet(token + ".ics")))).forEach(e -> uids.add(prop(e, "UID")));
        assertThat(uids).contains("work-shift-" + oldest + "@senpaioi", "work-shift-" + last + "@senpaioi")
                .doesNotContain("work-shift-" + tooOld + "@senpaioi", "work-shift-" + tooLate + "@senpaioi");
    }

    @Test
    void malformedOrUnknownTokensAreNotFound() throws Exception {
        String unknown = "A".repeat(43);
        for (String file : new String[]{unknown + ".ics", "abc.ics", "A".repeat(44) + ".ics", "A".repeat(42) + ".ics",
                "A".repeat(42) + "=.ics", unknown, unknown + ".txt", "%2E%2E.ics"}) {
            ResultActions result = publicGet(file);
            assertThat(status(result)).as(file).isIn(400, 404);
            if (status(result) == 404 && file.endsWith(".ics") && file.length() == 47) {
                assertThat(text(result)).as(file).contains(GONE);
            }
        }
        assertGone(publicGet(unknown + ".ics"));
    }

    @Test
    void aLockedDeletedOrStaffOwnerLosesTheFeed() throws Exception {
        long locked = member();
        long staff = member();
        long deleted = member();
        List<String> tokens = new ArrayList<>();
        for (long who : new long[]{locked, staff, deleted}) {
            long p = place(who, "Lawson", null, null, null, null);
            planned(who, p, LocalDateTime.of(2026, 12, 22, 9, 0), LocalDateTime.of(2026, 12, 22, 12, 0), 0);
            String token = token(ok(postAs(who, BASE + "/calendar-feed", "{}"), 201));
            assertThat(status(publicGet(token + ".ics"))).isEqualTo(200);
            tokens.add(token);
        }
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", locked);
        jdbc.update("UPDATE users SET role = 'MODERATOR' WHERE id = ?", staff);
        ok(deleteAs(deleted, "/api/me"), 200);
        for (String token : tokens) {
            assertGone(publicGet(token + ".ics"));
        }
        assertThat(count("work_member_settings", deleted)).isZero();
    }

    @Test
    void aTokenIsReadAtMostThirtyTimesAMinute() throws Exception {
        long me = member();
        place(me, "Lawson", null, null, null, null);
        String token = token(ok(postAs(me, BASE + "/calendar-feed", "{}"), 201));
        for (int i = 0; i < 30; i++) {
            assertThat(status(publicGet(token + ".ics"))).as("request " + (i + 1)).isEqualTo(200);
        }
        assertThat(status(publicGet(token + ".ics"))).isEqualTo(429);
    }

    @Test
    void aFeedShowsOnlyItsOwnersShifts() throws Exception {
        long me = member();
        long other = member();
        long mine = planned(me, place(me, "Của tôi", null, null, null, null), LocalDateTime.of(2026, 12, 22, 9, 0),
                LocalDateTime.of(2026, 12, 22, 12, 0), 0);
        long theirs = planned(other, place(other, "Của người khác", null, null, null, null),
                LocalDateTime.of(2026, 12, 22, 9, 0), LocalDateTime.of(2026, 12, 22, 12, 0), 0);
        String token = token(ok(postAs(me, BASE + "/calendar-feed", "{}"), 201));
        String ics = text(publicGet(token + ".ics"));
        assertThat(ics).contains("work-shift-" + mine + "@senpaioi").doesNotContain("work-shift-" + theirs + "@")
                .doesNotContain("Của người khác");
        String download = text(getAs(me, BASE + "/calendar.ics"));
        assertThat(download).doesNotContain("work-shift-" + theirs + "@");
    }
}
