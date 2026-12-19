package com.sep490.vsa.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Block K7, independent tester (test-3): the length limits of {@code catalog_items}, one per list
 * ({@code ck_catalog_name_length}: blog and learning topic names 60, FAQ and guide topic titles 100, stage titles 120,
 * the lengths the old columns allowed), with the fixture
 * {@code src/test/resources/migration-trials/K7/tester3-limits-v40.sql}.
 * <ul>
 *   <li>V41 copies a name at each old limit, written in letters of two or three bytes (so a limit counted in bytes
 *   would refuse it), and 50-character icons, byte for byte.</li>
 *   <li>After V41 each list refuses one letter more than its own limit (only the blog topic case was covered); a stage
 *   title takes 120 letters.</li>
 *   <li>The id reserve counts the activity log's BLOG_TOPIC rows only: a row without a target id or of another target
 *   type with a larger id does not move it.</li>
 * </ul>
 * A fresh random schema of the local test server, dropped at the end, through the DataSource the asvsj_test flow tests
 * share (the same properties as {@link K7CopyEdgesTesterFlowTest}). The old tables are named only in the fixture
 * (DECISIONS G8).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7NameLimitsTester3FlowTest {

    private static final Path FIXTURE = Path.of("src", "test", "resources", "migration-trials", "K7",
            "tester3-limits-v40.sql");
    /** The fixture's letters: three bytes each but U+01A1 (two). */
    private static final String BLOG_LETTER = "ệ";
    private static final String LEARNING_LETTER = "ữ";
    private static final String FAQ_LETTER = "ơ";
    private static final String GUIDE_LETTER = "ạ";
    private static final String STAGE_LETTER = "ằ";
    /** Error codes: CHECK constraint violated, data too long for the column. */
    private static final int CHECK_FAILED = 3819;
    private static final int TOO_LONG = 1406;

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void v41CopiesNamesAtTheOldLimitsAndEachListKeepsItsOwnLimit() throws Exception {
        String s = "asvsj_k7t3_limit_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            flyway(s, "40").migrate();
            try (Connection connection = dataSource.getConnection()) {
                String catalogBefore = connection.getCatalog();
                connection.setCatalog(s);
                try {
                    JdbcTemplate db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    for (String statement : statements(FIXTURE)) {
                        db.execute(statement);
                    }
                    assertThat(flyway(s, "41").migrate().migrationsExecuted).as("V41 over the fixture").isEqualTo(1);

                    copiedAtTheOldLimits(db);
                    reserveCountsBlogTopicRowsOnly(db);
                    eachListKeepsItsOwnLimit(db);

                    Flyway again = flyway(s, "41");
                    assertThat(again.migrate().migrationsExecuted).isZero();
                    assertThat(again.validateWithResult().validationSuccessful).isTrue();
                } finally {
                    connection.setCatalog(catalogBefore);
                }
            }
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS `" + s + "`");
        }
    }

    private void copiedAtTheOldLimits(JdbcTemplate db) {
        assertThat(nameAndIcon(db, "SELECT name, icon FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = 8901"))
                .containsExactly(BLOG_LETTER.repeat(60), null);
        assertThat(db.queryForObject("SELECT blog_topic_name FROM catalog_items WHERE id = 8901", String.class))
                .isEqualTo(BLOG_LETTER.repeat(60));
        assertThat(nameAndIcon(db, "SELECT name, icon FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = 'k7t3lim'"))
                .containsExactly(LEARNING_LETTER.repeat(60), "i".repeat(50));
        assertThat(nameAndIcon(db, "SELECT name, icon FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code = 'K7T3LIMF'"))
                .containsExactly(FAQ_LETTER.repeat(100), null);
        assertThat(nameAndIcon(db, "SELECT name, icon FROM catalog_items WHERE scope = 'GUIDE_TOPIC' AND code = 'K7T3LIMG'"))
                .containsExactly(GUIDE_LETTER.repeat(100), null);
        assertThat(nameAndIcon(db, "SELECT name, icon FROM catalog_items WHERE scope = 'GUIDE_STAGE' AND code = 'LEAVE'"))
                .containsExactly(STAGE_LETTER.repeat(120), "flight_takeoff");
        assertThat(db.queryForObject("SELECT icon FROM catalog_items WHERE scope = 'GUIDE_STAGE' AND code = 'HOME'",
                String.class)).isEqualTo("h".repeat(50));
    }

    private void reserveCountsBlogTopicRowsOnly(JdbcTemplate db) {
        // GREATEST(largest blog topic id 8901, largest BLOG_TOPIC log target 8950, next id 8902 - 1) + 1000; the USER
        // row 999999 and the row without a target id play no part
        assertThat(db.queryForObject("SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'", Long.class))
                .isEqualTo(9950L);
        assertThat(db.queryForObject("SELECT MAX(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC'", Long.class))
                .isEqualTo(8901L);
        // a blog topic the K7 code adds comes after every row of the other lists
        db.update("INSERT INTO catalog_items (scope, name, sort_order) VALUES ('BLOG_TOPIC', 'K7T3 sau kho', 31)");
        assertThat(db.queryForObject("SELECT id > (SELECT MAX(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC') "
                + "FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'K7T3 sau kho'", Boolean.class)).isTrue();
    }

    private void eachListKeepsItsOwnLimit(JdbcTemplate db) {
        String insert = "INSERT INTO catalog_items (scope, code, name, icon) VALUES (?, ?, ?, ?)";
        // the lists of 60: one letter more is refused by the CHECK (the column itself takes 120)
        refused(db, CHECK_FAILED, "ck_catalog_name_length", insert, "BLOG_TOPIC", null, BLOG_LETTER.repeat(61), null);
        refused(db, CHECK_FAILED, "ck_catalog_name_length", insert, "LEARNING_TOPIC", "k7t3l61",
                LEARNING_LETTER.repeat(61), "label");
        assertThat(db.update(insert, "LEARNING_TOPIC", "k7t3l60", LEARNING_LETTER.repeat(60), "label")).isEqualTo(1);
        // the lists of 100
        refused(db, CHECK_FAILED, "ck_catalog_name_length", insert, "FAQ_TOPIC", "K7T3F101", FAQ_LETTER.repeat(101), null);
        assertThat(db.update(insert, "FAQ_TOPIC", "K7T3F100", FAQ_LETTER.repeat(100), null)).isEqualTo(1);
        refused(db, CHECK_FAILED, "ck_catalog_name_length", insert, "GUIDE_TOPIC", "K7T3G101",
                GUIDE_LETTER.repeat(101), null);
        assertThat(db.update(insert, "GUIDE_TOPIC", "K7T3G100", GUIDE_LETTER.repeat(100), null)).isEqualTo(1);
        // a stage title takes 120 letters; the 121st is too long for the column itself
        String rename = "UPDATE catalog_items SET name = ? WHERE scope = 'GUIDE_STAGE' AND code = 'PRE'";
        assertThat(db.update(rename, STAGE_LETTER.repeat(120))).isEqualTo(1);
        refused(db, TOO_LONG, "name", rename, STAGE_LETTER.repeat(121));
        // icons keep the old 50 characters
        refused(db, TOO_LONG, "icon", "UPDATE catalog_items SET icon = ? WHERE scope = 'LEARNING_TOPIC' AND code = 'k7t3lim'",
                "i".repeat(51));
        // nothing refused was stored
        assertThat(db.queryForList("SELECT CONCAT(scope, ' ', code, ' ', CHAR_LENGTH(name)) FROM catalog_items "
                + "WHERE code LIKE 'k7t3l6%' OR code LIKE 'K7T3F1%' OR code LIKE 'K7T3G1%' OR code = 'PRE' "
                + "ORDER BY scope, code", String.class)).containsExactly(
                "FAQ_TOPIC K7T3F100 100", "GUIDE_STAGE PRE 120", "GUIDE_TOPIC K7T3G100 100",
                "LEARNING_TOPIC k7t3l60 60");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE CHAR_LENGTH(name) = 61 "
                + "OR CHAR_LENGTH(name) = 101 OR CHAR_LENGTH(icon) > 50", Integer.class)).isZero();
    }

    private static List<String> nameAndIcon(JdbcTemplate db, String sql) {
        List<List<String>> rows = db.query(sql, (rs, i) -> Arrays.asList(rs.getString(1), rs.getString(2)));
        assertThat(rows).as(sql).hasSize(1);
        return rows.get(0);
    }

    /** The statement fails with this MySQL error code and a message naming {@code what}. */
    private static void refused(JdbcTemplate db, int code, String what, String sql, Object... args) {
        try {
            db.update(sql, args);
        } catch (DataAccessException e) {
            Throwable cause = e;
            while (cause != null && !(cause instanceof SQLException)) {
                cause = cause.getCause();
            }
            assertThat(cause).as("SQLException under %s", e).isNotNull();
            SQLException sqlError = (SQLException) cause;
            assertThat(sqlError.getErrorCode()).as(sqlError.getMessage()).isEqualTo(code);
            assertThat(sqlError.getMessage()).contains(what);
            return;
        }
        fail("Accepted, expected error " + code + " on " + what + ": " + sql);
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
}
