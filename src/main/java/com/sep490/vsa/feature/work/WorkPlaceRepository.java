package com.sep490.vsa.feature.work;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Plain SQL of the work places ({@code work_places}). Every statement is scoped by {@code user_id}: another member's id
 * reads like a missing one. Dates are bound as {@link LocalDate} and read as {@link LocalDate}: no time zone takes part
 * (see {@link WorkVacationRepository}).
 */
@Repository
class WorkPlaceRepository {

    /** One place with its prefecture's name and the number of its shifts (every status). */
    record PlaceRow(long id, String name, String prefectureCode, String prefectureName, String category,
                    int colorIndex, LocalDate startedOn, LocalDate endedOn, Instant archivedAt, int shiftCount) {

        boolean archived() {
            return archivedAt != null;
        }

        WorkCategory workCategory() {
            return WorkCategory.stored(category);
        }

        boolean prohibited() {
            return workCategory().prohibited();
        }
    }

    /** What the member sets on a place. */
    record PlaceFields(String name, String prefectureCode, String category, int colorIndex, LocalDate startedOn,
                       LocalDate endedOn) {
    }

    private static final String SELECT = """
            SELECT p.id, p.name, p.prefecture_code, pr.name_en AS prefecture_name, p.category, p.color_index,
                   p.started_on, p.ended_on, p.archived_at,
                   (SELECT COUNT(*) FROM work_shifts s WHERE s.work_place_id = p.id AND s.user_id = p.user_id)
                       AS shift_count
            FROM work_places p
            LEFT JOIN prefectures pr ON pr.code = p.prefecture_code
            """;

    private static final RowMapper<PlaceRow> ROW = (rs, i) -> {
        Timestamp archived = rs.getTimestamp("archived_at");
        return new PlaceRow(rs.getLong("id"), rs.getString("name"), rs.getString("prefecture_code"),
                rs.getString("prefecture_name"), rs.getString("category"), rs.getInt("color_index"),
                rs.getObject("started_on", LocalDate.class), rs.getObject("ended_on", LocalDate.class),
                archived == null ? null : archived.toInstant(), rs.getInt("shift_count"));
    };

    private final JdbcTemplate jdbc;

    WorkPlaceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The member's places: {@code archived} null = all, else only archived / only active; active first, oldest first. */
    List<PlaceRow> list(long userId, Boolean archived) {
        String filter = archived == null ? "" : archived ? " AND p.archived_at IS NOT NULL" : " AND p.archived_at IS NULL";
        return jdbc.query(SELECT + " WHERE p.user_id = ?" + filter + " ORDER BY p.archived_at IS NOT NULL, p.id",
                ROW, userId);
    }

    Optional<PlaceRow> find(long userId, long id) {
        return jdbc.query(SELECT + " WHERE p.id = ? AND p.user_id = ?", ROW, id, userId).stream().findFirst();
    }

    int countActive(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ? AND archived_at IS NULL",
                Integer.class, userId);
    }

    int countAll(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ?", Integer.class, userId);
    }

    boolean hasAny(long userId) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM work_places WHERE user_id = ?)", Boolean.class,
                userId);
    }

    /** Pay records and shift templates of the place: {pay records, templates} (a delete takes them with it). */
    int[] countRecords(long userId, long placeId) {
        return jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM work_pay_records WHERE user_id = ? AND work_place_id = ?),"
                + " (SELECT COUNT(*) FROM work_shift_templates WHERE user_id = ? AND work_place_id = ?)",
                (rs, n) -> new int[]{rs.getInt(1), rs.getInt(2)}, userId, placeId, userId, placeId);
    }

    boolean prefectureExists(String code) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM prefectures WHERE code = ?", Integer.class, code) > 0;
    }

    long insert(long userId, PlaceFields f, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_places (user_id, name, prefecture_code, category, color_index, started_on, ended_on,
                                             created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, f.name());
            ps.setString(3, f.prefectureCode());
            ps.setString(4, f.category());
            ps.setInt(5, f.colorIndex());
            setDate(ps, 6, f.startedOn());
            setDate(ps, 7, f.endedOn());
            ps.setTimestamp(8, Timestamp.from(now));
            ps.setTimestamp(9, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    void update(long userId, long id, PlaceFields f, Instant now) {
        jdbc.update("""
                UPDATE work_places SET name = ?, prefecture_code = ?, category = ?, color_index = ?, started_on = ?,
                                       ended_on = ?, updated_at = ?
                WHERE id = ? AND user_id = ?""",
                f.name(), f.prefectureCode(), f.category(), f.colorIndex(), f.startedOn(), f.endedOn(),
                Timestamp.from(now), id, userId);
    }

    void setArchived(long userId, long id, Instant archivedAt, Instant now) {
        jdbc.update("UPDATE work_places SET archived_at = ?, updated_at = ? WHERE id = ? AND user_id = ?",
                archivedAt == null ? null : Timestamp.from(archivedAt), Timestamp.from(now), id, userId);
    }

    /**
     * {@code payroll_settings} (V45) of every place of the member, archived ones too, in the order of {@link #list}
     * (active first, oldest first); a place never saved maps to null. Call only when WorkPayrollSchema is ready.
     */
    Map<Long, String> payrollSettings(long userId) {
        Map<Long, String> out = new LinkedHashMap<>();
        org.springframework.jdbc.core.RowCallbackHandler row =
                rs -> out.put(rs.getLong("id"), rs.getString("payroll_settings"));
        jdbc.query("""
                SELECT id, payroll_settings FROM work_places WHERE user_id = ?
                ORDER BY archived_at IS NOT NULL, id""", row, userId);
        return out;
    }

    /** Writes the place's {@code payroll_settings} (the caller holds the users row lock). */
    void savePayrollSettings(long userId, long id, String json, Instant now) {
        jdbc.update("UPDATE work_places SET payroll_settings = ?, updated_at = ? WHERE id = ? AND user_id = ?",
                json, Timestamp.from(now), id, userId);
    }

    /** Deletes the place; its shifts go with it (fk_ws_place ON DELETE CASCADE). */
    int delete(long userId, long id) {
        return jdbc.update("DELETE FROM work_places WHERE id = ? AND user_id = ?", id, userId);
    }

    private static void setDate(PreparedStatement ps, int index, LocalDate day) throws java.sql.SQLException {
        if (day == null) {
            ps.setNull(index, Types.DATE);
        } else {
            ps.setObject(index, day);
        }
    }
}
