package com.sep490.vsa.feature.work;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Plain SQL of the member's settings of "Sổ làm thêm" ({@code work_member_settings}, V33): reminders on the bell and the
 * private calendar link (contract §8). No row = the defaults: reminders on, no calendar link. Every statement but
 * {@link #ownerOfToken} is scoped by {@code user_id}; the calendar link is kept as the SHA-256 of its token, never the
 * token. Writers lock the users row first (MemberGuard.lockMember, WorkAlertJob), then this row.
 */
@Repository
class WorkSettingsRepository {

    /** One settings row. */
    record SettingsRow(long userId, boolean alertsEnabled, LocalDate lastAlertOn, String calendarTokenHash,
                       Instant calendarCreatedAt, Instant calendarUsedAt) {

        static SettingsRow defaults(long userId) {
            return new SettingsRow(userId, true, null, null, null, null);
        }

        boolean calendarEnabled() {
            return calendarTokenHash != null;
        }
    }

    private static final String SELECT = """
            SELECT user_id, alerts_enabled, last_alert_on, calendar_token_hash, calendar_created_at, calendar_used_at
            FROM work_member_settings""";

    private static final RowMapper<SettingsRow> ROW = (rs, i) -> new SettingsRow(rs.getLong("user_id"),
            rs.getBoolean("alerts_enabled"), rs.getObject("last_alert_on", LocalDate.class),
            rs.getString("calendar_token_hash"), instant(rs.getTimestamp("calendar_created_at")),
            instant(rs.getTimestamp("calendar_used_at")));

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

    /** A new calendar link: its hash, made now, never used; any older link stops working. */
    void saveCalendarToken(long userId, String tokenHash, Instant createdAt) {
        Timestamp created = Timestamp.from(createdAt);
        jdbc.update("""
                INSERT INTO work_member_settings (user_id, calendar_token_hash, calendar_created_at, calendar_used_at)
                VALUES (?, ?, ?, NULL)
                ON DUPLICATE KEY UPDATE calendar_token_hash = ?, calendar_created_at = ?, calendar_used_at = NULL""",
                userId, tokenHash, created, tokenHash, created);
    }

    /** "Tắt đường dẫn": the link stops working. */
    void clearCalendarToken(long userId) {
        jdbc.update("""
                UPDATE work_member_settings
                SET calendar_token_hash = NULL, calendar_created_at = NULL, calendar_used_at = NULL
                WHERE user_id = ?""", userId);
    }

    /**
     * The Member (role USER, status ACTIVE) whose calendar link has this hash; empty for an unknown or revoked link
     * and for a locked, deleted or staff account. The only read across members: the public calendar feed has no
     * signed-in user, the hash of its token is the key.
     */
    Optional<Long> ownerOfToken(String tokenHash) {
        return jdbc.query("""
                SELECT s.user_id FROM work_member_settings s
                JOIN users u ON u.id = s.user_id
                WHERE s.calendar_token_hash = ? AND u.role = 'USER' AND u.status = 'ACTIVE'""",
                (rs, i) -> rs.getLong(1), tokenHash).stream().findFirst();
    }

    /** {@code calendar_used_at} = now when it is older than {@code olderThan} (at most once an hour). */
    void touchCalendar(long userId, String tokenHash, Instant now, Instant olderThan) {
        jdbc.update("""
                UPDATE work_member_settings SET calendar_used_at = ?
                WHERE user_id = ? AND calendar_token_hash = ?
                  AND (calendar_used_at IS NULL OR calendar_used_at < ?)""",
                Timestamp.from(now), userId, tokenHash, Timestamp.from(olderThan));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
