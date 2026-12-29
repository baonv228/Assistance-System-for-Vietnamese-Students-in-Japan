package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The module with the real rule engine and wording of the core agent (BR-W04 … BR-W07, BR-W14, contract §5): asking
 * for confirmation (also when copying a week), the confirm token, the overview's numbers, the simulation and the
 * Vietnamese wording. The other flow tests check shapes and checks of the module; they hold with any rule outcome,
 * except the 24-hour shift of WorkShiftFlowTest, whose warnings are the rules'.
 * <p>
 * The "40-hour week": Monday 21 – Thursday 24/12/2026, 7 hours a day (28 hours, the limit reached), then Friday 8 hours
 * (36 hours: over, asks), then Saturday 4 hours (40 hours: further over, asks again with a new token).
 */
class WorkRulesFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    private long[] twentyEightHours(long me, long place) throws Exception {
        long[] ids = new long[4];
        for (int i = 0; i < 4; i++) {
            String day = "2026-12-%02d".formatted(21 + i);
            ResultActions saved = postAs(me, BASE + "/shifts", shiftJson(place, day + "T09:00", day + "T16:00", 0,
                    false, null));
            assertThat(status(saved)).as(day + " " + body(saved)).isEqualTo(201);
            ids[i] = tree(saved).at("/data/shift/id").asLong();
        }
        return ids;
    }

    @Test
    void goingOverTheLimitAsksAndTheTokenFollowsTheSchedule() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        twentyEightHours(me, lawson);

        String friday = shiftJson(lawson, "2026-12-25T09:00", "2026-12-25T17:00", 0, false, null);
        ResultActions asked = postAs(me, BASE + "/shifts", friday);
        assertThat(status(asked)).as(body(asked)).isEqualTo(409);
        JsonNode answer = tree(asked);
        assertThat(answer.at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(answer.get("message").asText()).startsWith("Tổng giờ dự kiến của 7 ngày").endsWith(" Bạn vẫn muốn lưu?");
        String token = answer.at("/data/confirmToken").asText();
        assertThat(token).matches("[0-9a-f]{64}");
        JsonNode first = answer.at("/data/warnings/0");
        assertThat(first.get("ruleCode").asText()).isEqualTo("TERM_WEEK");
        assertThat(first.get("severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(first.get("forecastMinutes").asInt()).isEqualTo(2160);
        assertThat(first.get("limitMinutes").asInt()).isEqualTo(1680);
        for (JsonNode warning : answer.at("/data/warnings")) {
            assertThat(warning.get("severity").asText()).isNotEqualTo("INFO");
            for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
                assertThat(warning.get("message").asText().toLowerCase()).doesNotContain(phrase);
            }
        }
        assertThat(count("work_shifts", me)).isEqualTo(4);

        ResultActions saved = postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-25T09:00", "2026-12-25T17:00",
                0, false, token));
        assertThat(status(saved)).as(body(saved)).isEqualTo(201);
        assertThat(tree(saved).at("/data/warnings/0/severity").asText()).isEqualTo("LIMIT_EXCEEDED");

        // Saturday: further over, a new token; the old one no longer fits
        ResultActions again = postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-26T09:00", "2026-12-26T13:00",
                0, false, token));
        assertThat(status(again)).isEqualTo(409);
        String newToken = tree(again).at("/data/confirmToken").asText();
        assertThat(newToken).isNotEqualTo(token);
        assertThat(status(postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-26T09:00", "2026-12-26T13:00", 0,
                false, newToken)))).isEqualTo(201);

        // The 40-hour week in the overview
        JsonNode overview = tree(getAs(me, BASE + "/overview?date=2026-12-23")).get("data");
        assertThat(overview.get("status").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(overview.at("/days/0/plannedMinutes").asInt()).isEqualTo(420);
        assertThat(overview.at("/days/0/forecastMinutes").asInt()).isEqualTo(420);
        assertThat(overview.at("/days/0/capacityMinutes").asInt()).isZero();
        assertThat(overview.at("/weekTotals/forecastMinutes").asInt()).isEqualTo(2400);
        assertThat(overview.at("/weekTotals/plannedMinutes").asInt()).isEqualTo(2400);
        assertThat(overview.at("/warnings/0/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        // This week (14–20/12) holds nothing yet: the whole limit is free on Monday 14
        JsonNode thisWeek = tree(getAs(me, BASE + "/overview")).get("data");
        assertThat(thisWeek.at("/days/0/capacityMinutes").asInt()).isEqualTo(1680);
        assertThat(thisWeek.at("/current/rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(thisWeek.at("/current/to").asText()).isEqualTo("2026-12-16");
    }

    @Test
    void lessWorkNeverAsks() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long[] ids = twentyEightHours(me, lawson);
        String token = tree(postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-25T09:00", "2026-12-25T17:00", 0,
                false, null))).at("/data/confirmToken").asText();
        long friday = tree(postAs(me, BASE + "/shifts", shiftJson(lawson, "2026-12-25T09:00", "2026-12-25T17:00", 0,
                false, token))).at("/data/shift/id").asLong();

        // Shorter: no question
        assertThat(status(putAs(me, BASE + "/shifts/" + friday, shiftJson(lawson, "2026-12-25T09:00",
                "2026-12-25T16:00", 0, false, null)))).isEqualTo(200);
        assertThat(status(postAs(me, BASE + "/shifts/" + friday + "/cancel", null))).isEqualTo(200);
        assertThat(status(deleteAs(me, BASE + "/shifts/" + ids[0]))).isEqualTo(200);
    }

    @Test
    void removingAVacationCanAsk() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long vacation = tree(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ xuân\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-14\"}"))
                .at("/data/vacation/id").asLong();
        for (int i = 0; i < 5; i++) {
            String day = "2027-02-%02d".formatted(1 + i);
            assertThat(status(postAs(me, BASE + "/shifts", shiftJson(lawson, day + "T09:00", day + "T15:00", 0,
                    false, null)))).as(day).isEqualTo(201);
        }
        ResultActions asked = deleteAs(me, BASE + "/vacations/" + vacation);
        assertThat(status(asked)).isEqualTo(409);
        assertThat(tree(asked).at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(tree(asked).get("message").asText()).startsWith("Tổng giờ dự kiến của 7 ngày")
                .endsWith(" Bạn vẫn muốn xóa kỳ nghỉ này?").doesNotContain("lưu");
        String token = tree(asked).at("/data/confirmToken").asText();
        assertThat(count("work_vacations", me)).isEqualTo(1);

        // Shortening it to leave those dates out is a save, and asks as one
        ResultActions shortened = putAs(me, BASE + "/vacations/" + vacation,
                "{\"name\":\"Nghỉ xuân\",\"startDate\":\"2027-02-10\",\"endDate\":\"2027-02-14\"}");
        assertThat(status(shortened)).isEqualTo(409);
        assertThat(tree(shortened).get("message").asText()).endsWith(" Bạn vẫn muốn lưu?");
        assertThat(status(deleteAs(me, BASE + "/vacations/" + vacation + "?confirmToken=" + token))).isEqualTo(200);
        assertThat(count("work_vacations", me)).isZero();
    }

    @Test
    void checkingShowsBeforeAfterAndWhatIsLeft() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        twentyEightHours(me, lawson);
        JsonNode data = tree(postAs(me, BASE + "/shifts/check", shiftJson(lawson, "2026-12-25T09:00",
                "2026-12-25T13:00", 0, false, null))).get("data");
        assertThat(data.get("blocking")).isEmpty();
        assertThat(data.at("/before/severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(1920);
        assertThat(data.get("needsConfirmation").asBoolean()).isTrue();
        assertThat(data.get("maxAdditionalMinutes").asInt()).isZero();
        assertThat(data.get("maxAdditionalDate").asText()).isEqualTo("2026-12-25");
    }

    @Test
    void aProhibitedPlaceCarriesTheRuleWarning() throws Exception {
        long me = member();
        ResultActions asked = postAs(me, BASE + "/places", "{\"name\":\"Bar X\",\"category\":\"NIGHTCLUB\"}");
        assertThat(status(asked)).isEqualTo(409);
        JsonNode warning = tree(asked).at("/data/warnings/0");
        assertThat(warning.get("ruleCode").asText()).isEqualTo("PROHIBITED_WORKPLACE");
        assertThat(warning.get("message").asText()).startsWith("“Bar X” thuộc loại “");
        // The question is the rule's own sentence
        assertThat(tree(asked).get("message").asText()).isEqualTo(warning.get("message").asText() + " Bạn vẫn muốn lưu?");
        for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
            assertThat(tree(asked).get("message").asText().toLowerCase()).doesNotContain(phrase);
        }
        String token = tree(asked).at("/data/confirmToken").asText();
        ResultActions saved = postAs(me, BASE + "/places",
                "{\"name\":\"Bar X\",\"category\":\"NIGHTCLUB\",\"confirmToken\":\"" + token + "\"}");
        assertThat(status(saved)).as(body(saved)).isEqualTo(201);
        assertThat(tree(saved).at("/data/warnings/0/ruleCode").asText()).isEqualTo("PROHIBITED_WORKPLACE");
    }

    @Test
    void copyingAHeavyWeekAsksAndTheWarningsNameTheCopies() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long[] sources = twentyEightHours(me, lawson);
        // Friday 1/1 of the target week already holds 4 hours: the copies (28 hours) make 32 in 26/12–1/1
        assertThat(status(postAs(me, BASE + "/shifts", shiftJson(lawson, "2027-01-01T09:00", "2027-01-01T13:00", 0,
                false, null)))).isEqualTo(201);

        JsonNode preview = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-28\",\"mode\":\"PREVIEW\"}")).get("data");
        assertThat(preview.get("needsConfirmation").asBoolean()).isTrue();
        List<String> codes = new ArrayList<>();
        preview.get("warnings").forEach(w -> codes.add(w.get("code").asText()));
        assertThat(codes).contains("TERM_WEEK_EXCEEDED");
        String previewToken = preview.get("previewToken").asText();
        int before = count("work_shifts", me);

        ResultActions asked = postAs(me, BASE + "/shifts/copy-week", copyAll(previewToken, null, sources));
        assertThat(status(asked)).as(body(asked)).isEqualTo(409);
        assertThat(tree(asked).at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(tree(asked).get("message").asText()).startsWith("Tổng giờ dự kiến của 7 ngày")
                .endsWith(" Bạn vẫn muốn lưu?");
        assertThat(tree(asked).at("/data/warnings/0/forecastMinutes").asInt()).isEqualTo(1920);
        String confirmToken = tree(asked).at("/data/confirmToken").asText();
        assertThat(count("work_shifts", me)).isEqualTo(before);

        ResultActions applied = postAs(me, BASE + "/shifts/copy-week", copyAll(previewToken, confirmToken, sources));
        assertThat(status(applied)).as(body(applied)).isEqualTo(200);
        JsonNode data = tree(applied).get("data");
        assertThat(data.get("created").asInt()).isEqualTo(4);
        List<Long> created = new ArrayList<>();
        data.get("shifts").forEach(s -> created.add(s.get("id").asLong()));
        // 7 hours without a break: one LABOR_BREAK note per copy, naming the saved copy (never the simulated 0)
        List<Long> named = new ArrayList<>();
        for (JsonNode w : data.get("warnings")) {
            if ("LABOR_BREAK_INFO".equals(w.get("code").asText())) {
                named.add(w.get("shiftId").asLong());
            }
        }
        assertThat(named).containsExactlyInAnyOrderElementsOf(created);
    }

    @Test
    void twoCopiesOnOneDateEachKeepTheirBreakReminder() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        // Monday 21/12: two 7-hour shifts without a break, one at each place
        long morning = shift(me, lawson, "2026-12-21T06:00", "2026-12-21T13:00");
        long evening = shift(me, family, "2026-12-21T14:00", "2026-12-21T21:00");

        JsonNode preview = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-28\",\"mode\":\"PREVIEW\"}")).get("data");
        assertThat(preview.at("/items/0/sourceShiftId").asLong()).isEqualTo(morning);
        assertThat(preview.at("/items/1/sourceShiftId").asLong()).isEqualTo(evening);
        // Both copies are listed: −k is the k-th item
        Map<Long, String> breaks = new HashMap<>();
        for (JsonNode w : preview.get("warnings")) {
            if ("LABOR_BREAK_INFO".equals(w.get("code").asText())) {
                breaks.put(w.get("shiftId").asLong(), w.get("message").asText());
            }
        }
        assertThat(breaks).containsOnlyKeys(-1L, -2L);
        assertThat(breaks.get(-1L)).startsWith("Ca 28/12 06:00");
        assertThat(breaks.get(-2L)).startsWith("Ca 28/12 14:00");

        ResultActions applied = postAs(me, BASE + "/shifts/copy-week",
                copyAll(preview.get("previewToken").asText(), null, morning, evening));
        assertThat(status(applied)).as(body(applied)).isEqualTo(200);
        List<Long> created = new ArrayList<>();
        tree(applied).at("/data/shifts").forEach(s -> created.add(s.get("id").asLong()));
        List<Long> named = new ArrayList<>();
        tree(applied).at("/data/warnings").forEach(w -> {
            if ("LABOR_BREAK_INFO".equals(w.get("code").asText())) {
                named.add(w.get("shiftId").asLong());
            }
        });
        assertThat(named).hasSize(2).containsExactlyInAnyOrderElementsOf(created);
    }

    private static String copyAll(String previewToken, String confirmToken, long... ids) {
        StringBuilder list = new StringBuilder();
        for (long id : ids) {
            list.append(list.isEmpty() ? "" : ",").append(id);
        }
        return "{\"weekStart\":\"2026-12-28\",\"mode\":\"APPLY\",\"sourceShiftIds\":[" + list + "],\"previewToken\":\""
                + previewToken + "\"" + (confirmToken == null ? "" : ",\"confirmToken\":\"" + confirmToken + "\"")
                + "}";
    }

    @Test
    void datesAndDurationsAreWrittenTheVietnameseWay() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        shift(me, lawson, "2026-12-15T18:00", "2026-12-15T22:15", 0, true);
        JsonNode weeks = tree(getAs(me, BASE + "/statistics")).get("data");
        assertThat(weeks.at("/buckets/11/label").asText()).isEqualTo("14–20/12");
        assertThat(weeks.at("/buckets/11/actualMinutes").asInt()).isEqualTo(255);
        assertThat(weeks.at("/totals/actualMinutes").asInt()).isEqualTo(255);

        byte[] file = getAs(me, BASE + "/export?from=2026-12-01&to=2026-12-31").andReturn().getResponse()
                .getContentAsByteArray();
        String text = new String(file, 3, file.length - 3, StandardCharsets.UTF_8);
        assertThat(text).contains("\"4:15\",\"255\",\"Đã làm\"");

        postAs(me, BASE + "/vacations", "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-21\",\"endDate\":\"2027-01-05\"}");
        ResultActions overlap = postAs(me, BASE + "/vacations",
                "{\"name\":\"Tết\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-10\"}");
        assertThat(tree(overlap).get("message").asText())
                .isEqualTo("Kỳ nghỉ này trùng với kỳ nghỉ “Nghỉ đông” (21/12/2026–05/01/2027).");
    }
}
