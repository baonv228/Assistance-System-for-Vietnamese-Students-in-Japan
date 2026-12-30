package com.sep490.vsa.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The end of the database slimming (docs/database/rut-gon-50-bang): V49–V59 drop the old tables, 52 tables stay. A later
 * migration that adds or drops a table changes the list here, on purpose. And the three scripts that must not drop anything while older code has written into the old tables since the copy (V56,
 * V58, V59) stop first, with every old table still there.
 * <p>
 * Runs on fresh random schemas of the local test server through the DataSource of the context the asvsj_test flow
 * tests already share; the schemas are dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SlimDatabaseFlowTest {

    /** The 52 tables of README §3 (flyway_schema_history is Flyway's own). */
    private static final List<String> TABLES = List.of(
            "activity_logs", "areas", "assistant_conversations", "assistant_messages", "banned_keywords", "blogs",
            "catalog_items", "chat_conversations", "chat_files", "chat_keys", "chat_messages", "comments",
            "content_links", "emergency_contacts", "events", "faq_entries", "faq_sources", "guide_items",
            "guide_preparation_tasks", "guide_sections", "interactions", "kb_chunks", "kb_documents",
            "legal_documents", "media", "moderation_scans", "notifications", "phrases", "place_categories",
            "place_closed_reports", "places", "point_transactions", "prefectures", "push_subscriptions",
            "reason_options", "report_cases", "reports", "reviews", "system_settings", "tag_requests", "tag_types",
            "usage_counters", "user_daily_quests", "user_quest_days", "user_tokens", "users", "work_books",
            "work_pay_records", "work_place_wages", "work_places", "work_rules", "work_shifts");

    /** Columns of tables that stay, dropped with the old tables. */
    private static final List<String> DROPPED_COLUMNS = List.of("users.coins", "user_daily_quests.coins",
            "faq_entries.topic_code", "guide_items.topic_code");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aNewDatabaseEndsWithExactlyFiftyTwoTables() {
        String s = schema();
        try {
            flyway(s, "latest").migrate();
            assertThat(TABLES).hasSize(52);
            assertThat(tables(s)).containsExactlyElementsOf(TABLES);
            assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.views WHERE table_schema = ?",
                    String.class, s)).containsExactly("v_place_rating");
            assertThat(jdbc.queryForList("SELECT * FROM `" + s + "`.v_place_rating")).as("the view still reads")
                    .isEmpty();
            assertThat(jdbc.queryForList("SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns "
                    + "WHERE table_schema = ?", String.class, s)).doesNotContainAnyElementsOf(DROPPED_COLUMNS);
            // no key points at a table that is gone, and every version is a success
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.referential_constraints r
                    WHERE r.constraint_schema = ? AND NOT EXISTS (SELECT 1 FROM information_schema.tables t
                      WHERE t.table_schema = r.unique_constraint_schema AND t.table_name = r.referenced_table_name)""",
                    Integer.class, s)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `" + s + "`.flyway_schema_history WHERE success = 0",
                    Integer.class)).isZero();
            assertThat(flyway(s, "latest").migrate().migrationsExecuted).isZero();
            assertThat(flyway(s, "latest").validateWithResult().validationSuccessful).isTrue();
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    @Test
    void theScriptsStopBeforeDroppingWhatOlderCodeWroteAfterTheCopy() {
        String s = schema();
        try {
            flyway(s, "55").migrate();
            long low = user(s, "slim-low@test.local");
            long high = user(s, "slim-high@test.local");
            jdbc.update("INSERT INTO `" + s + "`.blogs (author_id, blog_type, title, content, status) "
                    + "VALUES (?, 'POST', 'Slim', 'Nội dung thử', 'PUBLISHED')", low);
            long blog = jdbc.queryForObject("SELECT MAX(id) FROM `" + s + "`.blogs", Long.class);

            // V56 (K8): a like of the code before V42
            jdbc.update("INSERT INTO `" + s + "`.blog_likes (blog_id, user_id) VALUES (?, ?)", blog, high);
            stops(s, "56");
            jdbc.update("DELETE FROM `" + s + "`.blog_likes");
            goesOn(s, "57");

            // V58 (K10): the code before V44 read a conversation further than the new column says
            jdbc.update("INSERT INTO `" + s + "`.chat_conversations (user_low_id, user_high_id, started_by) "
                    + "VALUES (?, ?, ?)", low, high, low);
            long conversation = jdbc.queryForObject("SELECT MAX(id) FROM `" + s + "`.chat_conversations", Long.class);
            jdbc.update("INSERT INTO `" + s + "`.chat_members (conversation_id, user_id, state, last_read_id, updated_at) "
                    + "VALUES (?, ?, 'ACCEPTED', 7, '2026-01-01 00:00:00')", conversation, low);
            stops(s, "58");
            jdbc.update("DELETE FROM `" + s + "`.chat_members");
            goesOn(s, "58");

            // V59 (K11): a vacation of the code before V48, then a changed minimum wage
            jdbc.update("INSERT INTO `" + s + "`.work_vacations (user_id, name, start_date, end_date) "
                    + "VALUES (?, 'Nghỉ xuân', '2027-02-01', '2027-03-31')", low);
            stops(s, "59");
            jdbc.update("DELETE FROM `" + s + "`.work_vacations");
            jdbc.update("UPDATE `" + s + "`.work_min_wages SET hourly_yen = hourly_yen + 1, "
                    + "updated_at = CURRENT_TIMESTAMP + INTERVAL 1 MINUTE ORDER BY id LIMIT 1");
            stops(s, "59");
            jdbc.update("UPDATE `" + s + "`.work_min_wages SET hourly_yen = hourly_yen - 1 ORDER BY id LIMIT 1");
            goesOn(s, "59");
            assertThat(tables(s)).containsExactlyElementsOf(TABLES);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Migrating to {@code version} fails and no table is gone; the failed row of the history is taken away again. */
    private void stops(String s, String version) {
        List<String> before = tables(s);
        assertThatThrownBy(() -> flyway(s, version).migrate()).as("V" + version).isInstanceOf(FlywayException.class)
                .hasMessageContaining("3141");
        assertThat(tables(s)).isEqualTo(before);
        assertThat(jdbc.update("DELETE FROM `" + s + "`.flyway_schema_history WHERE version = ? AND success = 0", version))
                .isEqualTo(1);
    }

    private void goesOn(String s, String version) {
        assertThat(flyway(s, version).migrate().success).isTrue();
    }

    private static String schema() {
        return "asvsj_slim_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }

    private List<String> tables(String schema) {
        return new ArrayList<>(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = ? AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                ORDER BY table_name""", String.class, schema));
    }

    private long user(String schema, String email) {
        jdbc.update("INSERT INTO `" + schema + "`.users (email, display_name, role, status, is_adult_confirmed) "
                + "VALUES (?, 'Slim', 'USER', 'ACTIVE', TRUE)", email);
        return jdbc.queryForObject("SELECT id FROM `" + schema + "`.users WHERE email = ?", Long.class, email);
    }
}
