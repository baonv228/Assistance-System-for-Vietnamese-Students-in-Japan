package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmAnswer;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import com.sep490.vsa.feature.media.MediaStorage;
import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Shared set-up of the assistant's flow tests: one Spring context (same mocks), own database
 * {@code asvsj_chat_test_20261207}. The model ({@link AssistantLlm}) and the knowledge search ({@link Retriever}) are
 * mocks, so no test reaches Gemini; {@link MediaStorage} is spied on to prove that photos of letters are never stored.
 * Tests are not transactional (the service runs its own transactions): every test makes its own Members.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_chat_test_20261207?createDatabaseIfNotExist=true"
                + "&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.places.osm.enabled=false",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.media.local-dir=target/assistant-test-uploads"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
abstract class AssistantTestSupport {

    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssistantService service;

    @MockBean
    AssistantLlm llm;
    /**
     * The one {@link Retriever} bean, mocked as its class: the Moderators' knowledge service injects
     * {@link HybridRetriever} itself, so a mock of the interface alone would leave it without a bean.
     */
    @MockBean
    HybridRetriever retriever;
    @SpyBean
    MediaStorage storage;

    record Member(long id, MockHttpSession session) {
    }

    Member member() {
        return account("USER");
    }

    Member account(String role) {
        String tag = UUID.randomUUID().toString();
        String email = tag + "@assistant.test.local";
        jdbc.update("INSERT INTO users(email, display_name, role, status, is_adult_confirmed) VALUES (?,?,?,'ACTIVE',TRUE)",
                email, "Thành viên " + tag.substring(0, 6), role);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        var auth = new UsernamePasswordAuthenticationToken(new AppUserPrincipal(id, email, "Tester", role, "/"), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new SecurityContextImpl(auth));
        return new Member(id, session);
    }

    static MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder request, MockHttpSession session) {
        if (session != null) {
            request.session(session);
        }
        return request.cookie(new Cookie("XSRF-TOKEN", "token")).header("X-XSRF-TOKEN", "token");
    }

    static LocalDate japanToday() {
        return LocalDate.now(JAPAN);
    }

    /** Today's two assistant counters of usage_counters (block K6), set to these numbers. */
    void setUsage(long userId, int questions, int documents) {
        jdbc.update("""
                INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
                VALUES (?, ?, ?, 'ASSISTANT_QUESTIONS', ?), (?, ?, ?, 'ASSISTANT_DOCUMENTS', ?)
                ON DUPLICATE KEY UPDATE amount = VALUES(amount)""",
                Date.valueOf(japanToday()), userId, userId, questions, Date.valueOf(japanToday()), userId, userId,
                documents);
    }

    int questionsUsed(long userId) {
        return used(userId, "ASSISTANT_QUESTIONS");
    }

    int documentsUsed(long userId) {
        return used(userId, "ASSISTANT_DOCUMENTS");
    }

    private int used(long userId, String counter) {
        return jdbc.query("SELECT amount FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter = ?",
                (rs, i) -> rs.getInt(1), Date.valueOf(japanToday()), userId, counter).stream().findFirst().orElse(0);
    }

    /** Runs with a setting changed, then puts its value back. */
    void withSetting(String key, String value, ThrowingRunnable body) throws Exception {
        String before = jdbc.queryForObject("SELECT setting_value FROM system_settings WHERE setting_key = ?",
                String.class, key);
        jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = ?", value, key);
        try {
            body.run();
        } finally {
            jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = ?", before, key);
        }
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }

    static RetrievedChunk passage(long chunkId, long documentId, String title, String heading, String content) {
        return new RetrievedChunk(chunkId, documentId, "GUIDE", documentId, title, heading, content,
                "/guides/" + documentId, "https://www.moj.go.jp/isa/guidebook_all.html", 0.03 - (chunkId % 100) / 10_000.0,
                1, 2);
    }

    static RetrievalResult confident(RetrievedChunk... passages) {
        return new RetrievalResult(List.of(passages), true, "HYBRID", 12);
    }

    static RetrievalResult unsure(RetrievedChunk... passages) {
        return new RetrievalResult(List.of(passages), false, "HYBRID", 12);
    }

    LlmAnswer modelSays(String text) {
        return new LlmAnswer(text, "gemini-test-001", 100, 50, 900);
    }

    String chatJson(boolean found, String answer, boolean emergency, String... followUps) throws Exception {
        var node = json.createObjectNode();
        node.put("found", found).put("answer", answer).put("emergency", emergency);
        node.putArray("citations").add(1);
        var array = node.putArray("followUps");
        for (String followUp : followUps) {
            array.add(followUp);
        }
        return json.writeValueAsString(node);
    }

    JsonNode data(String body) throws Exception {
        return json.readTree(body).path("data");
    }

    /** A JSON null, or a field left out (whatever the Jackson inclusion setting is). */
    static boolean nothing(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode();
    }

    static List<Long> ids(JsonNode array, String field) {
        List<Long> ids = new ArrayList<>();
        array.forEach(node -> ids.add(node.path(field).asLong()));
        return ids;
    }
}
