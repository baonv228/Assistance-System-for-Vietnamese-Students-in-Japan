package com.sep490.vsa.feature.assistant.moderation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmAnswer;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndexService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Kho tri thức Trợ lý" of the Moderators ({@code /api/moderator/knowledge/**}) end to end against MySQL, in its own
 * database {@code asvsj_kbmod_test_20261208} (made by Flyway on the first run; V19 seeds guides and FAQ entries, so
 * the synchronisation has GUIDE / FAQ mirrors). The model is a mock (no test reaches Gemini); the search is the real
 * one over the offline "dev-hash" vectors. Not one transaction (the service and the synchronisation run their own):
 * every test makes its own accounts and deletes them with their documents and conversations.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_kbmod_test_20261208?createDatabaseIfNotExist=true"
                + "&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.places.osm.enabled=false",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.media.local-dir=target/kbmod-test-uploads",
        "app.assistant.moderation.previews-per-day=3",
        // the knowledge base writes kb_documents / kb_chunks here (agent K's read-only switch, when it comes)
        "app.assistant.knowledge.write=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ModeratorKnowledgeFlowTest {

    private static final String API = "/api/moderator/knowledge";
    private static final String CSRF = "test-csrf-token";
    private static final Set<String> GAP_FIELDS = Set.of("messageId", "question", "answerType", "feedback", "excerpt",
            "citedTitles", "createdAt", "reviewed", "reviewedAt");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private KnowledgeIndexService index;
    @Autowired
    private KnowledgeSyncTrigger trigger;

    @MockBean
    private AssistantLlm llm;

    private final List<Long> users = new ArrayList<>();
    private final Map<Long, String> roles = new HashMap<>();
    private final Map<Long, String> emails = new HashMap<>();
    private String token;
    private long moderator;
    private long member;

    @BeforeEach
    void setUp() throws Exception {
        // eight lowercase letters: one rare word for the search, nothing PersonalNumbers would mask
        StringBuilder letters = new StringBuilder("kb");
        java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
        for (int i = 0; i < 8; i++) {
            letters.append((char) ('a' + random.nextInt(26)));
        }
        token = letters.toString();
        moderator = user("MODERATOR");
        member = user("USER");
        when(llm.aiEnabled()).thenReturn(true);
        when(llm.model()).thenReturn("gemini-test-001");
        when(llm.generate(any())).thenReturn(new LlmAnswer(
                "{\"found\":true,\"answer\":\"Hồ sơ nộp tại văn phòng quận [1].\",\"emergency\":false,"
                        + "\"citations\":[1],\"followUps\":[\"Cần mang giấy tờ gì?\"]}",
                "gemini-test-001", 100, 40, 300));
        assertThat(trigger.awaitIdle(60_000)).isTrue();
    }

    @AfterEach
    void cleanUp() throws Exception {
        trigger.awaitIdle(60_000);
        for (long id : users) {
            jdbc.update("UPDATE assistant_messages SET reviewed_by = NULL WHERE reviewed_by = ?", id);
            jdbc.update("DELETE FROM kb_documents WHERE source_type = 'MANUAL' AND (created_by = ? OR updated_by = ?)",
                    id, id);
        }
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);          // conversations and messages go with them
        }
    }

    // ---------------------------------------------------------------- helpers

    private long user(String role) {
        String email = "kbmod-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, ?, ?, 'ACTIVE', TRUE, ?)""", email, "Người thử " + role.toLowerCase() + " " + token, role,
                Timestamp.from(Instant.now().minus(Duration.ofDays(60))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        roles.put(id, role);
        emails.put(id, email);
        return id;
    }

    private MockHttpSession session(long userId) {
        String role = roles.get(userId);
        AppUserPrincipal principal = new AppUserPrincipal(userId, emails.get(userId), "Người thử", role,
                "USER".equals(role) ? "/" : "/" + role.toLowerCase());
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    /** The request as {@code userId} (null = a guest), with the CSRF cookie and header and a JSON body when given. */
    private ResultActions call(MockHttpServletRequestBuilder request, Long userId, Object body) throws Exception {
        request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        if (userId != null) {
            request.session(session(userId));
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        return mvc.perform(request);
    }

    private ResultActions call(MockHttpServletRequestBuilder request, Long userId) throws Exception {
        return call(request, userId, null);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode ok(ResultActions result) throws Exception {
        return body(result.andExpect(status().isOk())).path("data");
    }

    private static boolean nothing(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode();
    }

    private static Map<String, Object> doc(String title, String sourceUrl, String body) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("title", title);
        map.put("sourceUrl", sourceUrl);
        map.put("body", body);
        return map;
    }

    /** A MANUAL document about a made-up permit whose name is this test's token. */
    private Map<String, Object> permitDoc() {
        return doc("Giấy phép " + token, "https://www.city.example.jp/" + token, """
                Nộp hồ sơ
                Hồ sơ xin cấp giấy phép %s cần nộp tại văn phòng quận trong vòng mười bốn ngày kể từ ngày chuyển đến.\r
                Người nộp mang theo thẻ cư trú và hộ chiếu.   \r

                Lệ phí
                Lệ phí giấy phép %s là hai nghìn yên, trả bằng tiền mặt tại quầy số ba.""".formatted(token, token));
    }

    private long create(Map<String, Object> request) throws Exception {
        return ok(call(post(API + "/documents"), moderator, request)).path("document").path("id").asLong();
    }

    private List<String> actions(long documentId) {
        return jdbc.queryForList("""
                SELECT action FROM activity_logs WHERE target_type = 'KB_DOCUMENT' AND target_id = ? AND actor_id = ?
                ORDER BY id""", String.class, documentId, moderator);
    }

    private static List<Long> ids(JsonNode array, String field) {
        List<Long> ids = new ArrayList<>();
        array.forEach(node -> ids.add(node.path(field).asLong()));
        return ids;
    }

    // ---------------------------------------------------------------- who may use it

    @Test
    void onlyModeratorsMayUseIt() throws Exception {
        long admin = user("ADMIN");
        long editor = user("ACADEMIC_MANAGER");
        call(get(API + "/status"), null).andExpect(status().isUnauthorized());
        call(post(API + "/documents"), null, permitDoc()).andExpect(status().isUnauthorized());
        for (long other : List.of(member, admin, editor)) {
            call(get(API + "/status"), other).andExpect(status().isForbidden());
            call(get(API + "/documents"), other).andExpect(status().isForbidden());
            call(get(API + "/gaps"), other).andExpect(status().isForbidden());
            call(post(API + "/documents"), other, permitDoc()).andExpect(status().isForbidden());
            call(post(API + "/try"), other, Map.of("question", "Thẻ cư trú", "generate", false))
                    .andExpect(status().isForbidden());
            call(post(API + "/sync"), other).andExpect(status().isForbidden());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents WHERE title = ?", Integer.class,
                "Giấy phép " + token)).isZero();

        JsonNode status = ok(call(get(API + "/status"), moderator));
        assertThat(status.path("types")).hasSize(3);
        assertThat(status.path("types").get(0).path("sourceType").asText()).isEqualTo("GUIDE");
        assertThat(status.path("types").get(2).path("sourceType").asText()).isEqualTo("MANUAL");
        assertThat(status.path("aiAnswers").asBoolean()).isTrue();
        assertThat(status.path("previews").path("limit").asInt()).isEqualTo(3);
        assertThat(status.path("previews").path("left").asInt()).isEqualTo(3);
    }

    // ---------------------------------------------------------------- MANUAL documents

    @Test
    void everyFieldIsCheckedAtOnce() throws Exception {
        JsonNode empty = body(call(post(API + "/documents"), moderator, Map.of()).andExpect(status().isBadRequest()));
        assertThat(empty.path("message").asText()).isEqualTo(ModeratorKnowledgeService.INVALID);
        assertThat(empty.path("data").path("title").asText()).isEqualTo(ModeratorKnowledgeService.TITLE_EMPTY);
        assertThat(empty.path("data").path("sourceUrl").asText()).isEqualTo(ModeratorKnowledgeService.URL_EMPTY);
        assertThat(empty.path("data").path("body").asText()).isEqualTo(ModeratorKnowledgeService.BODY_EMPTY);

        JsonNode wrong = body(call(post(API + "/documents"), moderator,
                doc("T".repeat(301), "ftp://example.jp/a", "  " + "x".repeat(49) + "  \n "))
                .andExpect(status().isBadRequest())).path("data");
        assertThat(wrong.path("title").asText()).isEqualTo(ModeratorKnowledgeService.TITLE_LONG);
        assertThat(wrong.path("sourceUrl").asText()).isEqualTo(ModeratorKnowledgeService.URL_INVALID);
        assertThat(wrong.path("body").asText()).isEqualTo(ModeratorKnowledgeService.BODY_SHORT);

        for (String url : List.of("javascript:alert(1)", "https://exa mple.jp", "www.moj.go.jp", "https://",
                "/guides/1")) {
            JsonNode fields = body(call(post(API + "/documents"), moderator, doc("Tiêu đề", url, "x".repeat(60)))
                    .andExpect(status().isBadRequest())).path("data");
            assertThat(fields.path("sourceUrl").asText()).as(url).isEqualTo(ModeratorKnowledgeService.URL_INVALID);
            assertThat(fields.has("title")).isFalse();
            assertThat(fields.has("body")).isFalse();
        }
        JsonNode tooLong = body(call(post(API + "/documents"), moderator,
                doc("Tiêu đề", "https://example.jp/" + "a".repeat(1990), "x".repeat(50_001)))
                .andExpect(status().isBadRequest())).path("data");
        assertThat(tooLong.path("sourceUrl").asText()).isEqualTo(ModeratorKnowledgeService.URL_LONG);
        assertThat(tooLong.path("body").asText()).isEqualTo(ModeratorKnowledgeService.BODY_LONG);

        // exactly at the limits (300 characters of Vietnamese, 50 and 50,000 characters of text) is fine
        long id = create(doc("Đ".repeat(300), "http://example.jp/a", "ệ".repeat(50)));
        assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(title) FROM kb_documents WHERE id = ?", Integer.class, id))
                .isEqualTo(300);
        create(doc("Dài " + token, "https://example.jp/b", "a".repeat(50_000)));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents WHERE created_by = ?", Integer.class,
                moderator)).isEqualTo(2);
    }

    @Test
    void moderatorAddsEditsHidesShowsAndDeletesAManualDocument() throws Exception {
        JsonNode saved = ok(call(post(API + "/documents"), moderator, permitDoc()));
        assertThat(saved.path("changed").asBoolean()).isTrue();
        JsonNode document = saved.path("document");
        long id = document.path("id").asLong();
        assertThat(document.path("sourceType").asText()).isEqualTo("MANUAL");
        assertThat(document.path("editable").asBoolean()).isTrue();
        assertThat(document.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(nothing(document.path("sourceId"))).isTrue();
        assertThat(nothing(document.path("manageHref"))).isTrue();

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT source_id, title, body, source_url, status, content_hash, created_by, updated_by
                FROM kb_documents WHERE id = ?""", id);
        assertThat(row.get("source_id")).isNull();
        assertThat(((Number) row.get("created_by")).longValue()).isEqualTo(moderator);
        assertThat(((Number) row.get("updated_by")).longValue()).isEqualTo(moderator);
        assertThat((String) row.get("content_hash")).hasSize(64);
        String storedBody = (String) row.get("body");
        assertThat(storedBody).doesNotContain("\r").doesNotContain("   \n").startsWith("Nộp hồ sơ\n");
        assertThat(actions(id)).containsExactly(ModeratorKnowledgeService.CREATED);

        // the detail gives the body for the edit form and the field rules
        JsonNode detail = ok(call(get(API + "/documents/" + id), moderator));
        assertThat(detail.path("body").asText()).isEqualTo(storedBody);
        assertThat(detail.path("limits").path("bodyMax").asInt()).isEqualTo(50_000);
        assertThat(detail.path("document").path("updatedBy").asText()).contains(token);

        // the list finds it by type and words, accents ignored
        JsonNode list = ok(call(get(API + "/documents").param("type", "MANUAL").param("q", "giay phep " + token),
                moderator));
        assertThat(ids(list.path("items"), "id")).containsExactly(id);
        assertThat(list.path("total").asLong()).isEqualTo(1);
        assertThat(ok(call(get(API + "/documents").param("type", "FAQ").param("q", token), moderator))
                .path("total").asLong()).isZero();

        // the same values change nothing and log nothing
        JsonNode same = ok(call(put(API + "/documents/" + id), moderator, permitDoc()));
        assertThat(same.path("changed").asBoolean()).isFalse();
        assertThat(actions(id)).containsExactly(ModeratorKnowledgeService.CREATED);

        Map<String, Object> edited = permitDoc();
        edited.put("title", "Giấy phép " + token + " (sửa)");
        JsonNode changed = ok(call(put(API + "/documents/" + id), moderator, edited));
        assertThat(changed.path("changed").asBoolean()).isTrue();
        assertThat(changed.path("document").path("title").asText()).endsWith("(sửa)");
        // an invalid edit answers every field and keeps the row
        call(put(API + "/documents/" + id), moderator, doc("", "x", "ngắn")).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT title FROM kb_documents WHERE id = ?", String.class, id)).endsWith("(sửa)");

        call(put(API + "/documents/" + id + "/status"), moderator, Map.of()).andExpect(status().isBadRequest());
        JsonNode hidden = ok(call(put(API + "/documents/" + id + "/status"), moderator, Map.of("active", false)));
        assertThat(hidden.path("document").path("status").asText()).isEqualTo("HIDDEN");
        assertThat(ok(call(put(API + "/documents/" + id + "/status"), moderator, Map.of("active", false)))
                .path("changed").asBoolean()).isFalse();
        assertThat(ok(call(get(API + "/documents").param("status", "HIDDEN").param("q", token), moderator))
                .path("total").asLong()).isEqualTo(1);
        assertThat(ok(call(get(API + "/documents").param("status", "ACTIVE").param("q", token), moderator))
                .path("total").asLong()).isZero();
        JsonNode shown = ok(call(put(API + "/documents/" + id + "/status"), moderator, Map.of("active", true)));
        assertThat(shown.path("document").path("status").asText()).isEqualTo("ACTIVE");

        JsonNode deleted = ok(call(delete(API + "/documents/" + id), moderator));
        assertThat(deleted.path("title").asText()).endsWith("(sửa)");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_documents WHERE id = ?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_chunks WHERE document_id = ?", Integer.class, id))
                .isZero();
        call(get(API + "/documents/" + id), moderator).andExpect(status().isNotFound());
        call(delete(API + "/documents/" + id), moderator).andExpect(status().isNotFound());
        call(put(API + "/documents/" + id), moderator, permitDoc()).andExpect(status().isNotFound());

        assertThat(actions(id)).containsExactly(ModeratorKnowledgeService.CREATED, ModeratorKnowledgeService.UPDATED,
                ModeratorKnowledgeService.HIDDEN, ModeratorKnowledgeService.SHOWN, ModeratorKnowledgeService.DELETED);
        // the log keeps the length and a short hash of the text, never the text itself
        String created = jdbc.queryForObject("""
                SELECT new_value FROM activity_logs WHERE target_type = 'KB_DOCUMENT' AND target_id = ? AND action = ?""",
                String.class, id, ModeratorKnowledgeService.CREATED);
        assertThat(created).contains("bodyLength").doesNotContain("mười bốn ngày");
    }

    @Test
    void guideAndFaqMirrorsAreEditedOnTheirOwnPages() throws Exception {
        JsonNode report = ok(call(post(API + "/sync"), moderator));
        assertThat(report.path("documents").asInt()).isPositive();
        assertThat(jdbc.queryForList("""
                SELECT action FROM activity_logs WHERE target_type = 'KB_DOCUMENT' AND actor_id = ?""", String.class,
                moderator)).containsExactly(ModeratorKnowledgeService.SYNCED);

        // a GUIDE and a FAQ mirror the assistant searches (ACTIVE, with passages)
        List<Map<String, Object>> mirrors = jdbc.queryForList("""
                SELECT d.id, d.source_type FROM kb_documents d
                WHERE d.source_type IN ('GUIDE', 'FAQ') AND d.status = 'ACTIVE'
                  AND EXISTS (SELECT 1 FROM kb_chunks c WHERE c.document_id = d.id)
                ORDER BY d.source_type DESC, d.id""");
        assertThat(mirrors).extracting(m -> m.get("source_type")).contains("GUIDE", "FAQ");
        for (Map<String, Object> mirror : List.of(mirrors.get(0), mirrors.get(mirrors.size() - 1))) {
            long id = ((Number) mirror.get("id")).longValue();
            String status = jdbc.queryForObject("SELECT status FROM kb_documents WHERE id = ?", String.class, id);
            for (ResultActions refused : List.of(
                    call(put(API + "/documents/" + id), moderator, permitDoc()),
                    call(put(API + "/documents/" + id + "/status"), moderator, Map.of("active", false)),
                    call(delete(API + "/documents/" + id), moderator))) {
                JsonNode answer = body(refused.andExpect(status().isConflict()));
                assertThat(answer.path("message").asText()).isEqualTo(ModeratorKnowledgeService.MIRROR);
            }
            assertThat(jdbc.queryForObject("SELECT status FROM kb_documents WHERE id = ?", String.class, id))
                    .isEqualTo(status);
            JsonNode detail = ok(call(get(API + "/documents/" + id), moderator));
            assertThat(detail.path("document").path("editable").asBoolean()).isFalse();
            assertThat(detail.path("document").path("manageHref").asText()).startsWith("/moderator/");
            assertThat(nothing(detail.path("body"))).isTrue();
            assertThat(detail.path("passages")).isNotEmpty();
            assertThat(detail.path("passages").get(0).path("indexed").asBoolean()).isTrue();
        }
        JsonNode status = ok(call(get(API + "/status"), moderator));
        assertThat(status.path("documents").asInt()).isPositive();
        assertThat(status.path("chunks").asInt()).isPositive();
        assertThat(status.path("lastSyncAt").isTextual()).isTrue();
        assertThat(status.path("types").get(0).path("active").asInt()).isPositive();

        // filters: a wrong type or status is refused, pages are kept within 0–199
        call(get(API + "/documents").param("type", "BLOG"), moderator).andExpect(status().isBadRequest());
        call(get(API + "/documents").param("status", "DELETED"), moderator).andExpect(status().isBadRequest());
        assertThat(ok(call(get(API + "/documents").param("page", "-4"), moderator)).path("page").asInt()).isZero();
        JsonNode far = ok(call(get(API + "/documents").param("page", "5000"), moderator));
        assertThat(far.path("page").asInt()).isEqualTo(199);
        assertThat(far.path("items")).isEmpty();
        assertThat(ok(call(get(API + "/documents").param("type", "faq"), moderator)).path("items").get(0)
                .path("sourceType").asText()).isEqualTo("FAQ");
    }

    // ---------------------------------------------------------------- synchronisation and "Thử hỏi"

    @Test
    void aNewDocumentIsSearchableOnceSynchronisedAndLeavesTheSearchWhenHidden() throws Exception {
        long id = create(permitDoc());
        // the synchronisation started after the commit cuts the passages without anyone waiting for it
        assertThat(trigger.awaitIdle(60_000)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kb_chunks WHERE document_id = ?", Integer.class, id))
                .isGreaterThanOrEqualTo(1);
        index.syncNow();

        JsonNode detail = ok(call(get(API + "/documents/" + id), moderator));
        assertThat(detail.path("passages")).isNotEmpty();
        assertThat(detail.path("passages").findValuesAsText("heading")).contains("Nộp hồ sơ", "Lệ phí");
        detail.path("passages").forEach(p -> assertThat(p.path("indexed").asBoolean()).isTrue());
        assertThat(detail.path("document").path("indexed").asInt()).isEqualTo(detail.path("passages").size());

        JsonNode found = ok(call(post(API + "/try"), moderator,
                Map.of("question", "Hồ sơ xin cấp giấy phép " + token + " nộp ở đâu?", "generate", false)));
        assertThat(found.path("hits")).isNotEmpty();
        JsonNode first = found.path("hits").get(0);
        assertThat(first.path("documentId").asLong()).isEqualTo(id);
        assertThat(first.path("rank").asInt()).isEqualTo(1);
        assertThat(first.path("sourceType").asText()).isEqualTo("MANUAL");
        assertThat(first.path("excerpt").asText()).contains(token);
        assertThat(first.path("keywordRank").asInt()).isBetween(1, 2);   // its two passages lead the word search
        assertThat(first.path("coverage").asDouble()).isBetween(0.0, 1.0);
        assertThat(found.path("hits").size()).isLessThanOrEqualTo(5);
        assertThat(found.path("confident").asBoolean()).isTrue();
        assertThat(found.path("mode").asText()).isIn("HYBRID", "KEYWORD");
        assertThat(found.path("thresholds").path("minKeywordCoverage").asDouble()).isPositive();
        assertThat(nothing(found.path("preview"))).isTrue();
        assertThat(found.path("previews").path("used").asInt()).isZero();

        call(put(API + "/documents/" + id + "/status"), moderator, Map.of("active", false)).andExpect(status().isOk());
        assertThat(trigger.awaitIdle(60_000)).isTrue();
        JsonNode after = ok(call(post(API + "/try"), moderator,
                Map.of("question", "Hồ sơ xin cấp giấy phép " + token + " nộp ở đâu?", "generate", false)));
        assertThat(ids(after.path("hits"), "documentId")).doesNotContain(id);
        JsonNode hiddenDetail = ok(call(get(API + "/documents/" + id), moderator));
        assertThat(hiddenDetail.path("document").path("indexed").asInt()).isZero();
        hiddenDetail.path("passages").forEach(p -> assertThat(p.path("indexed").asBoolean()).isFalse());
    }

    @Test
    void tryAskShowsThePreviewAnswerWithinTheDailyLimit() throws Exception {
        long id = create(permitDoc());
        assertThat(trigger.awaitIdle(60_000)).isTrue();
        index.syncNow();
        String question = "Hồ sơ xin cấp giấy phép " + token + " nộp ở đâu?";

        call(post(API + "/try"), moderator, Map.of("question", "a", "generate", true))
                .andExpect(status().isBadRequest());
        JsonNode tooLong = body(call(post(API + "/try"), moderator, Map.of("question", "á".repeat(501)))
                .andExpect(status().isBadRequest()));
        assertThat(tooLong.path("data").path("question").asText()).isEqualTo(ModeratorKnowledgeService.QUESTION_RULE);

        for (int i = 1; i <= 3; i++) {
            JsonNode r = ok(call(post(API + "/try"), moderator, Map.of("question", question, "generate", true)));
            JsonNode preview = r.path("preview");
            assertThat(preview.path("answerType").asText()).isEqualTo("ANSWERED");
            assertThat(preview.path("text").asText()).contains("văn phòng quận");
            assertThat(preview.path("citations")).hasSize(1);
            assertThat(preview.path("citations").get(0).path("title").asText()).isEqualTo("Giấy phép " + token);
            assertThat(nothing(preview.path("id"))).isTrue();
            assertThat(r.path("previews").path("used").asInt()).isEqualTo(i);
            assertThat(r.path("previews").path("left").asInt()).isEqualTo(3 - i);
            assertThat(r.path("hits").get(0).path("documentId").asLong()).isEqualTo(id);
        }
        JsonNode limited = body(call(post(API + "/try"), moderator, Map.of("question", question, "generate", true))
                .andExpect(status().isTooManyRequests()));
        assertThat(limited.path("message").asText()).contains("3 lượt");
        // the passages alone stay available, and other Moderators keep their own limit
        assertThat(ok(call(post(API + "/try"), moderator, Map.of("question", question, "generate", false)))
                .path("hits")).isNotEmpty();
        long other = user("MODERATOR");
        assertThat(ok(call(post(API + "/try"), other, Map.of("question", question, "generate", true)))
                .path("previews").path("used").asInt()).isEqualTo(1);
        // without the model nothing is counted: the assistant quotes the passages
        when(llm.aiEnabled()).thenReturn(false);
        JsonNode quoted = ok(call(post(API + "/try"), moderator, Map.of("question", question, "generate", true)));
        assertThat(quoted.path("preview").path("answerType").asText()).isEqualTo("ANSWERED");
        assertThat(quoted.path("previews").path("used").asInt()).isEqualTo(3);
        assertThat(ok(call(get(API + "/status"), moderator)).path("aiAnswers").asBoolean()).isFalse();
        // a preview is stored nowhere
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages m JOIN assistant_conversations c"
                + " ON c.id = m.conversation_id WHERE c.user_id IN (?, ?)", Integer.class, moderator, other)).isZero();
    }

    // ---------------------------------------------------------------- "Câu chưa trả lời được"

    private long conversation() {
        jdbc.update("INSERT INTO assistant_conversations (user_id, title) VALUES (?, ?)", member, "Hỏi " + token);
        return jdbc.queryForObject("SELECT MAX(id) FROM assistant_conversations WHERE user_id = ?", Long.class, member);
    }

    /** A question and its answer, {@code minutesAgo} old; returns the answer's id. */
    private long exchange(long conversation, String kind, String question, String answerType, Integer feedback,
                          String answer, String citations, long minutesAgo) {
        Timestamp at = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofMinutes(minutesAgo)));
        jdbc.update("""
                INSERT INTO assistant_messages (conversation_id, role, kind, content, created_at)
                VALUES (?, 'USER', ?, ?, ?)""", conversation, kind, question, at);
        long q = jdbc.queryForObject("SELECT MAX(id) FROM assistant_messages WHERE conversation_id = ?", Long.class,
                conversation);
        jdbc.update("""
                INSERT INTO assistant_messages (conversation_id, role, kind, question_id, content, answer_type, feedback,
                                                citations, created_at)
                VALUES (?, 'ASSISTANT', ?, ?, ?, ?, ?, ?, ?)""", conversation, kind, q, answer, answerType, feedback,
                citations, at);
        return jdbc.queryForObject("SELECT MAX(id) FROM assistant_messages WHERE conversation_id = ?", Long.class,
                conversation);
    }

    @Test
    void gapsListWhatTheAssistantCouldNotAnswerWithoutWhoAsked() throws Exception {
        long c = conversation();
        String card = "AB12345678CD";
        long notFound = exchange(c, "TEXT", "Gia hạn visa " + token + " với thẻ " + card + " ở đâu?", "NOT_FOUND",
                null, "Mình chưa tìm thấy. " + "x".repeat(400), null, 1);
        long disliked = exchange(c, "TEXT", "Đăng ký địa chỉ " + token, "ANSWERED", -1, "Bạn đến văn phòng phường [1][2].",
                "[{\"n\":2,\"chunkId\":9,\"documentId\":3,\"sourceType\":\"GUIDE\",\"title\":\"Thẻ cư trú\"},"
                        + "{\"n\":1,\"chunkId\":5,\"documentId\":2,\"sourceType\":\"GUIDE\",\"title\":\"Đăng ký địa chỉ\"},"
                        + "{\"n\":3,\"chunkId\":6,\"documentId\":2,\"sourceType\":\"GUIDE\",\"title\":\"Đăng ký địa chỉ\"}]",
                2);
        long refused = exchange(c, "TEXT", "Câu bị từ chối " + token, "REFUSED", -1, "Không trả lời được.", null, 3);
        long busy = exchange(c, "TEXT", "Câu lúc bận " + token, "BUSY", -1, "Trợ lý đang bận.", null, 4);
        long error = exchange(c, "TEXT", "Câu bị lỗi " + token, "ERROR", -1, "Trợ lý gặp lỗi.", null, 5);
        long liked = exchange(c, "TEXT", "Câu được khen " + token, "ANSWERED", 1, "Ổn.", null, 6);
        long letterDisliked = exchange(c, "DOCUMENT", "Ảnh giấy tờ (1 trang)", "ANSWERED", -1,
                "{\"summary\":\"Thư của " + token + "\",\"sender\":\"Phòng thuế\"}", null, 7);
        long letterNotFound = exchange(c, "DOCUMENT", "Ảnh giấy tờ (2 trang)", "NOT_FOUND", null,
                "{\"summary\":\"Thư riêng " + token + "\"}", null, 8);
        long old = exchange(c, "TEXT", "Câu cũ " + token, "NOT_FOUND", null, "Không thấy.", null,
                Duration.ofDays(91).toMinutes());
        // A question asked after a letter was read in the same conversation may quote the letter: never a gap
        long afterLetter = exchange(c, "TEXT", "Dịch hết thư " + token + " ra", "NOT_FOUND", null,
                "Mình chưa tìm thấy câu trả lời trong phần đã đọc được từ giấy tờ bạn gửi.", null, 0);
        long dislikedAfterLetter = exchange(c, "TEXT", "Phòng thuế ở đâu " + token, "ANSWERED", -1,
                "Phòng thuế quận Arakawa [1].", "[{\"n\":1,\"sourceType\":\"LETTER\",\"title\":\"Giấy tờ bạn đã gửi\"}]",
                0);

        String raw = mvc.perform(get(API + "/gaps").param("kind", "ALL").param("reviewed", "all")
                        .session(session(moderator))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode all = json.readTree(raw).path("data");
        assertThat(ids(all.path("items"), "messageId")).containsSubsequence(notFound, disliked, refused)
                .doesNotContain(busy, error, liked, letterDisliked, letterNotFound, old, afterLetter,
                        dislikedAfterLetter);
        // never who asked, nor the reading of a letter
        assertThat(raw).doesNotContain(emails.get(member)).doesNotContain("Người thử user")
                .doesNotContain("\"userId\"").doesNotContain("\"conversationId\"").doesNotContain("Phòng thuế")
                .doesNotContain("Thư riêng").doesNotContain(card);
        all.path("items").forEach(item -> {
            Set<String> fields = new HashSet<>();
            item.fieldNames().forEachRemaining(fields::add);
            assertThat(GAP_FIELDS).containsAll(fields);
        });
        JsonNode first = all.path("items").get(0);
        assertThat(first.path("messageId").asLong()).isEqualTo(notFound);
        assertThat(first.path("question").asText()).startsWith("Gia hạn visa " + token).contains("[số]");
        assertThat(first.path("excerpt").asText()).hasSize(300).endsWith("…");
        assertThat(first.path("reviewed").asBoolean()).isFalse();
        JsonNode second = all.path("items").get(1);
        assertThat(second.path("feedback").asInt()).isEqualTo(-1);
        assertThat(second.path("citedTitles")).extracting(JsonNode::asText)
                .containsExactly("Đăng ký địa chỉ", "Thẻ cư trú");
        assertThat(all.path("days").asInt()).isEqualTo(90);
        assertThat(all.path("waiting").path("all").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(all.path("waiting").path("notFound").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(all.path("waiting").path("disliked").asLong()).isGreaterThanOrEqualTo(2);

        assertThat(ids(ok(call(get(API + "/gaps").param("kind", "NOT_FOUND"), moderator)).path("items"), "messageId"))
                .contains(notFound).doesNotContain(disliked, refused, letterNotFound, old);
        assertThat(ids(ok(call(get(API + "/gaps").param("kind", "DISLIKED"), moderator)).path("items"), "messageId"))
                .contains(disliked, refused).doesNotContain(notFound, busy, error, letterDisliked);

        // "Đánh dấu đã xử lý": kept with who and when, out of the default list, back with "Bỏ đánh dấu"
        JsonNode reviewed = ok(call(post(API + "/gaps/" + notFound + "/reviewed"), moderator, Map.of("reviewed", true)));
        assertThat(reviewed.path("reviewed").asBoolean()).isTrue();
        assertThat(reviewed.path("changed").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT reviewed_by FROM assistant_messages WHERE id = ?", Long.class, notFound))
                .isEqualTo(moderator);
        assertThat(ok(call(post(API + "/gaps/" + notFound + "/reviewed"), moderator, Map.of("reviewed", true)))
                .path("changed").asBoolean()).isFalse();
        assertThat(ids(ok(call(get(API + "/gaps"), moderator)).path("items"), "messageId"))
                .contains(disliked).doesNotContain(notFound);
        JsonNode done = ok(call(get(API + "/gaps").param("reviewed", "true"), moderator));
        assertThat(ids(done.path("items"), "messageId")).contains(notFound).doesNotContain(disliked);
        assertThat(done.path("items").get(0).path("reviewedAt").isTextual()).isTrue();
        ok(call(post(API + "/gaps/" + notFound + "/reviewed"), moderator, Map.of("reviewed", false)));
        assertThat(jdbc.queryForObject("SELECT reviewed_at IS NULL AND reviewed_by IS NULL FROM assistant_messages"
                + " WHERE id = ?", Boolean.class, notFound)).isTrue();

        // only gaps can be marked: never a letter, a busy or error answer, a liked one or a question
        for (long id : List.of(letterDisliked, letterNotFound, afterLetter, dislikedAfterLetter, busy, error, liked,
                notFound - 1, 999_999_999L)) {
            call(post(API + "/gaps/" + id + "/reviewed"), moderator, Map.of("reviewed", true))
                    .andExpect(status().isNotFound());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_messages WHERE conversation_id = ?"
                + " AND reviewed_at IS NOT NULL", Integer.class, c)).isZero();
        call(post(API + "/gaps/" + disliked + "/reviewed"), moderator, Map.of()).andExpect(status().isBadRequest());
        call(post(API + "/gaps/" + disliked + "/reviewed"), member, Map.of("reviewed", true))
                .andExpect(status().isForbidden());

        // filters and pages
        call(get(API + "/gaps").param("kind", "LIKED"), moderator).andExpect(status().isBadRequest());
        call(get(API + "/gaps").param("reviewed", "maybe"), moderator).andExpect(status().isBadRequest());
        assertThat(ok(call(get(API + "/gaps").param("page", "-3"), moderator)).path("page").asInt()).isZero();
        JsonNode far = ok(call(get(API + "/gaps").param("page", "100000"), moderator));
        assertThat(far.path("page").asInt()).isEqualTo(199);
        assertThat(far.path("items")).isEmpty();
        assertThat(far.path("size").asInt()).isEqualTo(20);
    }

    @Test
    void gapsArePagedTwentyAtATimeNewestFirst() throws Exception {
        long c = conversation();
        List<Long> answers = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            answers.add(exchange(c, "TEXT", "Câu số " + i + " " + token, "NOT_FOUND", null, "Không thấy.", null, i + 1L));
        }
        JsonNode page0 = ok(call(get(API + "/gaps").param("kind", "NOT_FOUND"), moderator));
        assertThat(page0.path("total").asLong()).isGreaterThanOrEqualTo(23);
        assertThat(ids(page0.path("items"), "messageId")).containsExactlyElementsOf(answers.subList(0, 20));
        JsonNode page1 = ok(call(get(API + "/gaps").param("kind", "NOT_FOUND").param("page", "1"), moderator));
        assertThat(ids(page1.path("items"), "messageId")).startsWith(answers.get(20), answers.get(21), answers.get(22));
    }
}
