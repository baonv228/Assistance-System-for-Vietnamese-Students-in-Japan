package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boundaries of the rules, through the API only (QA). Each case states the reading of the contract it checks:
 * 7-date totals around W and L, windows over a month end, a year end and 29/02/2028, 24-hour shifts, breaks, shifts
 * ending at 00:00, night shifts touching a long vacation, and the design's 40-hour example.
 */
class QaBoundaryFlowTest extends QaSupport {

    /** The status of today's window (Dec 10–16) with the given total; the warn level from the server. */
    private JsonNode windowWithTotal(int total) throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        // Dec 10..14: 5 × 240 = 1200; today (Dec 16) the rest; Dec 15 empty
        for (int d = 10; d <= 14; d++) {
            saveShift(me, place, LocalDateTime.of(2026, 12, d, 8, 0), LocalDateTime.of(2026, 12, d, 12, 0), 0);
        }
        LocalDateTime start = LocalDateTime.of(2026, 12, 16, 6, 0);
        saveShift(me, place, start, start.plusMinutes(total - 1200), 0);
        return overview(me, null);
    }

    @Test
    void sevenDateTotalsAroundTheWarnLevelAndTheLimit() throws Exception {
        int warn = overview(member(), null).get("warnMinutes").asInt();
        int[] totals = {warn - 1, warn, 1679, 1680, 1681};
        for (int total : totals) {
            JsonNode o = windowWithTotal(total);
            JsonNode current = o.get("current");
            assertThat(current.get("rule").asText()).isEqualTo("TERM_WEEK");
            assertThat(current.get("from").asText()).isEqualTo("2026-12-10");
            assertThat(current.get("to").asText()).isEqualTo("2026-12-16");
            assertThat(current.get("forecastMinutes").asInt()).as("total %d", total).isEqualTo(total);
            assertThat(current.get("severity").asText()).as("total %d", total).isEqualTo(termLevel(total, warn));
            assertThat(current.get("remainingMinutes").asInt()).as("total %d", total)
                    .isEqualTo(Math.max(0, 1680 - total));
            assertThat(current.get("exceededMinutes").asInt()).as("total %d", total)
                    .isEqualTo(Math.max(0, total - 1680));
            // the status of the page is at least the level of today's window
            assertThat(rank(o.get("status").asText())).as("total %d", total)
                    .isGreaterThanOrEqualTo(rank(termLevel(total, warn)));
        }
    }

    @Test
    void exactlyTheLimitIsSavedWithoutAQuestionOneMinuteMoreAsks() throws Exception {
        for (int total : new int[]{1680, 1681}) {
            long me = member();
            long place = place(me, "Lawson");
            for (int d = 17; d <= 22; d++) {
                saveShift(me, place, LocalDateTime.of(2026, 12, d, 8, 0), LocalDateTime.of(2026, 12, d, 12, 0), 0);
            }
            LocalDateTime start = LocalDateTime.of(2026, 12, 23, 8, 0);
            ResultActions last = postAs(me, BASE + "/shifts",
                    shiftBody(place, start, start.plusMinutes(total - 1440), 0, false, null, null));
            JsonNode answer = tree(last);
            assertWording(answer);
            if (total == 1680) {
                assertThat(status(last)).as(answer.toString()).isEqualTo(201);
            } else {
                assertThat(status(last)).as(answer.toString()).isEqualTo(409);
                assertThat(answer.at("/data/code").asText()).isEqualTo("WMSG-05");
                assertThat(answer.at("/data/warnings/0/exceededMinutes").asInt()).isEqualTo(1);
                assertThat(count("work_shifts", me)).isEqualTo(6);
            }
        }
    }

    @Test
    void aWindowOverAMonthEnd() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        for (LocalDate d = LocalDate.of(2026, 11, 28); !d.isAfter(LocalDate.of(2026, 12, 4)); d = d.plusDays(1)) {
            saveShift(me, place, d.atTime(8, 0), d.atTime(12, 0), 0);
        }
        JsonNode o = overview(me, LocalDate.of(2026, 12, 1));
        List<JsonNode> term = warnings(o.get("warnings"), "TERM_WEEK");
        JsonNode reached = term.stream().filter(w -> w.get("severity").asText().equals("LIMIT_REACHED"))
                .findFirst().orElseThrow(() -> new AssertionError("no LIMIT_REACHED in " + term));
        assertThat(reached.get("from").asText()).isEqualTo("2026-11-28");
        assertThat(reached.get("to").asText()).isEqualTo("2026-12-04");
        assertThat(reached.get("forecastMinutes").asInt()).isEqualTo(1680);
        assertThat(reached.get("message").asText()).contains("28/11–04/12");
        assertThat(o.get("status").asText()).isEqualTo("LIMIT_REACHED");
    }

    @Test
    void aWindowOverAYearEndAsksAndIsWrittenWithBothYears() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        for (LocalDate d = LocalDate.of(2026, 12, 29); d.isBefore(LocalDate.of(2027, 1, 4)); d = d.plusDays(1)) {
            saveShift(me, place, d.atTime(8, 0), d.atTime(12, 0), 0);
        }
        LocalDateTime start = LocalDateTime.of(2027, 1, 4, 8, 0);
        ResultActions asked = postAs(me, BASE + "/shifts", shiftBody(place, start, start.plusMinutes(241), 0, false,
                null, null));
        assertThat(status(asked)).as(body(asked)).isEqualTo(409);
        saveShift(me, place, start, start.plusMinutes(241), 0);
        JsonNode o = overview(me, LocalDate.of(2026, 12, 28));
        JsonNode exceeded = warnings(o.get("warnings"), "TERM_WEEK").stream()
                .filter(w -> w.get("severity").asText().equals("LIMIT_EXCEEDED")).findFirst().orElseThrow();
        assertThat(exceeded.get("from").asText()).isEqualTo("2026-12-29");
        assertThat(exceeded.get("to").asText()).isEqualTo("2027-01-04");
        assertThat(exceeded.get("forecastMinutes").asInt()).isEqualTo(1681);
        assertThat(exceeded.get("exceededMinutes").asInt()).isEqualTo(1);
        assertThat(exceeded.get("message").asText()).contains("29/12/2026–04/01/2027").contains("vượt 1 phút");
    }

    @Test
    void theLeapDayIsADateOfItsOwn() throws Exception {
        setJapanTime(LocalDate.of(2028, 2, 20), LocalTime.NOON);
        long me = member();
        long place = place(me, "Lawson");
        for (LocalDate d = LocalDate.of(2028, 2, 26); !d.isAfter(LocalDate.of(2028, 3, 3)); d = d.plusDays(1)) {
            saveShift(me, place, d.atTime(8, 0), d.atTime(12, 0), 0);
        }
        JsonNode o = overview(me, LocalDate.of(2028, 2, 29));
        assertThat(o.get("weekStart").asText()).isEqualTo("2028-02-28");
        JsonNode leap = o.get("days").get(1);
        assertThat(leap.get("date").asText()).isEqualTo("2028-02-29");
        assertThat(leap.get("forecastMinutes").asInt()).isEqualTo(240);
        JsonNode reached = warnings(o.get("warnings"), "TERM_WEEK").stream()
                .filter(w -> w.get("severity").asText().equals("LIMIT_REACHED")).findFirst().orElseThrow();
        assertThat(reached.get("from").asText()).isEqualTo("2028-02-26");
        assertThat(reached.get("to").asText()).isEqualTo("2028-03-03");
        assertThat(reached.get("message").asText()).contains("26/02–03/03");
        // the windows ending 02/03 and 04/03 hold six of the dates: 24 h, "sắp đạt giới hạn"
        setJapanTime(LocalDate.of(2028, 3, 2), LocalTime.NOON);
        JsonNode current = overview(me, null).get("current");
        assertThat(current.get("from").asText()).isEqualTo("2028-02-25");
        assertThat(current.get("forecastMinutes").asInt()).isEqualTo(1440);
    }

    @Test
    void aShiftOfExactly24HoursIsTakenOneMinuteMoreIsNot() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 0, 0);
        JsonNode saved = saveShift(me, place, start, start.plusMinutes(1440), 0);
        assertThat(saved.at("/data/shift/minutes").asInt()).isEqualTo(1440);
        LocalDateTime other = LocalDateTime.of(2026, 12, 23, 0, 0);
        ResultActions tooLong = postAs(me, BASE + "/shifts", shiftBody(place, other, other.plusMinutes(1441), 0, false,
                null, null));
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/end").isTextual()).as(body(tooLong)).isTrue();
        assertThat(count("work_shifts", me)).isEqualTo(1);
    }

    @Test
    void aBreakOneMinuteShorterThanTheShiftIsTakenAsLongIsNot() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 9, 0);
        JsonNode saved = saveShift(me, place, start, start.plusMinutes(60), 59);
        assertThat(saved.at("/data/shift/minutes").asInt()).isEqualTo(1);
        LocalDateTime later = LocalDateTime.of(2026, 12, 21, 12, 0);
        ResultActions equal = postAs(me, BASE + "/shifts", shiftBody(place, later, later.plusMinutes(60), 60, false,
                null, null));
        assertThat(status(equal)).isEqualTo(400);
        assertThat(tree(equal).at("/data/breakMinutes").isTextual()).as(body(equal)).isTrue();
        ResultActions negative = postAs(me, BASE + "/shifts", shiftBody(place, later, later.plusMinutes(60), -1, false,
                null, null));
        assertThat(status(negative)).isEqualTo(400);
    }

    @Test
    void aShiftEndingAtMidnightBelongsToItsStartDateOnly() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        JsonNode saved = saveShift(me, place, LocalDateTime.of(2026, 12, 22, 16, 0),
                LocalDateTime.of(2026, 12, 23, 0, 0), 0);
        assertThat(saved.at("/data/shift/crossesMidnight").asBoolean()).isFalse();
        JsonNode o = overview(me, LocalDate.of(2026, 12, 22));
        assertThat(o.get("days").get(1).get("date").asText()).isEqualTo("2026-12-22");
        assertThat(o.get("days").get(1).get("forecastMinutes").asInt()).isEqualTo(480);
        assertThat(o.get("days").get(2).get("forecastMinutes").asInt()).isZero();
        // a shift starting at 00:00 the next day is adjacent, not overlapping
        JsonNode next = saveShift(me, place, LocalDateTime.of(2026, 12, 23, 0, 0),
                LocalDateTime.of(2026, 12, 23, 4, 0), 0);
        assertThat(next.at("/data/shift/id").asLong()).isPositive();
    }

    @Test
    void aNightShiftOnTheLastVacationDateCountsItsMorningInTheTerm() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        vacation(me, "Nghỉ đông", LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 25));
        saveShift(me, place, LocalDateTime.of(2026, 12, 25, 22, 0), LocalDateTime.of(2026, 12, 26, 6, 0), 0);
        for (int d = 27; d <= 31; d++) {
            saveShift(me, place, LocalDateTime.of(2026, 12, d, 8, 0), LocalDateTime.of(2026, 12, d, 12, 24), 0);
        }
        // window 25–31/12: term dates 26–31; 360 (06:00 of the 26th) + 5 × 264 = 1680
        JsonNode o = overview(me, LocalDate.of(2026, 12, 28));
        JsonNode reached = warnings(o.get("warnings"), "TERM_WEEK").stream()
                .filter(w -> rank(w.get("severity").asText()) >= rank("LIMIT_REACHED")).findFirst()
                .orElseThrow(() -> new AssertionError("the morning after the vacation is not counted: " + o));
        assertThat(reached.get("forecastMinutes").asInt()).isEqualTo(1680);
        assertThat(reached.get("allocationSensitive").asBoolean()).isTrue();
        // and the whole night counted on the vacation date (START_DAY) is exactly 8 hours
        JsonNode vacationDay = warnings(o.get("warnings"), "VACATION_DAY").stream().findFirst()
                .orElseThrow(() -> new AssertionError("no VACATION_DAY check for 25/12: " + o.get("warnings")));
        assertThat(vacationDay.get("to").asText()).isEqualTo("2026-12-25");
        assertThat(vacationDay.get("severity").asText()).isEqualTo("LIMIT_REACHED");
    }

    @Test
    void aNightShiftOnTheEveOfAVacationCountsWhollyInTheTerm() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        vacation(me, "Nghỉ Tết", LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 9));
        for (LocalDate d = LocalDate.of(2026, 12, 29); d.isBefore(LocalDate.of(2027, 1, 4)); d = d.plusDays(1)) {
            saveShift(me, place, d.atTime(8, 0), d.atTime(11, 20), 0);
        }
        saveShift(me, place, LocalDateTime.of(2027, 1, 4, 22, 0), LocalDateTime.of(2027, 1, 5, 6, 0), 0);
        // window 29/12–04/01: 6 × 200 + the whole night on its start date (480) = 1680; split it would be 1320
        JsonNode o = overview(me, LocalDate.of(2027, 1, 4));
        JsonNode reached = warnings(o.get("warnings"), "TERM_WEEK").stream()
                .filter(w -> w.get("to").asText().equals("2027-01-04")).findFirst()
                .orElseThrow(() -> new AssertionError("no warning for 29/12–04/01: " + o.get("warnings")));
        assertThat(reached.get("severity").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(reached.get("forecastMinutes").asInt()).isEqualTo(1680);
        assertThat(reached.get("allocationSensitive").asBoolean()).isTrue();
    }

    @Test
    void theDesignsFortyHourExampleIsTwelveHoursOver() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        int[][] plan = {{24, 6}, {25, 6}, {26, 8}, {27, 8}, {28, 6}, {29, 6}};      // Thu 24/12 … Tue 29/12
        for (int[] day : plan) {
            LocalDateTime start = LocalDateTime.of(2026, 12, day[0], 9, 0);
            saveShift(me, place, start, start.plusHours(day[1]), 0);
        }
        JsonNode o = overview(me, LocalDate.of(2026, 12, 28));
        JsonNode exceeded = warnings(o.get("warnings"), "TERM_WEEK").stream()
                .filter(w -> w.get("severity").asText().equals("LIMIT_EXCEEDED")).findFirst().orElseThrow();
        assertThat(exceeded.get("forecastMinutes").asInt()).isEqualTo(2400);
        assertThat(exceeded.get("exceededMinutes").asInt()).isEqualTo(720);
        assertThat(exceeded.get("message").asText()).contains("vượt 12 giờ");
        // the calendar week Mon 21 – Sun 27 holds exactly 28 hours: a calendar-week tool would not say "vượt"
        JsonNode week = overview(me, LocalDate.of(2026, 12, 21)).get("weekTotals");
        assertThat(week.get("forecastMinutes").asInt()).isEqualTo(1680);
    }
}
