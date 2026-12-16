package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkAlertJob.Outcome;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WorkWarning;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The daily reminders of "Sổ làm thêm" (BR-W23, D-24, contract §8): LIMIT and PENDING each and together, told once
 * (again only at a higher severity), PENDING at most once a week, reminders off, accounts that are not active Members
 * or have no place in use skipped, no hours or money in the text, old marks deleted, {@code last_alert_on}, and the
 * bell's link {@code /work}. Today is Wednesday 2026-12-16 12:00 Japan time (WorkTestSupport).
 */
class WorkAlertJobFlowTest extends WorkTestSupport {

    /** Digits next to an hour, minute or money word, a clock time, or any money sign. */
    private static final Pattern HOURS_OR_MONEY = Pattern.compile(
            "\\d\\s*(giờ|phút|h\\b|yên|円|man|万)|\\d{1,2}:\\d{2}|¥|￥|yên|円|phút", Pattern.CASE_INSENSITIVE);

    @Autowired
    private WorkAlertJob job;

    @Autowired
    private WorkEvaluator evaluator;

    // ---------------------------------------------------------------- LIMIT

    /** A 9-hour shift on a vacation date (VACATION_DAY 8 h): one LIMIT reminder naming that date. */
    @Test
    void vacationDayOverTheLimitIsToldOnceWithItsDate() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        vacation(me, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 31));
        insertShift(me, placeId, at(2026, 12, 22, 9, 0), at(2026, 12, 22, 18, 0), "PLANNED");

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.LIMIT);

        List<String> sent = contents(me);
        assertThat(sent).containsExactly("Sổ làm thêm: lịch dự kiến 22/12 vượt giới hạn giờ làm, hãy xem lại.");
        assertThat(jdbc.queryForObject("SELECT type FROM notifications WHERE user_id = ?", String.class, me))
                .isEqualTo("WORK_ALERT");
        assertThat(jdbc.queryForObject("SELECT ref_type FROM notifications WHERE user_id = ?", String.class, me))
                .isEqualTo("WORK");
        assertThat(jdbc.queryForObject("SELECT ref_id FROM notifications WHERE user_id = ?", Long.class, me)).isNull();
        // the week of the window's last date (Tuesday 22/12 → Monday 21/12), at its severity
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 21))).isEqualTo("LIMIT_EXCEEDED");
        assertThat(lastAlertOn(me)).isEqualTo(TODAY);
    }

    /** 30 hours in five term dates: TERM_WEEK; told once, not again the next days while nothing changes. */
    @Test
    void termWeekOverTheLimitIsNotToldTwice() throws Exception {
        long me = member();
        long placeId = place(me, "Family Mart");
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 21), 5);

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.LIMIT);
        String text = contents(me).get(0);
        assertThat(text).startsWith("Sổ làm thêm: lịch dự kiến ")
                .endsWith(" vượt giới hạn giờ làm, hãy xem lại.").doesNotContain("khoảng khác");
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 21))).isEqualTo("LIMIT_EXCEEDED");

        // the same day again: already told today
        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.SKIPPED);
        // the next day: same week, same severity → nothing new
        setJapanTime(TODAY.plusDays(1), LocalTime.of(9, 0));
        assertThat(job.runForMember(me, TODAY.plusDays(1))).isEqualTo(Outcome.NOTHING);
        assertThat(contents(me)).hasSize(1);
        assertThat(lastAlertOn(me)).isEqualTo(TODAY);
    }

    /** A week told at a lower severity than now (a mark LIMIT_REACHED) is told again. */
    @Test
    void aHigherSeverityThanTheMarkIsToldAgain() throws Exception {
        long me = member();
        long placeId = place(me, "Family Mart");
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 21), 5);
        jdbc.update("""
                INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at)
                VALUES (?, 'LIMIT', ?, 'LIMIT_REACHED', ?)""", me, LocalDate.of(2026, 12, 21),
                Timestamp.from(clock.instant()));

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.LIMIT);
        assertThat(contents(me)).hasSize(1);
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 21))).isEqualTo("LIMIT_EXCEEDED");

        // the same severity stored: nothing the next day
        setJapanTime(TODAY.plusDays(1), LocalTime.of(9, 0));
        assertThat(job.runForMember(me, TODAY.plusDays(1))).isEqualTo(Outcome.NOTHING);
    }

    /** Two separate stretches over the limit: the first named, the other counted. */
    @Test
    void twoWindowsAreOneNotification() throws Exception {
        long me = member();
        long placeId = place(me, "Family Mart");
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 17), 5);   // Thu 17 – Mon 21
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 25), 5);   // Fri 25 – Tue 29

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.LIMIT);
        List<String> sent = contents(me);
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0)).matches("Sổ làm thêm: lịch dự kiến \\S+ và 1 khoảng khác vượt giới hạn giờ làm, "
                + "hãy xem lại\\.");
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 21))).isEqualTo("LIMIT_EXCEEDED");
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 28))).isEqualTo("LIMIT_EXCEEDED");
    }

    /** A LABOR_WEEK reminder (INFO) and a limit reached but not passed are never a LIMIT reminder. */
    @Test
    void onlyTermWeekAndVacationDayLimitsAreTold() throws Exception {
        // six 8-hour vacation dates: VACATION_DAY reached (not passed) each date, LABOR_WEEK (INFO) over 40 h
        long me = member();
        long placeId = place(me, "Family Mart");
        vacation(me, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 31));
        for (int i = 0; i < 6; i++) {
            LocalDate day = LocalDate.of(2026, 12, 21).plusDays(i);
            insertShift(me, placeId, day.atTime(9, 0), day.atTime(17, 0), "PLANNED");
        }
        WorkEvaluator.State state = evaluator.load(me, TODAY, TODAY.plusDays(13), clock.instant());
        List<WorkWarning> warnings = evaluator.evaluate(state.context(),
                List.of(new WorkEvaluator.DateRange(TODAY, TODAY.plusDays(13)))).warnings();
        assertThat(warnings).anyMatch(w -> w.ruleCode().equals("LABOR_WEEK") && w.severity() == Severity.INFO);
        assertThat(warnings).anyMatch(w -> w.ruleCode().equals("VACATION_DAY")
                && w.severity() == Severity.LIMIT_REACHED);
        assertThat(warnings).noneMatch(w -> w.severity() == Severity.LIMIT_EXCEEDED);

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.NOTHING);
        assertThat(contents(me)).isEmpty();
        assertThat(count("work_alert_marks", me)).isZero();
    }

    /** A schedule under every limit tells nothing and leaves no row. */
    @Test
    void aScheduleUnderTheLimitTellsNothing() throws Exception {
        long me = member();
        long placeId = place(me, "Family Mart");
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 21), 4);   // 24 hours

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.NOTHING);
        assertThat(contents(me)).isEmpty();
        assertThat(count("work_alert_marks", me)).isZero();
        assertThat(count("work_member_settings", me)).isZero();
    }

    // ---------------------------------------------------------------- PENDING

    @Test
    void shiftsWaitingForConfirmationAreToldOnceAWeek() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        insertShift(me, placeId, at(2026, 12, 14, 10, 0), at(2026, 12, 14, 14, 0), "PLANNED");   // ended 46 h ago
        insertShift(me, placeId, at(2026, 12, 16, 6, 0), at(2026, 12, 16, 9, 0), "PLANNED");    // ended 3 h ago

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.PENDING);
        assertThat(contents(me)).containsExactly(
                "Sổ làm thêm: bạn có 2 ca đã qua chưa xác nhận giờ làm thực tế.");
        assertThat(mark(me, "PENDING", TODAY)).isNotNull();

        // six days later: still within the week
        setJapanTime(TODAY.plusDays(6), LocalTime.of(9, 0));
        assertThat(job.runForMember(me, TODAY.plusDays(6))).isEqualTo(Outcome.NOTHING);
        // seven days later: told again
        setJapanTime(TODAY.plusDays(7), LocalTime.of(9, 0));
        assertThat(job.runForMember(me, TODAY.plusDays(7))).isEqualTo(Outcome.PENDING);
        assertThat(contents(me)).hasSize(2);
        assertThat(lastAlertOn(me)).isEqualTo(TODAY.plusDays(7));
    }

    /** The first shift waiting ended less than 24 hours ago: not yet. */
    @Test
    void pendingShiftsEndedUnder24HoursAgoWait() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        insertShift(me, placeId, at(2026, 12, 15, 14, 0), at(2026, 12, 15, 18, 0), "PLANNED");   // 18 h ago
        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.NOTHING);

        setJapanTime(TODAY.plusDays(1), LocalTime.of(9, 0));   // 39 h after its end
        assertThat(job.runForMember(me, TODAY.plusDays(1))).isEqualTo(Outcome.PENDING);
        assertThat(contents(me)).containsExactly(
                "Sổ làm thêm: bạn có 1 ca đã qua chưa xác nhận giờ làm thực tế.");
    }

    /** Both in one notification: the LIMIT sentence, then the PENDING one without its "Sổ làm thêm: ". */
    @Test
    void limitAndPendingTogether() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        vacation(me, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 31));
        insertShift(me, placeId, at(2026, 12, 22, 9, 0), at(2026, 12, 22, 18, 0), "PLANNED");
        insertShift(me, placeId, at(2026, 12, 14, 10, 0), at(2026, 12, 14, 14, 0), "PLANNED");

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.BOTH);
        assertThat(contents(me)).containsExactly("Sổ làm thêm: lịch dự kiến 22/12 vượt giới hạn giờ làm, hãy xem lại."
                + " Bạn có 1 ca đã qua chưa xác nhận giờ làm thực tế.");
        assertThat(mark(me, "LIMIT", LocalDate.of(2026, 12, 21))).isEqualTo("LIMIT_EXCEEDED");
        assertThat(mark(me, "PENDING", TODAY)).isNotNull();
    }

    /** No text of a reminder holds hours, minutes or money, nor a phrase of BR-W15. */
    @Test
    void remindersHoldNoHoursMinutesOrMoney() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        vacation(me, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 31));
        insertShift(me, placeId, at(2026, 12, 22, 9, 0), at(2026, 12, 22, 18, 0), "PLANNED");
        sixHourShifts(me, placeId, LocalDate.of(2026, 12, 16), 5);
        insertShift(me, placeId, at(2026, 12, 14, 10, 0), at(2026, 12, 14, 14, 0), "PLANNED");
        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.BOTH);

        for (String text : contents(me)) {
            assertThat(HOURS_OR_MONEY.matcher(text).find()).as(text).isFalse();
            String lower = text.toLowerCase(Locale.ROOT);
            for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
                assertThat(lower).doesNotContain(phrase);
            }
            assertThat(lower).doesNotContain("miễn thuế").doesNotContain("thực nhận").doesNotContain("Lawson");
        }
        // the text of every kind built by hand too
        for (String text : List.of(
                WorkAlertJob.content(List.of(), 3),
                "Sổ làm thêm: lịch dự kiến 22/12 vượt giới hạn giờ làm, hãy xem lại.")) {
            assertThat(HOURS_OR_MONEY.matcher(text).find()).as(text).isFalse();
        }
    }

    // ---------------------------------------------------------------- who is checked

    @Test
    void remindersOffMeansNothing() throws Exception {
        long me = member();
        long placeId = place(me, "Lawson Ueno");
        insertShift(me, placeId, at(2026, 12, 14, 10, 0), at(2026, 12, 14, 14, 0), "PLANNED");
        assertThat(status(putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":false}"))).isEqualTo(200);

        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.SKIPPED);
        job.runFor(TODAY);
        assertThat(contents(me)).isEmpty();
        assertThat(count("work_alert_marks", me)).isZero();

        // on again: told at the next run
        assertThat(status(putAs(me, "/api/me/work/settings", "{\"alertsEnabled\":true}"))).isEqualTo(200);
        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.PENDING);
    }

    @Test
    void lockedDeletedStaffAndPlacelessAccountsAreSkipped() throws Exception {
        long locked = memberWithPendingShift();
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", locked);
        long deleted = memberWithPendingShift();
        jdbc.update("UPDATE users SET status = 'DELETED' WHERE id = ?", deleted);
        long staff = memberWithPendingShift();
        jdbc.update("UPDATE users SET role = 'MODERATOR' WHERE id = ?", staff);
        long archived = memberWithPendingShift();
        jdbc.update("UPDATE work_places SET archived_at = ? WHERE user_id = ?", Timestamp.from(clock.instant()),
                archived);
        long noPlace = member();
        long told = memberWithPendingShift();

        for (long id : List.of(locked, deleted, staff, archived, noPlace)) {
            assertThat(job.runForMember(id, TODAY)).as("user %d", id).isEqualTo(Outcome.SKIPPED);
        }
        WorkAlertJob.Result result = job.runFor(TODAY);
        assertThat(result.notified()).isGreaterThanOrEqualTo(1);
        for (long id : List.of(locked, deleted, staff, archived, noPlace)) {
            assertThat(contents(id)).as("user %d", id).isEmpty();
        }
        assertThat(contents(told)).hasSize(1);

        // runFor again the same day: everyone told today is left out
        job.runFor(TODAY);
        assertThat(contents(told)).hasSize(1);
    }

    // ---------------------------------------------------------------- clean-up and the bell

    @Test
    void marksOlderThan60DaysAreDeleted() throws Exception {
        long me = member();
        place(me, "Lawson Ueno");
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at)
                VALUES (?, 'LIMIT', ?, 'LIMIT_EXCEEDED', ?), (?, 'LIMIT', ?, 'LIMIT_EXCEEDED', ?),
                       (?, 'PENDING', ?, 'INFO', ?)""",
                me, TODAY.minusDays(61), now, me, TODAY.minusDays(60), now, me, TODAY.minusDays(90), now);

        WorkAlertJob.Result result = job.runFor(TODAY);

        assertThat(result.marksDeleted()).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForList("SELECT period_start FROM work_alert_marks WHERE user_id = ?", LocalDate.class,
                me)).containsExactly(TODAY.minusDays(60));
    }

    @Test
    void theBellOpensTheWorkPage() throws Exception {
        long me = memberWithPendingShift();
        assertThat(job.runForMember(me, TODAY)).isEqualTo(Outcome.PENDING);

        ResultActions result = getAs(me, "/api/me/notifications");
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        JsonNode item = tree(result).at("/data/items/0");
        assertThat(item.path("type").asText()).isEqualTo("WORK_ALERT");
        assertThat(item.path("link").asText()).isEqualTo("/work");
        assertThat(item.path("content").asText()).startsWith("Sổ làm thêm: ");
    }

    // ---------------------------------------------------------------- helpers

    private long memberWithPendingShift() throws Exception {
        long id = member();
        long placeId = place(id, "Lawson Ueno");
        insertShift(id, placeId, at(2026, 12, 14, 10, 0), at(2026, 12, 14, 14, 0), "PLANNED");
        return id;
    }

    /** {@code days} PLANNED shifts of 6 hours (10:00–16:00, no break) on consecutive dates from {@code first}. */
    private void sixHourShifts(long userId, long placeId, LocalDate first, int days) {
        for (int i = 0; i < days; i++) {
            LocalDate day = first.plusDays(i);
            insertShift(userId, placeId, day.atTime(10, 0), day.atTime(16, 0), "PLANNED");
        }
    }

    private void vacation(long userId, LocalDate from, LocalDate to) {
        jdbc.update("INSERT INTO work_vacations (user_id, name, start_date, end_date) VALUES (?, 'Nghỉ đông', ?, ?)",
                userId, from, to);
    }

    private static LocalDateTime at(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute);
    }

    private List<String> contents(long userId) {
        return jdbc.queryForList("SELECT content FROM notifications WHERE user_id = ? AND type = 'WORK_ALERT' "
                + "ORDER BY id", String.class, userId);
    }

    private String mark(long userId, String kind, LocalDate periodStart) {
        return jdbc.query("SELECT severity FROM work_alert_marks WHERE user_id = ? AND kind = ? AND period_start = ?",
                (rs, i) -> rs.getString(1), userId, kind, periodStart).stream().findFirst().orElse(null);
    }

    private LocalDate lastAlertOn(long userId) {
        return jdbc.query("SELECT last_alert_on FROM work_member_settings WHERE user_id = ?",
                (rs, i) -> rs.getObject(1, LocalDate.class), userId).stream().findFirst().orElse(null);
    }
}
