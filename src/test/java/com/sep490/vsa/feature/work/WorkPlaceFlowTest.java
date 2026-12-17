package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;

/** Work places (FR-01, BR-W14, BR-W18): fields, limits, the prohibited group, archive and delete. */
class WorkPlaceFlowTest extends WorkTestSupport {

    private static final String PLACES = "/api/me/work/places";

    @Test
    void aPlaceIsCreatedListedAndAnsweredWithTheContractFields() throws Exception {
        long me = member();
        ResultActions created = postAs(me, PLACES, """
                {"name":"  Lawson Nippori  ","prefectureCode":"13","category":"KONBINI","colorIndex":2,
                 "startedOn":"2026-04-01","endedOn":null}""");
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode place = tree(created).at("/data/place");
        assertThat(place.get("id").asLong()).isPositive();
        assertThat(place.get("name").asText()).isEqualTo("Lawson Nippori");
        assertThat(place.get("prefectureCode").asText()).isEqualTo("13");
        assertThat(place.get("prefectureName").asText()).isEqualTo("Tokyo");
        assertThat(place.get("category").asText()).isEqualTo("KONBINI");
        assertThat(place.get("categoryLabel").asText()).isEqualTo("Cửa hàng tiện lợi (konbini)");
        assertThat(place.get("prohibited").asBoolean()).isFalse();
        assertThat(place.get("colorIndex").asInt()).isEqualTo(2);
        assertThat(place.get("startedOn").asText()).isEqualTo("2026-04-01");
        assertThat(place.get("endedOn").isNull()).isTrue();
        assertThat(place.get("archived").asBoolean()).isFalse();
        assertThat(place.get("shiftCount").asInt()).isZero();
        assertThat(tree(created).at("/data/warnings").isArray()).isTrue();

        JsonNode list = tree(getAs(me, PLACES)).get("data");
        assertThat(list.get("places")).hasSize(1);
        assertThat(list.get("categories")).hasSize(17);
        assertThat(list.at("/categories/0/code").asText()).isEqualTo("KONBINI");
        assertThat(list.get("colors").asInt()).isEqualTo(8);
        assertThat(list.at("/limits/activeMax").asInt()).isEqualTo(10);
        assertThat(list.at("/limits/totalMax").asInt()).isEqualTo(30);
        assertThat(list.at("/limits/nameMax").asInt()).isEqualTo(100);
        long prohibited = 0;
        for (JsonNode category : list.get("categories")) {
            if (category.get("prohibited").asBoolean()) {
                prohibited++;
            }
        }
        assertThat(prohibited).isEqualTo(5);

        // Category left out → OTHER, colour → 0
        JsonNode other = tree(postAs(me, PLACES, "{\"name\":\"Gia sư\"}")).at("/data/place");
        assertThat(other.get("category").asText()).isEqualTo("OTHER");
        assertThat(other.get("colorIndex").asInt()).isZero();
    }

    @Test
    void everyProblemOfThePlaceIsAnsweredAtOnce() throws Exception {
        long me = member();
        ResultActions refused = postAs(me, PLACES, """
                {"name":"   ","prefectureCode":"99","category":"CASINO","colorIndex":8,
                 "startedOn":"2026-05-01","endedOn":"2026-04-01"}""");
        assertThat(status(refused)).isEqualTo(400);
        JsonNode answer = tree(refused);
        assertThat(answer.get("message").asText()).isEqualTo("Thông tin chưa hợp lệ.");
        assertThat(answer.at("/data/name").asText()).isEqualTo("Hãy nhập tên nơi làm.");
        assertThat(answer.at("/data/prefectureCode").isMissingNode()).isFalse();
        assertThat(answer.at("/data/category").isMissingNode()).isFalse();
        assertThat(answer.at("/data/colorIndex").isMissingNode()).isFalse();
        assertThat(answer.at("/data/endedOn").isMissingNode()).isFalse();
        assertThat(count("work_places", me)).isZero();

        String hundred = "ố".repeat(100);
        assertThat(status(postAs(me, PLACES, "{\"name\":\"" + hundred + "\"}"))).isEqualTo(201);
        ResultActions tooLong = postAs(me, PLACES, "{\"name\":\"" + hundred + "a\"}");
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/name").asText()).isEqualTo("Tên nơi làm tối đa 100 ký tự.");
    }

