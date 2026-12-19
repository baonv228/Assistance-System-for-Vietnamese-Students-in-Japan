package com.sep490.vsa.feature.blog;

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
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K7, independent tester (test-2): since V41 a blog topic is a {@code catalog_items} row of scope BLOG_TOPIC, and
 * the FAQ topics, guide topics, guide stages and learning topics are rows of the same table with ids of the same kind.
 * No foreign key keeps the lists apart (README 4.8: the scope is checked by the SQL), so every place that takes a blog
 * topic id must answer an id of another list as it answers an id that does not exist, and leave that row alone:
 * <ul>
 *   <li>"Chủ đề blog" (UC-M09): rename, hide/show and delete answer 404 {@link ModeratorTopicService#NOT_FOUND}, a new
 *   order holding such an id answers 409 {@link ModeratorTopicService#LIST_CHANGED}; the row of the other list keeps
 *   its name, order and visibility, and nothing is logged as a blog topic change; the board lists blog topics only;</li>
 *   <li>the Blog and Hỏi-Đáp filters ({@code topicIds}) ignore it like an unknown id; the topic lists of the Blog and
 *   Hỏi-Đáp overviews and of "Viết bài" hold blog topics only;</li>
 *   <li>"Chủ đề quan tâm" refuses it (400 {@code NOT_OFFERED}) and stores nothing (InterestFlowTest covers a learning
 *   topic; this covers the FAQ topics, guide topics and guide stages too).</li>
 * </ul>
 * Runs in {@code asvsj_topic_test} with the properties of {@link ModeratorTopicFlowTest} (one Spring context for both):
 * should a request change a row of another list after all, {@link #cleanUp} puts every catalogue row back.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_topic_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/topic-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K7BlogTopicScopeTester2FlowTest {

    private static final String API = "/api/moderator/blog-topics";
    private static final String CSRF = "test-csrf-token";
    private static final List<String> OTHER_LISTS = List.of("FAQ_TOPIC", "GUIDE_TOPIC", "GUIDE_STAGE", "LEARNING_TOPIC");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    /** A catalogue row as it was before the test. */
    private record Row(long id, String scope, String code, String name, String icon, int sortOrder, boolean active,
                       boolean other) {
    }

    private final List<Long> users = new ArrayList<>();
    private final Map<Long, String> roles = new HashMap<>();
    private Map<Long, Row> before;
    private String token;
    private long moderator;
    private long member;
    /** The learning topic this test adds when the database has none (the sample content is not always loaded). */
    private Long addedLearningTopic;

    @BeforeEach
    void setUp() {
        token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        if (count("SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC'") == 0) {
            jdbc.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', ?, ?, 'label')",
                    "k7t2" + token, "K7T2 học " + token);
            addedLearningTopic = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?",
                    Long.class, "k7t2" + token);
        }
        before = rows();
        moderator = user("MODERATOR");
        member = user("USER");
    }

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        Map<Long, Row> now = rows();
        for (Row row : before.values()) {
            if (!now.containsKey(row.id())) {
                jdbc.update("""
                        INSERT INTO catalog_items (id, scope, code, name, icon, sort_order, is_active, is_other)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", row.id(), row.scope(), row.code(), row.name(), row.icon(),
                        row.sortOrder(), row.active(), row.other());
            } else if (!now.get(row.id()).equals(row)) {
                jdbc.update("UPDATE catalog_items SET name = ?, icon = ?, sort_order = ?, is_active = ? WHERE id = ?",
                        row.name(), row.icon(), row.sortOrder(), row.active(), row.id());
            }
        }
        if (addedLearningTopic != null) {
            jdbc.update("DELETE FROM content_links WHERE topic_id = ?", addedLearningTopic);
            jdbc.update("DELETE FROM catalog_items WHERE id = ? AND scope = 'LEARNING_TOPIC'", addedLearningTopic);
        }
    }

    // ---------------------------------------------------------------- helpers

    private Map<Long, Row> rows() {
        Map<Long, Row> out = new LinkedHashMap<>();
        jdbc.query("SELECT id, scope, code, name, icon, sort_order, is_active, is_other FROM catalog_items ORDER BY id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getLong(1), new Row(rs.getLong(1),
                        rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6),
                        rs.getBoolean(7), rs.getBoolean(8))));
        return out;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** An account 60 days old. */
    private long user(String role) {
        String email = "k7t2-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, ?, ?, 'ACTIVE', TRUE, ?)""", email, "K7T2 " + role.toLowerCase(), role,
                Timestamp.from(Instant.now().minus(Duration.ofDays(60))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        roles.put(id, role);
        return id;
    }

    private MockHttpSession session(long userId) {
        String role = roles.get(userId);
        AppUserPrincipal principal = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K7T2", role,
                "USER".equals(role) ? "/" : "/moderator");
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

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** The first row of a list (lowest id), as it was before the test. */
    private Row firstOf(String scope) {
        return before.values().stream().filter(r -> r.scope().equals(scope)).findFirst()
                .orElseThrow(() -> new IllegalStateException("no catalogue row of scope " + scope));
    }

    private List<Long> blogTopicIds() {
        return jdbc.queryForList("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' ORDER BY id", Long.class);
    }

    private static List<Long> ids(String body, String path) {
        List<Number> numbers = JsonPath.read(body, path);
        return numbers.stream().map(Number::longValue).sorted().toList();
    }

    private int blogTopicLogs(long targetId) {
        return count("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'BLOG_TOPIC' AND target_id = ? AND actor_id = ?",
                targetId, moderator);
    }

    // ---------------------------------------------------------------- "Chủ đề blog"

    @Test
    void theModeratorsTopicActionsAnswerAnIdOfAnotherListAsOneThatDoesNotExist() throws Exception {
        // the board: blog topics only
        String board = body(call(get(API), moderator, null).andExpect(status().isOk()));
        assertThat(ids(board, "$.data.topics[*].id")).isEqualTo(blogTopicIds());

        List<Long> movable = jdbc.queryForList(
                "SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND NOT is_other ORDER BY sort_order, id", Long.class);
        for (String scope : OTHER_LISTS) {
            Row row = firstOf(scope);
            long id = row.id();

            call(put(API + "/" + id), moderator, Map.of("name", "K7T2 đổi tên " + token))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.NOT_FOUND));
            call(put(API + "/" + id + "/visibility"), moderator, Map.of("active", !row.active()))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.NOT_FOUND));
            call(delete(API + "/" + id), moderator, null)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.NOT_FOUND));

            // a new order naming it: added to the blog topics, or in place of one of them
            List<Long> plus = new ArrayList<>(movable);
            plus.add(id);
            call(put(API + "/order"), moderator, Map.of("topicIds", plus))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.LIST_CHANGED));
            List<Long> swapped = new ArrayList<>(movable);
            swapped.set(swapped.size() - 1, id);
            call(put(API + "/order"), moderator, Map.of("topicIds", swapped))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.LIST_CHANGED));

            assertThat(rows().get(id)).as("the %s row after the Moderator's requests", scope).isEqualTo(row);
            assertThat(blogTopicLogs(id)).as("activity log rows on %s id %d", scope, id).isZero();
        }
        // and the blog topics themselves were not touched by the refused orders
        assertThat(rows().values().stream().filter(r -> r.scope().equals("BLOG_TOPIC")).toList())
                .isEqualTo(before.values().stream().filter(r -> r.scope().equals("BLOG_TOPIC")).toList());
        // control: the same order without the other list's id is taken, so the 409s above came from that id
        call(put(API + "/order"), moderator, Map.of("topicIds", movable)).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- Blog, Hỏi-Đáp, "Chủ đề quan tâm"

    @Test
    void theTopicFiltersAndListsOfTheBlogAndHoiDapKnowBlogTopicsOnly() throws Exception {
        List<Long> blogTopics = blogTopicIds();
        List<Long> active = jdbc.queryForList(
                "SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active ORDER BY id", Long.class);
        // a published post and question on a blog topic, so the totals below are never 0 (a filter that took the
        // other list's id as a topic would then find none); they go with their author in cleanUp
        long topic = jdbc.queryForObject("""
                SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND NOT is_other""", Long.class);
        for (String type : List.of("POST", "QA")) {
            String title = "K7T2 " + type + " " + token;
            jdbc.update("""
                    INSERT INTO blogs (author_id, blog_type, title, content, status) VALUES (?, ?, ?, ?, 'PUBLISHED')""",
                    member, type, title, "Nội dung kiểm thử K7 lần hai.");
            long blog = jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
            jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", blog, topic);
        }
        String onTopic = body(call(get("/api/blogs").param("topicIds", String.valueOf(topic)), null, null)
                .andExpect(status().isOk()));
        assertThat(((Number) JsonPath.read(onTopic, "$.data.totalItems")).longValue()).isPositive();

        long allPosts = ((Number) JsonPath.read(body(call(get("/api/blogs"), null, null).andExpect(status().isOk())),
                "$.data.totalItems")).longValue();
        long allQuestions = ((Number) JsonPath.read(body(call(get("/api/questions"), null, null)
                .andExpect(status().isOk())), "$.data.totalItems")).longValue();
        assertThat(allPosts).isPositive();
        assertThat(allQuestions).isPositive();
        for (String scope : OTHER_LISTS) {
            long id = firstOf(scope).id();
            String posts = body(call(get("/api/blogs").param("topicIds", String.valueOf(id)), null, null)
                    .andExpect(status().isOk()));
            assertThat(((Number) JsonPath.read(posts, "$.data.totalItems")).longValue())
                    .as("/api/blogs?topicIds=<%s id> is read as no filter, like an unknown id", scope).isEqualTo(allPosts);
            String questions = body(call(get("/api/questions").param("topicIds", String.valueOf(id)), null, null)
                    .andExpect(status().isOk()));
            assertThat(((Number) JsonPath.read(questions, "$.data.totalItems")).longValue())
                    .as("/api/questions?topicIds=<%s id>", scope).isEqualTo(allQuestions);
        }

        // the topic lists offered to filter and to write
        assertThat(ids(body(call(get("/api/blogs/overview"), null, null).andExpect(status().isOk())), "$.data.topics[*].id"))
                .isEqualTo(active);
        assertThat(ids(body(call(get("/api/questions/overview"), null, null).andExpect(status().isOk())),
                "$.data.topics[*].id")).isEqualTo(active);
        assertThat(ids(body(call(get("/api/blogs/compose"), member, null).andExpect(status().isOk())),
                "$.data.topics[*].id")).isSubsetOf(blogTopics);
    }

    @Test
    void chuDeQuanTamRefusesATopicOfEveryOtherList() throws Exception {
        long offered = jdbc.queryForObject("""
                SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND NOT is_other""", Long.class);
        for (String scope : OTHER_LISTS) {
            long id = firstOf(scope).id();
            call(put("/api/me/interests"), member, Map.of("topicIds", List.of(id)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Có chủ đề không còn để chọn. Hãy tải lại trang rồi chọn lại."));
            call(put("/api/me/interests"), member, Map.of("topicIds", List.of(offered, id)))
                    .andExpect(status().isBadRequest());
            assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'INTEREST'", member))
                    .as("interests stored after a %s id", scope).isZero();
        }
        // the same request with the blog topic alone is taken (the refusals above were about the other list)
        call(put("/api/me/interests"), member, Map.of("topicIds", List.of(offered))).andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT topic_id FROM interactions WHERE user_id = ? AND kind = 'INTEREST'",
                Long.class, member))
                .containsExactly(offered);
    }
}
