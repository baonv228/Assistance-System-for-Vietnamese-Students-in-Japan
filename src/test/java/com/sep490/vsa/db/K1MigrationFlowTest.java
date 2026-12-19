package com.sep490.vsa.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Block K1 of the database refactor (docs/database/rut-gon-50-bang), migration V35: the two unused tables
 * {@code appeals} (no appeals, user decision) and {@code category_google_types} (Google Places is gone) are dropped;
 * {@code featured_snapshots}, {@code daily_phrases} and {@code web_push_keys} stay until the contract step
 * (contract/K1.sql), since the code deployed before K1 still reads them.
 * <p>
 * Runs Flyway on a fresh random schema of the local test server, through the DataSource of a context the other
 * asvsj_test flow tests already share (same properties as AdminInsightFlowTest, so no new context): first up to V34 with
 * rows in the old tables, then V35, then once more (nothing left to apply). The schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K1MigrationFlowTest {

    private static final List<String> DROPPED = List.of("appeals", "category_google_types");
    private static final List<String> KEPT_UNTIL_CONTRACT = List.of("featured_snapshots", "daily_phrases", "web_push_keys");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v35DropsAppealsAndTheGoogleTypesAndKeepsTheRest() {
        String s = "asvsj_k1_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            // (a) At V34 the five tables exist; an appeal decided by a Moderator holds its user (fk_appeal_decider)
            flyway(s, "34").migrate();
            assertThat(tables(s, DROPPED)).isEqualTo(2);
            assertThat(tables(s, KEPT_UNTIL_CONTRACT)).isEqualTo(3);
            long member = user(s, "k1-member@test.local", "USER");
            long moderator = user(s, "k1-moderator@test.local", "MODERATOR");
            jdbc.update("INSERT INTO `" + s + "`.appeals (user_id, target_type, target_id, content, status, decided_by,"
                    + " decided_at, decision_note) VALUES (?, 'BLOG', 1, 'Khiếu nại thử', 'ACCEPTED', ?, NOW(), 'ok')",
                    member, moderator);
            long googleTypes = count("SELECT COUNT(*) FROM `" + s + "`.category_google_types");
            assertThat(googleTypes).isPositive();
            long categories = count("SELECT COUNT(*) FROM `" + s + "`.place_categories");
            long osmTags = count("SELECT COUNT(*) FROM `" + s + "`.category_osm_tags");
            assertThat(categories).isPositive();
            assertThatThrownBy(() -> jdbc.update("DELETE FROM `" + s + "`.users WHERE id = ?", moderator))
                    .as("the decider is held by the appeal").isInstanceOf(DataIntegrityViolationException.class);

            // (b) V35
            MigrateResult result = flyway(s, "35").migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);

            // (c) The two tables are gone, the three of the contract step are still there; V35 recorded as a success
            assertThat(tables(s, DROPPED)).isZero();
            assertThat(tables(s, KEPT_UNTIL_CONTRACT)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT success FROM `" + s + "`.flyway_schema_history WHERE version = '35'",
                    Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.referential_constraints "
                    + "WHERE constraint_schema = ? AND referenced_table_name IN ('appeals', 'category_google_types')",
                    Long.class, s)).isZero();

            // (d) Users and categories are untouched, and the decider can now be deleted (no foreign key left)
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.users WHERE id IN (" + member + ", " + moderator + ")"))
                    .isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.place_categories")).isEqualTo(categories);
            assertThat(count("SELECT COUNT(*) FROM `" + s + "`.category_osm_tags")).isEqualTo(osmTags);
            assertThat(jdbc.update("DELETE FROM `" + s + "`.users WHERE id = ?", moderator)).isEqualTo(1);

            // (e) Nothing left to apply
            assertThat(flyway(s, "35").migrate().migrationsExecuted).isZero();
            assertThat(flyway(s, "35").info().current().getVersion().getVersion()).isEqualTo("35");
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }

    private long tables(String schema, List<String> names) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_name IN ("
                + String.join(", ", names.stream().map(n -> "'" + n + "'").toList()) + ")", Long.class, schema);
    }

    private long user(String schema, String email, String role) {
        jdbc.update("INSERT INTO `" + schema + "`.users (email, display_name, role, status, is_adult_confirmed) "
                + "VALUES (?, 'K1', ?, 'ACTIVE', TRUE)", email, role);
        return jdbc.queryForObject("SELECT id FROM `" + schema + "`.users WHERE email = ?", Long.class, email);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}
