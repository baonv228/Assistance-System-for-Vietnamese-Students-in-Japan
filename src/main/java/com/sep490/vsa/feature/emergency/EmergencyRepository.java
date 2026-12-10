package com.sep490.vsa.feature.emergency;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Plain SQL over {@code emergency_contacts} (V29). */
@Repository
public class EmergencyRepository {

    /** One stored row with the name of the Admin who changed it last. */
    record Row(Long id, String category, String name, String phone, String dial, String description,
               String languages, String hours, String regionNote, String sourceUrl, LocalDate verifiedOn,
               int sortOrder, boolean active, Instant updatedAt, String updatedByName) {
    }

    /** The values a write stores (already checked and tidied by {@link EmergencyService}). */
    record Values(String category, String name, String phone, String dial, String description, String languages,
                  String hours, String regionNote, String sourceUrl, LocalDate verifiedOn) {
    }

    /** Groups in the order of the page, then the Admin's order, then the oldest first. */
    private static final String ORDER = " ORDER BY FIELD(c.category, 'URGENT', 'MEDICAL', 'EMBASSY', 'SUPPORT',"
            + " 'DISASTER'), c.sort_order, c.id";

    private static final String SELECT = """
            SELECT c.id, c.category, c.name, c.phone, c.dial, c.description, c.languages, c.hours, c.region_note,
                   c.source_url, c.verified_on, c.sort_order, c.active, c.updated_at, u.display_name AS updated_by_name
            FROM emergency_contacts c
            LEFT JOIN users u ON u.id = c.updated_by""";

    private static final RowMapper<Row> ROW = (rs, n) -> {
        Timestamp updated = rs.getTimestamp("updated_at");
        return new Row(rs.getLong("id"), rs.getString("category"), rs.getString("name"), rs.getString("phone"),
                rs.getString("dial"), rs.getString("description"), rs.getString("languages"), rs.getString("hours"),
                rs.getString("region_note"), rs.getString("source_url"),
                rs.getObject("verified_on", LocalDate.class), rs.getInt("sort_order"), rs.getBoolean("active"),
                updated == null ? null : updated.toInstant(), rs.getString("updated_by_name"));
    };

    private final JdbcTemplate jdbc;

    public EmergencyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> findActive() {
        return jdbc.query(SELECT + " WHERE c.active = TRUE" + ORDER, ROW);
    }

    List<Row> findAll() {
        return jdbc.query(SELECT + ORDER, ROW);
    }

    Optional<Row> find(long id) {
        return jdbc.query(SELECT + " WHERE c.id = ?", ROW, id).stream().findFirst();
    }

    /** The latest change of any row; null when there is none. */
    Instant lastUpdate() {
        Timestamp last = jdbc.queryForObject("SELECT MAX(updated_at) FROM emergency_contacts", Timestamp.class);
        return last == null ? null : last.toInstant();
    }

    /**
     * Locks every row of the list (READ COMMITTED callers), walking the primary key in id order, so all writers take
     * the locks in one order. A few dozen rows, written by an Admin now and then.
     */
    void lockAll() {
        jdbc.queryForList("SELECT id FROM emergency_contacts FORCE INDEX (PRIMARY) ORDER BY id FOR UPDATE",
                Long.class);
    }

    /** The ids of a group in its current order. */
    List<Long> groupIds(String category) {
        return jdbc.queryForList("SELECT id FROM emergency_contacts WHERE category = ? ORDER BY sort_order, id",
                Long.class, category);
    }

    /** The place after the last row of a group (steps of 10). */
    int nextSortOrder(String category) {
        Integer max = jdbc.queryForObject("SELECT MAX(sort_order) FROM emergency_contacts WHERE category = ?",
                Integer.class, category);
        return max == null ? 10 : max + 10;
    }

    long insert(Values v, int sortOrder, boolean active, Long actorId, Instant now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        Timestamp at = Timestamp.from(now);
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO emergency_contacts (category, name, phone, dial, description, languages, hours,
                        region_note, source_url, verified_on, sort_order, active, updated_by, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            int i = bind(statement, v);
            statement.setInt(i++, sortOrder);
            statement.setBoolean(i++, active);
            statement.setObject(i++, actorId);
            statement.setTimestamp(i++, at);
            statement.setTimestamp(i, at);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    void update(long id, Values v, Integer sortOrder, Long actorId, Instant now) {
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    UPDATE emergency_contacts SET category = ?, name = ?, phone = ?, dial = ?, description = ?,
                        languages = ?, hours = ?, region_note = ?, source_url = ?, verified_on = ?,
                        sort_order = COALESCE(?, sort_order), updated_by = ?, updated_at = ?
                    WHERE id = ?""");
            int i = bind(statement, v);
            statement.setObject(i++, sortOrder);
            statement.setObject(i++, actorId);
            statement.setTimestamp(i++, Timestamp.from(now));
            statement.setLong(i, id);
            return statement;
        });
    }

    void setActive(long id, boolean active, Long actorId, Instant now) {
        jdbc.update("UPDATE emergency_contacts SET active = ?, updated_by = ?, updated_at = ? WHERE id = ?",
                active, actorId, Timestamp.from(now), id);
    }

    void setSortOrder(long id, int sortOrder, Long actorId, Instant now) {
        jdbc.update("UPDATE emergency_contacts SET sort_order = ?, updated_by = ?, updated_at = ? WHERE id = ?",
                sortOrder, actorId, Timestamp.from(now), id);
    }

    void delete(long id) {
        jdbc.update("DELETE FROM emergency_contacts WHERE id = ?", id);
    }

    private static int bind(PreparedStatement statement, Values v) throws java.sql.SQLException {
        int i = 1;
        statement.setString(i++, v.category());
        statement.setString(i++, v.name());
        statement.setString(i++, v.phone());
        statement.setString(i++, v.dial());
        statement.setString(i++, v.description());
        statement.setString(i++, v.languages());
        statement.setString(i++, v.hours());
        statement.setString(i++, v.regionNote());
        statement.setString(i++, v.sourceUrl());
        statement.setObject(i++, v.verifiedOn());
        return i;
    }
}
