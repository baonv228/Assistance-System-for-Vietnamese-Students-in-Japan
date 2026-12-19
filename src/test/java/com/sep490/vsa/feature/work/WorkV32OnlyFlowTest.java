package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The code of Phase 2–3 on a database that has run V32 but not V33/V34 yet (the shared server database keeps Flyway
 * off, so this happens until someone applies them): its own database {@code asvsj_work_v32_test_20261218}, with V32 but
 * not V33/V34. A missing table of V33 (1146) or a missing column V33 added to a V32 table (1054) answers 503 WMSG-11,
 * the log names it once with the migrations to apply and never anything of a member, and "Xóa tài khoản" still deletes
 * the account and its V32 book.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_work_v32_test_20261218?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=3",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class WorkV32OnlyFlowTest {

    private static final String BASE = "/api/me/work";
    private static final String CSRF = "test-csrf-token";
    private static final String HINT = "V34__part_time_work_figures.sql) with Flyway";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final List<Long> users = new ArrayList<>();

    /**
     * Block K3 (V37) gave users columns the code reads on every request (the Google / Facebook ids), so this database
     * cannot simply stop before the work migrations any more: it is migrated to the latest version, then the work
     * tables and the history rows of V32–V34 are dropped again and V32 alone is applied (DECISIONS G5 of the database
     * refactor). The next start applies V33–V34 again out of order, and this undoes it again.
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
                        + " WHERE version IN ('32', '33', '34')");
                // ... and V32 alone again
                Flyway.configure().configuration(flyway.getConfiguration()).target("32").load().migrate();
            };
        }
    }

    @BeforeEach
    void theDatabaseStopsAtV32() {
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history WHERE version IN ('32', '33', '34')""", String.class))
                .containsExactly("32");
        assertThat(tableExists("work_shifts")).isTrue();
        assertThat(tableExists("work_places")).isTrue();
        for (String table : List.of("work_place_wages", "work_shift_templates", "work_pay_records", "work_min_wages",
                "work_income_thresholds", "work_member_settings", "work_alert_marks")) {
            assertThat(tableExists(table)).as(table).isFalse();
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'work_shifts'
                  AND column_name = 'planned_night_break_minutes'""", Integer.class)).isZero();
    }

    @AfterEach
    void deleteMembers() {
        for (long id : users) {
            jdbc.update("DELETE FROM work_shifts WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_vacations WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_places WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
    }

    private boolean tableExists(String table) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?""",
                Integer.class, table) > 0;
    }

    private long member() {
        String email = "work-v32-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Work V32', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    /** A place and a shift written straight into the V32 tables. */
    private long bookOf(long me) {
        jdbc.update("""
                INSERT INTO work_places (user_id, name, category, color_index, created_at, updated_at)
                VALUES (?, 'Lawson V32', 'KONBINI', 0, NOW(), NOW())""", me);
        long place = jdbc.queryForObject("SELECT MAX(id) FROM work_places WHERE user_id = ?", Long.class, me);
        jdbc.update("""
                INSERT INTO work_shifts (user_id, work_place_id, status, planned_start_at, planned_end_at,
                                         planned_break_minutes, created_at, updated_at)
                VALUES (?, ?, 'PLANNED', '2026-12-20 09:00:00', '2026-12-20 13:00:00', 0, NOW(), NOW())""", me, place);
        return place;
    }

    private Cookie csrf() {
        return new Cookie("XSRF-TOKEN", CSRF);
    }

    private JsonNode tree(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void expectNotMigrated(ResultActions result, String what) throws Exception {
        assertThat(result.andReturn().getResponse().getStatus()).as(what + ": "
                + result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(503);
        JsonNode answer = tree(result);
        assertThat(answer.get("success").asBoolean()).as(what).isFalse();
        assertThat(answer.get("message").asText()).as(what).isEqualTo(WorkException.NOT_MIGRATED);
        assertThat(answer.at("/data/code").asText()).as(what).isEqualTo("WMSG-11");
    }

    @Test
    void everyCallNeedingV33SaysTheDatabaseIsNotReadyAndTheLogSaysWhyOnce(CapturedOutput output) throws Exception {
        long me = member();
        long place = bookOf(me);
        for (String url : List.of("/overview", "/places", "/shifts?from=2026-12-14&to=2026-12-20", "/rules",
                "/income", "/templates", "/pay-records", "/summary", "/places/" + place + "/wages")) {
            expectNotMigrated(mvc.perform(get(BASE + url).session(WorkTestSupport.session(me, "USER"))), "GET " + url);
        }
        for (String[] call : List.of(
                new String[]{"/places", "{\"name\":\"FamilyMart\",\"category\":\"KONBINI\",\"wage\":{\"hourlyWageYen\":1100}}"},
                new String[]{"/places/" + place + "/wages", "{\"hourlyWageYen\":1100}"},
                new String[]{"/shifts", "{\"workPlaceId\":" + place
                        + ",\"start\":\"2026-12-22T18:00\",\"end\":\"2026-12-22T22:00\",\"breakMinutes\":0}"},
                new String[]{"/templates", "{\"workPlaceId\":" + place
                        + ",\"weekdays\":[1],\"start\":\"18:00\",\"end\":\"22:00\"}"},
                new String[]{"/pay-records", "{\"workPlaceId\":" + place + ",\"month\":\"2026-11\",\"grossYen\":1000}"})) {
            expectNotMigrated(mvc.perform(post(BASE + call[0]).session(WorkTestSupport.session(me, "USER"))
                    .cookie(csrf()).header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON)
                    .content(call[1])), "POST " + call[0]);
        }
        expectNotMigrated(mvc.perform(put(BASE + "/places/" + place).session(WorkTestSupport.session(me, "USER"))
                .cookie(csrf()).header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Lawson V32 mới\",\"category\":\"KONBINI\",\"colorIndex\":0}")), "PUT /places");
        // nothing was half written
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ?", Integer.class, me))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ?", Integer.class, me))
                .isEqualTo(1);
        // guests still sign in first
        assertThat(mvc.perform(get(BASE + "/income")).andReturn().getResponse().getStatus()).isEqualTo(401);

        String log = output.getAll();
        int first = log.indexOf(HINT);
        assertThat(first).as("the WARN names the migrations").isPositive();
        assertThat(log.indexOf(HINT, first + 1)).as("only once").isNegative();
        assertThat(log).doesNotContain("Lawson V32").doesNotContain("FamilyMart");
    }

    @Test
    void xoaTaiKhoanDeletesTheAccountAndItsV32Book() throws Exception {
        long me = member();
        bookOf(me);
        ResultActions deleted = mvc.perform(delete("/api/me").session(WorkTestSupport.session(me, "USER"))
                .cookie(csrf()).header("X-XSRF-TOKEN", CSRF));
        assertThat(deleted.andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(tree(deleted).get("message").asText()).isEqualTo("Đã xóa tài khoản.");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, me)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_shifts WHERE user_id = ?", Integer.class, me))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ?", Integer.class, me))
                .isZero();
    }
}
