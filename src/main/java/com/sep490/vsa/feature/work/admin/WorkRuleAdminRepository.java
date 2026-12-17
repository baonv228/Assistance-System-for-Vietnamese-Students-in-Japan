package com.sep490.vsa.feature.work.admin;

import com.sep490.vsa.feature.work.admin.WorkRuleAdminDtos.Prefecture;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL of the regulatory tables the Admin keeps (contract §9): {@code work_rule_versions},
 * {@code work_min_wages}, {@code work_income_thresholds} (V32–V34). No member table is read here. Writers lock the
 * rows of the rule code / prefecture / threshold code FOR UPDATE first (READ COMMITTED), then read again.
 */
@Repository
class WorkRuleAdminRepository {

    record RuleRow(long id, String ruleCode, LocalDate effectiveFrom, LocalDate effectiveTo, Integer limitMinutes,
                   Integer ratePct, Integer amountYen, String sourceUrl, LocalDate verifiedOn, String verification,
                   String note) {
    }

    record WageRow(long id, String prefectureCode, String prefectureName, LocalDate effectiveFrom, int hourlyYen,
                   Integer fiscalYear, String sourceUrl, LocalDate verifiedOn, String verification, String note) {
    }

    record ThresholdRow(long id, String code, int taxYear, long amountYen, String appliesTo, String label,
                        String sourceUrl, LocalDate verifiedOn, String verification, String note) {
    }

    /** The common fields of the three tables. */
    record Source(String sourceUrl, LocalDate verifiedOn, String verification, String note) {
    }

    private static final String RULE_COLUMNS = """
            SELECT id, rule_code, effective_from, effective_to, limit_minutes, rate_pct, amount_yen, source_url,
                   verified_on, verification, note
            FROM work_rule_versions""";

