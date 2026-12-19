package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The QA report of 16/12/2026 on senpaioi.com/work: BUG-W001 (hours by place of a shift across the week boundary),
 * BUG-W002 (the simulation's result taken from another date's warning) and BUG-W003 (its "before" taken from that other
 * date), with the regression cases REG-01 … REG-15 of the report. Dates as in the report: the long vacation
 * 24/12/2026–07/01/2027, the week Mon 28/12/2026 – Sun 03/01/2027. The clock: Wednesday 16/12/2026 12:00 Japan time
 * unless a test moves it.
 */
class WorkSimulationFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    // ---------------------------------------------------------------- BUG-W001: totals by place

    @Test
    @DisplayName("BUG-W001 / REG-01 Ca vắt qua tuần: tổng theo nơi làm bằng tổng lịch tuần và tổng thống kê")
    void aShiftAcrossTheWeekBoundaryCountsByPlaceLikeTheCalendar() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        shift(me, konbini, "2026-12-27T20:00", "2026-12-28T04:00");

        // Only shift A: its 240 minutes of Monday 28/12 are in the week, so is the place
        JsonNode onlyA = overview(me, "2026-12-28");
        assertThat(daySum(onlyA)).isEqualTo(240);
        assertThat(onlyA.at("/weekTotals/forecastMinutes").asInt()).isEqualTo(240);
        assertThat(onlyA.get("byPlace")).as(onlyA.get("byPlace").toString()).hasSize(1);
        assertThat(onlyA.at("/byPlace/0/name").asText()).isEqualTo("QA_TEST Konbini");
        assertThat(onlyA.at("/byPlace/0/plannedMinutes").asInt()).isEqualTo(240);
        assertThat(onlyA.at("/byPlace/0/actualMinutes").asInt()).isZero();

        shift(me, konbini, "2027-01-03T20:00", "2027-01-04T04:00");
        JsonNode week = overview(me, "2026-12-28");
        assertThat(daySum(week)).isEqualTo(480);
        assertThat(week.at("/weekTotals/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(placeSum(week.get("byPlace"))).as(week.get("byPlace").toString()).isEqualTo(480);
        // a reload reads the same
        assertThat(overview(me, "2026-12-28").get("byPlace")).isEqualTo(week.get("byPlace"));

        JsonNode stats = statistics(me, "2026-12-28", "2027-01-03", "WEEK");
        assertThat(stats.at("/totals/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(stats.get("buckets")).hasSize(1);
        assertThat(stats.at("/buckets/0/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(placeSum(stats.get("byPlace"))).isEqualTo(480);

        // the weeks around hold the other halves, nothing counted twice
        assertThat(placeSum(overview(me, "2026-12-21").get("byPlace"))).isEqualTo(240);
        assertThat(placeSum(overview(me, "2027-01-04").get("byPlace"))).isEqualTo(240);
        JsonNode threeWeeks = statistics(me, "2026-12-21", "2027-01-10", "WEEK");
        assertThat(threeWeeks.at("/totals/forecastMinutes").asInt()).isEqualTo(960);
        assertThat(placeSum(threeWeeks.get("byPlace"))).isEqualTo(960);
    }

    @Test
    @DisplayName("REG-02 Ca vắt qua tháng: mỗi tháng nhận đúng phần của mình")
    void aShiftAcrossTheMonthBoundarySplitsBetweenTheMonths() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        shift(me, konbini, "2026-11-30T20:00", "2026-12-01T04:00", 30, true);

        JsonNode months = statistics(me, "2026-11-01", "2026-12-31", "MONTH");
        assertThat(months.at("/buckets/0/label").asText()).isEqualTo("11/2026");
        // 30 minutes of break shared in proportion: 15 on each date
        assertThat(months.at("/buckets/0/actualMinutes").asInt()).isEqualTo(225);
        assertThat(months.at("/buckets/1/actualMinutes").asInt()).isEqualTo(225);
        assertThat(months.at("/totals/actualMinutes").asInt()).isEqualTo(450);
        assertThat(placeSum(months.get("byPlace"))).isEqualTo(450);

        JsonNode december = statistics(me, "2026-12-01", "2026-12-31", "MONTH");
        assertThat(december.at("/totals/actualMinutes").asInt()).isEqualTo(225);
        assertThat(placeSum(december.get("byPlace"))).isEqualTo(225);

        assertThat(overview(me, "2026-11-30").at("/monthTotals/actualMinutes").asInt()).isEqualTo(225);
        assertThat(overview(me, "2026-12-01").at("/monthTotals/actualMinutes").asInt()).isEqualTo(225);
        JsonNode week = overview(me, "2026-12-01");
        assertThat(week.at("/weekTotals/actualMinutes").asInt()).isEqualTo(450);
        assertThat(placeSum(week.get("byPlace"))).isEqualTo(450);
    }

    @Test
    @DisplayName("REG-03 Ca vắt qua năm: tháng 12/2026 và tháng 01/2027 mỗi bên một nửa")
    void aShiftAcrossTheNewYearSplitsBetweenTheYears() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        shift(me, konbini, "2026-12-31T20:00", "2027-01-01T04:00");

        JsonNode months = statistics(me, "2026-12-01", "2027-01-31", "MONTH");
        assertThat(months.at("/buckets/0/label").asText()).isEqualTo("12/2026");
        assertThat(months.at("/buckets/0/plannedMinutes").asInt()).isEqualTo(240);
        assertThat(months.at("/buckets/1/label").asText()).isEqualTo("01/2027");
        assertThat(months.at("/buckets/1/plannedMinutes").asInt()).isEqualTo(240);

        JsonNode january = statistics(me, "2027-01-01", "2027-01-31", "MONTH");
        assertThat(january.at("/totals/forecastMinutes").asInt()).isEqualTo(240);
        assertThat(placeSum(january.get("byPlace"))).isEqualTo(240);

        JsonNode newYear = overview(me, "2027-01-01");
        assertThat(newYear.at("/monthTotals/month").asText()).isEqualTo("2027-01");
        assertThat(newYear.at("/monthTotals/forecastMinutes").asInt()).isEqualTo(240);
        assertThat(overview(me, "2026-12-31").at("/monthTotals/forecastMinutes").asInt()).isEqualTo(240);
        assertThat(placeSum(newYear.get("byPlace"))).isEqualTo(480);
    }

    @Test
    @DisplayName("REG-04 Ca đã hủy không được tính vào tổng giờ, kể cả theo nơi làm")
    void aCancelledShiftCountsNowhere() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        long other = place(me, "QA_TEST Izakaya", "RESTAURANT");
        long cancelled = shift(me, other, "2026-12-27T20:00", "2026-12-28T04:00");
        assertThat(status(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", null))).isEqualTo(200);
        shift(me, konbini, "2026-12-29T10:00", "2026-12-29T12:00");

        JsonNode week = overview(me, "2026-12-28");
        assertThat(week.at("/weekTotals/forecastMinutes").asInt()).isEqualTo(120);
        assertThat(week.get("byPlace")).hasSize(1);
        assertThat(week.at("/byPlace/0/workPlaceId").asLong()).isEqualTo(konbini);
        JsonNode stats = statistics(me, "2026-12-21", "2027-01-03", "WEEK");
        assertThat(stats.at("/totals/forecastMinutes").asInt()).isEqualTo(120);
        assertThat(placeSum(stats.get("byPlace"))).isEqualTo(120);
        assertThat(stats.get("byPlace")).hasSize(1);
    }

    @Test
    @DisplayName("REG-15 Giờ đã làm và giờ dự kiến không bị trộn lẫn (lịch tuần, theo nơi làm, thống kê)")
    void actualAndPlannedMinutesStayApart() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        setJapanTime(LocalDate.of(2026, 12, 29), LocalTime.NOON);
        shift(me, konbini, "2026-12-27T20:00", "2026-12-28T04:00", 0, true);       // done: 240 on 28/12
        insertShift(me, konbini, LocalDateTime.of(2026, 12, 28, 10, 0), LocalDateTime.of(2026, 12, 28, 12, 0),
                "PLANNED");                                                           // waiting for confirmation: 120
        shift(me, konbini, "2027-01-03T20:00", "2027-01-04T04:00");                 // planned: 240 on 03/01

        JsonNode week = overview(me, "2026-12-28");
        assertThat(week.at("/weekTotals/actualMinutes").asInt()).isEqualTo(240);
        assertThat(week.at("/weekTotals/plannedMinutes").asInt()).isEqualTo(360);
        assertThat(week.at("/days/0/actualMinutes").asInt()).isEqualTo(240);
        assertThat(week.at("/days/0/plannedMinutes").asInt()).isEqualTo(120);
        assertThat(week.at("/days/0/pendingMinutes").asInt()).isEqualTo(120);
        assertThat(week.at("/days/6/plannedMinutes").asInt()).isEqualTo(240);
        assertThat(week.at("/byPlace/0/actualMinutes").asInt()).isEqualTo(240);
        assertThat(week.at("/byPlace/0/plannedMinutes").asInt()).isEqualTo(360);

        JsonNode stats = statistics(me, "2026-12-28", "2027-01-03", "WEEK");
        assertThat(stats.at("/totals/actualMinutes").asInt()).isEqualTo(240);
        assertThat(stats.at("/totals/plannedMinutes").asInt()).isEqualTo(360);
        assertThat(stats.at("/byPlace/0/actualMinutes").asInt()).isEqualTo(240);
        assertThat(stats.at("/byPlace/0/plannedMinutes").asInt()).isEqualTo(360);
    }

    // ---------------------------------------------------------------- BUG-W002 / BUG-W003: the simulation

    @Test
    @DisplayName("BUG-W002 / REG-08 Kỳ nghỉ, mô phỏng 479 phút ngày 25/12: kết quả là của ngày 25/12, chưa đạt giới hạn")
    void theSimulationSpeaksOfItsOwnDateNotOfAnotherWarning() throws Exception {
        long me = member();
        long konbini = winterVacationWithAFullDay(me);

        JsonNode data = check(me, konbini, "2026-12-25T08:00", "2026-12-25T16:59", 60, null);
        assertThat(data.get("minutes").asInt()).isEqualTo(479);
        JsonNode after = data.get("after");
        assertThat(after.get("rule").asText()).isEqualTo("VACATION_DAY");
        assertThat(after.get("to").asText()).isEqualTo("2026-12-25");
        assertThat(after.get("forecastMinutes").asInt()).isEqualTo(479);
        assertThat(after.get("limitMinutes").asInt()).isEqualTo(480);
        assertThat(after.get("remainingMinutes").asInt()).isEqualTo(1);
        assertThat(after.get("severity").asText()).isEqualTo("NORMAL");
        JsonNode before = data.get("before");
        assertThat(before.get("to").asText()).isEqualTo("2026-12-25");
        assertThat(before.get("forecastMinutes").asInt()).isZero();
        assertThat(data.get("addedMinutes").asInt()).isEqualTo(479);
        assertThat(data.get("needsConfirmation").asBoolean()).isFalse();

        // The full 27/12 is said apart, as a warning this shift does not change (with the break reminder of its shift)
        assertThat(onDate(data.get("warnings"), "2026-12-27")).as(data.get("warnings").toString()).isEmpty();
        List<JsonNode> other = ofRule(data.get("otherWarnings"), "VACATION_DAY");
        assertThat(other).as(data.get("otherWarnings").toString()).hasSize(1);
        assertThat(other.get(0).get("to").asText()).isEqualTo("2026-12-27");
        assertThat(other.get(0).get("severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(ofRule(data.get("otherWarnings"), "LABOR_BREAK")).hasSize(1);
        // the proposed shift's own break (60 minutes for 8 h 59 min at work) raises no reminder
        assertThat(ofRule(data.get("warnings"), "LABOR_BREAK")).isEmpty();
    }

    @Test
    @DisplayName("BUG-W003 / REG-05 / REG-09 Ngày chưa có ca: trước = 0, sau = 480, đạt giới hạn")
    void anEmptyDateStartsFromZero() throws Exception {
        long me = member();
        long konbini = winterVacationWithAFullDay(me);

        JsonNode data = check(me, konbini, "2026-12-25T08:00", "2026-12-25T17:00", 60, null);
        assertThat(data.get("minutes").asInt()).isEqualTo(480);
        assertThat(data.at("/before/to").asText()).isEqualTo("2026-12-25");
        assertThat(data.at("/before/forecastMinutes").asInt()).isZero();
        assertThat(data.at("/before/severity").asText()).isEqualTo("NORMAL");
        assertThat(data.at("/after/to").asText()).isEqualTo("2026-12-25");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(data.at("/after/remainingMinutes").asInt()).isZero();
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(data.get("addedMinutes").asInt()).isEqualTo(480);
        assertThat(data.get("needsConfirmation").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("REG-10 Kỳ nghỉ, mô phỏng 481 phút: vượt giới hạn và cần xác nhận khi lưu")
    void oneMinuteOverTheDayLimitAsksForConfirmation() throws Exception {
        long me = member();
        long konbini = winterVacationWithAFullDay(me);

        JsonNode data = check(me, konbini, "2026-12-25T08:00", "2026-12-25T17:01", 60, null);
        assertThat(data.at("/after/to").asText()).isEqualTo("2026-12-25");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(481);
        assertThat(data.at("/after/exceededMinutes").asInt()).isEqualTo(1);
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(data.at("/before/forecastMinutes").asInt()).isZero();
        assertThat(data.get("needsConfirmation").asBoolean()).isTrue();
        List<JsonNode> own = onDate(data.get("warnings"), "2026-12-25");
        assertThat(own).as(data.get("warnings").toString()).anySatisfy(w -> {
            assertThat(w.get("ruleCode").asText()).isEqualTo("VACATION_DAY");
            assertThat(w.get("severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        });
    }

    @Test
    @DisplayName("REG-06 Ngày đã có 3 giờ, mô phỏng thêm 4 giờ: trước 180, sau 420 (kỳ nghỉ và kỳ học)")
    void threeHoursThenFourMore() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);
        shift(me, konbini, "2026-12-25T08:00", "2026-12-25T11:00");
        JsonNode vacation = check(me, konbini, "2026-12-25T13:00", "2026-12-25T17:00", 0, null);
        assertThat(vacation.at("/before/forecastMinutes").asInt()).isEqualTo(180);
        assertThat(vacation.at("/after/forecastMinutes").asInt()).isEqualTo(420);
        assertThat(vacation.get("addedMinutes").asInt()).isEqualTo(240);

        // a term date: the 7-date windows holding Wednesday 20/01/2027, the first (14–20/01) of equal ones shown
        shift(me, konbini, "2027-01-20T08:00", "2027-01-20T11:00");
        JsonNode term = check(me, konbini, "2027-01-20T13:00", "2027-01-20T17:00", 0, null);
        assertThat(term.at("/after/rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(term.at("/after/from").asText()).isEqualTo("2027-01-14");
        assertThat(term.at("/after/to").asText()).isEqualTo("2027-01-20");
        assertThat(term.at("/before/to").asText()).isEqualTo("2027-01-20");
        assertThat(term.at("/before/forecastMinutes").asInt()).isEqualTo(180);
        assertThat(term.at("/after/forecastMinutes").asInt()).isEqualTo(420);
        assertThat(term.get("addedMinutes").asInt()).isEqualTo(240);
    }

    @Test
    @DisplayName("REG-07 Cảnh báo nặng hơn ở ngày không liên quan không thay kết quả mô phỏng")
    void aWorseWarningElsewhereStaysApart() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);
        // 27/12 already over its 8 hours (written straight into the table, as an older record could be)
        insertShift(me, konbini, LocalDateTime.of(2026, 12, 27, 8, 0), LocalDateTime.of(2026, 12, 27, 17, 0),
                "PLANNED");

        JsonNode data = check(me, konbini, "2026-12-25T10:00", "2026-12-25T12:00", 0, null);
        assertThat(data.at("/after/to").asText()).isEqualTo("2026-12-25");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(120);
        assertThat(data.at("/after/severity").asText()).isEqualTo("NORMAL");
        assertThat(data.at("/before/forecastMinutes").asInt()).isZero();
        assertThat(data.get("needsConfirmation").asBoolean()).isFalse();
        assertThat(onDate(data.get("warnings"), "2026-12-27")).isEmpty();
        assertThat(onDate(data.get("otherWarnings"), "2026-12-27")).anySatisfy(w ->
                assertThat(w.get("severity").asText()).isEqualTo("LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("REG-07 Tuần học đã vượt 28 giờ ngay trước kỳ nghỉ không thay kết quả của ngày nghỉ đầu tiên")
    void aHeavyTermWeekBeforeTheVacationStaysApart() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);
        // 18/12–23/12: six term dates of 290 minutes = 1740 > 1680
        for (int d = 18; d <= 23; d++) {
            insertShift(me, konbini, LocalDateTime.of(2026, 12, d, 9, 0), LocalDateTime.of(2026, 12, d, 13, 50),
                    "PLANNED");
        }

        JsonNode data = check(me, konbini, "2026-12-24T10:00", "2026-12-24T12:00", 0, null);
        assertThat(data.at("/after/rule").asText()).as(data.toString()).isEqualTo("VACATION_DAY");
        assertThat(data.at("/after/to").asText()).isEqualTo("2026-12-24");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(120);
        assertThat(data.at("/after/severity").asText()).isEqualTo("NORMAL");
        assertThat(data.get("needsConfirmation").asBoolean()).isFalse();
        assertThat(ofRule(data.get("warnings"), "TERM_WEEK")).as(data.get("warnings").toString()).isEmpty();
        assertThat(ofRule(data.get("otherWarnings"), "TERM_WEEK")).isNotEmpty();
    }

    @Test
    @DisplayName("REG-11 Mô phỏng sửa ca: không cộng trùng ca cũ, trước = các ca khác của ngày")
    void anEditLeavesTheOldVersionOut() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);
        long morning = shift(me, konbini, "2026-12-25T08:00", "2026-12-25T12:00");
        shift(me, konbini, "2026-12-25T13:00", "2026-12-25T16:00");

        JsonNode data = check(me, konbini, "2026-12-25T08:00", "2026-12-25T13:00", 0, morning);
        assertThat(data.get("blocking")).isEmpty();
        assertThat(data.at("/before/forecastMinutes").asInt()).isEqualTo(180);
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(data.get("addedMinutes").asInt()).isEqualTo(300);
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(data.get("needsConfirmation").asBoolean()).isFalse();
        // capacity of the date without the shift being edited
        assertThat(data.get("maxAdditionalMinutes").asInt()).isEqualTo(300);
    }

    @Test
    @DisplayName("REG-12 Kỳ học: ca thuộc nhiều cửa sổ 7 ngày, lấy cửa sổ nặng nhất trong các cửa sổ chứa ca")
    void everyWindowHoldingTheShiftIsChecked() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        // Thursday–Saturday 21–23/01/2027: 600 + 600 + 400 = 1600 minutes
        shift(me, konbini, "2027-01-21T08:00", "2027-01-21T18:00");
        shift(me, konbini, "2027-01-22T08:00", "2027-01-22T18:00");
        shift(me, konbini, "2027-01-23T08:00", "2027-01-23T14:40");

        // Wednesday 20/01, 2 hours: the window 14–20/01 holds 120, the windows 17–23 … 20–26/01 hold 1720
        JsonNode data = check(me, konbini, "2027-01-20T10:00", "2027-01-20T12:00", 0, null);
        assertThat(data.at("/after/rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(data.at("/after/from").asText()).isEqualTo("2027-01-17");
        assertThat(data.at("/after/to").asText()).isEqualTo("2027-01-23");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(1720);
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(data.at("/before/to").asText()).isEqualTo("2027-01-23");
        assertThat(data.at("/before/forecastMinutes").asInt()).isEqualTo(1600);
        assertThat(data.at("/before/severity").asText()).isEqualTo("WARNING");
        assertThat(data.get("addedMinutes").asInt()).isEqualTo(120);
        assertThat(data.get("needsConfirmation").asBoolean()).isTrue();
        assertThat(ofRule(data.get("warnings"), "TERM_WEEK")).anySatisfy(w ->
                assertThat(w.get("severity").asText()).isEqualTo("LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("Ca qua nửa đêm trong kỳ nghỉ: trước và sau được so theo cùng một cách tính")
    void aNightShiftIsComparedUnderOneAllocation() throws Exception {
        long me = member();
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);

        JsonNode data = check(me, konbini, "2026-12-25T20:00", "2026-12-26T04:00", 0, null);
        assertThat(data.get("crossesMidnight").asBoolean()).isTrue();
        // all 480 minutes on the start date is the stricter reading (240 + 240 when split at midnight)
        assertThat(data.get("allocation").asText()).isEqualTo("START_DAY");
        assertThat(data.at("/after/to").asText()).isEqualTo("2026-12-25");
        assertThat(data.at("/after/forecastMinutes").asInt()).isEqualTo(480);
        assertThat(data.at("/after/severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(data.at("/before/forecastMinutes").asInt()).isZero();
        assertThat(data.get("addedMinutes").asInt()).isEqualTo(480);

        JsonNode day = check(me, konbini, "2026-12-25T10:00", "2026-12-25T12:00", 0, null);
        assertThat(day.get("allocation").asText()).isEqualTo("SPLIT");
    }

    @Test
    @DisplayName("REG-13 / REG-14 Mô phỏng không ghi gì vào cơ sở dữ liệu và không tạo thông báo")
    void simulatingWritesNothingAndNotifiesNobody() throws Exception {
        long me = member();
        long konbini = winterVacationWithAFullDay(me);
        long[] before = counts(me);
        int notificationsBefore = notifications(me);

        JsonNode over = check(me, konbini, "2026-12-27T18:00", "2026-12-27T22:00", 0, null);
        assertThat(over.get("needsConfirmation").asBoolean()).isTrue();
        check(me, konbini, "2026-12-25T08:00", "2026-12-25T16:59", 60, null);
        long full = jdbc.queryForObject("SELECT MIN(id) FROM work_shifts WHERE user_id = ?", Long.class, me);
        check(me, konbini, "2026-12-27T09:00", "2026-12-27T18:00", 0, full);

        assertThat(counts(me)).containsExactly(before);
        assertThat(notifications(me)).isEqualTo(notificationsBefore).isZero();
        // the real save still asks: 27/12 would go over its 8 hours
        ResultActions save = postAs(me, BASE + "/shifts", shiftJson(konbini, "2026-12-27T18:00",
                "2026-12-27T22:00", 0, false, null));
        assertThat(status(save)).as(body(save)).isEqualTo(409);
    }

    // ---------------------------------------------------------------- helpers

    /** Vacation 24/12/2026–07/01/2027 and one full day (27/12 08:00–16:00 = 480 minutes) at "QA_TEST Konbini". */
    private long winterVacationWithAFullDay(long me) throws Exception {
        long konbini = place(me, "QA_TEST Konbini");
        assertThat(status(postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-24\",\"endDate\":\"2027-01-07\"}"))).isEqualTo(201);
        shift(me, konbini, "2026-12-27T08:00", "2026-12-27T16:00");
        JsonNode full = overview(me, "2026-12-28");
        assertThat(full).isNotNull();
        return konbini;
    }

    private JsonNode check(long me, long placeId, String start, String end, int breakMinutes, Long shiftId)
            throws Exception {
        ResultActions result = postAs(me, BASE + "/shifts/check", "{\"workPlaceId\":" + placeId + ",\"start\":\""
                + start + "\",\"end\":\"" + end + "\",\"breakMinutes\":" + breakMinutes
                + (shiftId == null ? "" : ",\"shiftId\":" + shiftId) + "}");
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return tree(result).get("data");
    }

    private JsonNode overview(long me, String date) throws Exception {
        ResultActions result = getAs(me, BASE + "/overview?date=" + date);
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return tree(result).get("data");
    }

    private JsonNode statistics(long me, String from, String to, String by) throws Exception {
        ResultActions result = getAs(me, BASE + "/statistics?from=" + from + "&to=" + to + "&by=" + by);
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return tree(result).get("data");
    }

    private static int daySum(JsonNode overview) {
        int sum = 0;
        for (JsonNode day : overview.get("days")) {
            sum += day.get("forecastMinutes").asInt();
        }
        return sum;
    }

    private static int placeSum(JsonNode byPlace) {
        int sum = 0;
        for (JsonNode place : byPlace) {
            sum += place.get("actualMinutes").asInt() + place.get("plannedMinutes").asInt();
        }
        return sum;
    }

    /** The warnings whose last date is {@code day}; an absent list counts as empty. */
    private static List<JsonNode> onDate(JsonNode warnings, String day) {
        List<JsonNode> out = new ArrayList<>();
        if (warnings != null) {
            for (JsonNode w : warnings) {
                if (day.equals(w.path("to").asText())) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    private static List<JsonNode> ofRule(JsonNode warnings, String ruleCode) {
        List<JsonNode> out = new ArrayList<>();
        if (warnings != null) {
            for (JsonNode w : warnings) {
                if (ruleCode.equals(w.path("ruleCode").asText())) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    private long[] counts(long me) {
        return new long[]{count("work_shifts", me), count("work_places", me), count("work_vacations", me),
                count("work_alert_marks", me),
                jdbc.queryForObject("SELECT COALESCE(SUM(UNIX_TIMESTAMP(updated_at)), 0) FROM work_shifts WHERE user_id = ?",
                        Long.class, me)};
    }

    private int notifications(long me) {
        return count("notifications", me);
    }
}
