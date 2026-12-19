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
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * K1 tester: the transition and the contract step against real MySQL, on a fresh random schema of the local test
 * server (same context properties as {@link K1MigrationFlowTest}, so no new context):
 * <ol>
 *   <li>at V35 (tables still there) {@link WebPushKeyStore} refuses to start without a pair and without a row, reads the
 *       row while the properties are blank, and prefers a configured pair;</li>
 *   <li>{@code docs/database/rut-gon-50-bang/contract/K1.sql} runs twice without error and drops exactly
 *       {@code featured_snapshots}, {@code daily_phrases}, {@code web_push_keys};</li>
 *   <li>after it, the K1 code still works on that schema: the missing table reads as "no row" (MySQL 1146 through
 *       Spring's exception translation, not a {@link DataAccessException} at start), a configured pair starts, and
 *       "Câu tiếng Nhật hôm nay" and "Bài nổi bật" are computed without the dropped tables.</li>
 * </ol>
 * The schema is dropped at the end.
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

    private static final Path CONTRACT = Path.of("docs", "database", "rut-gon-50-bang", "contract", "K1.sql");
    private static final List<String> CONTRACT_TABLES = List.of("featured_snapshots", "daily_phrases", "web_push_keys");

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SystemSettings settings;

    @Test
    void theKeyStoreFollowsTheTransitionAndTheK1CodeWorksAfterTheContractStep() throws Exception {
        String s = "asvsj_k1_contract_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String[] configured = newPair();
        String[] stored = newPair();
        try {
            Flyway.configure().dataSource(dataSource).schemas(s).defaultSchema(s)
                    .locations("classpath:db/migration").outOfOrder(true).load().migrate();
            assertThat(tables(s, CONTRACT_TABLES)).isEqualTo(3);

            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate onSchema = new JdbcTemplate(new SingleConnectionDataSource(connection, true));

                    // 1. V35, fresh database: the table is there but empty
                    assertThatThrownBy(() -> new WebPushKeyStore(onSchema, "", ""))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("VAPID_PUBLIC_KEY").hasMessageContaining("VAPID_PRIVATE_KEY");
                    assertThat(new WebPushKeyStore(onSchema, configured[0], configured[1]).keys().publicKeyBase64Url())
                            .isEqualTo(configured[0]);

                    // ... the old row: read while the properties are blank, a configured pair wins (ERROR logged only)
                    onSchema.update("INSERT INTO web_push_keys (id, public_key, private_key) VALUES (1, ?, ?)",
                            stored[0], stored[1]);
                    assertThat(new WebPushKeyStore(onSchema, " ", "").keys().publicKeyBase64Url()).isEqualTo(stored[0]);
                    assertThat(new WebPushKeyStore(onSchema, configured[0], configured[1]).keys().publicKeyBase64Url())
                            .isEqualTo(configured[0]);
                    assertThat(onSchema.queryForObject("SELECT COUNT(*) FROM web_push_keys", Integer.class))
                            .as("never writes the table").isEqualTo(1);
                    assertThat(onSchema.queryForObject("SELECT public_key FROM web_push_keys", String.class))
                            .isEqualTo(stored[0]);

                    // 2. The contract step, twice
                    for (int run = 0; run < 2; run++) {
                        for (String statement : contractStatements()) {
                            onSchema.execute(statement);
                        }
                    }
                    assertThat(tables(s, CONTRACT_TABLES)).isZero();

                    // 3. The K1 code after it
                    assertThatThrownBy(() -> new WebPushKeyStore(onSchema, "", ""))
                            .isInstanceOf(IllegalStateException.class)
                            .isNotInstanceOf(DataAccessException.class)
                            .hasMessageContaining("needs the server's VAPID key pair");
                    assertThat(new WebPushKeyStore(onSchema, configured[0], configured[1]).keys().publicKeyBase64Url())
                            .isEqualTo(configured[0]);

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

    /** The statements of the contract file: comment lines dropped, split at ";". */
    private static List<String> contractStatements() throws Exception {
        String sql = Files.readAllLines(CONTRACT, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.strip().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        List<String> statements = Arrays.stream(sql.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
        assertThat(statements).hasSize(3).allMatch(t -> t.startsWith("DROP TABLE IF EXISTS "));
        return statements;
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
