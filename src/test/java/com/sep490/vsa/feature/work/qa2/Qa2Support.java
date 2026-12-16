package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkTestSupport;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import jakarta.servlet.http.Cookie;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Helpers of the independent QA tests of "Sổ làm thêm" Phase 1b–3 (contract
 * docs/contribution/so-lam-them-hop-dong-phase-2-3.md). Black box: everything goes through the HTTP API of the
 * contract, except fixtures the API cannot make (staff rows, old marks) and the regulatory rows a test adds and
 * removes itself. Same Spring context, database and clean-up as the module's own flow tests (WorkTestSupport).
 */
public abstract class Qa2Support extends WorkTestSupport {

    static final String BASE = "/api/me/work";
    static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm");
    static final String TOKYO = "13";
    static final String MHLW_FY2026 = "https://www.mhlw.go.jp/content/11200000/001753404.pdf";
    static final String MHLW_FY2025 = "https://www.mhlw.go.jp/content/11200000/001756130.xlsx";
    static final String LABOR_ACT_URL = "https://laws.e-gov.go.jp/law/322AC0000000049";

    /** Phrases no text of the module may hold (BR-W15, contract §0.8). */
    static final List<String> BANNED;

    static {
        List<String> banned = new ArrayList<>(WorkWarnings.FORBIDDEN_PHRASES);
        banned.add("miễn thuế");
        banned.add("không phải nộp thuế");
        BANNED = List.copyOf(banned);
    }

    static String at(LocalDateTime time) {
        return time.format(MINUTE);
    }

    static String at(LocalDate day, int hour, int minute) {
        return at(day.atTime(hour, minute));
    }

