package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.income.IncomeThreshold;
import com.sep490.vsa.feature.work.income.MinWage;
import com.sep490.vsa.feature.work.income.WageVersion;
import com.sep490.vsa.feature.work.rules.WorkRuleRows;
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
 * Plain SQL of the wage versions ({@code work_place_wages}, every statement scoped by {@code user_id}) and of the
 * figures the income page reads from {@code work_rules} (minimum wages and yearly income figures: the same for every
 * member, written by Admins). Dates are bound as {@link LocalDate}, like the vacations.
 */
@Repository
class WorkWageRepository {

    /** What the member sets on a wage version. */
    record WageFields(LocalDate effectiveFrom, int hourlyWageYen, int nightPremiumPct, int transportYenPerDay) {
    }

    private static final String SELECT = """
            SELECT id, work_place_id, effective_from, hourly_wage_yen, night_premium_pct, transport_yen_per_day
            FROM work_place_wages
            """;

    private static final RowMapper<WageVersion> ROW = (rs, i) -> new WageVersion(rs.getLong("id"),
            rs.getLong("work_place_id"), rs.getObject("effective_from", LocalDate.class), rs.getInt("hourly_wage_yen"),
            rs.getInt("night_premium_pct"), rs.getInt("transport_yen_per_day"));

    private final JdbcTemplate jdbc;

    WorkWageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every wage version of the member, by place then date. */
    List<WageVersion> list(long userId) {
        return jdbc.query(SELECT + " WHERE user_id = ? ORDER BY work_place_id, effective_from", ROW, userId);
    }

    /** The versions of one place of the member, oldest first. */
    List<WageVersion> listAt(long userId, long placeId) {
        return jdbc.query(SELECT + " WHERE user_id = ? AND work_place_id = ? ORDER BY effective_from", ROW, userId,
                placeId);
    }

    /** The version {@code wageId} of the member's place {@code placeId}; empty for another place's or member's. */
    Optional<WageVersion> find(long userId, long placeId, long wageId) {
        return jdbc.query(SELECT + " WHERE id = ? AND user_id = ? AND work_place_id = ?", ROW, wageId, userId, placeId)
                .stream().findFirst();
    }

    /** The version of the place starting on {@code effectiveFrom}, if any (UNIQUE place + date). */
    Optional<WageVersion> findFrom(long userId, long placeId, LocalDate effectiveFrom) {
        return jdbc.query(SELECT + " WHERE user_id = ? AND work_place_id = ? AND effective_from = ?", ROW, userId,
                placeId, effectiveFrom).stream().findFirst();
    }

    int countAt(long userId, long placeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_place_wages WHERE user_id = ? AND work_place_id = ?",
                Integer.class, userId, placeId);
    }

    boolean hasAny(long userId) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM work_place_wages WHERE user_id = ?)", Boolean.class,
                userId);
    }

    long insert(long userId, long placeId, WageFields f, Instant now) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_place_wages (user_id, work_place_id, effective_from, hourly_wage_yen,
                                                  night_premium_pct, transport_yen_per_day, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setLong(2, placeId);
            ps.setObject(3, f.effectiveFrom());
            ps.setInt(4, f.hourlyWageYen());
            ps.setInt(5, f.nightPremiumPct());
            ps.setInt(6, f.transportYenPerDay());
            ps.setTimestamp(7, Timestamp.from(now));
            ps.setTimestamp(8, Timestamp.from(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    void update(long userId, long wageId, WageFields f, Instant now) {
        jdbc.update("""
                UPDATE work_place_wages SET effective_from = ?, hourly_wage_yen = ?, night_premium_pct = ?,
                                            transport_yen_per_day = ?, updated_at = ?
                WHERE id = ? AND user_id = ?""",
                f.effectiveFrom(), f.hourlyWageYen(), f.nightPremiumPct(), f.transportYenPerDay(), Timestamp.from(now),
                wageId, userId);
    }

    int delete(long userId, long wageId) {
        return jdbc.update("DELETE FROM work_place_wages WHERE id = ? AND user_id = ?", wageId, userId);
    }

    // ---------------------------------------------------------------- reference figures (no member data)

    /** The minimum-wage rows of the given prefectures (every row, VERIFIED or not), by prefecture then date. */
    List<MinWage> minWages(List<String> prefectureCodes) {
        List<String> codes = prefectureCodes.stream().filter(c -> c != null && !c.isBlank()).distinct().toList();
        if (codes.isEmpty()) {
            return List.of();
        }
        String marks = String.join(", ", codes.stream().map(c -> "?").toList());
        return jdbc.query("""
                SELECT id, prefecture_code, effective_from, amount_yen, year, source_url, verified_on, verification, note
                FROM work_rules WHERE """ + WorkRuleRows.MIN_WAGE + " AND prefecture_code IN (" + marks
                + ") ORDER BY prefecture_code, effective_from",
                (rs, i) -> {
                    int fiscal = rs.getInt("year");
                    Integer fiscalOrNull = rs.wasNull() ? null : fiscal;
                    return new MinWage(rs.getLong("id"), rs.getString("prefecture_code"),
                            rs.getObject("effective_from", LocalDate.class), rs.getInt("amount_yen"), fiscalOrNull,
                            rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class),
                            rs.getString("verification"), rs.getString("note"));
                }, codes.toArray());
    }

    /** The reference thresholds of a tax year (VERIFIED or not), by amount then code. */
    List<IncomeThreshold> thresholds(int taxYear) {
        return jdbc.query("""
                SELECT id, rule_code, year, amount_yen, applies_to, label, source_url, verified_on, verification, note
                FROM work_rules WHERE """ + WorkRuleRows.THRESHOLD + " AND year = ? ORDER BY amount_yen, rule_code",
                (rs, i) -> new IncomeThreshold(rs.getLong("id"), rs.getString("rule_code"), rs.getInt("year"),
                        rs.getLong("amount_yen"), rs.getString("applies_to"), rs.getString("label"),
                        rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class),
                        rs.getString("verification"), rs.getString("note")), taxYear);
    }
}
