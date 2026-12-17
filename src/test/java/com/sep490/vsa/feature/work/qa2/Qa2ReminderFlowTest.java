package com.sep490.vsa.feature.work.qa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Daily reminders (BR-W23, D-24, contract §8): the job is called directly (runFor / runForMember, found by name so
 * this class compiles before the job exists). One notification WORK_ALERT → /work, never hours, minutes or yen; a
 * window or a pending batch is told once; reminders can be turned off; only active Members with a place.
 */
class Qa2ReminderFlowTest extends Qa2Support {

    private static final String JOB = "com.sep490.vsa.feature.work.WorkAlertJob";
    private static final Pattern NUMBERS_WITH_UNITS = Pattern.compile("\\d+\\s*(giờ|phút|yên|h\\b)");
    private static final String LIMIT_TEXT = "Sổ làm thêm: lịch dự kiến 17–23/12 vượt giới hạn giờ làm, hãy xem lại.";
    private static final String PENDING_ONE = "Sổ làm thêm: bạn có 1 ca đã qua chưa xác nhận giờ làm thực tế.";

    @Autowired
    private ApplicationContext context;

    private Object job() {
        try {
            return context.getBean(Class.forName(JOB));
        } catch (ClassNotFoundException e) {
            return fail("WorkAlertJob is not implemented (" + JOB + " missing)");
        }
    }

