package com.sep490.vsa.feature.chat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.chat.ChatRepository.MemberRow;
import com.sep490.vsa.feature.chat.ChatRepository.ReactionRow;
import com.sep490.vsa.feature.moderation.ImageModerator;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * K10 independent test (tester 1): V44's copy on rows that {@code migration-trials/K10/seed-v34.sql} does not hold,
 * and the K10 repository on the copied rows. Fixture {@code seed-v34-tester1.sql}: two identical version rows of one
 * message and a later version whose replaced_at is earlier (the list keeps the id order and both duplicates), version
 * times 0001-01-01 and 9999-12-31, empty strings and a CHAR(64) tag with trailing spaces, NUL characters in a version
 * and as an emoji, the largest BIGINT member id (a reaction key of 19 digits, a side of its own), a conversation whose
 * starter is not in the pair and has no member rows. {@code checks-v44-tester1.sql} compares the old tables with the
 * new columns byte for byte (the old tables are named only in those fixtures, DECISIONS G8).
 * <p>
 * Same Spring properties and mocks as {@link ChatV44MigrationFlowTest}, so the context is shared. Runs on a fresh
 * random schema of the local test server (Flyway to V34, the fixture, Flyway to V44), dropped at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"              // ASVSJ places only: no calls to OpenStreetMap from the tests
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ChatV44CopyEdgesTester1FlowTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "migration-trials", "K10");
    private static final long MAX = Long.MAX_VALUE;
    private static final String NUL = "\u0000";
    private static final String VERSION_ONE = "a" + NUL + "b\n\t\"q\" \\ </script> 😀‍👩‍👧";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private ImageModerator moderator;

    @Test
    void v44KeepsDuplicatesExtremesNulsAndTheLargestIdAndTheRepositoryReadsThem() throws Exception {
        String schema = "asvsj_k10t1_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(schema, "34").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(schema);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    statements(FIXTURES.resolve("seed-v34-tester1.sql")).forEach(db::execute);
                    assertThat(flyway(schema, "44").migrate().success).isTrue();

                    for (String check : statements(FIXTURES.resolve("checks-v44-tester1.sql"))) {
                        Map<String, Object> row = db.queryForMap(check);
                        Object ok = row.get("ok");
                        assertThat(ok instanceof Boolean b ? (b ? 1 : 0) : ((Number) ok).intValue())
                                .as((String) row.get("name")).isEqualTo(1);
                    }

                    // the lists exactly: id order (not time order), the duplicate kept, NUL and joiners intact
                    assertThat(edits(db, 3001)).containsExactly(
                            version(VERSION_ONE, null, null, null, "2026-12-01T10:05:00Z"),
                            version(VERSION_ONE, null, null, null, "2026-12-01T10:05:00Z"),
                            version("v2", null, null, null, "2026-12-01T10:01:00Z"));
                    // extreme times in the CHECK's pattern, "" kept apart from null, the tag as the CHAR column read it
                    assertThat(edits(db, 3002)).containsExactly(
                            version("first", null, null, null, "0001-01-01T00:00:00Z"),
                            version("", "", "", "abc", "9999-12-31T23:59:59Z"),
                            version(null, "c2lw", "x".repeat(32), "f".repeat(64), "2026-12-01T10:20:00Z"));
                    assertThat(reactions(db, 3001)).isEqualTo(Map.of("3001", NUL, Long.toString(MAX), "👍"));
                    assertThat(reactions(db, 3002)).isEqualTo(Map.of("3001", "\"", Long.toString(MAX), "\\"));
                    assertThat(db.queryForObject("SELECT edits IS NULL AND reactions IS NULL FROM chat_messages "
                            + "WHERE id = 3003", Boolean.class)).isTrue();

                    // the K10 repository on the copied rows
                    ChatRepository repo = new ChatRepository(db, new NamedParameterJdbcTemplate(db));
                    assertThat(repo.member(3001, MAX)).contains(new MemberRow("ACCEPTED", 3002, 3001));
                    assertThat(repo.member(3001, 3001)).contains(new MemberRow("REQUEST", 0, 0));
                    assertThat(repo.member(3002, 3001)).contains(new MemberRow("REQUEST", 0, 0));
                    assertThat(repo.member(3002, 3002)).contains(new MemberRow("REQUEST", 0, 0));
                    assertThat(repo.member(3002, 3003)).isEmpty();   // the starter outside the pair is no member
                    assertThat(repo.countEdits(3001)).isEqualTo(3);  // the duplicate counts toward the limit
                    assertThat(repo.countEdits(3002)).isEqualTo(3);
                    assertThat(repo.countEdits(3003)).isZero();
                    Map<Long, List<ReactionRow>> read = repo.reactionsOf(List.of(3001L, 3002L, 3003L));
                    assertThat(read).containsOnlyKeys(3001L, 3002L);
                    assertThat(read.get(3001L)).containsExactly(new ReactionRow(3001, 3001, NUL),
                            new ReactionRow(3001, MAX, "👍"));
                    assertThat(read.get(3002L)).containsExactly(new ReactionRow(3002, 3001, "\""),
                            new ReactionRow(3002, MAX, "\\"));

                    // the K10 writes on them: a key of 19 digits is set and taken back, the last one leaves NULL
                    Instant now = Instant.parse("2026-12-18T01:00:00Z");
                    repo.setReaction(3003, MAX, "😮", now);
                    assertThat(reactions(db, 3003)).isEqualTo(Map.of(Long.toString(MAX), "😮"));
                    repo.setReaction(3001, MAX, "❤️", now);
                    assertThat(reactions(db, 3001)).isEqualTo(Map.of("3001", NUL, Long.toString(MAX), "❤️"));
                    assertThat(repo.removeReaction(3001, MAX)).isEqualTo(1);
                    assertThat(repo.removeReaction(3001, MAX)).isZero();
                    assertThat(reactions(db, 3001)).isEqualTo(Map.of("3001", NUL));
                    assertThat(repo.removeReaction(3001, 3001)).isEqualTo(1);
                    assertThat(db.queryForObject("SELECT reactions IS NULL FROM chat_messages WHERE id = 3001",
                            Boolean.class)).isTrue();

                    assertThat(flyway(schema, "44").migrate().migrationsExecuted).isZero();
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    // ---------------------------------------------------------------- helpers

    private static Map<String, Object> version(String content, String ciphertext, String iv, String tag, String at) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("content", content);
        v.put("ciphertext", ciphertext);
        v.put("iv", iv);
        v.put("frankingTag", tag);
        v.put("replacedAt", at);
        return v;
    }

    private static List<Map<String, Object>> edits(JdbcTemplate db, long messageId) throws IOException {
        String json = db.queryForObject("SELECT CAST(edits AS CHAR) FROM chat_messages WHERE id = ?", String.class,
                messageId);
        return JSON.readValue(json, new TypeReference<>() { });
    }

    private static Map<String, String> reactions(JdbcTemplate db, long messageId) throws IOException {
        String json = db.queryForObject("SELECT CAST(reactions AS CHAR) FROM chat_messages WHERE id = ?", String.class,
                messageId);
        return JSON.readValue(json, new TypeReference<>() { });
    }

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
