package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.payroll.RecordedDeductions;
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
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL of the pay records ("Bảng lương", {@code work_pay_records}, Phase 3); every statement is scoped by
 * {@code user_id}. {@code work_month} is the first date of the month, bound as {@link LocalDate}.
 */
@Repository
class WorkPayRecordRepository {

    /**
     * One pay record with what the page shows of its place. {@code deductions}: null when none were typed.
     */
    record PayRow(long id, long placeId, String placeName, int colorIndex, YearMonth month, long grossYen,
                  Long transportYen, Long netYen, String note, RecordedDeductions deductions) {
    }

    /** What the member types. */
    record PayFields(long placeId, YearMonth month, long grossYen, Long transportYen, Long netYen, String note) {
    }

    private static final String SELECT = """
            SELECT r.id, r.work_place_id, p.name AS place_name, p.color_index, r.work_month, r.gross_yen,
                   r.transport_yen, r.net_yen, r.note, r.deductions
            FROM work_pay_records r
            JOIN work_places p ON p.id = r.work_place_id AND p.user_id = r.user_id
            """;

    private static final RowMapper<PayRow> ROW = (rs, i) -> {
        long transport = rs.getLong("transport_yen");
        Long transportOrNull = rs.wasNull() ? null : transport;
        long net = rs.getLong("net_yen");
        Long netOrNull = rs.wasNull() ? null : net;
        return new PayRow(rs.getLong("id"), rs.getLong("work_place_id"), rs.getString("place_name"),
                rs.getInt("color_index"), YearMonth.from(rs.getObject("work_month", LocalDate.class)),
                rs.getLong("gross_yen"), transportOrNull, netOrNull, rs.getString("note"),
                WorkPayrollJson.deductions(rs.getString("deductions")));
    };

    private final JdbcTemplate jdbc;

    WorkPayRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The member's records of the months of {@code year}: newest month first, then place name, then id. */
    List<PayRow> listYear(long userId, int year) {
        return listMonths(userId, YearMonth.of(year, 1), YearMonth.of(year, 12));
    }

    /** The member's records of the months {@code from} … {@code to}: newest month first, then place name, then id. */
    List<PayRow> listMonths(long userId, YearMonth from, YearMonth to) {
        return jdbc.query(SELECT + """
                 WHERE r.user_id = ? AND r.work_month >= ? AND r.work_month <= ?
                 ORDER BY r.work_month DESC, p.name, r.id""", ROW, userId, from.atDay(1), to.atDay(1));
    }

    Optional<PayRow> find(long userId, long id) {
        return jdbc.query(SELECT + " WHERE r.id = ? AND r.user_id = ?", ROW, id, userId).stream().findFirst();
    }

    /** The record of the place and month, if any (UNIQUE place + month). */
    Optional<PayRow> findAt(long userId, long placeId, YearMonth month) {
        return jdbc.query(SELECT + " WHERE r.user_id = ? AND r.work_place_id = ? AND r.work_month = ?", ROW, userId,
                placeId, month.atDay(1)).stream().findFirst();
    }

    long insert(long userId, PayFields f, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_pay_records (user_id, work_place_id, work_month, gross_yen, transport_yen, net_yen,
                                                  note, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setLong(2, f.placeId());
            ps.setObject(3, f.month().atDay(1));
            ps.setLong(4, f.grossYen());
            setLong(ps, 5, f.transportYen());
            setLong(ps, 6, f.netYen());
            ps.setString(7, f.note());
            ps.setTimestamp(8, Timestamp.from(now));
            ps.setTimestamp(9, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    void update(long userId, long id, PayFields f, Instant now) {
        jdbc.update("""
                UPDATE work_pay_records SET work_place_id = ?, work_month = ?, gross_yen = ?, transport_yen = ?,
                                            net_yen = ?, note = ?, updated_at = ?
                WHERE id = ? AND user_id = ?""",
                f.placeId(), f.month().atDay(1), f.grossYen(), f.transportYen(), f.netYen(), f.note(),
                Timestamp.from(now), id, userId);
    }

    /** Writes the record's {@code deductions} (JSON text, or null = none). */
    void setDeductions(long userId, long id, String json, Instant now) {
        jdbc.update("UPDATE work_pay_records SET deductions = ?, updated_at = ? WHERE id = ? AND user_id = ?",
                json, Timestamp.from(now), id, userId);
    }

    int delete(long userId, long id) {
        return jdbc.update("DELETE FROM work_pay_records WHERE id = ? AND user_id = ?", id, userId);
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setLong(index, value);
        }
    }
}
