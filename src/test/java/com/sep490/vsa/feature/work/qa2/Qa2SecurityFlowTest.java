package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Access and privacy of the Phase 1b–3 endpoints (contract §0, §6, §8, design §11): guests 401, staff 403 MSG18, a
 * locked member's session ends, CSRF, another member's ids (place, wage, template, pay record, calendar token) find
 * nothing and change nothing, owner fields in a body are ignored, "Xóa tài khoản" empties every new member table.
 */
class Qa2SecurityFlowTest extends Qa2Support {

    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";
    private static final List<String> MEMBER_TABLES = List.of("work_place_wages", "work_shift_templates",
            "work_pay_records", "work_member_settings", "work_alert_marks", "work_shifts", "work_vacations",
            "work_places");

    private record Call(HttpMethod method, String url, String body) {
        @Override
        public String toString() {
            return method + " " + url;
        }
    }

    private ResultActions send(Call call, MockHttpSession session, boolean csrf) throws Exception {
        return send(call.method(), call.url(), call.body(), session, csrf);
    }

    /** Every new member endpoint, with the ids of one member's rows. */
    private List<Call> endpoints(long place, long wage, long template, long record) {
        String wageBody = "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1500}";
        String templateBody = "{\"workPlaceId\":" + place + ",\"name\":\"X\",\"weekdays\":[1],\"start\":\"09:00\","
                + "\"end\":\"10:00\",\"breakMinutes\":0,\"active\":true}";
        String recordBody = "{\"workPlaceId\":" + place + ",\"month\":\"2026-11\",\"grossYen\":1}";
        return List.of(
                new Call(HttpMethod.GET, BASE + "/places/" + place + "/wages", null),
                new Call(HttpMethod.POST, BASE + "/places/" + place + "/wages", wageBody),
                new Call(HttpMethod.PUT, BASE + "/places/" + place + "/wages/" + wage, wageBody),
                new Call(HttpMethod.DELETE, BASE + "/places/" + place + "/wages/" + wage, null),
                new Call(HttpMethod.GET, BASE + "/income?year=2026", null),
                new Call(HttpMethod.GET, BASE + "/templates", null),
                new Call(HttpMethod.POST, BASE + "/templates", templateBody),
                new Call(HttpMethod.PUT, BASE + "/templates/" + template, templateBody),
                new Call(HttpMethod.DELETE, BASE + "/templates/" + template, null),
                new Call(HttpMethod.POST, BASE + "/templates/apply",
                        "{\"from\":\"2026-12-21\",\"to\":\"2026-12-27\",\"mode\":\"PREVIEW\"}"),
                new Call(HttpMethod.GET, BASE + "/pay-records?year=2026", null),
                new Call(HttpMethod.POST, BASE + "/pay-records", recordBody),
                new Call(HttpMethod.PUT, BASE + "/pay-records/" + record, recordBody),
                new Call(HttpMethod.DELETE, BASE + "/pay-records/" + record, null),
                new Call(HttpMethod.GET, BASE + "/summary", null),
                new Call(HttpMethod.GET, BASE + "/settings", null),
                new Call(HttpMethod.PUT, BASE + "/settings", "{\"alertsEnabled\":false}"),
                new Call(HttpMethod.POST, BASE + "/calendar-feed", "{}"),
                new Call(HttpMethod.DELETE, BASE + "/calendar-feed", null),
                new Call(HttpMethod.GET, BASE + "/calendar.ics", null));
    }

    /** A member's rows of every new kind: {place, wage, template, pay record}. */
    private long[] fixtures(long user, String tag) throws Exception {
        long place = place(user, "Quán của " + tag, TOKYO, 1300, 25, 300);
        long wage = addWage(user, place, LocalDate.of(2026, 10, 1), 1400, null, null);
        long template = ok(postAs(user, BASE + "/templates", js(obj("workPlaceId", place, "name", "Mẫu của " + tag,
                "weekdays", new int[]{2}, "start", "09:00", "end", "12:00", "breakMinutes", 0, "active", true))), 201)
                .at("/template/id").asLong();
        long record = ok(postAs(user, BASE + "/pay-records", js(obj("workPlaceId", place, "month", "2026-10",
                "grossYen", "B".equals(tag) ? 222_222 : 111_111, "note", "Lương của " + tag))), 201).at("/record/id").asLong();
        done(user, place, LocalDateTime.of(2026, 10, 6, 9, 0), LocalDateTime.of(2026, 10, 6, 13, 0), 0);
        return new long[]{place, wage, template, record};
    }

