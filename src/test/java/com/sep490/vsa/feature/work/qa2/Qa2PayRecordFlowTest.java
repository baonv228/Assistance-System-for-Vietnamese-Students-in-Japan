package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** "Bảng lương" (contract §6.5, D-27): what a place actually paid for a month, beside the estimate. */
class Qa2PayRecordFlowTest extends Qa2Support {

    private ResultActions postRecord(long user, Map<String, Object> body) throws Exception {
        return postAs(user, BASE + "/pay-records", js(body));
    }

    private long record(long user, long place, String month, long gross, Long transport, Long net) throws Exception {
        return ok(postRecord(user, obj("workPlaceId", place, "month", month, "grossYen", gross,
                "transportYen", transport, "netYen", net)), 201).at("/record/id").asLong();
    }

    private JsonNode records(long user, Integer year) throws Exception {
        return ok(getAs(user, BASE + "/pay-records" + (year == null ? "" : "?year=" + year)), 200);
    }

    @Test
    void aRecordStandsBesideTheEstimateOfItsCompletedShifts() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, 1000, 25, 200);
        done(me, p, LocalDateTime.of(2026, 11, 2, 9, 0), LocalDateTime.of(2026, 11, 2, 13, 0), 0);
        done(me, p, LocalDateTime.of(2026, 11, 3, 9, 0), LocalDateTime.of(2026, 11, 3, 13, 0), 0);
        planned(me, p, LocalDateTime.of(2026, 11, 4, 9, 0), LocalDateTime.of(2026, 11, 4, 13, 0), 0); // pending: not in

        JsonNode created = ok(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", 9_000,
                "transportYen", 400, "netYen", 8_000, "note", "Phiếu lương tháng 11")), 201).path("record");
        assertThat(created.path("workPlaceId").asLong()).isEqualTo(p);
        assertThat(created.path("placeName").asText()).isEqualTo("Lawson");
        assertThat(created.path("colorIndex").asInt()).isEqualTo(2);
        assertThat(created.path("month").asText()).isEqualTo("2026-11");
        assertThat(created.path("grossYen").asLong()).isEqualTo(9_000);
        assertThat(created.path("transportYen").asLong()).isEqualTo(400);
        assertThat(created.path("netYen").asLong()).isEqualTo(8_000);
        assertThat(created.path("note").asText()).isEqualTo("Phiếu lương tháng 11");
        JsonNode estimate = created.path("estimate");
        assertThat(estimate.path("grossYen").asLong()).as(estimate.toString()).isEqualTo(8_000 + 400);
        assertThat(estimate.path("transportYen").asLong()).isEqualTo(400);
        assertThat(estimate.path("minutesWithoutWage").asInt()).isZero();
        assertThat(estimate.path("shifts").asInt()).isEqualTo(2);
        assertThat(created.path("differenceYen").asLong()).isEqualTo(600);
        long id = created.path("id").asLong();

        JsonNode list = records(me, null);
        assertThat(list.path("year").asInt()).isEqualTo(2026);
        assertThat(list.at("/limits/grossMax").asLong()).isEqualTo(2_000_000);
        assertThat(list.at("/limits/noteMax").asInt()).isEqualTo(200);
        assertThat(list.path("records")).hasSize(1);
        assertThat(list.at("/records/0/id").asLong()).isEqualTo(id);
        assertThat(list.at("/records/0/differenceYen").asLong()).isEqualTo(600);

        String same = js(obj("workPlaceId", p, "month", "2026-11", "grossYen", 9_000, "transportYen", 400,
                "netYen", 8_000, "note", "Phiếu lương tháng 11"));
        assertThat(ok(putAs(me, BASE + "/pay-records/" + id, same), 200).path("changed").asBoolean(true)).isFalse();
        JsonNode changed = ok(putAs(me, BASE + "/pay-records/" + id, js(obj("workPlaceId", p, "month", "2026-11",
                "grossYen", 8_000))), 200);
        assertThat(changed.path("changed").asBoolean()).isTrue();
        assertThat(changed.at("/record/differenceYen").asLong()).isEqualTo(-400);
        assertThat(changed.at("/record/transportYen").isNull()).isTrue();
        assertThat(changed.at("/record/netYen").isNull()).isTrue();

        ok(deleteAs(me, BASE + "/pay-records/" + id), 200);
        assertThat(records(me, 2026).path("records")).isEmpty();
        ResultActions gone = putAs(me, BASE + "/pay-records/" + id, same);
        assertThat(status(gone)).isEqualTo(404);
        assertThat(tree(gone).path("message").asText()).isEqualTo("Không tìm thấy bảng lương này.");
        assertThat(status(deleteAs(me, BASE + "/pay-records/" + id))).isEqualTo(404);
    }

    @Test
    void everyBadFieldIsNamed() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1000);
        JsonNode fields = fields(postRecord(me, obj("workPlaceId", p, "month", "2026-13", "grossYen", -1,
                "note", "x".repeat(201))));
        assertThat(fields.path("month").asText()).isEqualTo("Tháng không hợp lệ.");
        assertThat(fields.path("grossYen").asText()).isEqualTo("Tổng lương từ 0 đến 2.000.000 yên.");
        assertThat(fields.has("note")).isTrue();

        fields = fields(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", 1000,
                "transportYen", 1001, "netYen", 1001)));
        assertThat(fields.path("transportYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");
        assertThat(fields.path("netYen").asText()).isEqualTo("Không được lớn hơn tổng lương.");

        assertThat(fields(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", 2_000_001)))
                .path("grossYen").asText()).isEqualTo("Tổng lương từ 0 đến 2.000.000 yên.");
        for (String month : new String[]{"2023-11", "2027-02", "2026-1", "2026-11-01", "abc", "2026/11", ""}) {
            assertThat(fields(postRecord(me, obj("workPlaceId", p, "month", month, "grossYen", 1000)))
                    .path("month").asText()).as(month).isEqualTo("Tháng không hợp lệ.");
        }
        for (Object gross : new Object[]{1.5, "mười nghìn", null, true}) {
            assertThat(fields(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", gross)))
                    .has("grossYen")).as("grossYen " + gross).isTrue();
        }
        assertThat(fields(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", 10,
                "transportYen", -1))).has("transportYen")).isTrue();
        assertThat(count("work_pay_records", me)).isZero();

        // the bounds: month of today − 3 years … month of today + 1 month; 0 and 2,000,000 yen; a 200-character note
        record(me, p, "2023-12", 0, null, null);
        record(me, p, "2027-01", 2_000_000, 2_000_000L, 2_000_000L);
        ok(postRecord(me, obj("workPlaceId", p, "month", "2026-10", "grossYen", 5, "note", "y".repeat(200))), 201);
        assertThat(count("work_pay_records", me)).isEqualTo(3);
    }

    @Test
    void oneRecordPerPlaceAndMonth() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Bánh mì", 1000);
        long first = record(me, p, "2026-11", 50_000, null, null);
        JsonNode conflict = conflict(postRecord(me, obj("workPlaceId", p, "month", "2026-11", "grossYen", 1)),
                "WMSG-16");
        assertThat(conflict.path("message").asText()).isEqualTo("Tháng 11/2026 của “Bánh mì” đã có bảng lương.");
        assertThat(conflict.at("/data/recordId").asLong()).isEqualTo(first);
        long october = record(me, p, "2026-10", 40_000, null, null);
        conflict(putAs(me, BASE + "/pay-records/" + october, js(obj("workPlaceId", p, "month", "2026-11",
                "grossYen", 40_000))), "WMSG-16");
        assertThat(count("work_pay_records", me)).isEqualTo(2);
    }

    @Test
    void archivedPlacesTakeRecordsAndTheListIsSortedAndFilteredByYear() throws Exception {
        long me = member();
        long b = placeWithWage(me, "B quán", 1000);
        long a = placeWithWage(me, "A quán", 1000);
        long c = placeWithWage(me, "C quán", 1000);
        archive(me, c);
        record(me, b, "2026-11", 1, null, null);
        record(me, a, "2026-11", 2, null, null);
        record(me, c, "2026-10", 3, null, null);
        record(me, a, "2025-12", 4, null, null);
        JsonNode list = records(me, 2026).path("records");
        assertThat(list).hasSize(3);
        assertThat(list.get(0).path("placeName").asText()).isEqualTo("A quán");
        assertThat(list.get(1).path("placeName").asText()).isEqualTo("B quán");
        assertThat(list.get(2).path("month").asText()).isEqualTo("2026-10");
        JsonNode y2025 = records(me, 2025).path("records");
        assertThat(y2025).hasSize(1);
        assertThat(y2025.get(0).path("grossYen").asLong()).isEqualTo(4);
    }

    @Test
    void theIncomeYearShowsWhatWasRecordedPerMonth() throws Exception {
        long me = member();
        long a = placeWithWage(me, "A", 1000);
        long b = placeWithWage(me, "B", 1000);
        record(me, a, "2026-11", 9_000, 400L, 8_000L);
        record(me, b, "2026-11", 5_000, null, null);
        JsonNode income = income(me, 2026);
        JsonNode recorded = month(income, "2026-11").path("recorded");
        assertThat(recorded.path("grossYen").asLong()).as(recorded.toString()).isEqualTo(14_000);
        assertThat(recorded.path("transportYen").asLong()).isEqualTo(400);
        assertThat(recorded.path("places").asInt()).isEqualTo(2);
        assertThat(month(income, "2026-10").path("recorded").isNull()).isTrue();
    }
}
