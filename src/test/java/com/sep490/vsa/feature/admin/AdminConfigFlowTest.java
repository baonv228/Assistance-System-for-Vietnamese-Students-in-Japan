package com.sep490.vsa.feature.admin;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.auth.EmailCodeCleanup;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.KeywordHits;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * System settings, banned keywords, the activity log and the daily clean-up, against the isolated MySQL database
 * {@code asvsj_admin_config_test}, with sessions from the real login API.
 * <ul>
 *   <li>A5/A7: only the settings the system reads can be changed, each to a whole number in its range; the others
 *       answer 400 and show as "Chưa áp dụng".</li>
 *   <li>A6/A10: a keyword needs 3 letters or digits (2 in Japanese or Chinese) and may not repeat another with the
 *       same accents once spaces and signs are removed. It has a level, BLOCK or REVIEW, and shows how often it
 *       refused or held a text in 30 days; one the filter would never find is refused.</li>
 *   <li>A9: values with quotes, backslashes and script tags are logged as JSON and read back as they were.</li>
 *   <li>A14: the daily job removes old log rows (at least 30 days kept) and finished sign-up codes only.</li>
 * </ul>
 * Every setting row is put back as it was after each test; the users, keywords, log rows and codes of a test are
 * removed.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_admin_config_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AdminConfigFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final String PASSWORD = "matkhau123";
    private static final String HASH = new BCryptPasswordEncoder().encode(PASSWORD);

    /** The settings the system reads and their allowed values (the agreed table). */
    private static final Map<String, int[]> APPLIED = new LinkedHashMap<>();

    /** Settings consumed by the application but owned by a different role or surface. */
    private static final Map<String, int[]> READ_ONLY = Map.of(
            "reset_token_minutes", new int[] {5, 1440},
            "pin_auto_approve", new int[] {0, 1},
            "pin_auto_min_points", new int[] {0, 100000},
            "pin_auto_per_day", new int[] {1, 50});

    static {
        APPLIED.put("report_hide_threshold", new int[]{1, 100});
        APPLIED.put("closed_report_threshold", new int[]{1, 100});
        APPLIED.put("proof_keep_days", new int[]{1, 60});
        APPLIED.put("new_account_days", new int[]{0, 365});
        APPLIED.put("posts_per_day", new int[]{1, 50});
        APPLIED.put("pins_per_day", new int[]{1, 50});
        APPLIED.put("videos_per_day", new int[]{0, 10});
        APPLIED.put("max_moderators", new int[]{1, 3});
        APPLIED.put("featured_top_n", new int[]{1, 3});
        APPLIED.put("featured_min_score", new int[]{0, 1000});
        APPLIED.put("lock_attempts", new int[]{3, 20});
        APPLIED.put("lock_minutes", new int[]{1, 1440});
        APPLIED.put("password_min_length", new int[]{8, 72});
        APPLIED.put("email_code_minutes", new int[]{1, 60});
        APPLIED.put("email_code_attempts", new int[]{3, 20});
        APPLIED.put("email_code_resend_seconds", new int[]{0, 600});
        APPLIED.put("register_ticket_minutes", new int[]{5, 1440});
        APPLIED.put("log_keep_days", new int[]{30, 3650});
        APPLIED.put("false_report_max", new int[]{1, 100});
        APPLIED.put("mute_days", new int[]{1, 365});
        APPLIED.put("removed_keep_days", new int[]{1, 365});
    }

    private static final Set<String> NOT_APPLIED = Set.of("verify_token_hours", "duplicate_warn_radius_m",
            "merge_suggest_radius_m");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ActivityLogService logService;
    @Autowired
    private ActivityLogRepository logRepository;
    @Autowired
    private SystemSettings systemSettings;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private EmailCodeCleanup codeCleanup;
    @Autowired
    private ContentFilter contentFilter;
    @Autowired
    private KeywordHits keywordHits;

    private final String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    private final List<Long> users = new ArrayList<>();
    private List<Map<String, Object>> settingsBefore;

    @BeforeEach
    void rememberSettings() {
        settingsBefore = jdbc.queryForList("SELECT setting_key, setting_value, updated_by, updated_at FROM system_settings");
    }

    @AfterEach
    void cleanUp() {
        for (Map<String, Object> row : settingsBefore) {
            jdbc.update("UPDATE system_settings SET setting_value = ?, updated_by = ?, updated_at = ? WHERE setting_key = ?",
                    row.get("setting_value"), row.get("updated_by"), row.get("updated_at"), row.get("setting_key"));
        }
        for (long id : users) {
            jdbc.update("DELETE FROM banned_keywords WHERE created_by = ?", id);
            jdbc.update("DELETE FROM activity_logs WHERE actor_id = ? OR (target_type = 'USER' AND target_id = ?)", id, id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM activity_logs WHERE description LIKE ?", "%" + tag + "%");
        jdbc.update("DELETE FROM user_tokens WHERE email LIKE ?", "%" + tag + "%");
        contentFilter.keywordsChanged();
    }

    // ---------------------------------------------------------------- A5/A7: settings

    @Test
    void theSettingsPageMarksWhichSettingsAreApplied() throws Exception {
        MockHttpSession admin = signIn(user("ADMIN", "ACTIVE"));
        String body = mvc.perform(get("/api/admin/settings").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Map<String, Object>> items = JsonPath.read(body, "$.data");
        Map<String, Map<String, Object>> byKey = items.stream()
                .collect(Collectors.toMap(i -> (String) i.get("settingKey"), i -> i));
        assertThat(byKey.keySet()).containsAll(APPLIED.keySet()).containsAll(NOT_APPLIED);

        APPLIED.forEach((key, range) -> {
            assertThat(byKey.get(key).get("wired")).as(key).isEqualTo(true);
            assertThat(byKey.get(key).get("min")).as(key).isEqualTo(range[0]);
            assertThat(byKey.get(key).get("max")).as(key).isEqualTo(range[1]);
            assertThat(byKey.get(key).get("group")).as(key).isNotEqualTo("Khác");
        });
        for (String key : NOT_APPLIED) {
            assertThat(byKey.get(key).get("wired")).as(key).isEqualTo(false);
            assertThat(byKey.get(key).get("editable")).as(key).isEqualTo(false);
            assertThat(byKey.get(key).get("min")).as(key).isNull();
            assertThat(byKey.get(key).get("max")).as(key).isNull();
        }
        READ_ONLY.forEach((key, range) -> {
            assertThat(byKey.get(key).get("wired")).as(key).isEqualTo(true);
            assertThat(byKey.get(key).get("editable")).as(key).isEqualTo(false);
            assertThat(byKey.get(key).get("min")).as(key).isEqualTo(range[0]);
            assertThat(byKey.get(key).get("max")).as(key).isEqualTo(range[1]);
        });
        // The four sign-up settings have their own labels now, not the raw key under "Khác"
        assertThat(byKey.get("email_code_minutes").get("label")).isEqualTo("Thời hạn mã xác thực email (phút)");
        assertThat(byKey.get("register_ticket_minutes").get("label")).isEqualTo("Thời hạn hoàn tất đăng ký (phút)");
    }

    /** The keyword filter uses no AI (app.moderation.judge.enabled=false): its old switch is neither shown nor changed. */
    @Test
    void theOldSwitchOfTheAiIsNeitherShownNorChanged() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        String before = value("keyword_ai_decide");
        assertThat(before).as("the row of V46").isNotNull();
        String body = mvc.perform(get("/api/admin/settings").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("mute_days").doesNotContain("keyword_ai_decide");
        long logs = logsBy(adminId);
        refused(admin, "keyword_ai_decide", "1".equals(before) ? "0" : "1", "Cài đặt này chưa được áp dụng trong hệ thống.");
        assertThat(value("keyword_ai_decide")).isEqualTo(before);
        assertThat(logsBy(adminId)).isEqualTo(logs);
    }

    @Test
    void everyAppliedSettingTakesOnlyAWholeNumberInItsRange() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        for (Map.Entry<String, int[]> entry : APPLIED.entrySet()) {
            String key = entry.getKey();
            int min = entry.getValue()[0];
            int max = entry.getValue()[1];
            String range = "phải là số nguyên từ " + min + " đến " + max + ".";

            long logsBeforeMinimum = logsBy(adminId);
            String valueBeforeMinimum = value(key);
            refused(admin, key, Integer.toString(min - 1), range);
            setting(admin, key, Integer.toString(min)).andExpect(status().isOk());
            assertThat(value(key)).as(key).isEqualTo(Integer.toString(min));
            boolean minimumChanged = !Integer.toString(min).equals(valueBeforeMinimum);
            assertThat(logsBy(adminId)).as(key + " minimum audit")
                    .isEqualTo(logsBeforeMinimum + (minimumChanged ? 1 : 0));
            if (minimumChanged) {
                assertThat(jdbc.queryForObject("SELECT updated_by FROM system_settings WHERE setting_key = ?",
                        Long.class, key)).as(key + " minimum updater").isEqualTo(adminId);
                Map<String, Object> minimumAudit = logRow(adminId, "SETTING_UPDATE");
                assertThat(jsonOf(minimumAudit.get("new_value"))).containsExactly(Map.entry(key, Integer.toString(min)));
            }
            long logsBeforeMax = logsBy(adminId);
            setting(admin, key, Integer.toString(max)).andExpect(status().isOk());
            assertThat(value(key)).as(key).isEqualTo(Integer.toString(max));
            assertThat(jdbc.queryForObject("SELECT updated_by FROM system_settings WHERE setting_key = ?",
                    Long.class, key)).as(key + " updater").isEqualTo(adminId);
            assertThat(logsBy(adminId)).as(key + " audit row").isEqualTo(logsBeforeMax + 1);
            Map<String, Object> audit = logRow(adminId, "SETTING_UPDATE");
            assertThat(jsonOf(audit.get("old_value"))).containsExactly(Map.entry(key, Integer.toString(min)));
            assertThat(jsonOf(audit.get("new_value"))).containsExactly(Map.entry(key, Integer.toString(max)));
            refused(admin, key, Integer.toString(max + 1), range);
            refused(admin, key, "abc", range);
            refused(admin, key, "+5", range);
            refused(admin, key, "５", range);          // fullwidth digit
            refused(admin, key, "9".repeat(256), range);
            refused(admin, key, "1.5", range);
            assertThat(value(key)).as(key + " after refused values").isEqualTo(Integer.toString(max));
            assertThat(logsBy(adminId)).as(key + " refusals must not audit").isEqualTo(logsBeforeMax + 1);
        }
        // Spaces around the number are dropped and leading zeros too
        setting(admin, "posts_per_day", "  007 ").andExpect(status().isOk());
        assertThat(value("posts_per_day")).isEqualTo("7");
        setting(admin, "posts_per_day", " ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Giá trị cấu hình không được để trống."));
        setting(admin, "posts_per_day", "a".repeat(300)).andExpect(status().isBadRequest());
    }

    @Test
    void settingsNotInUseCannotBeChanged() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        for (String key : NOT_APPLIED) {
            String before = value(key);
            long logsBefore = logsBy(adminId);
            setting(admin, key, "5").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(AdminConfigService.NOT_APPLIED));
            assertThat(value(key)).as(key).isEqualTo(before);
            assertThat(logsBy(adminId)).as(key + " refused audit").isEqualTo(logsBefore);
        }
        setting(admin, "no_such_setting", "5").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Không tìm thấy cấu hình với mã: no_such_setting"));
        assertThat(logsBy(adminId)).isZero();
    }

    @Test
    void activeSettingsOwnedElsewhereAreVisibleButCannotBeChangedByAdmin() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        String body = mvc.perform(get("/api/admin/settings").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Map<String, Object>> byKey = JsonPath.<List<Map<String, Object>>>read(body, "$.data").stream()
                .collect(Collectors.toMap(item -> (String) item.get("settingKey"), item -> item));

        for (String key : READ_ONLY.keySet()) {
            Map<String, Object> before = jdbc.queryForMap(
                    "SELECT setting_value, updated_by, updated_at FROM system_settings WHERE setting_key = ?", key);
            long logsBefore = logsBy(adminId);
            assertThat(byKey.get(key).get("wired")).as(key).isEqualTo(true);
            assertThat(byKey.get(key).get("editable")).as(key).isEqualTo(false);
            assertThat(byKey.get(key).get("settingValue")).as(key).isEqualTo(before.get("setting_value"));

            setting(admin, key, "5").andExpect(status().isBadRequest());

            assertThat(jdbc.queryForMap(
                    "SELECT setting_value, updated_by, updated_at FROM system_settings WHERE setting_key = ?", key))
                    .as(key + " read-only row").isEqualTo(before);
            assertThat(logsBy(adminId)).as(key + " read-only audit").isEqualTo(logsBefore);
        }
    }

    @Test
    void aSettingChangeIsLoggedOnceAndTheSameValueIsNotLogged() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        jdbc.update("UPDATE system_settings SET setting_value = '5' WHERE setting_key = 'report_hide_threshold'");
        setting(admin, "report_hide_threshold", "05").andExpect(status().isOk());
        assertThat(logsBy(adminId)).isZero();

        setting(admin, "report_hide_threshold", "12").andExpect(status().isOk());
        assertThat(value("report_hide_threshold")).isEqualTo("12");
        assertThat(jdbc.queryForObject("SELECT updated_by FROM system_settings WHERE setting_key = 'report_hide_threshold'",
                Long.class)).isEqualTo(adminId);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT old_value, new_value, description FROM activity_logs WHERE actor_id = ? AND action = 'SETTING_UPDATE'",
                adminId);
        assertThat(jsonOf(row.get("old_value"))).containsExactly(Map.entry("report_hide_threshold", "5"));
        assertThat(jsonOf(row.get("new_value"))).containsExactly(Map.entry("report_hide_threshold", "12"));
        assertThat(row.get("description")).isEqualTo("Cập nhật cấu hình [Ngưỡng ẩn nội dung] từ \"5\" thành \"12\"");

        // A value with quotes, a backslash and a script tag is refused before anything is written (it was a 500)
        setting(admin, "report_hide_threshold", "5\"\\</script>").andExpect(status().isBadRequest());
        assertThat(value("report_hide_threshold")).isEqualTo("12");
        assertThat(logsBy(adminId)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- A6/A10: banned keywords

    @Test
    void aKeywordNeedsEnoughLettersAndMayNotRepeatAnotherWithTheSameAccents() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);

        addKeyword(admin, "   ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa không được để trống."));
        for (String noLetters : new String[] {"!!!", "​", "- . -", "​​​"}) {
            addKeyword(admin, noLetters).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Từ khóa phải có chữ hoặc số."));
        }
        for (String tooShort : new String[] {"a", "ab", "A B", "đ.ó", "a​b"}) {
            addKeyword(admin, tooShort).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Từ khóa phải có ít nhất 3 chữ cái hoặc chữ số."));
        }
        // Japanese and Chinese: two characters already make a word (詐欺 "scam"), one does not
        for (String oneCharacter : new String[] {"金", "サ", " 詐 ."}) {
            addKeyword(admin, oneCharacter).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Từ khóa tiếng Nhật hoặc tiếng Trung phải có ít nhất 2 chữ."));
        }
        addKeyword(admin, "詐欺").andExpect(status().isOk()).andExpect(jsonPath("$.data.keyword").value("詐欺"));
        addKeyword(admin, "abc").andExpect(status().isOk());
        addKeyword(admin, "x".repeat(101)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa không được vượt quá 100 ký tự."));

        // The seeded "vay nóng": the same letters with the same accents, spaces and signs aside, are the same keyword
        for (String same : new String[] {"vay nóng", "VAY-NÓNG", "Vay  Nóng!", " vay.nóng "}) {
            addKeyword(admin, same).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “vay nóng” đã có."));
        }
        // Different Vietnamese marks remain different keywords even though content matching ignores accents.
        addKeyword(admin, "vậy nóng").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value("vậy nóng"));
        addKeyword(admin, "vay nong").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value("vay nong"));
        // Both fit a text without accents: the refusing one (new, BLOCK) comes before "vay nóng" (REVIEW since V46)
        assertThat(contentFilter.bannedKeyword("VAY NONG")).contains("vậy nóng");
        addKeyword(admin, "vậy-nóng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “vậy nóng” đã có."));
        for (String sameNoAccent : new String[] {"vay-nong", "vaynong", "v a y n o n g"}) {
            addKeyword(admin, sameNoAccent).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “vay nong” đã có."));
        }
        addKeyword(admin, "Vậy  Nóng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “vậy nóng” đã có."));

        String first = "kiếm tiền " + tag;
        long id = keywordId(addKeyword(admin, "  Kiếm Tiền " + tag.toUpperCase() + "  ").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value(first)));
        String allKeywords = mvc.perform(get("/api/admin/keywords").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Map<String, Object>> listed = JsonPath.read(allKeywords, "$.data");
        Map<String, Object> listedFirst = listed.stream().filter(item -> first.equals(item.get("keyword")))
                .findFirst().orElseThrow();
        assertThat(listedFirst.get("creatorName")).isEqualTo(jdbc.queryForObject(
                "SELECT display_name FROM users WHERE id = ?", String.class, adminId));
        assertThat(allKeywords).doesNotContain("passwordHash", "password_hash");
        String filteredKeywords = mvc.perform(get("/api/admin/keywords").param("search", tag).session(admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<Map<String, Object>>>read(filteredKeywords, "$.data"))
                .extracting(item -> item.get("keyword")).contains(first);
        mvc.perform(get("/api/admin/keywords").param("search", "no-match-" + tag).session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        String firstSentence = "Từ khóa kiểm tra " + first + " ở đây.";
        assertThat(contentFilter.bannedKeyword(firstSentence)).contains(first);
        addKeyword(admin, "Kiếm-Tiền-" + tag.toUpperCase()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “" + first + "” đã có."));
        // Fullwidth letters: the database treats them as the same word too
        String ascii = "zq" + tag;
        addKeyword(admin, ascii).andExpect(status().isOk());
        StringBuilder fullwidth = new StringBuilder();
        ascii.chars().forEach(c -> fullwidth.appendCodePoint(c >= 'a' && c <= 'z' ? c - 'a' + 'ａ'
                : c >= '0' && c <= '9' ? c - '0' + '０' : c));
        addKeyword(admin, fullwidth.toString()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Từ khóa này trùng với “" + ascii + "” đã có."));
        assertThat(jdbc.queryForList("SELECT keyword FROM banned_keywords WHERE created_by = ?", String.class, adminId))
                .containsExactlyInAnyOrder("詐欺", "abc", "vậy nóng", "vay nong", first, ascii);

        // Deleted, the same words can be added again in another spelling
        mvc.perform(withCsrf(delete("/api/admin/keywords/" + id), admin)).andExpect(status().isOk());
        assertThat(contentFilter.bannedKeyword(firstSentence)).isEmpty();
        mvc.perform(withCsrf(delete("/api/admin/keywords/999999999"), admin)).andExpect(status().isNotFound());
        String second = "kiếm-tiền " + tag;
        long recreatedId = keywordId(addKeyword(admin, second).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value(second)));
        assertThat(contentFilter.bannedKeyword("Hôm nay kiếm tiền " + tag + " dễ lắm")).contains(second);
        mvc.perform(withCsrf(delete("/api/admin/keywords/" + recreatedId), admin)).andExpect(status().isOk());
        assertThat(contentFilter.bannedKeyword("Hôm nay kiếm tiền " + tag + " dễ lắm")).isEmpty();
        assertThat(contentFilter.bannedKeyword(firstSentence)).isEmpty();
        assertThat(contentFilter.bannedKeyword("これは詐欺です")).contains("詐欺");
    }

    // ---------------------------------------------------------------- levels of the banned keywords

    @Test
    void aKeywordHasALevelThatCanBeChangedAlone() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        String word = "tham sát " + tag;

        long id = keywordId(addKeyword(admin, word, "REVIEW").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.level").value("REVIEW"))
                .andExpect(jsonPath("$.data.blocked30").value(0))
                .andExpect(jsonPath("$.data.held30").value(0)));
        assertThat(level(id)).isEqualTo("REVIEW");
        Map<String, Object> added = logRow(adminId, "KEYWORD_ADD");
        assertThat(jsonOf(added.get("new_value"))).containsOnly(Map.entry("keyword", word), Map.entry("level", "REVIEW"));
        assertThat((String) added.get("description")).isEqualTo("Thêm từ khóa cấm mới: \"" + word + "\", mức Chờ duyệt");

        // Nothing changed: the same text, with the same level or none given
        for (String same : new String[] {"REVIEW", null}) {
            updateKeyword(admin, id, word.toUpperCase(), same).andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value(AdminUserController.NO_CHANGE))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
        assertThat(count("KEYWORD_UPDATE", adminId)).isZero();

        // The level alone
        updateKeyword(admin, id, word, "BLOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.keyword").value(word))
                .andExpect(jsonPath("$.data.level").value("BLOCK"));
        assertThat(level(id)).isEqualTo("BLOCK");
        Map<String, Object> changed = logRow(adminId, "KEYWORD_UPDATE");
        assertThat(jsonOf(changed.get("old_value"))).containsOnly(Map.entry("keyword", word), Map.entry("level", "REVIEW"));
        assertThat(jsonOf(changed.get("new_value"))).containsOnly(Map.entry("keyword", word), Map.entry("level", "BLOCK"));
        assertThat((String) changed.get("description"))
                .isEqualTo("Đổi mức xử lý của từ khóa cấm \"" + word + "\" từ Chờ duyệt thành Chặn");

        // The text alone keeps the level; both together are one row
        String second = "thảm sát " + tag;
        updateKeyword(admin, id, second, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value(second)).andExpect(jsonPath("$.data.level").value("BLOCK"));
        assertThat((String) logRow(adminId, "KEYWORD_UPDATE").get("description"))
                .isEqualTo("Sửa từ khóa cấm từ \"" + word + "\" thành \"" + second + "\"");
        updateKeyword(admin, id, word, "REVIEW").andExpect(status().isOk());
        assertThat((String) logRow(adminId, "KEYWORD_UPDATE").get("description")).isEqualTo("Sửa từ khóa cấm từ \""
                + second + "\" thành \"" + word + "\", đổi mức xử lý từ Chặn thành Chờ duyệt");
        assertThat(count("KEYWORD_UPDATE", adminId)).isEqualTo(3);
        assertThat(jdbc.queryForMap("SELECT keyword, level FROM banned_keywords WHERE id = ?", id))
                .containsOnly(Map.entry("keyword", word), Map.entry("level", "REVIEW"));
    }

    @Test
    void anUnknownLevelIsRefusedAndNoneMeansBlock() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        String word = "mức lạ " + tag;
        for (String unknown : new String[] {"", "review", "DELETE", " BLOCK"}) {
            addKeyword(admin, word, unknown).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Mức xử lý không hợp lệ."));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM banned_keywords WHERE created_by = ?", Long.class, adminId))
                .isZero();
        long id = keywordId(addKeyword(admin, word).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.level").value("BLOCK")));
        updateKeyword(admin, id, word, "ALLOW").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Mức xử lý không hợp lệ."));
        assertThat(level(id)).isEqualTo("BLOCK");
        assertThat(count("KEYWORD_UPDATE", adminId)).isZero();
    }

    /** A word from before today's checks (too short, an everyday phrase) can still change its level. */
    @Test
    void aKeywordFromBeforeTheChecksCanChangeItsLevelButNotBeWrittenAnew() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        jdbc.update("INSERT INTO banned_keywords (keyword, created_by) VALUES ('Có Bác Nào', ?)", adminId);
        long id = jdbc.queryForObject("SELECT id FROM banned_keywords WHERE created_by = ?", Long.class, adminId);
        updateKeyword(admin, id, "Có Bác Nào", "REVIEW").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.level").value("REVIEW"))
                .andExpect(jsonPath("$.data.keyword").value("Có Bác Nào"));
        updateKeyword(admin, id, "nhà thờ", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("sẽ không bao giờ có tác dụng")));
    }

    @Test
    void aKeywordTheFilterWouldNeverFindIsRefused() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        for (String everyday : new String[] {"nhà thờ", "Nhà-Thờ", "bạn gái gọi"}) {
            addKeyword(admin, everyday).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(containsString("sẽ không bao giờ có tác dụng")));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM banned_keywords WHERE created_by = ?", Long.class, adminId))
                .isZero();
        assertThat(count("KEYWORD_ADD", adminId)).isZero();
    }

    @Test
    void theListShowsLevelsAndHowOftenEachKeywordWorked() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);
        long id = keywordId(addKeyword(admin, "đếm lượt " + tag, "REVIEW").andExpect(status().isOk()));
        try {
            keywordHits.blocked(id);
            keywordHits.held(id);
            keywordHits.flush();
            keywordHits.held(id);                              // not written yet
            mvc.perform(get("/api/admin/keywords").param("search", tag).session(admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].id").value(id))
                    .andExpect(jsonPath("$.data[0].level").value("REVIEW"))
                    .andExpect(jsonPath("$.data[0].blocked30").value(1))
                    .andExpect(jsonPath("$.data[0].held30").value(2));
            updateKeyword(admin, id, "đếm lượt " + tag, "BLOCK").andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.held30").value(2));
        } finally {
            keywordHits.flush();
            jdbc.update("DELETE FROM usage_counters WHERE counter IN (?, ?)", "KW_BLOCK_" + id, "KW_HOLD_" + id);
        }
        // The seeded words as V46 sets them
        String all = mvc.perform(get("/api/admin/keywords").session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> levels = JsonPath.<List<Map<String, Object>>>read(all, "$.data").stream()
                .collect(Collectors.toMap(i -> (String) i.get("keyword"), i -> i.get("level")));
        assertThat(levels).containsEntry("vay nóng", "REVIEW").containsEntry("cờ bạc", "REVIEW")
                .containsEntry("fb88", "BLOCK");
    }

    // ---------------------------------------------------------------- A9: the activity log

    @Test
    void logValuesWithQuotesBackslashesAndScriptTagsAreStoredExactly() throws Exception {
        long adminId = user("ADMIN", "ACTIVE");
        MockHttpSession admin = signIn(adminId);

        String keyword = "say \"hi\" \\ </script> " + tag;
        long keywordId = keywordId(addKeyword(admin, keyword).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyword").value(keyword)));
        Map<String, Object> added = logRow(adminId, "KEYWORD_ADD");
        assertThat(added.get("old_value")).isNull();
        assertThat(jsonOf(added.get("new_value"))).containsOnly(Map.entry("keyword", keyword),
                Map.entry("level", "BLOCK"));
        mvc.perform(withCsrf(delete("/api/admin/keywords/" + keywordId), admin)).andExpect(status().isOk());
        Map<String, Object> deleted = logRow(adminId, "KEYWORD_DELETE");
        assertThat(jsonOf(deleted.get("old_value"))).containsExactly(Map.entry("keyword", keyword));
        assertThat(deleted.get("new_value")).isNull();

        // A long reason with quotes: the lock goes through, the reason is kept to 500 characters
        long target = user("USER", "ACTIVE");
        String start = "Lý do \"trích dẫn\" \\ </script> {\"injected\":1} " + tag + " ";
        String reason = start + "x".repeat(2000);
        mvc.perform(withCsrf(put("/api/admin/users/" + target + "/status"), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("status", "LOCKED", "reason", reason))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, target)).isEqualTo("LOCKED");
        String kept = reason.substring(0, AdminUserService.REASON_MAX);
        Map<String, Object> locked = logRow(adminId, "USER_STATUS_CHANGE");
        assertThat(jsonOf(locked.get("old_value"))).containsExactly(Map.entry("status", "ACTIVE"));
        // (MySQL's JSON type keeps the keys in its own order)
        assertThat(jsonOf(locked.get("new_value"))).containsOnly(Map.entry("status", "LOCKED"), Map.entry("reason", kept));
        assertThat((String) locked.get("description")).endsWith(". Lý do: " + kept).contains("thành “Đã khóa”.");

        mvc.perform(withCsrf(put("/api/admin/users/" + target + "/status"), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("status", "LOCKED", "reason", "ignored no-op"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value(AdminUserController.NO_CHANGE));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = 'USER_STATUS_CHANGE' "
                + "AND target_type = 'USER' AND target_id = ?", Integer.class, adminId, target)).isEqualTo(1);

        // Read back through the log API as the page does
        String page = mvc.perform(get("/api/admin/logs").param("action", "USER_STATUS_CHANGE").param("size", "100")
                        .session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Map<String, Object>> items = JsonPath.read(page, "$.data.items");
        Map<String, Object> item = items.stream().filter(i -> Long.valueOf(target).equals(((Number) i.get("targetId")).longValue()))
                .findFirst().orElseThrow();
        assertThat(jsonOf(item.get("newValue")).get("reason")).isEqualTo(kept);
        assertThat((String) item.get("description")).contains(start);

        // A cut never splits an emoji in two
        assertThat(ActivityLogService.cut("a".repeat(499) + "😀", 500)).isEqualTo("a".repeat(499));
        assertThat(ActivityLogService.cut("a".repeat(498) + "😀", 500)).isEqualTo("a".repeat(498) + "😀");
    }

    // ---------------------------------------------------------------- A14: daily clean-up

    @Test
    void theDailyJobRemovesOldLogsAndFinishedCodesOnly() {
        Instant now = Instant.now();
        jdbc.update("UPDATE system_settings SET setting_value = '30' WHERE setting_key = 'log_keep_days'");
        long old = insertLog("old " + tag, now.minus(Duration.ofDays(31)));
        long recent = insertLog("recent " + tag, now.minus(Duration.ofDays(29)));
        logService.purgeOldLogs();
        assertThat(logExists(old)).isFalse();
        assertThat(logExists(recent)).isTrue();

        // Below 30 days (set outside the page) counts as 30; a longer setting keeps more
        jdbc.update("UPDATE system_settings SET setting_value = '5' WHERE setting_key = 'log_keep_days'");
        logService.purgeOldLogs();
        assertThat(logExists(recent)).isTrue();
        long older = insertLog("older " + tag, now.minus(Duration.ofDays(60)));
        jdbc.update("UPDATE system_settings SET setting_value = '90' WHERE setting_key = 'log_keep_days'");
        logService.purgeOldLogs();
        assertThat(logExists(older)).isTrue();
        jdbc.update("UPDATE system_settings SET setting_value = '45' WHERE setting_key = 'log_keep_days'");
        logService.purgeOldLogs();
        assertThat(logExists(older)).isFalse();
        assertThat(logExists(recent)).isTrue();

        Instant eightDays = now.minus(Duration.ofDays(8));
        Instant later = now.plus(Duration.ofMinutes(20));
        long used = code("used", eightDays, eightDays.plus(Duration.ofMinutes(10)), null, eightDays.plusSeconds(60));
        long expired = code("expired", eightDays, eightDays.plus(Duration.ofMinutes(10)), null, null);
        long ticketOver = code("ticketover", eightDays, eightDays.plus(Duration.ofMinutes(10)),
                eightDays.plus(Duration.ofMinutes(40)), null);
        long ticketOpen = code("ticketopen", eightDays, eightDays.plus(Duration.ofMinutes(10)), later, null);
        long codeOpen = code("codeopen", eightDays, later, null, null);
        long youngUsed = code("young", now.minus(Duration.ofDays(6)), now.minus(Duration.ofDays(6)), null,
                now.minus(Duration.ofDays(6)));
        // Block K3: the reset links of accounts share user_tokens (rows without an email); the clean-up of sign-up
        // codes never deletes them, used or expired
        long owner = user("USER", "ACTIVE");
        String link = """
                INSERT INTO user_tokens (user_id, purpose, token_hash, expires_at, used_at, created_at)
                VALUES (?, 'RESET_PASSWORD', ?, ?, ?, ?)""";
        jdbc.update(link, owner, "1".repeat(64), Timestamp.from(eightDays.plus(Duration.ofMinutes(30))),
                Timestamp.from(eightDays.plusSeconds(60)), Timestamp.from(eightDays));
        jdbc.update(link, owner, "2".repeat(64), Timestamp.from(eightDays.plus(Duration.ofMinutes(30))), null,
                Timestamp.from(eightDays));
        codeCleanup.purgeOldCodes();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_tokens WHERE user_id = ?", Long.class, owner))
                .as("reset links").isEqualTo(2);
        assertThat(codeExists(used)).as("used").isFalse();
        assertThat(codeExists(expired)).as("expired").isFalse();
        assertThat(codeExists(ticketOver)).as("ticket expired").isFalse();
        assertThat(codeExists(ticketOpen)).as("ticket still valid").isTrue();
        assertThat(codeExists(codeOpen)).as("code still valid").isTrue();
        assertThat(codeExists(youngUsed)).as("younger than 7 days").isTrue();
    }

    @Test
    void logRetentionUsesTheExactCutoffAndProcessesMultipleDeleteBatches() {
        jdbc.update("UPDATE system_settings SET setting_value = '30' WHERE setting_key = 'log_keep_days'");
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant cutoff = now.minus(Duration.ofDays(30));
        Instant expired = cutoff.minusSeconds(10);
        Instant retained = cutoff.plusSeconds(10);
        String prefix = "BATCH_RETENTION_" + tag + "_";
        List<Object[]> oldRows = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            oldRows.add(new Object[] {prefix + i, Timestamp.from(expired)});
        }
        jdbc.batchUpdate("INSERT INTO activity_logs (action, target_type, description, created_at) "
                + "VALUES ('TEST_RETENTION', 'TEST', ?, ?)", oldRows);
        jdbc.update("INSERT INTO activity_logs (action, target_type, description, created_at) "
                + "VALUES ('TEST_RETENTION', 'TEST', ?, ?)", prefix + "retained", Timestamp.from(retained));
        jdbc.update("INSERT INTO activity_logs (action, target_type, description, created_at) "
                + "VALUES ('TEST_RETENTION', 'TEST', ?, ?)", prefix + "exact", Timestamp.from(cutoff));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE description LIKE ?", Long.class,
                prefix + "%")).isEqualTo(1003);

        ActivityLogService fixedClockPurge = new ActivityLogService(logRepository, jdbc, json, systemSettings,
                transactionManager, Clock.fixed(now, ZoneOffset.UTC));
        fixedClockPurge.purgeOldLogs();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE description LIKE ?", Long.class,
                prefix + "%")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE description = ?", Long.class,
                prefix + "retained")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE description = ?", Long.class,
                prefix + "exact")).isEqualTo(1);
    }

    /** Rows of a place (its "Lịch sử" tab since block K5) are never purged, whatever their age. */
    @Test
    void logRetentionKeepsPlaceRowsForGood() {
        jdbc.update("UPDATE system_settings SET setting_value = '30' WHERE setting_key = 'log_keep_days'");
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Timestamp old = Timestamp.from(now.minus(Duration.ofDays(400)));
        String prefix = "PLACE_RETENTION_" + tag + "_";
        jdbc.update("INSERT INTO activity_logs (action, target_type, target_id, history_detail, description, created_at) "
                + "VALUES ('PLACE_RESTORED', 'PLACE', 1, JSON_OBJECT(), ?, ?)", prefix + "place", old);
        jdbc.update("INSERT INTO activity_logs (action, target_type, target_id, description, created_at) "
                + "VALUES ('CLOSED_REPORTS_DISMISSED', 'PLACE', 1, ?, ?)", prefix + "place-no-history", old);
        jdbc.update("INSERT INTO activity_logs (action, target_type, description, created_at) "
                + "VALUES ('TEST_RETENTION', 'TEST', ?, ?)", prefix + "test", old);
        jdbc.update("INSERT INTO activity_logs (action, target_type, description, created_at) "
                + "VALUES ('TEST_RETENTION', NULL, ?, ?)", prefix + "no-target", old);
        try {
            new ActivityLogService(logRepository, jdbc, json, systemSettings, transactionManager,
                    Clock.fixed(now, ZoneOffset.UTC)).purgeOldLogs();

            assertThat(jdbc.queryForList("SELECT description FROM activity_logs WHERE description LIKE ? ORDER BY id",
                    String.class, prefix + "%")).containsExactly(prefix + "place", prefix + "place-no-history");
        } finally {
            jdbc.update("DELETE FROM activity_logs WHERE description LIKE ?", prefix + "%");
        }
    }

    // ---------------------------------------------------------------- helpers

    private void refused(MockHttpSession admin, String key, String value, String range) throws Exception {
        setting(admin, key, value).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString(range)));
    }

    private ResultActions setting(MockHttpSession admin, String key, String value) throws Exception {
        return mvc.perform(withCsrf(put("/api/admin/settings/" + key), admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("settingValue", value))));
    }

    private ResultActions addKeyword(MockHttpSession admin, String keyword) throws Exception {
        return mvc.perform(withCsrf(post("/api/admin/keywords"), admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("keyword", keyword))));
    }

    private ResultActions addKeyword(MockHttpSession admin, String keyword, String level) throws Exception {
        return mvc.perform(withCsrf(post("/api/admin/keywords"), admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("keyword", keyword, "level", level))));
    }

    /** @param level null = the request has no level */
    private ResultActions updateKeyword(MockHttpSession admin, long id, String keyword, String level) throws Exception {
        return mvc.perform(withCsrf(put("/api/admin/keywords/" + id), admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(level == null ? Map.of("keyword", keyword)
                        : Map.of("keyword", keyword, "level", level))));
    }

    private String level(long id) {
        return jdbc.queryForObject("SELECT level FROM banned_keywords WHERE id = ?", String.class, id);
    }

    private long count(String action, long actorId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action = ?", Long.class,
                actorId, action);
    }

    private static long keywordId(ResultActions result) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id");
        return id.longValue();
    }

    private String value(String key) {
        return jdbc.queryForObject("SELECT setting_value FROM system_settings WHERE setting_key = ?", String.class, key);
    }

    /** What the Admin changed: the row of the sign-in every test starts with is not one of them. */
    private long logsBy(long adminId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE actor_id = ? AND action <> 'SIGN_IN'",
                Long.class, adminId);
    }

    private Map<String, Object> logRow(long actorId, String action) {
        return jdbc.queryForMap("""
                SELECT old_value, new_value, description FROM activity_logs
                WHERE actor_id = ? AND action = ? ORDER BY id DESC LIMIT 1""", actorId, action);
    }

    private Map<String, Object> jsonOf(Object value) throws Exception {
        return json.readValue((String) value, new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }

    private long insertLog(String description, Instant createdAt) {
        jdbc.update("INSERT INTO activity_logs (action, target_type, description, created_at) VALUES ('TEST_RETENTION', 'TEST', ?, ?)",
                description, Timestamp.from(createdAt));
        return jdbc.queryForObject("SELECT id FROM activity_logs WHERE description = ?", Long.class, description);
    }

    private boolean logExists(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE id = ?", Long.class, id) == 1;
    }

    private long code(String name, Instant createdAt, Instant expiresAt, Instant ticketExpiresAt, Instant usedAt) {
        String email = name + tag + "@cleanup.test";
        jdbc.update("""
                INSERT INTO user_tokens (email, purpose, token_hash, expires_at, verified_at, ticket_hash,
                                         ticket_expires_at, used_at, created_at)
                VALUES (?, 'REGISTER', ?, ?, ?, ?, ?, ?, ?)""",
                email, "0".repeat(64), Timestamp.from(expiresAt),
                ticketExpiresAt == null ? null : Timestamp.from(createdAt.plusSeconds(30)),
                ticketExpiresAt == null ? null : (name + tag + "0".repeat(64)).substring(0, 64),
                ticketExpiresAt == null ? null : Timestamp.from(ticketExpiresAt),
                usedAt == null ? null : Timestamp.from(usedAt), Timestamp.from(createdAt));
        return jdbc.queryForObject("SELECT id FROM user_tokens WHERE email = ?", Long.class, email);
    }

    private boolean codeExists(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM user_tokens WHERE id = ?", Long.class, id) == 1;
    }

    private long user(String role, String status) {
        String email = "admincfg-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, password_hash, email_verified_at, display_name, role, status, is_adult_confirmed,
                                   created_at, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, TRUE, ?, ?)""",
                email, HASH, Timestamp.from(Instant.now()), "Config Test " + tag, role, status,
                Timestamp.from(Instant.now().minus(Duration.ofDays(30))),
                "DELETED".equals(status) ? Timestamp.from(Instant.now()) : null);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    /** Signs in through the real login API and returns the session it created. */
    private MockHttpSession signIn(long id) throws Exception {
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, id);
        return (MockHttpSession) mvc.perform(post("/api/auth/login").cookie(new Cookie("XSRF-TOKEN", CSRF))
                        .header("X-XSRF-TOKEN", CSRF).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request, MockHttpSession session) {
        return request.session(session).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }
}
