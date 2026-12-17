package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.income.IncomeShift;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL of the shifts ({@code work_shifts}). Every statement is scoped by {@code user_id}. Ranges and overlaps use
 * the generated "counted" times {@code start_at} / {@code end_at} (actual when COMPLETED, planned otherwise); a shift
 * lasts at most 24 hours, so {@code start_at >= from − 24 h} keeps overlap reads on a short stretch of the index.
 */
@Repository
class WorkShiftRepository {

    static final String PLANNED = "PLANNED";
    static final String COMPLETED = "COMPLETED";
    static final String CANCELLED = "CANCELLED";

    /**
     * One shift with what the page shows of its place. Times are instants (UTC in the database). Phase 2 (V33) added
     * the night breaks (break minutes inside 22:00–5:00 as the member said them, null = not said), {@code templateId}
     * (the "Ca mẫu định kỳ" it was made from, kept after the template is deleted) and {@code updatedAt} (last change).
     */
    record ShiftRow(long id, long placeId, String placeName, int colorIndex, String placeCategory, String status,
                    Instant plannedStart, Instant plannedEnd, int plannedBreak, Instant actualStart,
                    Instant actualEnd, Integer actualBreak, String note, Long copiedFromId,
                    Integer plannedNightBreak, Integer actualNightBreak, Long templateId, Instant updatedAt) {

        boolean completed() {
            return COMPLETED.equals(status);
        }

        boolean planned() {
            return PLANNED.equals(status);
        }

        boolean cancelled() {
            return CANCELLED.equals(status);
        }

        Instant countedStart() {
            return completed() ? actualStart : plannedStart;
        }

        Instant countedEnd() {
            return completed() ? actualEnd : plannedEnd;
        }

        int countedBreak() {
            return completed() ? actualBreak : plannedBreak;
        }

        /** The night break of the counted times (actual when COMPLETED, planned otherwise); null = not said. */
        Integer countedNightBreak() {
            return completed() ? actualNightBreak : plannedNightBreak;
        }

        LocalDateTime start() {
            return WorkTime.japan(countedStart());
        }

        LocalDateTime end() {
            return WorkTime.japan(countedEnd());
        }

        /** PLANNED whose planned end has passed: "Chờ xác nhận" (never stored, read with the clock). */
        boolean pending(Instant now) {
            return planned() && !plannedEnd.isAfter(now);
        }

        /** PLANNED | PENDING_CONFIRMATION | COMPLETED | CANCELLED. */
        String state(Instant now) {
            return pending(now) ? "PENDING_CONFIRMATION" : status;
        }

        boolean prohibited() {
            return WorkCategory.stored(placeCategory).prohibited();
        }

        /** The shift as the rules see it; empty when CANCELLED. */
        Optional<ShiftSpan> span(Instant now) {
            if (cancelled()) {
                return Optional.empty();
            }
            ShiftSpan.Kind kind = completed() ? ShiftSpan.Kind.ACTUAL
                    : pending(now) ? ShiftSpan.Kind.PENDING : ShiftSpan.Kind.PLANNED;
            return Optional.of(new ShiftSpan(id, placeId, start(), end(), countedBreak(), kind));
        }

        /** The shift as the income estimate sees it (BR-W10, BR-W19); empty when CANCELLED. */
        Optional<IncomeShift> income(Instant now) {
            return span(now).map(span -> income(span.kind()));
        }

        /**
         * The counted times as an {@link IncomeShift} of the given kind (also for a cancelled shift: its night minutes on
         * the page). A row written by hand with a break as long as the shift or a night break above the break (the
         * table checks less than the API) is read with the largest values the calculation takes, so one odd row never
         * stops a page.
         */
        IncomeShift income(ShiftSpan.Kind kind) {
            LocalDateTime start = start();
            LocalDateTime end = end();
            int duration = (int) Duration.between(start, end).toMinutes();
            int breakMinutes = Math.max(0, Math.min(countedBreak(), duration - 1));
            Integer night = countedNightBreak();
            if (night != null) {
                night = Math.max(0, Math.min(night, breakMinutes));
            }
            return new IncomeShift(id, placeId, start, end, breakMinutes, night, kind);
        }
    }

