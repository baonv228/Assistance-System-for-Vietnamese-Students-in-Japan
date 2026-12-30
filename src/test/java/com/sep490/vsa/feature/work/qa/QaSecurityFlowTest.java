package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Who may read or change what (QA, design §12): every endpoint for a guest, staff and a locked member; member A with
 * member B's ids on every endpoint; odd ids; foreign owner fields in the body; no CSRF token; bodies of the wrong
 * shape. Nothing may answer 500 and B's rows never change.
 */
class QaSecurityFlowTest extends QaSupport {

    private record Call(HttpMethod method, String url, String body) {
    }

    /** Every endpoint of the module, with ids that exist (of member {@code owner}). */
    private static List<Call> endpoints(long place, long shift, long vacation) {
        String shiftBody = "{\"workPlaceId\":" + place + ",\"start\":\"2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"}";
        return List.of(
                new Call(HttpMethod.GET, BASE + "/places", null),
                new Call(HttpMethod.POST, BASE + "/places", "{\"name\":\"X\",\"category\":\"KONBINI\"}"),
                new Call(HttpMethod.PUT, BASE + "/places/" + place, "{\"name\":\"Y\",\"category\":\"KONBINI\"}"),
                new Call(HttpMethod.PUT, BASE + "/places/" + place + "/archived", "{\"archived\":true}"),
                new Call(HttpMethod.DELETE, BASE + "/places/" + place + "?confirm=true", null),
                new Call(HttpMethod.GET, BASE + "/shifts", null),
                new Call(HttpMethod.POST, BASE + "/shifts", shiftBody),
                new Call(HttpMethod.PUT, BASE + "/shifts/" + shift, shiftBody),
                new Call(HttpMethod.POST, BASE + "/shifts/" + shift + "/confirm", "{}"),
                new Call(HttpMethod.POST, BASE + "/shifts/" + shift + "/cancel", "{}"),
                new Call(HttpMethod.DELETE, BASE + "/shifts/" + shift, null),
                new Call(HttpMethod.POST, BASE + "/shifts/check", shiftBody.replace("}", ",\"shiftId\":" + shift + "}")),
                new Call(HttpMethod.POST, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}"),
                new Call(HttpMethod.POST, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\","
                        + "\"sourceShiftIds\":[" + shift + "],\"previewToken\":\"x\"}"),
                new Call(HttpMethod.GET, BASE + "/vacations", null),
                new Call(HttpMethod.POST, BASE + "/vacations",
                        "{\"name\":\"N\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-03\"}"),
                new Call(HttpMethod.PUT, BASE + "/vacations/" + vacation,
                        "{\"name\":\"N2\",\"startDate\":\"2027-03-01\",\"endDate\":\"2027-03-03\"}"),
                new Call(HttpMethod.DELETE, BASE + "/vacations/" + vacation, null),
                new Call(HttpMethod.GET, BASE + "/overview", null),
                new Call(HttpMethod.GET, BASE + "/statistics", null),
                new Call(HttpMethod.GET, BASE + "/export?include=ALL&note=true", null),
                new Call(HttpMethod.GET, BASE + "/rules", null));
    }

    private ResultActions send(Call call, MockHttpSession session, boolean csrf) throws Exception {
        MockHttpServletRequestBuilder builder = request(call.method(), call.url());
        if (session != null) {
            builder.session(session);
        }
        if (csrf) {
            builder.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        }
        if (call.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(call.body());
        }
        return mvc.perform(builder);
    }

    private List<Map<String, Object>> rows(long user) {
        List<Map<String, Object>> all = new ArrayList<>();
        all.addAll(jdbc.queryForList("SELECT * FROM work_places WHERE user_id = ? ORDER BY id", user));
        all.addAll(jdbc.queryForList("SELECT * FROM work_shifts WHERE user_id = ? ORDER BY id", user));
        all.addAll(jdbc.queryForList("SELECT * FROM work_books WHERE user_id = ?", user));
        return all;
    }

    private long[] fixtures(long user, String who) throws Exception {
        long place = place(user, "Quán của " + who);
        long shift = saveShiftId(user, place, LocalDateTime.of(2026, 12, 15, 8, 0),
                LocalDateTime.of(2026, 12, 15, 12, 0), 0);
        long vacation = vacation(user, "Nghỉ của " + who, LocalDate.of(2027, 1, 20), LocalDate.of(2027, 1, 25));
        return new long[]{place, shift, vacation};
    }

    @Test
    void guestsStaffAndLockedMembersReachNothing() throws Exception {
        long owner = member();
        long[] ids = fixtures(owner, "B");
        List<Map<String, Object>> before = rows(owner);
        long admin = user("ADMIN", "ACTIVE");
        long moderator = user("MODERATOR", "ACTIVE");
        long academic = user("ACADEMIC_MANAGER", "ACTIVE");
        long locked = user("USER", "LOCKED");
        for (Call call : endpoints(ids[0], ids[1], ids[2])) {
            assertThat(status(send(call, null, true))).as("guest " + call).isEqualTo(401);
            assertThat(status(send(call, session(admin, "ADMIN"), true))).as("admin " + call).isEqualTo(403);
            assertThat(status(send(call, session(moderator, "MODERATOR"), true))).as("moderator " + call).isEqualTo(403);
            assertThat(status(send(call, session(academic, "ACADEMIC_MANAGER"), true))).as("academic " + call)
                    .isEqualTo(403);
            assertThat(status(send(call, session(locked, "USER"), true))).as("locked " + call).isEqualTo(401);
        }
        assertThat(rows(owner)).isEqualTo(before);
        for (long staff : new long[]{admin, moderator, academic, locked}) {
            assertThat(count("work_places", staff)).isZero();
            assertThat(vacationCount(staff)).isZero();
        }
    }

    @Test
    void aWriteWithoutTheCsrfTokenIsRefused() throws Exception {
        long me = member();
        long[] ids = fixtures(me, "A");
        List<Map<String, Object>> before = rows(me);
        for (Call call : endpoints(ids[0], ids[1], ids[2])) {
            if (call.method() != HttpMethod.GET) {
                assertThat(status(send(call, session(me, "USER"), false))).as("no CSRF " + call).isEqualTo(403);
            }
        }
        assertThat(rows(me)).isEqualTo(before);
    }

    @Test
    void memberAWithMemberBsIdsFindsNothingAndChangesNothing() throws Exception {
        long a = member();
        long b = member();
        long[] mine = fixtures(a, "A");
        // vacations are numbered per member (V48): B's first one takes the number A's has, the next one A never had
        vacation(b, "Nghỉ khác của B", LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 5));
        long[] theirs = fixtures(b, "B");
        assertThat(theirs[2]).isNotEqualTo(mine[2]);
        List<Map<String, Object>> before = rows(b);
        MockHttpSession asA = session(a, "USER");
        for (Call call : endpoints(theirs[0], theirs[1], theirs[2])) {
            if (call.url().endsWith("/places") || call.url().endsWith("/shifts") || call.url().endsWith("/vacations")
                    || call.method() == HttpMethod.GET) {
                continue;                                 // no id of B in these
            }
            ResultActions answer = send(call, asA, true);
            int code = status(answer);
            if (call.url().contains("copy-week") && call.body().contains("APPLY")) {
                assertThat(code).as(call + " " + body(answer)).isEqualTo(409);
            } else if (call.url().contains("copy-week")) {
                assertThat(code).as(call + " " + body(answer)).isEqualTo(200);
                assertThat(body(answer)).doesNotContain("Quán của B");
            } else {
                assertThat(code).as(call + " " + body(answer)).isEqualTo(404);
            }
        }
        // B's place in A's own shift, check and edit
        String withBsPlace = shiftBody(theirs[0], LocalDateTime.of(2026, 12, 22, 8, 0),
                LocalDateTime.of(2026, 12, 22, 9, 0), 0, false, null, null);
        assertThat(status(postAs(a, BASE + "/shifts", withBsPlace))).isEqualTo(404);
        assertThat(status(postAs(a, BASE + "/shifts/check", withBsPlace))).isEqualTo(404);
        assertThat(status(putAs(a, BASE + "/shifts/" + mine[1], withBsPlace))).isEqualTo(404);
        assertThat(status(postAs(a, BASE + "/shifts/check", shiftBody(mine[0], LocalDateTime.of(2026, 12, 22, 8, 0),
                LocalDateTime.of(2026, 12, 22, 9, 0), 0, false, null, null).replace("}",
                ",\"shiftId\":" + theirs[1] + "}")))).isEqualTo(404);
        // A's reads never show B
        for (String url : List.of("/shifts?from=2026-12-01&to=2027-02-28", "/overview?date=2026-12-15", "/places",
                "/vacations", "/statistics", "/export?include=ALL&note=true&from=2026-12-01&to=2026-12-31")) {
            ResultActions read = getAs(a, BASE + url);
            assertThat(status(read)).as(url).isEqualTo(200);
            assertThat(body(read)).as(url).doesNotContain("của B");
        }
        assertThat(rows(b)).isEqualTo(before);
    }

    @Test
    void oddIdsAnswer404Or400NeverAServerError() throws Exception {
        long me = member();
        place(me, "Lawson");
        String[] ids = {"0", "-1", "9223372036854775807", "-9223372036854775808", "99999999999999999999", "abc",
                "1.5", "1e3", "%20", "null"};
        for (String id : ids) {
            for (Call call : List.of(
                    new Call(HttpMethod.PUT, BASE + "/places/" + id, "{\"name\":\"Y\",\"category\":\"KONBINI\"}"),
                    new Call(HttpMethod.PUT, BASE + "/places/" + id + "/archived", "{\"archived\":true}"),
                    new Call(HttpMethod.DELETE, BASE + "/places/" + id, null),
                    new Call(HttpMethod.PUT, BASE + "/shifts/" + id, "{}"),
                    new Call(HttpMethod.POST, BASE + "/shifts/" + id + "/confirm", "{}"),
                    new Call(HttpMethod.POST, BASE + "/shifts/" + id + "/cancel", "{}"),
                    new Call(HttpMethod.DELETE, BASE + "/shifts/" + id, null),
                    new Call(HttpMethod.PUT, BASE + "/vacations/" + id, "{}"),
                    new Call(HttpMethod.DELETE, BASE + "/vacations/" + id, null))) {
                int code = status(send(call, session(me, "USER"), true));
                assertThat(code).as(call.toString()).isIn(400, 404);
            }
        }
        for (String id : new String[]{"0", "-1", "9223372036854775807", "\"abc\"", "1.5", "[1]", "{\"id\":1}",
                "\"99999999999999999999\"", "99999999999999999999"}) {
            ResultActions check = postAs(me, BASE + "/shifts/check", "{\"shiftId\":" + id + "}");
            assertThat(status(check)).as("check shiftId " + id + " " + body(check)).isIn(400, 404);
        }
    }

    @Test
    void ownerFieldsInTheBodyAreIgnored() throws Exception {
        long a = member();
        long b = member();
        long place = tree(postAs(a, BASE + "/places", "{\"name\":\"Lawson\",\"category\":\"KONBINI\",\"userId\":" + b
                + ",\"user_id\":" + b + "}")).at("/data/place/id").asLong();
        assertThat(count("work_places", a)).isEqualTo(1);
        assertThat(count("work_places", b)).isZero();
        ResultActions shift = postAs(a, BASE + "/shifts", "{\"workPlaceId\":" + place + ",\"start\":\"2026-12-22T08:00\","
                + "\"end\":\"2026-12-22T09:00\",\"userId\":" + b + ",\"user_id\":" + b + ",\"id\":1,\"status\":\"COMPLETED\","
                + "\"actualStart\":\"2026-12-22T08:00\"}");
        assertThat(status(shift)).as(body(shift)).isEqualTo(201);
        assertThat(tree(shift).at("/data/shift/status").asText()).isEqualTo("PLANNED");
        ResultActions vacation = postAs(a, BASE + "/vacations", "{\"name\":\"N\",\"startDate\":\"2027-02-01\","
                + "\"endDate\":\"2027-02-03\",\"userId\":" + b + ",\"user_id\":" + b + "}");
        assertThat(status(vacation)).isEqualTo(201);
        assertThat(count("work_shifts", a)).isEqualTo(1);
        assertThat(vacationCount(a)).isEqualTo(1);
        assertThat(count("work_shifts", b)).isZero();
        assertThat(vacationCount(b)).isZero();
    }

    /**
     * "Chép tuần trước" with a Monday outside the dates the module accepts (today − 3 years … today + 1 year) must be
     * refused as input (400), like overview?date= is; it must not reach MySQL with a DATETIME it cannot hold.
     */
    @Test
    void copyWeekWithAMondayOutsideTheDateWindowAnswers400Not500() throws Exception {
        long me = member();
        place(me, "Lawson");
        List<String> answers = new ArrayList<>();
        for (String monday : List.of("9999-12-27", "0001-01-01")) {
            for (String mode : List.of("PREVIEW", "APPLY")) {
                String body = "{\"weekStart\":\"" + monday + "\",\"mode\":\"" + mode + "\",\"sourceShiftIds\":[1],"
                        + "\"previewToken\":\"x\"}";
                try {
                    ResultActions answer = postAs(me, BASE + "/shifts/copy-week", body);
                    answers.add(monday + " " + mode + " → " + status(answer));
                } catch (jakarta.servlet.ServletException unhandled) {
                    answers.add(monday + " " + mode + " → 500 " + unhandled.getRootCause().getMessage());
                }
            }
        }
        assertThat(answers).as("copy-week far from today").noneMatch(a -> a.contains("→ 500"));
    }

    /** Lists, statistics and the CSV with dates MySQL's DATETIME cannot hold: refused as input, never a 500. */
    @Test
    void readsWithDatesAtTheEdgeOfTheCalendarAnswer400Not500() throws Exception {
        long me = member();
        place(me, "Lawson");
        List<String> answers = new ArrayList<>();
        for (String url : List.of("/shifts?from=9999-12-31&to=9999-12-31", "/shifts?from=0000-01-01&to=0000-01-07",
                "/statistics?from=9999-12-01&to=9999-12-31", "/statistics?from=9999-12-01&to=9999-12-31&by=MONTH",
                "/statistics?from=0000-01-01&to=0000-02-01", "/export?from=9999-12-31&to=9999-12-31",
                "/export?from=0000-01-01&to=0000-01-07")) {
            try {
                ResultActions answer = getAs(me, BASE + url);
                answers.add(url + " → " + status(answer));
            } catch (jakarta.servlet.ServletException unhandled) {
                answers.add(url + " → 500 " + unhandled.getRootCause().getMessage());
            }
        }
        assertThat(answers).as("reads far from today").noneMatch(a -> a.contains("→ 500"));
    }

    @Test
    void bodiesOfTheWrongShapeAnswer400NotAServerError() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        long shift = saveShiftId(me, place, LocalDateTime.of(2026, 12, 15, 8, 0), LocalDateTime.of(2026, 12, 15, 12, 0), 0);
        long vacation = vacation(me, "Nghỉ", LocalDate.of(2027, 1, 20), LocalDate.of(2027, 1, 25));
        String good = "\"workPlaceId\":" + place + ",\"start\":\"2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"";
        String hugeNote = "\"" + "x".repeat(10 * 1024 * 1024) + "\"";
        List<Call> calls = new ArrayList<>();
        for (String body : List.of("[]", "null", "\"text\"", "12", "{", "{\"workPlaceId\":", "",
                "{\"workPlaceId\":\"abc\",\"start\":\"2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":[" + place + "],\"start\":\"2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":{\"id\":" + place + "},\"start\":\"2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":20261222,\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":{\"$gt\":\"\"},\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"2026-12-22T08:00:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"2026-12-22 08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"2026-02-30T08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"2026-12-22T24:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"+2026-12-22T08:00\",\"end\":\"2026-12-22T09:00\"}",
                "{\"workPlaceId\":" + place + ",\"start\":\"12026-12-22T08:00\",\"end\":\"12026-12-22T09:00\"}",
                "{" + good + ",\"breakMinutes\":\"1.5\"}", "{" + good + ",\"breakMinutes\":1.5}",
                "{" + good + ",\"breakMinutes\":99999999999}", "{" + good + ",\"breakMinutes\":true}",
                "{" + good + ",\"breakMinutes\":[1]}", "{" + good + ",\"breakMinutes\":-0.0}",
                "{" + good + ",\"note\":{\"a\":1}}", "{" + good + ",\"note\":[\"a\"]}", "{" + good + ",\"note\":" + hugeNote + "}",
                "{" + good + ",\"note\":\"" + "ạ".repeat(201) + "\"}")) {
            calls.add(new Call(HttpMethod.POST, BASE + "/shifts", body));
            calls.add(new Call(HttpMethod.PUT, BASE + "/shifts/" + shift, body));
            calls.add(new Call(HttpMethod.POST, BASE + "/shifts/check", body));
        }
        for (String body : List.of("{\"name\":123,\"category\":\"KONBINI\"}", "{\"name\":\"A\",\"category\":[\"KONBINI\"]}",
                "{\"name\":\"A\",\"category\":\"konbini\"}", "{\"name\":\"A\",\"category\":\"KONBINI\",\"colorIndex\":\"x\"}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"colorIndex\":99999999999}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"colorIndex\":8}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"prefectureCode\":13}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"prefectureCode\":\"99\"}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"prefectureCode\":\"130\"}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"startedOn\":\"2026-02-30\"}",
                "{\"name\":\"A\",\"category\":\"KONBINI\",\"startedOn\":\"2026-12-01\",\"endedOn\":\"2026-11-01\"}",
                "{\"name\":\"" + "a".repeat(101) + "\",\"category\":\"KONBINI\"}", "{\"name\":\"   \",\"category\":\"KONBINI\"}",
                "{\"name\":" + hugeNote + ",\"category\":\"KONBINI\"}")) {
            calls.add(new Call(HttpMethod.POST, BASE + "/places", body));
            calls.add(new Call(HttpMethod.PUT, BASE + "/places/" + place, body));
        }
        for (String body : List.of("{\"name\":\"N\",\"startDate\":20270201,\"endDate\":\"2027-02-03\"}",
                "{\"name\":\"N\",\"startDate\":\"2027-13-01\",\"endDate\":\"2027-02-03\"}",
                "{\"name\":\"N\",\"startDate\":\"2027-02-03\",\"endDate\":\"2027-02-01\"}",
                "{\"name\":\"N\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-06-01\"}",
                "{\"name\":\"" + "n".repeat(61) + "\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-03\"}",
                "{\"name\":[\"N\"],\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-03\"}",
                "{\"name\":\"N\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-03\",\"note\":" + hugeNote + "}")) {
            calls.add(new Call(HttpMethod.POST, BASE + "/vacations", body));
            calls.add(new Call(HttpMethod.PUT, BASE + "/vacations/" + vacation, body));
        }
        for (String body : List.of("{\"weekStart\":[],\"mode\":\"PREVIEW\"}", "{\"weekStart\":\"2026-12-21\",\"mode\":1}",
                "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\",\"sourceShiftIds\":\"" + shift + "\",\"previewToken\":\"x\"}",
                "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\",\"sourceShiftIds\":[1.5],\"previewToken\":\"x\"}",
                "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\",\"sourceShiftIds\":[{\"a\":1}],\"previewToken\":\"x\"}",
                "{\"weekStart\":\"2026-12-21\",\"mode\":\"APPLY\",\"sourceShiftIds\":[" + shift + "],\"previewToken\":[1]}")) {
            calls.add(new Call(HttpMethod.POST, BASE + "/shifts/copy-week", body));
        }
        calls.add(new Call(HttpMethod.PUT, BASE + "/places/" + place + "/archived", "{\"archived\":\"maybe\"}"));
        for (String url : List.of("/overview?date=2026-02-30", "/overview?date=abc", "/overview?date=2031-01-01",
                "/overview?date=0000-01-01", "/statistics?from=x", "/statistics?by=DAY",
                "/statistics?from=2020-01-01&to=2026-12-31", "/statistics?from=2026-01-01&to=2025-01-01",
                "/export?from=2026-12-01&to=2025-01-01", "/export?include=X", "/export?from=2020-01-01&to=2026-12-31",
                "/shifts?from=2020-01-01&to=2026-12-31", "/shifts?from=2026-02-30", "/places?archived=%00")) {
            calls.add(new Call(HttpMethod.GET, BASE + url, null));
        }
        List<String> serverErrors = new ArrayList<>();
        List<String> accepted = new ArrayList<>();
        for (Call call : calls) {
            ResultActions answer;
            try {
                answer = send(call, session(me, "USER"), true);
            } catch (jakarta.servlet.ServletException unhandled) {     // MockMvc rethrows what a server answers 500
                serverErrors.add("500 " + call.method() + " " + call.url() + " " + call.body() + " → "
                        + unhandled.getRootCause());
                continue;
            }
            int code = status(answer);
            String what = code + " " + call.method() + " " + call.url() + " "
                    + (call.body() == null ? "" : call.body().substring(0, Math.min(120, call.body().length())))
                    + " → " + body(answer).substring(0, Math.min(200, body(answer).length()));
            if (code >= 500) {
                serverErrors.add(what);
            } else if (code < 400 && !call.url().endsWith("/archived") && !call.url().contains("archived=")
                    && !(call.body() != null && call.body().contains("PREVIEW"))) {
                accepted.add(what);
            }
        }
        assertThat(serverErrors).as("server errors").isEmpty();
        assertThat(accepted).as("wrong bodies accepted").isEmpty();
        // nothing was added or changed by the refused bodies
        assertThat(count("work_shifts", me)).isEqualTo(1);
        assertThat(count("work_places", me)).isEqualTo(1);
        assertThat(vacationCount(me)).isEqualTo(1);
        JsonNode placeRow = tree(getAs(me, BASE + "/places")).at("/data/places/0");
        assertThat(placeRow.get("name").asText()).isEqualTo("Lawson");
    }
}
