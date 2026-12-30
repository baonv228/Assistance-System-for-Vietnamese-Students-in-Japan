package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The server's own time zone changes nothing (QA): the same schedule saved and read with the JVM default zone set to
 * UTC and to America/Los_Angeles (daylight saving) gives the same dates, states, totals, warnings and overlap answers
 * as with the machine's zone. Japan time is the only time of the module.
 */
class QaTimeZoneFlowTest extends QaSupport {

    private final TimeZone original = TimeZone.getDefault();

    @AfterEach
    void restoreTheZone() {
        TimeZone.setDefault(original);
    }

    /** Saves the scenario for a new member and returns what the API answers about it, member-independent. */
    private List<String> scenario() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        List<String> seen = new ArrayList<>();
        vacation(me, "Nghỉ", LocalDate.of(2027, 3, 8), LocalDate.of(2027, 3, 12));
        // around the US daylight-saving change (14/03/2027 02:00 in Los Angeles = 14/03 18:00 Japan) and Japan midnight
        saveShift(me, place, LocalDateTime.of(2027, 3, 12, 22, 0), LocalDateTime.of(2027, 3, 13, 6, 0), 45);
        saveShift(me, place, LocalDateTime.of(2027, 3, 14, 17, 0), LocalDateTime.of(2027, 3, 14, 23, 59), 0);
        saveShift(me, place, LocalDateTime.of(2027, 3, 15, 0, 0), LocalDateTime.of(2027, 3, 15, 8, 0), 0);
        saveShift(me, place, LocalDateTime.of(2026, 12, 15, 23, 0), LocalDateTime.of(2026, 12, 16, 7, 0), 30);
        // one minute into the shift ending 23:59: refused (WMSG-04)
        ResultActions overlap = postAs(me, BASE + "/shifts", shiftBody(place, LocalDateTime.of(2027, 3, 14, 23, 58),
                LocalDateTime.of(2027, 3, 15, 0, 0), 0, false, null, null));
        seen.add("overlap " + status(overlap));
        for (JsonNode s : tree(getAs(me, BASE + "/shifts?from=2026-12-14&to=2027-03-20")).at("/data/shifts")) {
            seen.add("shift " + s.get("start").asText() + " " + s.get("end").asText() + " " + s.get("state").asText()
                    + " " + s.get("minutes").asInt() + " " + s.get("crossesMidnight").asBoolean());
        }
        for (JsonNode v : tree(getAs(me, BASE + "/vacations")).at("/data/vacations")) {
            seen.add("vacation " + v.get("startDate").asText() + " " + v.get("endDate").asText() + " " + v.get("days"));
        }
        for (String date : List.of("2026-12-16", "2027-03-10", "2027-03-15")) {
            JsonNode o = overview(me, LocalDate.parse(date));
            seen.add("overview " + date + " today " + o.get("today").asText() + " week " + o.get("weekStart").asText()
                    + " status " + o.get("status").asText() + " pending " + o.get("pendingCount").asInt());
            for (JsonNode day : o.get("days")) {
                seen.add("day " + day.get("date").asText() + " " + day.get("vacation").asBoolean() + " "
                        + day.get("forecastMinutes").asInt() + " " + day.get("pendingMinutes").asInt() + " "
                        + day.get("capacityMinutes") + " " + day.get("shifts").size());
            }
            for (JsonNode w : o.get("warnings")) {
                seen.add("warning " + w.get("code").asText() + " " + w.get("from").asText() + " " + w.get("to").asText()
                        + " " + w.get("forecastMinutes") + " " + w.get("message").asText().replaceAll("\\d{2}:\\d{2}", "hh:mm"));
            }
        }
        byte[] csv = getAs(me, BASE + "/export?from=2026-12-01&to=2027-03-31&include=ALL").andReturn().getResponse()
                .getContentAsByteArray();
        String text = new String(csv, java.nio.charset.StandardCharsets.UTF_8);
        // drop the export time line (it carries the clock of the test, not of the zone)
        seen.add("csv " + text.replaceAll("Xuất lúc: [^\"]*", "Xuất lúc: …"));
        return seen;
    }

    @Test
    void datesStatesAndOverlapDoNotDependOnTheServersZone() throws Exception {
        List<String> machine = scenario();
        assertThat(machine).contains("overlap 409");
        assertThat(machine).anyMatch(s -> s.startsWith("vacation 2027-03-08 2027-03-12 5"));
        for (String zone : List.of("UTC", "America/Los_Angeles")) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            List<String> there = scenario();
            TimeZone.setDefault(original);
            assertThat(there).as("JVM zone " + zone).containsExactlyElementsOf(machine);
        }
    }

    /**
     * Latent: DATE columns are bound with {@code java.sql.Date.valueOf(LocalDate)} (midnight in the JVM's zone at
     * the moment of the call), and Connector/J turns that back into a date with the zone it read when the connection
     * opened. When the JVM's default zone is moved east after the pool opened (here to Japan time, ahead of the
     * machine's), the date written is the day before. {@code setObject(i, LocalDate)} carries no zone.
     */
    @Test
    void vacationDatesDoNotMoveWhenTheJvmZoneChangesAfterThePoolOpened() throws Exception {
        long me = member();
        vacation(me, "warm-up", LocalDate.of(2027, 5, 3), LocalDate.of(2027, 5, 4));   // the pool is open
        List<String> stored = new ArrayList<>();
        for (String zone : List.of("Asia/Tokyo", "Pacific/Kiritimati")) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            long id = vacation(me, zone, LocalDate.of(2027, 3, 8), LocalDate.of(2027, 3, 12));
            TimeZone.setDefault(original);
            vacationRows(me).stream().filter(row -> ((Number) row.get("id")).longValue() == id)
                    .forEach(row -> stored.add(zone + " " + row.get("start_date") + " " + row.get("end_date")));
            assertThat(status(deleteAs(me, BASE + "/vacations/" + id))).isIn(200, 409);
            assertThat(vacationRows(me)).extracting(row -> row.get("id")).doesNotContain(id);
        }
        assertThat(stored).containsExactly("Asia/Tokyo 2027-03-08 2027-03-12", "Pacific/Kiritimati 2027-03-08 2027-03-12");
    }
}