    @Test
    void tenActivePlacesAndThirtyInAll() throws Exception {
        long me = member();
        long first = 0;
        for (int i = 1; i <= 10; i++) {
            long id = place(me, "Nơi " + i);
            if (i == 1) {
                first = id;
            }
        }
        ResultActions eleventh = postAs(me, PLACES, "{\"name\":\"Nơi 11\"}");
        assertThat(status(eleventh)).isEqualTo(400);
        assertThat(tree(eleventh).get("message").asText())
                .isEqualTo("Bạn chỉ có thể có tối đa 10 nơi làm đang hoạt động.");
        assertThat(tree(eleventh).at("/data/places").asText())
                .isEqualTo("Bạn chỉ có thể có tối đa 10 nơi làm đang hoạt động.");

        // Archived places leave room for active ones, up to 30 in all
        assertThat(status(putAs(me, PLACES + "/" + first + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        int made = 10;
        while (made < 30) {
            long id = place(me, "Nơi thêm " + made);
            made++;
            if (made < 30) {
                assertThat(status(putAs(me, PLACES + "/" + id + "/archived", "{\"archived\":true}"))).isEqualTo(200);
            }
        }
        assertThat(count("work_places", me)).isEqualTo(30);
        // 10 active now: unarchiving one more is refused
        ResultActions unarchive = putAs(me, PLACES + "/" + first + "/archived", "{\"archived\":false}");
        assertThat(status(unarchive)).isEqualTo(400);
        assertThat(tree(unarchive).at("/data/places").asText())
                .isEqualTo("Bạn chỉ có thể có tối đa 10 nơi làm đang hoạt động.");
        // An active one archived: the 31st is refused by the total
        long active = jdbc.queryForObject(
                "SELECT MAX(id) FROM work_places WHERE user_id = ? AND archived_at IS NULL", Long.class, me);
        assertThat(status(putAs(me, PLACES + "/" + active + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        ResultActions thirtyFirst = postAs(me, PLACES, "{\"name\":\"Nơi 31\"}");
        assertThat(status(thirtyFirst)).isEqualTo(400);
        assertThat(tree(thirtyFirst).at("/data/places").asText()).isEqualTo("Bạn chỉ có thể lưu tối đa 30 nơi làm.");

        assertThat(tree(getAs(me, PLACES + "?archived=true")).at("/data/places")).hasSize(21);
        assertThat(tree(getAs(me, PLACES + "?archived=false")).at("/data/places")).hasSize(9);
        assertThat(tree(getAs(me, PLACES)).at("/data/places")).hasSize(30);
    }

    @Test
    void aProhibitedCategoryIsSavedOnlyAfterTheMemberConfirms() throws Exception {
        long me = member();
        String token = WorkWarnings.sha256("PROHIBITED_WORKPLACE|HOST_BAR");
        ResultActions asked = postAs(me, PLACES, "{\"name\":\"Bar X\",\"category\":\"HOST_BAR\"}");
        assertThat(status(asked)).isEqualTo(409);
        JsonNode answer = tree(asked);
        assertThat(answer.at("/data/code").asText()).isEqualTo("WMSG-05");
        assertThat(answer.at("/data/confirmToken").asText()).isEqualTo(token);
        assertThat(answer.at("/data/warnings").isArray()).isTrue();
        assertThat(answer.get("message").asText()).endsWith(" Bạn vẫn muốn lưu?");
        assertThat(count("work_places", me)).isZero();

        ResultActions wrongToken = postAs(me, PLACES,
                "{\"name\":\"Bar X\",\"category\":\"HOST_BAR\",\"confirmToken\":\"abc\"}");
        assertThat(status(wrongToken)).isEqualTo(409);

        ResultActions saved = postAs(me, PLACES,
                "{\"name\":\"Bar X\",\"category\":\"HOST_BAR\",\"confirmToken\":\"" + token + "\"}");
        assertThat(status(saved)).isEqualTo(201);
        assertThat(tree(saved).at("/data/place/prohibited").asBoolean()).isTrue();
        long bar = tree(saved).at("/data/place/id").asLong();

        // Renaming a place already in the group does not ask again
        ResultActions renamed = putAs(me, PLACES + "/" + bar, "{\"name\":\"Bar Y\",\"category\":\"HOST_BAR\"}");
        assertThat(status(renamed)).isEqualTo(200);
        assertThat(tree(renamed).at("/data/changed").asBoolean()).isTrue();

        // Changing a konbini to pachinko asks
        long konbini = place(me, "Lawson");
        String pachinko = "{\"name\":\"Lawson\",\"category\":\"PACHINKO_MAHJONG\"}";
        ResultActions change = putAs(me, PLACES + "/" + konbini, pachinko);
        assertThat(status(change)).isEqualTo(409);
        String changeToken = tree(change).at("/data/confirmToken").asText();
        assertThat(changeToken).isEqualTo(WorkWarnings.sha256("PROHIBITED_WORKPLACE|PACHINKO_MAHJONG"));
        assertThat(jdbc.queryForObject("SELECT category FROM work_places WHERE id = ?", String.class, konbini))
                .isEqualTo("KONBINI");
        ResultActions confirmed = putAs(me, PLACES + "/" + konbini,
                "{\"name\":\"Lawson\",\"category\":\"PACHINKO_MAHJONG\",\"confirmToken\":\"" + changeToken + "\"}");
        assertThat(status(confirmed)).isEqualTo(200);
        assertThat(tree(confirmed).at("/data/place/category").asText()).isEqualTo("PACHINKO_MAHJONG");
    }

    @Test
    void anUnchangedEditWritesNothing() throws Exception {
        long me = member();
        ResultActions created = postAs(me, PLACES,
                "{\"name\":\"FamilyMart\",\"prefectureCode\":\"13\",\"category\":\"KONBINI\",\"colorIndex\":3}");
        long id = tree(created).at("/data/place/id").asLong();
        Object updatedAt = jdbc.queryForObject("SELECT updated_at FROM work_places WHERE id = ?", Object.class, id);
        clock.advance(java.time.Duration.ofMinutes(5));

        ResultActions same = putAs(me, PLACES + "/" + id,
                "{\"name\":\" FamilyMart \",\"prefectureCode\":\"13\",\"category\":\"KONBINI\",\"colorIndex\":3}");
        assertThat(status(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        assertThat(tree(same).get("message").asText()).isEqualTo("Không có thay đổi nào.");
        assertThat(jdbc.queryForObject("SELECT updated_at FROM work_places WHERE id = ?", Object.class, id))
                .isEqualTo(updatedAt);

        ResultActions changed = putAs(me, PLACES + "/" + id,
                "{\"name\":\"FamilyMart Ueno\",\"prefectureCode\":\"13\",\"category\":\"KONBINI\",\"colorIndex\":3}");
        assertThat(tree(changed).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(changed).at("/data/place/name").asText()).isEqualTo("FamilyMart Ueno");
    }

    @Test
    void anArchivedPlaceTakesNoNewShiftButKeepsItsShifts() throws Exception {
        long me = member();
        long id = place(me, "Lawson");
        long shift = shift(me, id, "2026-12-18T18:00", "2026-12-18T22:00");
        ResultActions archived = putAs(me, PLACES + "/" + id + "/archived", "{\"archived\":true}");
        assertThat(tree(archived).at("/data/place/archived").asBoolean()).isTrue();
        assertThat(tree(archived).at("/data/place/shiftCount").asInt()).isEqualTo(1);

        ResultActions refused = postAs(me, "/api/me/work/shifts",
                shiftJson(id, "2026-12-19T18:00", "2026-12-19T22:00", 0, false, null));
        assertThat(status(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/workPlaceId").asText()).isEqualTo("Nơi làm này đã lưu trữ.");

        // The shift already there can still be changed at its own place
        ResultActions edited = putAs(me, "/api/me/work/shifts/" + shift,
                shiftJson(id, "2026-12-18T18:00", "2026-12-18T21:00", 0, false, null));
        assertThat(status(edited)).as(body(edited)).isEqualTo(200);

        ResultActions back = putAs(me, PLACES + "/" + id + "/archived", "{\"archived\":false}");
        assertThat(tree(back).at("/data/place/archived").asBoolean()).isFalse();
    }

    @Test
    void aPlaceWithShiftsIsDeletedOnlyWhenConfirmed() throws Exception {
        long me = member();
        long empty = place(me, "Trống");
        ResultActions gone = deleteAs(me, PLACES + "/" + empty);
        assertThat(status(gone)).isEqualTo(200);
        assertThat(tree(gone).at("/data/deletedShifts").asInt()).isZero();

        long id = place(me, "Lawson");
        shift(me, id, "2026-12-18T18:00", "2026-12-18T22:00");
        shift(me, id, "2026-12-19T18:00", "2026-12-19T22:00");
        ResultActions asked = deleteAs(me, PLACES + "/" + id);
        assertThat(status(asked)).isEqualTo(409);
        assertThat(tree(asked).get("message").asText())
                .isEqualTo("Nơi làm này còn 2 ca. Xóa nơi làm sẽ xóa cả các ca đó.");
        assertThat(tree(asked).at("/data/code").asText()).isEqualTo("WMSG-10");
        assertThat(tree(asked).at("/data/shiftCount").asInt()).isEqualTo(2);
        assertThat(count("work_shifts", me)).isEqualTo(2);

        ResultActions deleted = deleteAs(me, PLACES + "/" + id + "?confirm=true");
        assertThat(status(deleted)).isEqualTo(200);
        assertThat(tree(deleted).at("/data/deletedShifts").asInt()).isEqualTo(2);
        assertThat(count("work_shifts", me)).isZero();
        assertThat(count("work_places", me)).isZero();

        ResultActions missing = deleteAs(me, PLACES + "/" + id);
        assertThat(status(missing)).isEqualTo(404);
        assertThat(tree(missing).get("message").asText()).isEqualTo("Không tìm thấy nơi làm này.");
        assertThat(tree(missing).get("data").isNull()).isTrue();
    }

    @Test
    void payRecordsAndTemplatesAreNeverDeletedUnasked() throws Exception {
        long me = member();
        long id = place(me, "Family Mart");
        ResultActions record = postAs(me, "/api/me/work/pay-records", """
                {"workPlaceId":%d,"month":"2026-11","grossYen":90000}""".formatted(id));
        assertThat(status(record)).as(body(record)).isEqualTo(201);
        ResultActions asked = deleteAs(me, PLACES + "/" + id);
        assertThat(status(asked)).isEqualTo(409);
        assertThat(tree(asked).get("message").asText())
                .isEqualTo("Nơi làm này còn 1 bảng lương. Xóa nơi làm sẽ xóa cả các mục đó.");
        assertThat(tree(asked).at("/data/code").asText()).isEqualTo("WMSG-10");
        assertThat(tree(asked).at("/data/payRecordCount").asInt()).isEqualTo(1);
        assertThat(count("work_pay_records", me)).isEqualTo(1);

        ResultActions template = postAs(me, "/api/me/work/templates", """
                {"workPlaceId":%d,"weekdays":[1],"start":"10:00","end":"14:00","breakMinutes":0}""".formatted(id));
        assertThat(status(template)).as(body(template)).isEqualTo(201);
        shift(me, id, "2026-12-18T18:00", "2026-12-18T22:00");
        asked = deleteAs(me, PLACES + "/" + id);
        assertThat(tree(asked).get("message").asText())
                .isEqualTo("Nơi làm này còn 1 ca, 1 bảng lương và 1 ca mẫu. Xóa nơi làm sẽ xóa cả các mục đó.");
        assertThat(tree(asked).at("/data/templateCount").asInt()).isEqualTo(1);

        ResultActions deleted = deleteAs(me, PLACES + "/" + id + "?confirm=true");
        assertThat(status(deleted)).isEqualTo(200);
        assertThat(count("work_pay_records", me)).isZero();
        assertThat(count("work_shift_templates", me)).isZero();
        assertThat(count("work_places", me)).isZero();
    }
}
