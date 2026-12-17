package com.sep490.vsa.feature.work;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The shifts a personal calendar shows (contract §8, D-25): what an event needs and nothing more (no note, no wage, no
 * warning). Its own query because the event's SEQUENCE comes from {@code updated_at}, which WorkShiftRepository does
 * not read. Scoped by {@code user_id} like every statement of the module.
 */
@Repository
class WorkCalendarRepository {

    static final String PLANNED = "PLANNED";
    static final String COMPLETED = "COMPLETED";

    /** One non-cancelled shift as the calendar shows it; times are the counted ones (actual when COMPLETED). */
    record CalendarShift(long id, String placeName, String status, Instant start, Instant end, int breakMinutes,
                         Instant plannedEnd, Instant updatedAt) {

        boolean completed() {
            return COMPLETED.equals(status);
        }

        /** PLANNED whose planned end has passed: "Chờ xác nhận". */
        boolean pending(Instant now) {
            return PLANNED.equals(status) && !plannedEnd.isAfter(now);
        }
    }

    private static final RowMapper<CalendarShift> ROW = (rs, i) -> {
        boolean completed = COMPLETED.equals(rs.getString("status"));
        return new CalendarShift(rs.getLong("id"), rs.getString("place_name"), rs.getString("status"),
                rs.getTimestamp(completed ? "actual_start_at" : "planned_start_at").toInstant(),
                rs.getTimestamp(completed ? "actual_end_at" : "planned_end_at").toInstant(),
                completed ? rs.getInt("actual_break_minutes") : rs.getInt("planned_break_minutes"),
                rs.getTimestamp("planned_end_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    };

    private final JdbcTemplate jdbc;

    WorkCalendarRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The member's non-cancelled shifts whose counted time overlaps [from, to), start order (a shift lasts at most 24
     * hours, so {@code start_at >= from − 24 h} keeps the read on a short stretch of the index).
     */
    List<CalendarShift> shifts(long userId, Instant from, Instant to) {
        return jdbc.query("""
                SELECT s.id, p.name AS place_name, s.status, s.planned_start_at, s.planned_end_at,
                       s.planned_break_minutes, s.actual_start_at, s.actual_end_at, s.actual_break_minutes,
                       s.updated_at
                FROM work_shifts s
                JOIN work_places p ON p.id = s.work_place_id AND p.user_id = s.user_id
                WHERE s.user_id = ? AND s.status <> 'CANCELLED'
                  AND s.start_at >= ? AND s.start_at < ? AND s.end_at > ?
                ORDER BY s.start_at, s.id""",
                ROW, userId, Timestamp.from(from.minus(Duration.ofHours(24))), Timestamp.from(to),
                Timestamp.from(from));
    }
}