    private static final RowMapper<RuleRow> RULE = (rs, i) -> new RuleRow(rs.getLong("id"), rs.getString("rule_code"),
            rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
            intOrNull(rs, "limit_minutes"), intOrNull(rs, "rate_pct"), intOrNull(rs, "amount_yen"),
            rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class), rs.getString("verification"),
            rs.getString("note"));

    private static final String WAGE_COLUMNS = """
            SELECT w.id, w.prefecture_code, p.name_en AS prefecture_name, w.effective_from, w.hourly_yen,
                   w.fiscal_year, w.source_url, w.verified_on, w.verification, w.note
            FROM work_min_wages w
            JOIN prefectures p ON p.code = w.prefecture_code""";

    private static final RowMapper<WageRow> WAGE = (rs, i) -> new WageRow(rs.getLong("id"),
            rs.getString("prefecture_code"), rs.getString("prefecture_name"),
            rs.getObject("effective_from", LocalDate.class), rs.getInt("hourly_yen"), intOrNull(rs, "fiscal_year"),
            rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class), rs.getString("verification"),
            rs.getString("note"));

    private static final String THRESHOLD_COLUMNS = """
            SELECT id, code, tax_year, amount_yen, applies_to, label, source_url, verified_on, verification, note
            FROM work_income_thresholds""";

    private static final RowMapper<ThresholdRow> THRESHOLD = (rs, i) -> new ThresholdRow(rs.getLong("id"),
            rs.getString("code"), rs.getInt("tax_year"), rs.getLong("amount_yen"), rs.getString("applies_to"),
            rs.getString("label"), rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class),
            rs.getString("verification"), rs.getString("note"));

    private final JdbcTemplate jdbc;

    WorkRuleAdminRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- rule versions

    List<RuleRow> ruleVersions() {
        return jdbc.query(RULE_COLUMNS + " ORDER BY rule_code, effective_from", RULE);
    }

    Optional<RuleRow> ruleVersion(long id) {
        return jdbc.query(RULE_COLUMNS + " WHERE id = ?", RULE, id).stream().findFirst();
    }

    /** Every version of the code locked FOR UPDATE; how many there were. */
    int lockRuleCode(String code) {
        return jdbc.query("SELECT id FROM work_rule_versions WHERE rule_code = ? FOR UPDATE",
                (rs, i) -> rs.getLong(1), code).size();
    }

    /** The versions of one code, oldest first (read after {@link #lockRuleCode}). */
    List<RuleRow> ruleVersionsOf(String code) {
        return jdbc.query(RULE_COLUMNS + " WHERE rule_code = ? ORDER BY effective_from", RULE, code);
    }

    /** The open version (and one ending after {@code from}) ends on {@code from} (exclusive). */
    void closeRuleVersions(String code, LocalDate from) {
        jdbc.update("""
                UPDATE work_rule_versions SET effective_to = ?
                WHERE rule_code = ? AND effective_from < ? AND (effective_to IS NULL OR effective_to > ?)""",
                from, code, from, from);
    }

    long insertRuleVersion(String code, LocalDate from, Integer limitMinutes, Integer ratePct, Integer amountYen,
                           Source source) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_rule_versions (rule_code, effective_from, effective_to, limit_minutes, rate_pct,
                        amount_yen, source_url, verified_on, verification, note)
                    VALUES (?, ?, NULL, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setObject(2, from);
            setInt(ps, 3, limitMinutes);
            setInt(ps, 4, ratePct);
            setInt(ps, 5, amountYen);
            setSource(ps, 6, source);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    void updateRuleVersion(long id, Integer limitMinutes, Integer ratePct, Integer amountYen, Source source) {
        jdbc.update("""
                UPDATE work_rule_versions SET limit_minutes = ?, rate_pct = ?, amount_yen = ?, source_url = ?,
                    verified_on = ?, verification = ?, note = ?
                WHERE id = ?""", limitMinutes, ratePct, amountYen, source.sourceUrl(), source.verifiedOn(),
                source.verification(), source.note(), id);
    }

    void deleteRuleVersion(long id) {
        jdbc.update("DELETE FROM work_rule_versions WHERE id = ?", id);
    }

    void reopenRuleVersion(long id) {
        jdbc.update("UPDATE work_rule_versions SET effective_to = NULL WHERE id = ?", id);
    }

    // ---------------------------------------------------------------- minimum wages

    List<Prefecture> prefectures() {
        return jdbc.query("SELECT code, name_en FROM prefectures ORDER BY code",
                (rs, i) -> new Prefecture(rs.getString(1), rs.getString(2)));
    }

    boolean prefectureExists(String code) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM prefectures WHERE code = ?", Integer.class, code);
        return n != null && n > 0;
    }

    /** Every row, or one prefecture's, by prefecture then newest first. */
    List<WageRow> minWages(String prefectureCode) {
        if (prefectureCode == null) {
            return jdbc.query(WAGE_COLUMNS + " ORDER BY w.prefecture_code, w.effective_from DESC", WAGE);
        }
        return jdbc.query(WAGE_COLUMNS + " WHERE w.prefecture_code = ? ORDER BY w.effective_from DESC", WAGE,
                prefectureCode);
    }

    Optional<WageRow> minWage(long id) {
        return jdbc.query(WAGE_COLUMNS + " WHERE w.id = ?", WAGE, id).stream().findFirst();
    }

    /** The rows of the prefecture locked FOR UPDATE. */
    void lockPrefectureWages(String prefectureCode) {
        jdbc.query("SELECT id FROM work_min_wages WHERE prefecture_code = ? FOR UPDATE", (rs, i) -> rs.getLong(1),
                prefectureCode);
    }

    /** Another row of the prefecture starting on that date. */
    boolean wageExists(String prefectureCode, LocalDate from, Long exceptId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_min_wages WHERE prefecture_code = ? AND effective_from = ? AND id <> ?""",
                Integer.class, prefectureCode, from, exceptId == null ? -1L : exceptId);
        return n != null && n > 0;
    }

    long insertMinWage(String prefectureCode, LocalDate from, int hourlyYen, Integer fiscalYear, Source source) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_min_wages (prefecture_code, effective_from, hourly_yen, fiscal_year, source_url,
                        verified_on, verification, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, prefectureCode);
            ps.setObject(2, from);
            ps.setInt(3, hourlyYen);
            setInt(ps, 4, fiscalYear);
            setSource(ps, 5, source);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    void updateMinWage(long id, String prefectureCode, LocalDate from, int hourlyYen, Integer fiscalYear,
                       Source source) {
        jdbc.update("""
                UPDATE work_min_wages SET prefecture_code = ?, effective_from = ?, hourly_yen = ?, fiscal_year = ?,
                    source_url = ?, verified_on = ?, verification = ?, note = ?
                WHERE id = ?""", prefectureCode, from, hourlyYen, fiscalYear, source.sourceUrl(),
                source.verifiedOn(), source.verification(), source.note(), id);
    }

    void deleteMinWage(long id) {
        jdbc.update("DELETE FROM work_min_wages WHERE id = ?", id);
    }

    // ---------------------------------------------------------------- income thresholds

    List<ThresholdRow> thresholds() {
        return jdbc.query(THRESHOLD_COLUMNS + " ORDER BY code, tax_year DESC", THRESHOLD);
    }

    Optional<ThresholdRow> threshold(long id) {
        return jdbc.query(THRESHOLD_COLUMNS + " WHERE id = ?", THRESHOLD, id).stream().findFirst();
    }

    void lockThresholdCode(String code) {
        jdbc.query("SELECT id FROM work_income_thresholds WHERE code = ? FOR UPDATE", (rs, i) -> rs.getLong(1), code);
    }

    boolean thresholdExists(String code, int taxYear, Long exceptId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_income_thresholds WHERE code = ? AND tax_year = ? AND id <> ?""",
                Integer.class, code, taxYear, exceptId == null ? -1L : exceptId);
        return n != null && n > 0;
    }

    long insertThreshold(String code, int taxYear, long amountYen, String appliesTo, String label, Source source) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_income_thresholds (code, tax_year, amount_yen, applies_to, label, source_url,
                        verified_on, verification, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setInt(2, taxYear);
            ps.setLong(3, amountYen);
            ps.setString(4, appliesTo);
            ps.setString(5, label);
            setSource(ps, 6, source);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    void updateThreshold(long id, String code, int taxYear, long amountYen, String appliesTo, String label,
                         Source source) {
        jdbc.update("""
                UPDATE work_income_thresholds SET code = ?, tax_year = ?, amount_yen = ?, applies_to = ?, label = ?,
                    source_url = ?, verified_on = ?, verification = ?, note = ?
                WHERE id = ?""", code, taxYear, amountYen, appliesTo, label, source.sourceUrl(), source.verifiedOn(),
                source.verification(), source.note(), id);
    }

    void deleteThreshold(long id) {
        jdbc.update("DELETE FROM work_income_thresholds WHERE id = ?", id);
    }

    // ---------------------------------------------------------------- helpers

    private static void setSource(PreparedStatement ps, int first, Source source) throws SQLException {
        ps.setString(first, source.sourceUrl());
        ps.setObject(first + 1, source.verifiedOn(), Types.DATE);
        ps.setString(first + 2, source.verification());
        ps.setString(first + 3, source.note());
    }

    private static void setInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static Integer intOrNull(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
