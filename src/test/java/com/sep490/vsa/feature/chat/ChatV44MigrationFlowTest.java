package com.sep490.vsa.feature.chat;

import com.sep490.vsa.feature.moderation.ImageModerator;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Block K10 of the database refactor (docs/database/rut-gon-50-bang, README 4.12), migration V44: each member's side of
 * a conversation moves into {@code chat_conversations} ({@code low_*} for {@code user_low_id}, {@code high_*} for
 * {@code user_high_id}), the earlier versions of a message into the JSON list {@code chat_messages.edits} and its
 * reactions into the JSON object {@code chat_messages.reactions}. Expand only: the old tables stay and are dropped by
 * V58.
 * <p>
 * Runs Flyway on a fresh random schema of the local test server: up to V34 (frozen, so later blocks cannot break the
 * seed), the rows of {@code src/test/resources/migration-trials/K10/seed-v34.sql} (a request with notify columns, a
 * conversation started by the higher id with one side cleared, one with only one side's row, one without rows, one
 * with a stray third row, a declined one; versions of 44,000 characters, of 2,000 characters of 3 and 4 bytes, with
 * quotes and backslashes, one all NULL; reactions with an empty emoji, a lone U+FE0F and 16 characters), then
 * V35…V44, every check of {@code checks-v44.sql} and the exact rows. The old tables are named only in those fixtures
 * (DECISIONS G8). The schema is dropped at the end. Same Spring properties and mocks as {@link ChatFlowTest}, so the
 * context is shared.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"              // ASVSJ places only: no calls to OpenStreetMap from the tests
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ChatV44MigrationFlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K10");
    private static final Path V44 = Path.of("src", "main", "resources", "db", "migration",
            "V44__chat_conversation_sides_and_message_json.sql");
    private static final String SIDES = """
            SELECT CONCAT_WS(' ', id, low_state, high_state, low_last_read_id, high_last_read_id, low_cleared_id,
                       high_cleared_id, low_notified_up_to_id, high_notified_up_to_id,
                       COALESCE(DATE_FORMAT(low_emailed_at, '%Y-%m-%dT%H:%i:%s'), '-'),
                       COALESCE(DATE_FORMAT(high_emailed_at, '%Y-%m-%dT%H:%i:%s'), '-'),
                       COALESCE(DATE_FORMAT(low_pushed_at, '%Y-%m-%dT%H:%i:%s.%f'), '-'),
                       COALESCE(DATE_FORMAT(high_pushed_at, '%Y-%m-%dT%H:%i:%s.%f'), '-'),
                       DATE_FORMAT(low_updated_at, '%Y-%m-%dT%H:%i:%s'), DATE_FORMAT(high_updated_at, '%Y-%m-%dT%H:%i:%s'))
            FROM chat_conversations WHERE id BETWEEN 1001 AND 1006 ORDER BY id""";
    private static final String MESSAGES = """
            SELECT CONCAT_WS(' ', id, COALESCE(JSON_LENGTH(edits), '-'), COALESCE(CAST(JSON_KEYS(reactions) AS CHAR), '-'))
            FROM chat_messages WHERE id BETWEEN 1001 AND 1010 ORDER BY id""";
    private static final String REACTIONS = """
            SELECT CONCAT_WS(' ', m.id, j.k, HEX(JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', j.k, '"')))))
            FROM chat_messages m, JSON_TABLE(JSON_KEYS(m.reactions), '$[*]' COLUMNS (k VARCHAR(20) PATH '$')) j
            WHERE m.id BETWEEN 1001 AND 1010 ORDER BY m.id, CAST(j.k AS UNSIGNED)""";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private ImageModerator moderator;

    @Test
    void v44MovesTheSidesEditsAndReactionsAndKeepsTheOldTables() throws Exception {
        String schema = "asvsj_k10_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(schema, "34").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(schema);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    statements(FIXTURES.resolve("seed-v34.sql")).forEach(db::execute);

                    // V35…V44, V44 recorded as a success (read by its version: a later block may be the latest)
                    Flyway upToV44 = flyway(schema, "44");
                    assertThat(upToV44.migrate().success).isTrue();
                    assertThat(db.queryForObject("SELECT CONCAT(script, ' ', success) FROM flyway_schema_history "
                            + "WHERE version = '44'", String.class))
                            .isEqualTo("V44__chat_conversation_sides_and_message_json.sql 1");
                    assertThat(upToV44.validateWithResult().validationSuccessful).isTrue();

                    for (String check : statements(FIXTURES.resolve("checks-v44.sql"))) {
                        Map<String, Object> row = db.queryForMap(check);
                        Object ok = row.get("ok");
                        assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue())
                                .as((String) row.get("name")).isEqualTo(1);
                    }

                    // the two sides of every conversation of the seed
                    List<String> sides = db.queryForList(SIDES, String.class);
                    assertThat(sides).containsExactly(
                            "1001 ACCEPTED REQUEST 1003 1001 0 0 0 1002 - 2026-11-01T11:00:00 - "
                                    + "2026-11-01T10:00:30.123000 2026-11-01T10:00:05 2026-11-01T10:00:00",
                            // started by the higher id; its side cleared up to 1006
                            "1002 ACCEPTED ACCEPTED 1005 1006 0 1006 0 1006 - 2026-11-02T12:30:00 "
                                    + "2026-11-02T10:30:00.999000 - 2026-11-02T11:00:00 2026-11-02T12:00:00",
                            // only the low side had a row: the high side (the starter) by default
                            "1003 REQUEST ACCEPTED 0 0 0 0 0 0 - - - - 2026-11-03T10:00:00 2026-11-03T10:00:00",
                            // no row at all: both by default, updated_at = created_at
                            "1004 ACCEPTED REQUEST 0 0 0 0 0 0 - - - - 2026-11-04T10:00:00 2026-11-04T10:00:00",
                            // the stray row of member 1003 (not in this conversation) is left out
                            "1005 ACCEPTED ACCEPTED 0 0 0 0 0 0 - - - - 2026-11-05T10:00:01 2026-11-05T10:00:02",
                            "1006 DECLINED ACCEPTED 0 0 1008 0 0 0 - - - - 2026-11-06T12:00:00 2026-11-06T10:00:00");
                    // how many earlier versions each message has, and who reacted
                    List<String> messages = db.queryForList(MESSAGES, String.class);
                    assertThat(messages).containsExactly(
                            "1001 - [\"1002\"]", "1002 2 -", "1003 - -", "1004 2 [\"1002\", \"1004\"]",
                            "1005 1 [\"1002\", \"1003\"]", "1006 1 -", "1007 7 -",
                            "1008 - [\"1005\"]",            // the empty emoji of 1006 is left out
                            "1009 - -",
                            "1010 - -");                    // its only reaction was empty
                    List<String> reactions = db.queryForList(REACTIONS, String.class);
                    assertThat(reactions).containsExactly(
                            "1001 1002 EFB88F",              // a lone U+FE0F, which the collation compares equal to ''
                            "1004 1002 F09F918D", "1004 1004 F09F9882",
                            "1005 1002 " + "F09F918D".repeat(16), "1005 1003 E29DA4EFB88F",
                            "1008 1005 F09F998F");

                    // the three copies are repeatable: running them again leaves every row as it is
                    List<String> copies = statements(V44).stream()
                            .filter(s -> s.startsWith("UPDATE") || s.startsWith("SET SESSION")).toList();
                    assertThat(copies).hasSize(5);
                    copies.forEach(db::execute);
                    assertThat(db.queryForList(SIDES, String.class)).isEqualTo(sides);
                    assertThat(db.queryForList(MESSAGES, String.class)).isEqualTo(messages);
                    assertThat(db.queryForList(REACTIONS, String.class)).isEqualTo(reactions);

                    // what the code before K10 inserts (no state named): the starter's side ACCEPTED, either order
                    db.update("INSERT INTO chat_conversations (user_low_id, user_high_id, started_by, created_at) "
                            + "VALUES (1002, 1005, 1005, NOW())");
                    assertThat(db.queryForObject("SELECT CONCAT(low_state, ' ', high_state, ' ', low_last_read_id, ' ', "
                            + "high_cleared_id) FROM chat_conversations WHERE user_low_id = 1002 AND user_high_id = 1005",
                            String.class)).isEqualTo("REQUEST ACCEPTED 0 0");
                    db.update("DELETE FROM chat_conversations WHERE user_low_id = 1002 AND user_high_id = 1005");
                    db.update("INSERT INTO chat_conversations (user_low_id, user_high_id, started_by) "
                            + "VALUES (1002, 1005, 1002)");
                    assertThat(db.queryForObject("SELECT CONCAT(low_state, ' ', high_state) FROM chat_conversations "
                            + "WHERE user_low_id = 1002 AND user_high_id = 1005", String.class))
                            .isEqualTo("ACCEPTED REQUEST");
                    assertThatThrownBy(() -> db.update("UPDATE chat_conversations SET high_state = 'BLOCKED' "
                            + "WHERE id = 1001")).isInstanceOf(DataAccessException.class)
                            .hasMessageContaining("ck_chat_high_state");

                    // nothing left to run
                    assertThat(flyway(schema, "44").migrate().migrationsExecuted).isZero();

                    // V45–V59: the old tables go (V58's drift check finds nothing), sides, edits and reactions stay
                    sides = db.queryForList(SIDES, String.class);
                    assertThat(flyway(schema, "59").migrate().success).isTrue();
                    assertThat(db.queryForList(SIDES, String.class)).isEqualTo(sides);
                    assertThat(db.queryForList(MESSAGES, String.class)).isEqualTo(messages);
                    assertThat(db.queryForList(REACTIONS, String.class)).isEqualTo(reactions);
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The statements of a SQL file: comment lines and comments after a ";" dropped, split at ";". */
    private static List<String> statements(Path file) throws IOException {
        String sql = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.strip().startsWith("--"))
                .map(line -> line.replaceFirst(";\\s+--\\s.*$", ";"))
                .reduce("", (a, b) -> a + "\n" + b);
        return Arrays.stream(sql.split(";")).map(String::strip).filter(t -> !t.isEmpty()).toList();
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").outOfOrder(true).target(target).load();
    }
}
