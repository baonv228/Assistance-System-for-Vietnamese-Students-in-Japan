package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** "Ca mẫu định kỳ" (contract §6.4, D-23): templates CRUD, then PREVIEW statuses and an all-or-nothing APPLY. */
class Qa2TemplateFlowTest extends Qa2Support {

    private Map<String, Object> template(long place, String name, int[] weekdays, String start, String end, int brk,
                                         Integer night, boolean active) {
        return obj("workPlaceId", place, "name", name, "weekdays", weekdays, "start", start, "end", end,
                "breakMinutes", brk, "nightBreakMinutes", night, "active", active);
    }

    private long create(long user, Map<String, Object> body) throws Exception {
        return ok(postAs(user, BASE + "/templates", js(body)), 201).at("/template/id").asLong();
    }

    private JsonNode apply(long user, Map<String, Object> body) throws Exception {
        return ok(postAs(user, BASE + "/templates/apply", js(body)), 200);
    }

    private static Map<String, JsonNode> byKey(JsonNode items) {
        Map<String, JsonNode> out = new HashMap<>();
        items.forEach(i -> out.put(i.path("key").asText(), i));
        return out;
    }

    private static String key(long templateId, String date) {
        return templateId + ":" + date;
    }

    // ---------------------------------------------------------------- CRUD

    @Test
    void aTemplateIsSavedListedEditedAndDeleted() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        JsonNode limits = ok(getAs(me, BASE + "/templates"), 200).path("limits");
        assertThat(limits.path("max").asInt()).isEqualTo(20);
        assertThat(limits.path("nameMax").asInt()).isEqualTo(60);
        assertThat(limits.path("applyMaxDays").asInt()).isEqualTo(62);

        JsonNode saved = ok(postAs(me, BASE + "/templates", js(template(p, "  Ca tối  ", new int[]{5, 1, 3},
                "22:00", "06:00", 60, 30, true))), 201).path("template");
        assertThat(saved.path("workPlaceId").asLong()).isEqualTo(p);
        assertThat(saved.path("placeName").asText()).isEqualTo("Lawson");
        assertThat(saved.path("colorIndex").asInt()).isEqualTo(2);
        assertThat(saved.path("placeArchived").asBoolean(true)).isFalse();
        assertThat(saved.path("name").asText()).isEqualTo("Ca tối");
        assertThat(saved.path("weekdays").toString()).isEqualTo("[1,3,5]");
        assertThat(saved.path("start").asText()).isEqualTo("22:00");
        assertThat(saved.path("end").asText()).isEqualTo("06:00");
        assertThat(saved.path("crossesMidnight").asBoolean()).isTrue();
        assertThat(saved.path("breakMinutes").asInt()).isEqualTo(60);
        assertThat(saved.path("nightBreakMinutes").asInt()).isEqualTo(30);
        assertThat(saved.path("minutes").asInt()).isEqualTo(420);
        assertThat(saved.path("active").asBoolean()).isTrue();
        long id = saved.path("id").asLong();

        long second = create(me, template(p, "", new int[]{7}, "09:00", "09:00", 0, null, false));
        JsonNode list = ok(getAs(me, BASE + "/templates"), 200).path("templates");
        assertThat(list).hasSize(2);
        assertThat(list.get(0).path("id").asLong()).as("newest first").isEqualTo(second);
        assertThat(list.get(0).path("name").isNull()).as("empty name → null").isTrue();
        assertThat(list.get(0).path("minutes").asInt()).as("end == start = 24 h").isEqualTo(1440);
        assertThat(list.get(0).path("active").asBoolean(true)).isFalse();

        String same = js(template(p, "Ca tối", new int[]{1, 3, 5}, "22:00", "06:00", 60, 30, true));
        assertThat(ok(putAs(me, BASE + "/templates/" + id, same), 200).path("changed").asBoolean(true)).isFalse();
        JsonNode edited = ok(putAs(me, BASE + "/templates/" + id, js(template(p, "Ca tối", new int[]{2},
                "18:00", "22:00", 0, null, true))), 200);
        assertThat(edited.path("changed").asBoolean()).isTrue();
        assertThat(edited.at("/template/weekdays").toString()).isEqualTo("[2]");
        assertThat(edited.at("/template/crossesMidnight").asBoolean(true)).isFalse();

