package com.sep490.vsa.db;

import com.sep490.vsa.common.seed.DevDataSeeder;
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
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Block K3 of the database refactor (docs/database/rut-gon-50-bang), migration V37: {@code users} takes the Google /
 * Facebook ids, the chat notification choices and the accepted legal documents of {@code user_auth_providers},
 * {@code chat_notify_settings} and {@code user_consents}; {@code user_tokens} takes the sign-up codes of
 * {@code email_verification_codes}. Expand only: the four tables stay for the code deployed before K3 and are dropped
 * by V51.
 * <p>
 * Runs Flyway on fresh random schemas of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as {@link QuestPointsMigrationFlowTest}): up to V36, rows in the old tables
 * ({@code src/test/resources/migration-trials/K3/seed-v36.sql}), then V37 (an explicit target, so a later block's V38+
 * never runs here), the checks of {@code checks-v37.sql}, writes of the code before K3, and the contract step. The
 * fixtures name the old tables on purpose (DECISIONS G8). The schemas are dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K3AccountsMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K3");
    private static final Path CONTRACT = Path.of("src", "main", "resources", "db", "migration",
            "V51__drop_old_account_tables.sql");
    private static final List<String> OLD_TABLES =
            List.of("user_auth_providers", "chat_notify_settings", "user_consents", "email_verification_codes");
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;
    /** MySQL "Duplicate entry ... for key ...". */
    private static final int DUPLICATE_KEY = 1062;
    private static final String HASH = "f".repeat(64);
    private static final String CONSENT = "{\"documentId\": 1, \"acceptedAt\": \"2026-12-17T08:00:00Z\"}";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v37CopiesTheAccountTablesAndTheContractStepCatchesUpWithTheOldCode() throws Exception {
        onFreshSchema("asvsj_k3_mig_", "36", db -> {
            // (a) At V36: the old tables filled (edge cases + 300 bulk users), with snapshots to compare
            for (String statement : statements(FIXTURES.resolve("seed-v36.sql"))) {
                db.execute(statement);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM email_verification_codes")).isEqualTo(312);
            assertThat(count(db, "SELECT COUNT(*) FROM user_auth_providers")).isEqualTo(311);

            // (b) V37
            MigrateResult result = flyway(db.queryForObject("SELECT DATABASE()", String.class), "37").migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(db.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '37'",
                    Boolean.class)).isTrue();

            // (c) Every check of checks-v37.sql answers 1
            List<String> checks = statements(FIXTURES.resolve("checks-v37.sql"));
            assertThat(checks).hasSize(12);
            for (String check : checks) {
                Map<String, Object> row = db.queryForMap(check);
                Object ok = row.get("ok");
                assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                        .isEqualTo(1);
            }

            // (d) The code before K3 (still deployed while V37 is new) keeps writing the old objects
            oldCodeWritesAfterV37(db);

            // (e) The contract step: catch-up copies, then the four tables go
            for (String statement : statements(CONTRACT)) {
                db.execute(statement);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                    + "AND table_name IN ('" + String.join("', '", OLD_TABLES) + "')")).isZero();
            // a deleted account lost its link, and the person who signed up again with it has it
            assertThat(db.queryForObject("SELECT google_id IS NULL FROM users WHERE id = 102", Boolean.class)).isTrue();
            assertThat(db.queryForObject("SELECT google_id FROM users WHERE email = 'again@k3.test'", String.class))
                    .isEqualTo("1000000000000000002");
            // a new account of the old code: its link and its three consents
            assertThat(db.queryForObject("SELECT facebook_id FROM users WHERE email = 'late@k3.test'", String.class))
                    .isEqualTo("FB-LATE");
            assertThat(count(db, "SELECT JSON_LENGTH(consents) FROM users WHERE email = 'late@k3.test'")).isEqualTo(3);
            // an "off" saved by the old code is carried over, an "on" never switches an "off" back on
            assertThat(db.queryForObject("SELECT CONCAT(chat_email_enabled, chat_push_enabled) FROM users WHERE id = 101",
                    String.class)).isEqualTo("01");
            assertThat(db.queryForObject("SELECT CONCAT(chat_email_enabled, chat_push_enabled) FROM users WHERE id = 104",
                    String.class)).isEqualTo("10");
            assertThat(db.queryForObject("SELECT CONCAT(chat_email_enabled, chat_push_enabled) FROM users WHERE id = 107",
                    String.class)).isEqualTo("11");
            // the code the old code sent is copied once; nothing V37 copied is copied again
            assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE email = 'late-code@k3.test'")).isEqualTo(1);
            assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE email IS NOT NULL")).isEqualTo(313);
            // links and consents V37 copied are as they were
            assertThat(db.queryForObject("SELECT google_id FROM users WHERE id = 104", String.class))
                    .isEqualTo("1000000000000000004");
            assertThat(count(db, "SELECT JSON_LENGTH(consents) FROM users WHERE id = 107")).isEqualTo(30);

            // (f) Nothing left to apply up to V37
            assertThat(flyway(db.queryForObject("SELECT DATABASE()", String.class), "37").migrate()
                    .migrationsExecuted).isZero();
        });
    }

    @Test
    void v37KeysChecksDefaultsAndShape() throws Exception {
        onFreshSchema("asvsj_k3_ck_", "37", db -> {
            shape(db);
            db.update("INSERT INTO users (id, email, display_name, role, is_adult_confirmed) VALUES "
                    + "(201, 'a@k3.test', 'A', 'USER', TRUE), (202, 'b@k3.test', 'B', 'USER', TRUE)");

            // Defaults: what a users row of the code before K3 (no new column named) gets
            assertThat(db.queryForMap("SELECT chat_email_enabled, chat_push_enabled, consents, google_id, facebook_id "
                    + "FROM users WHERE id = 201")).containsEntry("chat_email_enabled", true)
                    .containsEntry("chat_push_enabled", true).containsEntry("consents", null)
                    .containsEntry("google_id", null).containsEntry("facebook_id", null);

            // uq_users_google / uq_users_facebook: an id belongs to one account; the same text in the other column is
            // another provider's id
            db.update("UPDATE users SET google_id = '111', facebook_id = '222' WHERE id = 201");
            assertDuplicate(db, "uq_users_google", "UPDATE users SET google_id = '111' WHERE id = 202");
            assertDuplicate(db, "uq_users_facebook", "UPDATE users SET facebook_id = '222' WHERE id = 202");
            db.update("UPDATE users SET google_id = '222', facebook_id = '111' WHERE id = 202");

            // ck_users_consents: a list of {documentId >= 1, acceptedAt "YYYY-MM-DDTHH:MM:SSZ"}, nothing else
            String consents = "UPDATE users SET consents = ? WHERE id = 201";
            for (String refused : List.of("[]", "{}", "\"x\"", "1", "[null]", "[{}]",
                    "[{\"documentId\": 1}]",
                    "[{\"acceptedAt\": \"2026-12-17T08:00:00Z\"}]",
                    "[{\"documentId\": 0, \"acceptedAt\": \"2026-12-17T08:00:00Z\"}]",
                    "[{\"documentId\": \"1\", \"acceptedAt\": \"2026-12-17T08:00:00Z\"}]",
                    "[{\"documentId\": 1.5, \"acceptedAt\": \"2026-12-17T08:00:00Z\"}]",
                    "[{\"documentId\": 1, \"acceptedAt\": \"2026-12-17 08:00:00\"}]",
                    "[{\"documentId\": 1, \"acceptedAt\": \"2026-12-17T08:00:00.123Z\"}]",
                    "[{\"documentId\": 1, \"acceptedAt\": \"2026-12-17T08:00:00+09:00\"}]",
                    "[{\"documentId\": 1, \"acceptedAt\": \"2026-12-17T08:00:00Z\", \"version\": \"1.0\"}]",
                    "[" + CONSENT + ", 5]")) {
                assertCheck(db, "ck_users_consents", consents, refused);
            }
            for (String accepted : List.of("[" + CONSENT + "]", "[" + CONSENT + ", " + CONSENT + "]",
                    "[" + CONSENT + ", {\"documentId\": 3, \"acceptedAt\": \"2027-01-01T00:00:00Z\"}]")) {
                assertThat(db.update(consents, accepted)).as(accepted).isEqualTo(1);
            }
            db.update("UPDATE users SET consents = NULL WHERE id = 201");

            // The sample accounts' consents (DevDataSeeder): one item per document type in force, accepted by the
            // CHECK; NULL (never an empty list) when no document is in force
            db.update(DevDataSeeder.SAMPLE_CONSENTS_SQL, 201);
            assertThat(count(db, "SELECT JSON_LENGTH(consents) FROM users WHERE id = 201"))
                    .isEqualTo(count(db, "SELECT COUNT(DISTINCT doc_type) FROM legal_documents WHERE effective_at <= NOW()"))
                    .isEqualTo(3);
            db.update("UPDATE legal_documents SET effective_at = NOW() + INTERVAL 1 DAY");
            db.update(DevDataSeeder.SAMPLE_CONSENTS_SQL, 202);
            assertThat(db.queryForObject("SELECT consents IS NULL FROM users WHERE id = 202", Boolean.class)).isTrue();

            // user_tokens: the same hash may repeat (codes of one email, a code next to a link); a ticket may not
            String code = "INSERT INTO user_tokens (email, purpose, token_hash, expires_at, ticket_hash) "
                    + "VALUES ('c@k3.test', 'REGISTER', ?, NOW() + INTERVAL 10 MINUTE, ?)";
            db.update(code, HASH, null);
            db.update(code, HASH, null);
            db.update("INSERT INTO user_tokens (user_id, purpose, token_hash, expires_at) "
                    + "VALUES (201, 'RESET_PASSWORD', ?, NOW() + INTERVAL 30 MINUTE)", HASH);
            db.update(code, HASH, "1".repeat(64));
            assertDuplicate(db, "uq_tokens_ticket", code, HASH, "1".repeat(64));
            assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE token_hash = '" + HASH + "'")).isEqualTo(4);
            assertThat(count(db, "SELECT attempts FROM user_tokens WHERE email = 'c@k3.test' LIMIT 1")).isZero();

            // ck_tokens_purpose: REGISTER joins VERIFY_EMAIL and RESET_PASSWORD, nothing else
            assertCheck(db, "ck_tokens_purpose", "INSERT INTO user_tokens (email, purpose, token_hash, expires_at) "
                    + "VALUES ('c@k3.test', ?, ?, NOW())", "LOGIN", HASH);
            db.update("INSERT INTO user_tokens (user_id, purpose, token_hash, expires_at) "
                    + "VALUES (202, 'VERIFY_EMAIL', '" + HASH + "', NOW())");

            // ck_tokens_owner: exactly one of user_id / email
            String owned = "INSERT INTO user_tokens (user_id, email, purpose, token_hash, expires_at) "
                    + "VALUES (?, ?, 'RESET_PASSWORD', ?, NOW())";
            assertCheck(db, "ck_tokens_owner", owned, null, null, HASH);
            assertCheck(db, "ck_tokens_owner", owned, 201, "d@k3.test", HASH);

            // ck_tokens_code_only: a link of an account carries none of the sign-up columns; a code may
            for (String column : List.of("attempts = 1", "verified_at = NOW()", "ticket_hash = '" + "2".repeat(64) + "'",
                    "ticket_expires_at = NOW()")) {
                assertCheck(db, "ck_tokens_code_only", "UPDATE user_tokens SET " + column + " WHERE user_id = 201");
                assertThat(db.update("UPDATE user_tokens SET " + column + " WHERE email = 'c@k3.test' "
                        + "AND ticket_hash IS NULL LIMIT 1")).as(column).isEqualTo(1);
            }

            // Deleting an account still deletes its links (fk_tokens_user ON DELETE CASCADE); codes have no account
            long codes = count(db, "SELECT COUNT(*) FROM user_tokens WHERE email IS NOT NULL");
            db.update("DELETE FROM users WHERE id = 201");
            assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE user_id = 201")).isZero();
            assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE email IS NOT NULL")).isEqualTo(codes);
        });
    }

    /** V37's columns, keys and checks as information_schema shows them. */
    private void shape(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT CONCAT(column_name, ' ', column_type, ' ', is_nullable, ' ', COALESCE(column_default, '-'))
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'users'
                  AND column_name IN ('google_id', 'facebook_id', 'chat_email_enabled', 'chat_push_enabled', 'consents')
                ORDER BY ordinal_position""", String.class)).containsExactly(
                "google_id varchar(255) YES -", "facebook_id varchar(255) YES -",
                "chat_email_enabled tinyint(1) NO 1", "chat_push_enabled tinyint(1) NO 1", "consents json YES -");
        assertThat(db.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'user_tokens' AND column_name = 'user_id'", String.class)).isEqualTo("YES");
        assertThat(db.queryForList("""
                SELECT CONCAT(index_name, ' ', non_unique, ' ',
                              GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ','))
                FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'user_tokens'
                GROUP BY index_name, non_unique ORDER BY index_name""", String.class)).containsExactlyInAnyOrder(
                "PRIMARY 0 id", "idx_tokens_user 1 user_id,purpose", "idx_tokens_hash 1 token_hash",
                "uq_tokens_ticket 0 ticket_hash", "idx_tokens_email 1 email,purpose,created_at",
                "idx_tokens_created 1 created_at");
        assertThat(db.queryForList("""
                SELECT CONCAT(index_name, ' ', non_unique) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'users'
                  AND index_name IN ('uq_users_google', 'uq_users_facebook') ORDER BY index_name""", String.class))
                .containsExactly("uq_users_facebook 0", "uq_users_google 0");
        assertThat(db.queryForList("""
                SELECT constraint_name FROM information_schema.check_constraints
                WHERE constraint_schema = DATABASE()
                  AND constraint_name IN ('ck_users_consents', 'ck_tokens_purpose', 'ck_tokens_owner',
                                          'ck_tokens_code_only')
                ORDER BY constraint_name""", String.class))
                .containsExactly("ck_tokens_code_only", "ck_tokens_owner", "ck_tokens_purpose", "ck_users_consents");
    }

    /**
     * Writes of the code before K3 after V37 ran (statements of the previous release): a new Google/Facebook account
     * with its consents, a deleted account's links removed and the person signing up again, chat settings saved, a
     * browser subscribing (the settings row made with the defaults), a sign-up code and a reset link. They all still run.
     */
    private static void oldCodeWritesAfterV37(JdbcTemplate db) {
        // SocialLoginService.completeSignup (JPA User without the new columns, UserAuthProvider, UserConsent)
        db.update("INSERT INTO users (email, display_name, role, is_adult_confirmed, email_verified_at) "
                + "VALUES ('late@k3.test', 'Late', 'USER', TRUE, NOW())");
        long late = count(db, "SELECT id FROM users WHERE email = 'late@k3.test'");
        db.update("INSERT INTO user_auth_providers (user_id, provider, provider_user_id, linked_at) "
                + "VALUES (?, 'FACEBOOK', 'FB-LATE', NOW())", late);
        db.update("INSERT INTO user_consents (user_id, document_id, accepted_at) "
                + "SELECT ?, id, NOW() FROM legal_documents ORDER BY id", late);
        // ProfileService.deleteAccount of 102, then the person signs up again with the same Google account
        db.update("UPDATE users SET status = 'DELETED', email = 'deleted-102@deleted.invalid' WHERE id = 102");
        db.update("DELETE FROM user_auth_providers WHERE user_id = ?", 102);
        db.update("INSERT INTO users (email, display_name, role, is_adult_confirmed) "
                + "VALUES ('again@k3.test', 'Again', 'USER', TRUE)");
        long again = count(db, "SELECT id FROM users WHERE email = 'again@k3.test'");
        db.update("INSERT INTO user_auth_providers (user_id, provider, provider_user_id, linked_at) "
                + "VALUES (?, 'GOOGLE', '1000000000000000002', NOW())", again);
        // NotifyRepository.saveSettings: 101 switches e-mail off, 104 saves both on (its push was off before V37)
        String save = """
                INSERT INTO chat_notify_settings (user_id, email_enabled, push_enabled, updated_at)
                VALUES (?, COALESCE(?, TRUE), COALESCE(?, TRUE), NOW())
                ON DUPLICATE KEY UPDATE email_enabled = COALESCE(?, email_enabled),
                    push_enabled = COALESCE(?, push_enabled), updated_at = VALUES(updated_at)""";
        db.update(save, 101, false, null, false, null);
        db.update(save, 104, true, true, true, true);
        // NotifyRepository.lockSettings: a browser of 107 subscribes
        db.update("INSERT INTO chat_notify_settings (user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id = user_id", 107);
        // RegistrationService.sendCode and PasswordService.forgot
        db.update("INSERT INTO email_verification_codes (email, purpose, code_hash, expires_at, created_at) "
                + "VALUES ('late-code@k3.test', 'REGISTER', ?, NOW() + INTERVAL 10 MINUTE, NOW())", "9".repeat(64));
        db.update("INSERT INTO user_tokens (user_id, purpose, token_hash, expires_at, created_at) "
                + "VALUES (101, 'RESET_PASSWORD', ?, NOW() + INTERVAL 30 MINUTE, NOW())", "8".repeat(64));
        assertThat(count(db, "SELECT COUNT(*) FROM user_tokens WHERE email IS NULL AND user_id = 101")).isEqualTo(4);
    }

    /** Runs {@code body} on a connection whose current database is a new random schema migrated to {@code target}. */
    private void onFreshSchema(String prefix, String target, Consumer<JdbcTemplate> body) throws SQLException {
        String s = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, target).migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    body.accept(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    /** The statement is refused by the unique key {@code key} (MySQL 1062 naming it). */
    private static void assertDuplicate(JdbcTemplate db, String key, String sql, Object... args) {
        Throwable failure = catchThrowable(() -> db.update(sql, args));
        assertThat(errorCode(failure)).as("%s %s", sql, Arrays.toString(args)).isEqualTo(DUPLICATE_KEY);
        assertThat(failure).hasMessageContaining(key);
    }

    /** The statement is refused by the CHECK {@code check} (MySQL 3819 naming it). */
    private static void assertCheck(JdbcTemplate db, String check, String sql, Object... args) {
        Throwable failure = catchThrowable(() -> db.update(sql, args));
        assertThat(errorCode(failure)).as("%s %s", sql, Arrays.toString(args)).isEqualTo(CHECK_VIOLATED);
        assertThat(failure).as("%s %s", sql, Arrays.toString(args)).hasMessageContaining(check);
    }

    private static int errorCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException e) {
                return e.getErrorCode();
            }
        }
        return -1;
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

    private static long count(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Long.class);
    }
}
