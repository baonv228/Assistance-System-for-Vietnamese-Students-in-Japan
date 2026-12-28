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
     * One pay record with what the page shows of its place. {@code deductions} (V45): null when none were typed, or
     * when the query did not read the column (a database without V45, or a caller that does not need them).
     */
    record PayRow(long id, long placeId, String placeName, int colorIndex, YearMonth month, long grossYen,
                  Long transportYen, Long netYen, String note, RecordedDeductions deductions) {
    }

    /** What the member types. */
    record PayFields(long placeId, YearMonth month, long grossYen, Long transportYen, Long netYen, String note) {
    }

    private static final String COLUMNS = """
            SELECT r.id, r.work_place_id, p.name AS place_name, p.color_index, r.work_month, r.gross_yen,
                   r.transport_yen, r.net_yen, r.note""";

    private static final String FROM = """

            FROM work_pay_records r
            JOIN work_places p ON p.id = r.work_place_id AND p.user_id = r.user_id
            """;

    /** Without the V45 column. */
    private static final String SELECT = COLUMNS + ", NULL AS deductions" + FROM;
    /** With the V45 column (only when WorkPayrollSchema is ready). */
    private static final String SELECT_WITH_DEDUCTIONS = COLUMNS + ", r.deductions" + FROM;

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

    private static String select(boolean deductions) {
        return deductions ? SELECT_WITH_DEDUCTIONS : SELECT;
    }

    private final JdbcTemplate jdbc;

    WorkPayRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The member's records of the months of {@code year}: newest month first, then place name, then id. */
    List<PayRow> listYear(long userId, int year) {
        return listYear(userId, year, false);
    }

    /** {@link #listYear(long, int)}, with the deductions when {@code deductions} (V45 present). */
    List<PayRow> listYear(long userId, int year, boolean deductions) {
        return listMonths(userId, YearMonth.of(year, 1), YearMonth.of(year, 12), deductions);
    }

    /** The member's records of the months {@code from} … {@code to}: newest month first, then place name, then id. */
    List<PayRow> listMonths(long userId, YearMonth from, YearMonth to, boolean deductions) {
        return jdbc.query(select(deductions) + """
                 WHERE r.user_id = ? AND r.work_month >= ? AND r.work_month <= ?
                 ORDER BY r.work_month DESC, p.name, r.id""", ROW, userId, from.atDay(1), to.atDay(1));
    }

    Optional<PayRow> find(long userId, long id) {
        return find(userId, id, false);
    }

    /** {@link #find(long, long)}, with the deductions when {@code deductions} (V45 present). */
    Optional<PayRow> find(long userId, long id, boolean deductions) {
        return jdbc.query(select(deductions) + " WHERE r.id = ? AND r.user_id = ?", ROW, id, userId).stream()
                .findFirst();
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

    /** Writes the record's {@code deductions} (V45; JSON text, or null = none). Only when WorkPayrollSchema is ready. */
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