    private static final String SELECT = """
            SELECT s.id, s.work_place_id, p.name AS place_name, p.color_index, p.category, s.status,
                   s.planned_start_at, s.planned_end_at, s.planned_break_minutes, s.actual_start_at, s.actual_end_at,
                   s.actual_break_minutes, s.note, s.copied_from_id, s.planned_night_break_minutes,
                   s.actual_night_break_minutes, s.template_id, s.updated_at
            FROM work_shifts s
            JOIN work_places p ON p.id = s.work_place_id AND p.user_id = s.user_id
            """;

    private static final RowMapper<ShiftRow> ROW = (rs, i) -> {
        int actualBreak = rs.getInt("actual_break_minutes");
        Integer actualBreakOrNull = rs.wasNull() ? null : actualBreak;
        long copied = rs.getLong("copied_from_id");
        Long copiedOrNull = rs.wasNull() ? null : copied;
        int plannedNight = rs.getInt("planned_night_break_minutes");
        Integer plannedNightOrNull = rs.wasNull() ? null : plannedNight;
        int actualNight = rs.getInt("actual_night_break_minutes");
        Integer actualNightOrNull = rs.wasNull() ? null : actualNight;
        long template = rs.getLong("template_id");
        Long templateOrNull = rs.wasNull() ? null : template;
        return new ShiftRow(rs.getLong("id"), rs.getLong("work_place_id"), rs.getString("place_name"),
                rs.getInt("color_index"), rs.getString("category"), rs.getString("status"),
                instant(rs.getTimestamp("planned_start_at")), instant(rs.getTimestamp("planned_end_at")),
                rs.getInt("planned_break_minutes"), instant(rs.getTimestamp("actual_start_at")),
                instant(rs.getTimestamp("actual_end_at")), actualBreakOrNull, rs.getString("note"), copiedOrNull,
                plannedNightOrNull, actualNightOrNull, templateOrNull, instant(rs.getTimestamp("updated_at")));
    };

    private final JdbcTemplate jdbc;

    WorkShiftRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<ShiftRow> find(long userId, long id) {
        return jdbc.query(SELECT + " WHERE s.id = ? AND s.user_id = ?", ROW, id, userId).stream().findFirst();
    }

    /** Shifts (every status when {@code withCancelled}) whose counted time overlaps [from, to), start order. */
    List<ShiftRow> overlapping(long userId, Instant from, Instant to, boolean withCancelled) {
        return jdbc.query(SELECT + """
                 WHERE s.user_id = ? AND s.start_at >= ? AND s.start_at < ? AND s.end_at > ?"""
                        + (withCancelled ? "" : " AND s.status <> 'CANCELLED'") + " ORDER BY s.start_at, s.id",
                ROW, userId, Timestamp.from(from.minus(Duration.ofHours(24))), Timestamp.from(to),
                Timestamp.from(from));
    }

    /** Shifts whose counted start lies in [from, to), start order; {@code withPlanned} false = COMPLETED only. */
    List<ShiftRow> startingIn(long userId, Instant from, Instant to, boolean withPlanned, boolean withCancelled) {
        String statuses = withCancelled ? "" : withPlanned ? " AND s.status <> 'CANCELLED'" : " AND s.status = 'COMPLETED'";
        return jdbc.query(SELECT + " WHERE s.user_id = ? AND s.start_at >= ? AND s.start_at < ?" + statuses
                + " ORDER BY s.start_at, s.id", ROW, userId, Timestamp.from(from), Timestamp.from(to));
    }

    /** The first non-cancelled shift other than {@code excludeId} whose counted time meets [start, end). */
    Optional<ShiftRow> firstOverlap(long userId, Instant start, Instant end, long excludeId) {
        return jdbc.query(SELECT + """
                 WHERE s.user_id = ? AND s.status <> 'CANCELLED' AND s.id <> ?
                   AND s.start_at >= ? AND s.start_at < ? AND s.end_at > ?
                 ORDER BY s.start_at, s.id LIMIT 1""",
                ROW, userId, excludeId, Timestamp.from(start.minus(Duration.ofHours(24))), Timestamp.from(end),
                Timestamp.from(start)).stream().findFirst();
    }

