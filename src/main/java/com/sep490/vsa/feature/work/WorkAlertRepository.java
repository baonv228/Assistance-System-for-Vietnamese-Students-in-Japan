package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Plain SQL of the daily reminders (BR-W23, contract §8): who is checked, what was already told (the list
 * {@code work_books.alert_marks}, V48; the table {@code work_alert_marks} before) and the pending shifts. Every
 * statement about one member is scoped by {@code user_id}; {@link #candidates} and {@link #deleteMarksBefore} are the
 * job's reads and clean-up across members. A member's marks are written only by the job, with their row locked.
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
                LEFT JOIN work_books s ON s.user_id = u.id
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

    /** One thing a member was told: the week (LIMIT, its Monday) or the day (PENDING) it was about. */
    private record Mark(String kind, LocalDate periodStart, String severity, String notifiedAt) {
    }

    /** The LIMIT marks of these weeks (Mondays) → their stored severity. */
    Map<LocalDate, String> limitMarks(long userId, Collection<LocalDate> mondays) {
        Map<LocalDate, String> marks = new HashMap<>();
        for (Mark mark : marks(userId, false)) {
            if (LIMIT.equals(mark.kind()) && mondays.contains(mark.periodStart())) {
                marks.put(mark.periodStart(), mark.severity());
            }
        }
        return marks;
    }

    /** True when a PENDING reminder was sent on a date after {@code after} (at most one a week). */
    boolean pendingToldAfter(long userId, LocalDate after) {
        return marks(userId, false).stream()
                .anyMatch(mark -> PENDING.equals(mark.kind()) && mark.periodStart().isAfter(after));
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

    /** Adds the mark, or writes over the one of the same kind and period; the row is made with the defaults if missing. */
    void saveMark(long userId, String kind, LocalDate periodStart, String severity, Instant notifiedAt) {
        List<Mark> marks = marks(userId, true);
        marks.removeIf(mark -> mark.kind().equals(kind) && mark.periodStart().equals(periodStart));
        marks.add(new Mark(kind, periodStart, severity, notifiedAt.truncatedTo(ChronoUnit.SECONDS).toString()));
        String json = json(marks);
        jdbc.update("""
                INSERT INTO work_books (user_id, alert_marks) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE alert_marks = ?""", userId, json, json);
    }

    /** Marks of every member whose period started before {@code day}; how many. */
    int deleteMarksBefore(LocalDate day) {
        List<Long> members = jdbc.queryForList("""
                SELECT b.user_id FROM work_books b
                WHERE b.alert_marks IS NOT NULL AND EXISTS (
                    SELECT 1 FROM JSON_TABLE(b.alert_marks, '$[*]' COLUMNS (
                        period_start DATE PATH '$.periodStart')) mark
                    WHERE mark.period_start < ?)
                ORDER BY b.user_id""", Long.class, day);
        int deleted = 0;
        for (long userId : members) {
            List<Mark> marks = marks(userId, true);
            int before = marks.size();
            marks.removeIf(mark -> mark.periodStart().isBefore(day));
            deleted += before - marks.size();
            jdbc.update("UPDATE work_books SET alert_marks = ? WHERE user_id = ?", json(marks), userId);
        }
        return deleted;
    }

    private List<Mark> marks(long userId, boolean lock) {
        List<Mark> marks = new ArrayList<>();
        for (String json : jdbc.queryForList("SELECT alert_marks FROM work_books WHERE user_id = ?"
                + (lock ? " FOR UPDATE" : ""), String.class, userId)) {
            for (JsonNode item : WorkBookRepository.items(json)) {
                marks.add(new Mark(item.get("kind").textValue(), LocalDate.parse(item.get("periodStart").textValue()),
                        item.get("severity").textValue(), item.get("notifiedAt").textValue()));
            }
        }
        return marks;
    }

    private static String json(List<Mark> marks) {
        ArrayNode items = WorkBookRepository.newItems();
        marks.stream().sorted(Comparator.comparing(Mark::periodStart).thenComparing(Mark::kind))
                .forEach(mark -> items.addObject().put("kind", mark.kind())
                        .put("periodStart", mark.periodStart().toString()).put("severity", mark.severity())
                        .put("notifiedAt", mark.notifiedAt()));
        return WorkBookRepository.stored(items);
    }
}
