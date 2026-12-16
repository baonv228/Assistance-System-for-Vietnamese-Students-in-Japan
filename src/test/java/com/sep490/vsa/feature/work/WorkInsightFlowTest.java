package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Overview, "Kiểm tra nhận thêm ca", statistics, "Chép tuần trước" and the rules (FR-04 … FR-07, FR-10, FR-11). The
 * numbers the rule engine works out are checked in WorkRulesFlowTest; this class checks the shape, the dates, what is
 * listed and that reading writes nothing.
 */
class WorkInsightFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";

    @Test
    void theOverviewOfAMemberWithoutPlaces() throws Exception {
        long me = member();
        ResultActions answer = getAs(me, BASE + "/overview");
        assertThat(status(answer)).as(body(answer)).isEqualTo(200);
        JsonNode data = tree(answer).get("data");
        assertThat(data.get("today").asText()).isEqualTo("2026-12-16");
        assertThat(data.get("date").asText()).isEqualTo("2026-12-16");
        assertThat(data.get("weekStart").asText()).isEqualTo("2026-12-14");
        assertThat(data.get("weekEnd").asText()).isEqualTo("2026-12-20");
        assertThat(data.get("hasPlaces").asBoolean()).isFalse();
        assertThat(data.get("status").asText()).isNotBlank();
        assertThat(data.has("current")).isTrue();
        assertThat(data.get("currentVacation").isNull()).isTrue();
        assertThat(data.get("days")).hasSize(7);
        assertThat(data.get("pending")).isEmpty();
        assertThat(data.get("pendingCount").asInt()).isZero();
        // the 6 hour rules of V32, then the 4 rules V33 added (LABOR_WEEK, the premiums, the untaxed commuting amount)
        assertThat(data.get("rules")).hasSize(10);
        assertThat(data.get("warnMinutes").asInt()).isEqualTo(1440);
        assertThat(data.get("disclaimer").asText()).isNotBlank();
        assertThat(data.at("/monthTotals/month").asText()).isEqualTo("2026-12");
        for (String field : List.of("actualMinutes", "plannedMinutes", "forecastMinutes")) {
            assertThat(data.get("weekTotals").has(field)).as(field).isTrue();
        }
    }

    @Test
    void theOverviewListsTheWeekThePendingShiftsAndTheCurrentVacation() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        long pending = shift(me, lawson, "2026-12-14T18:00", "2026-12-14T22:00");
        long done = shift(me, family, "2026-12-15T18:00", "2026-12-15T22:00", 30, true);
        long cancelled = shift(me, lawson, "2026-12-17T10:00", "2026-12-17T12:00");
        postAs(me, BASE + "/shifts/" + cancelled + "/cancel", null);
        long planned = shift(me, lawson, "2026-12-18T18:00", "2026-12-18T22:00");
        long older = shift(me, family, "2026-12-01T18:00", "2026-12-01T20:00");
        postAs(me, BASE + "/vacations", "{\"name\":\"Nghỉ đông\",\"startDate\":\"2026-12-16\",\"endDate\":\"2026-12-31\"}");

        JsonNode data = tree(getAs(me, BASE + "/overview")).get("data");
        assertThat(data.get("hasPlaces").asBoolean()).isTrue();
        JsonNode days = data.get("days");
        assertThat(days.at("/0/date").asText()).isEqualTo("2026-12-14");
        assertThat(days.at("/6/date").asText()).isEqualTo("2026-12-20");
        assertThat(days.at("/0/shifts/0/id").asLong()).isEqualTo(pending);
        assertThat(days.at("/0/shifts/0/state").asText()).isEqualTo("PENDING_CONFIRMATION");
        assertThat(days.at("/1/shifts/0/id").asLong()).isEqualTo(done);
        assertThat(days.at("/3/shifts/0/state").asText()).isEqualTo("CANCELLED");
        assertThat(days.at("/4/shifts/0/id").asLong()).isEqualTo(planned);
        assertThat(days.at("/1/vacation").asBoolean()).isFalse();
        assertThat(days.at("/2/vacation").asBoolean()).isTrue();
        assertThat(days.at("/2/vacationName").asText()).isEqualTo("Nghỉ đông");
        for (JsonNode day : days) {
            assertThat(day.has("capacityMinutes")).isTrue();
            assertThat(day.has("pendingMinutes")).isTrue();
        }
        assertThat(data.at("/currentVacation/name").asText()).isEqualTo("Nghỉ đông");
        assertThat(data.at("/currentVacation/startDate").asText()).isEqualTo("2026-12-16");

        // Oldest first
        assertThat(data.get("pendingCount").asInt()).isEqualTo(2);
        assertThat(data.at("/pending/0/id").asLong()).isEqualTo(older);
        assertThat(data.at("/pending/1/id").asLong()).isEqualTo(pending);

        // Minutes by place in the week: Lawson 4 h planned (the cancelled shift left out), FamilyMart 3 h 30 worked
        JsonNode byPlace = data.get("byPlace");
        assertThat(byPlace).hasSize(2);
        JsonNode first = byPlace.get(0).get("workPlaceId").asLong() == lawson ? byPlace.get(0) : byPlace.get(1);
        JsonNode second = first == byPlace.get(0) ? byPlace.get(1) : byPlace.get(0);
        assertThat(first.get("name").asText()).isEqualTo("Lawson");
        assertThat(first.get("plannedMinutes").asInt()).isEqualTo(480);
        assertThat(first.get("actualMinutes").asInt()).isZero();
        assertThat(second.get("workPlaceId").asLong()).isEqualTo(family);
        assertThat(second.get("actualMinutes").asInt()).isEqualTo(210);

        // Another week
        JsonNode next = tree(getAs(me, BASE + "/overview?date=2026-12-23")).get("data");
        assertThat(next.get("weekStart").asText()).isEqualTo("2026-12-21");
        assertThat(next.get("today").asText()).isEqualTo("2026-12-16");
        assertThat(status(getAs(me, BASE + "/overview?date=23-12-2026"))).isEqualTo(400);
        assertThat(status(getAs(me, BASE + "/overview?date=2028-01-01"))).isEqualTo(400);
    }

    @Test
    void statisticsAreBucketedByWeekOrMonth() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        shift(me, lawson, "2026-12-15T18:00", "2026-12-15T22:00", 0, true);
        shift(me, lawson, "2026-10-05T18:00", "2026-10-05T20:00", 0, true);

        JsonNode weeks = tree(getAs(me, BASE + "/statistics")).get("data");
        assertThat(weeks.get("by").asText()).isEqualTo("WEEK");
        assertThat(weeks.get("from").asText()).isEqualTo("2026-09-28");
        assertThat(weeks.get("to").asText()).isEqualTo("2026-12-20");
        assertThat(weeks.get("buckets")).hasSize(12);
        assertThat(weeks.at("/buckets/0/start").asText()).isEqualTo("2026-09-28");
        assertThat(weeks.at("/buckets/0/end").asText()).isEqualTo("2026-10-04");
        assertThat(weeks.at("/buckets/11/start").asText()).isEqualTo("2026-12-14");
        assertThat(weeks.at("/buckets/11/label").asText()).isNotBlank();
        assertThat(weeks.get("limitMinutes").asInt()).isEqualTo(1680);
        assertThat(weeks.at("/byPlace/0/actualMinutes").asInt()).isEqualTo(360);
        for (String field : List.of("actualMinutes", "plannedMinutes", "forecastMinutes", "vacationDays")) {
            assertThat(weeks.at("/buckets/0").has(field)).as(field).isTrue();
        }

        // A WEEK range starting on a Thursday starts on its Monday
        JsonNode moved = tree(getAs(me, BASE + "/statistics?from=2026-12-03&to=2026-12-16")).get("data");
        assertThat(moved.get("from").asText()).isEqualTo("2026-11-30");
        assertThat(moved.get("buckets")).hasSize(3);

        JsonNode months = tree(getAs(me, BASE + "/statistics?from=2026-10-05&to=2026-12-16&by=MONTH")).get("data");
        assertThat(months.get("from").asText()).isEqualTo("2026-10-01");
        assertThat(months.get("to").asText()).isEqualTo("2026-12-31");
        assertThat(months.get("buckets")).hasSize(3);
        assertThat(months.at("/buckets/0/label").asText()).isEqualTo("10/2026");
        assertThat(months.at("/buckets/2/label").asText()).isEqualTo("12/2026");
        assertThat(months.at("/buckets/1/end").asText()).isEqualTo("2026-11-30");

        assertThat(status(getAs(me, BASE + "/statistics?by=YEAR"))).isEqualTo(400);
        ResultActions tooLong = getAs(me, BASE + "/statistics?from=2025-01-01&to=2026-12-16");
        assertThat(status(tooLong)).isEqualTo(400);
        assertThat(tree(tooLong).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 400 ngày.");
    }

    /**
     * The 400 dates hold for the whole weeks or months read: 400 dates from a Wednesday widen to 406 by WEEK; 366 dates
     * from the 31st widen to 396 by MONTH (allowed), 397 dates from the 31st to 427 (refused). Dates outside
     * [01/01/2000, today + 1 year] are refused before anything is read.
     */
    @Test
    void statisticsKeepTheLimitAfterWideningAndTheDateWindow() throws Exception {
        long me = member();
        place(me, "Lawson");
        // 2025-11-12 (Wednesday) + 399 days = 2026-12-16 (Wednesday): 400 dates, 406 once widened to whole weeks
        ResultActions weeks = getAs(me, BASE + "/statistics?from=2025-11-12&to=2026-12-16");
        assertThat(status(weeks)).as(body(weeks)).isEqualTo(400);
        assertThat(tree(weeks).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 400 ngày.");
        ResultActions fewerWeeks = getAs(me, BASE + "/statistics?from=2025-11-17&to=2026-12-16");
        assertThat(status(fewerWeeks)).as(body(fewerWeeks)).isEqualTo(200);
        assertThat(tree(fewerWeeks).at("/data/to").asText()).isEqualTo("2026-12-20");

        ResultActions months = getAs(me, BASE + "/statistics?from=2025-12-31&to=2026-12-31&by=MONTH");
        assertThat(status(months)).as(body(months)).isEqualTo(200);
        assertThat(tree(months).at("/data/from").asText()).isEqualTo("2025-12-01");
        assertThat(tree(months).at("/data/buckets")).hasSize(13);
        ResultActions moreMonths = getAs(me, BASE + "/statistics?from=2025-12-31&to=2027-01-31&by=MONTH");
        assertThat(status(moreMonths)).as(body(moreMonths)).isEqualTo(400);
        assertThat(tree(moreMonths).at("/data/to").asText()).isEqualTo("Khoảng ngày tối đa 400 ngày.");

        // reads: [01/01/2000, today + 1 year]; outside, 400 before anything is read (never a 500)
        for (String url : List.of("/statistics?from=1999-12-31&to=2000-01-10", "/statistics?from=2027-12-10&to=2027-12-17",
                "/statistics?from=9999-12-01&to=9999-12-31&by=MONTH", "/statistics?from=0000-01-01&to=0000-02-01",
                "/shifts?from=1999-12-31&to=2000-01-02", "/shifts?from=2027-12-16&to=2027-12-17",
                "/export?from=9999-12-31&to=9999-12-31", "/export?from=1999-12-01&to=2000-01-31",
                "/overview?date=1999-12-31", "/overview?date=2027-12-17", "/overview?date=0001-01-01")) {
            ResultActions far = getAs(me, BASE + url);
            assertThat(status(far)).as(url + " " + body(far)).isEqualTo(400);
            assertThat(tree(far).at("/data").toString()).as(url).contains(WorkRange.READ_WINDOW);
        }
        // the edges are read, older than the 3 years a shift may be written in
        ResultActions first = getAs(me, BASE + "/statistics?from=2000-01-01&to=2000-01-10");
        assertThat(status(first)).as(body(first)).isEqualTo(200);
        assertThat(tree(first).at("/data/from").asText()).isEqualTo("1999-12-27");
        for (String url : List.of("/statistics?from=2000-01-01&to=2000-12-31&by=MONTH",
                "/statistics?from=2027-12-01&to=2027-12-16&by=MONTH", "/shifts?from=2000-01-01&to=2000-01-07",
                "/export?from=2000-01-01&to=2000-03-31", "/export?from=2027-12-01&to=2027-12-16",
                "/overview?date=2000-01-01", "/overview?date=2027-12-16")) {
            ResultActions edge = getAs(me, BASE + url);
            assertThat(status(edge)).as(url + " " + body(edge)).isEqualTo(200);
        }
    }

    /**
     * Hours a member saved stay readable and exportable as they age: four years later the list, the overview, the
     * statistics and the CSV still show them, while a change to them is refused (writes keep the 3-year window).
     */
    @Test
    void savedHoursStayReadableAsTheyAge() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long worked = shift(me, lawson, "2026-12-15T08:00", "2026-12-15T12:00", 0, true);
        setJapanTime(LocalDate.of(2030, 12, 16), LocalTime.NOON);

        JsonNode list = tree(getAs(me, BASE + "/shifts?from=2026-12-14&to=2026-12-20")).get("data");
        assertThat(list.get("shifts")).hasSize(1);
        assertThat(list.at("/shifts/0/id").asLong()).isEqualTo(worked);
        JsonNode week = tree(getAs(me, BASE + "/overview?date=2026-12-15")).get("data");
        assertThat(week.get("today").asText()).isEqualTo("2030-12-16");
        assertThat(week.get("weekStart").asText()).isEqualTo("2026-12-14");
        assertThat(week.at("/days/1/actualMinutes").asInt()).isEqualTo(240);
        assertThat(week.at("/days/1/shifts/0/id").asLong()).isEqualTo(worked);
        JsonNode stats = tree(getAs(me, BASE + "/statistics?from=2026-12-14&to=2026-12-20")).get("data");
        assertThat(stats.at("/totals/actualMinutes").asInt()).isEqualTo(240);
        ResultActions csv = getAs(me, BASE + "/export?from=2026-12-01&to=2026-12-31");
        assertThat(status(csv)).isEqualTo(200);
        assertThat(body(csv)).contains("\"2026-12-15\",\"T3\",\"Lawson\",\"08:00\",\"12:00\"");

        ResultActions change = putAs(me, BASE + "/shifts/" + worked,
                shiftJson(lawson, "2026-12-15T08:00", "2026-12-15T11:00", 0, true, null));
        assertThat(status(change)).as(body(change)).isEqualTo(400);
        assertThat(tree(change).at("/data/start").asText()).isEqualTo(WorkShiftChecks.DATE_WINDOW);
        ResultActions copy = postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-21\",\"mode\":\"PREVIEW\"}");
        assertThat(status(copy)).as(body(copy)).isEqualTo(400);
        assertThat(tree(copy).at("/data/weekStart").asText()).isEqualTo(WorkRange.DATE_WINDOW);
    }

    @Test
    void theRulesInForceToday() throws Exception {
        long me = member();
        JsonNode data = tree(getAs(me, BASE + "/rules")).get("data");
        List<String> codes = new ArrayList<>();
        data.get("rules").forEach(r -> codes.add(r.get("code").asText()));
        assertThat(codes).containsExactly("TERM_WEEK", "VACATION_DAY", "MIXED_WINDOW", "LABOR_DAY", "LABOR_BREAK",
                "PROHIBITED_WORKPLACE", "LABOR_WEEK", "NIGHT_PREMIUM", "OVERTIME_PREMIUM", "COMMUTE_NONTAX");
        assertThat(data.at("/rules/6/limitMinutes").asInt()).isEqualTo(2400);
        assertThat(data.at("/rules/7/ratePct").asInt()).isEqualTo(25);
        assertThat(data.at("/rules/8/ratePct").asInt()).isEqualTo(25);
        assertThat(data.at("/rules/9/amountYen").asInt()).isEqualTo(150000);
        assertThat(data.at("/rules/0/ratePct").isNull()).isTrue();
        assertThat(data.at("/rules/0/limitMinutes").asInt()).isEqualTo(1680);
        assertThat(data.at("/rules/0/sourceUrl").asText()).startsWith("https://");
        assertThat(data.at("/rules/0/verification").asText()).isIn("VERIFIED", "UNVERIFIED");
        assertThat(data.at("/rules/0/verifiedOn").asText()).isEqualTo("2026-12-15");
        assertThat(data.at("/rules/2/limitMinutes").isNull()).isTrue();
        assertThat(data.get("warnMinutes").asInt()).isEqualTo(1440);
        assertThat(data.get("disclaimer").asText()).isNotBlank();
    }

    @Test
    void checkingAShiftWritesNothingAnywhere() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long evening = shift(me, lawson, "2026-12-18T18:00", "2026-12-18T22:00");
        long[] before = counts(me);

        ResultActions check = postAs(me, BASE + "/shifts/check", """
                {"workPlaceId":%d,"start":"2026-12-18T21:00","end":"2026-12-19T02:00","breakMinutes":0}"""
                .formatted(lawson));
        assertThat(status(check)).as(body(check)).isEqualTo(200);
        JsonNode data = tree(check).get("data");
        assertThat(data.get("minutes").asInt()).isEqualTo(300);
        assertThat(data.get("crossesMidnight").asBoolean()).isTrue();
        assertThat(data.get("blocking")).hasSize(1);
        assertThat(data.at("/blocking/0/code").asText()).isEqualTo("OVERLAP");
        assertThat(data.at("/blocking/0/shiftId").asLong()).isEqualTo(evening);
        assertThat(data.at("/blocking/0/message").asText()).startsWith("Ca này trùng giờ với ca ở Lawson");
        for (String field : List.of("before", "after", "warnings", "needsConfirmation", "maxAdditionalMinutes",
                "maxAdditionalDate", "disclaimer")) {
            assertThat(data.has(field)).as(field).isTrue();
        }

        // The shift itself, moved: it does not meet its own old version
        ResultActions own = postAs(me, BASE + "/shifts/check", """
                {"workPlaceId":%d,"start":"2026-12-18T19:00","end":"2026-12-18T23:00","shiftId":%d}"""
                .formatted(lawson, evening));
        assertThat(tree(own).at("/data/blocking")).isEmpty();

        ResultActions bad = postAs(me, BASE + "/shifts/check", "{\"workPlaceId\":" + lawson + ",\"start\":\"x\"}");
        assertThat(status(bad)).isEqualTo(400);
        assertThat(counts(me)).containsExactly(before);
    }

    /** With the id of a worked shift the check validates like its update: the worked end cannot be in the future. */
    @Test
    void checkingAWorkedShiftRefusesAnEndStillToCome() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        // the clock: Wednesday 16/12/2026 12:00, Japan time
        long worked = shift(me, lawson, "2026-12-15T08:00", "2026-12-15T12:00", 0, true);
        long planned = shift(me, lawson, "2026-12-15T18:00", "2026-12-15T20:00");
        long[] before = counts(me);
        String later = """
                {"workPlaceId":%d,"start":"2026-12-16T08:00","end":"2026-12-16T13:00","breakMinutes":0,"shiftId":%d}""";

        ResultActions refused = postAs(me, BASE + "/shifts/check", later.formatted(lawson, worked));
        assertThat(status(refused)).as(body(refused)).isEqualTo(400);
        assertThat(tree(refused).at("/data/end").asText()).isEqualTo(WorkShiftChecks.NOT_FINISHED);
        // the update of that shift answers the same
        ResultActions update = putAs(me, BASE + "/shifts/" + worked, later.formatted(lawson, worked));
        assertThat(status(update)).as(body(update)).isEqualTo(400);
        assertThat(tree(update).at("/data/end").asText()).isEqualTo(WorkShiftChecks.NOT_FINISHED);

        // within now + 5 minutes it is checked; a planned shift or a new one may end later
        ResultActions soon = postAs(me, BASE + "/shifts/check", """
                {"workPlaceId":%d,"start":"2026-12-16T08:00","end":"2026-12-16T12:05","shiftId":%d}"""
                .formatted(lawson, worked));
        assertThat(status(soon)).as(body(soon)).isEqualTo(200);
        assertThat(status(postAs(me, BASE + "/shifts/check", later.formatted(lawson, planned)))).isEqualTo(200);
        assertThat(status(postAs(me, BASE + "/shifts/check", """
                {"workPlaceId":%d,"start":"2026-12-16T08:00","end":"2026-12-16T13:00"}""".formatted(lawson))))
                .isEqualTo(200);
        assertThat(counts(me)).containsExactly(before);
    }

    private long[] counts(long userId) {
        return new long[]{count("work_shifts", userId), count("work_places", userId), count("work_vacations", userId),
                total("notifications"), total("point_transactions"), total("coin_transactions"),
                total("activity_logs"),
                jdbc.queryForObject("SELECT COALESCE(SUM(UNIX_TIMESTAMP(updated_at)), 0) FROM work_shifts WHERE user_id = ?",
                        Long.class, userId)};
    }

    private long total(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    // ---------------------------------------------------------------- copy week

    @Test
    void copyingLastWeekShowsWhatEachCopyWouldDo() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long family = place(me, "FamilyMart");
        long closing = place(me, "Sắp nghỉ");
        long ok = shift(me, lawson, "2026-12-07T18:00", "2026-12-07T22:00", 0, true);
        long exists = shift(me, lawson, "2026-12-08T10:00", "2026-12-08T14:00", 0, true);
        long overlap = shift(me, lawson, "2026-12-09T18:00", "2026-12-09T22:00", 0, true);
        long inactive = shift(me, closing, "2026-12-10T18:00", "2026-12-10T22:00", 0, true);
        long cancelled = shift(me, family, "2026-12-11T18:00", "2026-12-11T22:00");
        postAs(me, BASE + "/shifts/" + cancelled + "/cancel", null);
        // In the target week: the same shift, and a shift meeting Wednesday's copy
        shift(me, lawson, "2026-12-15T10:00", "2026-12-15T14:00", 0, true);
        long conflict = shift(me, family, "2026-12-16T20:00", "2026-12-16T23:00");
        putAs(me, BASE + "/places/" + closing + "/archived", "{\"archived\":true}");

        JsonNode preview = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}")).get("data");
        assertThat(preview.get("sourceWeekStart").asText()).isEqualTo("2026-12-07");
        assertThat(preview.get("weekStart").asText()).isEqualTo("2026-12-14");
        assertThat(preview.get("previewToken").asText()).isNotBlank();
        assertThat(preview.has("needsConfirmation")).isTrue();
        JsonNode items = preview.get("items");
        assertThat(items).hasSize(4);
        assertThat(items.at("/0/sourceShiftId").asLong()).isEqualTo(ok);
        assertThat(items.at("/0/status").asText()).isEqualTo("OK");
        assertThat(items.at("/0/start").asText()).isEqualTo("2026-12-14T18:00");
        assertThat(items.at("/0/end").asText()).isEqualTo("2026-12-14T22:00");
        assertThat(items.at("/0/minutes").asInt()).isEqualTo(240);
        assertThat(items.at("/0/placeName").asText()).isEqualTo("Lawson");
        assertThat(items.at("/0/conflictShiftId").isNull()).isTrue();
        assertThat(items.at("/1/sourceShiftId").asLong()).isEqualTo(exists);
        assertThat(items.at("/1/status").asText()).isEqualTo("EXISTS");
        assertThat(items.at("/2/sourceShiftId").asLong()).isEqualTo(overlap);
        assertThat(items.at("/2/status").asText()).isEqualTo("OVERLAP");
        assertThat(items.at("/2/conflictShiftId").asLong()).isEqualTo(conflict);
        assertThat(items.at("/3/sourceShiftId").asLong()).isEqualTo(inactive);
        assertThat(items.at("/3/status").asText()).isEqualTo("PLACE_INACTIVE");
        // PREVIEW wrote nothing
        assertThat(count("work_shifts", me)).isEqualTo(7);

        ResultActions notMonday = postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-15\",\"mode\":\"PREVIEW\"}");
        assertThat(status(notMonday)).isEqualTo(400);
        assertThat(tree(notMonday).at("/data/weekStart").asText()).isEqualTo("Hãy chọn thứ Hai đầu tuần.");
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"2026-12-14\",\"mode\":\"X\"}")))
                .isEqualTo(400);

        // a week with no date in [16/12/2023, 16/12/2027] is refused; one that meets it is previewed
        for (String monday : List.of("2023-12-04", "2027-12-20", "9999-12-27", "0001-01-01")) {
            for (String mode : List.of("PREVIEW", "APPLY")) {
                ResultActions far = postAs(me, BASE + "/shifts/copy-week", "{\"weekStart\":\"" + monday
                        + "\",\"mode\":\"" + mode + "\",\"sourceShiftIds\":[1],\"previewToken\":\"x\"}");
                assertThat(status(far)).as(monday + " " + mode + " " + body(far)).isEqualTo(400);
                assertThat(tree(far).at("/data/weekStart").asText()).isEqualTo(WorkRange.DATE_WINDOW);
            }
        }
        for (String monday : List.of("2023-12-11", "2027-12-13")) {
            ResultActions edge = postAs(me, BASE + "/shifts/copy-week",
                    "{\"weekStart\":\"" + monday + "\",\"mode\":\"PREVIEW\"}");
            assertThat(status(edge)).as(monday + " " + body(edge)).isEqualTo(200);
        }
    }

    @Test
    void applyingCopiesTheChosenShiftsAllOrNothing() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long a = shift(me, lawson, "2026-12-07T18:00", "2026-12-07T22:00", 0, true);
        long b = shift(me, lawson, "2026-12-12T09:00", "2026-12-12T13:00", 15, true);
        long blocked = shift(me, lawson, "2026-12-13T09:00", "2026-12-13T13:00", 0, true);
        shift(me, lawson, "2026-12-20T12:00", "2026-12-20T14:00");
        String token = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}")).at("/data/previewToken").asText();
        int shifts = count("work_shifts", me);

        // A copy that is not OK in the selection: nothing at all is written
        ResultActions mixed = postAs(me, BASE + "/shifts/copy-week", apply(token, a, blocked));
        assertThat(status(mixed)).isEqualTo(409);
        assertThat(tree(mixed).at("/data/code").asText()).isEqualTo("WMSG-08");
        assertThat(tree(mixed).get("message").asText()).isEqualTo("Lịch vừa thay đổi, hãy xem lại.");
        assertThat(count("work_shifts", me)).isEqualTo(shifts);

        ResultActions empty = postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"APPLY\",\"sourceShiftIds\":[],\"previewToken\":\"" + token + "\"}");
        assertThat(status(empty)).isEqualTo(400);
        assertThat(tree(empty).at("/data/sourceShiftIds").isMissingNode()).isFalse();

        ResultActions applied = postAs(me, BASE + "/shifts/copy-week", apply(token, a, b));
        assertThat(status(applied)).as(body(applied)).isEqualTo(200);
        JsonNode data = tree(applied).get("data");
        assertThat(data.get("created").asInt()).isEqualTo(2);
        assertThat(data.at("/shifts/0/copiedFromId").asLong()).isEqualTo(a);
        assertThat(data.at("/shifts/0/status").asText()).isEqualTo("PLANNED");
        assertThat(data.at("/shifts/0/start").asText()).isEqualTo("2026-12-14T18:00");
        assertThat(data.at("/shifts/1/copiedFromId").asLong()).isEqualTo(b);
        assertThat(data.at("/shifts/1/breakMinutes").asInt()).isEqualTo(15);
        assertThat(data.at("/shifts/1/start").asText()).isEqualTo("2026-12-19T09:00");
        assertThat(data.get("warnings").isArray()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND copied_from_id = ?",
                Integer.class, me, a)).isEqualTo(1);

        // The same token again: the schedule changed since (the copies are there now)
        ResultActions stale = postAs(me, BASE + "/shifts/copy-week", apply(token, a));
        assertThat(status(stale)).isEqualTo(409);
        assertThat(tree(stale).at("/data/code").asText()).isEqualTo("WMSG-08");
    }

    @Test
    void aShiftAddedAfterThePreviewMakesTheTokenStale() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson");
        long a = shift(me, lawson, "2026-12-07T18:00", "2026-12-07T22:00", 0, true);
        String token = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}")).at("/data/previewToken").asText();
        shift(me, lawson, "2026-12-17T08:00", "2026-12-17T09:00");
        ResultActions stale = postAs(me, BASE + "/shifts/copy-week", apply(token, a));
        assertThat(status(stale)).isEqualTo(409);
        assertThat(tree(stale).at("/data/code").asText()).isEqualTo("WMSG-08");
        assertThat(count("work_shifts", me)).isEqualTo(2);

        // A fresh preview gives a token that works
        String fresh = tree(postAs(me, BASE + "/shifts/copy-week",
                "{\"weekStart\":\"2026-12-14\",\"mode\":\"PREVIEW\"}")).at("/data/previewToken").asText();
        assertThat(fresh).isNotEqualTo(token);
        assertThat(status(postAs(me, BASE + "/shifts/copy-week", apply(fresh, a)))).isEqualTo(200);
    }

    private static String apply(String token, long... ids) {
        StringBuilder list = new StringBuilder();
        for (long id : ids) {
            if (!list.isEmpty()) {
                list.append(',');
            }
            list.append(id);
        }
        return "{\"weekStart\":\"2026-12-14\",\"mode\":\"APPLY\",\"sourceShiftIds\":[" + list
                + "],\"previewToken\":\"" + token + "\"}";
    }
}
