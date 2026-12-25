package com.sep490.vsa.feature.work;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Plain SQL of the member's settings of "Sổ làm thêm" ({@code work_member_settings}, V33): reminders on the bell. No
 * row = the defaults: reminders on. Every statement is scoped by {@code user_id}. The columns {@code calendar_*} of the
 * private calendar link (removed, user decision 22/12/2026) are no longer read or written. Writers lock the users row
 * first (MemberGuard.lockMember, WorkAlertJob), then this row.
 */
@Repository
class WorkSettingsRepository {

    /** One settings row. */
    record SettingsRow(long userId, boolean alertsEnabled, LocalDate lastAlertOn) {

        static SettingsRow defaults(long userId) {
            return new SettingsRow(userId, true, null);
        }
    }

    private static final String SELECT = """
            SELECT user_id, alerts_enabled, last_alert_on
            FROM work_member_settings""";

    private static final RowMapper<SettingsRow> ROW = (rs, i) -> new SettingsRow(rs.getLong("user_id"),
            rs.getBoolean("alerts_enabled"), rs.getObject("last_alert_on", LocalDate.class));

    private final JdbcTemplate jdbc;

    WorkSettingsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The member's row, if any. */
    Optional<SettingsRow> find(long userId) {
        return jdbc.query(SELECT + " WHERE user_id = ?", ROW, userId).stream().findFirst();
    }

    /** The member's row locked FOR UPDATE (call with the users row already locked), if any. */
    Optional<SettingsRow> lock(long userId) {
        return jdbc.query(SELECT + " WHERE user_id = ? FOR UPDATE", ROW, userId).stream().findFirst();
    }

    /** The row or the defaults. */
    SettingsRow findOrDefaults(long userId) {
        return find(userId).orElseGet(() -> SettingsRow.defaults(userId));
    }

    void saveAlertsEnabled(long userId, boolean enabled) {
        jdbc.update("""
                INSERT INTO work_member_settings (user_id, alerts_enabled) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE alerts_enabled = ?""", userId, enabled, enabled);
    }

    /** The day the reminder job last told the member something (the row is made with the defaults when missing). */
    void saveLastAlertOn(long userId, LocalDate day) {
        jdbc.update("""
                INSERT INTO work_member_settings (user_id, last_alert_on) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE last_alert_on = ?""", userId, day, day);
    }
}
