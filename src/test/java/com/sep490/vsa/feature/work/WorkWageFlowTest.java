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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * "Lương theo giờ" of a place (contract §6.1, BR-W19, BR-W12, D-09 option B, D-29): versions by effective date, the
 * optional first wage of a new place ("từ đầu"), the place JSON's {@code wage}, {@code wageCount}, {@code nextWage},
 * the minimum-wage and night-premium notices, every field error at once, WMSG-12/13, and nobody but the owner.
 */
class WorkWageFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String MSG18 = "Bạn không có quyền thực hiện thao tác này.";

    @Autowired
    private WorkController controller;

    private long placeWithWage(long me, String name, String prefecture, int wage) throws Exception {
        ResultActions created = postAs(me, BASE + "/places", """
                {"name":"%s","category":"KONBINI"%s,"wage":{"hourlyWageYen":%d}}"""
                .formatted(name, prefecture == null ? "" : ",\"prefectureCode\":\"" + prefecture + "\"", wage));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/place/id").asLong();
    }

    private ResultActions addWage(long me, long placeId, String body) throws Exception {
        return postAs(me, BASE + "/places/" + placeId + "/wages", body);
    }

    private static List<String> codes(JsonNode notices) {
        List<String> out = new ArrayList<>();
        notices.forEach(n -> out.add(n.get("code").asText()));
        return out;
    }

    @Test
    void theWageGivenWithANewPlaceAppliesFromTheStart() throws Exception {
        long me = member();
        ResultActions created = postAs(me, BASE + "/places", """
                {"name":"Lawson","category":"KONBINI","wage":{"hourlyWageYen":1100,"transportYenPerDay":300}}""");
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode data = tree(created).get("data");
        JsonNode wage = data.at("/place/wage");
        assertThat(wage.get("effectiveFrom").isNull()).isTrue();
        assertThat(wage.get("endDate").isNull()).isTrue();
        assertThat(wage.get("hourlyWageYen").asInt()).isEqualTo(1100);
        assertThat(wage.get("nightPremiumPct").asInt()).isEqualTo(25);
        assertThat(wage.get("transportYenPerDay").asInt()).isEqualTo(300);
        assertThat(wage.get("current").asBoolean()).isTrue();
        assertThat(data.at("/place/wageCount").asInt()).isEqualTo(1);
        assertThat(data.at("/place/nextWage").isNull()).isTrue();
        // no prefecture: the book cannot compare with the minimum wage and says so
        assertThat(codes(data.get("notices"))).containsExactly("NO_PREFECTURE");
        assertThat(data.at("/notices/0/message").asText())
                .isEqualTo("Chọn tỉnh của “Lawson” để sổ so lương giờ với lương tối thiểu.");
        long placeId = data.at("/place/id").asLong();
        assertThat(jdbc.queryForObject("SELECT effective_from FROM work_place_wages WHERE work_place_id = ?",
                LocalDate.class, placeId)).isEqualTo(LocalDate.of(2000, 1, 1));

        // a place without a wage keeps the Phase 1 answer plus empty wage fields
        long plain = place(me, "FamilyMart");
        JsonNode list = tree(getAs(me, BASE + "/places")).get("data");
        JsonNode plainView = null;
        for (JsonNode p : list.get("places")) {
            if (p.get("id").asLong() == plain) {
                plainView = p;
            }
        }
        assertThat(plainView).isNotNull();
        assertThat(plainView.get("wage").isNull()).isTrue();
        assertThat(plainView.get("wageCount").asInt()).isZero();
        assertThat(plainView.get("nextWage").isNull()).isTrue();
    }

    @Test
    void theWagesOfAPlaceWithTheMinimumWageOfItsPrefecture() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", "13", 1100);
        // a raise from 01/11/2026 and one planned from 01/01/2027
        assertThat(status(addWage(me, lawson, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1300}")))
                .isEqualTo(201);
        ResultActions future = addWage(me, lawson,
                "{\"effectiveFrom\":\"2027-01-01\",\"hourlyWageYen\":1350,\"nightPremiumPct\":30}");
        assertThat(status(future)).as(body(future)).isEqualTo(201);
        assertThat(tree(future).at("/data/wage/current").asBoolean()).isFalse();
        // two shifts under the first version, one under the raise
        insertShift(me, lawson, LocalDate.of(2026, 10, 5).atTime(10, 0), LocalDate.of(2026, 10, 5).atTime(14, 0),
                "COMPLETED");
        insertShift(me, lawson, LocalDate.of(2026, 10, 31).atTime(22, 0), LocalDate.of(2026, 11, 1).atTime(2, 0),
                "COMPLETED");
        insertShift(me, lawson, LocalDate.of(2026, 11, 1).atTime(10, 0), LocalDate.of(2026, 11, 1).atTime(14, 0),
                "COMPLETED");

        ResultActions read = getAs(me, BASE + "/places/" + lawson + "/wages");
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        JsonNode data = tree(read).get("data");
        JsonNode wages = data.get("wages");
        assertThat(wages).hasSize(3);
        assertThat(wages.at("/0/effectiveFrom").isNull()).isTrue();
        assertThat(wages.at("/0/endDate").asText()).isEqualTo("2026-10-31");
        assertThat(wages.at("/0/shiftCount").asInt()).isEqualTo(2);
        assertThat(wages.at("/0/current").asBoolean()).isFalse();
        assertThat(wages.at("/1/effectiveFrom").asText()).isEqualTo("2026-11-01");
        assertThat(wages.at("/1/endDate").asText()).isEqualTo("2026-12-31");
        assertThat(wages.at("/1/shiftCount").asInt()).isEqualTo(1);
        assertThat(wages.at("/1/current").asBoolean()).isTrue();
        assertThat(wages.at("/2/effectiveFrom").asText()).isEqualTo("2027-01-01");
        assertThat(wages.at("/2/endDate").isNull()).isTrue();
        assertThat(wages.at("/2/nightPremiumPct").asInt()).isEqualTo(30);
        assertThat(data.get("limits").toString()).isEqualTo(
                "{\"wageMin\":1,\"wageMax\":20000,\"nightPctMin\":0,\"nightPctMax\":100,\"transportMax\":10000,"
                        + "\"versionsMax\":50}");
        assertThat(data.get("lawNightPremiumPct").asInt()).isEqualTo(25);
        assertThat(data.at("/minWage/prefectureCode").asText()).isEqualTo("13");
        assertThat(data.at("/minWage/hourlyYen").asInt()).isEqualTo(1280);
        assertThat(data.at("/minWage/effectiveFrom").asText()).isEqualTo("2026-10-01");
        assertThat(data.at("/minWage/sourceUrl").asText()).startsWith("https://www.mhlw.go.jp/");
        assertThat(data.at("/minWage/verification").asText()).isEqualTo("VERIFIED");
        // 1,100 yen from the start until 31/10/2026 is below Tokyo's minimum in every year of the window
        List<String> codes = codes(data.get("notices"));
        assertThat(codes).isNotEmpty().allMatch("MIN_WAGE_BELOW"::equals);
        assertThat(data.at("/notices/0/severity").asText()).isEqualTo("WARNING");
        assertThat(data.at("/notices/0/amountYen").asLong()).isEqualTo(1100);
        assertThat(data.at("/notices/0/placeId").asLong()).isEqualTo(lawson);

        // the place JSON: the version of today, the count and the next one
        JsonNode place = null;
        for (JsonNode p : tree(getAs(me, BASE + "/places")).at("/data/places")) {
            if (p.get("id").asLong() == lawson) {
                place = p;
            }
        }
        assertThat(place).isNotNull();
        assertThat(place.at("/wage/hourlyWageYen").asInt()).isEqualTo(1300);
        assertThat(place.get("wageCount").asInt()).isEqualTo(3);
        assertThat(place.at("/nextWage/effectiveFrom").asText()).isEqualTo("2027-01-01");
    }

    @Test
    void aNightPremiumBelowTheLawsIsNotedButNeverBlocks() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions low = addWage(me, lawson, "{\"hourlyWageYen\":1300,\"nightPremiumPct\":20}");
        assertThat(status(low)).as(body(low)).isEqualTo(201);
        JsonNode data = tree(low).get("data");
        assertThat(data.at("/wage/effectiveFrom").isNull()).isTrue();
        assertThat(codes(data.get("notices"))).contains("NIGHT_PREMIUM_LOW", "NO_PREFECTURE");
        for (JsonNode notice : data.get("notices")) {
            for (String phrase : List.of("hợp pháp", "an toàn", "được phép làm", "không vi phạm", "tuân thủ",
                    "chắc chắn", "miễn thuế")) {
                assertThat(notice.get("message").asText()).doesNotContain(phrase);
            }
        }
    }

    @Test
    void everyFieldErrorAtOnceAndNothingSaved() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions bad = addWage(me, lawson, """
                {"effectiveFrom":"2020-01-01","hourlyWageYen":0,"nightPremiumPct":101,"transportYenPerDay":10001}""");
        assertThat(status(bad)).as(body(bad)).isEqualTo(400);
        JsonNode fields = tree(bad).at("/data");
        assertThat(fields.get("effectiveFrom").asText())
                .isEqualTo("Ngày áp dụng phải trong khoảng 3 năm trước đến 1 năm sau.");
        assertThat(fields.get("hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(fields.get("nightPremiumPct").asText()).isEqualTo("Phụ cấp đêm từ 0 đến 100%.");
        assertThat(fields.get("transportYenPerDay").asText()).isEqualTo("Tiền đi lại từ 0 đến 10.000 yên một ngày.");

        ResultActions missing = addWage(me, lawson, "{\"effectiveFrom\":\"2026-02-30\"}");
        assertThat(status(missing)).isEqualTo(400);
        assertThat(tree(missing).at("/data/effectiveFrom").asText()).isEqualTo("Ngày không hợp lệ.");
        assertThat(tree(missing).at("/data/hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");

        ResultActions tooHigh = addWage(me, lawson, "{\"hourlyWageYen\":20001,\"nightPremiumPct\":-1,"
                + "\"transportYenPerDay\":\"x\"}");
        assertThat(status(tooHigh)).isEqualTo(400);
        assertThat(tree(tooHigh).at("/data/hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(tree(tooHigh).at("/data/nightPremiumPct").asText()).isEqualTo("Phụ cấp đêm từ 0 đến 100%.");
        assertThat(tree(tooHigh).at("/data/transportYenPerDay").asText())
                .isEqualTo("Tiền đi lại từ 0 đến 10.000 yên một ngày.");
        assertThat(count("work_place_wages", me)).isZero();

        // the first wage of a new place: errors under "wage.", no place saved
        ResultActions badPlace = postAs(me, BASE + "/places", """
                {"name":"FamilyMart","category":"KONBINI","wage":{"hourlyWageYen":0,"nightPremiumPct":200}}""");
        assertThat(status(badPlace)).as(body(badPlace)).isEqualTo(400);
        assertThat(tree(badPlace).at("/data/wage.hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(tree(badPlace).at("/data/wage.nightPremiumPct").asText()).isEqualTo("Phụ cấp đêm từ 0 đến 100%.");
        ResultActions notObject = postAs(me, BASE + "/places", """
                {"name":"FamilyMart","category":"KONBINI","wage":1100}""");
        assertThat(status(notObject)).isEqualTo(400);
        assertThat(tree(notObject).at("/data/wage.hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");
        assertThat(count("work_places", me)).isEqualTo(1);
        assertThat(count("work_place_wages", me)).isZero();

        // PUT /places ignores "wage"
        ResultActions edit = putAs(me, BASE + "/places/" + lawson, """
                {"name":"Lawson","category":"KONBINI","colorIndex":1,"wage":{"hourlyWageYen":0}}""");
        assertThat(status(edit)).as(body(edit)).isEqualTo(200);
        assertThat(count("work_place_wages", me)).isZero();
    }

    @Test
    void oneVersionPerDateWmsg13() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", null, 1100);
        long firstId = tree(getAs(me, BASE + "/places/" + lawson + "/wages")).at("/data/wages/0/id").asLong();
        ResultActions again = addWage(me, lawson, "{\"hourlyWageYen\":1200}");
        assertThat(status(again)).as(body(again)).isEqualTo(409);
        assertThat(tree(again).get("message").asText()).isEqualTo("Nơi làm này đã có mức lương áp dụng từ đầu.");
        assertThat(tree(again).at("/data/code").asText()).isEqualTo("WMSG-13");
        assertThat(tree(again).at("/data/wageId").asLong()).isEqualTo(firstId);

        long novemberId = tree(addWage(me, lawson, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1200}"))
                .at("/data/wage/id").asLong();
        ResultActions sameDate = addWage(me, lawson, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1250}");
        assertThat(status(sameDate)).isEqualTo(409);
        assertThat(tree(sameDate).get("message").asText())
                .isEqualTo("Nơi làm này đã có mức lương áp dụng từ 01/11/2026.");
        assertThat(tree(sameDate).at("/data/wageId").asLong()).isEqualTo(novemberId);
        // moving a version onto another's date is refused too
        ResultActions moved = putAs(me, BASE + "/places/" + lawson + "/wages/" + firstId,
                "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1100}");
        assertThat(status(moved)).isEqualTo(409);
        assertThat(tree(moved).at("/data/code").asText()).isEqualTo("WMSG-13");
        assertThat(count("work_place_wages", me)).isEqualTo(2);
    }

    @Test
    void editingAndDeletingAVersion() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", null, 1100);
        long id = tree(addWage(me, lawson, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1200}"))
                .at("/data/wage/id").asLong();
        String url = BASE + "/places/" + lawson + "/wages/" + id;

        ResultActions same = putAs(me, url, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1200,"
                + "\"nightPremiumPct\":25,\"transportYenPerDay\":0}");
        assertThat(status(same)).as(body(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        assertThat(tree(same).get("message").asText()).isEqualTo("Không có thay đổi nào.");

        ResultActions moved = putAs(me, url, "{\"effectiveFrom\":\"2026-11-15\",\"hourlyWageYen\":1250,"
                + "\"transportYenPerDay\":200}");
        assertThat(status(moved)).as(body(moved)).isEqualTo(200);
        JsonNode data = tree(moved).get("data");
        assertThat(data.get("changed").asBoolean()).isTrue();
        assertThat(data.at("/wage/effectiveFrom").asText()).isEqualTo("2026-11-15");
        assertThat(data.at("/wage/hourlyWageYen").asInt()).isEqualTo(1250);
        assertThat(data.at("/wage/transportYenPerDay").asInt()).isEqualTo(200);
        assertThat(data.get("notices").isArray()).isTrue();

        ResultActions bad = putAs(me, url, "{\"hourlyWageYen\":0}");
        assertThat(status(bad)).isEqualTo(400);
        assertThat(tree(bad).at("/data/hourlyWageYen").asText()).isEqualTo("Lương giờ từ 1 đến 20.000 yên.");

        ResultActions deleted = deleteAs(me, url);
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        assertThat(tree(deleted).at("/data/deleted").asBoolean()).isTrue();
        assertThat(count("work_place_wages", me)).isEqualTo(1);
        ResultActions gone = deleteAs(me, url);
        assertThat(status(gone)).isEqualTo(404);
        assertThat(tree(gone).get("message").asText()).isEqualTo("Không tìm thấy mức lương này.");
    }

    @Test
    void anArchivedPlaceKeepsItsHistoryEditable() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", null, 1100);
        assertThat(status(putAs(me, BASE + "/places/" + lawson + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        ResultActions added = addWage(me, lawson, "{\"effectiveFrom\":\"2026-06-01\",\"hourlyWageYen\":1150}");
        assertThat(status(added)).as(body(added)).isEqualTo(201);
    }

    @Test
    void fiftyVersionsAtMost() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        for (int i = 0; i < 50; i++) {
            jdbc.update("""
                    INSERT INTO work_place_wages (user_id, work_place_id, effective_from, hourly_wage_yen)
                    VALUES (?, ?, ?, 1200)""", me, lawson, LocalDate.of(2025, 1, 1).plusDays(i));
        }
        ResultActions full = addWage(me, lawson, "{\"effectiveFrom\":\"2026-12-01\",\"hourlyWageYen\":1300}");
        assertThat(status(full)).as(body(full)).isEqualTo(400);
        assertThat(tree(full).get("message").asText()).isEqualTo("Mỗi nơi làm có tối đa 50 mức lương.");
        assertThat(tree(full).at("/data/effectiveFrom").asText()).isEqualTo("Mỗi nơi làm có tối đa 50 mức lương.");
        assertThat(count("work_place_wages", me)).isEqualTo(50);
    }

    @Test
    void anotherMembersPlaceOrWageAnswersLikeAMissingOne() throws Exception {
        long me = member();
        long other = member();
        long mine = placeWithWage(me, "Lawson", null, 1100);
        long mySecond = placeWithWage(me, "FamilyMart", null, 1150);
        long theirs = placeWithWage(other, "B's Lawson", null, 1200);
        long theirWage = tree(getAs(other, BASE + "/places/" + theirs + "/wages")).at("/data/wages/0/id").asLong();
        long mySecondWage = tree(getAs(me, BASE + "/places/" + mySecond + "/wages")).at("/data/wages/0/id").asLong();

        expectNotFound(getAs(me, BASE + "/places/" + theirs + "/wages"), WorkException.PLACE_NOT_FOUND);
        expectNotFound(addWage(me, theirs, "{\"hourlyWageYen\":1}"), WorkException.PLACE_NOT_FOUND);
        expectNotFound(putAs(me, BASE + "/places/" + theirs + "/wages/" + theirWage, "{\"hourlyWageYen\":1}"),
                WorkException.PLACE_NOT_FOUND);
        expectNotFound(deleteAs(me, BASE + "/places/" + theirs + "/wages/" + theirWage),
                WorkException.PLACE_NOT_FOUND);
        // their wage (or my other place's) under my place's path
        expectNotFound(putAs(me, BASE + "/places/" + mine + "/wages/" + theirWage, "{\"hourlyWageYen\":1}"),
                WorkException.WAGE_NOT_FOUND);
        expectNotFound(deleteAs(me, BASE + "/places/" + mine + "/wages/" + theirWage), WorkException.WAGE_NOT_FOUND);
        expectNotFound(deleteAs(me, BASE + "/places/" + mine + "/wages/" + mySecondWage),
                WorkException.WAGE_NOT_FOUND);
        expectNotFound(getAs(me, BASE + "/places/999999999/wages"), WorkException.PLACE_NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT hourly_wage_yen FROM work_place_wages WHERE id = ?", Integer.class,
                theirWage)).isEqualTo(1200);
        assertThat(count("work_place_wages", other)).isEqualTo(1);
        assertThat(count("work_place_wages", me)).isEqualTo(2);
    }

    @Test
    void guestsStaffAndTheSwitch() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", null, 1100);
        String url = BASE + "/places/" + lawson + "/wages";
        assertThat(mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post(url).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content("{\"hourlyWageYen\":1}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long staff = user(role, "ACTIVE");
            ResultActions read = getAs(staff, role, url);
            assertThat(status(read)).as(role).isEqualTo(403);
            assertThat(tree(read).get("message").asText()).isEqualTo(MSG18);
            ResultActions write = postAs(staff, role, url, "{\"hourlyWageYen\":1}");
            assertThat(status(write)).as(role).isEqualTo(403);
        }
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions off = getAs(me, url);
            assertThat(status(off)).isEqualTo(404);
            assertThat(tree(off).get("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
            assertThat(status(addWage(me, lawson, "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1200}")))
                    .isEqualTo(404);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
        assertThat(count("work_place_wages", me)).isEqualTo(1);
    }

    private void expectNotFound(ResultActions result, String message) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(404);
        assertThat(tree(result).get("message").asText()).isEqualTo(message);
        assertThat(tree(result).get("data").isNull()).isTrue();
    }
}
