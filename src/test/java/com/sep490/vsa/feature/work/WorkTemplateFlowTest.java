package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * "Ca mẫu định kỳ" (contract §6.4, D-23): templates CRUD with every field error at once, and "Áp dụng ca mẫu"
 * PREVIEW / APPLY with the item statuses, the preview token (WMSG-08), the limit confirmation (WMSG-05), shifts made as
 * PLANNED with their template, and nobody but the owner.
 */
class WorkTemplateFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String TEMPLATES = BASE + "/templates";
    private static final String APPLY = TEMPLATES + "/apply";
    /** The Monday after the test week: 2026-12-21 … 2026-12-27. */
    private static final LocalDate NEXT_MONDAY = LocalDate.of(2026, 12, 21);

    @Autowired
    private WorkController controller;

    private long template(long me, long placeId, String weekdays, String start, String end, int breakMinutes)
            throws Exception {
        ResultActions created = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":%s,"start":"%s","end":"%s","breakMinutes":%d}"""
                .formatted(placeId, weekdays, start, end, breakMinutes));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/template/id").asLong();
    }

    private JsonNode preview(long me, String from, String to) throws Exception {
        ResultActions preview = postAs(me, APPLY, """
                {"mode":"PREVIEW","from":"%s","to":"%s"}""".formatted(from, to));
        assertThat(status(preview)).as(body(preview)).isEqualTo(200);
        return tree(preview).get("data");
    }

    private ResultActions apply(long me, String from, String to, String previewToken, List<String> keys,
                                String confirmToken) throws Exception {
        return postAs(me, APPLY, """
                {"mode":"APPLY","from":"%s","to":"%s","previewToken":"%s","selected":%s%s}""".formatted(from, to,
                previewToken, json.writeValueAsString(keys),
                confirmToken == null ? "" : ",\"confirmToken\":\"" + confirmToken + "\""));
    }

    private static Map<String, JsonNode> byKey(JsonNode items) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        items.forEach(item -> out.put(item.get("key").asText(), item));
        return out;
    }

    // ---------------------------------------------------------------- CRUD

    @Test
    void aTemplateIsSavedReadEditedAndDeleted() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions created = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"name":"  Ca tối  ","weekdays":[5,1,3,3],"start":"18:00","end":"22:00",
                 "breakMinutes":0}""".formatted(lawson));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode t = tree(created).at("/data/template");
        long id = t.get("id").asLong();
        assertThat(t.get("workPlaceId").asLong()).isEqualTo(lawson);
        assertThat(t.get("placeName").asText()).isEqualTo("Lawson");
        assertThat(t.get("placeArchived").asBoolean()).isFalse();
        assertThat(t.get("name").asText()).isEqualTo("Ca tối");
        assertThat(t.get("weekdays").toString()).isEqualTo("[1,3,5]");
        assertThat(t.get("start").asText()).isEqualTo("18:00");
        assertThat(t.get("end").asText()).isEqualTo("22:00");
        assertThat(t.get("crossesMidnight").asBoolean()).isFalse();
        assertThat(t.get("minutes").asInt()).isEqualTo(240);
        assertThat(t.get("nightBreakMinutes").isNull()).isTrue();
        assertThat(t.get("active").asBoolean()).isTrue();

        // overnight with its night break, and a whole day (end = start)
        ResultActions night = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"name":"","weekdays":[6],"start":"22:00","end":"06:00","breakMinutes":60,
                 "nightBreakMinutes":60}""".formatted(lawson));
        assertThat(status(night)).as(body(night)).isEqualTo(201);
        assertThat(tree(night).at("/data/template/name").isNull()).isTrue();
        assertThat(tree(night).at("/data/template/crossesMidnight").asBoolean()).isTrue();
        assertThat(tree(night).at("/data/template/minutes").asInt()).isEqualTo(420);
        assertThat(tree(night).at("/data/template/nightBreakMinutes").asInt()).isEqualTo(60);
        ResultActions whole = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[7],"start":"09:00","end":"09:00","breakMinutes":60}""".formatted(lawson));
        assertThat(status(whole)).as(body(whole)).isEqualTo(201);
        assertThat(tree(whole).at("/data/template/minutes").asInt()).isEqualTo(1380);

        JsonNode list = tree(getAs(me, TEMPLATES)).get("data");
        assertThat(list.get("templates")).hasSize(3);
        assertThat(list.at("/templates/2/id").asLong()).isEqualTo(id);
        assertThat(list.get("limits").toString()).isEqualTo("{\"max\":20,\"nameMax\":60,\"applyMaxDays\":62}");

        ResultActions same = putAs(me, TEMPLATES + "/" + id, """
                {"workPlaceId":%d,"name":"Ca tối","weekdays":[1,3,5],"start":"18:00","end":"22:00","breakMinutes":0,
                 "active":true}""".formatted(lawson));
        assertThat(status(same)).as(body(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        assertThat(tree(same).get("message").asText()).isEqualTo("Không có thay đổi nào.");
        ResultActions off = putAs(me, TEMPLATES + "/" + id, """
                {"workPlaceId":%d,"name":"Ca tối","weekdays":[1,3,5],"start":"18:00","end":"22:30","breakMinutes":0,
                 "active":false}""".formatted(lawson));
        assertThat(status(off)).as(body(off)).isEqualTo(200);
        assertThat(tree(off).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(off).at("/data/template/active").asBoolean()).isFalse();
        assertThat(tree(off).at("/data/template/end").asText()).isEqualTo("22:30");

        ResultActions deleted = deleteAs(me, TEMPLATES + "/" + id);
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        assertThat(tree(deleted).at("/data/deleted").asBoolean()).isTrue();
        assertThat(count("work_shift_templates", me)).isEqualTo(2);
        ResultActions gone = deleteAs(me, TEMPLATES + "/" + id);
        assertThat(status(gone)).isEqualTo(404);
        assertThat(tree(gone).get("message").asText()).isEqualTo("Không tìm thấy ca mẫu này.");
    }

    @Test
    void everyFieldErrorAtOnce() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions bad = postAs(me, TEMPLATES, """
                {"name":"%s","weekdays":[],"start":"25:00","end":"9:00","breakMinutes":-1,"nightBreakMinutes":"x"}"""
                .formatted("n".repeat(61)));
        assertThat(status(bad)).as(body(bad)).isEqualTo(400);
        JsonNode fields = tree(bad).get("data");
        assertThat(fields.get("workPlaceId").asText()).isEqualTo("Hãy chọn nơi làm.");
        assertThat(fields.get("name").asText()).isEqualTo("Tên ca mẫu tối đa 60 ký tự.");
        assertThat(fields.get("weekdays").asText()).isEqualTo("Hãy chọn ít nhất một thứ.");
        assertThat(fields.get("start").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(fields.get("end").asText()).isEqualTo("Giờ không hợp lệ.");
        assertThat(fields.get("breakMinutes").asText()).isEqualTo("Thời gian nghỉ không hợp lệ.");
        assertThat(fields.get("nightBreakMinutes").asText()).isEqualTo("Thời gian nghỉ không hợp lệ.");

        for (String weekdays : List.of("[0]", "[8]", "[\"1\"]", "3", "null")) {
            ResultActions wrong = postAs(me, TEMPLATES, """
                    {"workPlaceId":%d,"weekdays":%s,"start":"18:00","end":"22:00"}""".formatted(lawson, weekdays));
            assertThat(status(wrong)).as(weekdays).isEqualTo(400);
            assertThat(tree(wrong).at("/data/weekdays").asText()).isEqualTo("Hãy chọn ít nhất một thứ.");
        }
        ResultActions longBreak = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"18:00","end":"22:00","breakMinutes":240}""".formatted(lawson));
        assertThat(status(longBreak)).isEqualTo(400);
        assertThat(tree(longBreak).at("/data/breakMinutes").asText()).isEqualTo("Thời gian nghỉ phải ngắn hơn ca.");
        // the night break: within the break and the template's minutes in 22:00–5:00
        String nightTooLong = "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút của ca trong"
                + " khung đêm.";
        ResultActions aboveBreak = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"22:00","end":"06:00","breakMinutes":30,"nightBreakMinutes":31}"""
                .formatted(lawson));
        assertThat(status(aboveBreak)).isEqualTo(400);
        assertThat(tree(aboveBreak).at("/data/nightBreakMinutes").asText()).isEqualTo(nightTooLong);
        ResultActions dayShift = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"10:00","end":"14:00","breakMinutes":30,"nightBreakMinutes":10}"""
                .formatted(lawson));
        assertThat(status(dayShift)).isEqualTo(400);
        assertThat(tree(dayShift).at("/data/nightBreakMinutes").asText()).isEqualTo(nightTooLong);
        assertThat(count("work_shift_templates", me)).isZero();
    }

    @Test
    void anArchivedPlaceAndTheLimitOfTwenty() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        long kept = template(me, family, "[2]", "10:00", "14:00", 0);
        assertThat(status(putAs(me, BASE + "/places/" + family + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        ResultActions refused = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"18:00","end":"22:00"}""".formatted(family));
        assertThat(status(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/workPlaceId").asText()).isEqualTo("Nơi làm này đã lưu trữ.");
        // a template of a place archived later stays editable while it keeps that place
        ResultActions edited = putAs(me, TEMPLATES + "/" + kept, """
                {"workPlaceId":%d,"weekdays":[2,4],"start":"10:00","end":"14:00"}""".formatted(family));
        assertThat(status(edited)).as(body(edited)).isEqualTo(200);
        assertThat(tree(edited).at("/data/template/placeArchived").asBoolean()).isTrue();
        long moved = template(me, lawson, "[3]", "10:00", "14:00", 0);
        ResultActions toArchived = putAs(me, TEMPLATES + "/" + moved, """
                {"workPlaceId":%d,"weekdays":[3],"start":"10:00","end":"14:00"}""".formatted(family));
        assertThat(status(toArchived)).isEqualTo(400);
        assertThat(tree(toArchived).at("/data/workPlaceId").asText()).isEqualTo("Nơi làm này đã lưu trữ.");

        for (int i = count("work_shift_templates", me); i < 20; i++) {
            template(me, lawson, "[1]", "06:00", "07:00", 0);
        }
        ResultActions twentyFirst = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"06:00","end":"07:00"}""".formatted(lawson));
        assertThat(status(twentyFirst)).as(body(twentyFirst)).isEqualTo(400);
        assertThat(tree(twentyFirst).get("message").asText()).isEqualTo("Bạn có tối đa 20 ca mẫu.");
        assertThat(tree(twentyFirst).at("/data/name").asText()).isEqualTo("Bạn có tối đa 20 ca mẫu.");
        assertThat(count("work_shift_templates", me)).isEqualTo(20);
    }

    // ---------------------------------------------------------------- apply

    @Test
    void previewThenApplyMakesPlannedShiftsWithTheirTemplate() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions created = postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"name":"Ca tối","weekdays":[1,3,5],"start":"18:00","end":"23:00","breakMinutes":30,
                 "nightBreakMinutes":15}""".formatted(lawson));
        long id = tree(created).at("/data/template/id").asLong();

        JsonNode preview = preview(me, "2026-12-21", "2026-12-27");
        assertThat(preview.get("from").asText()).isEqualTo("2026-12-21");
        assertThat(preview.get("to").asText()).isEqualTo("2026-12-27");
        JsonNode items = preview.get("items");
        assertThat(items).hasSize(3);
        assertThat(items.at("/0/key").asText()).isEqualTo(id + ":2026-12-21");
        assertThat(items.at("/0/templateId").asLong()).isEqualTo(id);
        assertThat(items.at("/0/templateName").asText()).isEqualTo("Ca tối");
        assertThat(items.at("/0/workPlaceId").asLong()).isEqualTo(lawson);
        assertThat(items.at("/0/placeName").asText()).isEqualTo("Lawson");
        assertThat(items.at("/0/date").asText()).isEqualTo("2026-12-21");
        assertThat(items.at("/0/start").asText()).isEqualTo("2026-12-21T18:00");
        assertThat(items.at("/0/end").asText()).isEqualTo("2026-12-21T23:00");
        assertThat(items.at("/0/breakMinutes").asInt()).isEqualTo(30);
        assertThat(items.at("/0/nightBreakMinutes").asInt()).isEqualTo(15);
        assertThat(items.at("/0/minutes").asInt()).isEqualTo(270);
        assertThat(items.at("/0/status").asText()).isEqualTo("OK");
        assertThat(items.at("/2/date").asText()).isEqualTo("2026-12-25");
        assertThat(preview.get("needsConfirmation").asBoolean()).isFalse();
        assertThat(preview.get("confirmToken").asText()).isEmpty();
        assertThat(preview.get("previewToken").asText()).hasSize(64);
        assertThat(count("work_shifts", me)).isZero();

        List<String> keys = new ArrayList<>(List.of(items.at("/0/key").asText(), items.at("/2/key").asText()));
        ResultActions applied = apply(me, "2026-12-21", "2026-12-27", preview.get("previewToken").asText(), keys, null);
        assertThat(status(applied)).as(body(applied)).isEqualTo(200);
        assertThat(tree(applied).get("message").asText()).isEqualTo("Đã tạo 2 ca.");
        JsonNode data = tree(applied).get("data");
        assertThat(data.get("created").asInt()).isEqualTo(2);
        assertThat(data.get("shifts")).hasSize(2);
        assertThat(data.at("/shifts/0/status").asText()).isEqualTo("PLANNED");
        assertThat(data.at("/shifts/0/templateId").asLong()).isEqualTo(id);
        assertThat(data.at("/shifts/0/plannedNightBreakMinutes").asInt()).isEqualTo(15);
        assertThat(data.at("/shifts/1/start").asText()).isEqualTo("2026-12-25T18:00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND template_id = ?"
                + " AND status = 'PLANNED' AND planned_break_minutes = 30 AND planned_night_break_minutes = 15",
                Integer.class, me, id)).isEqualTo(2);

        // applying again: those two exist now, the preview says so
        Map<String, JsonNode> again = byKey(preview(me, "2026-12-21", "2026-12-27").get("items"));
        assertThat(again.get(id + ":2026-12-21").get("status").asText()).isEqualTo("EXISTS");
        assertThat(again.get(id + ":2026-12-23").get("status").asText()).isEqualTo("OK");
        assertThat(again.get(id + ":2026-12-25").get("status").asText()).isEqualTo("EXISTS");

        // deleting the template keeps the shifts and their template_id
        assertThat(status(deleteAs(me, TEMPLATES + "/" + id))).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND template_id = ?",
                Integer.class, me, id)).isEqualTo(2);
    }

    @Test
    void eachItemSaysWhyItCannotBeMade() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        ResultActions ending = postAs(me, BASE + "/places", """
                {"name":"Ministop","category":"KONBINI","endedOn":"2026-12-22"}""");
        assertThat(status(ending)).as(body(ending)).isEqualTo(201);
        long ministop = tree(ending).at("/data/place/id").asLong();

        long evenings = template(me, lawson, "[1,3,5]", "18:00", "22:00", 0);
        long late = template(me, lawson, "[1]", "20:00", "23:00", 0);
        long mornings = template(me, ministop, "[1,3]", "10:00", "12:00", 0);
        long early = template(me, family, "[4]", "07:00", "08:00", 0);
        // the 23rd at Lawson exists already; a FamilyMart shift on the 25th overlaps; six shifts on the 24th
        shift(me, lawson, "2026-12-23T18:00", "2026-12-23T22:00");
        long overlapping = shift(me, family, "2026-12-25T19:00", "2026-12-25T20:00");
        for (int hour = 0; hour < 6; hour++) {
            insertShift(me, family, LocalDate.of(2026, 12, 24).atTime(hour, 0),
                    LocalDate.of(2026, 12, 24).atTime(hour, 30), "PLANNED");
        }

        Map<String, JsonNode> items = byKey(preview(me, "2026-12-21", "2026-12-27").get("items"));
        assertThat(items).hasSize(7);
        assertThat(items.get(evenings + ":2026-12-21").get("status").asText()).isEqualTo("OK");
        JsonNode lateOne = items.get(late + ":2026-12-21");
        assertThat(lateOne.get("status").asText()).isEqualTo("OVERLAP");
        assertThat(lateOne.get("conflictKey").asText()).isEqualTo(evenings + ":2026-12-21");
        assertThat(lateOne.get("conflictShiftId").isNull()).isTrue();
        assertThat(items.get(evenings + ":2026-12-23").get("status").asText()).isEqualTo("EXISTS");
        JsonNode overlap = items.get(evenings + ":2026-12-25");
        assertThat(overlap.get("status").asText()).isEqualTo("OVERLAP");
        assertThat(overlap.get("conflictShiftId").asLong()).isEqualTo(overlapping);
        assertThat(items.get(mornings + ":2026-12-21").get("status").asText()).isEqualTo("OK");
        assertThat(items.get(mornings + ":2026-12-23").get("status").asText()).isEqualTo("PLACE_INACTIVE");
        assertThat(items.get(early + ":2026-12-24").get("status").asText()).isEqualTo("LIMIT");

        // only templates asked for
        ResultActions one = postAs(me, APPLY, """
                {"mode":"PREVIEW","from":"2026-12-21","to":"2026-12-27","templateIds":[%d]}""".formatted(mornings));
        assertThat(tree(one).at("/data/items")).hasSize(2);
        // an inactive template makes nothing
        assertThat(status(putAs(me, TEMPLATES + "/" + early, """
                {"workPlaceId":%d,"weekdays":[4],"start":"07:00","end":"08:00","active":false}""".formatted(family))))
                .isEqualTo(200);
        assertThat(byKey(preview(me, "2026-12-21", "2026-12-27").get("items"))).hasSize(6);
    }

    @Test
    void aChangedScheduleOrAnItemNoLongerOkWmsg08() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long id = template(me, lawson, "[1,3]", "18:00", "22:00", 0);
        JsonNode preview = preview(me, "2026-12-21", "2026-12-27");
        String token = preview.get("previewToken").asText();
        List<String> keys = List.of(id + ":2026-12-21", id + ":2026-12-23");

        ResultActions wrong = apply(me, "2026-12-21", "2026-12-27", "not-the-token", keys, null);
        assertThat(status(wrong)).as(body(wrong)).isEqualTo(409);
        assertThat(tree(wrong).at("/data/code").asText()).isEqualTo("WMSG-08");
        assertThat(tree(wrong).get("message").asText()).isEqualTo(WorkException.SCHEDULE_CHANGED);

        // a shift added since the preview changes the token
        shift(me, lawson, "2026-12-23T18:00", "2026-12-23T22:00");
        ResultActions stale = apply(me, "2026-12-21", "2026-12-27", token, keys, null);
        assertThat(status(stale)).isEqualTo(409);
        assertThat(tree(stale).at("/data/code").asText()).isEqualTo("WMSG-08");
        // with the new token, the 23rd is EXISTS: selecting it is refused too, a made-up key as well
        String fresh = preview(me, "2026-12-21", "2026-12-27").get("previewToken").asText();
        assertThat(fresh).isNotEqualTo(token);
        ResultActions notOk = apply(me, "2026-12-21", "2026-12-27", fresh, keys, null);
        assertThat(status(notOk)).isEqualTo(409);
        assertThat(tree(notOk).at("/data/code").asText()).isEqualTo("WMSG-08");
        ResultActions unknown = apply(me, "2026-12-21", "2026-12-27", fresh, List.of(id + ":2026-12-22"), null);
        assertThat(status(unknown)).isEqualTo(409);
        ResultActions empty = apply(me, "2026-12-21", "2026-12-27", fresh, List.of(), null);
        assertThat(status(empty)).isEqualTo(400);
        assertThat(tree(empty).at("/data/selected").asText()).isNotBlank();
        assertThat(count("work_shifts", me)).isEqualTo(1);

        ResultActions ok = apply(me, "2026-12-21", "2026-12-27", fresh, List.of(id + ":2026-12-21"), null);
        assertThat(status(ok)).as(body(ok)).isEqualTo(200);
        assertThat(count("work_shifts", me)).isEqualTo(2);
    }

    @Test
    void goingOverALimitNeedsTheConfirmationWmsg05() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // 5 hours every day: 35 hours in the 7 days of the week, over the 28 hours of term time
        long id = template(me, lawson, "[1,2,3,4,5,6,7]", "09:00", "14:00", 0);
        JsonNode preview = preview(me, "2026-12-21", "2026-12-27");
        assertThat(preview.get("needsConfirmation").asBoolean()).isTrue();
        String confirmToken = preview.get("confirmToken").asText();
        assertThat(confirmToken).hasSize(64);
        assertThat(preview.get("warnings")).isNotEmpty();
        List<String> codes = new ArrayList<>();
        preview.get("warnings").forEach(w -> codes.add(w.get("severity").asText()));
        assertThat(codes).contains("LIMIT_EXCEEDED");
        List<String> keys = new ArrayList<>();
        preview.get("items").forEach(i -> keys.add(i.get("key").asText()));
        assertThat(keys).hasSize(7);
        String token = preview.get("previewToken").asText();

        ResultActions unconfirmed = apply(me, "2026-12-21", "2026-12-27", token, keys, null);
        assertThat(status(unconfirmed)).as(body(unconfirmed)).isEqualTo(409);
        assertThat(tree(unconfirmed).at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(tree(unconfirmed).at("/data/confirmToken").asText()).isEqualTo(confirmToken);
        assertThat(tree(unconfirmed).at("/data/warnings")).isNotEmpty();
        assertThat(status(apply(me, "2026-12-21", "2026-12-27", token, keys, "x".repeat(64)))).isEqualTo(409);
        assertThat(count("work_shifts", me)).isZero();
        // four of the seven stay under the limit: no confirmation needed for them
        ResultActions some = apply(me, "2026-12-21", "2026-12-27", token, keys.subList(0, 4), null);
        assertThat(status(some)).as(body(some)).isEqualTo(200);
        assertThat(count("work_shifts", me)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND template_id = ?",
                Integer.class, me, id)).isEqualTo(4);

        // the rest with the confirmation of that change
        JsonNode rest = preview(me, "2026-12-21", "2026-12-27");
        List<String> okKeys = new ArrayList<>();
        rest.get("items").forEach(i -> {
            if (i.get("status").asText().equals("OK")) {
                okKeys.add(i.get("key").asText());
            }
        });
        assertThat(okKeys).hasSize(3);
        ResultActions confirmed = apply(me, "2026-12-21", "2026-12-27", rest.get("previewToken").asText(), okKeys,
                rest.get("confirmToken").asText());
        assertThat(status(confirmed)).as(body(confirmed)).isEqualTo(200);
        assertThat(tree(confirmed).at("/data/created").asInt()).isEqualTo(3);
        assertThat(tree(confirmed).at("/data/warnings")).isNotEmpty();
        assertThat(count("work_shifts", me)).isEqualTo(7);
    }

    @Test
    void theDatesOfAnApplyAreChecked() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        template(me, lawson, "[1]", "18:00", "22:00", 0);
        ResultActions reversed = postAs(me, APPLY, "{\"mode\":\"PREVIEW\",\"from\":\"2026-12-27\",\"to\":\"2026-12-21\"}");
        assertThat(status(reversed)).isEqualTo(400);
        assertThat(tree(reversed).at("/data/to").asText()).isEqualTo("Ngày cuối phải từ ngày đầu trở đi.");
        ResultActions tooLong = postAs(me, APPLY, "{\"mode\":\"PREVIEW\",\"from\":\"2026-12-21\",\"to\":\"2027-02-21\"}");
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 62 ngày.");
        ResultActions old = postAs(me, APPLY, "{\"mode\":\"PREVIEW\",\"from\":\"2026-11-14\",\"to\":\"2026-11-20\"}");
        assertThat(status(old)).isEqualTo(400);
        assertThat(tree(old).at("/data/from").asText()).isNotBlank();
        ResultActions missing = postAs(me, APPLY, "{\"mode\":\"PREVIEW\"}");
        assertThat(status(missing)).isEqualTo(400);
        assertThat(tree(missing).at("/data/from").asText()).isEqualTo("Ngày không hợp lệ.");
        assertThat(tree(missing).at("/data/to").asText()).isEqualTo("Ngày không hợp lệ.");
        ResultActions mode = postAs(me, APPLY, "{\"mode\":\"NOW\",\"from\":\"2026-12-21\",\"to\":\"2026-12-27\"}");
        assertThat(status(mode)).isEqualTo(400);
        assertThat(tree(mode).at("/data/mode").asText()).isEqualTo("Chế độ không hợp lệ.");
        // 31 days back and 62 dates are fine
        assertThat(status(postAs(me, APPLY, "{\"mode\":\"PREVIEW\",\"from\":\"2026-11-15\",\"to\":\"2027-01-15\"}")))
                .isEqualTo(200);
    }

    @Test
    void anotherMembersTemplateOrPlaceAnswersLikeAMissingOne() throws Exception {
        long me = member();
        long other = member();
        long mine = place(me, "Lawson");
        long theirs = place(other, "B's Lawson");
        long theirTemplate = template(other, theirs, "[1]", "18:00", "22:00", 0);

        expectNotFound(putAs(me, TEMPLATES + "/" + theirTemplate, """
                {"workPlaceId":%d,"weekdays":[1],"start":"18:00","end":"22:00"}""".formatted(mine)),
                WorkException.TEMPLATE_NOT_FOUND);
        expectNotFound(deleteAs(me, TEMPLATES + "/" + theirTemplate), WorkException.TEMPLATE_NOT_FOUND);
        expectNotFound(postAs(me, TEMPLATES, """
                {"workPlaceId":%d,"weekdays":[1],"start":"18:00","end":"22:00"}""".formatted(theirs)),
                WorkException.PLACE_NOT_FOUND);
        expectNotFound(postAs(me, APPLY, """
                {"mode":"PREVIEW","from":"2026-12-21","to":"2026-12-27","templateIds":[%d]}""".formatted(theirTemplate)),
                WorkException.TEMPLATE_NOT_FOUND);
        assertThat(tree(getAs(me, TEMPLATES)).at("/data/templates")).isEmpty();
        // their templates never take part in my apply
        assertThat(preview(me, "2026-12-21", "2026-12-27").get("items")).isEmpty();
        assertThat(count("work_shift_templates", other)).isEqualTo(1);
    }

    @Test
    void guestsStaffAndTheSwitch() throws Exception {
        long me = member();
        assertThat(mvc.perform(get(TEMPLATES)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post(APPLY).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"PREVIEW\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long staff = user(role, "ACTIVE");
            ResultActions read = getAs(staff, role, TEMPLATES);
            assertThat(status(read)).as(role).isEqualTo(403);
            assertThat(tree(read).get("message").asText()).isEqualTo("Bạn không có quyền thực hiện thao tác này.");
            assertThat(status(postAs(staff, role, APPLY, "{\"mode\":\"PREVIEW\"}"))).as(role).isEqualTo(403);
        }
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions off = getAs(me, TEMPLATES);
            assertThat(status(off)).isEqualTo(404);
            assertThat(tree(off).get("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
            assertThat(status(postAs(me, APPLY, "{\"mode\":\"PREVIEW\"}"))).isEqualTo(404);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
    }

    private void expectNotFound(ResultActions result, String message) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(404);
        assertThat(tree(result).get("message").asText()).isEqualTo(message);
        assertThat(tree(result).get("data").isNull()).isTrue();
    }
}
