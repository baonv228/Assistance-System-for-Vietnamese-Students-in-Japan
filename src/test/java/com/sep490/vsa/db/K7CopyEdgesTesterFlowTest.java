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
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Block K7, independent tester (test-1): the copy of V41 on rows that {@link K7MigrationFlowTest} does not hold
 * ({@code src/test/resources/migration-trials/K7/tester-edges-v40.sql}).
 * <ul>
 *   <li>Timestamps (HANDBOOK 2.4 "keep timestamps"): V41 gives every FAQ entry and every guide with a topic its
 *   {@code topic_id}; both tables have {@code updated_at ... ON UPDATE CURRENT_TIMESTAMP}, so the copy must keep
 *   {@code updated_at} itself (as V37 and V38 do with {@code updated_at = updated_at}). The FAQ list and
 *   {@code FaqService.related} are ordered by {@code updated_at}.</li>
 *   <li>Blog topic names that differ only by a trailing space (NO PAD) or are 60 four-byte characters keep their ids
 *   and bytes; a phrase link that named its learning topic without accents points at that topic; the id reserve reads
 *   the old blog topic table's counter itself after a rolled-back insert moved it past a cached value; the interest's
 *   {@code created_at} is kept; a second Flyway run does nothing.</li>
 * </ul>
 * Fresh random schemas of the local test server, dropped at the end, through the DataSource the asvsj_test flow tests
 * share. The old tables are named only in the fixture (DECISIONS G8).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7CopyEdgesTesterFlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K7",
            "tester-edges-v40.sql");
    /** Every row's id, created_at and updated_at; a format string ({@code %%} for MySQL's own {@code %}). */
    private static final String TIMES = "SELECT CONCAT(id, ' ', DATE_FORMAT(created_at, '%%Y-%%m-%%d %%H:%%i:%%s'), ' ', "
            + "DATE_FORMAT(updated_at, '%%Y-%%m-%%d %%H:%%i:%%s')) FROM %s ORDER BY id";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v41KeepsCreatedAtAndUpdatedAtOfFaqEntriesAndGuides() throws Exception {
        onFreshSchema("asvsj_k7t1_time_", db -> {
            List<String> faqBefore = db.queryForList(TIMES.formatted("faq_entries"), String.class);
            List<String> guidesBefore = db.queryForList(TIMES.formatted("guide_items"), String.class);
            assertThat(faqBefore).contains("8741 2025-01-02 03:04:05 2025-06-07 08:09:10");
            assertThat(guidesBefore).contains("8751 2025-01-02 03:04:05 2025-03-04 05:06:07",
                    "8752 2025-01-02 03:04:05 2025-04-05 06:07:08");

            assertThat(migrateTo41(db)).isEqualTo(1);

            // the copy itself happened (so the rows were touched) ...
            assertThat(db.queryForObject("SELECT COUNT(*) FROM faq_entries WHERE topic_id IS NULL", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT topic_id IS NOT NULL FROM guide_items WHERE id = 8751", Boolean.class)).isTrue();
            // ... and left the timestamps as they were: the guide without a topic, and every FAQ entry and guide
            assertThat(db.queryForList(TIMES.formatted("guide_items"), String.class))
                    .contains("8752 2025-01-02 03:04:05 2025-04-05 06:07:08");
            assertThat(db.queryForList(TIMES.formatted("faq_entries"), String.class))
                    .as("faq_entries.created_at / updated_at after V41").isEqualTo(faqBefore);
            assertThat(db.queryForList(TIMES.formatted("guide_items"), String.class))
                    .as("guide_items.created_at / updated_at after V41").isEqualTo(guidesBefore);
        });
    }

    @Test
    void v41CopiesNoPadNamesAccentlessLinksAndReadsTheCounterItself() throws Exception {
        onFreshSchema("asvsj_k7t1_edge_", db -> {
            assertThat(migrateTo41(db)).isEqualTo(1);

            // blog topics: own ids, the bytes as typed (trailing space kept, 60 four-byte characters), hidden kept
            assertThat(db.queryForList("SELECT CONCAT(id, ' ', HEX(name), ' ', is_active, ' ', HEX(blog_topic_name)) "
                    + "FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id IN (61, 62, 63) ORDER BY id", String.class))
                    .containsExactly("61 " + hex("K7T Nhà") + " 1 " + hex("K7T Nhà"),
                            "62 " + hex("K7T Nhà ") + " 1 " + hex("K7T Nhà "),
                            "63 " + hex("🍜".repeat(60)) + " 0 " + hex("🍜".repeat(60)));
            // the interest on topic 62 keeps its topic and time
            assertThat(db.queryForObject("SELECT CONCAT(topic_id, ' ', DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s')) "
                    + "FROM user_interest_topics WHERE user_id = 8701", String.class)).isEqualTo("62 2025-05-06 07:08:09");

            // the phrase link written "CAPHE" points at the LEARNING_TOPIC "càphê"
            assertThat(db.queryForList("SELECT CONCAT(c.scope, ' ', c.code, ' ', c.name) FROM content_links l "
                    + "JOIN catalog_items c ON c.id = l.topic_id WHERE l.phrase_id = 8761", String.class))
                    .containsExactly("LEARNING_TOPIC càphê Cà phê K7T");

            // reserve: the old blog topic table's counter after the rolled-back insert of 5555, not the cached one
            assertThat(db.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'", Long.class))
                    .isEqualTo(5555L + 1000L);

            // a second run does nothing
            String schema = db.queryForObject("SELECT DATABASE()", String.class);
            Flyway again = flyway(schema, "41");
            assertThat(again.migrate().migrationsExecuted).isZero();
            assertThat(again.validateWithResult().validationSuccessful).isTrue();
        });
    }

    private int migrateTo41(JdbcTemplate db) {
        String schema = db.queryForObject("SELECT DATABASE()", String.class);
        MigrateResult result = flyway(schema, "41").migrate();
        return result.migrationsExecuted;
    }

    private static String hex(String text) {
        return HexFormat.of().withUpperCase().formatHex(text.getBytes(StandardCharsets.UTF_8));
    }

    /** A fresh schema at V40 with the fixture's rows; the body runs on one connection of it; dropped at the end. */
    private void onFreshSchema(String prefix, Consumer<JdbcTemplate> body) throws Exception {
        String s = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, "40").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    for (String statement : statements(FIXTURE)) {
                        db.execute(statement);
                    }
                    body.accept(db);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    /** The statements of an SQL file: comment lines dropped, split at ";". */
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
