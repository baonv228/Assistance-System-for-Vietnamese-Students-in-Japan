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
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The payslip code on a database that has run V44 but not V45 yet (after-tax contract §6.6, §11.24; the shared server
 * database keeps Flyway off): its own database {@code asvsj_work_v44_test_20261222}, migrated to V44 only
 * ({@code spring.flyway.target=44}). The payroll endpoints answer 503 WMSG-11, pay records work as before (deductions
 * null, never selected), a pay-record write holding deductions answers 503 before any check, deleting a place skips the
 * clean-up, the log names V45 once and nothing of a member, and the column check is cached for a minute.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_work_v44_test_20261222?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.flyway.target=44",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(WorkTestSupport.ClockConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class WorkPayrollBeforeV45FlowTest {

    private static final String BASE = "/api/me/work";
    private static final String CSRF = "test-csrf-token";
    private static final String HINT = "apply V45__work_payroll_settings.sql with Flyway";

    /** The three statements of V45, and how to take them back. */
    private static final List<String> ADD = List.of(
            "ALTER TABLE work_places ADD COLUMN payroll_settings JSON NULL, ADD CONSTRAINT ck_wp_payroll_json "
                    + "CHECK (payroll_settings IS NULL OR JSON_VALID(payroll_settings))",
            "ALTER TABLE work_member_settings ADD COLUMN tax_settings JSON NULL, ADD CONSTRAINT ck_wms_tax_json "
                    + "CHECK (tax_settings IS NULL OR JSON_VALID(tax_settings))",
            "ALTER TABLE work_pay_records ADD COLUMN deductions JSON NULL, ADD CONSTRAINT ck_wpr_deductions_json "
                    + "CHECK (deductions IS NULL OR JSON_VALID(deductions))");
    private static final List<String[]> COLUMNS = List.of(
            new String[]{"work_places", "payroll_settings", "ck_wp_payroll_json"},
            new String[]{"work_member_settings", "tax_settings", "ck_wms_tax_json"},
            new String[]{"work_pay_records", "deductions", "ck_wpr_deductions_json"});

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private WorkPayrollSchema schema;
    @Autowired
    private WorkTestSupport.MovableClock clock;

    private final List<Long> users = new ArrayList<>();

    /**
     * Migrates to V44 (the target above). Should this database have run V45 once (another configuration pointed at
     * it), V45 is taken back again: its constraints and columns dropped and its history row deleted.
     */
    @TestConfiguration
    static class StopAtV44 {

        @Bean
        FlywayMigrationStrategy migrateToV44Only() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("44").load().migrate();
                dropV45(new JdbcTemplate(flyway.getConfiguration().getDataSource()));
                new JdbcTemplate(flyway.getConfiguration().getDataSource()).update("DELETE FROM "
                        + flyway.getConfiguration().getTable() + " WHERE version = '45'");
            };
        }
    }

    private static boolean hasColumn(JdbcTemplate db, String table, String column) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""",
                Integer.class, table, column) > 0;
    }

    private static void dropV45(JdbcTemplate db) {
        for (String[] c : COLUMNS) {
            if (hasColumn(db, c[0], c[1])) {
                db.execute("ALTER TABLE " + c[0] + " DROP CHECK " + c[2] + ", DROP COLUMN " + c[1]);
            }
        }
    }

    @BeforeEach
    void theDatabaseStopsAtV44() {
        clock.set(WorkTestSupport.TODAY.atTime(LocalTime.NOON).atZone(WorkTestSupport.JAPAN).toInstant());
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE version IN ('44', '45')",
                String.class)).containsExactly("44");
        for (String[] c : COLUMNS) {
            assertThat(hasColumn(jdbc, c[0], c[1])).as(c[0] + "." + c[1]).isFalse();
        }
        schema.forget();
    }

    @AfterEach
    void deleteMembers() {
        for (long id : users) {
            jdbc.update("DELETE FROM work_pay_records WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_shifts WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_places WHERE user_id = ?", id);
            jdbc.update("DELETE FROM work_member_settings WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
        schema.forget();
    }

    private long member() {
        String email = "work-v44-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Work V44', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private ResultActions call(MockHttpServletRequestBuilder request, long me, String body) throws Exception {
        request.session(WorkTestSupport.session(me, "USER"));
        if (body != null) {
            request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                    .contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    private ResultActions deleteCall(String url, long me) throws Exception {
        return mvc.perform(delete(url).session(WorkTestSupport.session(me, "USER"))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF));
    }

    private static int status(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode tree(ResultActions result) throws Exception {
        return json.readTree(body(result));
    }

    private void expectNotMigrated(ResultActions result, String what) throws Exception {
        assertThat(status(result)).as(what + ": " + body(result)).isEqualTo(503);
        JsonNode answer = tree(result);
        assertThat(answer.get("success").asBoolean()).as(what).isFalse();
        assertThat(answer.get("message").asText()).as(what).isEqualTo(WorkException.NOT_MIGRATED);
        assertThat(answer.at("/data/code").asText()).as(what).isEqualTo("WMSG-11");
    }

    private long place(long me, String name) throws Exception {
        ResultActions created = call(post(BASE + "/places"), me,
                "{\"name\":\"" + name + "\",\"category\":\"KONBINI\",\"colorIndex\":1}");
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        return tree(created).at("/data/place/id").asLong();
    }

    @Test
    void thePayrollEndpointsSayTheDatabaseIsNotReadyAndTheLogSaysWhyOnce(CapturedOutput output) throws Exception {
        long me = member();
        long lawson = place(me, "Lawson V44");
        for (String url : List.of("/payroll", "/payroll?year=2026", "/tax-settings", "/places/" + lawson + "/payroll",
                "/places/999999999/payroll")) {
            expectNotMigrated(call(get(BASE + url), me, null), "GET " + url);
        }
        expectNotMigrated(call(put(BASE + "/tax-settings"), me, "{\"residency\":\"RESIDENT\"}"), "PUT /tax-settings");
        expectNotMigrated(call(put(BASE + "/places/" + lawson + "/payroll"), me, "{\"payPeriod\":\"MONTHLY\"}"),
                "PUT /places/{id}/payroll");
        // the rest of the module answers as before
        for (String url : List.of("/overview", "/places", "/income?year=2026", "/pay-records", "/settings",
                "/summary")) {
            ResultActions result = call(get(BASE + url), me, null);
            assertThat(status(result)).as(url + ": " + body(result)).isEqualTo(200);
        }
        ResultActions alerts = call(put(BASE + "/settings"), me, "{\"alertsEnabled\":false}");
        assertThat(status(alerts)).as(body(alerts)).isEqualTo(200);
        // guests still sign in first
        assertThat(mvc.perform(get(BASE + "/payroll")).andReturn().getResponse().getStatus()).isEqualTo(401);

        String log = output.getAll();
        int first = log.indexOf(HINT);
        assertThat(first).as("the WARN names V45").isPositive();
        assertThat(log.indexOf(HINT, first + 1)).as("only once").isNegative();
        assertThat(log).doesNotContain("Lawson V44");
    }

    @Test
    void payRecordsWorkAsBeforeAndDeductionsWaitForV45() throws Exception {
        long me = member();
        long lawson = place(me, "Lawson V44");
        String base = "{\"workPlaceId\":" + lawson + ",\"month\":\"2026-11\",\"grossYen\":150000";
        // without deductions, with null, {} or an object of nulls: saved as today
        ResultActions created = call(post(BASE + "/pay-records"), me, base + "}");
        assertThat(status(created)).as(body(created)).isEqualTo(201);
        JsonNode record = tree(created).at("/data/record");
        assertThat(record.has("deductions")).isTrue();
        assertThat(record.get("deductions").isNull()).isTrue();
        long id = record.get("id").asLong();
        for (String none : List.of("null", "{}", "{\"incomeTaxYen\":null,\"nontaxableOtherYen\":null}",
                "{\"somethingElse\":5}")) {
            ResultActions same = call(put(BASE + "/pay-records/" + id), me, base + ",\"deductions\":" + none + "}");
            assertThat(status(same)).as(none + ": " + body(same)).isEqualTo(200);
            assertThat(tree(same).at("/data/record/deductions").isNull()).isTrue();
        }
        // an object with a value: 503 before any check (even with a wrong value or a wrong gross)
        for (String body : List.of(base + ",\"deductions\":{\"incomeTaxYen\":2420}}",
                base + ",\"deductions\":{\"incomeTaxYen\":\"abc\"}}",
                "{\"workPlaceId\":" + lawson + ",\"month\":\"2026-10\",\"grossYen\":-1,"
                        + "\"deductions\":{\"otherYen\":5000000}}")) {
            expectNotMigrated(call(post(BASE + "/pay-records"), me, body), "POST " + body);
            expectNotMigrated(call(put(BASE + "/pay-records/" + id), me, body), "PUT " + body);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_pay_records WHERE user_id = ?", Integer.class, me))
                .isEqualTo(1);
        ResultActions list = call(get(BASE + "/pay-records?year=2026"), me, null);
        assertThat(status(list)).isEqualTo(200);
        assertThat(tree(list).at("/data/records/0/deductions").isNull()).isTrue();
        // delete works
        assertThat(status(deleteCall(BASE + "/pay-records/" + id, me))).isEqualTo(200);
    }

    @Test
    void deletingAPlaceSkipsTheCleanUp() throws Exception {
        long me = member();
        long a = place(me, "A V44");
        place(me, "B V44");
        ResultActions deleted = deleteCall(BASE + "/places/" + a, me);
        assertThat(status(deleted)).as(body(deleted)).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ?", Integer.class, me))
                .isEqualTo(1);
    }

    @Test
    void theColumnCheckIsKeptAMinuteThenAskedAgain() throws Exception {
        long me = member();
        assertThat(schema.ready()).isFalse();
        try {
            for (String statement : ADD) {
                jdbc.execute(statement);
            }
            // within the minute the earlier answer stands
            clock.advance(Duration.ofSeconds(59));
            assertThat(schema.ready()).isFalse();
            expectNotMigrated(call(get(BASE + "/tax-settings"), me, null), "GET /tax-settings within the minute");
            // after it the columns are seen, and kept
            clock.advance(Duration.ofSeconds(2));
            assertThat(schema.ready()).isTrue();
            ResultActions read = call(get(BASE + "/tax-settings"), me, null);
            assertThat(status(read)).as(body(read)).isEqualTo(200);
            assertThat(tree(read).at("/data/saved").asBoolean()).isFalse();
        } finally {
            dropV45(jdbc);
            schema.forget();
        }
        assertThat(schema.ready()).isFalse();
    }
}