    /** An ordered JSON object with nulls kept: obj("a", 1, "b", null). */
    static Map<String, Object> obj(Object... keyValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            out.put((String) keyValues[i], keyValues[i + 1]);
        }
        return out;
    }

    String js(Object value) throws Exception {
        return json.writeValueAsString(value);
    }

    // ---------------------------------------------------------------- raw requests

    ResultActions send(HttpMethod method, String url, String body, MockHttpSession session, boolean csrf)
            throws Exception {
        MockHttpServletRequestBuilder builder = request(method, url);
        if (session != null) {
            builder.session(session);
        }
        if (csrf) {
            builder.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        }
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(builder);
    }

    /** The data of a 2xx answer with the expected status; fails with the body otherwise. */
    JsonNode ok(ResultActions result, int expected) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(expected);
        JsonNode node = tree(result);
        assertNoBannedText(node);
        return node.get("data");
    }

    /** The field errors of a 400 answer. */
    JsonNode fields(ResultActions result) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(400);
        return tree(result).path("data");
    }

    /** The data of a 409 answer with the given code. */
    JsonNode conflict(ResultActions result, String code) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(409);
        JsonNode node = tree(result);
        assertThat(node.at("/data/code").asText()).as(body(result)).isEqualTo(code);
        return node;
    }

    // ---------------------------------------------------------------- places and wages

    /** A KONBINI place; prefecture and wage optional (wage = first version "từ đầu", contract §6.1). */
    long place(long user, String name, String prefecture, Integer wage, Integer nightPct, Integer transport)
            throws Exception {
        Map<String, Object> body = obj("name", name, "category", "KONBINI", "colorIndex", 2);
        if (prefecture != null) {
            body.put("prefectureCode", prefecture);
        }
        if (wage != null) {
            Map<String, Object> w = obj("hourlyWageYen", wage);
            if (nightPct != null) {
                w.put("nightPremiumPct", nightPct);
            }
            if (transport != null) {
                w.put("transportYenPerDay", transport);
            }
            body.put("wage", w);
        }
        ResultActions result = postAs(user, BASE + "/places", js(body));
        return ok(result, 201).at("/place/id").asLong();
    }

    long placeWithWage(long user, String name, int wage) throws Exception {
        return place(user, name, null, wage, null, null);
    }

    /** POST a wage version; effectiveFrom null = "từ đầu". Its id. */
    long addWage(long user, long place, LocalDate from, int wage, Integer nightPct, Integer transport)
            throws Exception {
        Map<String, Object> body = obj("effectiveFrom", from == null ? null : from.toString(), "hourlyWageYen", wage);
        if (nightPct != null) {
            body.put("nightPremiumPct", nightPct);
        }
        if (transport != null) {
            body.put("transportYenPerDay", transport);
        }
        return ok(postAs(user, BASE + "/places/" + place + "/wages", js(body)), 201).at("/wage/id").asLong();
    }

    JsonNode wages(long user, long place) throws Exception {
        return ok(getAs(user, BASE + "/places/" + place + "/wages"), 200);
    }

    void archive(long user, long place) throws Exception {
        ok(putAs(user, BASE + "/places/" + place + "/archived", "{\"archived\":true}"), 200);
    }

    // ---------------------------------------------------------------- shifts

    String shiftBody(long place, LocalDateTime start, LocalDateTime end, int breakMinutes, Integer nightBreak,
                     boolean completed, String note, String confirmToken) throws Exception {
        Map<String, Object> body = obj("workPlaceId", place, "start", at(start), "end", at(end),
                "breakMinutes", breakMinutes, "completed", completed);
        if (nightBreak != null) {
            body.put("nightBreakMinutes", nightBreak);
        }
        if (note != null) {
            body.put("note", note);
        }
        if (confirmToken != null) {
            body.put("confirmToken", confirmToken);
        }
        return js(body);
    }

    /** POST a shift; a 409 WMSG-05 is confirmed with its token ("Vẫn lưu"). The answer's data. */
    JsonNode saveShift(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes,
                       Integer nightBreak, boolean completed, String note) throws Exception {
        ResultActions first = postAs(user, BASE + "/shifts",
                shiftBody(place, start, end, breakMinutes, nightBreak, completed, note, null));
        JsonNode answer = tree(first);
        if (status(first) == 409 && "WMSG-05".equals(answer.at("/data/code").asText())) {
            first = postAs(user, BASE + "/shifts", shiftBody(place, start, end, breakMinutes, nightBreak, completed,
                    note, answer.at("/data/confirmToken").asText()));
        }
        return ok(first, 201);
    }

    /** A COMPLETED shift (past) without night break; its id. */
    long done(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes) throws Exception {
        return saveShift(user, place, start, end, breakMinutes, null, true, null).at("/shift/id").asLong();
    }

    /** A PLANNED shift; its id. */
    long planned(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes) throws Exception {
        return saveShift(user, place, start, end, breakMinutes, null, false, null).at("/shift/id").asLong();
    }

    // ---------------------------------------------------------------- income

    JsonNode income(long user, Integer year) throws Exception {
        return ok(getAs(user, BASE + "/income" + (year == null ? "" : "?year=" + year)), 200);
    }

    static JsonNode month(JsonNode income, String month) {
        for (JsonNode m : income.path("months")) {
            if (month.equals(m.path("month").asText())) {
                return m;
            }
        }
        throw new AssertionError("no month " + month + " in " + income.path("months"));
    }

    static JsonNode byPlace(JsonNode income, long placeId) {
        for (JsonNode p : income.path("byPlace")) {
            if (p.path("workPlaceId").asLong() == placeId) {
                return p;
            }
        }
        throw new AssertionError("no place " + placeId + " in " + income.path("byPlace"));
    }

    static List<JsonNode> notices(JsonNode list, String code) {
        List<JsonNode> out = new ArrayList<>();
        list.forEach(n -> {
            if (code.equals(n.path("code").asText())) {
                out.add(n);
            }
        });
        return out;
    }

    static List<JsonNode> warnings(JsonNode list, String code) {
        List<JsonNode> out = new ArrayList<>();
        list.forEach(n -> {
            if (code.equals(n.path("code").asText()) || code.equals(n.path("ruleCode").asText())) {
                out.add(n);
            }
        });
        return out;
    }

    /** Money object check: the twelve numbers of contract §6.3 "Money". */
    static void assertMoney(JsonNode money, long base, long night, long overtime, long transport) {
        assertThat(money.path("baseYen").asLong()).as("baseYen of " + money).isEqualTo(base);
        assertThat(money.path("nightYen").asLong()).as("nightYen of " + money).isEqualTo(night);
        assertThat(money.path("overtimeYen").asLong()).as("overtimeYen of " + money).isEqualTo(overtime);
        assertThat(money.path("transportYen").asLong()).as("transportYen of " + money).isEqualTo(transport);
        assertThat(money.has("grossYen")).as("grossYen in " + money).isTrue();
        assertThat(money.path("grossYen").asLong()).as("grossYen of " + money)
                .isEqualTo(base + night + overtime + transport);
    }

    // ---------------------------------------------------------------- wording (BR-W15, contract §0.8)

    /** Every text value anywhere in the answer is free of the banned phrases (case-insensitive). */
    static void assertNoBannedText(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            String text = node.asText().toLowerCase(Locale.ROOT);
            for (String phrase : BANNED) {
                assertThat(text).as("banned phrase in: " + node.asText()).doesNotContain(phrase);
            }
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                assertNoBannedText(fields.next().getValue());
            }
        } else if (node.isArray()) {
            node.forEach(Qa2Support::assertNoBannedText);
        }
    }

    /** Every field name ending in "Yen" anywhere in the answer (to prove an answer carries no money). */
    static List<String> moneyFields(JsonNode node) {
        List<String> out = new ArrayList<>();
        collectMoney(node, "", out);
        return out;
    }

    private static void collectMoney(JsonNode node, String path, List<String> out) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> f = fields.next();
                if (f.getKey().toLowerCase(Locale.ROOT).contains("yen")
                        || f.getKey().toLowerCase(Locale.ROOT).contains("wage")) {
                    out.add(path + "/" + f.getKey());
                }
                collectMoney(f.getValue(), path + "/" + f.getKey(), out);
            }
        } else if (node.isArray()) {
            int i = 0;
            for (JsonNode n : node) {
                collectMoney(n, path + "/" + i++, out);
            }
        }
    }
}
