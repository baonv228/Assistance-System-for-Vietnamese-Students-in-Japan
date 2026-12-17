package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The member Home's light summary (contract §6.6) and the 40-hours-a-week reminder LABOR_WEEK through the API
 * (D-13, contract §5): INFO only, never a confirmation.
 */
class Qa2SummaryFlowTest extends Qa2Support {

    @Test
    void withoutPlacesTheSummaryIsOnlyHasPlacesFalse() throws Exception {
        long me = member();
        JsonNode data = ok(getAs(me, BASE + "/summary"), 200);
        assertThat(data.path("hasPlaces").isBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("hasPlaces").asBoolean(true)).isFalse();
        Iterator<Map.Entry<String, JsonNode>> fields = data.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> f = fields.next();
            if (!f.getKey().equals("hasPlaces")) {
                assertThat(f.getValue().isNull()).as("nothing else computed: " + f.getKey()).isTrue();
            }
        }
    }

    @Test
    void theSummaryShowsTodayPendingAndTheNextShiftButNoMoney() throws Exception {
        long me = member();
        long p = place(me, "Lawson Ueno", TOKYO, 1300, 25, 500);
        planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 0);  // pending
        planned(me, p, LocalDateTime.of(2026, 12, 16, 11, 0), LocalDateTime.of(2026, 12, 16, 13, 0), 0);  // running
        long cancelled = planned(me, p, LocalDateTime.of(2026, 12, 17, 18, 0), LocalDateTime.of(2026, 12, 17, 22, 0), 0);
        ok(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"), 200);
        planned(me, p, LocalDateTime.of(2026, 12, 18, 9, 0), LocalDateTime.of(2026, 12, 18, 13, 0), 0);
        ok(postAs(me, BASE + "/pay-records", js(obj("workPlaceId", p, "month", "2026-11", "grossYen", 77_777))), 201);

        JsonNode data = ok(getAs(me, BASE + "/summary"), 200);
        assertThat(data.path("hasPlaces").asBoolean()).isTrue();
        assertThat(data.path("today").asText()).isEqualTo("2026-12-16");
        assertThat(data.path("status").asText()).isIn("NORMAL", "INFO", "WARNING", "LIMIT_REACHED", "LIMIT_EXCEEDED");
        assertThat(data.path("current").isObject()).as(data.toString()).isTrue();
        assertThat(data.path("pendingCount").asInt()).isEqualTo(1);
        JsonNode next = data.path("nextShift");
        assertThat(next.path("start").asText()).as("the first non-cancelled shift starting after now")
                .isEqualTo("2026-12-18T09:00");
        assertThat(next.path("end").asText()).isEqualTo("2026-12-18T13:00");
        assertThat(next.path("placeName").asText()).isEqualTo("Lawson Ueno");
        assertThat(next.path("colorIndex").asInt()).isEqualTo(2);
        assertThat(data.path("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        assertThat(moneyFields(data)).as("never money").isEmpty();
        assertThat(data.toString()).doesNotContain("77.777").doesNotContain("yên");
    }

    @Test
    void noShiftAheadMeansNoNextShift() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        done(me, p, LocalDateTime.of(2026, 12, 10, 9, 0), LocalDateTime.of(2026, 12, 10, 13, 0), 0);
        JsonNode data = ok(getAs(me, BASE + "/summary"), 200);
        assertThat(data.path("nextShift").isNull()).as(data.toString()).isTrue();
        assertThat(data.path("pendingCount").asInt()).isZero();
    }

    /**
     * Long vacation 24/12/2026–07/01/2027 (the 28-hour term rule is out of the way); week Mon 28/12 – Sun 03/01: Mon–Fri
     * 8 h + Sat 1 h = 41 h → LABOR_WEEK_INFO, INFO only, never in the confirmation. Exactly 40 h → nothing.
     */
    @Test
    void fortyOneHoursInAMondayToSundayWeekIsAnInfo() throws Exception {
        long me = member();
        long p = place(me, "Kho", null, null, null, null);
        ok(postAs(me, BASE + "/vacations", js(obj("name", "Nghỉ đông", "startDate", "2026-12-24",
                "endDate", "2027-01-07"))), 201);
        for (int d = 0; d < 5; d++) {
            LocalDate day = LocalDate.of(2026, 12, 28).plusDays(d);
            planned(me, p, day.atTime(9, 0), day.atTime(17, 0), 0);
        }
        JsonNode forty = ok(getAs(me, BASE + "/overview?date=2027-01-01"), 200);
        assertThat(warnings(forty.path("warnings"), "LABOR_WEEK_INFO")).as("exactly 40 h").isEmpty();

        String saturday = js(obj("workPlaceId", p, "start", "2027-01-02T09:00", "end", "2027-01-02T10:00",
                "breakMinutes", 0));
        JsonNode check = ok(postAs(me, BASE + "/shifts/check", saturday), 200);
        assertThat(warnings(check.path("warnings"), "LABOR_WEEK_INFO")).as(check.path("warnings").toString())
                .hasSize(1);
        assertThat(check.path("needsConfirmation").asBoolean(true)).as("INFO never asks").isFalse();
        planned(me, p, LocalDateTime.of(2027, 1, 2, 9, 0), LocalDateTime.of(2027, 1, 2, 10, 0), 0);

        JsonNode overview = ok(getAs(me, BASE + "/overview?date=2027-01-01"), 200);
        List<JsonNode> info = warnings(overview.path("warnings"), "LABOR_WEEK_INFO");
        assertThat(info).as(overview.path("warnings").toString()).hasSize(1);
        JsonNode w = info.get(0);
        assertThat(w.path("severity").asText()).isEqualTo("INFO");
        assertThat(w.path("ruleCode").asText()).isEqualTo("LABOR_WEEK");
        assertThat(w.path("from").asText()).isEqualTo("2026-12-28");
        assertThat(w.path("to").asText()).isEqualTo("2027-01-03");
        assertThat(w.path("basis").asText()).isEqualTo("PER_WEEK");
        assertThat(w.path("forecastMinutes").asInt()).isEqualTo(2460);
        assertThat(w.path("limitMinutes").asInt()).isEqualTo(2400);
        assertThat(w.path("message").asText()).isEqualTo("Tuần " + WorkFormat.range(LocalDate.of(2026, 12, 28),
                LocalDate.of(2027, 1, 3)) + " bạn làm " + WorkFormat.minutes(2460) + " ở tất cả nơi làm cộng lại, quá "
                + WorkFormat.minutes(2400) + "/tuần giờ chuẩn của Luật Lao động; phần vượt có thể được tính là làm thêm"
                + " giờ.");
    }
}