        assertThat(ok(deleteAs(me, BASE + "/templates/" + id), 200).path("deleted").asBoolean()).isTrue();
        ResultActions gone = putAs(me, BASE + "/templates/" + id, same);
        assertThat(status(gone)).isEqualTo(404);
        assertThat(tree(gone).path("message").asText()).isEqualTo("Không tìm thấy ca mẫu này.");
        assertThat(status(deleteAs(me, BASE + "/templates/" + id))).isEqualTo(404);
    }

    @Test
    void everyBadFieldIsNamed() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        JsonNode fields = fields(postAs(me, BASE + "/templates", js(template(p, "x".repeat(61), new int[]{},
                "25:00", "9:5", 0, null, true))));
        assertThat(fields.path("weekdays").asText()).isEqualTo("Hãy chọn ít nhất một thứ.");
        assertThat(fields.path("start").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(fields.path("end").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(fields.has("name")).isTrue();
        for (int[] days : new int[][]{{0}, {8}, {1, 9}}) {
            assertThat(fields(postAs(me, BASE + "/templates", js(template(p, null, days, "09:00", "12:00", 0, null,
                    true)))).has("weekdays")).as(java.util.Arrays.toString(days)).isTrue();
        }
        assertThat(fields(postAs(me, BASE + "/templates", js(template(p, null, new int[]{1}, "09:00", "12:00", 180,
                null, true)))).has("breakMinutes")).isTrue();
        assertThat(fields(postAs(me, BASE + "/templates", js(template(p, null, new int[]{1}, "18:00", "23:00", 90,
                70, true)))).has("nightBreakMinutes")).as("night part of 18:00–23:00 is 60").isTrue();
        assertThat(fields(postAs(me, BASE + "/templates", js(template(p, null, new int[]{1}, "09:00:00", "12:00", 0,
                null, true)))).has("start")).isTrue();

        long archived = place(me, "Đã nghỉ", null, null, null, null);
        archive(me, archived);
        assertThat(fields(postAs(me, BASE + "/templates", js(template(archived, null, new int[]{1}, "09:00",
                "12:00", 0, null, true)))).path("workPlaceId").asText()).isEqualTo("Nơi làm này đã lưu trữ.");
        assertThat(count("work_shift_templates", me)).isZero();
    }

    @Test
    void aMemberHoldsAtMostTwentyTemplates() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        for (int i = 0; i < 20; i++) {
            create(me, template(p, "Ca " + i, new int[]{1 + i % 7}, String.format("%02d:00", i), String.format("%02d:30",
                    i), 0, null, true));
        }
        assertThat(fields(postAs(me, BASE + "/templates", js(template(p, "Ca 21", new int[]{1}, "09:00", "10:00", 0,
                null, true)))).path("name").asText()).isEqualTo("Bạn có tối đa 20 ca mẫu.");
        assertThat(count("work_shift_templates", me)).isEqualTo(20);
    }

    // ---------------------------------------------------------------- apply: statuses

    /**
     * Week Mon 21 – Sun 27/12/2026. T1 Mon/Wed/Fri 18:00–22:00 at A: Mon the same shift exists (EXISTS), Wed a shift
     * 20:00–23:00 (OVERLAP, conflictShiftId), Fri OK. T2 Fri 19:00–21:00 at A overlaps T1's Friday item (OVERLAP,
     * conflictKey). T3 Tue at B, archived after a shift equal to its item was saved (PLACE_INACTIVE before EXISTS).
     * T4 Thu at C, which ended on 23/12 (PLACE_INACTIVE). T5 Sat at A, 6 shifts already that date (LIMIT). T6 Sat at D,
     * which starts on 27/12 (PLACE_INACTIVE). T7 inactive: nothing.
     */
    @Test
    void previewGivesEachItemItsStatusInTheContractsOrder() throws Exception {
        long me = member();
        long a = place(me, "A", null, null, null, null);
        long b = place(me, "B", null, null, null, null);
        long c = ok(postAs(me, BASE + "/places", js(obj("name", "C", "category", "KONBINI", "colorIndex", 4,
                "endedOn", "2026-12-23"))), 201).at("/place/id").asLong();
        long d = ok(postAs(me, BASE + "/places", js(obj("name", "D", "category", "KONBINI", "colorIndex", 5,
                "startedOn", "2026-12-27"))), 201).at("/place/id").asLong();
        long t1 = create(me, template(a, "T1", new int[]{1, 3, 5}, "18:00", "22:00", 0, null, true));
        long t2 = create(me, template(a, "T2", new int[]{5}, "19:00", "21:00", 0, null, true));
        long t3 = create(me, template(b, "T3", new int[]{2}, "10:00", "12:00", 0, null, true));
        long t4 = create(me, template(c, "T4", new int[]{4}, "10:00", "12:00", 0, null, true));
        long t5 = create(me, template(a, "T5", new int[]{6}, "10:00", "11:00", 0, null, true));
        long t6 = create(me, template(d, "T6", new int[]{6}, "15:00", "16:00", 0, null, true));
        long t7 = create(me, template(a, "T7", new int[]{7}, "10:00", "11:00", 0, null, false));

        long exists = planned(me, a, LocalDateTime.of(2026, 12, 21, 18, 0), LocalDateTime.of(2026, 12, 21, 22, 0), 0);
        long blocker = planned(me, b, LocalDateTime.of(2026, 12, 23, 20, 0), LocalDateTime.of(2026, 12, 23, 23, 0), 0);
        planned(me, b, LocalDateTime.of(2026, 12, 22, 10, 0), LocalDateTime.of(2026, 12, 22, 12, 0), 0);
        archive(me, b);
        for (int h = 1; h <= 6; h++) {
            planned(me, a, LocalDateTime.of(2026, 12, 26, h, 0), LocalDateTime.of(2026, 12, 26, h, 30), 0);
        }

        JsonNode preview = apply(me, obj("from", "2026-12-21", "to", "2026-12-27", "templateIds", null,
                "mode", "PREVIEW"));
        assertThat(preview.path("from").asText()).isEqualTo("2026-12-21");
        assertThat(preview.path("to").asText()).isEqualTo("2026-12-27");
        Map<String, JsonNode> items = byKey(preview.path("items"));
        assertThat(items.keySet()).as(preview.path("items").toString()).containsExactlyInAnyOrder(
                key(t1, "2026-12-21"), key(t1, "2026-12-23"), key(t1, "2026-12-25"), key(t2, "2026-12-25"),
                key(t3, "2026-12-22"), key(t4, "2026-12-24"), key(t5, "2026-12-26"), key(t6, "2026-12-26"));
        assertThat(items.get(key(t1, "2026-12-21")).path("status").asText()).isEqualTo("EXISTS");
        JsonNode overlap = items.get(key(t1, "2026-12-23"));
        assertThat(overlap.path("status").asText()).isEqualTo("OVERLAP");
        assertThat(overlap.path("conflictShiftId").asLong()).isEqualTo(blocker);
        JsonNode friday = items.get(key(t1, "2026-12-25"));
        assertThat(friday.path("status").asText()).isEqualTo("OK");
        assertThat(friday.path("templateId").asLong()).isEqualTo(t1);
        assertThat(friday.path("templateName").asText()).isEqualTo("T1");
        assertThat(friday.path("workPlaceId").asLong()).isEqualTo(a);
        assertThat(friday.path("placeName").asText()).isEqualTo("A");
        assertThat(friday.path("date").asText()).isEqualTo("2026-12-25");
        assertThat(friday.path("start").asText()).isEqualTo("2026-12-25T18:00");
        assertThat(friday.path("end").asText()).isEqualTo("2026-12-25T22:00");
        assertThat(friday.path("minutes").asInt()).isEqualTo(240);
        JsonNode second = items.get(key(t2, "2026-12-25"));
        assertThat(second.path("status").asText()).isEqualTo("OVERLAP");
        assertThat(second.path("conflictKey").asText()).isEqualTo(key(t1, "2026-12-25"));
        assertThat(items.get(key(t3, "2026-12-22")).path("status").asText()).isEqualTo("PLACE_INACTIVE");
        assertThat(items.get(key(t4, "2026-12-24")).path("status").asText()).isEqualTo("PLACE_INACTIVE");
        assertThat(items.get(key(t5, "2026-12-26")).path("status").asText()).isEqualTo("LIMIT");
        assertThat(items.get(key(t6, "2026-12-26")).path("status").asText()).isEqualTo("PLACE_INACTIVE");
        assertThat(preview.path("previewToken").asText()).isNotBlank();
        assertThat(preview.path("needsConfirmation").asBoolean(true)).isFalse();
        // sorted by start
        List<String> starts = new ArrayList<>();
        preview.path("items").forEach(i -> starts.add(i.path("start").asText()));
        assertThat(starts).isSorted();
        assertThat(exists).isPositive();
        assertThat(t7).isPositive();

        // only the named templates
        JsonNode one = apply(me, obj("from", "2026-12-21", "to", "2026-12-27", "templateIds", new long[]{t2},
                "mode", "PREVIEW"));
        assertThat(one.path("items")).hasSize(1);
        assertThat(one.at("/items/0/status").asText()).as("alone it is OK").isEqualTo("OK");
    }

    @Test
    void aNightTemplateEndsOnTheNextDate() throws Exception {
        long me = member();
        long p = place(me, "Izakaya", null, null, null, null);
        long t = create(me, template(p, "Đêm", new int[]{1}, "22:00", "06:00", 60, 30, true));
        JsonNode item = apply(me, obj("from", "2026-12-21", "to", "2026-12-21", "mode", "PREVIEW")).at("/items/0");
        assertThat(item.path("key").asText()).isEqualTo(key(t, "2026-12-21"));
        assertThat(item.path("start").asText()).isEqualTo("2026-12-21T22:00");
        assertThat(item.path("end").asText()).isEqualTo("2026-12-22T06:00");
        assertThat(item.path("breakMinutes").asInt()).isEqualTo(60);
        assertThat(item.path("nightBreakMinutes").asInt()).isEqualTo(30);
        assertThat(item.path("minutes").asInt()).isEqualTo(420);
    }

    @Test
    void theRangeIsCheckedBeforeAnything() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        create(me, template(p, null, new int[]{1, 2, 3, 4, 5, 6, 7}, "09:00", "10:00", 0, null, true));
        Object[][] bad = {
                {"2026-12-28", "2026-12-21"},             // from after to
                {"2026-12-21", "2027-02-21"},             // 63 dates
                {"2026-11-14", "2026-11-20"},             // before today − 31
                {"2027-12-10", "2027-12-17"},             // after today + 1 year
                {"2026-12-21", "21/12/2026"},
        };
        for (Object[] r : bad) {
            JsonNode fields = fields(postAs(me, BASE + "/templates/apply", js(obj("from", r[0], "to", r[1],
                    "mode", "PREVIEW"))));
            assertThat(fields.has("from") || fields.has("to")).as(r[0] + " → " + r[1] + ": " + fields).isTrue();
        }
        assertThat(apply(me, obj("from", "2026-11-15", "to", "2027-01-15", "mode", "PREVIEW")).path("items"))
                .as("62 dates from today − 31").hasSize(62);
        assertThat(apply(me, obj("from", "2027-12-16", "to", "2027-12-16", "mode", "PREVIEW")).path("items"))
                .hasSize(1);
    }

    // ---------------------------------------------------------------- apply: APPLY

    @Test
    void applyCreatesTheSelectedItemsAllOrNothing() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        long t = create(me, template(p, "Sáng", new int[]{1, 2, 3}, "09:00", "12:00", 0, null, true));
        planned(me, p, LocalDateTime.of(2026, 12, 21, 9, 0), LocalDateTime.of(2026, 12, 21, 12, 0), 0);
        JsonNode preview = apply(me, obj("from", "2026-12-21", "to", "2026-12-27", "mode", "PREVIEW"));
        String token = preview.path("previewToken").asText();
        int before = count("work_shifts", me);

        // wrong token, a key that is not OK, an empty selection: nothing is written
        conflict(postAs(me, BASE + "/templates/apply", js(obj("from", "2026-12-21", "to", "2026-12-27",
                "mode", "APPLY", "previewToken", token + "x", "selected", List.of(key(t, "2026-12-22"))))), "WMSG-08");
        conflict(postAs(me, BASE + "/templates/apply", js(obj("from", "2026-12-21", "to", "2026-12-27",
                "mode", "APPLY", "previewToken", token, "selected", List.of(key(t, "2026-12-22"),
                        key(t, "2026-12-21"))))), "WMSG-08");
        assertThat(fields(postAs(me, BASE + "/templates/apply", js(obj("from", "2026-12-21", "to", "2026-12-27",
                "mode", "APPLY", "previewToken", token, "selected", List.of())))).has("selected")).isTrue();
        assertThat(count("work_shifts", me)).isEqualTo(before);

        JsonNode applied = apply(me, obj("from", "2026-12-21", "to", "2026-12-27", "mode", "APPLY",
                "previewToken", token, "selected", List.of(key(t, "2026-12-22"), key(t, "2026-12-23"))));
        assertThat(applied.path("created").asInt()).isEqualTo(2);
        assertThat(applied.path("shifts")).hasSize(2);
        for (JsonNode s : applied.path("shifts")) {
            assertThat(s.path("templateId").asLong()).isEqualTo(t);
            assertThat(s.path("status").asText()).isEqualTo("PLANNED");
            assertThat(s.path("workPlaceId").asLong()).isEqualTo(p);
        }
        assertThat(count("work_shifts", me)).isEqualTo(before + 2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND template_id = ?",
                Integer.class, me, t)).isEqualTo(2);

        // the schedule changed since the preview: refused
        JsonNode again = apply(me, obj("from", "2026-12-28", "to", "2027-01-03", "mode", "PREVIEW"));
        planned(me, p, LocalDateTime.of(2027, 1, 4, 15, 0), LocalDateTime.of(2027, 1, 4, 16, 0), 0);  // to + 1
        conflict(postAs(me, BASE + "/templates/apply", js(obj("from", "2026-12-28", "to", "2027-01-03",
                "mode", "APPLY", "previewToken", again.path("previewToken").asText(),
                "selected", List.of(key(t, "2026-12-28"))))), "WMSG-08");

        // deleting the template keeps the shifts it made, with their template id
        ok(deleteAs(me, BASE + "/templates/" + t), 200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND template_id = ?",
                Integer.class, me, t)).isEqualTo(2);
    }

    /** Seven 5-hour days in one week are 35 hours: the save asks first (409 WMSG-05), then goes through with the token. */
    @Test
    void applyPastTheLimitAsksForConfirmation() throws Exception {
        long me = member();
        long p = place(me, "Kho", null, null, null, null);
        long t = create(me, template(p, "Cả tuần", new int[]{1, 2, 3, 4, 5, 6, 7}, "08:00", "13:00", 0, null, true));
        JsonNode preview = apply(me, obj("from", "2026-12-21", "to", "2026-12-27", "mode", "PREVIEW"));
        assertThat(preview.path("needsConfirmation").asBoolean()).as(preview.toString()).isTrue();
        assertThat(preview.path("confirmToken").asText()).isNotBlank();
        assertThat(warnings(preview.path("warnings"), "TERM_WEEK").stream()
                .anyMatch(w -> "LIMIT_EXCEEDED".equals(w.path("severity").asText()))).isTrue();
        List<String> keys = new ArrayList<>();
        preview.path("items").forEach(i -> keys.add(i.path("key").asText()));
        assertThat(keys).hasSize(7);

        Map<String, Object> body = obj("from", "2026-12-21", "to", "2026-12-27", "mode", "APPLY",
                "previewToken", preview.path("previewToken").asText(), "selected", keys);
        JsonNode ask = conflict(postAs(me, BASE + "/templates/apply", js(body)), "WMSG-05");
        String confirm = ask.at("/data/confirmToken").asText();
        assertThat(confirm).isNotBlank();
        assertThat(ask.at("/data/warnings").isArray()).isTrue();
        assertThat(count("work_shifts", me)).isZero();

        body.put("confirmToken", confirm);
        JsonNode applied = apply(me, body);
        assertThat(applied.path("created").asInt()).isEqualTo(7);
        assertThat(count("work_shifts", me)).isEqualTo(7);
        assertThat(LocalDate.parse(applied.at("/shifts/0/start").asText().substring(0, 10)))
                .isEqualTo(LocalDate.of(2026, 12, 21));
    }
}