    /** Non-cancelled shifts other than {@code excludeId} whose counted start lies in [from, to). */
    int countStarting(long userId, Instant from, Instant to, long excludeId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_shifts
                WHERE user_id = ? AND status <> 'CANCELLED' AND id <> ? AND start_at >= ? AND start_at < ?""",
                Integer.class, userId, excludeId, Timestamp.from(from), Timestamp.from(to));
    }

    /** PLANNED shifts whose planned end has passed ("Chờ xác nhận"), oldest first. */
    List<ShiftRow> pending(long userId, Instant now, int limit) {
        return jdbc.query(SELECT + """
                 WHERE s.user_id = ? AND s.status = 'PLANNED' AND s.planned_end_at <= ?
                 ORDER BY s.planned_start_at, s.id LIMIT ?""", ROW, userId, Timestamp.from(now), limit);
    }

    int countPending(long userId, Instant now) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND status = 'PLANNED' AND planned_end_at <= ?""",
                Integer.class, userId, Timestamp.from(now));
    }

    int countAtPlace(long userId, long placeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ? AND work_place_id = ?",
                Integer.class, userId, placeId);
    }

    /** The first non-cancelled shift whose counted start is after {@code now} (the Home's "Ca tiếp theo"). */
    Optional<ShiftRow> nextAfter(long userId, Instant now) {
        return jdbc.query(SELECT + """
                 WHERE s.user_id = ? AND s.status <> 'CANCELLED' AND s.start_at > ?
                 ORDER BY s.start_at, s.id LIMIT 1""", ROW, userId, Timestamp.from(now)).stream().findFirst();
    }

    /** Place and counted start date (Japan) of one non-cancelled shift: which wage version it falls under. */
    record PlaceStart(long placeId, LocalDate startDate) {
    }

    /**
     * {@link PlaceStart} of every non-cancelled shift of the member, or only at the place {@code placeId} when it is not
     * null: what the wage versions count as their shifts.
     */
    List<PlaceStart> starts(long userId, Long placeId) {
        RowMapper<PlaceStart> row = (rs, i) -> new PlaceStart(rs.getLong("work_place_id"),
                WorkTime.japan(rs.getTimestamp("start_at").toInstant()).toLocalDate());
        if (placeId == null) {
            return jdbc.query("SELECT work_place_id, start_at FROM work_shifts WHERE user_id = ? AND status <> 'CANCELLED'",
                    row, userId);
        }
        return jdbc.query("""
                SELECT work_place_id, start_at FROM work_shifts
                WHERE user_id = ? AND work_place_id = ? AND status <> 'CANCELLED'""", row, userId, placeId);
    }

    /**
     * A new shift: PLANNED with the given planned times, or COMPLETED with actual = planned ({@code completed}).
     * {@code copiedFromId} for "Chép tuần trước", else null.
     */
    long insert(long userId, long placeId, Instant start, Instant end, int breakMinutes, String note,
                boolean completed, Long copiedFromId, Instant now) {
        return insert(userId, placeId, start, end, breakMinutes, null, note, completed, copiedFromId, null, now);
    }

    /**
     * A new shift (Phase 2): as the method above with the night break (null = not said; a COMPLETED shift gets it as
     * its actual night break too) and the template it was made from ({@code templateId}), else null.
     */
    long insert(long userId, long placeId, Instant start, Instant end, int breakMinutes, Integer nightBreakMinutes,
                String note, boolean completed, Long copiedFromId, Long templateId, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_shifts (user_id, work_place_id, status, planned_start_at, planned_end_at,
                                             planned_break_minutes, actual_start_at, actual_end_at, actual_break_minutes,
                                             note, copied_from_id, confirmed_at, created_at, updated_at,
                                             planned_night_break_minutes, actual_night_break_minutes, template_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setLong(2, placeId);
            ps.setString(3, completed ? COMPLETED : PLANNED);
            ps.setTimestamp(4, Timestamp.from(start));
            ps.setTimestamp(5, Timestamp.from(end));
            ps.setInt(6, breakMinutes);
            ps.setTimestamp(7, completed ? Timestamp.from(start) : null);
            ps.setTimestamp(8, completed ? Timestamp.from(end) : null);
            if (completed) {
                ps.setInt(9, breakMinutes);
            } else {
                ps.setNull(9, Types.SMALLINT);
            }
            ps.setString(10, note);
            if (copiedFromId == null) {
                ps.setNull(11, Types.BIGINT);
            } else {
                ps.setLong(11, copiedFromId);
            }
            ps.setTimestamp(12, completed ? Timestamp.from(now) : null);
            ps.setTimestamp(13, Timestamp.from(now));
            ps.setTimestamp(14, Timestamp.from(now));
            setInteger(ps, 15, nightBreakMinutes);
            setInteger(ps, 16, completed ? nightBreakMinutes : null);
            if (templateId == null) {
                ps.setNull(17, Types.BIGINT);
            } else {
                ps.setLong(17, templateId);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    /** A PLANNED shift's schedule (and place, night break, note). */
    void updatePlanned(long userId, long id, long placeId, Instant start, Instant end, int breakMinutes,
                       Integer nightBreakMinutes, String note, Instant now) {
        jdbc.update("""
                UPDATE work_shifts SET work_place_id = ?, planned_start_at = ?, planned_end_at = ?,
                                       planned_break_minutes = ?, planned_night_break_minutes = ?, note = ?,
                                       updated_at = ?
                WHERE id = ? AND user_id = ? AND status = 'PLANNED'""",
                placeId, Timestamp.from(start), Timestamp.from(end), breakMinutes, nightBreakMinutes, note,
                Timestamp.from(now), id, userId);
    }

    /** A COMPLETED shift's worked times (and place, night break, note); the schedule stays as it was. */
    void updateActual(long userId, long id, long placeId, Instant start, Instant end, int breakMinutes,
                      Integer nightBreakMinutes, String note, Instant now) {
        jdbc.update("""
                UPDATE work_shifts SET work_place_id = ?, actual_start_at = ?, actual_end_at = ?,
                                       actual_break_minutes = ?, actual_night_break_minutes = ?, note = ?,
                                       updated_at = ?
                WHERE id = ? AND user_id = ? AND status = 'COMPLETED'""",
                placeId, Timestamp.from(start), Timestamp.from(end), breakMinutes, nightBreakMinutes, note,
                Timestamp.from(now), id, userId);
    }

    /** PLANNED → COMPLETED with the worked times and night break. */
    void confirm(long userId, long id, Instant start, Instant end, int breakMinutes, Integer nightBreakMinutes,
                 String note, Instant now) {
        jdbc.update("""
                UPDATE work_shifts SET status = 'COMPLETED', actual_start_at = ?, actual_end_at = ?,
                                       actual_break_minutes = ?, actual_night_break_minutes = ?, note = ?,
                                       confirmed_at = ?, updated_at = ?
                WHERE id = ? AND user_id = ? AND status = 'PLANNED'""",
                Timestamp.from(start), Timestamp.from(end), breakMinutes, nightBreakMinutes, note,
                Timestamp.from(now), Timestamp.from(now), id, userId);
    }

    void cancel(long userId, long id, Instant now) {
        jdbc.update("""
                UPDATE work_shifts SET status = 'CANCELLED', cancelled_at = ?, updated_at = ?
                WHERE id = ? AND user_id = ? AND status = 'PLANNED'""",
                Timestamp.from(now), Timestamp.from(now), id, userId);
    }

    int delete(long userId, long id) {
        return jdbc.update("DELETE FROM work_shifts WHERE id = ? AND user_id = ?", id, userId);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static void setInteger(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.SMALLINT);
        } else {
            ps.setInt(index, value);
        }
    }
}
