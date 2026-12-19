package com.sep490.vsa.db;

import com.sep490.vsa.feature.faq.FaqService;
import com.sep490.vsa.feature.guide.GuideService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.lang.reflect.Field;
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
 * Block K7, independent tester (test-2): the copy of V41 on rows no other K7 fixture holds
 * ({@code src/test/resources/migration-trials/K7/tester2-edges-v40.sql}).
 * <ul>
 *   <li>V41 adds {@code ck_gitem_stage} over the existing guides. The old {@code fk_gitem_stage} compared accents and
 *   case away, so a guide may hold its stage as "arr" or "Home": the migration must not stop on them, they keep the
 *   code as written, and the K7 code's stage reads (the GUIDE_STAGE join of the guide pages,
 *   {@code GuideService.STAGE_EXISTS}) still find the stage.</li>
 *   <li>FAQ topic codes that differ only by a trailing space (two topics under the NO PAD collation) and codes of
 *   30 characters (FAQ and guide topics) or 20 (learning topics): every one becomes its own catalogue row, every entry,
 *   guide and phrase link points at the very topic it named before (another case included), and the K7 code's code
 *   lookup ({@code FaqService.TOPIC_ID}) finds one row per code; created_at and updated_at are kept.</li>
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
class K7StageAndCodeTwinsTester2FlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K7",
            "tester2-edges-v40.sql");
    /** created_at and updated_at of the fixture's FAQ entries and guides. */
    private static final String TIMES = """
            SELECT CONCAT('faq ', id, ' ', DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s'), ' ',
                          DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s')) FROM faq_entries WHERE id BETWEEN 8801 AND 8899
            UNION ALL
            SELECT CONCAT('guide ', id, ' ', DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s'), ' ',
                          DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s')) FROM guide_items WHERE id BETWEEN 8801 AND 8899
            ORDER BY 1""";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v41TakesStageCodesInAnotherCaseAndKeepsEveryCodeTwinApart() throws Exception {
        String s = "asvsj_k7t2_twin_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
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
                    List<String> timesBefore = db.queryForList(TIMES, String.class);
                    assertThat(timesBefore).hasSize(6);

                    assertThat(flyway(s, "41").migrate().migrationsExecuted).as("V41 over the fixture").isEqualTo(1);
                    checkStages(db);
                    checkFaq(db);
                    checkGuideTopics(db);
                    checkLearningTopics(db);
                    assertThat(db.queryForList(TIMES, String.class)).as("created_at / updated_at after V41")
                            .isEqualTo(timesBefore);

                    Flyway again = flyway(s, "41");
                    assertThat(again.migrate().migrationsExecuted).isZero();
                    assertThat(again.validateWithResult().validationSuccessful).isTrue();
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private void checkStages(JdbcTemplate db) throws Exception {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM information_schema.check_constraints "
                + "WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_gitem_stage'", Integer.class)).isEqualTo(1);
        // the codes stay as written, and the guide pages' join finds their stage row
        assertThat(db.queryForList("""
                SELECT CONCAT(g.id, ' ', g.stage_code, ' ', s.code) FROM guide_items g
                LEFT JOIN catalog_items s ON s.scope = 'GUIDE_STAGE' AND s.code = g.stage_code
                WHERE g.id IN (8851, 8852, 8853) ORDER BY g.id""", String.class))
                .containsExactly("8851 arr ARR", "8852 Home HOME", "8853 LEAVE LEAVE");
        String stageExists = constant(GuideService.class, "STAGE_EXISTS");
        for (String code : List.of("arr", "Home", "LEAVE")) {
            assertThat(db.queryForObject(stageExists, Integer.class, code)).as("STAGE_EXISTS(%s)", code).isEqualTo(1);
        }
    }

    private void checkFaq(JdbcTemplate db) throws Exception {
        // three FAQ topics, the twin with its trailing space
        assertThat(db.queryForList("SELECT HEX(code) FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code LIKE 'K7T2%' "
                + "ORDER BY HEX(code)", String.class))
                .containsExactlyInAnyOrder(hex("K7T2F"), hex("K7T2F "), hex("K7T2ABCDEFGHIJKLMNOPQRSTUVWXYZ"));
        // every entry on the topic it named
        assertThat(db.queryForList("""
                SELECT CONCAT(f.id, ' ', HEX(c.code)) FROM faq_entries f JOIN catalog_items c ON c.id = f.topic_id
                WHERE c.scope = 'FAQ_TOPIC' AND f.id IN (8841, 8842, 8843) ORDER BY f.id""", String.class))
                .containsExactly("8841 " + hex("K7T2F"), "8842 " + hex("K7T2F "),
                        "8843 " + hex("K7T2ABCDEFGHIJKLMNOPQRSTUVWXYZ"));
        // the code lookup of the K7 code gives one topic per code, never the twin
        String topicId = constant(FaqService.class, "TOPIC_ID");
        assertThat(db.queryForList(topicId, Long.class, "k7t2f"))
                .containsExactly(db.queryForObject("SELECT topic_id FROM faq_entries WHERE id = 8841", Long.class));
        assertThat(db.queryForList(topicId, Long.class, "K7T2F "))
                .containsExactly(db.queryForObject("SELECT topic_id FROM faq_entries WHERE id = 8842", Long.class));
    }

    private void checkGuideTopics(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT CONCAT(g.id, ' ', COALESCE(c.code, '-')) FROM guide_items g
                LEFT JOIN catalog_items c ON c.id = g.topic_id AND c.scope = 'GUIDE_TOPIC'
                WHERE g.id IN (8851, 8852, 8853) ORDER BY g.id""", String.class))
                .containsExactly("8851 LIVING", "8852 -", "8853 K7T2GABCDEFGHIJKLMNOPQRSTUVWXY");
    }

    private void checkLearningTopics(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT HEX(c.code) FROM content_links l JOIN catalog_items c ON c.id = l.topic_id
                WHERE l.phrase_id = 8861 AND c.scope = 'LEARNING_TOPIC' ORDER BY HEX(c.code)""", String.class))
                .containsExactlyInAnyOrder(hex("k7t2abcdefghijklmnop"), hex("k7t2sp"), hex("k7t2sp "));
        // the code of a learning topic finds that row only (AcademicRepository looks topics up by scope and code)
        assertThat(db.queryForList("SELECT HEX(code) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?",
                String.class, "k7t2sp")).containsExactly(hex("k7t2sp"));
    }

    private static String hex(String text) {
        return HexFormat.of().withUpperCase().formatHex(text.getBytes(StandardCharsets.UTF_8));
    }

    /** A static String constant of the code, read as the code holds it. */
    private static String constant(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return (String) field.get(null);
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
