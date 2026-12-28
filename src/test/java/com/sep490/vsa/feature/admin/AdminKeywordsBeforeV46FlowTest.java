package com.sep490.vsa.feature.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.moderation.ContentFilter;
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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Admin's banned keywords on a database without {@code V46__suspicious_keywords_and_held_content.sql} (the shared
 * server database keeps Flyway off): its own database {@code asvsj_admin_v45_test}, migrated to V45 only. Every keyword
 * reads as BLOCK, adding, editing and deleting work as before, and asking for another level answers 503.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_admin_v45_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.flyway.target=45",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminKeywordsBeforeV46FlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final String PASSWORD = "matkhau123";
    private static final String NOT_READY =
            "Chưa đổi được mức xử lý vì cơ sở dữ liệu của máy chủ chưa được cập nhật.";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ContentFilter contentFilter;
    @Autowired
    private SystemSettings settings;

    private final String tag = UUID.randomUUID().toString().substring(0, 8);
    private long adminId;
    private MockHttpSession admin;

    @BeforeEach
    void anAdminOnADatabaseAtV45() throws Exception {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'banned_keywords' AND column_name = 'level'""",
                Integer.class)).as("V46 is not applied here").isZero();
        String email = "adminv45-" + tag + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, password_hash, email_verified_at, display_name, role, status, is_adult_confirmed)
                VALUES (?, ?, ?, 'Admin V45', 'ADMIN', 'ACTIVE', TRUE)""",
                email, new BCryptPasswordEncoder().encode(PASSWORD), Timestamp.from(Instant.now()));
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        admin = (MockHttpSession) mvc.perform(post("/api/auth/login").cookie(new Cookie("XSRF-TOKEN", CSRF))
                        .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM banned_keywords WHERE created_by = ?", adminId);
        jdbc.update("DELETE FROM activity_logs WHERE actor_id = ?", adminId);
        jdbc.update("DELETE FROM users WHERE id = ?", adminId);
        contentFilter.keywordsChanged();
    }

    @Test
    void everyKeywordBlocksAndTheListStillWorks() throws Exception {
        String all = mvc.perform(get("/api/admin/keywords").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Map<String, Object>> items = JsonPath.read(all, "$.data");
        assertThat(items).extracting(i -> i.get("keyword")).contains("vay nóng", "cờ bạc", "fb88");
        assertThat(items).allSatisfy(i -> assertThat(i).containsEntry("level", "BLOCK").containsKeys("blocked30", "held30"));
    }

    @Test
    void addingEditingAndDeletingWorkAsBefore() throws Exception {
        String word = "từ mới " + tag;
        Number id = JsonPath.read(send(post("/api/admin/keywords"), Map.of("keyword", word, "level", "BLOCK"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.level").value("BLOCK"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id");
        Map<String, Object> log = jdbc.queryForMap("SELECT new_value, description FROM activity_logs"
                + " WHERE actor_id = ? AND action = 'KEYWORD_ADD'", adminId);
        assertThat(json.readTree((String) log.get("new_value"))).isEqualTo(json.createObjectNode().put("keyword", word));
        assertThat(log.get("description")).isEqualTo("Thêm từ khóa cấm mới: \"" + word + "\"");
        assertThat(contentFilter.bannedKeyword("Có " + word + " ở đây")).contains(word);

        send(put("/api/admin/keywords/" + id), Map.of("keyword", word, "level", "BLOCK")).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(AdminUserController.NO_CHANGE));
        send(put("/api/admin/keywords/" + id), Map.of("keyword", word + " sửa")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value(word + " sửa"))
                .andExpect(jsonPath("$.data.level").value("BLOCK"));
        send(delete("/api/admin/keywords/" + id), Map.of()).andExpect(status().isOk());
    }

    @Test
    void anotherLevelAnswers503AndWritesNothing() throws Exception {
        send(post("/api/admin/keywords"), Map.of("keyword", "chờ duyệt " + tag, "level", "REVIEW"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value(NOT_READY));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM banned_keywords WHERE created_by = ?", Long.class, adminId))
                .isZero();
        long seeded = jdbc.queryForObject("SELECT id FROM banned_keywords WHERE keyword = 'vay nóng'", Long.class);
        send(put("/api/admin/keywords/" + seeded), Map.of("keyword", "vay nóng", "level", "REVIEW"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value(NOT_READY));
        send(put("/api/admin/keywords/" + seeded), Map.of("keyword", "vay thật nóng " + tag, "level", "REVIEW"))
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT keyword FROM banned_keywords WHERE id = ?", String.class, seeded))
                .isEqualTo("vay nóng");
        // An unknown level is a wrong request whatever the database holds
        send(post("/api/admin/keywords"), Map.of("keyword", "mức lạ " + tag, "level", "NONE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Mức xử lý không hợp lệ."));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action LIKE 'KEYWORD%'",
                Long.class, adminId)).isZero();
    }

    @Test
    void theSwitchOfTheAiIsNotListedAndReadsAsOn() throws Exception {
        String all = mvc.perform(get("/api/admin/settings").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(all, "$.data[*].settingKey")).contains("mute_days")
                .doesNotContain(SystemSettings.KEYWORD_AI_DECIDE);
        assertThat(settings.getInt(SystemSettings.KEYWORD_AI_DECIDE, 1)).isEqualTo(1);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Map<String, String> body) throws Exception {
        return mvc.perform(request.session(admin).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }
}
