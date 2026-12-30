package com.sep490.vsa.feature.interaction;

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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Block K8 of the database refactor (docs/database/rut-gon-50-bang, README 4.9), migration V42: {@code interactions}
 * takes over the likes, saves, ratings, guide progress, flash card marks and answers, "Chủ đề quan tâm" and chat blocks
 * of 15 tables. Expand only: the old tables stay and are dropped later by V56.
 * <p>
 * Runs Flyway on a fresh random schema of the local test server: up to V41, rows in the old tables
 * ({@code src/test/resources/migration-trials/K8/seed-v41.sql}: three kinds on one post by one member, a rating given
 * again, a "Bỏ đánh dấu" mark, a learned card with three answers, cards answered without a marks row, two answers in
 * the same millisecond, a hidden topic and "Khác" as interests, blocks both ways, and the exam's case: choices of blog
 * topics older code created after V41, which are not in the catalogue), then V42 alone, then every check of
 * {@code checks-v42.sql} and the exact rows. The old tables are named only in those fixtures (DECISIONS G8). The schema
 * is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_interactions_test_20261217?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/interactions-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class InteractionsMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K8");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v42CopiesEveryRowIntoInteractionsAndKeepsTheOldTables() throws Exception {
        String schema = "asvsj_k8_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(schema, "41").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(schema);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    statements("seed-v41.sql").forEach(db::execute);

                    // V42 alone, recorded as a success
                    Flyway v42 = flyway(schema, "42");
                    MigrateResult result = v42.migrate();
                    assertThat(result.migrationsExecuted).isEqualTo(1);
                    assertThat(v42.info().current().getVersion().getVersion()).isEqualTo("42");
                    assertThat(db.queryForObject("SELECT CONCAT(script, ' ', success) FROM flyway_schema_history "
                            + "WHERE version = '42'", String.class)).isEqualTo("V42__member_interactions.sql 1");
                    assertThat(v42.validateWithResult().validationSuccessful).isTrue();

                    for (String check : statements("checks-v42.sql")) {
                        Map<String, Object> row = db.queryForMap(check);
                        Object ok = row.get("ok");
                        assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue())
                                .as((String) row.get("name")).isEqualTo(1);
                    }

                    assertThat(rows(db, "SELECT kind, COUNT(*) FROM interactions GROUP BY kind ORDER BY kind"))
                            .containsExactly("BLOCK 3", "CARD 7", "DONE 5", "INTEREST 3", "LIKE 9", "RATING 6",
                                    "SAVE 8");
                    // one member, one post, three kinds
                    assertThat(rows(db, "SELECT kind, IFNULL(value, '-') FROM interactions "
                            + "WHERE blog_id = 301 AND user_id = 102 ORDER BY kind"))
                            .containsExactly("LIKE -", "RATING 5", "SAVE -");
                    // the rating given again keeps both times
                    assertThat(rows(db, "SELECT created_at, updated_at FROM interactions "
                            + "WHERE kind = 'RATING' AND blog_id = 301 AND user_id = 102"))
                            .containsExactly("2026-12-01T10:00 2026-12-05T10:00");
                    // the cards: value 1 / 0 / NULL, the last answer to the millisecond, created_at never after it
                    assertThat(rows(db, """
                            SELECT user_id, phrase_id, IFNULL(value, '-'),
                                   IFNULL(DATE_FORMAT(answered_at, '%Y-%m-%d %H:%i:%s.%f'), '-'),
                                   DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s')
                            FROM interactions WHERE kind = 'CARD' ORDER BY user_id, phrase_id""")).containsExactly(
                            "101 602 0 2026-12-07 06:00:00.000000 2026-12-07 05:59:59",
                            "101 603 - 2026-12-07 06:30:00.999000 2026-12-07 06:30:00",
                            "102 601 1 2026-12-07 10:00:05.999000 2026-12-07 10:00:01",
                            "102 602 0 - 2026-12-07 09:00:00",
                            "102 603 - 2026-12-06 08:00:00.500000 2026-12-06 08:00:00",
                            "102 604 - 2026-12-07 10:00:07.400000 2026-12-07 10:00:07",
                            "104 601 0 2026-12-07 07:00:00.000000 2026-12-07 07:00:00");
                    // blocks keep their direction
                    assertThat(rows(db, "SELECT CONCAT(user_id, '>', member_id) FROM interactions WHERE kind = 'BLOCK' "
                            + "ORDER BY user_id, member_id")).containsExactly("101>102", "102>104", "104>102");
                    // interests: 3 (chosen), 6 (hidden since) and "Khác" (14); not the topics of older code
                    assertThat(rows(db, "SELECT CONCAT(user_id, ':', topic_id) FROM interactions "
                            + "WHERE kind = 'INTEREST' ORDER BY user_id, topic_id"))
                            .containsExactly("102:3", "102:6", "104:14");
                    // the new keys
                    assertThat(rows(db, """
                            SELECT constraint_type, COUNT(*) FROM information_schema.table_constraints
                            WHERE table_schema = DATABASE() AND table_name = 'interactions'
                            GROUP BY constraint_type ORDER BY constraint_type"""))
                            .containsExactly("CHECK 6", "FOREIGN KEY 10", "PRIMARY KEY 1", "UNIQUE 9");

                    // nothing left to run, and running again changes nothing
                    assertThat(flyway(schema, "42").migrate().migrationsExecuted).isZero();

                    // V43–V59: the old tables go (V56's check finds nothing written since the copy), no row changes
                    String every = "SELECT * FROM interactions ORDER BY id";
                    List<String> copied = rows(db, every);
                    // the seed's topic with a number of another list: V55 refuses such a database (its check 1g)
                    db.update("DELETE FROM blog_topics WHERE name = 'K8 colliding topic'");
                    assertThat(flyway(schema, "59").migrate().success).isTrue();
                    assertThat(rows(db, every)).isEqualTo(copied);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The statements of a fixture: comment lines and comments after a ";" dropped, split at ";". */
    private static List<String> statements(String fixture) throws IOException {
        String sql = Files.readAllLines(FIXTURES.resolve(fixture), StandardCharsets.UTF_8).stream()
                .filter(line -> !line.strip().startsWith("--"))
                .map(line -> line.replaceFirst(";\\s+--\\s.*$", ";"))
                .reduce("", (a, b) -> a + "\n" + b);
        return Arrays.stream(sql.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
    }

    /** The rows of a query, each as its columns joined by spaces (NULL as "-"). */
    private static List<String> rows(JdbcTemplate db, String sql) {
        return db.query(sql, (rs, n) -> {
            StringBuilder line = new StringBuilder();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                Object value = rs.getObject(i);
                if (i > 1) {
                    line.append(' ');
                }
                line.append(value == null ? "-" : value.toString());
            }
            return line.toString();
        });
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }
}
