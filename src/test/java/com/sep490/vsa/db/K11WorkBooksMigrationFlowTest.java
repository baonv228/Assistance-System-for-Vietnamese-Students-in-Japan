package com.sep490.vsa.db;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V48 (block K11) on a database whose "Sổ làm thêm" is in use: settings, vacations and reminder marks into
 * {@code work_books}, templates into their place, the three tables of figures into {@code work_rules}; V59 then drops
 * the seven old tables and nothing copied changes.
 * <p>
 * Runs on a fresh random schema of the local test server; the schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K11WorkBooksMigrationFlowTest {

    private static final String BOOKS = """
            SELECT CONCAT_WS(' ', user_id, alerts_enabled, IFNULL(last_alert_on, '-'), last_item_id,
                             IFNULL(tax_settings->>'$.residency', '-'), DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s'))
            FROM work_books WHERE user_id < 910 ORDER BY user_id""";
    /** Every new row, to see that V59 changes none of them. */
    private static final String FINGERPRINT = """
            SELECT CONCAT((SELECT GROUP_CONCAT(MD5(CONCAT_WS('|', user_id, alerts_enabled, last_alert_on, tax_settings,
                               vacations, alert_marks, last_item_id, updated_at)) ORDER BY user_id) FROM work_books),
                          (SELECT GROUP_CONCAT(MD5(CONCAT_WS('|', id, templates, updated_at)) ORDER BY id) FROM work_places),
                          (SELECT MD5(GROUP_CONCAT(CONCAT_WS('|', id, rule_code, prefecture_code, effective_from, effective_to,
                               year, limit_minutes, rate_pct, amount_yen, applies_to, label, updated_at) ORDER BY id))
                           FROM work_rules))""";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void v48CopiesTheSevenTablesAndV59DropsThem() throws Exception {
        String schema = "asvsj_k11_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(schema, "47").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(schema);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    db.execute("SET SESSION group_concat_max_len = 16777216");
                    seed(db);
                    long rules = count(db, "work_rule_versions");
                    long wages = count(db, "work_min_wages");
                    long figures = count(db, "work_income_thresholds");
                    assertThat(wages).isGreaterThan(180);

                    assertThat(flyway(schema, "48").migrate().migrationsExecuted).isEqualTo(1);
                    books(db);
                    lists(db);
                    figures(db, rules, wages, figures);
                    refusals(db);

                    // V49–V59: the old tables go, every copied row stays as it is
                    String before = db.queryForObject(FINGERPRINT, String.class);
                    assertThat(flyway(schema, "59").migrate().migrationsExecuted).isEqualTo(11);
                    assertThat(db.queryForObject(FINGERPRINT, String.class)).isEqualTo(before);
                    assertThat(db.queryForList("SELECT table_name FROM information_schema.tables "
                            + "WHERE table_schema = DATABASE() AND table_name LIKE 'work\\_%' ORDER BY table_name",
                            String.class)).containsExactly("work_books", "work_pay_records", "work_place_wages",
                            "work_places", "work_rules", "work_shifts");
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    /**
     * 901 uses everything; 902 has one template and nothing else; 903 only a shift made from a template deleted since;
     * 904 only settings; 905 a vacation only; 906 deleted the account; 907 has a place and no more.
     */
    private static void seed(JdbcTemplate db) {
        for (int id = 901; id <= 907; id++) {
            db.update("INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) "
                    + "VALUES (?, ?, 'K11', 'USER', ?, TRUE)", id, "k11-" + id + "@test.local",
                    id == 906 ? "DELETED" : "ACTIVE");
            db.update("INSERT INTO work_places (id, user_id, name, category, color_index, updated_at) "
                    + "VALUES (?, ?, 'Quán \"K11\" \\\\ ăn', 'KONBINI', 0, '2026-12-01 01:02:03')", id * 10, id);
        }
        db.update("INSERT INTO work_places (id, user_id, name, category, color_index) "
                + "VALUES (9011, 901, 'Chỗ thứ hai', 'KONBINI', 1)");
        db.update("INSERT INTO work_member_settings (user_id, alerts_enabled, last_alert_on, calendar_token_hash, "
                + "updated_at, tax_settings) VALUES (901, FALSE, '2026-12-20', REPEAT('a', 64), '2026-12-21 04:05:06', "
                + "'{\"residency\": \"RESIDENT\"}'), (904, TRUE, NULL, NULL, '2026-12-22 00:00:00', NULL)");
        db.update("INSERT INTO work_vacations (id, user_id, name, start_date, end_date, note) VALUES "
                + "(41, 901, 'Nghỉ \"xuân\" \\\\ 春休み', '2027-02-01', '2027-03-31', NULL), "
                + "(42, 901, 'Nghỉ hè 😀', '2026-07-20', '2026-09-20', 'ghi chú\nhai dòng'), "
                + "(43, 905, 'Nghỉ đông', '2026-12-24', '2027-01-05', ''), "
                + "(44, 906, 'Đã xóa', '2026-12-24', '2027-01-05', NULL)");
        db.update("INSERT INTO work_alert_marks (user_id, kind, period_start, severity, notified_at) VALUES "
                + "(901, 'PENDING', '2026-12-14', 'INFO', '2026-12-15 00:00:00'), "
                + "(901, 'LIMIT', '2026-12-14', 'LIMIT_EXCEEDED', '2026-12-14 15:30:59')");
        db.update("INSERT INTO work_shift_templates (id, user_id, work_place_id, name, weekdays, start_time, end_time, "
                + "break_minutes, night_break_minutes, active) VALUES "
                + "(71, 901, 9010, 'Ca \"tối\"', 5, '22:00:00', '05:00:00', 60, 30, TRUE), "
                + "(72, 901, 9011, NULL, 127, '09:00:00', '13:30:00', 0, NULL, FALSE), "
                + "(73, 902, 9020, 'Sáng', 1, '00:00:00', '23:59:00', 1440, 0, TRUE), "
                + "(74, 901, 9010, 'Chiều', 64, '13:00:00', '17:00:00', 15, NULL, TRUE)");
        db.update("INSERT INTO work_shifts (user_id, work_place_id, status, planned_start_at, planned_end_at, "
                + "planned_break_minutes, template_id) VALUES "
                + "(901, 9010, 'PLANNED', '2026-12-14 22:00:00', '2026-12-15 05:00:00', 60, 71), "
                + "(903, 9030, 'PLANNED', '2026-12-14 09:00:00', '2026-12-14 12:00:00', 0, 99)");
        // written before the maintenance window: V59 stops when a row is newer than the start of V48
        db.update("UPDATE work_vacations SET updated_at = '2026-12-10 00:00:00'");
        db.update("UPDATE work_shift_templates SET updated_at = '2026-12-10 00:00:00'");
    }

    private static void books(JdbcTemplate db) {
        List<String> books = db.queryForList(BOOKS, String.class);
        assertThat(books).hasSize(5);
        // last_item_id: the highest number of a vacation or a template, also of one an old shift still names
        assertThat(books.get(0)).isEqualTo("901 0 2026-12-20 74 RESIDENT 2026-12-21 04:05:06");
        assertThat(books.get(1)).startsWith("902 1 - 73 - ");
        assertThat(books.get(2)).startsWith("903 1 - 99 - ");
        assertThat(books.get(3)).isEqualTo("904 1 - 0 - 2026-12-22 00:00:00");
        assertThat(books.get(4)).startsWith("905 1 - 43 - ");
    }

    private void lists(JdbcTemplate db) throws Exception {
        assertThat(json.readTree(db.queryForObject("SELECT vacations FROM work_books WHERE user_id = 901", String.class)))
                .isEqualTo(json.readTree("""
                        [{"id": 42, "name": "Nghỉ hè 😀", "startDate": "2026-07-20", "endDate": "2026-09-20",
                          "note": "ghi chú\\nhai dòng"},
                         {"id": 41, "name": "Nghỉ \\"xuân\\" \\\\ 春休み", "startDate": "2027-02-01",
                          "endDate": "2027-03-31", "note": null}]"""));
        assertThat(json.readTree(db.queryForObject("SELECT alert_marks FROM work_books WHERE user_id = 901", String.class)))
                .isEqualTo(json.readTree("""
                        [{"kind": "LIMIT", "periodStart": "2026-12-14", "severity": "LIMIT_EXCEEDED",
                          "notifiedAt": "2026-12-14T15:30:59Z"},
                         {"kind": "PENDING", "periodStart": "2026-12-14", "severity": "INFO",
                          "notifiedAt": "2026-12-15T00:00:00Z"}]"""));
        assertThat(json.readTree(db.queryForObject("SELECT templates FROM work_places WHERE id = 9010", String.class)))
                .isEqualTo(json.readTree("""
                        [{"id": 71, "name": "Ca \\"tối\\"", "weekdays": 5, "startTime": "22:00", "endTime": "05:00",
                          "breakMinutes": 60, "nightBreakMinutes": 30, "active": true},
                         {"id": 74, "name": "Chiều", "weekdays": 64, "startTime": "13:00", "endTime": "17:00",
                          "breakMinutes": 15, "nightBreakMinutes": null, "active": true}]"""));
        assertThat(json.readTree(db.queryForObject("SELECT templates FROM work_places WHERE id = 9011", String.class)))
                .isEqualTo(json.readTree("""
                        [{"id": 72, "name": null, "weekdays": 127, "startTime": "09:00", "endTime": "13:30",
                          "breakMinutes": 0, "nightBreakMinutes": null, "active": false}]"""));
        // NULL where there is nothing; the place keeps the time of its own last change
        assertThat(db.queryForObject("SELECT COUNT(*) FROM work_books WHERE user_id IN (902, 903, 904) "
                + "AND vacations IS NULL AND alert_marks IS NULL AND tax_settings IS NULL", Integer.class)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM work_places WHERE id IN (9030, 9040, 9050, 9060, 9070) "
                + "AND templates IS NULL", Integer.class)).isEqualTo(5);
        assertThat(db.queryForObject("SELECT DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s') FROM work_places "
                + "WHERE id = 9010", String.class)).isEqualTo("2026-12-01 01:02:03");
    }

    private static void figures(JdbcTemplate db, long rules, long wages, long figures) {
        assertThat(count(db, "work_rules")).isEqualTo(rules + wages + figures);
        assertThat(db.queryForObject("SELECT MIN(id) FROM work_rules", Long.class)).isEqualTo(1001L);
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM work_rule_versions v JOIN work_rules r ON r.rule_code = v.rule_code
                  AND r.effective_from = v.effective_from AND r.prefecture_code IS NULL AND r.applies_to IS NULL
                WHERE r.effective_to <=> v.effective_to AND r.limit_minutes <=> v.limit_minutes
                  AND r.rate_pct <=> v.rate_pct AND r.amount_yen <=> v.amount_yen AND r.source_url = v.source_url
                  AND r.verified_on <=> v.verified_on AND r.verification = v.verification AND r.note <=> v.note""",
                Long.class)).isEqualTo(rules);
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM work_min_wages v JOIN work_rules r ON r.rule_code = 'MIN_WAGE'
                  AND r.prefecture_code = v.prefecture_code AND r.effective_from = v.effective_from
                WHERE r.amount_yen = v.hourly_yen AND r.year <=> v.fiscal_year AND r.source_url = v.source_url
                  AND r.verified_on <=> v.verified_on AND r.verification = v.verification AND r.note <=> v.note""",
                Long.class)).isEqualTo(wages);
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM work_income_thresholds v JOIN work_rules r ON r.rule_code = v.code
                  AND r.year = v.tax_year AND r.applies_to = v.applies_to
                WHERE r.amount_yen = v.amount_yen AND r.label = v.label AND r.effective_from = MAKEDATE(v.tax_year, 1)
                  AND r.effective_to = MAKEDATE(v.tax_year + 1, 1) AND r.source_url = v.source_url
                  AND r.verified_on <=> v.verified_on AND r.verification = v.verification AND r.note <=> v.note""",
                Long.class)).isEqualTo(figures);
    }

    /** The checks of the new columns: what the application never writes. */
    private static void refusals(JdbcTemplate db) {
        Map<String, List<String>> refused = Map.of(
                "ck_wb_vacations", List.of(
                        "UPDATE work_books SET vacations = '{}' WHERE user_id = 904",
                        "UPDATE work_books SET vacations = '[{\"id\": 1, \"name\": \"\", \"startDate\": \"2026-01-01\", "
                                + "\"endDate\": \"2026-01-02\", \"note\": null}]' WHERE user_id = 904",
                        "UPDATE work_books SET vacations = '[{\"id\": 1, \"name\": \"A\", \"startDate\": \"01/01/2026\", "
                                + "\"endDate\": \"2026-01-02\", \"note\": null}]' WHERE user_id = 904",
                        "UPDATE work_books SET vacations = '[{\"id\": 1, \"name\": \"A\"}]' WHERE user_id = 904"),
                "ck_wb_alert_marks", List.of(
                        "UPDATE work_books SET alert_marks = '[{\"kind\": \"OTHER\", \"periodStart\": \"2026-01-01\", "
                                + "\"severity\": \"INFO\", \"notifiedAt\": \"2026-01-01T00:00:00Z\"}]' WHERE user_id = 904"),
                "ck_wp_templates", List.of(
                        "UPDATE work_places SET templates = '[{\"id\": 1, \"name\": null, \"weekdays\": 0, "
                                + "\"startTime\": \"09:00\", \"endTime\": \"10:00\", \"breakMinutes\": 0, "
                                + "\"nightBreakMinutes\": null, \"active\": true}]' WHERE id = 9070",
                        "UPDATE work_places SET templates = '[{\"id\": 1, \"name\": null, \"weekdays\": 1, "
                                + "\"startTime\": \"24:00\", \"endTime\": \"10:00\", \"breakMinutes\": 0, "
                                + "\"nightBreakMinutes\": null, \"active\": true}]' WHERE id = 9070",
                        "UPDATE work_places SET templates = '[{\"id\": 1, \"name\": null, \"weekdays\": 1, "
                                + "\"startTime\": \"09:00\", \"endTime\": \"10:00\", \"breakMinutes\": 0, "
                                + "\"nightBreakMinutes\": null, \"active\": 1}]' WHERE id = 9070"),
                "ck_wru_shape", List.of(
                        "INSERT INTO work_rules (rule_code, effective_from, amount_yen, source_url, verification) "
                                + "VALUES ('MIN_WAGE', '2030-01-01', 1100, 'https://a.jp', 'UNVERIFIED')",
                        "INSERT INTO work_rules (rule_code, effective_from, effective_to, year, amount_yen, applies_to, "
                                + "label, source_url, verification) VALUES ('K11', '2030-02-01', '2031-01-01', 2030, 1, "
                                + "'ALL', 'x', 'https://a.jp', 'UNVERIFIED')",
                        "INSERT INTO work_rules (rule_code, effective_from, year, source_url, verification) "
                                + "VALUES ('K11', '2030-01-01', 2030, 'https://a.jp', 'UNVERIFIED')"),
                "ck_wru_status", List.of(
                        "INSERT INTO work_rules (rule_code, effective_from, source_url, verification) "
                                + "VALUES ('K11', '2030-01-01', 'https://a.jp', 'VERIFIED')"));
        refused.forEach((check, statements) -> statements.forEach(sql -> assertThatThrownBy(() -> db.update(sql))
                .as(sql).isInstanceOf(DataAccessException.class).hasMessageContaining(check)));
        // one version per code, prefecture and start date, also for the rows without a prefecture
        db.update("INSERT INTO work_rules (rule_code, effective_from, source_url, verification) "
                + "VALUES ('K11', '2030-01-01', 'https://a.jp', 'UNVERIFIED')");
        assertThatThrownBy(() -> db.update("INSERT INTO work_rules (rule_code, effective_from, source_url, verification) "
                + "VALUES ('K11', '2030-01-01', 'https://b.jp', 'UNVERIFIED')"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_wru");
        db.update("DELETE FROM work_rules WHERE rule_code = 'K11'");
    }

    private static long count(JdbcTemplate db, String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }
}
