package com.sep490.vsa.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Block K6 of the database refactor (docs/database/rut-gon-50-bang, README 4.13), migration V40: {@code usage_counters}
 * takes over the three daily usage tables of before. Expand only: they stay for the code deployed before K6 and are
 * dropped by V54.
 * <p>
 * Runs Flyway on fresh random schemas of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as {@link K5PlaceLogMigrationFlowTest}): up to V39, rows in the old tables
 * ({@code src/test/resources/migration-trials/K6/seed-v39.sql}), then V40 (an explicit target), the checks of
 * {@code checks-v40.sql}, the rows V40 made one by one, the writes of both codes before the contract step
 * ({@code after-v40.sql}), the contract's catch-up twice (nothing changes the second time) and its drops. The old
 * tables are named only in those fixtures and in the contract file (DECISIONS G8). A second schema without old rows
 * gets an empty table. The schemas are dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K6UsageCountersMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K6");
    private static final Path CONTRACT = Path.of("src", "main", "resources", "db", "migration",
            "V54__drop_old_usage_tables.sql");
    /** Every row of usage_counters in one string, to show that a second catch-up changes nothing. */
    private static final String FINGERPRINT = "SELECT CONCAT(COUNT(*), '/', SUM(CRC32(CONCAT_WS('|', usage_date, "
            + "owner_key, IFNULL(user_id, '-'), counter, amount)))) FROM usage_counters";
    /** Every row as "date owner user counter=amount", in key order. */
    private static final String ALL_ROWS = "SELECT CONCAT(usage_date, ' ', owner_key, ' ', IFNULL(user_id, '-'), ' ', "
            + "counter, '=', amount) FROM usage_counters ORDER BY usage_date, owner_key, counter";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v40CopiesTheDailyCountersAndTheContractStepCatchesUp() throws Exception {
        onFreshSchema("asvsj_k6_mig_", "39", db -> {
            String schema = db.queryForObject("SELECT DATABASE()", String.class);
            // (a) At V39: the old tables filled with every edge case
            for (String statement : statements(FIXTURES.resolve("seed-v39.sql"))) {
                db.execute(statement);
            }

            // (b) V40 only, and the history says so
            Flyway v40 = flyway(schema, "40");
            MigrateResult result = v40.migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(v40.info().current().getVersion().getVersion()).isEqualTo("40");
            assertThat(db.queryForObject(
                    "SELECT CONCAT(success, ' ', description) FROM flyway_schema_history WHERE version = '40'",
                    String.class)).isEqualTo("1 usage counters");

            // (c) Every check of checks-v40.sql answers 1 (row by row against the old tables, which are unchanged)
            List<String> checks = statements(FIXTURES.resolve("checks-v40.sql"));
            assertThat(checks).hasSize(6);
            for (String check : checks) {
                Map<String, Object> row = db.queryForMap(check);
                Object ok = row.get("ok");
                assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                        .isEqualTo(1);
            }

            // (d) The rows themselves: one DAY row per old member row, counters above 0 only (the negative and the
            // zeros left out), both tables' counters of member 701 on 2026-12-15 (6 rows), server rows rounded and
            // capped, a service named like a member counter (any case) and those rounding to 0 left out
            assertThat(db.queryForList(ALL_ROWS, String.class)).containsExactly(
                    "2025-01-03 702 702 DAY=0",
                    "2025-01-03 702 702 VIDEOS=2",
                    "2026-12-14 705 705 ASSISTANT_DOCUMENTS=1",
                    "2026-12-14 705 705 ASSISTANT_QUESTIONS=2",
                    "2026-12-14 705 705 DAY=0",
                    "2026-12-14 705 705 POSTS=3",
                    "2026-12-15 0 - GEMINI_GENERATE=12",
                    "2026-12-15 0 - GSI_REVERSE_GEOCODE=1",
                    "2026-12-15 0 - HUGE=2147483647",
                    "2026-12-15 0 - OSM_PHOTON_SEARCH=3",
                    "2026-12-15 701 701 ASSISTANT_DOCUMENTS=5",
                    "2026-12-15 701 701 ASSISTANT_QUESTIONS=30",
                    "2026-12-15 701 701 DAY=0",
                    "2026-12-15 701 701 PINS=1",
                    "2026-12-15 701 701 POSTS=2",
                    "2026-12-15 701 701 VIDEOS=1",
                    "2026-12-15 702 702 DAY=0",
                    "2026-12-15 702 702 PINS=2",
                    "2026-12-15 703 703 ASSISTANT_QUESTIONS=4",
                    "2026-12-15 704 704 DAY=0",
                    "2026-12-15 704 704 POSTS=1",
                    "2026-12-16 0 - GEMINI_GENERATE=7",
                    "2026-12-16 701 701 DAY=0");

            // (e) Before the contract step both codes count (after-v40.sql); the catch-up of the contract takes the
            // larger side of each counter, twice without change, and never puts back the assistant counters of an
            // account the K6 code deleted
            for (String statement : statements(FIXTURES.resolve("after-v40.sql"))) {
                db.execute(statement);
            }
            List<String> contract = statements(CONTRACT);
            List<String> catchUp = contract.stream().filter(s -> s.startsWith("INSERT INTO usage_counters")).toList();
            List<String> drops = contract.stream().filter(s -> s.startsWith("DROP TABLE ")).toList();
            assertThat(catchUp).hasSize(2);
            assertThat(drops).hasSize(3);
            assertThat(1 + catchUp.size() + drops.size()).isEqualTo(contract.size());
            // section 0: the assistant's counters of deleted accounts go first: two of 705, deleted before V40, and the
            // one left here by the code of before for 701
            assertThat(contract.get(0)).startsWith("DELETE uc FROM usage_counters uc");
            db.update("INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) "
                    + "VALUES ('2026-12-18', 701, 701, 'ASSISTANT_QUESTIONS', 3)");
            assertThat(db.update(contract.get(0))).isEqualTo(3);
            catchUp.forEach(db::execute);
            String once = db.queryForObject(FINGERPRINT, String.class);
            catchUp.forEach(db::execute);
            assertThat(db.queryForObject(FINGERPRINT, String.class)).isEqualTo(once);
            assertThat(db.queryForList(ALL_ROWS, String.class)).contains(
                    "2026-12-15 0 - GEMINI_GENERATE=15",            // the old side was larger
                    "2026-12-15 701 701 POSTS=3",                   // counted on both sides: 3, not 4
                    "2026-12-17 0 - OSM_PHOTON_SEARCH=5",           // the new side was larger
                    "2026-12-17 702 702 ASSISTANT_QUESTIONS=4",     // only the code of before counted the day
                    "2026-12-17 702 702 DAY=0",
                    "2026-12-17 702 702 POSTS=1",
                    "2026-12-17 702 702 VIDEOS=1",
                    "2026-12-17 703 703 DAY=0",
                    "2026-12-17 703 703 POSTS=2");                  // only the K6 code counted it
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM usage_counters
                    WHERE user_id IN (701, 705) AND counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')""",
                    Integer.class)).isZero();
            assertThat(once).startsWith("26/");

            // (f) The drops: the three old tables go, usage_counters stays as it is; nothing is left to migrate
            List<String> dropped = drops.stream().map(s -> s.substring("DROP TABLE ".length()).strip()).toList();
            drops.forEach(db::execute);
            assertThat(tables(db, dropped)).isZero();
            assertThat(tables(db, List.of("usage_counters"))).isEqualTo(1);
            assertThat(db.queryForObject(FINGERPRINT, String.class)).isEqualTo(once);
            Flyway latest = flyway(schema, "53");       // V54 is what just ran by hand
            latest.migrate();
            assertThat(latest.validateWithResult().validationSuccessful).isTrue();
        });
    }

    @Test
    void aDatabaseWithoutOldRowsGetsAnEmptyTable() throws Exception {
        onFreshSchema("asvsj_k6_new_", "latest", db -> {
            assertThat(tables(db, List.of("usage_counters"))).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM usage_counters", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '40'",
                    Boolean.class)).isTrue();
            // the keys and constraints of README 4.13
            assertThat(db.queryForList("""
                    SELECT CONCAT(index_name, ':', GROUP_CONCAT(column_name ORDER BY seq_in_index))
                    FROM information_schema.statistics
                    WHERE table_schema = DATABASE() AND table_name = 'usage_counters'
                    GROUP BY index_name ORDER BY index_name""", String.class))
                    .containsExactly("idx_ucnt_user:user_id,counter,usage_date", "PRIMARY:usage_date,owner_key,counter");
            assertThat(db.queryForList("""
                    SELECT constraint_name FROM information_schema.table_constraints
                    WHERE table_schema = DATABASE() AND table_name = 'usage_counters' ORDER BY constraint_name""",
                    String.class)).containsExactly("ck_ucnt_amount", "ck_ucnt_member_counter", "ck_ucnt_owner",
                    "fk_ucnt_user", "PRIMARY");
            assertThat(db.queryForObject("""
                    SELECT delete_rule FROM information_schema.referential_constraints
                    WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_ucnt_user'""", String.class))
                    .isEqualTo("CASCADE");
            assertThat(db.queryForObject("""
                    SELECT table_collation FROM information_schema.tables
                    WHERE table_schema = DATABASE() AND table_name = 'usage_counters'""", String.class))
                    .isEqualTo("utf8mb4_0900_ai_ci");
        });
    }

    // ---------------------------------------------------------------- helpers

    /** Runs {@code body} on a connection whose current database is a new random schema migrated to {@code target}. */
    private void onFreshSchema(String prefix, String target, Consumer<JdbcTemplate> body) throws SQLException {
        String s = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, target).migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    body.accept(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private static int tables(JdbcTemplate db, List<String> names) {
        return db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                + "AND table_name IN ('" + String.join("', '", names) + "')", Integer.class);
    }

    /** The statements of an SQL file: comment lines and comments after a ";" dropped, split at ";". */
    private static List<String> statements(Path file) {
        try {
            String sql = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .filter(line -> !line.strip().startsWith("--"))
                    .map(line -> line.replaceFirst(";\\s+--\\s.*$", ";"))
                    .reduce("", (a, b) -> a + "\n" + b);
            return Arrays.stream(sql.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }
}
