package com.sep490.vsa.feature.work;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * Plain SQL of the daily reminders (BR-W23, contract §8): who is checked, what was already told
 * ({@code work_alert_marks}, V33) and the pending shifts. Every statement about one member is scoped by
 * {@code user_id}; {@link #candidates} and {@link #deleteMarksBefore} are the job's reads and clean-up across members.
 */
@Repository
class WorkAlertRepository {

    static final String LIMIT = "LIMIT";
    static final String PENDING = "PENDING";

    /** The shifts waiting for confirmation: how many, and when the first of them ended. */
    record PendingStats(int count, Instant oldestEnd) {
    }

    private final JdbcTemplate jdbc;

    WorkAlertRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Members to check on {@code today}: role USER, ACTIVE, with at least one place not archived, reminders on (no
     * settings row = on) and not told anything yet today. Id order.
     */
    List<Long> candidates(LocalDate today) {
        return jdbc.query("""
                SELECT u.id FROM users u
                LEFT JOIN work_member_settings s ON s.user_id = u.id
                WHERE u.role = 'USER' AND u.status = 'ACTIVE'
                  AND (s.user_id IS NULL OR (s.alerts_enabled = TRUE
                       AND (s.last_alert_on IS NULL OR s.last_alert_on <> ?)))
                  AND EXISTS (SELECT 1 FROM work_places p WHERE p.user_id = u.id AND p.archived_at IS NULL)
                ORDER BY u.id""", (rs, i) -> rs.getLong(1), today);
    }

    /** The users row locked FOR UPDATE: true when it is an active Member (role and status read under the lock). */
    boolean lockMember(long userId) {
        return jdbc.query("SELECT role, status FROM users WHERE id = ? FOR UPDATE",
                        (rs, i) -> "USER".equals(rs.getString(1)) && "ACTIVE".equals(rs.getString(2)), userId)
                .stream().findFirst().orElse(false);
    }

    boolean hasActivePlace(long userId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_places WHERE user_id = ? AND archived_at IS NULL""", Integer.class, userId);
        return n != null && n > 0;
    }

    /** The LIMIT marks of these weeks (Mondays) → their stored severity. */
    Map<LocalDate, String> limitMarks(long userId, Collection<LocalDate> mondays) {
        Map<LocalDate, String> marks = new HashMap<>();
        if (mondays.isEmpty()) {
            return marks;
        }
        String places = String.join(",", mondays.stream().map(d -> "?").toList());
        Object[] args = new Object[mondays.size() + 2];
        args[0] = userId;
        args[1] = LIMIT;
        int i = 2;
        for (LocalDate monday : mondays) {
            args[i++] = monday;
        }
        jdbc.query("SELECT period_start, severity FROM work_alert_marks WHERE user_id = ? AND kind = ?"
                + " AND period_start IN (" + places + ")", rs -> {
                    marks.put(rs.getObject("period_start", LocalDate.class), rs.getString("severity"));
                }, args);
        return marks;
    }

    /** True when a PENDING reminder was sent on a date after {@code after} (at most one a week). */
    boolean pendingToldAfter(long userId, LocalDate after) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_alert_marks WHERE user_id = ? AND kind = ? AND period_start > ?""",
                Integer.class, userId, PENDING, after);
        return n != null && n > 0;
    }

    /** PLANNED shifts whose planned end is at or before {@code now} ("Chờ xác nhận"). */
    PendingStats pending(long userId, Instant now) {
        return jdbc.queryForObject("""
                SELECT COUNT(*), MIN(planned_end_at) FROM work_shifts
                WHERE user_id = ? AND status = 'PLANNED' AND planned_end_at <= ?""",
                (rs, i) -> {
                    Timestamp oldest = rs.getTimestamp(2);
                    return new PendingStats(rs.getInt(1), oldest == null ? null : oldest.toInstant());
                }, userId, Timestamp.from(now));
    }

    void saveMark(long userId, String kind, LocalDate periodStart, String severity, Instant notifiedAt) {
        Timestamp at = Timestamp.from(notifiedAt);
        jdbc.update("""
                INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE severity = ?, notified_at = ?""",
                userId, kind, periodStart, severity, at, severity, at);
    }

    /** Marks of every member whose period started before {@code day}; how many. */
    int deleteMarksBefore(LocalDate day) {
        return jdbc.update("DELETE FROM work_alert_marks WHERE period_start < ?", day);
    }
}