    private List<Map<String, Object>> rows(long user) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String table : MEMBER_TABLES) {
            out.addAll(jdbc.queryForList("SELECT * FROM " + table + " WHERE user_id = ?", user));
        }
        return out;
    }

    @Test
    void guestsStaffAndLockedMembersReachNothing() throws Exception {
        long owner = member();
        long[] ids = fixtures(owner, "A");
        List<Call> calls = endpoints(ids[0], ids[1], ids[2], ids[3]);
        for (Call call : calls) {
            assertThat(status(send(call, null, true))).as("guest " + call).isEqualTo(401);
        }
        for (String role : new String[]{"MODERATOR", "ACADEMIC_MANAGER", "ADMIN"}) {
            long staff = user(role, "ACTIVE");
            for (Call call : calls) {
                ResultActions answer = send(call, session(staff, role), true);
                assertThat(status(answer)).as(role + " " + call).isEqualTo(403);
                assertThat(tree(answer).path("message").asText()).as(role + " " + call).isEqualTo(MSG18);
            }
        }
        long locked = member();
        long[] lockedIds = fixtures(locked, "L");
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", locked);
        for (Call call : endpoints(lockedIds[0], lockedIds[1], lockedIds[2], lockedIds[3])) {
            assertThat(status(send(call, session(locked, "USER"), true))).as("locked " + call).isEqualTo(401);
        }
    }

    @Test
    void writesWithoutTheCsrfTokenAreRefused() throws Exception {
        long me = member();
        long[] ids = fixtures(me, "A");
        List<Map<String, Object>> before = rows(me);
        for (Call call : endpoints(ids[0], ids[1], ids[2], ids[3])) {
            if (call.method() == HttpMethod.GET) {
                continue;
            }
            assertThat(status(send(call, session(me, "USER"), false))).as(call.toString()).isEqualTo(403);
        }
        assertThat(rows(me)).isEqualTo(before);
    }

    @Test
    void anotherMembersIdsFindNothingAndChangeNothing() throws Exception {
        long a = member();
        long b = member();
        long[] mine = fixtures(a, "A");
        long[] theirs = fixtures(b, "B");
        List<Map<String, Object>> before = rows(b);
        MockHttpSession asA = session(a, "USER");

        List<Call> foreign = List.of(
                new Call(HttpMethod.GET, BASE + "/places/" + theirs[0] + "/wages", null),
                new Call(HttpMethod.POST, BASE + "/places/" + theirs[0] + "/wages",
                        "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1}"),
                new Call(HttpMethod.PUT, BASE + "/places/" + theirs[0] + "/wages/" + theirs[1],
                        "{\"effectiveFrom\":\"2026-10-01\",\"hourlyWageYen\":1}"),
                new Call(HttpMethod.DELETE, BASE + "/places/" + theirs[0] + "/wages/" + theirs[1], null),
                // B's wage through A's own place
                new Call(HttpMethod.PUT, BASE + "/places/" + mine[0] + "/wages/" + theirs[1],
                        "{\"effectiveFrom\":\"2026-10-01\",\"hourlyWageYen\":1}"),
                new Call(HttpMethod.DELETE, BASE + "/places/" + mine[0] + "/wages/" + theirs[1], null),
                new Call(HttpMethod.PUT, BASE + "/templates/" + theirs[2], "{\"workPlaceId\":" + mine[0]
                        + ",\"weekdays\":[1],\"start\":\"09:00\",\"end\":\"10:00\",\"breakMinutes\":0,\"active\":true}"),
                new Call(HttpMethod.DELETE, BASE + "/templates/" + theirs[2], null),
                new Call(HttpMethod.PUT, BASE + "/pay-records/" + theirs[3], "{\"workPlaceId\":" + mine[0]
                        + ",\"month\":\"2026-09\",\"grossYen\":1}"),
                new Call(HttpMethod.DELETE, BASE + "/pay-records/" + theirs[3], null));
        for (Call call : foreign) {
            ResultActions answer = send(call, asA, true);
            assertThat(status(answer)).as(call + " " + body(answer)).isEqualTo(404);
            assertThat(body(answer)).doesNotContain("của B").doesNotContain("222222").doesNotContain("222.222");
        }
        // B's place inside A's own rows
        List<Call> withBsPlace = List.of(
                new Call(HttpMethod.POST, BASE + "/templates", "{\"workPlaceId\":" + theirs[0] + ",\"weekdays\":[1],"
                        + "\"start\":\"09:00\",\"end\":\"10:00\",\"breakMinutes\":0,\"active\":true}"),
                new Call(HttpMethod.PUT, BASE + "/templates/" + mine[2], "{\"workPlaceId\":" + theirs[0]
                        + ",\"weekdays\":[1],\"start\":\"09:00\",\"end\":\"10:00\",\"breakMinutes\":0,\"active\":true}"),
                new Call(HttpMethod.POST, BASE + "/pay-records", "{\"workPlaceId\":" + theirs[0]
                        + ",\"month\":\"2026-09\",\"grossYen\":1}"),
                new Call(HttpMethod.PUT, BASE + "/pay-records/" + mine[3], "{\"workPlaceId\":" + theirs[0]
                        + ",\"month\":\"2026-10\",\"grossYen\":1}"));
        for (Call call : withBsPlace) {
            ResultActions answer = send(call, asA, true);
            assertThat(status(answer)).as(call + " " + body(answer)).isIn(400, 404);
        }
        // B's template in A's apply: never B's items
        ResultActions apply = postAs(a, BASE + "/templates/apply", js(obj("from", "2026-12-21", "to", "2026-12-27",
                "templateIds", new long[]{theirs[2]}, "mode", "PREVIEW")));
        assertThat(status(apply)).as(body(apply)).isIn(200, 400, 404);
        assertThat(body(apply)).doesNotContain("Mẫu của B").doesNotContain("Quán của B");

        // A's reads never show B
        for (String url : List.of("/income?year=2026", "/templates", "/pay-records?year=2026", "/summary",
                "/settings", "/places", "/overview")) {
            ResultActions read = getAs(a, BASE + url);
            assertThat(status(read)).as(url).isEqualTo(200);
            assertThat(body(read)).as(url).doesNotContain("của B").doesNotContain("222222").doesNotContain("222.222");
        }
        assertThat(body(getAs(a, BASE + "/calendar.ics?from=2026-10-01&to=2026-12-31"))).doesNotContain("của B");
        assertThat(rows(b)).isEqualTo(before);
    }

    @Test
    void oddIdsAnswer404Or400NeverAServerError() throws Exception {
        long me = member();
        long place = place(me, "Lawson", null, 1000, null, null);
        for (String id : new String[]{"0", "-1", "9223372036854775807", "99999999999999999999", "abc", "1.5"}) {
            for (Call call : List.of(
                    new Call(HttpMethod.GET, BASE + "/places/" + id + "/wages", null),
                    new Call(HttpMethod.PUT, BASE + "/places/" + place + "/wages/" + id, "{\"hourlyWageYen\":1}"),
                    new Call(HttpMethod.DELETE, BASE + "/places/" + place + "/wages/" + id, null),
                    new Call(HttpMethod.PUT, BASE + "/templates/" + id, "{}"),
                    new Call(HttpMethod.DELETE, BASE + "/templates/" + id, null),
                    new Call(HttpMethod.PUT, BASE + "/pay-records/" + id, "{}"),
                    new Call(HttpMethod.DELETE, BASE + "/pay-records/" + id, null))) {
                assertThat(status(send(call, session(me, "USER"), true))).as(call.toString()).isIn(400, 404);
            }
        }
        for (String body : new String[]{"[]", "\"x\"", "{\"workPlaceId\":\"abc\"}", "{\"weekdays\":\"1\"}", "nul"}) {
            assertThat(status(postAs(me, BASE + "/templates", body))).as("template " + body).isIn(400, 404);
            assertThat(status(postAs(me, BASE + "/pay-records", body))).as("record " + body).isIn(400, 404);
            assertThat(status(postAs(me, BASE + "/places/" + place + "/wages", body))).as("wage " + body)
                    .isIn(400, 404);
            assertThat(status(postAs(me, BASE + "/templates/apply", body))).as("apply " + body).isIn(400, 404);
        }
    }

    @Test
    void ownerFieldsInABodyAreIgnored() throws Exception {
        long a = member();
        long b = member();
        long place = place(a, "Lawson", null, null, null, null);
        ok(postAs(a, BASE + "/places/" + place + "/wages", "{\"effectiveFrom\":null,\"hourlyWageYen\":1000,"
                + "\"userId\":" + b + ",\"user_id\":" + b + ",\"workPlaceId\":999}"), 201);
        ok(postAs(a, BASE + "/templates", "{\"workPlaceId\":" + place + ",\"weekdays\":[1],\"start\":\"09:00\","
                + "\"end\":\"10:00\",\"breakMinutes\":0,\"active\":true,\"userId\":" + b + ",\"user_id\":" + b + "}"), 201);
        ok(postAs(a, BASE + "/pay-records", "{\"workPlaceId\":" + place + ",\"month\":\"2026-11\",\"grossYen\":5,"
                + "\"userId\":" + b + ",\"user_id\":" + b + ",\"estimate\":{\"grossYen\":1},\"differenceYen\":7}"), 201);
        assertThat(count("work_place_wages", a)).isEqualTo(1);
        assertThat(count("work_shift_templates", a)).isEqualTo(1);
        assertThat(count("work_pay_records", a)).isEqualTo(1);
        for (String table : MEMBER_TABLES) {
            assertThat(count(table, b)).as(table).isZero();
        }
    }

    @Test
    void deletingTheAccountEmptiesEveryWorkTableAndEndsTheFeed() throws Exception {
        long leaving = member();
        long staying = member();
        fixtures(leaving, "A");
        fixtures(staying, "B");
        ok(putAs(leaving, BASE + "/settings", "{\"alertsEnabled\":false}"), 200);
        ok(postAs(leaving, BASE + "/vacations", "{\"name\":\"Nghỉ đông\",\"startDate\":\"2027-02-01\","
                + "\"endDate\":\"2027-02-10\"}"), 201);
        String url = ok(postAs(leaving, BASE + "/calendar-feed", "{}"), 201).path("url").asText();
        String file = url.substring(url.lastIndexOf('/') + 1);
        jdbc.update("INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at)"
                + " VALUES (?, 'PENDING', '2026-12-10', 'INFO', NOW())", leaving);
        List<Map<String, Object>> others = rows(staying);
        for (String table : MEMBER_TABLES) {
            assertThat(count(table, leaving)).as("fixture in " + table).isPositive();
        }

        ok(deleteAs(leaving, "/api/me"), 200);
        for (String table : MEMBER_TABLES) {
            assertThat(count(table, leaving)).as(table).isZero();
        }
        assertThat(rows(staying)).isEqualTo(others);
        assertThat(status(send(HttpMethod.GET, "/api/work-calendar/" + file, null, null, false))).isEqualTo(404);
    }

    @Test
    void nothingTheModuleTellsStaffOrTheBellCarriesHoursOrMoney() throws Exception {
        long me = member();
        fixtures(me, "A");
        JsonNode summary = ok(getAs(me, BASE + "/summary"), 200);
        assertThat(moneyFields(summary)).as("summary carries no money").isEmpty();
        assertThat(summary.path("hasPlaces").asBoolean()).isTrue();
        for (JsonNode n : ok(getAs(me, "/api/me/notifications"), 200).path("items")) {
            assertThat(n.path("content").asText()).doesNotContainPattern("\\d+\\s*(giờ|phút|yên)");
        }
        List<Map<String, Object>> logs = jdbc.queryForList("SELECT description, old_value, new_value FROM activity_logs"
                + " WHERE actor_id = ? OR target_id = ?", me, me);
        for (Map<String, Object> log : logs) {
            assertThat(String.valueOf(log)).doesNotContain("111111").doesNotContain("Lương của A");
        }
    }
}
