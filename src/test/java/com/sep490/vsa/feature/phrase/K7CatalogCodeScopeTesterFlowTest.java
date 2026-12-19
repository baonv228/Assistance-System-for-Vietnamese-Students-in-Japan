package com.sep490.vsa.feature.phrase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K7 tester (V41): {@code catalog_items} holds five lists and a code is unique only inside its list
 * ({@code uq_catalog_scope_code (scope, code)}). The FAQ and the guide lists both have "LIVING", and under
 * utf8mb4_0900_ai_ci a learning topic coded "living" is equal to both. Every statement of the Academic Manager that
 * names a learning topic by its code (link, rename, delete, the name check under the list lock) must stay inside
 * LEARNING_TOPIC; the FAQ and guide lists must never show or lose anything because of it. Own database
 * {@code asvsj_k7_scope_test_20261218} (made by Flyway on the first run); every row a test adds is deleted after it.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_k7_scope_test_20261218?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/k7-scope-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7CatalogCodeScopeTesterFlowTest {

    private static final String CSRF = "k7-scope-csrf";
    /** The code V11 (guide topics) and V16 (FAQ topics) both use, written as a learning topic would be. */
    private static final String CODE = "living";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    /** The FAQ and guide rows coded LIVING as they were before the test: scope|id|code|name|icon|sort|active. */
    private List<String> otherListsBefore;
    private final List<Long> users = new ArrayList<>();
    private final Map<Long, String> roles = new HashMap<>();
    private final List<String> learningNames = new ArrayList<>();
    private String token;
    private long manager;

    @BeforeEach
    void setUp() {
        token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        removeLearningTopic(CODE);                       // a run killed half way may have left it
        otherListsBefore = otherLists();
        assertThat(otherListsBefore).as("V11 and V16 give the FAQ and the guide list a topic coded LIVING").hasSize(2);
        manager = user("ACADEMIC_MANAGER");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM phrases WHERE meaning_vi LIKE ?", "%" + token);    // links and marks go with them
        removeLearningTopic(CODE);
        for (String name : learningNames) {
            jdbc.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND name = ? AND code LIKE 't%'", name);
        }
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void removeLearningTopic(String code) {
        jdbc.update("""
                DELETE l FROM content_links l JOIN catalog_items t ON t.id = l.topic_id
                WHERE t.scope = 'LEARNING_TOPIC' AND t.code = ?""", code);
        jdbc.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?", code);
    }

    private List<String> otherLists() {
        return jdbc.query("""
                SELECT CONCAT_WS('|', scope, id, code, name, COALESCE(icon, '-'), sort_order, is_active)
                FROM catalog_items WHERE scope IN ('FAQ_TOPIC', 'GUIDE_TOPIC') AND code = 'LIVING' ORDER BY scope""",
                (rs, i) -> rs.getString(1));
    }

    private Map<String, Integer> usesOfOtherLists() {
        Map<String, Integer> uses = new HashMap<>();
        uses.put("faq", jdbc.queryForObject("""
                SELECT COUNT(*) FROM faq_entries f JOIN catalog_items t ON t.id = f.topic_id
                WHERE t.scope = 'FAQ_TOPIC' AND t.code = 'LIVING'""", Integer.class));
        uses.put("guide", jdbc.queryForObject("""
                SELECT COUNT(*) FROM guide_items g JOIN catalog_items t ON t.id = g.topic_id
                WHERE t.scope = 'GUIDE_TOPIC' AND t.code = 'LIVING'""", Integer.class));
        uses.put("links", jdbc.queryForObject("""
                SELECT COUNT(*) FROM content_links l JOIN catalog_items t ON t.id = l.topic_id
                WHERE t.scope IN ('FAQ_TOPIC', 'GUIDE_TOPIC')""", Integer.class));
        return uses;
    }

    private long user(String role) {
        String email = "k7scope-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed)
                VALUES (?, ?, ?, 'ACTIVE', TRUE)""", email, "K7 " + role.toLowerCase(), role);
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        roles.put(id, role);
        return id;
    }

    private ResultActions call(MockHttpServletRequestBuilder request, long userId, Object body) throws Exception {
        String role = roles.get(userId);
        AppUserPrincipal principal = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K7", role, "/academic");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        request.session(session).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        return mvc.perform(request);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private Map<String, Object> phrase(String japanese, List<String> topicIds) {
        Map<String, Object> request = new HashMap<>();
        request.put("categoryId", "konbini");
        request.put("kind", "PHRASE");
        request.put("japanese", japanese);
        request.put("romaji", "k7");
        request.put("meaningVi", "Câu thử K7 " + token);
        request.put("topicIds", topicIds);
        request.put("confirmDuplicate", false);
        return request;
    }

    // ---------------------------------------------------------------- tests

    /**
     * A learning topic coded "living" next to the FAQ and guide topics coded "LIVING": a phrase linked as "LIVING"
     * links the learning topic only, each list shows its own row once, and renaming and deleting the learning topic
     * leave the FAQ and guide rows, their entries and guides as they were.
     */
    @Test
    void aLearningTopicCodedLikeTheFaqAndGuideTopicsChangesOnlyItself() throws Exception {
        Map<String, Integer> usesBefore = usesOfOtherLists();
        String name = "Sinh hoạt K7 " + token;
        jdbc.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', ?, ?, 'label')", CODE, name);
        long learning = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?",
                Long.class, CODE);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE code = 'LIVING'", Integer.class))
                .as("one code, three lists (accents and case ignored)").isEqualTo(3);

        // linking: the topic written as the FAQ/guide code finds the learning topic and nothing else
        String japanese = "生活テスト" + token;
        ResultActions saved = call(post("/api/academic/phrases"), manager, phrase(japanese, List.of("LIVING")));
        assertThat(saved.andReturn().getResponse().getStatus()).as(body(saved)).isEqualTo(200);
        saved.andExpect(jsonPath("$.data.saved").value(true));
        long phraseId = jdbc.queryForObject("SELECT id FROM phrases WHERE japanese = ?", Long.class, japanese);
        assertThat(jdbc.queryForList("SELECT topic_id FROM content_links WHERE phrase_id = ?", Long.class, phraseId))
                .containsExactly(learning);

        // a code only another list has is no learning topic
        call(post("/api/academic/phrases"), manager, phrase("準備テスト" + token, List.of("PREPARATION")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.topicIds").value("Có chủ đề học không còn tồn tại. Hãy tải lại trang."));
        call(post("/api/academic/phrases"), manager, phrase("段階テスト" + token, List.of("PRE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.topicIds").exists());

        // each list shows its own row once
        String topics = body(call(get("/api/academic/topics"), manager, null).andExpect(status().isOk()));
        List<String> learningIds = JsonPath.read(topics, "$.data[*].id");
        assertThat(learningIds.stream().filter(id -> id.equalsIgnoreCase(CODE)).toList()).containsExactly(CODE);
        assertThat(JsonPath.<List<String>>read(topics, "$.data[?(@.id == 'living')].name")).containsExactly(name);
        // /api/guides/topics lists the stages (its old name), /api/guides/subjects the guide topics
        String stages = body(mvc.perform(get("/api/guides/topics")).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(stages, "$.data[*].code")).containsExactly("PRE", "ARR", "LEAVE", "HOME");
        String guideTopics = body(mvc.perform(get("/api/guides/subjects")).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(guideTopics, "$.data[*].code").stream()
                .filter(c -> c.equalsIgnoreCase(CODE)).toList()).containsExactly("LIVING");
        assertThat(JsonPath.<List<String>>read(guideTopics, "$.data[*].title")).doesNotContain(name);
        String faqTopics = body(mvc.perform(get("/api/faqs/topics")).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(faqTopics, "$.data[*].code").stream()
                .filter(c -> c.equalsIgnoreCase(CODE)).toList()).containsExactly("LIVING");
        assertThat(JsonPath.<List<String>>read(faqTopics, "$.data[*].title")).doesNotContain(name);
        String cards = body(mvc.perform(get("/api/phrases").param("topic", "LIVING")).andExpect(status().isOk()));
        assertThat(JsonPath.<List<Number>>read(cards, "$.data[*].id").stream().map(Number::longValue).toList())
                .containsExactly(phraseId);

        // rename: only the learning row changes
        String renamed = "Đời sống K7 " + token;
        call(put("/api/academic/topics/" + CODE), manager, Map.of("name", renamed, "icon", "train"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changed").value(true));
        assertThat(jdbc.queryForMap("SELECT name, icon FROM catalog_items WHERE id = ?", learning))
                .containsEntry("name", renamed).containsEntry("icon", "train");
        assertThat(otherLists()).isEqualTo(otherListsBefore);

        // delete: the learning row and its links go, the phrase and the other lists stay
        call(delete("/api/academic/topics/" + CODE), manager, null).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE id = ?", Integer.class, learning)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_links WHERE phrase_id = ?", Integer.class, phraseId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM phrases WHERE id = ? AND deleted_at IS NULL",
                Integer.class, phraseId)).isEqualTo(1);
        assertThat(otherLists()).isEqualTo(otherListsBefore);
        assertThat(usesOfOtherLists()).isEqualTo(usesBefore);
        call(put("/api/academic/topics/" + CODE), manager, Map.of("name", renamed, "icon", "train"))
                .andExpect(status().isNotFound());
    }

    /**
     * The Academic Manager's name check reads the learning list only (under its own lock): a learning topic may carry
     * the name of a blog topic, an FAQ topic or a guide topic, and the other lists keep theirs.
     */
    @Test
    void aLearningTopicMayCarryTheNameOfATopicOfAnotherList() throws Exception {
        String blogName = jdbc.queryForObject(
                "SELECT name FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Ngân hàng và tiền'", String.class);
        String faqName = jdbc.queryForObject(
                "SELECT name FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code = 'LANGUAGE'", String.class);
        String guideName = jdbc.queryForObject(
                "SELECT name FROM catalog_items WHERE scope = 'GUIDE_TOPIC' AND code = 'TRANSPORT'", String.class);
        for (String name : List.of(blogName, faqName, guideName)) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND name = ?",
                    Integer.class, name)).as("no learning topic named " + name + " yet").isZero();
            learningNames.add(name);
            ResultActions added = call(post("/api/academic/topics"), manager, Map.of("name", name, "icon", "label"));
            assertThat(added.andReturn().getResponse().getStatus()).as(name + ": " + body(added)).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND name = ?",
                    Integer.class, name)).isEqualTo(1);
            // the same name again is refused: the check still holds inside the learning list
            call(post("/api/academic/topics"), manager, Map.of("name", name, "icon", "label"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?",
                Integer.class, blogName)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM catalog_items WHERE scope = 'FAQ_TOPIC' AND code = 'LANGUAGE'",
                String.class)).isEqualTo(faqName);
        assertThat(jdbc.queryForObject("SELECT name FROM catalog_items WHERE scope = 'GUIDE_TOPIC' AND code = 'TRANSPORT'",
                String.class)).isEqualTo(guideName);
    }
}
