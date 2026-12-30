package com.sep490.vsa.db;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.BlogFeedRepository;
import com.sep490.vsa.feature.blog.BlogFeedRepository.Candidate;
import com.sep490.vsa.feature.blog.FeaturedPostService;
import com.sep490.vsa.feature.chat.notify.WebPushKeyStore;
import com.sep490.vsa.feature.phrase.PhraseOfDayService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The last step of block K1 (V49) against real MySQL, on a fresh random schema of the local test server: it drops exactly
 * {@code featured_snapshots}, {@code daily_phrases} and {@code web_push_keys}, and "Câu tiếng Nhật hôm nay" and "Bài nổi
 * bật" are computed without them. (The server's Web Push key pair: {@code WebPushKeyStoreTest}.) Same context properties
 * as {@link K1MigrationFlowTest}, so no new context; the schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K1ContractFlowTest {

    private static final List<String> CONTRACT_TABLES = List.of("featured_snapshots", "daily_phrases", "web_push_keys");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SystemSettings settings;

    @Test
    void v49DropsExactlyTheThreeTablesAndTheCodeWorksAfterIt() throws Exception {
        String s = "asvsj_k1_contract_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, "48").migrate();
            assertThat(tables(s, CONTRACT_TABLES)).isEqualTo(3);
            List<String> before = allTables(s);
            assertThat(flyway(s, "49").migrate().migrationsExecuted).isEqualTo(1);
            assertThat(allTables(s)).containsExactlyElementsOf(
                    before.stream().filter(t -> !CONTRACT_TABLES.contains(t)).toList());
            flyway(s, "latest").migrate();

            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate onSchema = new JdbcTemplate(new SingleConnectionDataSource(connection, true));

                    long author = user(onSchema, "k1c-author@test.local");
                    long reader = user(onSchema, "k1c-reader@test.local");
                    Instant now = Instant.now();
                    onSchema.update("""
                            INSERT INTO blogs (author_id, blog_type, title, content, status, like_count, created_at)
                            VALUES (?, 'POST', 'K1 contract', 'Nội dung thử', 'PUBLISHED', 1000000, ?)""",
                            author, Timestamp.from(now.minus(Duration.ofDays(1))));
                    long blog = onSchema.queryForObject("SELECT id FROM blogs WHERE title = 'K1 contract'", Long.class);
                    FeaturedPostService featured = new FeaturedPostService(
                            new BlogFeedRepository(new NamedParameterJdbcTemplate(onSchema), settings), settings);
                    assertThat(featured.featured(now.minus(Duration.ofDays(7))).stream().map(Candidate::blogId))
                            .contains(blog);

                    onSchema.update("""
                            INSERT INTO phrases (category_id, kind, japanese, romaji, meaning_vi, created_by, created_at)
                            VALUES ('konbini', 'PHRASE', 'これください', 'kore kudasai', 'Cho tôi cái này', ?, ?)""",
                            reader, Timestamp.from(now.minus(Duration.ofDays(2))));
                    long phrase = onSchema.queryForObject("SELECT id FROM phrases WHERE japanese = 'これください'",
                            Long.class);
                    PhraseOfDayService phraseOfDay = new PhraseOfDayService(onSchema, Clock.fixed(now, ZoneOffset.UTC));
                    assertThat(phraseOfDay.phraseOfToday().orElseThrow().id()).isEqualTo(phrase);
                    assertThat(phraseOfDay.phraseOf(LocalDate.now(Clock.fixed(now, PhraseOfDayService.JAPAN)))
                            .orElseThrow().japanese()).isEqualTo("これください");

                    // Deleting a post or a phrase no longer cascades into the dropped tables
                    assertThat(onSchema.update("DELETE FROM blogs WHERE id = ?", blog)).isEqualTo(1);
                    assertThat(onSchema.update("DELETE FROM phrases WHERE id = ?", phrase)).isEqualTo(1);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }

    private List<String> allTables(String schema) {
        return jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = ? "
                + "ORDER BY table_name", String.class, schema);
    }

    private long tables(String schema, List<String> names) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_name IN ("
                + String.join(", ", names.stream().map(n -> "'" + n + "'").toList()) + ")", Long.class, schema);
    }

    private static long user(JdbcTemplate onSchema, String email) {
        onSchema.update("INSERT INTO users (email, display_name, role, status, is_adult_confirmed) "
                + "VALUES (?, 'K1C', 'USER', 'ACTIVE', TRUE)", email);
        return onSchema.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }
}
