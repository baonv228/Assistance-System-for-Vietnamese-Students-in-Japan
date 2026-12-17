package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * "Thu nhập ước tính" (contract §6.3, BR-W19, BR-W13, D-19…D-21, D-26): the wage version of each shift's start date
 * end to end (October stays 88,000 yên after a raise from November), worked versus planned, by month and place, the
 * notices, the reference thresholds and the overview's money line. Every figure is an estimate before tax.
 */
class WorkIncomeFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    @Autowired
    private WorkController controller;

    /** Twenty 4-hour COMPLETED shifts (10:00–14:00), Monday to Friday of the four weeks starting on {@code monday}. */
    private void twentyShifts(long me, long placeId, LocalDate monday) {
        for (int week = 0; week < 4; week++) {
            for (int day = 0; day < 5; day++) {
                LocalDate date = monday.plusWeeks(week).plusDays(day);
                insertShift(me, placeId, date.atTime(10, 0), date.atTime(14, 0), "COMPLETED");
            }
        }
    }

    private long placeWithWage(long me, String name, int wage) throws Exception {
        ResultActions created = postAs(me, BASE + "/places", """
                {"name":"%s","category":"KONBINI","wage":{"hourlyWageYen":%d}}""".formatted(name, wage));
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/place/id").asLong();
    }

    private JsonNode income(long me, String query) throws Exception {
        ResultActions read = getAs(me, BASE + "/income" + query);
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        return tree(read).get("data");
    }

    @Test
    void aRaiseFromNovemberLeavesOctoberAsItWas() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1100);
        twentyShifts(me, lawson, LocalDate.of(2026, 10, 5));
        twentyShifts(me, lawson, LocalDate.of(2026, 11, 2));

        JsonNode before = income(me, "?year=2026");
        assertThat(before.at("/months/9/month").asText()).isEqualTo("2026-10");
        assertThat(before.at("/months/9/actual/grossYen").asLong()).isEqualTo(88_000);
        assertThat(before.at("/months/10/actual/grossYen").asLong()).isEqualTo(88_000);

        ResultActions raise = postAs(me, BASE + "/places/" + lawson + "/wages",
                "{\"effectiveFrom\":\"2026-11-01\",\"hourlyWageYen\":1200}");
        assertThat(status(raise)).as(body(raise)).isEqualTo(201);

        JsonNode data = income(me, "?year=2026");
        assertThat(data.get("year").asInt()).isEqualTo(2026);
        assertThat(data.get("today").asText()).isEqualTo("2026-12-16");
        assertThat(data.get("months")).hasSize(12);
        JsonNode october = data.at("/months/9");
        assertThat(october.at("/actual/grossYen").asLong()).isEqualTo(88_000);
        assertThat(october.at("/actual/baseYen").asLong()).isEqualTo(88_000);
        assertThat(october.at("/actual/shifts").asInt()).isEqualTo(20);
        assertThat(october.at("/actual/minutes").asInt()).isEqualTo(4800);
        assertThat(october.at("/actual/workDays").asInt()).isEqualTo(20);
        assertThat(october.at("/actual/nightYen").asLong()).isZero();
        assertThat(october.at("/actual/overtimeYen").asLong()).isZero();
        assertThat(october.at("/forecast/grossYen").asLong()).isEqualTo(88_000);
        assertThat(october.get("recorded").isNull()).isTrue();
        JsonNode november = data.at("/months/10");
        assertThat(november.get("month").asText()).isEqualTo("2026-11");
        assertThat(november.at("/actual/grossYen").asLong()).isEqualTo(96_000);
        assertThat(november.at("/forecast/grossYen").asLong()).isEqualTo(96_000);
        assertThat(data.at("/months/0/actual/grossYen").asLong()).isZero();
        assertThat(data.at("/totals/actual/grossYen").asLong()).isEqualTo(184_000);
        assertThat(data.at("/totals/forecast/grossYen").asLong()).isEqualTo(184_000);
        assertThat(data.at("/totals/actual/minutesWithoutWage").asInt()).isZero();

        assertThat(data.get("byPlace")).hasSize(1);
        assertThat(data.at("/byPlace/0/workPlaceId").asLong()).isEqualTo(lawson);
        assertThat(data.at("/byPlace/0/name").asText()).isEqualTo("Lawson");
        assertThat(data.at("/byPlace/0/wage/hourlyWageYen").asInt()).isEqualTo(1200);
        assertThat(data.at("/byPlace/0/actual/grossYen").asLong()).isEqualTo(184_000);

        // the reference thresholds of 2026: 184,000 yên is below each of them
        assertThat(data.at("/thresholds/comparableYen").asLong()).isEqualTo(184_000);
        assertThat(data.at("/thresholds/basis").asText()).isEqualTo(WorkIncomeService.BASIS);
        JsonNode statuses = data.at("/thresholds/statuses");
        assertThat(statuses).isNotEmpty();
        for (JsonNode s : statuses) {
            assertThat(s.get("taxYear").asInt()).isEqualTo(2026);
            assertThat(s.get("level").asText()).isEqualTo("BELOW");
            assertThat(s.get("remainingYen").asLong()).isEqualTo(s.get("amountYen").asLong() - 184_000);
            assertThat(s.get("sourceUrl").asText()).startsWith("https://");
        }

        assertThat(data.at("/rules/nightPremiumPct").asInt()).isEqualTo(25);
        assertThat(data.at("/rules/overtimePremiumPct").asInt()).isEqualTo(25);
        assertThat(data.at("/rules/commuteNontaxYen").asInt()).isEqualTo(150_000);
        assertThat(data.at("/rules/nightWindow").asText()).isEqualTo("22:00–5:00");
        List<String> sources = new ArrayList<>();
        data.at("/rules/sources").forEach(r -> sources.add(r.get("code").asText()));
        assertThat(sources).containsExactly("LABOR_DAY", "LABOR_WEEK", "NIGHT_PREMIUM", "OVERTIME_PREMIUM",
                "COMMUTE_NONTAX");
        assertThat(data.get("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        assertThat(data.get("incomeDisclaimer").asText()).isEqualTo(WorkWarnings.INCOME_DISCLAIMER);
        // no prefecture: the minimum-wage notice asks for one; nothing blocks
        List<String> codes = new ArrayList<>();
        data.get("notices").forEach(n -> codes.add(n.get("code").asText()));
        assertThat(codes).containsExactly("NO_PREFECTURE");
    }

    @Test
    void workedAndPlannedShiftsWithAndWithoutAWage() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1000);
        long other = place(me, "FamilyMart");
        // December: one shift worked, one still planned at Lawson; 3 h worked at a place without a wage
        shift(me, lawson, "2026-12-01T10:00", "2026-12-01T14:00", 0, true);
        shift(me, lawson, "2026-12-18T10:00", "2026-12-18T14:00");
        shift(me, other, "2026-12-02T10:00", "2026-12-02T13:00", 0, true);
        // a cancelled shift counts nowhere
        long cancelled = shift(me, lawson, "2026-12-19T10:00", "2026-12-19T14:00");
        assertThat(status(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"))).isEqualTo(200);

        JsonNode data = income(me, "");
        assertThat(data.get("year").asInt()).isEqualTo(2026);
        JsonNode december = data.at("/months/11");
        assertThat(december.at("/actual/grossYen").asLong()).isEqualTo(4_000);
        assertThat(december.at("/forecast/grossYen").asLong()).isEqualTo(8_000);
        assertThat(december.at("/actual/minutesWithoutWage").asInt()).isEqualTo(180);
        assertThat(december.at("/forecast/shifts").asInt()).isEqualTo(3);
        assertThat(data.get("byPlace")).hasSize(2);
        assertThat(data.at("/byPlace/0/workPlaceId").asLong()).isEqualTo(lawson);
        assertThat(data.at("/byPlace/0/forecast/grossYen").asLong()).isEqualTo(8_000);
        assertThat(data.at("/byPlace/1/workPlaceId").asLong()).isEqualTo(other);
        assertThat(data.at("/byPlace/1/wage").isNull()).isTrue();
        assertThat(data.at("/byPlace/1/actual/minutesWithoutWage").asInt()).isEqualTo(180);
        List<String> codes = new ArrayList<>();
        data.get("notices").forEach(n -> codes.add(n.get("code").asText()));
        assertThat(codes).contains("NO_WAGE");
        for (JsonNode notice : data.get("notices")) {
            if (notice.get("code").asText().equals("NO_WAGE")) {
                assertThat(notice.get("message").asText()).isEqualTo("Có 3 giờ làm việc chưa có mức lương nên chưa"
                        + " được tính vào thu nhập. Hãy thêm lương theo giờ cho nơi làm.");
            }
        }

        // another year holds nothing of it
        JsonNode lastYear = income(me, "?year=2025");
        assertThat(lastYear.at("/totals/forecast/grossYen").asLong()).isZero();
        assertThat(lastYear.at("/months/11/month").asText()).isEqualTo("2025-12");
        // a place with a wage but no line in the year is still listed (after the places with a line)
        assertThat(lastYear.get("byPlace")).hasSize(1);
        assertThat(lastYear.at("/byPlace/0/workPlaceId").asLong()).isEqualTo(lawson);
    }

    @Test
    void nightAndOvertimeComponents() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson", 1200);
        // 18:00–02:00 with one hour of break, all of it in the night window: 420 min worked, 180 of them at night
        ResultActions night = postAs(me, BASE + "/shifts", """
                {"workPlaceId":%d,"start":"2026-12-01T18:00","end":"2026-12-02T02:00","breakMinutes":60,
                 "nightBreakMinutes":60,"completed":true}""".formatted(lawson));
        assertThat(status(night)).as(body(night)).isEqualTo(201);
        // a 10-hour day: 2 hours past 8 hours a day
        shift(me, lawson, "2026-12-03T08:00", "2026-12-03T18:00", 0, true);

        JsonNode december = income(me, "?year=2026").at("/months/11/actual");
        assertThat(december.get("minutes").asInt()).isEqualTo(420 + 600);
        assertThat(december.get("nightMinutes").asInt()).isEqualTo(180);
        assertThat(december.get("nightYen").asLong()).isEqualTo(900);
        assertThat(december.get("overtimeMinutes").asInt()).isEqualTo(120);
        assertThat(december.get("overtimeYen").asLong()).isEqualTo(600);
        assertThat(december.get("baseYen").asLong()).isEqualTo(20_400);
        assertThat(december.get("grossYen").asLong()).isEqualTo(20_400 + 900 + 600);
        assertThat(december.get("nightEstimated").asBoolean()).isFalse();
    }

    @Test
    void theYearIsChecked() throws Exception {
        long me = member();
        for (String year : List.of("1999", "2028", "abc", "20261", "-2026")) {
            ResultActions bad = getAs(me, BASE + "/income?year=" + year);
            assertThat(status(bad)).as(year).isEqualTo(400);
            assertThat(tree(bad).at("/data/year").asText()).isEqualTo("Năm không hợp lệ.");
        }
        assertThat(status(getAs(me, BASE + "/income?year=2027"))).isEqualTo(200);
        assertThat(status(getAs(me, BASE + "/income?year=2000"))).isEqualTo(200);
    }

    @Test
    void theOverviewCarriesThisMonthsMoney() throws Exception {
        long me = member();
        JsonNode empty = tree(getAs(me, BASE + "/overview")).at("/data/income");
        assertThat(empty.get("month").asText()).isEqualTo("2026-12");
        assertThat(empty.get("hasWages").asBoolean()).isFalse();
        assertThat(empty.get("forecastGrossYen").asLong()).isZero();

        long lawson = placeWithWage(me, "Lawson", 1000);
        shift(me, lawson, "2026-12-01T10:00", "2026-12-01T14:00", 0, true);
        shift(me, lawson, "2026-12-18T10:00", "2026-12-18T14:00");
        long other = place(me, "FamilyMart");
        shift(me, other, "2026-12-02T10:00", "2026-12-02T12:00", 0, true);
        // another month and another week shown: still today's month
        JsonNode income = tree(getAs(me, BASE + "/overview?date=2026-10-07")).at("/data/income");
        assertThat(income.get("month").asText()).isEqualTo("2026-12");
        assertThat(income.get("actualGrossYen").asLong()).isEqualTo(4_000);
        assertThat(income.get("forecastGrossYen").asLong()).isEqualTo(8_000);
        assertThat(income.get("minutesWithoutWage").asInt()).isEqualTo(120);
        assertThat(income.get("hasWages").asBoolean()).isTrue();
    }

    @Test
    void anotherMembersBookIsNeverCounted() throws Exception {
        long me = member();
        long other = member();
        long theirs = placeWithWage(other, "B's Lawson", 1500);
        shift(other, theirs, "2026-12-01T10:00", "2026-12-01T14:00", 0, true);
        JsonNode data = income(me, "?year=2026");
        assertThat(data.at("/totals/forecast/grossYen").asLong()).isZero();
        assertThat(data.get("byPlace")).isEmpty();
        assertThat(data.get("notices")).isEmpty();
    }

    @Test
    void guestsStaffAndTheSwitch() throws Exception {
        long me = member();
        assertThat(mvc.perform(get(BASE + "/income")).andReturn().getResponse().getStatus()).isEqualTo(401);
        for (String role : List.of("MODERATOR", "ACADEMIC_MANAGER", "ADMIN")) {
            ResultActions staff = getAs(user(role, "ACTIVE"), role, BASE + "/income");
            assertThat(status(staff)).as(role).isEqualTo(403);
            assertThat(tree(staff).get("message").asText()).isEqualTo("Bạn không có quyền thực hiện thao tác này.");
        }
        ReflectionTestUtils.setField(controller, "enabled", false);
        try {
            ResultActions off = getAs(me, BASE + "/income");
            assertThat(status(off)).isEqualTo(404);
            assertThat(tree(off).get("message").asText()).isEqualTo(WorkException.FEATURE_OFF);
        } finally {
            ReflectionTestUtils.setField(controller, "enabled", true);
        }
    }

    /** A Monday: keeps the helper honest. */
    @Test
    void theFixtureWeeksStartOnMondays() {
        assertThat(LocalDate.of(2026, 10, 5).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(LocalDate.of(2026, 11, 2).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    }
}
