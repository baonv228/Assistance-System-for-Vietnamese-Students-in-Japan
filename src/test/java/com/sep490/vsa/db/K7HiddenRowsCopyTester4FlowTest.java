package com.sep490.vsa.db;

import org.flywaydb.core.Flyway;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Block K7, independent tester (test-4): V41 copies the links and topics of rows the pages hide
 * ({@code src/test/resources/migration-trials/K7/tester4-status-v40.sql}).
 * <ul>
 *   <li>Posts and questions being scanned, rejected, hidden by reports, removed by a Moderator or written by a locked
 *   account keep every topic and place link, a hidden blog topic is copied hidden, and links to places that are
 *   removed, merged or still waiting for a Moderator are copied as they are: the K7 code applies the status rules when
 *   it reads, so a restored post, an unlocked account or an approved pin finds its links again.</li>
 *   <li>A soft-deleted phrase keeps its learning topics; a link that named its learning topic in another width
 *   (full-width code typed in ASCII), case or without the accent points at that one catalogue row, and the K7 code's
 *   lookup by code finds the same row.</li>
 *   <li>An unpublished FAQ entry and unpublished or soft-deleted guides get the topic their code named, with
 *   updated_at kept; a second Flyway run does nothing.</li>
 * </ul>
 * A fresh random schema of the local test server, dropped at the end, through the DataSource the asvsj_test flow tests
 * share (the same properties as {@link K7CopyEdgesTesterFlowTest}). The old tables are named only in the fixture
 * (DECISIONS G8).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7HiddenRowsCopyTester4FlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K7",
            "tester4-status-v40.sql");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v41CopiesTheLinksOfHiddenRowsAndTopicsNamedInAnotherWidth() throws Exception {
        String s = "asvsj_k7t4_hidden_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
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
                    assertThat(flyway(s, "41").migrate().migrationsExecuted).isEqualTo(1);
                    postsAndPlaces(db);
                    phrases(db);
                    faqAndGuides(db);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
            // a second run does nothing
            Flyway again = flyway(s, "41");
            assertThat(again.migrate().migrationsExecuted).isZero();
            assertThat(again.validateWithResult().validationSuccessful).isTrue();
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private void postsAndPlaces(JdbcTemplate db) {
        // every pair of the fixture, whatever the status of the post, its author or the place
        assertThat(db.queryForList("""
                SELECT CONCAT(blog_id, ' ', IF(topic_id IS NULL, CONCAT('p', place_id), CONCAT('t', topic_id)))
                FROM content_links WHERE blog_id BETWEEN 8601 AND 8699""", String.class))
                .containsExactlyInAnyOrder("8621 t1", "8621 t71", "8621 p8612", "8622 t14", "8623 t2", "8624 t3",
                        "8624 p8613", "8625 t71", "8625 p8614", "8626 p8611", "8626 p8613", "8626 p8614");
        // the topics are blog topics; the hidden one is copied hidden
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM content_links l JOIN catalog_items c ON c.id = l.topic_id
                WHERE l.blog_id BETWEEN 8601 AND 8699 AND c.scope <> 'BLOG_TOPIC'""", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT CONCAT(scope, ' ', name, ' ', is_active) FROM catalog_items WHERE id = 71",
                String.class)).isEqualTo("BLOG_TOPIC K7T4 chủ đề đang ẩn 0");
        // the places keep their status (V41 changes no place)
        assertThat(db.queryForList("SELECT CONCAT(id, ' ', status) FROM places WHERE id BETWEEN 8611 AND 8614 ORDER BY id",
                String.class)).containsExactly("8611 ACTIVE", "8612 REMOVED", "8613 MERGED", "8614 PENDING");
    }

    private void phrases(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT CONCAT(l.phrase_id, ' ', c.scope, ' ', HEX(c.code)) FROM content_links l
                JOIN catalog_items c ON c.id = l.topic_id WHERE l.phrase_id BETWEEN 8601 AND 8699""", String.class))
                .containsExactlyInAnyOrder("8631 LEARNING_TOPIC " + hex("k7t4pay"),
                        "8631 LEARNING_TOPIC " + hex("k7t4mùa"),
                        "8632 LEARNING_TOPIC " + hex("ｋ７ｔ４ｗｉｄｅ"),
                        "8632 LEARNING_TOPIC " + hex("k7t4pay"));
        // one catalogue row per learning topic, the code as stored
        assertThat(db.queryForList("SELECT HEX(code) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' "
                + "AND name LIKE 'K7T4%'", String.class))
                .containsExactlyInAnyOrder(hex("k7t4pay"), hex("k7t4mùa"), hex("ｋ７ｔ４ｗｉｄｅ"));
        // the K7 code looks a learning topic up by its code as the old foreign key compared: one row
        assertThat(db.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?",
                Integer.class, "K7T4WIDE")).isEqualTo(1);
        // the soft-deleted phrase is still soft-deleted
        assertThat(db.queryForObject("SELECT deleted_at IS NOT NULL FROM phrases WHERE id = 8631", Boolean.class)).isTrue();
    }

    private void faqAndGuides(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT CONCAT('faq ', f.id, ' ', c.scope, ' ', c.code, ' ',
                              DATE_FORMAT(f.updated_at, '%Y-%m-%d %H:%i:%s'), ' ', f.published)
                FROM faq_entries f JOIN catalog_items c ON c.id = f.topic_id WHERE f.id = 8641
                UNION ALL
                SELECT CONCAT('guide ', g.id, ' ', c.scope, ' ', c.code, ' ',
                              DATE_FORMAT(g.updated_at, '%Y-%m-%d %H:%i:%s'), ' ', g.published, ' ', g.deleted_at IS NOT NULL)
                FROM guide_items g JOIN catalog_items c ON c.id = g.topic_id WHERE g.id IN (8651, 8652)""", String.class))
                .containsExactlyInAnyOrder("faq 8641 FAQ_TOPIC STUDY_WORK 2025-06-07 08:09:10 0",
                        "guide 8651 GUIDE_TOPIC HEALTH 2025-03-04 05:06:07 1 1",
                        "guide 8652 GUIDE_TOPIC WORK 2025-03-05 05:06:07 0 0");
    }

    private static String hex(String text) {
        return HexFormat.of().withUpperCase().formatHex(text.getBytes(StandardCharsets.UTF_8));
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
