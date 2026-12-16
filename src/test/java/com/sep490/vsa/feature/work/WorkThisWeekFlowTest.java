package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The status card follows the week calendar, Monday–Sunday (user request 16/12/2026: "7 ngày 10–16/12" above "Tuần
 * 14–20/12" read as two different weeks): {@code thisWeek} on the overview and the Home summary is the TERM_WEEK window
 * Monday–Sunday of today, whichever week the page shows, while the 28-hour check stays on every 7 consecutive dates:
 * {@code thisWeekWorst} names a worse window reaching into this week (across two weeks), else null. {@code current}
 * keeps its meaning (the 7 dates ending today).
 */
class WorkThisWeekFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    private JsonNode overview(long me, String date) throws Exception {
        ResultActions read = getAs(me, BASE + "/overview" + (date == null ? "" : "?date=" + date));
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        return tree(read).get("data");
    }

    private JsonNode summary(long me) throws Exception {
        ResultActions read = getAs(me, BASE + "/summary");
        assertThat(status(read)).as(body(read)).isEqualTo(200);
        return tree(read).get("data");
    }

    private void hours(long me, long place, LocalDate day, int from, int to, String status) {
        insertShift(me, place, day.atTime(from, 0), day.atTime(to, 0), status);
    }

    @Test
    void theCardIsTheWeekOfTheCalendarNotTheSevenDaysEndingToday() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // the screenshot: 4 h worked on Tuesday 15/12, 14 h planned later this week; 10–13/12 (last week) 6 h
        hours(me, lawson, LocalDate.of(2026, 12, 11), 10, 16, "COMPLETED");
        hours(me, lawson, LocalDate.of(2026, 12, 15), 18, 22, "COMPLETED");
        hours(me, lawson, LocalDate.of(2026, 12, 17), 8, 15, "PLANNED");
        hours(me, lawson, LocalDate.of(2026, 12, 19), 9, 16, "PLANNED");

        JsonNode data = overview(me, null);
        assertThat(data.get("weekStart").asText()).isEqualTo("2026-12-14");
        assertThat(data.get("weekEnd").asText()).isEqualTo("2026-12-20");
        JsonNode week = data.get("thisWeek");
        assertThat(week.get("rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(week.get("from").asText()).isEqualTo(data.get("weekStart").asText());
        assertThat(week.get("to").asText()).isEqualTo(data.get("weekEnd").asText());
        assertThat(week.get("actualMinutes").asInt()).isEqualTo(240);
        assertThat(week.get("plannedMinutes").asInt()).isEqualTo(840);
        assertThat(week.get("forecastMinutes").asInt()).isEqualTo(1080);
        assertThat(week.get("limitMinutes").asInt()).isEqualTo(1680);
        assertThat(week.get("remainingMinutes").asInt()).isEqualTo(600);
        assertThat(week.get("severity").asText()).isEqualTo("NORMAL");
        assertThat(week.get("actualSeverity").asText()).isEqualTo("NORMAL");
        assertThat(data.get("thisWeekWorst").isNull()).as(data.toString()).isTrue();
        // the totals of the week calendar under the card agree with the card
        assertThat(data.at("/weekTotals/actualMinutes").asInt()).isEqualTo(240);
        assertThat(data.at("/weekTotals/plannedMinutes").asInt()).isEqualTo(840);
        // "current" keeps its meaning: the 7 dates ending today (10–16/12: 6 h + 4 h)
        assertThat(data.at("/current/from").asText()).isEqualTo("2026-12-10");
        assertThat(data.at("/current/to").asText()).isEqualTo("2026-12-16");
        assertThat(data.at("/current/forecastMinutes").asInt()).isEqualTo(600);

        // the Home card reads the same week
        JsonNode home = summary(me);
        assertThat(home.at("/thisWeek/from").asText()).isEqualTo("2026-12-14");
        assertThat(home.at("/thisWeek/to").asText()).isEqualTo("2026-12-20");
        assertThat(home.at("/thisWeek/forecastMinutes").asInt()).isEqualTo(1080);
        assertThat(home.get("thisWeekWorst").isNull()).isTrue();
        assertThat(home.toString()).doesNotContain("Yen").doesNotContain("yen");
    }

    @Test
    void anotherWeekOnThePageNeverMovesTheCard() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        hours(me, lawson, LocalDate.of(2026, 12, 15), 18, 22, "COMPLETED");
        hours(me, lawson, LocalDate.of(2026, 12, 22), 9, 17, "PLANNED");
        JsonNode next = overview(me, "2026-12-23");
        assertThat(next.get("weekStart").asText()).isEqualTo("2026-12-21");
        assertThat(next.at("/thisWeek/from").asText()).isEqualTo("2026-12-14");
        assertThat(next.at("/thisWeek/to").asText()).isEqualTo("2026-12-20");
        assertThat(next.at("/thisWeek/forecastMinutes").asInt()).isEqualTo(240);
        JsonNode before = overview(me, "2026-11-30");
        assertThat(before.at("/thisWeek/from").asText()).isEqualTo("2026-12-14");
    }

    @Test
    void everyDayOfTheWeekReadsTheSameMondayToSunday() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        hours(me, lawson, LocalDate.of(2026, 12, 14), 9, 12, "COMPLETED");
        for (int d = 14; d <= 20; d++) {
            setJapanTime(LocalDate.of(2026, 12, d), LocalTime.of(23, 30));
            JsonNode data = overview(me, null);
            assertThat(data.at("/thisWeek/from").asText()).as("day %d", d).isEqualTo("2026-12-14");
            assertThat(data.at("/thisWeek/to").asText()).as("day %d", d).isEqualTo("2026-12-20");
            assertThat(summary(me).at("/thisWeek/from").asText()).as("day %d", d).isEqualTo("2026-12-14");
        }
        // Monday 00:00 starts the next week (Japan time)
        setJapanTime(LocalDateTime.of(2026, 12, 21, 0, 0));
        assertThat(overview(me, null).at("/thisWeek/from").asText()).isEqualTo("2026-12-21");
        assertThat(summary(me).at("/thisWeek/to").asText()).isEqualTo("2026-12-27");
    }

    @Test
    void aWorseWindowAcrossTwoWeeksIsNamedBesideTheWeek() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // 8 h on Saturday and Sunday of this week, 8 h on Monday and Tuesday of the next: the week holds 16 h, but
        // 16–22/12 (and 17–23, 18–24, 19–25) hold 32 h > 28 h
        hours(me, lawson, LocalDate.of(2026, 12, 19), 9, 17, "PLANNED");
        hours(me, lawson, LocalDate.of(2026, 12, 20), 9, 17, "PLANNED");
        hours(me, lawson, LocalDate.of(2026, 12, 21), 9, 17, "PLANNED");
        hours(me, lawson, LocalDate.of(2026, 12, 22), 9, 17, "PLANNED");

        JsonNode data = overview(me, null);
        assertThat(data.at("/thisWeek/forecastMinutes").asInt()).isEqualTo(960);
        assertThat(data.at("/thisWeek/severity").asText()).isEqualTo("NORMAL");
        JsonNode worst = data.get("thisWeekWorst");
        assertThat(worst.get("rule").asText()).isEqualTo("TERM_WEEK");
        assertThat(worst.get("severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        // the earliest of the windows over the limit by the most
        assertThat(worst.get("from").asText()).isEqualTo("2026-12-16");
        assertThat(worst.get("to").asText()).isEqualTo("2026-12-22");
        assertThat(worst.get("forecastMinutes").asInt()).isEqualTo(1920);
        assertThat(worst.get("exceededMinutes").asInt()).isEqualTo(240);
        // the page's warnings list that window, so "Xem cảnh báo" finds its card
        boolean listed = false;
        for (JsonNode w : data.get("warnings")) {
            listed |= "TERM_WEEK".equals(w.path("ruleCode").asText()) && "2026-12-16".equals(w.path("from").asText())
                    && "2026-12-22".equals(w.path("to").asText());
        }
        assertThat(listed).as(data.get("warnings").toString()).isTrue();
        JsonNode home = summary(me);
        assertThat(home.at("/thisWeekWorst/from").asText()).isEqualTo("2026-12-16");
        assertThat(home.at("/thisWeekWorst/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
    }

    @Test
    void aWindowStartingThisWeekendCountsTheNextWeeksShiftsToo() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // 32 h from Monday 21/12 to Thursday 24/12, nothing this week: the windows 18–24, 19–25 and 20–26 still hold
        // dates of this week and 32 h, so the card names the first of them (the 28 h are checked on every 7 dates)
        for (int d = 21; d <= 24; d++) {
            hours(me, lawson, LocalDate.of(2026, 12, d), 9, 17, "PLANNED");
        }
        JsonNode data = overview(me, null);
        assertThat(data.at("/thisWeek/forecastMinutes").asInt()).isZero();
        assertThat(data.at("/thisWeek/severity").asText()).isEqualTo("NORMAL");
        assertThat(data.at("/thisWeekWorst/from").asText()).as(data.toString()).isEqualTo("2026-12-18");
        assertThat(data.at("/thisWeekWorst/to").asText()).isEqualTo("2026-12-24");
        assertThat(data.at("/thisWeekWorst/exceededMinutes").asInt()).isEqualTo(240);
        assertThat(data.get("status").asText()).isEqualTo("LIMIT_EXCEEDED");
        // a week later the same shifts are that week's own total
        setJapanTime(LocalDate.of(2026, 12, 23), LocalTime.NOON);
        JsonNode next = overview(me, null);
        assertThat(next.at("/thisWeek/from").asText()).isEqualTo("2026-12-21");
        assertThat(next.at("/thisWeek/forecastMinutes").asInt()).isEqualTo(1920);
        assertThat(next.at("/thisWeek/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(next.get("thisWeekWorst").isNull()).isTrue();
    }

    @Test
    void aWeekOfVacationDatesHasNoTermWeekButItsVacationDayIsChecked() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        ResultActions saved = postAs(me, BASE + "/vacations",
                "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-14\",\"endDate\":\"2026-12-31\"}");
        assertThat(status(saved)).as(body(saved)).isEqualTo(201);
        hours(me, lawson, LocalDate.of(2026, 12, 18), 8, 18, "PLANNED");
        JsonNode data = overview(me, null);
        assertThat(data.get("thisWeek").isNull()).as(data.toString()).isTrue();
        assertThat(data.at("/current/rule").asText()).isEqualTo("VACATION_DAY");
        assertThat(data.at("/thisWeekWorst/rule").asText()).isEqualTo("VACATION_DAY");
        assertThat(data.at("/thisWeekWorst/to").asText()).isEqualTo("2026-12-18");
        assertThat(data.at("/thisWeekWorst/severity").asText()).isEqualTo("LIMIT_EXCEEDED");
    }
}
