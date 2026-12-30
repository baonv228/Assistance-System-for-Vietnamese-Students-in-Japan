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
 * Block K6, independent tester: the copy of V40 on edge rows that {@link K6UsageCountersMigrationFlowTest} does not
 * hold ({@code src/test/resources/migration-trials/K6/tester-edges-v39.sql}): SMALLINT and INT at their ends, an id
 * above the INT range, server amounts at the INT cap (.49 / .50 / above), fractions and negatives, service names equal
 * to a member counter only when case or accents are ignored (left out), one with a trailing space (kept: the column is
 * NO PAD), lowercase, emoji and 40-character names (kept as typed). Then a second Flyway run that does nothing. A fresh
 * random schema of the local test server, dropped at the end, through the DataSource the asvsj_test flow tests share.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K6UsageCountersCopyEdgesTesterFlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K6",
            "tester-edges-v39.sql");
    private static final Path CHECKS = Path.of("src", "test", "resources", "migration-trials", "K6",
            "tester-edges-checks-v40.sql");
    private static final String ALL_ROWS = "SELECT CONCAT(usage_date, ' ', owner_key, ' ', IFNULL(user_id, '-'), ' ', "
            + "counter, '=', amount) FROM usage_counters";
    private static final String INT_MAX = "2147483647";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v40CopiesTheEdgeRowsAsTheRulesSay() throws Exception {
        onFreshSchema("asvsj_k6t_edge_", "39", db -> {
            String schema = db.queryForObject("SELECT DATABASE()", String.class);
            for (String statement : statements(FIXTURE)) {
                db.execute(statement);
            }
            Flyway v40 = flyway(schema, "40");
            MigrateResult result = v40.migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(v40.info().current().getVersion().getVersion()).isEqualTo("40");

            assertThat(db.queryForList(ALL_ROWS, String.class)).containsExactlyInAnyOrder(
                    // SMALLINT max on a leap day, each counter and the lock row
                    "2024-02-29 711 711 DAY=0",
                    "2024-02-29 711 711 PINS=32767",
                    "2024-02-29 711 711 POSTS=32767",
                    "2024-02-29 711 711 VIDEOS=32767",
                    // SMALLINT min left out, the video kept; INT max questions
                    "2026-12-15 711 711 DAY=0",
                    "2026-12-15 711 711 VIDEOS=1",
                    "2026-12-15 711 711 ASSISTANT_QUESTIONS=" + INT_MAX,
                    // a negative question left out next to a document kept
                    "2026-12-16 711 711 ASSISTANT_DOCUMENTS=1",
                    // the deleted account: its lock row and its assistant counter (V40 copies every row)
                    "2026-12-15 712 712 DAY=0",
                    "2026-12-15 712 712 ASSISTANT_DOCUMENTS=3",
                    // an id above the INT range; its 0/0 assistant row makes nothing
                    "2026-12-15 5000000000 5000000000 DAY=0",
                    "2026-12-15 5000000000 5000000000 POSTS=1",
                    // server rows: rounded half up, capped at INT max, names kept as typed
                    "2026-12-15 0 - A_249=" + INT_MAX,
                    "2026-12-15 0 - A_250=" + INT_MAX,
                    "2026-12-15 0 - A_OVER=" + INT_MAX,
                    "2026-12-15 0 - A_HALF=1",
                    "2026-12-15 0 - A_151=2",
                    "2026-12-15 0 - POSTS =4",
                    "2026-12-15 0 - gemini_generate=7",
                    "2026-12-15 0 - X😀=8",
                    "2026-12-15 0 - " + "L".repeat(40) + "=9");

            // the name with a trailing space is its own server counter, never the member counter POSTS
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM usage_counters WHERE owner_key = 0 AND counter = 'POSTS'""", Integer.class))
                    .as("NO PAD: 'POSTS' is not 'POSTS '").isZero();
            assertThat(db.queryForObject("""
                    SELECT HEX(counter) FROM usage_counters WHERE owner_key = 0 AND counter = 'POSTS '""", String.class))
                    .isEqualTo("504F53545320");
            // the old tables are unchanged (expand only) and every old member row has its DAY row; the old tables are
            // named only in the fixture (DECISIONS G8)
            List<String> checks = statements(CHECKS);
            assertThat(checks).hasSize(2);
            for (String check : checks) {
                Map<String, Object> row = db.queryForMap(check);
                Object ok = row.get("ok");
                assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                        .isEqualTo(1);
            }
            // every row keeps the owner rule: a member row is its member's, a server row is 0 / NULL
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM usage_counters
                    WHERE owner_key <> IFNULL(user_id, 0) OR amount < 0""", Integer.class)).isZero();

            // a second run does nothing and the history validates
            Flyway latest = flyway(schema, "latest");
            latest.migrate();
            Flyway again = flyway(schema, "latest");
            assertThat(again.migrate().migrationsExecuted).isZero();
            assertThat(again.validateWithResult().validationSuccessful).isTrue();
            // V54 took away the assistant's counters of the deleted account (712), nothing else
            assertThat(db.queryForObject("SELECT COUNT(*) FROM usage_counters", Integer.class)).isEqualTo(20);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM usage_counters WHERE user_id = 712 "
                    + "AND counter LIKE 'ASSISTANT%'", Integer.class)).isZero();
        });
    }

    // ---------------------------------------------------------------- helpers (as K6UsageCountersMigrationFlowTest)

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

    private static List<String> statements(Path file) {
        try {
            String sql = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .filter(line -> !line.strip().startsWith("--"))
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
