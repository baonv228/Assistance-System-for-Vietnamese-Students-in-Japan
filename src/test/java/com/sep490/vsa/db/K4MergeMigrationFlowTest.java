package com.sep490.vsa.db;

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
 * Block K4 of the database refactor (docs/database/rut-gon-50-bang), migration V38: the report evidence moves onto
 * {@code reports}, the FAQ links into {@code faq_entries.resources} (JSON), the copied answers and the skipped
 * suggestions into {@code faq_sources} (with a status), the proof types into {@code tag_types.proof_types} (JSON) and
 * the held tags onto {@code tag_requests} (the APPROVED row, {@code uq_tagreq_active}). Expand only: the six old tables
 * stay for the code deployed before K4 and are dropped by V52.
 * <p>
 * Runs Flyway on fresh random schemas of the local test server, through the DataSource of the context the asvsj_test
 * flow tests already share (as {@link K3AccountsMigrationFlowTest}): up to V37, rows in the old tables
 * ({@code src/test/resources/migration-trials/K4/seed-v37.sql}, which also keeps what the old readers return), then
 * V38 (an explicit target, so a later block's V39+ never runs here), the checks of {@code checks-v38.sql}, writes of
 * the code before K4, and the contract step. The fixtures name the old tables on purpose (DECISIONS G8). The schemas
 * are dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K4MergeMigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K4");
    private static final Path CONTRACT = Path.of("src", "main", "resources", "db", "migration",
            "V52__drop_old_report_faq_and_tag_tables.sql");
    private static final List<String> OLD_TABLES = List.of("user_tags", "tag_proof_types", "faq_answers",
            "faq_skipped_suggestions", "faq_resources", "chat_report_evidence");
    /** MySQL "Check constraint ... is violated." */
    private static final int CHECK_VIOLATED = 3819;
    /** MySQL "Duplicate entry ... for key ...". */
    private static final int DUPLICATE_KEY = 1062;
    /** MySQL "Cannot add or update a child row: a foreign key constraint fails". */
    private static final int NO_PARENT = 1452;
    /** MySQL "The value specified for generated column ... is not allowed." */
    private static final int GENERATED_COLUMN = 3105;
    /** The reader of ReportCaseRepository: the evidence of a case, only while it names its message. */
    private static final String EVIDENCE_OF_CASE = """
            SELECT (SELECT er.evidence_plaintext FROM reports er WHERE er.case_id = ?
                      AND er.evidence_message_id IS NOT NULL AND er.evidence_plaintext IS NOT NULL
                    ORDER BY er.id LIMIT 1)""";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v38CopiesTheSixTablesAndTheContractStepCatchesUpWithTheOldCode() throws Exception {
        onFreshSchema("asvsj_k4_mig_", "37", db -> {
            String schema = db.queryForObject("SELECT DATABASE()", String.class);
            // (a) At V37: the old tables filled with every edge case, and what the old readers return kept
            for (String statement : statements(FIXTURES.resolve("seed-v37.sql"))) {
                db.execute(statement);
            }
            assertThat(count(db, "SELECT COUNT(*) FROM user_tags")).isEqualTo(9);
            assertThat(count(db, "SELECT COUNT(*) FROM faq_resources")).isEqualTo(27);

            // (b) V38 only, and the history says so
            Flyway v38 = flyway(schema, "38");
            MigrateResult result = v38.migrate();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(v38.info().current().getVersion().getVersion()).isEqualTo("38");
            assertThat(db.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '38'",
                    Boolean.class)).isTrue();

            // (c) Every check of checks-v38.sql answers 1
            List<String> checks = statements(FIXTURES.resolve("checks-v38.sql"));
            assertThat(checks).hasSize(13);
            for (String check : checks) {
                Map<String, Object> row = db.queryForMap(check);
                Object ok = row.get("ok");
                assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue()).as((String) row.get("name"))
                        .isEqualTo(1);
            }

            // (d) The code before K4 (still deployed while V38 is new) keeps writing the old objects
            oldCodeWritesAfterV38(db);

            // (e) The contract step: catch-up copies, the list of FAQ links to decide on, then the six tables go
            for (String statement : statements(CONTRACT)) {
                if (statement.startsWith("SELECT f.id, f.question")) {
                    // the entry the old code gave a link to after V38: its new list stays [] until a person decides
                    assertThat(db.queryForList(statement)).singleElement()
                            .satisfies(r -> assertThat(r.get("question")).isEqualTo("Old code FAQ"));
                } else {
                    db.execute(statement);
                }
            }
            assertThat(count(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                    + "AND table_name IN ('" + String.join("', '", OLD_TABLES) + "')")).isZero();
            assertThat(count(db, "SELECT @@SESSION.group_concat_max_len")).isEqualTo(1024);
            // the old code's approval names its granter; the old "Xóa tài khoản" revoked 202's tag
            assertThat(db.queryForObject("SELECT CONCAT(status, '/', granted_by) FROM tag_requests "
                    + "WHERE user_id = 207 AND tag_type_id = 1", String.class)).isEqualTo("APPROVED/210");
            assertThat(db.queryForObject("SELECT CONCAT(status, '/', revoked_at) FROM tag_requests WHERE id = 1003",
                    String.class)).isEqualTo("REVOKED/2026-12-17 02:00:00");
            assertThat(count(db, "SELECT COUNT(*) FROM tag_requests WHERE status = 'APPROVED' AND granted_by IS NULL"))
                    .isZero();
            // the answer the old code copied, the suggestion it skipped and the evidence it kept
            assertThat(db.queryForObject("SELECT CONCAT(status, '/', content) FROM faq_sources WHERE question_id = 3007",
                    String.class)).isEqualTo("USED/A7 copied");
            assertThat(db.queryForObject("SELECT CONCAT(status, '/', processed_by, '/', faq_id IS NULL) FROM faq_sources "
                    + "WHERE question_id = 3008", String.class)).isEqualTo("SKIPPED/211/1");
            assertThat(db.queryForObject("SELECT CONCAT(evidence_message_id, '/', evidence_plaintext) FROM reports "
                    + "WHERE case_id = 702 AND reporter_id = 203", String.class)).isEqualTo("5002/{\"text\":\"old\"}");
            // what V38 copied is as it was
            assertThat(count(db, "SELECT COUNT(*) FROM faq_sources")).isEqualTo(10);
            assertThat(count(db, "SELECT COUNT(*) FROM tag_requests")).isEqualTo(16);
            // tightened: an APPROVED row needs its granter; a proof id only the tag's list knows is accepted
            assertCheck(db, "ck_tagreq_granted", "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at) "
                    + "VALUES (205, 3, 'APPROVED', NOW())");
            db.update("UPDATE tag_types SET proof_types = JSON_ARRAY_APPEND(proof_types, '$', "
                    + "JSON_OBJECT('id', 11, 'name', 'Mới')) WHERE id = 1");
            assertThat(db.update("INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, status, expires_at) "
                    + "VALUES (205, 1, 11, 'PENDING', NOW())")).isEqualTo(1);

            // (f) Nothing left to apply up to V38
            assertThat(flyway(schema, "38").migrate().migrationsExecuted).isZero();
        });
    }

    @Test
    void v38KeysChecksAndForeignKeys() throws Exception {
        onFreshSchema("asvsj_k4_ck_", "38", db -> {
            shape(db);
            db.update("INSERT INTO users (id, email, display_name, role, is_adult_confirmed) VALUES "
                    + "(201, 'a@k4.test', 'A', 'USER', TRUE), (202, 'b@k4.test', 'B', 'USER', TRUE), "
                    + "(210, 'm@k4.test', 'M', 'MODERATOR', TRUE)");

            // uq_tagreq_active: one APPROVED row per member and tag; REVOKED rows may repeat; re-grant = a new row
            String grant = "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at, reviewed_by, reviewed_at, "
                    + "granted_by) VALUES (?, ?, 'APPROVED', NOW(), 210, NOW(), 210)";
            db.update(grant, 201, 1);
            assertDuplicate(db, "uq_tagreq_active", grant, 201, 1);
            db.update(grant, 202, 1);
            String revoked = "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at, granted_by, revoked_at) "
                    + "VALUES (201, 1, 'REVOKED', NOW(), 210, NOW())";
            db.update(revoked);
            db.update(revoked);
            assertThat(db.update("UPDATE tag_requests SET status = 'REVOKED', revoked_at = NOW() "
                    + "WHERE user_id = 201 AND tag_type_id = 1 AND status = 'APPROVED'")).isEqualTo(1);
            db.update(grant, 201, 1);
            assertThat(count(db, "SELECT COUNT(*) FROM tag_requests WHERE user_id = 201 AND tag_type_id = 1")).isEqualTo(4);

            // ck_tagreq_status (REVOKED is new), ck_tagreq_revoked (a revoke time with REVOKED only)
            assertCheck(db, "ck_tagreq_status", "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at) "
                    + "VALUES (201, 2, 'GRANTED', NOW())");
            assertCheck(db, "ck_tagreq_revoked", "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at) "
                    + "VALUES (201, 2, 'REVOKED', NOW())");
            assertCheck(db, "ck_tagreq_revoked", "INSERT INTO tag_requests (user_id, tag_type_id, status, expires_at, "
                    + "granted_by, revoked_at) VALUES (202, 2, 'APPROVED', NOW(), 210, NOW())");
            // active_flag is worked out from the status
            assertThat(errorCode(catchThrowable(() -> db.update("UPDATE tag_requests SET active_flag = 1 "
                    + "WHERE user_id = 202")))).isEqualTo(GENERATED_COLUMN);
            // fk_tagreq_granter; the foreign key to tag_proof_types stays until the contract step
            assertThat(errorCode(catchThrowable(() -> db.update("INSERT INTO tag_requests (user_id, tag_type_id, status, "
                    + "expires_at, granted_by) VALUES (201, 3, 'APPROVED', NOW(), 999999)")))).isEqualTo(NO_PARENT);
            assertThat(errorCode(catchThrowable(() -> db.update("INSERT INTO tag_requests (user_id, tag_type_id, "
                    + "proof_type_id, status, expires_at) VALUES (201, 3, 999999, 'PENDING', NOW())")))).isEqualTo(NO_PARENT);

            // ck_tag_proof_types: a list of {id >= 1, name 1-120 characters}, nothing else; a new tag type gets []
            String proofs = "UPDATE tag_types SET proof_types = ? WHERE id = 5";
            for (String refused : List.of("{\"id\":5,\"name\":\"x\"}", "[{\"id\":\"5\",\"name\":\"x\"}]",
                    "[{\"id\":0,\"name\":\"x\"}]", "[{\"id\":5,\"name\":\"\"}]", "[{\"name\":\"x\"}]",
                    "[{\"id\":5,\"name\":\"x\",\"tag\":1}]", "[{\"id\":5,\"name\":\"" + "x".repeat(121) + "\"}]")) {
                assertCheck(db, "ck_tag_proof_types", proofs, refused);
            }
            for (String accepted : List.of("[]", "[{\"id\":10,\"name\":\"Ảnh chân dung\"},{\"id\":7,\"name\":\"x\"}]")) {
                assertThat(db.update(proofs, accepted)).as(accepted).isEqualTo(1);
            }
            db.update("INSERT INTO tag_types (name, description, color) VALUES ('K4 no proofs', 'test', 'gray')");
            assertThat(db.queryForObject("SELECT proof_types = JSON_ARRAY() FROM tag_types WHERE name = 'K4 no proofs'",
                    Boolean.class)).isTrue();

            // ck_faq_resources: [{kind, label, targetId?, url?}] with the four kinds; an entry without links gets []
            db.update("INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by) "
                    + "VALUES (11, 'Q', 'A', 'LIVING', TRUE, 210, 210), (12, 'Q2', 'A', 'LIVING', TRUE, 210, 210)");
            assertThat(db.queryForObject("SELECT resources = JSON_ARRAY() FROM faq_entries WHERE id = 11", Boolean.class))
                    .isTrue();
            String links = "UPDATE faq_entries SET resources = ? WHERE id = 11";
            for (String refused : List.of("{}", "[{\"kind\":\"PLACE\",\"targetId\":1,\"url\":null,\"label\":\"x\"}]",
                    "[{\"kind\":\"GUIDE\",\"targetId\":1,\"url\":null}]",
                    "[{\"kind\":\"GUIDE\",\"targetId\":1,\"url\":null,\"label\":\"" + "x".repeat(201) + "\"}]",
                    "[{\"kind\":\"EXTERNAL\",\"url\":\"https://a.b/" + "x".repeat(2000) + "\",\"label\":\"x\"}]",
                    "[{\"kind\":\"GUIDE\",\"targetId\":\"1\",\"label\":\"x\"}]",
                    "[{\"kind\":\"GUIDE\",\"targetId\":1,\"label\":\"x\",\"sortOrder\":0}]")) {
                assertCheck(db, "ck_faq_resources", links, refused);
            }
            assertThat(db.update(links, "[{\"kind\":\"EXTERNAL\",\"targetId\":null,\"url\":\"https://a.b/\",\"label\":\"ok\"},"
                    + "{\"kind\":\"GUIDE\",\"targetId\":20,\"url\":null,\"label\":\"Cẩm nang\"}]")).isEqualTo(1);

            // faq_sources: a status, an entry exactly for USED, content never for SKIPPED, one row per pair, an id
            String source = "INSERT INTO faq_sources (question_id, answer_id, status, faq_id, content, processed_by) "
                    + "VALUES (?, ?, ?, ?, ?, 210)";
            assertCheck(db, "ck_faq_source_status", source, 9001, 1, "DONE", null, null);
            assertCheck(db, "ck_faq_source_entry", source, 9001, 2, "USED", null, "x");
            assertCheck(db, "ck_faq_source_entry", source, 9001, 3, "SKIPPED", 11, null);
            assertCheck(db, "ck_faq_source_content", source, 9001, 4, "SKIPPED", null, "x");
            db.update(source, 9001, 5, "USED", 11, null);   // a source from before V26 kept no text
            db.update(source, 9001, 6, "SKIPPED", null, null);
            assertDuplicate(db, "PRIMARY", source, 9001, 6, "USED", 11, "x");
            // uq_faq_source_id and AUTO_INCREMENT: a row of the code (no id named) is numbered after the others (a
            // refused insert may use up a number, so only the order is checked)
            db.update(source, 9001, 7, "USED", 11, "copied");
            assertThat(count(db, "SELECT id FROM faq_sources WHERE answer_id = 7"))
                    .isGreaterThan(count(db, "SELECT MAX(id) FROM faq_sources WHERE answer_id <> 7"));
            assertThat(db.queryForObject("SELECT extra FROM information_schema.columns WHERE table_schema = DATABASE() "
                    + "AND table_name = 'faq_sources' AND column_name = 'id'", String.class)).isEqualTo("auto_increment");
            long idOf5 = count(db, "SELECT id FROM faq_sources WHERE answer_id = 5");
            assertDuplicate(db, "uq_faq_source_id", "UPDATE faq_sources SET id = ? WHERE answer_id = 7", idOf5);
            // no foreign key to blogs or comments: a copied answer outlives its community question
            db.update("INSERT INTO blogs (id, author_id, blog_type, title, content, status) "
                    + "VALUES (3001, 201, 'QA', 'Q', 'q', 'PUBLISHED')");
            db.update("INSERT INTO comments (id, blog_id, author_id, content, status) VALUES (3101, 3001, 202, 'A', 'PUBLISHED')");
            db.update(source, 3001, 3101, "USED", 12, "A copied");
            db.update("DELETE FROM comments WHERE id = 3101");
            db.update("DELETE FROM blogs WHERE id = 3001");
            assertThat(count(db, "SELECT COUNT(*) FROM faq_sources WHERE question_id = 3001")).isEqualTo(1);
            // fk_faq_source_entry ON DELETE CASCADE: deleting an entry deletes its rows; the skipped one stays
            db.update("DELETE FROM faq_entries WHERE id = 11");
            assertThat(db.queryForList("SELECT CONCAT(question_id, '/', answer_id, '/', status) FROM faq_sources "
                    + "ORDER BY id", String.class)).containsExactly("9001/6/SKIPPED", "3001/3101/USED");

            // fk_report_evidence_message ON DELETE SET NULL: the report stays, the reader ignores its text
            db.update("INSERT INTO chat_conversations (id, user_low_id, user_high_id, started_by) VALUES (601, 201, 202, 201)");
            db.update("INSERT INTO chat_messages (id, conversation_id, sender_id, content) VALUES (5001, 601, 201, 'x')");
            db.update("INSERT INTO report_cases (id, target_type, target_id, handler_role, report_count, priority, status) "
                    + "VALUES (701, 'MESSAGE', 5001, 'MODERATOR', 1, 'NORMAL', 'OPEN')");
            db.update("INSERT INTO reports (id, case_id, reporter_id, reason_id, evidence_message_id, evidence_plaintext) "
                    + "VALUES (801, 701, 202, 1, 5001, '{\"text\":\"bí mật\"}')");
            assertThat(db.queryForObject(EVIDENCE_OF_CASE, String.class, 701)).isEqualTo("{\"text\":\"bí mật\"}");
            assertThat(errorCode(catchThrowable(() -> db.update("UPDATE reports SET evidence_message_id = 999999 "
                    + "WHERE id = 801")))).isEqualTo(NO_PARENT);
            db.update("DELETE FROM chat_messages WHERE id = 5001");
            assertThat(db.queryForMap("SELECT evidence_message_id, evidence_plaintext FROM reports WHERE id = 801"))
                    .containsEntry("evidence_message_id", null).containsEntry("evidence_plaintext", "{\"text\":\"bí mật\"}");
            assertThat(db.queryForObject(EVIDENCE_OF_CASE, String.class, 701)).isNull();
        });
    }

    /** V38's columns, keys and checks as information_schema shows them. */
    private void shape(JdbcTemplate db) {
        assertThat(db.queryForList("""
                SELECT CONCAT(table_name, '.', column_name, ' ', column_type, ' ', is_nullable)
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND (
                      (table_name = 'reports' AND column_name IN ('evidence_message_id', 'evidence_plaintext'))
                   OR (table_name = 'faq_entries' AND column_name = 'resources')
                   OR (table_name = 'faq_sources' AND column_name IN ('id', 'status', 'faq_id', 'content'))
                   OR (table_name = 'tag_types' AND column_name = 'proof_types')
                   OR (table_name = 'tag_requests'
                       AND column_name IN ('proof_type_id', 'granted_by', 'revoked_at', 'active_flag')))
                ORDER BY table_name, column_name""", String.class)).containsExactly(
                "faq_entries.resources json NO", "faq_sources.content mediumtext YES", "faq_sources.faq_id bigint YES",
                "faq_sources.id bigint NO", "faq_sources.status varchar(10) NO",
                "reports.evidence_message_id bigint YES", "reports.evidence_plaintext mediumtext YES",
                "tag_requests.active_flag tinyint YES", "tag_requests.granted_by bigint YES",
                "tag_requests.proof_type_id bigint YES", "tag_requests.revoked_at datetime YES",
                "tag_types.proof_types json NO");
        assertThat(db.queryForList("""
                SELECT CONCAT(table_name, ' ', index_name, ' ',
                              GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ','))
                FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND index_name IN ('uq_tagreq_active', 'uq_faq_source_id')
                GROUP BY table_name, index_name ORDER BY index_name""", String.class)).containsExactly(
                "faq_sources uq_faq_source_id id", "tag_requests uq_tagreq_active user_id,tag_type_id,active_flag");
        assertThat(db.queryForList("""
                SELECT constraint_name FROM information_schema.check_constraints
                WHERE constraint_schema = DATABASE()
                  AND constraint_name IN ('ck_tagreq_status', 'ck_tagreq_revoked', 'ck_tag_proof_types',
                                          'ck_faq_resources', 'ck_faq_source_status', 'ck_faq_source_entry',
                                          'ck_faq_source_content', 'ck_tagreq_granted')
                ORDER BY constraint_name""", String.class)).containsExactly("ck_faq_resources", "ck_faq_source_content",
                "ck_faq_source_entry", "ck_faq_source_status", "ck_tag_proof_types", "ck_tagreq_revoked",
                "ck_tagreq_status");
        assertThat(db.queryForList("""
                SELECT CONCAT(constraint_name, ' ', delete_rule) FROM information_schema.referential_constraints
                WHERE constraint_schema = DATABASE()
                  AND constraint_name IN ('fk_report_evidence_message', 'fk_faq_source_entry', 'fk_faq_source_question',
                                          'fk_faq_source_answer', 'fk_tagreq_granter', 'fk_tagreq_proof')
                ORDER BY constraint_name""", String.class)).containsExactly("fk_faq_source_entry CASCADE",
                "fk_report_evidence_message SET NULL", "fk_tagreq_granter NO ACTION", "fk_tagreq_proof NO ACTION");
    }

    /**
     * Writes of the code before K4 after V38 ran (statements of the previous release): a tag request sent and approved
     * (the grant written to user_tags), "Xóa tài khoản" of 202 (its user_tags revoked), an FAQ made from a best answer
     * (faq_resources, faq_sources, faq_answers), a skipped suggestion, and the evidence of a report. They all still run;
     * what they leave for the contract step is checked here.
     */
    private static void oldCodeWritesAfterV38(JdbcTemplate db) {
        // TagRepository.insertRequest, then TagService.approve = close + grant
        db.update("INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, expires_at) "
                + "VALUES (207, 1, 5, NULL, 'PENDING', NOW() + INTERVAL 14 DAY)");
        long request = count(db, "SELECT MAX(id) FROM tag_requests WHERE user_id = 207");
        db.update("UPDATE tag_requests SET status = 'APPROVED', reject_reason = NULL, reviewed_by = 210, "
                + "reviewed_at = '2026-12-17 01:00:00' WHERE id = ? AND status = 'PENDING'", request);
        db.update("""
                INSERT INTO user_tags (user_id, tag_type_id, request_id, granted_by, granted_at)
                VALUES (207, 1, ?, 210, '2026-12-17 01:00:00')
                ON DUPLICATE KEY UPDATE request_id = VALUES(request_id), granted_by = VALUES(granted_by),
                                        granted_at = VALUES(granted_at), revoked_at = NULL""", request);
        assertThat(db.queryForObject("SELECT granted_by IS NULL FROM tag_requests WHERE id = ?", Boolean.class, request))
                .isTrue();
        // ProfileService.deleteAccount of 202
        db.update("UPDATE user_tags SET revoked_at = '2026-12-17 02:00:00' WHERE user_id = 202 AND revoked_at IS NULL");
        db.update("UPDATE tag_requests SET status = 'REJECTED', reject_reason = 'Tài khoản đã xóa', "
                + "reviewed_at = '2026-12-17 02:00:00' WHERE user_id = 202 AND status = 'PENDING'");
        // FaqService.save from the suggestion 3007/3107
        db.update("INSERT INTO faq_entries (question, answer, topic_code, published, created_by, updated_by) "
                + "VALUES ('Old code FAQ', '', 'LIVING', TRUE, 210, 210)");
        long faq = count(db, "SELECT id FROM faq_entries WHERE question = 'Old code FAQ'");
        db.update("INSERT INTO faq_resources (faq_id, kind, target_id, url, label, sort_order) "
                + "VALUES (?, 'GUIDE', 20, NULL, 'x', 0)", faq);
        db.update("INSERT INTO faq_sources (question_id, answer_id, faq_id, processed_by) VALUES (3007, 3107, ?, 210)", faq);
        db.update("INSERT INTO faq_answers (faq_id, question_id, answer_id, content) VALUES (?, 3007, 3107, 'A7 copied')",
                faq);
        db.update("DELETE FROM faq_skipped_suggestions WHERE question_id = 3007 AND answer_id = 3107");
        assertThat(db.queryForObject("SELECT CONCAT(id, '/', status, '/', content IS NULL) FROM faq_sources "
                + "WHERE question_id = 3007", String.class)).isEqualTo("50/USED/1");
        // FaqService.skip of a new suggestion 3008/3108
        db.update("INSERT INTO blogs (id, author_id, blog_type, title, content, status) "
                + "VALUES (3008, 201, 'QA', 'Q8', 'q', 'PUBLISHED')");
        db.update("INSERT INTO comments (id, blog_id, author_id, content, status) VALUES (3108, 3008, 202, 'A8', 'PUBLISHED')");
        db.update("UPDATE blogs SET best_comment_id = 3108 WHERE id = 3008");
        db.update("INSERT INTO faq_skipped_suggestions (question_id, answer_id, skipped_by) VALUES (3008, 3108, 211) "
                + "ON DUPLICATE KEY UPDATE skipped_by = VALUES(skipped_by)");
        // ChatService.reportMessage with evidence (message 5002 of case 702)
        db.update("INSERT INTO reports (case_id, reporter_id, reason_id) VALUES (702, 203, 1)");
        long report = count(db, "SELECT id FROM reports WHERE case_id = 702 AND reporter_id = 203");
        db.update("INSERT INTO chat_report_evidence (report_id, message_id, plaintext) VALUES (?, 5002, '{\"text\":\"old\"}')",
                report);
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
                    // the contract step sets it for its session; a pooled connection goes back with the default
                    try (var reset = connection.createStatement()) {
                        reset.execute("SET SESSION group_concat_max_len = DEFAULT");
                    }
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

    private static long count(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Long.class);
    }
}
