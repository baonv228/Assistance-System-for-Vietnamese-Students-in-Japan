package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.calc.VacationCalendar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL of the long vacations ({@code work_vacations}); every statement is scoped by {@code user_id}. Dates are
 * bound as {@link LocalDate} ({@code setObject}) and read with {@code getObject(…, LocalDate.class)}, so no time zone
 * takes part: {@code java.sql.Date.valueOf} is midnight in the JVM's zone of the moment, which Connector/J turns back
 * into a date with the zone it read when the connection opened.
 */
@Repository
class WorkVacationRepository {

    /** One declared long vacation, dates inclusive. */
    record VacationRow(long id, String name, LocalDate startDate, LocalDate endDate, String note) {

        VacationCalendar.Period period() {
            return new VacationCalendar.Period(id, name, startDate, endDate);
        }
    }

    private static final String SELECT = "SELECT id, name, start_date, end_date, note FROM work_vacations ";

    private static final RowMapper<VacationRow> ROW = (rs, i) -> new VacationRow(rs.getLong("id"),
            rs.getString("name"), rs.getObject("start_date", LocalDate.class),
            rs.getObject("end_date", LocalDate.class), rs.getString("note"));

    private final JdbcTemplate jdbc;

    WorkVacationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<VacationRow> list(long userId) {
        return jdbc.query(SELECT + " WHERE user_id = ? ORDER BY start_date, id", ROW, userId);
    }

    Optional<VacationRow> find(long userId, long id) {
        return jdbc.query(SELECT + " WHERE id = ? AND user_id = ?", ROW, id, userId).stream().findFirst();
    }

    /** Vacations holding at least one date of [from, to]. */
    List<VacationRow> overlapping(long userId, LocalDate from, LocalDate to) {
        return jdbc.query(SELECT + " WHERE user_id = ? AND start_date <= ? AND end_date >= ? ORDER BY start_date, id",
                ROW, userId, to, from);
    }

    /** The first vacation other than {@code excludeId} sharing a date with [from, to]. */
    Optional<VacationRow> firstOverlap(long userId, LocalDate from, LocalDate to, long excludeId) {
        return jdbc.query(SELECT + """
                 WHERE user_id = ? AND id <> ? AND start_date <= ? AND end_date >= ?
                 ORDER BY start_date, id LIMIT 1""", ROW, userId, excludeId, to, from)
                .stream().findFirst();
    }

    long insert(long userId, String name, LocalDate start, LocalDate end, String note, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_vacations (user_id, name, start_date, end_date, note, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, name);
            ps.setObject(3, start);
            ps.setObject(4, end);
            ps.setString(5, note);
            ps.setTimestamp(6, Timestamp.from(now));
            ps.setTimestamp(7, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    void update(long userId, long id, String name, LocalDate start, LocalDate end, String note, Instant now) {
        jdbc.update("""
                UPDATE work_vacations SET name = ?, start_date = ?, end_date = ?, note = ?, updated_at = ?
                WHERE id = ? AND user_id = ?""",
                name, start, end, note, Timestamp.from(now), id, userId);
    }

    int delete(long userId, long id) {
        return jdbc.update("DELETE FROM work_vacations WHERE id = ? AND user_id = ?", id, userId);
    }
}
