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
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Block K5 of the database refactor (docs/database/rut-gon-50-bang), migration V39: {@code place_categories.osm_tags}
 * (JSON) takes over {@code category_osm_tags}; {@code activity_logs} (with {@code history_detail}) takes over
 * {@code place_history}, {@code place_merges} and {@code duplicate_dismissals}. Expand only: the four old tables stay
 * for the code deployed before K5 and are dropped by V53.
 * <p>
 * Runs Flyway on a fresh random schema of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as {@link K4MergeMigrationFlowTest}): up to V38, rows in the old tables
 * ({@code src/test/resources/migration-trials/K5/seed-v38.sql}), then V39 (an explicit target), the checks of
 * {@code checks-v39.sql}, the copy block once more (idempotent), the new CHECKs, what happens before the contract step
 * ({@code after-v39.sql}: writes of the code before K5 and of the K5 code, then the old daily purge) and the contract
 * step. The fixtures name the old tables on purpose (DECISIONS G8). The schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K5PlaceLogMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K5");
    private static final Path V39 = Path.of("src", "main", "resources", "db", "migration",
            "V39__place_history_into_activity_logs_and_osm_tags_json.sql");
    private static final Path CONTRACT = Path.of("src", "main", "resources", "db", "migration",
            "V53__drop_old_place_history_tables.sql");
    private static final List<String> OLD_TABLES = List.of("category_osm_tags", "place_merges",
            "duplicate_dismissals", "place_history", "k5_place_events", "k5_twins");
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;
    /** MySQL "Subquery returns more than 1 row": how the guard of the contract stops the script. */
    private static final int GUARD_FAILED = 1242;
    /** A fingerprint of every log row (id, history, text, time), to show that a second copy changes nothing. */
    private static final String LOGS_FINGERPRINT = "SELECT CONCAT(COUNT(*), '/', "
            + "SUM(CRC32(CONCAT_WS('|', id, history_detail, description, created_at)))) FROM activity_logs";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v39CopiesThePlaceHistoryAndTheContractStepCatchesUpAfterAnOldPurge() throws Exception {
        onFreshSchema("asvsj_k5_mig_", "38", db -> {
            String schema = db.queryForObject("SELECT DATABASE()", String.class);
            // (a) At V38: the old tables filled with every edge case
            for (String statement : statements(FIXTURES.resolve("seed-v38.sql"))) {
                db.execute(statement);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM place_history")).isEqualTo(732);
            assertThat(count(db, "SELECT COUNT(*) FROM duplicate_dismissals")).isEqualTo(3);
            assertThat(count(db, "SELECT COUNT(*) FROM place_merges")).isEqualTo(2);
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs")).isEqualTo(220);

            // (b) V39 only, and the history says so
            Flyway v39 = flyway(schema, "39");
            MigrateResult result = v39.migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(v39.info().current().getVersion().getVersion()).isEqualTo("39");
            assertThat(db.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '39'",
                    Boolean.class)).isTrue();
            assertThat(count(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                    + "AND table_name IN ('k5_place_events', 'k5_twins')")).isZero();

            // (c) Every check of checks-v39.sql answers 1; 217 log rows received their history, 521 rows were rebuilt
            List<String> checks = statements(FIXTURES.resolve("checks-v39.sql"));
            assertThat(checks).hasSize(19);
            for (String check : checks) {
                Map<String, Object> row = db.queryForMap(check);
                Object ok = row.get("ok");
                assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                        .isEqualTo(1);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs")).isEqualTo(741);
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE history_detail IS NOT NULL")).isEqualTo(738);

            // (d) The copy block run once more (as the contract does) adds and changes nothing
            String before = db.queryForObject(LOGS_FINGERPRINT, String.class);
            List<String> v39Statements = statements(V39);
            int copyStart = v39Statements.indexOf("DROP TABLE IF EXISTS k5_place_events");
            assertThat(copyStart).isPositive();
            for (String statement : v39Statements.subList(copyStart, v39Statements.size())) {
                db.execute(statement);
            }
            assertThat(db.queryForObject(LOGS_FINGERPRINT, String.class)).isEqualTo(before);

            // (e) The new CHECKs
            newChecks(db);

            // (f) Before the contract step: the code of before K5 and the K5 code both write, then the old daily purge
            // deletes three copied place rows; the guard alone (read only) now stops with 1242
            for (String statement : statements(FIXTURES.resolve("after-v39.sql"))) {
                db.execute(statement);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs")).isEqualTo(743);
            List<String> contract = statements(CONTRACT);
            String guard = contract.stream().filter(s -> s.contains("'K5 checks passed'")).findFirst().orElseThrow();
            assertThat(errorCode(catchThrowable(() -> db.queryForList(guard)))).isEqualTo(GUARD_FAILED);

            // (g) The contract step: catch-up copy (the purged rows come back), the guard passes, the tables go
            for (String statement : contract) {
                if (statement.equals(guard)) {
                    assertThat(db.queryForObject(statement, String.class)).isEqualTo("K5 checks passed");
                } else {
                    db.execute(statement);
                }
            }
            assertThat(count(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                    + "AND table_name IN ('" + String.join("', '", OLD_TABLES) + "')")).isZero();
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs")).isEqualTo(748);
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE history_detail IS NOT NULL")).isEqualTo(745);
            // what the old purge deleted is back, once
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE target_id = 1005 AND action = 'PLACE_REMOVED' "
                    + "AND history_detail->>'$.reason' = 'Không còn tồn tại'")).isEqualTo(1);
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED' "
                    + "AND target_id IN (1014, 1015) AND history_detail IS NOT NULL")).isEqualTo(2);
            // the old code's edit paired with its log row (one second later); its OSM place copied as a new row
            assertThat(db.queryForObject("SELECT history_detail->>'$.changes[0].to' FROM activity_logs "
                    + "WHERE description = 'old code edit'", String.class)).isEqualTo("Z");
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE target_id = 1003 AND action = 'PLACE_CREATED'"))
                    .isEqualTo(2);
            // the old code's "Không trùng": its log row on 1004 received the history, 1005 got its own row
            assertThat(db.queryForObject("SELECT history_detail = JSON_OBJECT('otherPlaceId', 1005) FROM activity_logs "
                    + "WHERE description = 'old code dismiss'", Boolean.class)).isTrue();
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED' "
                    + "AND target_id = 1005 AND history_detail = JSON_OBJECT('otherPlaceId', 1004)")).isEqualTo(1);
            // the K5 code's own rows are as written
            assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE description IN ('new code close', "
                    + "'new code dismiss') AND new_value->>'$.copiedFrom' IS NULL AND history_detail IS NOT NULL"))
                    .isEqualTo(3);
            // the readers of the K5 code still answer: categories of tags (case ignored), the history of a place
            assertThat(db.queryForObject("""
                    SELECT c.id FROM place_categories c,
                         JSON_TABLE(c.osm_tags, '$[*]' COLUMNS (osm_tag VARCHAR(80) CHARACTER SET utf8mb4
                                                                COLLATE utf8mb4_0900_ai_ci PATH '$')) t
                    WHERE t.osm_tag IN ('SHOP=Bakery') ORDER BY c.sort_order, c.id LIMIT 1""", String.class))
                    .isEqualTo("food");
            assertThat(db.queryForList("""
                    SELECT action FROM activity_logs WHERE target_type = 'PLACE' AND target_id = 1006
                      AND history_detail IS NOT NULL ORDER BY created_at DESC, id DESC""", String.class))
                    .containsExactly("PLACE_DUPLICATE_DISMISSED", "PLACE_REPORTS_DISMISSED", "PLACE_REPORTS_RESOLVED",
                            "PLACE_REOPENED", "PLACE_CLOSED");
        });
    }

    /** ck_log_history and ck_pcat_osm_tags refuse what the code never writes and accept what it does. */
    private static void newChecks(JdbcTemplate db) {
        String log = "INSERT INTO activity_logs (action, target_type, target_id, history_detail, description) "
                + "VALUES ('K5_CHECK', ?, ?, ?, 'k5 check')";
        assertCheck(db, "ck_log_history", log, "USER", 1, "{}");                 // only a place has a history
        assertCheck(db, "ck_log_history", log, "PLACE", null, "{}");             // of one place
        assertCheck(db, "ck_log_history", log, "PLACE", 1, "[1, 2]");            // an object
        assertCheck(db, "ck_log_history", log, "PLACE", 1, "\"text\"");
        assertCheck(db, "ck_log_history", log, null, 1, "{}");
        db.update(log, "PLACE", 1, "{\"via\": \"AUTO\"}");
        db.update(log, "USER", 1, null);
        db.update(log, null, null, null);
        assertThat(count(db, "SELECT COUNT(*) FROM activity_logs WHERE action = 'K5_CHECK'")).isEqualTo(3);
        db.update("DELETE FROM activity_logs WHERE action = 'K5_CHECK'");

        String tags = "UPDATE place_categories SET osm_tags = ? WHERE id = 'other'";
        assertCheck(db, "ck_pcat_osm_tags", tags, "[\"Shop=Bakery\"]");          // lower case only
        assertCheck(db, "ck_pcat_osm_tags", tags, "[\"shop=bakery\", \"shop=bakery\"]");   // each tag once
        assertCheck(db, "ck_pcat_osm_tags", tags, "{\"shop\": \"bakery\"}");     // a list
        assertCheck(db, "ck_pcat_osm_tags", tags, "[\"shop\"]");                 // key=value
        assertCheck(db, "ck_pcat_osm_tags", tags, "[1]");
        assertCheck(db, "ck_pcat_osm_tags", tags, "[\"shop=" + "x".repeat(80) + "\"]");     // at most 80 characters
        for (String accepted : new String[] {"[]", "[\"shop=test_k5\", \"amenity=k5:x.y-z\"]", null}) {
            db.update(tags, accepted);
        }
        assertThat(db.queryForObject("SELECT osm_tags IS NULL FROM place_categories WHERE id = 'other'", Boolean.class))
                .isTrue();
    }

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
                    // the seed sets it for its session; a pooled connection goes back with the default
                    try (var reset = connection.createStatement()) {
                        reset.execute("SET SESSION cte_max_recursion_depth = DEFAULT");
                    }
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    /** The statement is refused by the CHECK {@code check} (MySQL 3819 naming it). */
    private static void assertCheck(JdbcTemplate db, String check, String sql, Object... args) {
        Throwable failure = catchThrowable(() -> db.update(sql, args));
        assertThat(errorCode(failure)).as("%s %s", sql, Arrays.toString(args)).isEqualTo(CHECK_VIOLATED);
        assertThat(failure).as("%s %s", sql, Arrays.toString(args)).hasMessageContaining(check);
    }

    private static int errorCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e.getErrorCode();
            }
        }
        return -1;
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

    private static long count(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Long.class);
    }
}