    private void invoke(String name, Object... args) throws Exception {
        Object job = job();
        for (Method m : job.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                try {
                    m.invoke(job, args);
                } catch (InvocationTargetException e) {
                    throw (e.getCause() instanceof Exception ex) ? ex : e;
                }
                return;
            }
        }
        fail("WorkAlertJob has no " + name + " with " + args.length + " parameters");
    }

    /** The scheduled run of a day, at 09:00 Japan time as the cron. */
    private void runFor(LocalDate day) throws Exception {
        setJapanTime(day, LocalTime.of(9, 0));
        invoke("runFor", day);
    }

    private void runForMember(long user, LocalDate day) throws Exception {
        setJapanTime(day, LocalTime.of(9, 0));
        invoke("runForMember", user, day);
    }

    private List<Map<String, Object>> alerts(long user) {
        return jdbc.queryForList("SELECT type, content, ref_type, ref_id FROM notifications WHERE user_id = ? ORDER BY id",
                user);
    }

    private List<Map<String, Object>> marks(long user) {
        return jdbc.queryForList("SELECT kind, period_start, severity FROM work_alert_marks WHERE user_id = ?"
                + " ORDER BY kind, period_start", user);
    }

    /** Dec 17–22 09:00–13:00 and Dec 23 09:00–14:00: the window 17–23/12 holds 1,740 minutes, over 1,680. */
    private void limitWeek(long user, long place) throws Exception {
        for (int day = 17; day <= 22; day++) {
            planned(user, place, LocalDateTime.of(2026, 12, day, 9, 0), LocalDateTime.of(2026, 12, day, 13, 0), 0);
        }
        planned(user, place, LocalDateTime.of(2026, 12, 23, 9, 0), LocalDateTime.of(2026, 12, 23, 14, 0), 0);
    }

    private static void assertQuiet(String content) {
        assertThat(NUMBERS_WITH_UNITS.matcher(content).find()).as("no hours, minutes or money: " + content).isFalse();
        assertThat(content).doesNotContain("1.740").doesNotContain("1740").doesNotContain("1.680");
        assertNoBannedText(new com.fasterxml.jackson.databind.node.TextNode(content));
    }

    @Test
    void aWindowOverTheLimitIsToldOnceWithALinkToTheBook() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, 1000, null, null);
        limitWeek(me, p);
        runForMember(me, TODAY);

        List<Map<String, Object>> alerts = alerts(me);
        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).get("type")).isEqualTo("WORK_ALERT");
        assertThat(alerts.get(0).get("ref_type")).isEqualTo("WORK");
        String content = (String) alerts.get(0).get("content");
        assertThat(content).isEqualTo(LIMIT_TEXT);
        assertQuiet(content);
        List<Map<String, Object>> marks = marks(me);
        assertThat(marks).hasSize(1);
        assertThat(marks.get(0).get("kind")).isEqualTo("LIMIT");
        assertThat(marks.get(0).get("period_start").toString()).isEqualTo("2026-12-21");
        assertThat(marks.get(0).get("severity")).isEqualTo("LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT last_alert_on FROM work_member_settings WHERE user_id = ?",
                LocalDate.class, me)).isEqualTo(TODAY);

        JsonNode items = ok(getAs(me, "/api/me/notifications"), 200).path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("type").asText()).isEqualTo("WORK_ALERT");
        assertThat(items.get(0).path("link").asText()).isEqualTo("/work");

        // the same day again, the next day: nothing new
        runForMember(me, TODAY);
        runFor(TODAY);
        runFor(TODAY.plusDays(1));
        assertThat(alerts(me)).hasSize(1);
    }

    @Test
    void shiftsWaitingForConfirmationAreToldAtMostOnceAWeek() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 0);
        runFor(TODAY);
        assertThat(alerts(me)).hasSize(1);
        String content = (String) alerts(me).get(0).get("content");
        assertThat(content).isEqualTo(PENDING_ONE);
        assertQuiet(content);
        assertThat(marks(me)).anyMatch(m -> "PENDING".equals(m.get("kind")));

        runFor(TODAY.plusDays(1));
        assertThat(alerts(me)).as("not again the next day").hasSize(1);
        runFor(TODAY.plusDays(7));
        assertThat(alerts(me)).as("again a week later").hasSize(2);
        assertThat((String) alerts(me).get(1).get("content")).startsWith("Sổ làm thêm: bạn có ")
                .endsWith(" ca đã qua chưa xác nhận giờ làm thực tế.");
    }

    @Test
    void aShiftThatEndedLessThanADayAgoWaits() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        planned(me, p, LocalDateTime.of(2026, 12, 15, 10, 0), LocalDateTime.of(2026, 12, 15, 14, 0), 0);
        runFor(TODAY);   // 09:00 on 16/12: ended 19 hours ago
        assertThat(alerts(me)).isEmpty();
        assertThat(marks(me)).isEmpty();
    }

    @Test
    void bothNewsGoInOneNotification() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 0);
        limitWeek(me, p);
        runFor(TODAY);
        List<Map<String, Object>> alerts = alerts(me);
        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).get("content")).isEqualTo(LIMIT_TEXT + " "
                + "B" + PENDING_ONE.substring("Sổ làm thêm: b".length()));
        assertThat(marks(me)).hasSize(2);
    }

    @Test
    void remindersTurnedOffSendNothing() throws Exception {
        long me = member();
        long p = place(me, "Lawson", null, null, null, null);
        limitWeek(me, p);
        planned(me, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 0);
        JsonNode off = ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"), 200);
        assertThat(off.path("alertsEnabled").asBoolean(true)).isFalse();
        runFor(TODAY);
        assertThat(alerts(me)).isEmpty();
        assertThat(ok(getAs(me, BASE + "/settings"), 200).path("alertsEnabled").asBoolean(true)).isFalse();

        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":true}"), 200);
        runFor(TODAY);
        assertThat(alerts(me)).hasSize(1);
    }

    @Test
    void onlyActiveMembersWithAPlaceInUseAreReminded() throws Exception {
        long locked = member();
        long staff = member();
        long archivedOnly = member();
        for (long who : new long[]{locked, staff, archivedOnly}) {
            long p = place(who, "Lawson", null, null, null, null);
            limitWeek(who, p);
            planned(who, p, LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 14, 14, 0), 0);
            if (who == archivedOnly) {
                archive(who, p);
            }
        }
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", locked);
        jdbc.update("UPDATE users SET role = 'MODERATOR' WHERE id = ?", staff);
        runFor(TODAY);
        runForMember(locked, TODAY.plusDays(1));
        runForMember(staff, TODAY.plusDays(1));
        for (long who : new long[]{locked, staff, archivedOnly}) {
            assertThat(alerts(who)).as("user " + who).isEmpty();
        }
    }

    @Test
    void marksOlderThanSixtyDaysAreForgotten() throws Exception {
        long me = member();
        place(me, "Lawson", null, null, null, null);
        LocalDate old = TODAY.minusDays(90);
        LocalDate recent = TODAY.minusDays(30);
        jdbc.update("INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at) VALUES"
                + " (?, 'LIMIT', ?, 'LIMIT_EXCEEDED', ?), (?, 'LIMIT', ?, 'LIMIT_EXCEEDED', ?)",
                me, old, old.atTime(9, 0), me, recent, recent.atTime(9, 0));
        runFor(TODAY);
        List<Map<String, Object>> marks = marks(me);
        assertThat(marks).hasSize(1);
        assertThat(marks.get(0).get("period_start").toString()).isEqualTo(recent.toString());
    }
}
