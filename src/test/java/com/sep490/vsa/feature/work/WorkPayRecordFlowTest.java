package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * "Bảng lương" (contract §6.5, D-27): what a place paid for a month next to the estimate of its worked shifts, the
 * record replacing the estimate in the comparison with the thresholds, the checks, WMSG-15/16 and the owner only.
 */
class WorkPayRecordFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String RECORDS = BASE + "/pay-records";

    @Autowired
    private WorkController controller;

    private long placeWithWage(long me, String name, int wage) throws Exception {
        ResultActions created = postAs(me, BASE + "/places", """
                {"name":"%s","category":"KONBINI","wage":{"hourlyWageYen":%d}}""".formatted(name, wage));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/place/id").asLong();
    }

    /** Twenty 4-hour COMPLETED shifts, Monday to Friday of four weeks from {@code monday}. */
    private void twentyShifts(long me, long placeId, LocalDate monday) {
        for (int week = 0; week < 4; week++) {
            for (int day = 0; day < 5; day++) {
                LocalDate date = monday.plusWeeks(week).plusDays(day);
                insertShift(me, placeId, date.atTime(10, 0), date.atTime(14, 0), "COMPLETED");
            }
        }
    }

    private ResultActions record(long me, String body) throws Exception {
        return postAs(me, RECORDS, body);
    }

    @Test
    void aPaySlipNextToTheEstimateAndInTheComparison() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1100);
        twentyShifts(me, lawson, LocalDate.of(2026, 10, 5));
        twentyShifts(me, lawson, LocalDate.of(2026, 11, 2));

        ResultActions created = record(me, """
                {"workPlaceId":%d,"month":"2026-10","grossYen":90000,"netYen":85000,"note":"  Có phụ cấp lễ  "}"""
                .formatted(lawson));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode record = tree(created).at("/data/record");
        assertThat(record.get("workPlaceId").asLong()).isEqualTo(lawson);
        assertThat(record.get("placeName").asText()).isEqualTo("Lawson");
        assertThat(record.get("month").asText()).isEqualTo("2026-10");
        assertThat(record.get("grossYen").asLong()).isEqualTo(90_000);
        assertThat(record.get("transportYen").isNull()).isTrue();
        assertThat(record.get("netYen").asLong()).isEqualTo(85_000);
        assertThat(record.get("note").asText()).isEqualTo("Có phụ cấp lễ");
        assertThat(record.at("/estimate/grossYen").asLong()).isEqualTo(88_000);
        assertThat(record.at("/estimate/shifts").asInt()).isEqualTo(20);
        assertThat(record.at("/estimate/minutesWithoutWage").asInt()).isZero();
        assertThat(record.get("differenceYen").asLong()).isEqualTo(2_000);

        ResultActions list = getAs(me, RECORDS + "?year=2026");
        assertThat(status(list)).as(body(list)).isEqualTo(200);
        JsonNode data = tree(list).get("data");
        assertThat(data.get("year").asInt()).isEqualTo(2026);
        assertThat(data.get("records")).hasSize(1);
        assertThat(data.at("/records/0/differenceYen").asLong()).isEqualTo(2_000);
        assertThat(data.get("limits").toString()).isEqualTo("{\"grossMax\":2000000,\"noteMax\":200}");
        assertThat(tree(getAs(me, RECORDS + "?year=2025")).at("/data/records")).isEmpty();

        // the income page: October's record replaces its estimate in the comparison, November keeps the estimate
        JsonNode income = tree(getAs(me, BASE + "/income?year=2026")).get("data");
        assertThat(income.at("/months/9/recorded/grossYen").asLong()).isEqualTo(90_000);
        assertThat(income.at("/months/9/recorded/transportYen").asLong()).isZero();
        assertThat(income.at("/months/9/recorded/netYen").asLong()).isEqualTo(85_000);
        assertThat(income.at("/months/9/recorded/places").asInt()).isEqualTo(1);
        assertThat(income.at("/months/9/actual/grossYen").asLong()).isEqualTo(88_000);
        assertThat(income.at("/months/10/recorded").isNull()).isTrue();
        assertThat(income.at("/thresholds/comparableYen").asLong()).isEqualTo(90_000 + 88_000);
    }

    @Test
    void transportOfTheSlipIsLeftOutOfTheComparisonUpTo150000AMonth() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1100);
        ResultActions created = record(me, """
                {"workPlaceId":%d,"month":"2026-11","grossYen":200000,"transportYen":20000}""".formatted(lawson));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        assertThat(tree(created).at("/data/record/estimate/grossYen").asLong()).isZero();
        assertThat(tree(created).at("/data/record/differenceYen").asLong()).isEqualTo(200_000);
        JsonNode income = tree(getAs(me, BASE + "/income?year=2026")).get("data");
        assertThat(income.at("/thresholds/comparableYen").asLong()).isEqualTo(180_000);
    }

    @Test
    void editingAndDeleting() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1100);
        long id = tree(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":50000}".formatted(lawson)))
                .at("/data/record/id").asLong();
        ResultActions same = putAs(me, RECORDS + "/" + id,
                "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":50000}".formatted(lawson));
        assertThat(status(same)).as(body(same)).isEqualTo(200);
        assertThat(tree(same).at("/data/changed").asBoolean()).isFalse();
        assertThat(tree(same).get("message").asText()).isEqualTo("Không có thay đổi nào.");

        ResultActions changed = putAs(me, RECORDS + "/" + id, """
                {"workPlaceId":%d,"month":"2026-10","grossYen":52000,"transportYen":2000,"netYen":48000}"""
                .formatted(lawson));
        assertThat(status(changed)).as(body(changed)).isEqualTo(200);
        assertThat(tree(changed).at("/data/changed").asBoolean()).isTrue();
        assertThat(tree(changed).at("/data/record/month").asText()).isEqualTo("2026-10");
        assertThat(tree(changed).at("/data/record/transportYen").asLong()).isEqualTo(2_000);

        ResultActions deleted = deleteAs(me, RECORDS + "/" + id);
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        assertThat(tree(deleted).at("/data/deleted").asBoolean()).isTrue();
        assertThat(count("work_pay_records", me)).isZero();
        ResultActions gone = putAs(me, RECORDS + "/" + id,
                "{\"workPlaceId\":%d,\"month\":\"2026-10\",\"grossYen\":1}".formatted(lawson));
        assertThat(status(gone)).isEqualTo(404);
        assertThat(tree(gone).get("message").asText()).isEqualTo("Không tìm thấy bảng lương này.");
    }

    @Test
    void oneRecordPerPlaceAndMonthWmsg16() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1100);
        long family = place(me, "FamilyMart");
        long first = tree(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":1000}".formatted(lawson)))
                .at("/data/record/id").asLong();
        ResultActions again = record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":2000}".formatted(lawson));
        assertThat(status(again)).as(body(again)).isEqualTo(409);
        assertThat(tree(again).get("message").asText()).isEqualTo("Tháng 11/2026 của “Lawson” đã có bảng lương.");
        assertThat(tree(again).at("/data/code").asText()).isEqualTo("WMSG-16");
        assertThat(tree(again).at("/data/recordId").asLong()).isEqualTo(first);
        // another place the same month is fine; moving it onto Lawson's month is not
        long second = tree(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":3000}".formatted(family)))
                .at("/data/record/id").asLong();
        ResultActions moved = putAs(me, RECORDS + "/" + second,
                "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":3000}".formatted(lawson));
        assertThat(status(moved)).isEqualTo(409);
        assertThat(tree(moved).at("/data/code").asText()).isEqualTo("WMSG-16");
        // an archived place still takes records
        assertThat(status(putAs(me, BASE + "/places/" + family + "/archived", "{\"archived\":true}"))).isEqualTo(200);
        assertThat(status(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-10\",\"grossYen\":3000}".formatted(family))))
                .isEqualTo(201);
        assertThat(count("work_pay_records", me)).isEqualTo(3);
    }

    @Test
    void everyFieldErrorAtOnce() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions bad = record(me, """
                {"month":"2023-11","grossYen":2000001,"transportYen":-1,"netYen":"x","note":"%s"}"""
                .formatted("a".repeat(201)));
        assertThat(status(bad)).as(body(bad)).isEqualTo(400);
        JsonNode fields = tree(bad).get("data");
        assertThat(fields.get("workPlaceId").asText()).isEqualTo("Hãy chọn nơi làm.");
        assertThat(fields.get("month").asText()).isEqualTo("Tháng không hợp lệ.");
        assertThat(fields.get("grossYen").asText()).isEqualTo("Tổng lương từ 0 đến 2.000.000 yên.");
        assertThat(fields.get("transportYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");
        assertThat(fields.get("netYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");
        assertThat(fields.get("note").asText()).isEqualTo("Ghi chú tối đa 200 ký tự.");

        ResultActions above = record(me, """
                {"workPlaceId":%d,"month":"2027-02","grossYen":1000,"transportYen":1001,"netYen":1001}"""
                .formatted(lawson));
        assertThat(status(above)).isEqualTo(400);
        assertThat(tree(above).at("/data/month").asText()).isEqualTo("Tháng không hợp lệ.");
        assertThat(tree(above).at("/data/transportYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");
        assertThat(tree(above).at("/data/netYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");

        for (String month : List.of("2026-13", "2026-1", "11/2026", "2026-11-01")) {
            ResultActions wrong = record(me, "{\"workPlaceId\":%d,\"month\":\"%s\",\"grossYen\":1}"
                    .formatted(lawson, month));
            assertThat(status(wrong)).as(month).isEqualTo(400);
            assertThat(tree(wrong).at("/data/month").asText()).isEqualTo("Tháng không hợp lệ.");
        }
        ResultActions noGross = record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\"}".formatted(lawson));
        assertThat(status(noGross)).isEqualTo(400);
        assertThat(tree(noGross).at("/data/grossYen").asText()).isEqualTo("Tổng lương từ 0 đến 2.000.000 yên.");
        // the edges are fine: 36 months back, next month, 0 and 2,000,000 yên
        assertThat(status(record(me, "{\"workPlaceId\":%d,\"month\":\"2023-12\",\"grossYen\":0}".formatted(lawson))))
                .isEqualTo(201);
        assertThat(status(record(me, "{\"workPlaceId\":%d,\"month\":\"2027-01\",\"grossYen\":2000000,\"transportYen\":2000000}"
                .formatted(lawson)))).isEqualTo(201);
        assertThat(status(getAs(me, RECORDS + "?year=1999"))).isEqualTo(400);
        assertThat(count("work_pay_records", me)).isEqualTo(2);
    }

    @Test
    void anotherMembersPlaceOrRecordAnswersLikeAMissingOne() throws Exception {
        long me = member();
        long other = member();
        long mine = place(me, "Lawson");
        long theirs = place(other, "B's Lawson");
        long theirRecord = tree(record(other, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":7000}"
                .formatted(theirs))).at("/data/record/id").asLong();

        expectNotFound(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":1}".formatted(theirs)),
                WorkException.PLACE_NOT_FOUND);
        expectNotFound(putAs(me, RECORDS + "/" + theirRecord,
                "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":1}".formatted(mine)),
                WorkException.PAY_RECORD_NOT_FOUND);
        expectNotFound(deleteAs(me, RECORDS + "/" + theirRecord), WorkException.PAY_RECORD_NOT_FOUND);
        assertThat(tree(getAs(me, RECORDS)).at("/data/records")).isEmpty();
        // my own record cannot be moved to their place either
        long myRecord = tree(record(me, "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":1}".formatted(mine)))
                .at("/data/record/id").asLong();
        expectNotFound(putAs(me, RECORDS + "/" + myRecord,
                "{\"workPlaceId\":%d,\"month\":\"2026-11\",\"grossYen\":1}".formatted(theirs)),
                WorkException.PLACE_NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT gross_yen FROM work_pay_records WHERE id = ?", Long.class,
                theirRecord)).isEqualTo(7000);
    }

    @Test
    void guestsStaffAndTheSwitch() throws Exception {
        long me = member();
        assertThat(mvc.perform(get(RECORDS)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post(RECORDS).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            long staff = user(role, "ACTIVE");
            ResultActions read = getAs(staff, role, RECORDS);
            assertThat(status(read)).as(role).isEqualTo(403);
            assertThat(tree(read).get("message").asText()).isEqualTo("Bạn không có quyền thực hiện thao tác này.");
            assertThat(status(postAs(staff, role, RECORDS, "{}"))).as(role).isEqualTo(403);
        }
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions off = getAs(me, RECORDS);
            assertThat(status(off)).isEqualTo(404);
            assertThat(tree(off).get("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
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
