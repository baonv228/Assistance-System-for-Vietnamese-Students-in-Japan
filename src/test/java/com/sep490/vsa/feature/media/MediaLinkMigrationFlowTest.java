package com.sep490.vsa.feature.media;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Block K9 of the database refactor (docs/database/rut-gon-50-bang, README 4.4), migration V43: {@code media} takes
 * over the post and review links ({@code blog_id}, {@code review_id}, {@code sort_order}; at most one owner, checked
 * on the virtual {@code link_count}). Expand only: the old link tables stay and are dropped by V57.
 * <p>
 * Runs Flyway on a fresh random schema of the local test server: up to V34 (frozen, so later blocks cannot break the
 * seed), the rows of {@code src/test/resources/migration-trials/K9/seed-v34.sql} (a post with three files and a
 * rejected one at sort 4, one file on two posts, on a question and a review, on two reviews, a post whose two files
 * share sort 0, an event cover, a tag proof, a file of nothing), then V35…V43, every check of {@code checks-v43.sql}
 * and the exact rows. The old tables are named only in those fixtures (DECISIONS G8). The schema is dropped at the end.
 * Same Spring properties as {@link MediaAccessFlowTest}, so the context is shared.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MediaLinkMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K9");
    private static final Path V43 = Path.of("src", "main", "resources", "db", "migration",
            "V43__media_owns_post_and_review_links.sql");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v43MovesEveryPostAndReviewLinkIntoMediaAndKeepsTheOldTables() throws Exception {
        String schema = "asvsj_k9_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(schema, "34").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(schema);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    statements(FIXTURES.resolve("seed-v34.sql")).forEach(db::execute);

                    // V35…V43, V43 recorded as a success (read by its version: a later block may be the latest)
                    Flyway upToV43 = flyway(schema, "43");
                    assertThat(upToV43.migrate().success).isTrue();
                    assertThat(db.queryForObject("SELECT CONCAT(script, ' ', success) FROM flyway_schema_history "
                            + "WHERE version = '43'", String.class))
                            .isEqualTo("V43__media_owns_post_and_review_links.sql 1");
                    assertThat(upToV43.validateWithResult().validationSuccessful).isTrue();

                    for (String check : statements(FIXTURES.resolve("checks-v43.sql"))) {
                        Map<String, Object> row = db.queryForMap(check);
                        Object ok = row.get("ok");
                        assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue())
                                .as((String) row.get("name")).isEqualTo(1);
                    }

                    // every file of the seed: its post or review and its slot
                    assertThat(rows(db, """
                            SELECT id, blog_id, review_id, sort_order, link_count FROM media
                            WHERE id BETWEEN 961 AND 979 ORDER BY id""")).containsExactly(
                            "961 941 - 0 1", "962 941 - 1 1", "963 941 - 2 1",
                            "964 941 - 4 1",                // rejected, still linked at its slot
                            "965 942 - 1 1",                // on posts 943 (sort 3) and 942 (sort 1): the lower post
                            "966 944 - 2 1",                // on a question and a review: the post
                            "967 945 - 0 1", "968 945 - 0 1",
                            "969 - 952 3 1",                // on reviews 954 (sort 1) and 952 (sort 3): the lower review
                            "970 - 951 0 1", "971 - 951 1 1", "972 - 952 0 1", "973 - 953 0 1",
                            "977 - - 0 0", "978 - - 0 0", "979 - - 0 0");
                    // the lists the pages read, in their order (sort_order, then id)
                    assertThat(rows(db, """
                            SELECT b.id, GROUP_CONCAT(m.id ORDER BY m.sort_order, m.id)
                            FROM blogs b LEFT JOIN media m ON m.blog_id = b.id AND m.deleted_at IS NULL
                            WHERE b.id BETWEEN 941 AND 945 GROUP BY b.id ORDER BY b.id"""))
                            .containsExactly("941 961,962,963", "942 965", "943 -", "944 966", "945 967,968");
                    assertThat(rows(db, """
                            SELECT r.id, GROUP_CONCAT(m.id ORDER BY m.sort_order, m.id)
                            FROM reviews r LEFT JOIN media m ON m.review_id = r.id AND m.deleted_at IS NULL
                            WHERE r.id BETWEEN 951 AND 954 GROUP BY r.id ORDER BY r.id"""))
                            .containsExactly("951 970,971", "952 972,969", "953 973", "954 -");

                    // the copy is repeatable: running its two UPDATEs again changes nothing
                    List<String> copies = statements(V43).stream().filter(s -> s.startsWith("UPDATE media")).toList();
                    assertThat(copies).hasSize(2);
                    for (String copy : copies) {
                        assertThat(db.update(copy)).isZero();
                    }

                    // one owner at most, and deleting the owner keeps the rows, unlinked
                    assertThatThrownBy(() -> db.update("UPDATE media SET review_id = 952 WHERE id = 965"))
                            .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_media_link");
                    db.update("DELETE FROM blogs WHERE id = 941");
                    db.update("DELETE FROM reviews WHERE id = 951");
                    assertThat(rows(db, "SELECT id, link_count FROM media WHERE id IN (961, 962, 963, 964, 970, 971) "
                            + "ORDER BY id")).containsExactly("961 0", "962 0", "963 0", "964 0", "970 0", "971 0");

                    // nothing left to run
                    assertThat(flyway(schema, "43").migrate().migrationsExecuted).isZero();

                    // V44–V59: the old tables go, every file keeps its owner and its slot
                    String every = "SELECT id, blog_id, review_id, sort_order, link_count, deleted_at FROM media ORDER BY id";
                    List<String> copied = rows(db, every);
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

    /** The statements of a SQL file: comment lines and comments after a ";" dropped, split at ";". */
    private static List<String> statements(Path file) throws IOException {
        String sql = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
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
