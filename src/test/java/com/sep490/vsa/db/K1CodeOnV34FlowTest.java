package com.sep490.vsa.db;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.BlogFeedRepository;
import com.sep490.vsa.feature.blog.BlogFeedRepository.Candidate;
import com.sep490.vsa.feature.blog.BlogFeedRepository.Row;
import com.sep490.vsa.feature.blog.FeaturedPostService;
import com.sep490.vsa.feature.chat.notify.WebPushKeyStore;
import com.sep490.vsa.feature.phrase.PhraseOfDayService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.sql.Connection;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K1 tester (round 2): the K1 code on a database still at V34, with the old tables full of rows of the code before K1.
 * The shared database runs with Flyway off, so the K1 code may meet V34 until the owner applies V35, and on the deploy
 * day it meets the rows the old code wrote: the old "Bài nổi bật" snapshot and the old kept phrase of the day must be
 * ignored (computed when read instead), the old VAPID row is read (read only) while the properties are blank, and none
 * of the three tables is written. Then V35 is applied on the same schema and the answers stay the same.
 * <p>
 * Runs on a fresh random schema of the local test server through the DataSource of the context the asvsj_test flow
 * tests already share (same properties as {@link K1MigrationFlowTest}); the schema is dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K1CodeOnV34FlowTest {

    /** Above any featured_min_score the shared test settings may hold. */
    private static final int HUGE = 2_000_000;

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SystemSettings settings;

    @Test
    void theK1CodeIgnoresTheOldRowsAtV34AndAnswersTheSameAfterV35() throws Exception {
        String s = "asvsj_k1_v34_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String[] stored = newPair();
        String[] configured = newPair();
        Instant now = Instant.now();
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        LocalDate today = LocalDate.now(clock.withZone(PhraseOfDayService.JAPAN));
        try {
            flyway(s, "34").migrate();

            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate on = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    // Since K7 (V41) the phrase of the day reads its first learning topic from catalog_items /
                    // content_links, which a V34 schema does not have: the two tables are added empty, with the
                    // columns that read uses (as a database whose phrases carry no topic), so the K1 checks below
                    // still run on the V34 rows. V35 leaves them alone.
                    on.execute("CREATE TABLE catalog_items (id BIGINT PRIMARY KEY, scope VARCHAR(20) NOT NULL, code VARCHAR(30))");
                    on.execute("CREATE TABLE content_links (phrase_id BIGINT, topic_id BIGINT)");

                    // ---- rows as the code before K1 left them
                    long author = user(on, "k1v34-author@test.local", "ACTIVE");
                    long locked = user(on, "k1v34-locked@test.local", "ACTIVE");
                    long editor = user(on, "k1v34-editor@test.local", "ACTIVE");
                    long best = post(on, author, HUGE, now.minus(Duration.ofDays(1)));
                    long sameAuthorLow = post(on, author, 0, now.minus(Duration.ofDays(2)));
                    long ofLocked = post(on, locked, HUGE + 1, now.minus(Duration.ofDays(1)));
                    on.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", locked);
                    // The last hourly snapshot (written before the lock): the locked author's post first, then a post
                    // that never reached the minimum
                    Timestamp lastRun = Timestamp.from(now.minus(Duration.ofMinutes(30)));
                    for (String period : List.of("WEEK", "MONTH")) {
                        on.update("INSERT INTO featured_snapshots (period, computed_at, blog_id, rank_no, score) "
                                + "VALUES (?, ?, ?, 1, ?), (?, ?, ?, 2, 0)",
                                period, lastRun, ofLocked, HUGE + 1, period, lastRun, sameAuthorLow);
                    }

                    List<Long> phrases = new ArrayList<>();
                    for (int i = 0; i < 3; i++) {
                        phrases.add(phrase(on, editor, "K1v34-" + i, now.minus(Duration.ofDays(2))));
                    }
                    long rulePick = phrases.get((int) Math.floorMod(today.toEpochDay(), 3L));
                    long kept = phrases.get((phrases.indexOf(rulePick) + 1) % 3);
                    on.update("INSERT INTO daily_phrases (phrase_date, phrase_id, created_at) VALUES (?, ?, ?)",
                            Date.valueOf(today), kept, Timestamp.from(now.minus(Duration.ofHours(1))));
                    on.update("INSERT INTO web_push_keys (id, public_key, private_key) VALUES (1, ?, ?)",
                            stored[0], stored[1]);

                    // ---- the K1 code at V34
                    assertAnswers(on, clock, today, now, best, ofLocked, sameAuthorLow, rulePick, stored, configured);
                    assertThat(count(on, "featured_snapshots")).as("old snapshot neither read nor rewritten").isEqualTo(4);
                    assertThat(count(on, "daily_phrases")).as("no row kept for any day").isEqualTo(1);
                    assertThat(on.queryForObject("SELECT phrase_id FROM daily_phrases", Long.class)).isEqualTo(kept);
                    assertThat(count(on, "web_push_keys")).isEqualTo(1);

                    // ---- V35 on the same schema: the three tables stay, the answers do not change
                    assertThat(flyway(s, "35").migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? "
                            + "AND table_name IN ('featured_snapshots', 'daily_phrases', 'web_push_keys')", Long.class, s))
                            .isEqualTo(3);
                    assertAnswers(on, clock, today, now, best, ofLocked, sameAuthorLow, rulePick, stored, configured);
                    assertThat(count(on, "featured_snapshots")).isEqualTo(4);
                    assertThat(count(on, "daily_phrases")).isEqualTo(1);
                    assertThat(count(on, "web_push_keys")).isEqualTo(1);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private void assertAnswers(JdbcTemplate on, Clock clock, LocalDate today, Instant now, long best, long ofLocked,
                               long sameAuthorLow, long rulePick, String[] stored, String[] configured) {
        // "Bài nổi bật": computed now, the snapshot's locked-author post and low post are not shown
        BlogFeedRepository repository = new BlogFeedRepository(new NamedParameterJdbcTemplate(on), settings);
        FeaturedPostService featured = new FeaturedPostService(repository, settings);
        for (int days : List.of(FeaturedPostService.WEEK_DAYS, FeaturedPostService.MONTH_DAYS)) {
            List<Long> ids = featured.featured(now.minus(Duration.ofDays(days))).stream().map(Candidate::blogId).toList();
            assertThat(ids).as(days + " days").containsExactly(best);
            assertThat(repository.findPublished(ids).stream().map(Row::id).toList()).containsExactly(best);
            assertThat(featured.best(now.minus(Duration.ofDays(days)))).map(Candidate::blogId).contains(best);
        }
        assertThat(List.of(ofLocked, sameAuthorLow)).doesNotContain(best);

        // "Câu tiếng Nhật hôm nay": the rule, not the row the old code kept for today; nothing written for tomorrow
        PhraseOfDayService phraseOfDay = new PhraseOfDayService(on, clock);
        assertThat(phraseOfDay.phraseOfToday().orElseThrow().id()).isEqualTo(rulePick);
        assertThat(phraseOfDay.phraseOf(today).orElseThrow().id()).isEqualTo(rulePick);
        assertThat(phraseOfDay.phraseOf(today.plusDays(1))).isPresent();

        // VAPID: the old row while the properties are blank; a configured pair otherwise (the row stays as it is)
        assertThat(new WebPushKeyStore(on, "", "").keys().publicKeyBase64Url()).isEqualTo(stored[0]);
        assertThat(new WebPushKeyStore(on, configured[0], configured[1]).keys().publicKeyBase64Url())
                .isEqualTo(configured[0]);
        assertThat(on.queryForObject("SELECT public_key FROM web_push_keys WHERE id = 1", String.class))
                .isEqualTo(stored[0]);
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }

    private static long count(JdbcTemplate on, String table) {
        return on.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private static long user(JdbcTemplate on, String email, String status) {
        on.update("INSERT INTO users (email, display_name, role, status, is_adult_confirmed) "
                + "VALUES (?, 'K1v34', 'USER', ?, TRUE)", email, status);
        return on.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static long post(JdbcTemplate on, long author, int likes, Instant createdAt) {
        String title = "K1v34 " + UUID.randomUUID();
        on.update("INSERT INTO blogs (author_id, blog_type, title, content, status, like_count, created_at) "
                + "VALUES (?, 'POST', ?, 'Nội dung thử', 'PUBLISHED', ?, ?)", author, title, likes,
                Timestamp.from(createdAt));
        return on.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
    }

    private static long phrase(JdbcTemplate on, long editor, String japanese, Instant createdAt) {
        on.update("INSERT INTO phrases (category_id, kind, japanese, romaji, meaning_vi, created_by, created_at) "
                + "VALUES ('konbini', 'PHRASE', ?, 'tesuto', 'Câu thử', ?, ?)", japanese, editor,
                Timestamp.from(createdAt));
        return on.queryForObject("SELECT id FROM phrases WHERE japanese = ?", Long.class, japanese);
    }

    /** A fresh P-256 pair as base64url: the 65-byte uncompressed public point and the 32-byte private scalar. */
    private static String[] newPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) pair.getPublic();
        byte[] raw = new byte[65];
        raw[0] = 4;
        System.arraycopy(fixed32(pub.getW().getAffineX()), 0, raw, 1, 32);
        System.arraycopy(fixed32(pub.getW().getAffineY()), 0, raw, 33, 32);
        byte[] d = fixed32(((ECPrivateKey) pair.getPrivate()).getS());
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return new String[]{b64.encodeToString(raw), b64.encodeToString(d)};
    }

    private static byte[] fixed32(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] out = new byte[32];
        int copy = Math.min(32, bytes.length);
        System.arraycopy(bytes, bytes.length - copy, out, 32 - copy, copy);
        return out;
    }
}
