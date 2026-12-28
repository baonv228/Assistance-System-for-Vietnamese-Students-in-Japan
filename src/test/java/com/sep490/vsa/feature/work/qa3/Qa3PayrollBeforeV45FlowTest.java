package com.sep490.vsa.feature.work.qa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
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
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Contract §6.6 / §11.24 on a database migrated to V44 only (the shared database until V45 is applied there): its own
 * database {@code asvsj_work_qa3_v44_20261222} (§11.35), Flyway target 44. The payroll endpoints answer 503 WMSG-11,
 * pay records keep working with {@code deductions: null}, a pay-record write with a non-null deduction answers 503
 * (before validation), and deleting a place still works. The test first checks the three V45 columns are absent.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_work_qa3_v44_20261222?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.flyway.target=44",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Qa3PayrollBeforeV45FlowTest {

    private static final String BASE = "/api/me/work";
    private static final String CSRF = "test-csrf-token";
    private static final String NOT_MIGRATED =
            "Sổ làm thêm chưa sẵn sàng vì cơ sở dữ liệu của máy chủ chưa được cập nhật. Hãy thử lại sau.";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final List<Long> users = new ArrayList<>();

    @BeforeEach
    void theDatabaseHasNotRunV45() {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND ((TABLE_NAME = 'work_places' AND COLUMN_NAME = 'payroll_settings')
                    OR (TABLE_NAME = 'work_member_settings' AND COLUMN_NAME = 'tax_settings')
                    OR (TABLE_NAME = 'work_pay_records' AND COLUMN_NAME = 'deductions'))""", Integer.class))
                .as("the V45 columns must be absent on this database").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '45'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '44' AND success",
                Integer.class)).isEqualTo(1);
    }

    @AfterEach
    void deleteMembers() {
        for (long id : users) {
            for (String table : List.of("work_pay_records", "work_shifts", "work_member_settings", "work_places")) {
                jdbc.update("DELETE FROM " + table + " WHERE user_id = ?", id);
            }
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        users.clear();
    }

    private long member() {
        String email = "work-qa3-v44-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Work QA3 V44', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private static MockHttpSession session(long userId) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Work QA3", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return session;
    }

    private ResultActions getAs(long id, String url) throws Exception {
        return mvc.perform(get(url).session(session(id)));
    }

    private ResultActions postAs(long id, String url, String body) throws Exception {
        return mvc.perform(post(url).session(session(id)).cookie(new Cookie("XSRF-TOKEN", CSRF))
                .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions putAs(long id, String url, String body) throws Exception {
        return mvc.perform(put(url).session(session(id)).cookie(new Cookie("XSRF-TOKEN", CSRF))
                .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions deleteAs(long id, String url) throws Exception {
        return mvc.perform(delete(url).session(session(id)).cookie(new Cookie("XSRF-TOKEN", CSRF))
                .header("X-XSRF-TOKEN", CSRF));
    }

    private JsonNode tree(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static int status(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private JsonNode ok(ResultActions result, int expected) throws Exception {
        assertThat(status(result)).as(tree(result).toString()).isEqualTo(expected);
        return tree(result).path("data");
    }

    private void expectNotMigrated(ResultActions result, String what) throws Exception {
        assertThat(status(result)).as(what + ": " + tree(result)).isEqualTo(503);
        JsonNode answer = tree(result);
        assertThat(answer.path("success").asBoolean(true)).as(what).isFalse();
        assertThat(answer.path("message").asText()).as(what).isEqualTo(NOT_MIGRATED);
        assertThat(answer.at("/data/code").asText()).as(what).isEqualTo("WMSG-11");
    }

    private long place(long me, String name) throws Exception {
        return ok(postAs(me, BASE + "/places", "{\"name\":\"" + name + "\",\"category\":\"KONBINI\",\"colorIndex\":1}"),
                201).at("/place/id").asLong();
    }

    private static String record(long place, String month, String deductions) {
        return "{\"workPlaceId\":" + place + ",\"month\":\"" + month + "\",\"grossYen\":150000"
                + (deductions == null ? "" : ",\"deductions\":" + deductions) + "}";
    }

    @Test
    void thePayrollEndpointsSayTheDatabaseIsNotReady() throws Exception {
        long me = member();
        long a = place(me, "Lawson");
        expectNotMigrated(getAs(me, BASE + "/payroll?year=2026"), "GET /payroll");
        expectNotMigrated(getAs(me, BASE + "/payroll"), "GET /payroll (no year)");
        expectNotMigrated(getAs(me, BASE + "/places/" + a + "/payroll"), "GET /places/{id}/payroll");
        expectNotMigrated(putAs(me, BASE + "/places/" + a + "/payroll", "{\"withholdingColumn\":\"KOU\"}"),
                "PUT /places/{id}/payroll");
        expectNotMigrated(getAs(me, BASE + "/tax-settings"), "GET /tax-settings");
        expectNotMigrated(putAs(me, BASE + "/tax-settings", "{\"residency\":\"RESIDENT\"}"), "PUT /tax-settings");
        // the rest of the module keeps working
        ok(getAs(me, BASE + "/overview"), 200);
        ok(getAs(me, BASE + "/income?year=2026"), 200);
        ok(getAs(me, BASE + "/settings"), 200);
        ok(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}"), 200);
    }

    @Test
    void payRecordsWorkWithoutDeductions_11_24() throws Exception {
        long me = member();
        long a = place(me, "Lawson");
        JsonNode created = ok(postAs(me, BASE + "/pay-records", record(a, "2026-11", null)), 201).path("record");
        assertThat(created.path("deductions").isNull()).as(created.toString()).isTrue();
        long id = created.path("id").asLong();
        // null, {} and an all-null object are "no deductions"
        assertThat(ok(postAs(me, BASE + "/pay-records", record(a, "2026-10", "null")), 201)
                .at("/record/deductions").isNull()).isTrue();
        assertThat(ok(postAs(me, BASE + "/pay-records", record(a, "2026-09", "{}")), 201)
                .at("/record/deductions").isNull()).isTrue();
        assertThat(ok(postAs(me, BASE + "/pay-records", record(a, "2026-08",
                "{\"incomeTaxYen\":null,\"residentTaxYen\":null,\"healthInsuranceYen\":null,\"pensionYen\":null,"
                        + "\"employmentInsuranceYen\":null,\"otherYen\":null,\"nontaxableOtherYen\":null}")), 201)
                .at("/record/deductions").isNull()).isTrue();
        // a non-null field answers 503, before any validation (even an invalid one)
        expectNotMigrated(postAs(me, BASE + "/pay-records", record(a, "2026-07", "{\"incomeTaxYen\":2420}")),
                "POST with deductions");
        expectNotMigrated(postAs(me, BASE + "/pay-records", record(a, "2026-07", "{\"incomeTaxYen\":-1}")),
                "POST with an invalid deduction");
        expectNotMigrated(putAs(me, BASE + "/pay-records/" + id, record(a, "2026-11", "{\"residentTaxYen\":5700}")),
                "PUT with deductions");
        JsonNode updated = ok(putAs(me, BASE + "/pay-records/" + id, record(a, "2026-11", null)), 200);
        assertThat(updated.at("/record/deductions").isNull()).isTrue();
        assertThat(ok(putAs(me, BASE + "/pay-records/" + id, record(a, "2026-11", "null")), 200)
                .at("/record/deductions").isNull()).isTrue();
        JsonNode list = ok(getAs(me, BASE + "/pay-records?year=2026"), 200).path("records");
        assertThat(list).hasSize(4);
        list.forEach(r -> assertThat(r.path("deductions").isNull()).as(r.toString()).isTrue());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_pay_records WHERE user_id = ?", Integer.class, me))
                .isEqualTo(4);
    }

    @Test
    void deletingAPlaceStillWorks() throws Exception {
        long me = member();
        long a = place(me, "Lawson");
        place(me, "Kho");
        ok(deleteAs(me, BASE + "/places/" + a), 200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_places WHERE user_id = ?", Integer.class, me))
                .isEqualTo(1);
    }
}
