package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Estimated income end to end through the API (contract §4, §5, §6.1–§6.3; requirement §7): the requirement's
 * examples (88,000 / 96,000, night 240 / 180 / 240 estimated), overtime across two places without double count,
 * transport once per date and place, minutes without a wage, half-up rounding once per (month, place), the actual
 * and forecast sets, month and year boundaries of a shift crossing midnight, and the shape of GET /income.
 */
class Qa2IncomeFlowTest extends Qa2Support {

    private static List<LocalDate> weekdays(YearMonth month, int count) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = month.atDay(1); out.size() < count && !d.isAfter(month.atEndOfMonth()); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                out.add(d);
            }
        }
        assertThat(out).hasSize(count);
        return out;
    }

    // ---------------------------------------------------------------- requirement §7 examples

    @Test
    void octoberStaysAt88000AfterANovemberRaiseTo1200() throws Exception {
        long me = member();
        long lawson = placeWithWage(me, "Lawson Nippori", 1100);
        for (LocalDate d : weekdays(YearMonth.of(2026, 10), 20)) {
            done(me, lawson, d.atTime(9, 0), d.atTime(13, 0), 0);
        }
        JsonNode before = income(me, 2026);
        JsonNode october = month(before, "2026-10");
        assertMoney(october.path("actual"), 88_000, 0, 0, 0);
        assertMoney(october.path("forecast"), 88_000, 0, 0, 0);
        assertThat(october.at("/forecast/minutes").asInt()).isEqualTo(80 * 60);
        assertThat(october.at("/forecast/shifts").asInt()).isEqualTo(20);
        assertThat(october.at("/forecast/workDays").asInt()).isEqualTo(20);
        assertThat(october.at("/forecast/minutesWithoutWage").asInt()).isZero();

        long raise = addWage(me, lawson, LocalDate.of(2026, 11, 1), 1200, null, null);
        for (LocalDate d : weekdays(YearMonth.of(2026, 11), 20)) {
            done(me, lawson, d.atTime(9, 0), d.atTime(13, 0), 0);
        }
        JsonNode after = income(me, 2026);
        assertMoney(month(after, "2026-10").path("forecast"), 88_000, 0, 0, 0);
        assertMoney(month(after, "2026-10").path("actual"), 88_000, 0, 0, 0);
        assertMoney(month(after, "2026-11").path("forecast"), 96_000, 0, 0, 0);
        assertMoney(month(after, "2026-11").path("actual"), 96_000, 0, 0, 0);
        assertMoney(after.at("/totals/actual"), 184_000, 0, 0, 0);
        assertMoney(byPlace(after, lawson).path("forecast"), 184_000, 0, 0, 0);
        assertThat(byPlace(after, lawson).at("/wage/hourlyWageYen").asInt()).isEqualTo(1200);

        // the wage history says the same (§6.1 Wage JSON)
        JsonNode wages = wages(me, lawson).path("wages");
        assertThat(wages).hasSize(2);
        assertThat(wages.get(0).path("effectiveFrom").isNull()).as(wages.toString()).isTrue();
        assertThat(wages.get(0).path("endDate").asText()).isEqualTo("2026-10-31");
        assertThat(wages.get(0).path("hourlyWageYen").asInt()).isEqualTo(1100);
        assertThat(wages.get(0).path("nightPremiumPct").asInt()).isEqualTo(25);
        assertThat(wages.get(0).path("transportYenPerDay").asInt()).isZero();
        assertThat(wages.get(0).path("shiftCount").asInt()).isEqualTo(20);
        assertThat(wages.get(0).path("current").asBoolean()).isFalse();
        assertThat(wages.get(1).path("id").asLong()).isEqualTo(raise);
        assertThat(wages.get(1).path("effectiveFrom").asText()).isEqualTo("2026-11-01");
        assertThat(wages.get(1).path("endDate").isNull()).isTrue();
        assertThat(wages.get(1).path("shiftCount").asInt()).isEqualTo(20);
        assertThat(wages.get(1).path("current").asBoolean()).isTrue();
        assertThat(wages.get(1).path("workPlaceId").asLong()).isEqualTo(lawson);
    }

    @Test
    void aRaiseFromThe15thSplitsTheMonthBetweenTwoWages() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Family Mart", 1000);
        addWage(me, p, LocalDate.of(2026, 11, 15), 1200, null, null);
        done(me, p, LocalDateTime.of(2026, 11, 10, 9, 0), LocalDateTime.of(2026, 11, 10, 13, 0), 0);
        done(me, p, LocalDateTime.of(2026, 11, 14, 9, 0), LocalDateTime.of(2026, 11, 14, 13, 0), 0);
        done(me, p, LocalDateTime.of(2026, 11, 15, 9, 0), LocalDateTime.of(2026, 11, 15, 13, 0), 0);
        assertMoney(month(income(me, 2026), "2026-11").path("forecast"), 4000 + 4000 + 4800, 0, 0, 0);
        JsonNode wages = wages(me, p).path("wages");
        assertThat(wages.get(0).path("endDate").asText()).isEqualTo("2026-11-14");
        assertThat(wages.get(0).path("shiftCount").asInt()).isEqualTo(2);
        assertThat(wages.get(1).path("shiftCount").asInt()).isEqualTo(1);
    }

    /** 18:00–02:00, break 60, 1,200 yen, 25 %: night break 0 → 240, 60 → 180, not said → 240 estimated. */
    @Test
    void nightBreakDeclaredZeroSixtyOrNotSaid() throws Exception {
        Integer[] declared = {0, 60, null};
        int[] nightMinutes = {240, 180, 240};
        long[] nightYen = {1200, 900, 1200};
        for (int i = 0; i < declared.length; i++) {
            long me = member();
            long p = placeWithWage(me, "Sukiya", 1200);
            JsonNode saved = saveShift(me, p, LocalDateTime.of(2026, 12, 1, 18, 0), LocalDateTime.of(2026, 12, 2, 2, 0),
                    60, declared[i], true, null);
            JsonNode shift = saved.path("shift");
            String as = "night break " + declared[i] + ": " + shift;
            assertThat(shift.path("nightMinutes").asInt()).as(as).isEqualTo(nightMinutes[i]);
            assertThat(shift.path("nightEstimated").asBoolean()).as(as).isEqualTo(declared[i] == null);
            assertThat(shift.path("nightBreakMinutes").isNull()).as(as).isEqualTo(declared[i] == null);
            if (declared[i] != null) {
                assertThat(shift.path("nightBreakMinutes").asInt()).as(as).isEqualTo(declared[i]);
                assertThat(shift.path("actualNightBreakMinutes").asInt()).as(as).isEqualTo(declared[i]);
            }
            JsonNode income = income(me, 2026);
            JsonNode december = month(income, "2026-12");
            assertMoney(december.path("forecast"), 8400, nightYen[i], 0, 0);
            assertMoney(december.path("actual"), 8400, nightYen[i], 0, 0);
            assertThat(december.at("/forecast/nightMinutes").asInt()).as(as).isEqualTo(nightMinutes[i]);
            assertThat(december.at("/forecast/nightEstimated").asBoolean()).as(as).isEqualTo(declared[i] == null);
            List<JsonNode> estimated = notices(income.path("notices"), "NIGHT_ESTIMATED");
            if (declared[i] == null) {
                assertThat(estimated).as(income.path("notices").toString()).hasSize(1);
                assertThat(estimated.get(0).path("severity").asText()).isEqualTo("INFO");
                assertThat(estimated.get(0).path("message").asText()).isEqualTo("Có ca làm qua 22:00 chưa ghi phút nghỉ"
                        + " trong khung đêm; sổ coi giờ nghỉ nằm ngoài khung đêm nên phụ cấp đêm chỉ là ước tính.");
            } else {
                assertThat(estimated).as(income.path("notices").toString()).isEmpty();
            }
        }
    }

    // ---------------------------------------------------------------- overtime (BR-W11, D-17)

    /**
     * Week Mon 02/11–Sun 08/11/2026: place A Mon–Fri 09:00–17:00 (5 × 480), place B Wed 18:00–20:00 (the 8-hour day is
     * passed: 120 daily) and Sat 09:00–13:00 (regular minutes past 2,400: 240 weekly). Each minute once: 360 in all,
     * all at B; A has none. Counting the daily minutes again in the week would give 480.
     */
    @Test
    void overtimeCountsDailyThenWeeklyOnceAcrossTwoPlaces() throws Exception {
        long me = member();
        long a = placeWithWage(me, "Nhà máy A", 1000);
        long b = placeWithWage(me, "Quán B", 1000);
        for (int day = 2; day <= 6; day++) {
            done(me, a, LocalDateTime.of(2026, 11, day, 9, 0), LocalDateTime.of(2026, 11, day, 17, 0), 0);
            if (day == 4) {
                done(me, b, LocalDateTime.of(2026, 11, 4, 18, 0), LocalDateTime.of(2026, 11, 4, 20, 0), 0);
            }
        }
        done(me, b, LocalDateTime.of(2026, 11, 7, 9, 0), LocalDateTime.of(2026, 11, 7, 13, 0), 0);

        JsonNode income = income(me, 2026);
        JsonNode atA = byPlace(income, a).path("forecast");
        JsonNode atB = byPlace(income, b).path("forecast");
        assertThat(atA.path("overtimeMinutes").asInt()).as(atA.toString()).isZero();
        assertMoney(atA, 40_000, 0, 0, 0);
        assertThat(atB.path("overtimeMinutes").asInt()).as(atB.toString()).isEqualTo(360);
        assertMoney(atB, 6_000, 0, 1_500, 0);
        JsonNode november = month(income, "2026-11").path("forecast");
        assertThat(november.path("overtimeMinutes").asInt()).isEqualTo(360);
        assertThat(november.path("minutes").asInt()).isEqualTo(2400 + 360);
        assertMoney(month(income, "2026-11").path("actual"), 46_000, 0, 1_500, 0);

        List<JsonNode> overtime = notices(income.path("notices"), "OVERTIME_ESTIMATED");
        assertThat(overtime).as(income.path("notices").toString()).hasSize(1);
        assertThat(overtime.get(0).path("severity").asText()).isEqualTo("INFO");
        assertThat(overtime.get(0).path("minutes").asInt()).isEqualTo(360);
        assertThat(overtime.get(0).path("message").asText()).isEqualTo("Có " + WorkFormat.minutes(360)
                + " làm việc có thể được tính là làm thêm giờ (quá 8 giờ/ngày hoặc 40 giờ/tuần, cộng mọi nơi làm)."
                + " Nơi nào trả phần phụ cấp này còn tùy hợp đồng.");
    }

    /** Contract §5 (c): a 10-hour day inside a week of 5 days: 120 daily, nothing weekly (regular = 40 h). */
    @Test
    void aTenHourDayInAFortyHourWeekIsOnlyDailyOvertime() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Kho", 1200);
        for (int day = 9; day <= 13; day++) {
            int endHour = day == 11 ? 19 : 17;
            done(me, p, LocalDateTime.of(2026, 11, day, 9, 0), LocalDateTime.of(2026, 11, day, endHour, 0), 0);
        }
        JsonNode november = month(income(me, 2026), "2026-11").path("forecast");
        assertThat(november.path("overtimeMinutes").asInt()).as(november.toString()).isEqualTo(120);
        // 1,200 × 120 × 25 / 6,000 = 600; base 2,520 minutes × 1,200 / 60 = 50,400
        assertMoney(november, 50_400, 0, 600, 0);
    }

    // ---------------------------------------------------------------- transport (D-20)

    @Test
    void transportCountsOncePerDateAndPlaceAtTheVersionOfThatDate() throws Exception {
        long me = member();
        long p1 = place(me, "Quán 1", null, 1000, 25, 500);
        long p2 = place(me, "Quán 2", null, 1000, 25, 300);
        addWage(me, p1, LocalDate.of(2026, 12, 2), 1000, 25, 700);
        done(me, p1, LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 1, 12, 0), 0);
        done(me, p1, LocalDateTime.of(2026, 12, 1, 13, 0), LocalDateTime.of(2026, 12, 1, 16, 0), 0);
        done(me, p2, LocalDateTime.of(2026, 12, 1, 17, 0), LocalDateTime.of(2026, 12, 1, 19, 0), 0);
        done(me, p1, LocalDateTime.of(2026, 12, 2, 9, 0), LocalDateTime.of(2026, 12, 2, 12, 0), 0);

        JsonNode income = income(me, 2026);
        JsonNode at1 = byPlace(income, p1).path("forecast");
        JsonNode at2 = byPlace(income, p2).path("forecast");
        assertMoney(at1, 9_000, 0, 0, 500 + 700);
        assertThat(at1.path("workDays").asInt()).isEqualTo(2);
        assertThat(at1.path("shifts").asInt()).isEqualTo(3);
        assertMoney(at2, 2_000, 0, 0, 300);
        assertThat(at2.path("workDays").asInt()).isEqualTo(1);
        JsonNode december = month(income, "2026-12").path("forecast");
        assertMoney(december, 11_000, 0, 0, 1_500);
        assertThat(december.path("workDays").asInt()).as("Σ of the places' days").isEqualTo(3);
    }

    // ---------------------------------------------------------------- minutes without a wage

    @Test
    void minutesWithoutAWageStayOutOfTheMoneyAndSaySo() throws Exception {
        long me = member();
        long none = place(me, "Chưa có lương", null, null, null, null);
        long later = place(me, "Lương từ 10/12", null, null, null, null);
        addWage(me, later, LocalDate.of(2026, 12, 10), 1000, null, 400);
        long idle = placeWithWage(me, "Chưa làm ca nào", 1100);
        long bare = place(me, "Không lương không ca", null, null, null, null);
        done(me, none, LocalDateTime.of(2026, 12, 3, 9, 0), LocalDateTime.of(2026, 12, 3, 13, 0), 0);
        done(me, later, LocalDateTime.of(2026, 12, 4, 9, 0), LocalDateTime.of(2026, 12, 4, 11, 0), 0);
        done(me, later, LocalDateTime.of(2026, 12, 11, 9, 0), LocalDateTime.of(2026, 12, 11, 11, 0), 0);

        JsonNode income = income(me, 2026);
        JsonNode december = month(income, "2026-12").path("forecast");
        assertThat(december.path("minutesWithoutWage").asInt()).isEqualTo(360);
        assertThat(december.path("minutes").asInt()).isEqualTo(480);
        assertThat(december.path("shifts").asInt()).isEqualTo(3);
        assertMoney(december, 2_000, 0, 0, 400);
        JsonNode atNone = byPlace(income, none).path("forecast");
        assertMoney(atNone, 0, 0, 0, 0);
        assertThat(atNone.path("minutesWithoutWage").asInt()).isEqualTo(240);
        assertThat(atNone.path("workDays").asInt()).isZero();
        assertThat(byPlace(income, later).at("/forecast/workDays").asInt()).isEqualTo(1);
        assertMoney(byPlace(income, idle).path("forecast"), 0, 0, 0, 0);
        assertThat(byPlace(income, idle).at("/wage/hourlyWageYen").asInt()).isEqualTo(1100);
        income.path("byPlace").forEach(p -> assertThat(p.path("workPlaceId").asLong())
                .as("a place without wage nor shift is not listed").isNotEqualTo(bare));

        List<JsonNode> noWage = notices(income.path("notices"), "NO_WAGE");
        assertThat(noWage).as(income.path("notices").toString()).hasSize(1);
        assertThat(noWage.get(0).path("severity").asText()).isEqualTo("INFO");
        assertThat(noWage.get(0).path("minutes").asInt()).isEqualTo(360);
        assertThat(noWage.get(0).path("message").asText()).isEqualTo("Có " + WorkFormat.minutes(360)
                + " làm việc chưa có mức lương nên chưa được tính vào thu nhập. Hãy thêm lương theo giờ cho nơi làm.");

        JsonNode overview = ok(getAs(me, BASE + "/overview"), 200).path("income");
        assertThat(overview.path("month").asText()).isEqualTo("2026-12");
        assertThat(overview.path("minutesWithoutWage").asInt()).isEqualTo(360);
        assertThat(overview.path("hasWages").asBoolean()).isTrue();
        assertThat(overview.path("actualGrossYen").asLong()).isEqualTo(2_400);
        assertThat(overview.path("forecastGrossYen").asLong()).isEqualTo(2_400);
    }

    @Test
    void aMemberWithoutAnyWageHasNoWagesOnTheOverview() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        done(me, p, LocalDateTime.of(2026, 12, 3, 9, 0), LocalDateTime.of(2026, 12, 3, 13, 0), 0);
        JsonNode overview = ok(getAs(me, BASE + "/overview"), 200).path("income");
        assertThat(overview.path("hasWages").asBoolean(true)).as(overview.toString()).isFalse();
        assertThat(overview.path("minutesWithoutWage").asInt()).isEqualTo(240);
        assertThat(overview.path("forecastGrossYen").asLong()).isZero();
    }

    // ---------------------------------------------------------------- rounding (D-19)

    /**
     * Half up, once per (month, place): 1,005 × 30 min = 502.5 → 503; two such shifts = 1,005 (not 1,006);
     * night 1,000 × 3 min × 25 % = 12.5 → 13; two such shifts = 25 (not 26).
     */
    @Test
    void halfUpOncePerMonthAndPlace() throws Exception {
        long me = member();
        long one = placeWithWage(me, "Một ca", 1005);
        long two = placeWithWage(me, "Hai ca", 1005);
        long nightOne = placeWithWage(me, "Đêm một ca", 1000);
        long nightTwo = placeWithWage(me, "Đêm hai ca", 1000);
        done(me, one, LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 1, 9, 30), 0);
        done(me, two, LocalDateTime.of(2026, 12, 2, 9, 0), LocalDateTime.of(2026, 12, 2, 9, 30), 0);
        done(me, two, LocalDateTime.of(2026, 12, 3, 9, 0), LocalDateTime.of(2026, 12, 3, 9, 30), 0);
        done(me, nightOne, LocalDateTime.of(2026, 12, 4, 21, 57), LocalDateTime.of(2026, 12, 4, 22, 3), 0);
        done(me, nightTwo, LocalDateTime.of(2026, 12, 5, 21, 57), LocalDateTime.of(2026, 12, 5, 22, 3), 0);
        done(me, nightTwo, LocalDateTime.of(2026, 12, 7, 21, 57), LocalDateTime.of(2026, 12, 7, 22, 3), 0);

        JsonNode income = income(me, 2026);
        assertMoney(byPlace(income, one).path("forecast"), 503, 0, 0, 0);
        assertMoney(byPlace(income, two).path("forecast"), 1005, 0, 0, 0);
        assertMoney(byPlace(income, nightOne).path("forecast"), 100, 13, 0, 0);
        assertThat(byPlace(income, nightOne).at("/forecast/nightMinutes").asInt()).isEqualTo(3);
        assertMoney(byPlace(income, nightTwo).path("forecast"), 200, 25, 0, 0);
        // totals are sums of the rounded lines
        assertMoney(month(income, "2026-12").path("forecast"), 503 + 1005 + 100 + 200, 13 + 25, 0, 0);
    }

    // ---------------------------------------------------------------- actual and forecast (BR-W20)

    @Test
    void actualCountsCompletedShiftsAndForecastEveryNonCancelledOne() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Lawson", 1000);
        done(me, p, LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 1, 13, 0), 0);
        planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 12, 0), 0); // pending
        planned(me, p, LocalDateTime.of(2026, 12, 20, 10, 0), LocalDateTime.of(2026, 12, 20, 12, 0), 0); // future
        long cancelled = planned(me, p, LocalDateTime.of(2026, 12, 21, 10, 0), LocalDateTime.of(2026, 12, 21, 12, 0), 0);
        ok(postAs(me, BASE + "/shifts/" + cancelled + "/cancel", "{}"), 200);

        JsonNode december = month(income(me, 2026), "2026-12");
        assertMoney(december.path("actual"), 4_000, 0, 0, 0);
        assertThat(december.at("/actual/shifts").asInt()).isEqualTo(1);
        assertMoney(december.path("forecast"), 8_000, 0, 0, 0);
        assertThat(december.at("/forecast/shifts").asInt()).isEqualTo(3);
        assertThat(december.at("/forecast/minutes").asInt()).isEqualTo(480);
        JsonNode overview = ok(getAs(me, BASE + "/overview"), 200).path("income");
        assertThat(overview.path("actualGrossYen").asLong()).isEqualTo(4_000);
        assertThat(overview.path("forecastGrossYen").asLong()).isEqualTo(8_000);
        assertThat(overview.path("hasWages").asBoolean()).isTrue();
    }

    // ---------------------------------------------------------------- boundaries (START_DAY)

    @Test
    void aShiftCrossingMidnightOnTheLastDayBelongsToItsStartMonthAndYear() throws Exception {
        long me = member();
        long p = placeWithWage(me, "Izakaya", 1000);
        done(me, p, LocalDateTime.of(2026, 10, 31, 22, 0), LocalDateTime.of(2026, 11, 1, 2, 0), 0);
        done(me, p, LocalDateTime.of(2025, 12, 31, 22, 0), LocalDateTime.of(2026, 1, 1, 3, 0), 0);

        JsonNode y2026 = income(me, 2026);
        JsonNode october = month(y2026, "2026-10").path("forecast");
        assertMoney(october, 4_000, 1_000, 0, 0);
        assertThat(october.path("nightMinutes").asInt()).isEqualTo(240);
        assertThat(month(y2026, "2026-11").at("/forecast/minutes").asInt()).isZero();
        assertThat(month(y2026, "2026-11").at("/forecast/shifts").asInt()).isZero();
        assertThat(month(y2026, "2026-01").at("/forecast/minutes").asInt()).isZero();

        JsonNode y2025 = income(me, 2025);
        JsonNode december = month(y2025, "2025-12").path("forecast");
        assertMoney(december, 5_000, 1_250, 0, 0);
        assertThat(december.path("minutes").asInt()).isEqualTo(300);
        assertThat(y2025.path("year").asInt()).isEqualTo(2025);
    }

    // ---------------------------------------------------------------- shape of GET /income

    @Test
    void theYearHasTwelveMonthsTotalsThatAddUpAndTheRulesUsed() throws Exception {
        long me = member();
        long a = placeWithWage(me, "A", 1000);
        long b = place(me, "B", null, 1100, 30, 200);
        done(me, a, LocalDateTime.of(2026, 3, 2, 9, 0), LocalDateTime.of(2026, 3, 2, 13, 0), 0);
        done(me, b, LocalDateTime.of(2026, 3, 3, 21, 0), LocalDateTime.of(2026, 3, 4, 1, 0), 0);
        done(me, b, LocalDateTime.of(2026, 7, 6, 9, 0), LocalDateTime.of(2026, 7, 6, 12, 0), 30);
        planned(me, a, LocalDateTime.of(2026, 12, 22, 9, 0), LocalDateTime.of(2026, 12, 22, 12, 0), 0);

        JsonNode income = income(me, null);
        assertThat(income.path("year").asInt()).isEqualTo(2026);
        assertThat(income.path("today").asText()).isEqualTo("2026-12-16");
        assertThat(income.path("months")).hasSize(12);
        for (int m = 1; m <= 12; m++) {
            assertThat(income.path("months").get(m - 1).path("month").asText())
                    .isEqualTo(YearMonth.of(2026, m).toString());
        }
        for (String set : new String[]{"actual", "forecast"}) {
            long[] months = new long[5];
            long[] places = new long[5];
            for (JsonNode m : income.path("months")) {
                add(months, m.path(set));
            }
            for (JsonNode p : income.path("byPlace")) {
                add(places, p.path(set));
            }
            long[] totals = new long[5];
            add(totals, income.at("/totals/" + set));
            assertThat(months).as(set + ": Σ months = totals").containsExactly(totals);
            assertThat(places).as(set + ": Σ places = totals").containsExactly(totals);
        }
        // 1,100 × 30 % night: 21:00–01:00 has 180 night minutes → 1,100 × 180 × 30 / 6,000 = 990
        assertMoney(byPlace(income, b).path("forecast"), 4_400 + 2_750, 990, 0, 400);
        assertMoney(income.at("/totals/forecast"), 4_000 + 4_400 + 2_750 + 3_000, 990, 0, 400);
        assertMoney(income.at("/totals/actual"), 4_000 + 4_400 + 2_750, 990, 0, 400);
        JsonNode placeB = byPlace(income, b);
        assertThat(placeB.path("name").asText()).isEqualTo("B");
        assertThat(placeB.path("colorIndex").asInt()).isEqualTo(2);
        assertThat(placeB.path("archived").asBoolean(true)).isFalse();

        JsonNode rules = income.path("rules");
        assertThat(rules.path("nightPremiumPct").asInt()).isEqualTo(25);
        assertThat(rules.path("overtimePremiumPct").asInt()).isEqualTo(25);
        assertThat(rules.path("commuteNontaxYen").asLong()).isEqualTo(150_000);
        assertThat(rules.path("nightWindow").asText()).isEqualTo("22:00–5:00");
        assertThat(rules.path("sources").isArray()).isTrue();
        assertThat(income.path("disclaimer").asText()).isEqualTo(WorkWarnings.DISCLAIMER);
        assertThat(income.path("incomeDisclaimer").asText()).isEqualTo(WorkWarnings.INCOME_DISCLAIMER);
        assertThat(income.at("/thresholds/basis").asText()).isEqualTo("Thu nhập để so mốc = lương ước tính cả năm"
                + " (tháng nào bạn đã nhập bảng lương thì lấy số trên bảng lương), trừ tiền đi lại tối đa 150.000 yên"
                + " mỗi tháng. Chỉ là số tham khảo, không phải kết luận về thuế của bạn.");
        assertThat(month(income, "2026-03").path("recorded").isNull()).isTrue();
    }

    private static void add(long[] sums, JsonNode money) {
        sums[0] += money.path("baseYen").asLong();
        sums[1] += money.path("nightYen").asLong();
        sums[2] += money.path("overtimeYen").asLong();
        sums[3] += money.path("transportYen").asLong();
        sums[4] += money.path("minutes").asLong();
    }

    @Test
    void theYearMustBeAWholeNumberFrom2000ToNextYear() throws Exception {
        long me = member();
        for (String year : new String[]{"1999", "2028", "abc", "2026.5", "-1"}) {
            JsonNode fields = fields(getAs(me, BASE + "/income?year=" + year));
            assertThat(fields.path("year").asText()).as(year).isEqualTo("Năm không hợp lệ.");
        }
        assertThat(income(me, 2000).path("year").asInt()).isEqualTo(2000);
        assertThat(income(me, 2027).path("year").asInt()).isEqualTo(2027);
        assertThat(income(me, 2000).path("months")).hasSize(12);
    }
}
