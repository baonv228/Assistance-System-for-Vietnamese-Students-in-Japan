package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.sql.SQLSyntaxErrorException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The code of "Sổ làm thêm" on a database that has not run V32 yet, as the shared server database (Flyway off there)
 * until someone applies it: its own database {@code asvsj_work_v31_test_20261229}, without any migration of the module. The work
 * API answers 503 WMSG-11 (never "Có lỗi xảy ra"), the log names the migration once, and "Xóa tài khoản" still
 * deletes the account (it empties the work tables only where they exist).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_work_v31_test_20261229?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=3",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class WorkBeforeMigrationFlowTest {

    private static final String BASE = "/api/me/work";
    private static final String CSRF = "test-csrf-token";
    /** Every migration that touches a {@code work_…} table. */
    private static final String WORK_MIGRATIONS = "'32', '33', '34', '45', '48', '59'";
    private static final String HINT = "up to V48 (work_books_and_work_rules) with Flyway";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private WorkController controller;

    private final List<Long> users = new ArrayList<>();

    /**
     * Block K3 (V37) gave users columns the code reads on every request (the Google / Facebook ids), so this database
     * cannot simply stop before the work migrations any more: it is migrated to the latest version, then the work
     * tables and the history rows of their migrations are dropped again (DECISIONS G5 of the database refactor). The
     * next start applies them again out of order, and this undoes it again.
     */
    @TestConfiguration
    static class WithoutTheWorkMigrations {

        @Bean
        FlywayMigrationStrategy migrateThenDropTheWorkTables() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("latest").load().migrate();
                JdbcTemplate db = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                List<String> tables = db.queryForList("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = DATABASE() AND table_name LIKE 'work\\_%'""", String.class);
                if (!tables.isEmpty()) {
                    db.execute("DROP TABLE " + String.join(", ", tables));   // one statement: no foreign key order
                }
                db.update("DELETE FROM " + flyway.getConfiguration().getTable()
                        + " WHERE version IN (" + WORK_MIGRATIONS + ")");
            };
        }
    }

    @BeforeEach
    void theDatabaseHasNotRunV32() {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name LIKE 'work\\_%'""", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ("
                + WORK_MIGRATIONS + ")", Integer.class)).isZero();
    }

    @AfterEach
    void deleteMembers() {
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
    }

    private long member() {
        String email = "work-v31-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Work V31', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private ResultActions getAs(long id, String url) throws Exception {
        return mvc.perform(get(url).session(WorkTestSupport.session(id, "USER")));
    }

    private ResultActions postAs(long id, String url, String body) throws Exception {
        return mvc.perform(post(url).session(WorkTestSupport.session(id, "USER"))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode tree(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void expectNotMigrated(ResultActions result, String what) throws Exception {
        assertThat(result.andReturn().getResponse().getStatus()).as(what).isEqualTo(503);
        JsonNode answer = tree(result);
        assertThat(answer.get("success").asBoolean()).as(what).isFalse();
        assertThat(answer.get("message").asText()).as(what).isEqualTo(WorkException.NOT_MIGRATED);
        assertThat(answer.get("data").get("code").asText()).as(what).isEqualTo("WMSG-11");
    }

    @Test
    void everyWorkCallSaysTheDatabaseIsNotReadyAndTheLogSaysWhyOnce(CapturedOutput output) throws Exception {
        long me = member();
        for (String url : List.of("/overview", "/places", "/shifts", "/vacations", "/rules", "/statistics?by=WEEK",
                "/export?from=2026-12-01&to=2026-12-31")) {
            expectNotMigrated(getAs(me, BASE + url), url);
        }
        expectNotMigrated(postAs(me, BASE + "/places", "{\"name\":\"Lawson\",\"category\":\"KONBINI\"}"), "POST /places");
        // fields are still checked first (400), then the place is read
        String tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Tokyo")).plusDays(1).toString();
        expectNotMigrated(postAs(me, BASE + "/shifts/check", """
                {"workPlaceId":1,"start":"%1$sT18:00","end":"%1$sT22:00","breakMinutes":0}""".formatted(tomorrow)),
                "POST /shifts/check");
        assertThat(postAs(me, BASE + "/shifts/check", "{}").andReturn().getResponse().getStatus()).isEqualTo(400);

        // the page itself is still served, and guests still sign in first
        assertThat(getAs(me, "/work").andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(get(BASE + "/overview")).andReturn().getResponse().getStatus()).isEqualTo(401);

        String log = output.getAll();
        int first = log.indexOf(HINT);
        assertThat(first).as("the WARN names the migration").isPositive();
        assertThat(log.indexOf(HINT, first + 1)).as("only once").isNegative();
        assertThat(log).doesNotContain("Lawson");
    }

    @Test
    void anotherSqlErrorIsStillAnError() throws Exception {
        long me = member();
        Object real = ReflectionTestUtils.getField(controller, "insightService");
        WorkInsightService broken = mock(WorkInsightService.class);
        when(broken.rules(any())).thenThrow(new BadSqlGrammarException("PreparedStatementCallback", "SELECT",
                new SQLSyntaxErrorException("Table 'asvsj.users' doesn't exist", "42S02", 1146)));
        ReflectionTestUtils.setField(controller, "insightService", broken);
        try {
            // not swallowed into WMSG-11: MockMvc rethrows what the server would answer with a 500
            assertThatThrownBy(() -> getAs(me, BASE + "/rules"))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(BadSqlGrammarException.class);
        } finally {
            ReflectionTestUtils.setField(controller, "insightService", real);
        }
    }

    @Test
    void xoaTaiKhoanStillDeletesTheAccount() throws Exception {
        long me = member();
        ResultActions deleted = mvc.perform(delete("/api/me").session(WorkTestSupport.session(me, "USER"))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF));
        assertThat(deleted.andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(tree(deleted).get("message").asText()).isEqualTo("Đã xóa tài khoản.");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, me)).isEqualTo("DELETED");
    }
}
