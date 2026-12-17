package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.calc.ShiftTemplate;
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
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL of "Ca mẫu định kỳ" ({@code work_shift_templates}, Phase 2); every statement is scoped by {@code user_id}.
 * Times of day are bound and read as {@link LocalTime} (no time zone takes part).
 */
@Repository
class WorkTemplateRepository {

    /** One template with what the page shows of its place. */
    record TemplateRow(long id, long placeId, String placeName, int colorIndex, boolean placeArchived, String name,
                       int weekdays, LocalTime start, LocalTime end, int breakMinutes, Integer nightBreakMinutes,
                       boolean active) {

        ShiftTemplate template() {
            return new ShiftTemplate(id, placeId, weekdays, start, end, breakMinutes, nightBreakMinutes, active);
        }
    }

    /** What the member sets on a template. */
    record TemplateFields(long placeId, String name, int weekdays, LocalTime start, LocalTime end, int breakMinutes,
                          Integer nightBreakMinutes, boolean active) {
    }

    private static final String SELECT = """
            SELECT t.id, t.work_place_id, p.name AS place_name, p.color_index, p.archived_at, t.name, t.weekdays,
                   t.start_time, t.end_time, t.break_minutes, t.night_break_minutes, t.active
            FROM work_shift_templates t
            JOIN work_places p ON p.id = t.work_place_id AND p.user_id = t.user_id
            """;

    private static final RowMapper<TemplateRow> ROW = (rs, i) -> {
        int night = rs.getInt("night_break_minutes");
        Integer nightOrNull = rs.wasNull() ? null : night;
        return new TemplateRow(rs.getLong("id"), rs.getLong("work_place_id"), rs.getString("place_name"),
                rs.getInt("color_index"), rs.getTimestamp("archived_at") != null, rs.getString("name"),
                rs.getInt("weekdays"), rs.getObject("start_time", LocalTime.class),
                rs.getObject("end_time", LocalTime.class), rs.getInt("break_minutes"), nightOrNull,
                rs.getBoolean("active"));
    };

    private final JdbcTemplate jdbc;

    WorkTemplateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The member's templates, newest first. */
    List<TemplateRow> list(long userId) {
        return jdbc.query(SELECT + " WHERE t.user_id = ? ORDER BY t.id DESC", ROW, userId);
    }

    Optional<TemplateRow> find(long userId, long id) {
        return jdbc.query(SELECT + " WHERE t.id = ? AND t.user_id = ?", ROW, id, userId).stream().findFirst();
    }

    int count(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_shift_templates WHERE user_id = ?", Integer.class,
                userId);
    }

    long insert(long userId, TemplateFields f, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_shift_templates (user_id, work_place_id, name, weekdays, start_time, end_time,
                                                      break_minutes, night_break_minutes, active, created_at,
                                                      updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setLong(2, f.placeId());
            ps.setString(3, f.name());
            ps.setInt(4, f.weekdays());
            ps.setObject(5, f.start());
            ps.setObject(6, f.end());
            ps.setInt(7, f.breakMinutes());
            setInteger(ps, 8, f.nightBreakMinutes());
            ps.setBoolean(9, f.active());
            ps.setTimestamp(10, Timestamp.from(now));
            ps.setTimestamp(11, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    void update(long userId, long id, TemplateFields f, Instant now) {
        jdbc.update("""
                UPDATE work_shift_templates SET work_place_id = ?, name = ?, weekdays = ?, start_time = ?, end_time = ?,
                                                break_minutes = ?, night_break_minutes = ?, active = ?, updated_at = ?
                WHERE id = ? AND user_id = ?""",
                f.placeId(), f.name(), f.weekdays(), f.start(), f.end(), f.breakMinutes(), f.nightBreakMinutes(),
                f.active(), Timestamp.from(now), id, userId);
    }

    /** Deletes the template; shifts made from it keep their {@code template_id}. */
    int delete(long userId, long id) {
        return jdbc.update("DELETE FROM work_shift_templates WHERE id = ? AND user_id = ?", id, userId);
    }

    private static void setInteger(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.SMALLINT);
        } else {
            ps.setInt(index, value);
        }
    }
}
