package com.sep490.vsa.db;

import com.sep490.vsa.common.seed.DevDataSeeder;
import com.sep490.vsa.feature.blog.ModeratorTopicRepository;
import com.sep490.vsa.feature.phrase.AcademicRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Block K7 of the database refactor (docs/database/rut-gon-50-bang, README 4.8), migration V41: {@code catalog_items}
 * takes over the five small lists (blog, learning, FAQ and guide topics, guide stages) and {@code content_links} the
 * three link tables (post topics, post places, phrase topics). Expand only: the old tables and the columns
 * {@code faq_entries.topic_code} / {@code guide_items.topic_code} stay for the code deployed before K7 and are dropped
 * by V55.
 * <p>
 * Runs Flyway on fresh random schemas of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as {@link K6UsageCountersMigrationFlowTest}): up to V40 (an explicit target, so the K1-K6
 * migrations already ran and the fixtures only use what they keep), rows in the old tables
 * ({@code src/test/resources/migration-trials/K7/seed-v40.sql}), then V41, the checks of {@code checks-v41.sql}, what
 * the K7 code writes ({@code checks-k7-code.sql}: the topic code it copies into the old column of FAQ entries and
 * guides) and what the code of before writes meanwhile ({@code after-v41.sql}), the contract's checks, the four
 * statements run right before K8's V42 (an interest on a topic deleted by either code must not reach V42's foreign
 * key), the catch-up twice (nothing changes the second time; afterwards the checks list only what it cannot decide)
 * and the drops. The old tables are named only in those fixtures and in the contract file (DECISIONS G8). A second
 * schema without old rows checks the id reserve from the activity log, every new UNIQUE and CHECK, the lock of one
 * list not waiting for another (exam C4), the seeder's guard (exam C5), the topic-code copy for a topic the code of
 * before does not know, the contract's stop check (exam C2, review F4) and its flag on a blog topic of older code
 * whose name the catalogue already holds (review K7-review-2 m2). The schemas are dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7MigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K7");
    private static final Path CONTRACT = Path.of("src", "main", "resources", "db", "migration",
            "V55__drop_old_topic_and_link_tables.sql");
    /** Every row of the two new tables and the topic of every FAQ entry and guide, to show that a second catch-up
     *  changes nothing. */
    private static final String FINGERPRINT = """
            SELECT CONCAT(
              (SELECT CONCAT(COUNT(*), '/', SUM(CRC32(CONCAT_WS('|', id, scope, IFNULL(code, '-'), name, IFNULL(icon, '-'),
                      sort_order, is_active, is_other)))) FROM catalog_items), ' ',
              (SELECT CONCAT(COUNT(*), '/', SUM(CRC32(CONCAT_WS('|', IFNULL(blog_id, '-'), IFNULL(phrase_id, '-'),
                      IFNULL(topic_id, '-'), IFNULL(place_id, '-'))))) FROM content_links), ' ',
              (SELECT SUM(CRC32(CONCAT(id, '|', IFNULL(topic_id, '-')))) FROM faq_entries), ' ',
              (SELECT SUM(CRC32(CONCAT(id, '|', IFNULL(topic_id, '-')))) FROM guide_items))""";
    /** The links of these posts as "blog topic place", in key order. */
    private static final String POST_LINKS = "SELECT CONCAT(blog_id, ' ', IFNULL(topic_id, '-'), ' ', IFNULL(place_id, '-')) "
            + "FROM content_links WHERE blog_id IN (%s) ORDER BY blog_id, topic_id, place_id";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v41CopiesTheListsAndLinksAndTheContractStepCatchesUp() throws Exception {
        onFreshSchema("asvsj_k7_mig_", "40", (db, schema) -> {
            // (a) At V40: the old tables filled with the edge cases; the seeder would skip its sample content here
            assertThat(hasCatalog(db)).isFalse();
            for (String statement : statements(FIXTURES.resolve("seed-v40.sql"))) {
                db.execute(statement);
            }

            // (b) V41 only, and the history says so
            Flyway v41 = flyway(schema, "41");
            MigrateResult result = v41.migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(Arrays.stream(v41.info().applied()).map(MigrationInfo::getVersion).filter(Objects::nonNull)
                    .map(Object::toString))
                    .contains("41");
            assertThat(db.queryForObject(
                    "SELECT CONCAT(success, ' ', description) FROM flyway_schema_history WHERE version = '41'",
                    String.class)).isEqualTo("1 catalog items and content links");
            assertThat(hasCatalog(db)).isTrue();

            // (c) Every check of checks-v41.sql answers 1 (row by row against the old tables, which are unchanged)
            assertChecks(db);

            // (d) The rows themselves: blog topics keep their ids (21 was deleted, a gap), the other lists start
            // after the reserve, read from blog_topics' AUTO_INCREMENT (1500 - 1 + 1000; above the activity log's 900)
            assertThat(db.queryForList("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id >= 20 ORDER BY id",
                    Long.class)).containsExactly(20L, 22L, 23L);
            assertThat(db.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'", Long.class))
                    .isEqualTo(2499L);
            assertThat(db.queryForList("""
                    SELECT CONCAT(code, ' ', name, ' ', icon) FROM catalog_items WHERE scope = 'LEARNING_TOPIC'
                    ORDER BY code""", String.class)).containsExactly(
                    "abcdefghijklmnopqrst Mã dài K7 train", "pay Thanh toán K7 payments",
                    "tQ1 Chủ đề lớn label", "tQ2 Chủ đề lớn label");
            // a link stored as "TQ2" / "PAY" finds its topic as the old foreign key did
            assertThat(db.queryForList("""
                    SELECT CONCAT(l.phrase_id, ' ', c.code) FROM content_links l
                    JOIN catalog_items c ON c.id = l.topic_id AND c.scope = 'LEARNING_TOPIC'
                    ORDER BY l.phrase_id, BINARY c.code""", String.class))
                    .containsExactly("811 pay", "811 tQ1", "812 tQ2", "813 abcdefghijklmnopqrst", "813 pay");
            assertThat(db.queryForList(String.format(POST_LINKS, "821, 822, 823"), String.class)).containsExactly(
                    "821 - 831", "821 - 832", "821 20 -", "821 22 -", "822 - 831", "822 14 -", "823 - 832");
            assertThat(db.queryForObject("""
                    SELECT c.code FROM faq_entries f JOIN catalog_items c ON c.id = f.topic_id AND c.scope = 'FAQ_TOPIC'
                    WHERE f.id = 841""", String.class)).isEqualTo("OTHER");
            assertThat(db.queryForList("""
                    SELECT CONCAT(g.id, ' ', IFNULL(c.code, '-')) FROM guide_items g
                    LEFT JOIN catalog_items c ON c.id = g.topic_id AND c.scope = 'GUIDE_TOPIC'
                    WHERE g.id IN (851, 852) ORDER BY g.id""", String.class)).containsExactly("851 LIVING", "852 -");
            assertThat(db.queryForList("SELECT topic_id FROM user_interest_topics WHERE user_id = 802 ORDER BY topic_id",
                    Long.class)).containsExactly(20L, 22L);

            // (e) The K7 code (as its services write, activity-log rows included): deletes blog topic 23, renames
            // learning topic tQ1, deletes learning topic tQ2 with its links, takes every topic off phrase 813, moves FAQ
            // entry 841 to LIVING, clears guide 851's topic and gives guide 852 one; FaqService and GuideService copy
            // the topic's code into the old column (until V55)
            db.update("DELETE FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = 23");
            db.update("""
                    INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, description)
                    VALUES (801, 'MODERATOR', 'BLOG_TOPIC_DELETED', 'BLOG_TOPIC', 23, 'K7 code')""");
            db.update("UPDATE catalog_items SET name = 'Chủ đề K7 mới' WHERE scope = 'LEARNING_TOPIC' AND code = 'tQ1'");
            db.update("""
                    INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value,
                                               description)
                    VALUES (801, 'ACADEMIC_MANAGER', 'LEARNING_TOPIC_UPDATED', 'LEARNING_TOPIC', NULL,
                            JSON_OBJECT('id', 'tQ1', 'name', 'Chủ đề lớn', 'icon', 'label'),
                            JSON_OBJECT('id', 'tQ1', 'name', 'Chủ đề K7 mới', 'icon', 'label'), 'K7 code')""");
            db.update("""
                    DELETE l FROM content_links l JOIN catalog_items t ON t.id = l.topic_id
                    WHERE t.scope = 'LEARNING_TOPIC' AND t.code = 'tQ2'""");
            db.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = 'tQ2'");
            db.update("""
                    INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, description)
                    VALUES (801, 'ACADEMIC_MANAGER', 'LEARNING_TOPIC_DELETED', 'LEARNING_TOPIC', NULL,
                            JSON_OBJECT('id', 'tQ2', 'name', 'Chủ đề lớn', 'phrases', 1), 'K7 code')""");
            db.update("DELETE FROM content_links WHERE phrase_id = 813");
            db.update("""
                    INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, new_value, description)
                    VALUES (801, 'ACADEMIC_MANAGER', 'PHRASE_UPDATED', 'PHRASE', 813, JSON_OBJECT('topicIds', JSON_ARRAY()),
                            'K7 code')""");
            db.update("""
                    UPDATE faq_entries SET topic_id = (SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC'
                    AND code = 'LIVING') WHERE id = 841""");
            copyTopicCode(db, "faq_entries", 841);
            db.update("UPDATE guide_items SET topic_id = NULL WHERE id = 851");
            copyTopicCode(db, "guide_items", 851);
            db.update("""
                    UPDATE guide_items SET topic_id = (SELECT id FROM catalog_items WHERE scope = 'GUIDE_TOPIC'
                    AND code = 'STUDY') WHERE id = 852""");
            copyTopicCode(db, "guide_items", 852);
            assertChecks(db, "checks-k7-code.sql", 3);
            // The code of before keeps writing the old tables and columns (after-v41.sql): blog topics (one chosen
            // and deleted again), a Member choosing it and topic 23 (fk_uit_topic is gone), a post on topics 1500 and
            // 23, learning topics added, renamed and deleted, phrases and their topics, FAQ entries and guides with
            // their codes only
            for (String statement : statements(FIXTURES.resolve("after-v41.sql"))) {
                db.execute(statement);
            }
            assertThat(db.queryForObject("SELECT topic_id FROM faq_entries WHERE id = 842", Long.class)).isNull();

            // (f) The contract, by section: the start (V41's start time and its stop), its checks, its catch-up and
            // its drops. The checks list exactly what each code wrote, section_2 = 1 where section 2 decides
            List<List<String>> parts = sections(CONTRACT);
            List<String> start = parts.get(0);
            List<String> checks = parts.get(1);
            List<String> catchUp = parts.get(2);
            List<String> drops = parts.get(3);
            assertThat(start).hasSize(3);
            assertThat(checks).hasSize(9).allMatch(s -> s.startsWith("SELECT"));
            assertThat(catchUp).hasSize(9);
            assertThat(drops).hasSize(6);
            assertThat(start.size() + checks.size() + catchUp.size() + drops.size()).isEqualTo(statements(CONTRACT).size());
            start.forEach(db::execute);
            assertThat(rows(db, checks.get(0))).containsExactly("23 K7 dài " + "x".repeat(53) + " 1 0",
                    "1500 K7 code cũ thêm 0 0");                                             // 1a
            assertThat(rows(db, checks.get(1))).isEmpty();                                   // 1b
            assertThat(rows(db, checks.get(2))).containsExactly(                             // 1c
                    "abcdefghijklmnopqrst - Mã dài K7 LEARNING_TOPIC_DELETED 0",
                    "pay Thanh toán (code cũ) Thanh toán K7 LEARNING_TOPIC_UPDATED 1",
                    "tK7new Chủ đề code cũ - LEARNING_TOPIC_CREATED 1",
                    "tQ1 Chủ đề lớn Chủ đề K7 mới LEARNING_TOPIC_UPDATED 0",
                    "tQ2 Chủ đề lớn - LEARNING_TOPIC_DELETED 0");
            assertThat(rows(db, checks.get(3))).containsExactlyInAnyOrder("824 23 1 0", "824 1500 1 1");  // 1d
            assertThat(rows(db, checks.get(4))).containsExactly("824 832 1");               // 1e, posts
            assertThat(rows(db, checks.get(5))).containsExactly("811 pay pay,tq1 1", "812 tq2 - 0",   // 1e, phrases
                    "813 pay - 0", "814 pay - 1", "815 tk7new - 1");
            assertThat(rows(db, checks.get(6))).containsExactly("842 LIVING - 1",            // 1f
                    "843 PROCEDURES STUDY_WORK 1");
            assertThat(rows(db, checks.get(7))).containsExactly("853 HEALTH - 1", "854 - WORK 0");
            assertThat(rows(db, checks.get(8))).containsExactly("K7 blog topic ids free");  // 1g

            // (f2) Right before K8's V42 (header item 2): the interests on topic 1501 (deleted by older code) and 23
            // (deleted by the K7 code, chosen through older code) would stop a foreign key like V42's; checks 1a and
            // 1g, the copy of the blog topics older code added and the DELETE of section 3 on user_interest_topics
            // leave only topics of the catalogue
            String deleteInterests = drops.stream().filter(s -> s.startsWith("DELETE uit FROM user_interest_topics"))
                    .findFirst().orElseThrow();
            List<String> beforeV42 = List.of(checks.get(0), checks.get(8), catchUp.get(0), deleteInterests);
            assertThat(beforeV42.get(0)).contains("AS deleted_by_new_code");
            assertThat(beforeV42.get(1)).contains("k7_guard");
            assertThat(beforeV42.get(2)).startsWith("INSERT INTO catalog_items (id, scope");
            assertThat(interests(db)).containsExactly(20L, 22L, 23L, 1500L, 1501L);
            String likeV42 = "ALTER TABLE user_interest_topics ADD CONSTRAINT k7_like_v42 FOREIGN KEY (topic_id) "
                    + "REFERENCES catalog_items (id)";
            assertThat(errorCode(() -> db.execute(likeV42))).isEqualTo(1452);
            assertThat(rows(db, beforeV42.get(0))).hasSize(2);
            assertThat(db.queryForObject(beforeV42.get(1), String.class)).isEqualTo("K7 blog topic ids free");
            db.execute(beforeV42.get(2));
            db.execute(beforeV42.get(3));
            assertThat(interests(db)).containsExactly(20L, 22L, 1500L);
            db.execute(likeV42);
            db.execute("ALTER TABLE user_interest_topics DROP FOREIGN KEY k7_like_v42");

            // (g) The catch-up, twice without change: the old code's blog topic with its id, the post's links (not the
            // deleted topic 23, not post 823's place a second time), the learning topic older code added and the one
            // it renamed last (not tQ1, renamed by the K7 code since), the phrase topics older code wrote last (811,
            // 814 by its created_at, 815 by its log row; not 812 and 813, whose topics the K7 code removed), the
            // FAQ entries and guides older code wrote, and none of the K7 code's (841, 851 stays without a topic, 852)
            catchUp.forEach(db::execute);
            String once = db.queryForObject(FINGERPRINT, String.class);
            catchUp.forEach(db::execute);
            assertThat(db.queryForObject(FINGERPRINT, String.class)).isEqualTo(once);
            assertThat(db.queryForList("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id >= 20 ORDER BY id",
                    Long.class)).containsExactly(20L, 22L, 1500L);
            assertThat(db.queryForList(String.format(POST_LINKS, "823, 824"), String.class))
                    .containsExactly("823 - 832", "824 - 832", "824 1500 -");
            assertThat(db.queryForList("""
                    SELECT CONCAT(code, ' ', name, ' ', icon) FROM catalog_items WHERE scope = 'LEARNING_TOPIC'
                    ORDER BY code""", String.class)).containsExactly(
                    "abcdefghijklmnopqrst Mã dài K7 train", "pay Thanh toán (code cũ) payments",
                    "tK7new Chủ đề code cũ label", "tQ1 Chủ đề K7 mới label");
            assertThat(db.queryForList("""
                    SELECT CONCAT(l.phrase_id, ' ', c.code) FROM content_links l
                    JOIN catalog_items c ON c.id = l.topic_id AND c.scope = 'LEARNING_TOPIC'
                    ORDER BY l.phrase_id, BINARY c.code""", String.class))
                    .containsExactly("811 pay", "814 pay", "815 tK7new");
            assertThat(db.queryForList("""
                    SELECT CONCAT(f.id, ' ', IFNULL(c.code, '-')) FROM faq_entries f
                    LEFT JOIN catalog_items c ON c.id = f.topic_id WHERE f.id BETWEEN 841 AND 843
                    UNION ALL
                    SELECT CONCAT(g.id, ' ', IFNULL(c.code, '-')) FROM guide_items g
                    LEFT JOIN catalog_items c ON c.id = g.topic_id WHERE g.id BETWEEN 851 AND 854
                    ORDER BY 1""", String.class)).containsExactly("841 LIVING", "842 LIVING", "843 PROCEDURES",
                    "851 -", "852 STUDY", "853 HEALTH", "854 WORK");
            // the catch-up keeps the time older code saved those rows (updated_at is ON UPDATE CURRENT_TIMESTAMP)
            assertThat(db.queryForList("""
                    SELECT CONCAT(id, ' ', DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s')) FROM faq_entries
                    WHERE id IN (842, 843)
                    UNION ALL
                    SELECT CONCAT(id, ' ', DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s')) FROM guide_items WHERE id = 853
                    ORDER BY 1""", String.class)).containsExactly("842 2026-03-02 02:02:02",
                    "843 2026-03-03 03:03:03", "853 2026-03-05 05:05:05");
            // what is left in the checks is only what section 2 cannot decide (section_2 = 0)
            assertThat(rows(db, checks.get(0))).containsExactly("23 K7 dài " + "x".repeat(53) + " 1 0");
            assertThat(rows(db, checks.get(2))).containsExactly(
                    "abcdefghijklmnopqrst - Mã dài K7 LEARNING_TOPIC_DELETED 0",
                    "tQ1 Chủ đề lớn Chủ đề K7 mới LEARNING_TOPIC_UPDATED 0",
                    "tQ2 Chủ đề lớn - LEARNING_TOPIC_DELETED 0");
            assertThat(rows(db, checks.get(3))).containsExactly("824 23 0 0");
            assertThat(rows(db, checks.get(4))).isEmpty();
            assertThat(rows(db, checks.get(5))).containsExactly("812 tq2 - 0", "813 pay - 0");
            assertThat(rows(db, checks.get(6))).isEmpty();
            assertThat(rows(db, checks.get(7))).containsExactly("854 - WORK 0");

            // (h) The drops: the old tables and columns go, the key on catalog_items comes back with its cascade;
            // nothing is left to migrate
            drops.forEach(db::execute);
            assertChecks(db, "checks-after-contract.sql", 4);
            assertThat(tables(db, dropped(drops))).isZero();
            assertThat(interests(db)).containsExactly(20L, 22L, 1500L);
            assertThat(db.queryForObject(FINGERPRINT, String.class)).isEqualTo(once);
            Flyway latest = flyway(schema, "54");       // V55 is what just ran by hand
            latest.migrate();
            assertThat(latest.validateWithResult().validationSuccessful).isTrue();
            // K8's V42 ran after this contract: the interests left are its INTEREST rows
            assertThat(db.queryForList("SELECT topic_id FROM interactions WHERE user_id = 802 AND kind = 'INTEREST' "
                    + "ORDER BY topic_id", Long.class)).containsExactly(20L, 22L, 1500L);
        });
    }

    @Test
    void aDatabaseWithoutOldRowsGetsTheListsAndTheNewRulesHold() throws Exception {
        onFreshSchema("asvsj_k7_new_", "40", (db, schema) -> {
            // A topic deleted long ago that only the activity log still names: the reserve starts after it
            db.update("""
                    INSERT INTO activity_logs (action, target_type, target_id, description)
                    VALUES ('BLOG_TOPIC_DELETED', 'BLOG_TOPIC', 700, 'K7 fixture')""");
            assertThat(flyway(schema, "41").migrate().migrationsExecuted).isEqualTo(1);
            assertChecks(db);
            assertThat(db.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'", Long.class))
                    .isEqualTo(1700L);
            assertThat(db.queryForList("SELECT CONCAT(scope, '=', COUNT(*)) FROM catalog_items GROUP BY scope ORDER BY scope",
                    String.class)).containsExactly("BLOG_TOPIC=14", "FAQ_TOPIC=6", "GUIDE_STAGE=4", "GUIDE_TOPIC=8");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM content_links", Integer.class)).isZero();
            assertThat(db.queryForList("""
                    SELECT constraint_name FROM information_schema.table_constraints
                    WHERE table_schema = DATABASE() AND table_name IN ('catalog_items', 'content_links')
                    ORDER BY constraint_name""", String.class)).containsExactly(
                    "ck_catalog_code", "ck_catalog_code_length", "ck_catalog_icon", "ck_catalog_name_length",
                    "ck_catalog_other", "ck_catalog_scope", "ck_catalog_stage", "ck_clink_phrase_topic",
                    "ck_clink_source", "ck_clink_target", "fk_clink_blog", "fk_clink_phrase", "fk_clink_place",
                    "fk_clink_topic", "PRIMARY", "PRIMARY", "uq_catalog_blog_topic_name", "uq_catalog_scope_code",
                    "uq_clink_blog_place", "uq_clink_blog_topic", "uq_clink_phrase_topic");
            assertThat(db.queryForList("""
                    SELECT CONCAT(table_name, ':', constraint_name, ':', delete_rule) FROM information_schema.referential_constraints
                    WHERE constraint_schema = DATABASE()
                      AND (table_name = 'content_links' OR referenced_table_name = 'catalog_items')
                    ORDER BY table_name, constraint_name""", String.class)).containsExactly(
                    "content_links:fk_clink_blog:CASCADE", "content_links:fk_clink_phrase:CASCADE",
                    "content_links:fk_clink_place:NO ACTION", "content_links:fk_clink_topic:NO ACTION",
                    "faq_entries:fk_faq_catalog_topic:NO ACTION", "guide_items:fk_guide_catalog_topic:NO ACTION");

            constraintsHold(db);
            locksOfOneListDoNotWaitForAnother(schema,
                    db.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC'", Integer.class));
            contractFlagsABlogTopicNameTheCatalogueHolds(db);
            contractStopsOnAnIdTakenByAnotherList(db);

            assertThat(flyway(schema, "41").migrate().migrationsExecuted).isZero();
        });
    }

    // ---------------------------------------------------------------- rules of the new tables

    private void constraintsHold(JdbcTemplate db) {
        long user = 1L;   // the V19 content account of every fresh database
        db.update("""
                INSERT INTO blogs (id, author_id, blog_type, title, content, status)
                VALUES (861, ?, 'POST', 'Bài K7', 'x', 'PUBLISHED'), (862, ?, 'POST', 'Bài K7 hai', 'x', 'PUBLISHED')""",
                user, user);
        db.update("""
                INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by)
                VALUES (871, (SELECT MIN(id) FROM place_categories), 'PHRASE', 'K7五', 'k7 go', 'K7 năm', ?)""", user);
        db.update("""
                INSERT INTO places (id, name_vi, category_id, source, status, lat, lng, created_by)
                VALUES (881, 'Ga K7', (SELECT MIN(id) FROM place_categories), 'TEAM', 'ACTIVE', 35.7, 139.7, ?)""", user);
        long blogTopic = db.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Nhà ở'",
                Long.class);

        // names: a blog topic name is unique within the blog topics, accents and case ignored as before
        assertFails(db, "INSERT INTO catalog_items (scope, name) VALUES ('BLOG_TOPIC', 'nha o')", 1062,
                "uq_catalog_blog_topic_name");
        db.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', 'k7a', 'K7 trùng', 'label')");
        db.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', 'k7b', 'K7 trùng', 'label')");
        db.update("INSERT INTO catalog_items (scope, name) VALUES ('BLOG_TOPIC', 'K7 trùng')");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE name = 'K7 trùng'", Integer.class))
                .isEqualTo(3);
        // codes: unique within a list, case ignored as learning_topics.id was
        assertFails(db, "INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', 'K7A', 'x', 'label')",
                1062, "uq_catalog_scope_code");
        db.update("INSERT INTO catalog_items (scope, code, name) VALUES ('FAQ_TOPIC', 'k7a', 'Cùng mã, danh sách khác')");

        // the CHECKs of catalog_items
        assertFails(db, "INSERT INTO catalog_items (scope, code, name) VALUES ('TAG', 'x', 'x')", 3819, "ck_catalog_scope");
        assertFails(db, "INSERT INTO catalog_items (scope, name, icon) VALUES ('LEARNING_TOPIC', 'x', 'label')", 3819,
                "ck_catalog_code");
        assertFails(db, "INSERT INTO catalog_items (scope, code, name, icon) VALUES ('GUIDE_STAGE', 'MID', 'x', 'flag')",
                3819, "ck_catalog_stage");
        assertFails(db, "INSERT INTO catalog_items (scope, code, name, is_other) VALUES ('FAQ_TOPIC', 'k7o', 'x', TRUE)",
                3819, "ck_catalog_other");
        assertFails(db, "INSERT INTO catalog_items (scope, name) VALUES ('BLOG_TOPIC', '" + "y".repeat(61) + "')", 3819,
                "ck_catalog_name_length");
        db.update("INSERT INTO catalog_items (scope, name) VALUES ('BLOG_TOPIC', '" + "y".repeat(60) + "')");
        assertFails(db, "INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', '"
                + "c".repeat(21) + "', 'x', 'label')", 3819, "ck_catalog_code_length");
        assertFails(db, "INSERT INTO catalog_items (scope, code, name) VALUES ('LEARNING_TOPIC', 'k7c', 'x')", 3819,
                "ck_catalog_icon");
        long learning = db.queryForObject("SELECT id FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = 'k7a'",
                Long.class);

        // content_links: one source, one target, a phrase only on a topic
        assertFails(db, "INSERT INTO content_links (blog_id, phrase_id, topic_id) VALUES (861, 871, " + blogTopic + ")",
                3819, "ck_clink_source");
        assertFails(db, "INSERT INTO content_links (topic_id) VALUES (" + blogTopic + ")", 3819, "ck_clink_source");
        assertFails(db, "INSERT INTO content_links (blog_id, topic_id, place_id) VALUES (861, " + blogTopic + ", 881)",
                3819, "ck_clink_target");
        assertFails(db, "INSERT INTO content_links (blog_id) VALUES (861)", 3819, "ck_clink_target");
        assertFails(db, "INSERT INTO content_links (phrase_id, place_id) VALUES (871, 881)", 3819, "ck_clink_phrase_topic");
        db.update("INSERT INTO content_links (blog_id, topic_id) VALUES (861, ?), (862, ?)", blogTopic, blogTopic);
        db.update("INSERT INTO content_links (blog_id, place_id) VALUES (861, 881), (862, 881)");
        db.update("INSERT INTO content_links (phrase_id, topic_id) VALUES (871, ?)", learning);
        assertFails(db, "INSERT INTO content_links (blog_id, topic_id) VALUES (861, " + blogTopic + ")", 1062,
                "uq_clink_blog_topic");
        assertFails(db, "INSERT INTO content_links (blog_id, place_id) VALUES (861, 881)", 1062, "uq_clink_blog_place");
        assertFails(db, "INSERT INTO content_links (phrase_id, topic_id) VALUES (871, " + learning + ")", 1062,
                "uq_clink_phrase_topic");
        // a linked topic cannot go; a deleted post or phrase takes its links along
        assertFails(db, "DELETE FROM catalog_items WHERE id = " + learning, 1451, "fk_clink_topic");
        db.update("DELETE FROM blogs WHERE id = 861");
        db.update("DELETE FROM phrases WHERE id = 871");
        assertThat(db.queryForList("SELECT CONCAT(IFNULL(blog_id, '-'), ' ', IFNULL(phrase_id, '-')) FROM content_links "
                + "ORDER BY id", String.class)).containsExactly("862 -", "862 -");
        db.update("DELETE FROM catalog_items WHERE id = ?", learning);

        // guide stages keep their four codes once the contract drops the stage table and its key
        assertFails(db, "INSERT INTO guide_items (stage_code, title) VALUES ('MID', 'Cẩm nang K7')", 3819,
                "ck_gitem_stage");
        // the K7 code writes an FAQ entry with its topic id only (the code of before still writes the code, after-v41.sql)
        db.update("""
                INSERT INTO faq_entries (question, answer, topic_id, published, created_by, updated_by)
                VALUES ('Câu hỏi K7 mới?', 'Trả lời.', (SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC'
                AND code = 'LIVING'), TRUE, ?, ?)""", user, user);
        assertThat(db.queryForObject("""
                SELECT c.code FROM faq_entries f JOIN catalog_items c ON c.id = f.topic_id
                WHERE f.question = 'Câu hỏi K7 mới?'""", String.class)).isEqualTo("LIVING");
        // FaqService then copies the code into the old column; a topic only the catalogue holds (the FAQ topic k7a
        // above: the old foreign key refuses its code) leaves the old column empty instead of failing the save
        db.update("""
                INSERT INTO faq_entries (question, answer, topic_id, published, created_by, updated_by)
                VALUES ('Câu hỏi K7 chủ đề mới?', 'Trả lời.', (SELECT id FROM catalog_items WHERE scope = 'FAQ_TOPIC'
                AND code = 'k7a'), TRUE, ?, ?)""", user, user);
        for (String question : List.of("Câu hỏi K7 mới?", "Câu hỏi K7 chủ đề mới?")) {
            copyTopicCode(db, "faq_entries",
                    db.queryForObject("SELECT id FROM faq_entries WHERE question = ?", Long.class, question));
        }
        assertChecks(db, "checks-mirror-v41.sql", 2);
    }

    /**
     * Exam C4: "Chủ đề blog" (Moderator) and the learning topics (Academic Manager) lock the rows of their own list
     * through uq_catalog_scope_code, so one never waits for the other even before InnoDB has statistics for the new
     * table (without the index hint both read the whole table through PRIMARY and wait); a lock of the same list still
     * waits.
     */
    private void locksOfOneListDoNotWaitForAnother(String schema, int blogTopics) throws SQLException {
        String academicLock = constant(AcademicRepository.class, "LOCK_TOPIC_NAMES");
        String moderatorLock = constant(ModeratorTopicRepository.class, "LOCK_ALL");
        assertThat(academicLock).contains("FORCE INDEX (uq_catalog_scope_code)").contains("'LEARNING_TOPIC'");
        assertThat(moderatorLock).contains("FORCE INDEX (uq_catalog_scope_code)").contains("'BLOG_TOPIC'");
        try (Connection a = dataSource.getConnection(); Connection b = dataSource.getConnection()) {
            String catalogA = a.getCatalog();
            String catalogB = b.getCatalog();
            int isolationA = a.getTransactionIsolation();
            int isolationB = b.getTransactionIsolation();
            try {
                for (Connection c : List.of(a, b)) {
                    c.setCatalog(schema);
                    c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                }
                try (Statement s = a.createStatement()) {
                    s.execute("ALTER TABLE catalog_items STATS_AUTO_RECALC = 0");
                    s.executeUpdate("INSERT INTO catalog_items (scope, code, name, icon) VALUES "
                            + "('LEARNING_TOPIC', 'lk1', 'Khóa một', 'label'), ('LEARNING_TOPIC', 'lk2', 'Khóa hai', 'label')");
                }
                a.setAutoCommit(false);
                b.setAutoCommit(false);
                try (Statement s = b.createStatement()) {
                    s.execute("SET SESSION innodb_lock_wait_timeout = 1");
                }
                assertThat(readAll(a, academicLock)).isGreaterThanOrEqualTo(2);
                long started = System.nanoTime();
                assertThat(readAll(b, moderatorLock)).isEqualTo(blogTopics);
                assertThat((System.nanoTime() - started) / 1_000_000).as("ms waited").isLessThan(1000);
                b.commit();
                SQLException same = (SQLException) catchThrowable(() -> readAll(b, academicLock));
                assertThat((Throwable) same).as("a lock of the same list waits").isNotNull();
                assertThat(same.getErrorCode()).isEqualTo(1205);
            } finally {
                for (Connection c : List.of(a, b)) {
                    c.rollback();
                    c.setAutoCommit(true);
                    try (Statement s = c.createStatement()) {
                        s.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                    }
                }
                a.setTransactionIsolation(isolationA);
                b.setTransactionIsolation(isolationB);
                a.setCatalog(catalogA);
                b.setCatalog(catalogB);
            }
        }
    }

    /**
     * Review K7-review-2 m2: check 1a flags (name_taken) a blog topic older code added under a name a topic of the
     * catalogue already holds as uq_catalog_blog_topic_name compares names (accents and case ignored), because section 2
     * cannot copy it: its first statement stops with error 1062 before it writes anything. Renamed as the contract's
     * header item 4 says, the row is copied. A name that differs only by trailing spaces is another name (NO PAD) and
     * is copied as it is. Everything added here is taken away again.
     */
    private void contractFlagsABlogTopicNameTheCatalogueHolds(JdbcTemplate db) {
        List<List<String>> parts = sections(CONTRACT);
        String check1a = parts.get(1).get(0);
        String copyBlogTopics = parts.get(2).get(0);
        assertThat(check1a).contains("AS name_taken");
        assertThat(copyBlogTopics).startsWith("INSERT INTO catalog_items (id, scope");
        assertThat(rows(db, check1a)).isEmpty();
        List<String> fixture = statements(FIXTURES.resolve("name-taken-v41.sql"));
        assertThat(fixture).hasSize(3);
        String copied = """
                SELECT CONCAT(id, ' [', name, ']') FROM catalog_items
                WHERE scope = 'BLOG_TOPIC' AND id IN (650, 651) ORDER BY id""";
        // the K7 code adds "Du lịch K7" (no id given, as ModeratorTopicRepository), then older code adds its two topics
        db.update("INSERT INTO catalog_items (scope, name, sort_order) VALUES ('BLOG_TOPIC', 'Du lịch K7', 30)");
        long added = db.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Du lịch K7'",
                Long.class);
        db.execute(fixture.get(0));
        assertThat(rows(db, check1a)).containsExactly("650 du lich k7 0 1", "651 Đi lại   0 0");
        assertFails(db, copyBlogTopics, 1062, "uq_catalog_blog_topic_name");
        assertThat(db.queryForList(copied, String.class)).isEmpty();
        // resolved by hand (header item 4): section 2 copies both rows, each under its own name
        db.execute(fixture.get(1));
        assertThat(rows(db, check1a)).containsExactly("650 du lich k7 (2) 0 0", "651 Đi lại   0 0");
        db.execute(copyBlogTopics);
        assertThat(db.queryForList(copied, String.class)).containsExactly("650 [du lich k7 (2)]", "651 [Đi lại  ]");
        assertThat(rows(db, check1a)).isEmpty();

        db.update("DELETE FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id IN (650, 651, ?)", added);
        db.execute(fixture.get(2));
        assertThat(rows(db, check1a)).isEmpty();
    }

    /**
     * Exam C2 and review F4: check 1g of the contract stops the script (error 1242) when an id older code gave a blog
     * topic reached the ids V41 reserved, whether the catalogue holds it in another list or as a blog topic the K7
     * code added.
     */
    private void contractStopsOnAnIdTakenByAnotherList(JdbcTemplate db) {
        String guard = statements(CONTRACT).stream().filter(s -> s.contains("k7_guard")).findFirst().orElseThrow();
        assertThat(db.queryForObject(guard, String.class)).isEqualTo("K7 blog topic ids free");
        List<String> takenBlogId = statements(FIXTURES.resolve("taken-blog-id-v41.sql"));
        assertThat(takenBlogId).hasSize(2);
        assertThat(db.queryForObject("SELECT MAX(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC'", Long.class))
                .as("a blog topic the K7 code added after the reserve").isGreaterThanOrEqualTo(
                        db.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'", Long.class));
        db.execute(takenBlogId.get(0));
        assertThat(errorCode(() -> db.queryForObject(guard, String.class))).isEqualTo(1242);
        db.execute(takenBlogId.get(1));
        assertThat(db.queryForObject(guard, String.class)).isEqualTo("K7 blog topic ids free");
        for (String statement : statements(FIXTURES.resolve("taken-id-v41.sql"))) {
            db.execute(statement);
        }
        assertThat(errorCode(() -> db.queryForObject(guard, String.class))).isEqualTo(1242);
    }

    // ---------------------------------------------------------------- helpers

    private interface SchemaBody {
        void run(JdbcTemplate db, String schema) throws Exception;
    }

    /** Runs {@code body} on a connection whose current database is a new random schema migrated to {@code target}. */
    private void onFreshSchema(String prefix, String target, SchemaBody body) throws Exception {
        String s = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, target).migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    body.run(new JdbcTemplate(new SingleConnectionDataSource(connection, true)), s);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private static void assertChecks(JdbcTemplate db) {
        assertChecks(db, "checks-v41.sql", 14);
    }

    /** Every statement of the fixture answers one row (name, ok) with ok 1. */
    private static void assertChecks(JdbcTemplate db, String fixture, int count) {
        List<String> checks = statements(FIXTURES.resolve(fixture));
        assertThat(checks).hasSize(count);
        for (String check : checks) {
            Map<String, Object> row = db.queryForMap(check);
            Object ok = row.get("ok");
            assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                    .isEqualTo(1);
        }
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
                line.append(value == null ? "-" : value instanceof Boolean flag ? (flag ? "1" : "0") : value.toString());
            }
            return line.toString();
        });
    }

    private static void assertFails(JdbcTemplate db, String sql, int code, String constraint) {
        Throwable failure = catchThrowable(() -> db.execute(sql));
        assertThat(failure).as(sql).isNotNull();
        SQLException cause = sqlException(failure);
        assertThat((Throwable) cause).as(sql).isNotNull();
        assertThat(cause.getErrorCode()).as(sql).isEqualTo(code);
        assertThat(cause.getMessage()).as(sql).contains(constraint);
    }

    private static int errorCode(Runnable statement) {
        SQLException cause = sqlException(catchThrowable(statement::run));
        return cause == null ? -1 : cause.getErrorCode();
    }

    /**
     * What the code between K7 and V55 did after it saved an FAQ entry or a guide by its topic id: the code of that topic
     * into the old column, the time of the row unchanged; a code the old foreign key refuses leaves it empty.
     */
    private static void copyTopicCode(JdbcTemplate db, String table, long id) {
        try {
            db.update("UPDATE " + table + " t LEFT JOIN catalog_items c ON c.id = t.topic_id "
                    + "SET t.topic_code = c.code, t.updated_at = t.updated_at WHERE t.id = ?", id);
        } catch (DataIntegrityViolationException unknownToTheOldTable) {
            // the column stays as it is
        }
    }

    private static SQLException sqlException(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e;
            }
        }
        return null;
    }

    /** Runs a locking read and reads every row; the number of rows. */
    private static int readAll(Connection connection, String sql) throws SQLException {
        int n = 0;
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                n++;
            }
        }
        return n;
    }

    private static String constant(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return (String) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code DevDataSeeder.hasCatalog}: whether the seeder may load its sample content into this database. */
    private static boolean hasCatalog(JdbcTemplate db) {
        try {
            Method method = DevDataSeeder.class.getDeclaredMethod("hasCatalog", JdbcTemplate.class);
            method.setAccessible(true);
            return (Boolean) method.invoke(null, db);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The tables the DROP TABLE statements name. */
    private static List<String> dropped(List<String> drops) {
        List<String> names = drops.stream().filter(d -> d.startsWith("DROP TABLE "))
                .flatMap(d -> Arrays.stream(d.substring("DROP TABLE ".length()).split(","))).map(String::strip).toList();
        assertThat(names).hasSize(8);
        return names;
    }

    private static int tables(JdbcTemplate db, List<String> names) {
        return db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                + "AND table_name IN ('" + String.join("', '", names) + "')", Integer.class);
    }

    /** The "Chủ đề quan tâm" of the fixtures' Member 802. */
    private static List<Long> interests(JdbcTemplate db) {
        return db.queryForList("SELECT topic_id FROM user_interest_topics WHERE user_id = 802 ORDER BY topic_id", Long.class);
    }

    private static final Pattern SECTION = Pattern.compile("^-- -+ (\\d)\\. ");

    /**
     * The statements of the contract by section: index 0 = what comes before section 1 (the start), then sections 1, 2
     * and 3 at their divider lines ("-- ----- 1. checks ...").
     */
    private static List<List<String>> sections(Path file) {
        try {
            List<List<String>> parts = new ArrayList<>();
            StringBuilder part = new StringBuilder();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Matcher divider = SECTION.matcher(line);
                if (divider.find()) {
                    parts.add(split(part.toString()));
                    assertThat(Integer.parseInt(divider.group(1))).isEqualTo(parts.size());
                    part.setLength(0);
                } else {
                    part.append(line).append('\n');
                }
            }
            parts.add(split(part.toString()));
            assertThat(parts).hasSize(4);
            return parts;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> split(String sql) {
        String code = Arrays.stream(sql.split("\n")).filter(line -> !line.strip().startsWith("--"))
                .map(line -> line.replaceFirst(";\\s+--\\s.*$", ";")).reduce("", (a, b) -> a + "\n" + b);
        return Arrays.stream(code.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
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
