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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UC-M09 "Chủ đề blog" (Moderator) end to end against MySQL, in its own database {@code asvsj_topic_test} (made by
 * Flyway on the first run): the topics are one list for the whole site, so adding, renaming, hiding, reordering and
 * deleting them here cannot disturb the tests that read them in {@code asvsj_test}. Not one transaction (a delete at
 * the same moment as a post must really commit): every test puts the topics back as they were and deletes its
 * accounts, whose posts and "Chủ đề quan tâm" go with them.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_topic_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/topic-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ModeratorTopicFlowTest {

    private static final String API = "/api/moderator/blog-topics";
    private static final String CSRF = "test-csrf-token";
    private static final String SCAM = BlogWriteRepository.SCAM_WARNING_TOPIC;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    /** A topic row as it was before the test. */
    private record Row(long id, String name, int sortOrder, boolean active) {
    }

    private final List<Long> users = new ArrayList<>();
    private final Map<Long, String> roles = new HashMap<>();
    private List<Row> before;
    private String token;
    private long moderator;
    private long member;
    private long author;

    @BeforeEach
    void setUp() {
        before = jdbc.query("SELECT id, name, sort_order, is_active FROM catalog_items WHERE scope = 'BLOG_TOPIC'",
                (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getBoolean(4)));
        token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        moderator = user("MODERATOR", "ACTIVE");
        member = user("USER", "ACTIVE");
        author = user("USER", "ACTIVE");
    }

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);            // posts, links and interests go with them
        }
        List<Long> kept = before.stream().map(Row::id).toList();
        for (Long id : jdbc.queryForList("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC'", Long.class)) {
            if (!kept.contains(id)) {
                jdbc.update("DELETE FROM content_links WHERE topic_id = ?", id);
                jdbc.update("DELETE FROM interactions WHERE topic_id = ? AND kind = 'INTEREST'", id);
                jdbc.update("DELETE FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", id);
            }
        }
        for (Row row : before) {
            jdbc.update("UPDATE catalog_items SET name = ?, sort_order = ?, is_active = ? WHERE scope = 'BLOG_TOPIC' AND id = ?",
                    row.name(), row.sortOrder(), row.active(), row.id());
        }
    }

    // ---------------------------------------------------------------- helpers

    /** An account 60 days old (no new-account limit on posts). */
    private long user(String role, String status) {
        String email = "topic-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, ?, ?, ?, TRUE, ?)""", email, "Topic " + role.toLowerCase(), role, status,
                Timestamp.from(Instant.now().minus(Duration.ofDays(60))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        roles.put(id, role);
        return id;
    }

    private MockHttpSession session(long userId) {
        String role = roles.get(userId);
        AppUserPrincipal principal = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Topic", role,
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

    private ResultActions call(MockHttpServletRequestBuilder request, Long userId) throws Exception {
        return call(request, userId, null);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String name(String base) {
        return base + " " + token;
    }

    /** "Thêm" through the API; returns the new topic's id. */
    private long addTopic(String name) throws Exception {
        String body = body(call(post(API), moderator, Map.of("name", name)).andExpect(status().isOk()));
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private long topicId(String name) {
        return jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?", Long.class, name);
    }

    private long otherId() {
        return jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_other", Long.class);
    }

    /** A post ({@code POST}) or question ({@code QA}) written straight into the tables, with its topics. */
    private long blog(long authorId, String type, String status, Instant createdAt, String content, long... topicIds) {
        String title = "Bài " + type + " " + UUID.randomUUID();
        Timestamp at = Timestamp.from(createdAt.truncatedTo(ChronoUnit.SECONDS));
        jdbc.update("""
                INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", authorId, type, title, content, status, at, at);
        long id = jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
        for (long topic : topicIds) {
            jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", id, topic);
        }
        return id;
    }

    private long blog(String type, String status, long... topicIds) {
        return blog(author, type, status, Instant.now(), "Nội dung chia sẻ kinh nghiệm.", topicIds);
    }

    private List<Long> topicsOf(long blogId) {
        return jdbc.queryForList("SELECT topic_id FROM content_links WHERE blog_id = ? AND topic_id IS NOT NULL ORDER BY topic_id",
                Long.class, blogId);
    }

    private void choose(long userId, long... topicIds) {
        for (long topic : topicIds) {
            jdbc.update("INSERT INTO interactions (user_id, topic_id, kind) VALUES (?, ?, 'INTEREST')", userId, topic);
        }
    }

    private int logs(String action, long targetId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs WHERE action = ? AND target_type = 'BLOG_TOPIC' AND target_id = ?
                AND actor_id = ?""", Integer.class, action, targetId, moderator);
    }

    /** The topic names of the board, in its order. */
    private List<String> boardNames() throws Exception {
        return JsonPath.read(body(call(get(API), moderator).andExpect(status().isOk())), "$.data.topics[*].name");
    }

    private List<String> composeNames() throws Exception {
        return JsonPath.read(body(call(get("/api/blogs/compose"), member).andExpect(status().isOk())),
                "$.data.topics[*].name");
    }

    private Map<String, Object> newPost(String title, long... topicIds) {
        List<Long> ids = new ArrayList<>();
        for (long id : topicIds) {
            ids.add(id);
        }
        return Map.of("title", title, "content", "Mình chia sẻ kinh nghiệm thuê nhà ở Tokyo cho các bạn mới sang.",
                "topicIds", ids, "placeIds", List.of(), "externalPlaceIds", List.of());
    }

    // ---------------------------------------------------------------- who

    @Test
    void onlyModeratorsReachThePageAndTheApi() throws Exception {
        long admin = user("ADMIN", "ACTIVE");
        long academic = user("ACADEMIC_MANAGER", "ACTIVE");
        call(get(API), null).andExpect(status().isUnauthorized());
        for (long other : List.of(member, admin, academic)) {
            call(get(API), other).andExpect(status().isForbidden());
            call(post(API), other, Map.of("name", name("Không được"))).andExpect(status().isForbidden());
            call(delete(API + "/" + topicId("Nhà ở")), other).andExpect(status().isForbidden());
        }
        call(get(API), moderator).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?", Integer.class,
                name("Không được"))).isZero();

        // The page: the Moderator's own address; guests sign in, other roles go to their own home
        call(get("/moderator/topics"), moderator).andExpect(status().isOk())
                .andExpect(forwardedUrl("/pages/moderator/topics.html"));
        call(get("/moderator/topics"), null).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
        call(get("/moderator/topics"), member).andExpect(status().is3xxRedirection());
        call(get("/pages/moderator/topics.html"), moderator).andExpect(status().isMovedPermanently())
                .andExpect(redirectedUrl("/moderator/topics"));
    }

    // ---------------------------------------------------------------- list (UC-M09 steps 1–2)

    @Test
    void theListShowsEveryTopicInTheMembersOrderWithItsNumbers() throws Exception {
        long topic = addTopic(name("Thể thao"));
        long housing = topicId("Nhà ở");
        blog("POST", "PUBLISHED", topic, housing);
        blog("POST", "PROCESSING", topic);
        blog("QA", "PUBLISHED", topic);
        blog("QA", "HIDDEN", topic);
        long locked = user("USER", "LOCKED");
        blog(locked, "POST", "PUBLISHED", Instant.now(), "Bài của tài khoản bị khóa.", topic);
        choose(member, topic);
        choose(locked, topic);                       // a locked account does not count

        String body = body(call(get(API), moderator).andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(body, "$.data.nameMax")).isEqualTo(60);
        assertThat((Integer) JsonPath.read(body, "$.data.topicsPerPost")).isEqualTo(3);
        // The members' order, "Khác" last
        List<String> names = JsonPath.read(body, "$.data.topics[*].name");
        assertThat(names).isEqualTo(jdbc.queryForList(
                "SELECT name FROM catalog_items WHERE scope = 'BLOG_TOPIC' ORDER BY is_other, sort_order, name, id", String.class));
        assertThat(names.get(names.size() - 1)).isEqualTo("Khác");
        assertThat((List<Boolean>) JsonPath.read(body, "$.data.topics[-1:].other")).containsExactly(true);
        assertThat((List<String>) JsonPath.read(body, "$.data.topics[-1:].locked"))
                .containsExactly(ModeratorTopicService.LOCKED_OTHER);

        String row = "$.data.topics[?(@.id == " + topic + ")]";
        assertThat((List<Integer>) JsonPath.read(body, row + ".posts")).containsExactly(1);
        assertThat((List<Integer>) JsonPath.read(body, row + ".questions")).containsExactly(1);
        assertThat((List<Integer>) JsonPath.read(body, row + ".linked")).containsExactly(5);
        assertThat((List<Integer>) JsonPath.read(body, row + ".members")).containsExactly(1);
        assertThat((List<Boolean>) JsonPath.read(body, row + ".active")).containsExactly(true);
        assertThat((List<Object>) JsonPath.read(body, row + ".locked")).containsExactly((Object) null);
        assertThat((List<List<String>>) JsonPath.read(body, row + ".usedBy")).containsExactly(List.of());
        // "Cảnh báo lừa đảo" is kept for the Map's "!"; "Nhà ở" is found by name by "Dành cho bạn" and the quests
        assertThat((List<String>) JsonPath.read(body, "$.data.topics[?(@.name == '" + SCAM + "')].locked"))
                .containsExactly(ModeratorTopicService.LOCKED_SCAM);
        assertThat((List<List<String>>) JsonPath.read(body, "$.data.topics[?(@.name == 'Nhà ở')].usedBy"))
                .containsExactly(List.of(ModeratorTopicService.USED_STAGE, ModeratorTopicService.USED_QUEST));
    }

    // ---------------------------------------------------------------- add (steps 3–4, AF2)

    @Test
    void addingTidiesAndChecksTheNameAndOffersTheTopicAtOnce() throws Exception {
        String sport = name("Thể thao");
        String body = body(call(post(API), moderator, Map.of("name", "  " + sport.replace(" ", " \t ") + "​ "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã thêm chủ đề “" + sport + "”."))
                .andExpect(jsonPath("$.data.name").value(sport))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.changed").value(true)));
        long id = ((Number) JsonPath.read(body, "$.data.id")).longValue();
        // Last before "Khác", shown at once wherever Members choose or filter topics
        Integer maxOther = jdbc.queryForObject(
                "SELECT MAX(sort_order) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND NOT is_other AND id <> ?", Integer.class, id);
        assertThat(jdbc.queryForObject("SELECT sort_order FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", Integer.class, id))
                .isEqualTo(maxOther + 1);
        List<String> compose = composeNames();
        assertThat(compose.subList(compose.size() - 2, compose.size())).containsExactly(sport, "Khác");
        call(get("/api/blogs/overview"), null).andExpect(jsonPath("$.data.topics[*].name", hasItem(sport)));
        call(get("/api/me/interests"), member).andExpect(jsonPath("$.data.topics[*].name", hasItem(sport)));
        assertThat(logs("BLOG_TOPIC_CREATED", id)).isEqualTo(1);

        // AF2: empty, no letter, too long, already there (accents, case, spaces and signs ignored)
        for (Object empty : new Object[] {"", "   ", " 　"}) {
            call(post(API), moderator, Map.of("name", empty)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.EMPTY))
                    .andExpect(jsonPath("$.data.name").value(ModeratorTopicService.EMPTY));
        }
        call(post(API), moderator, Map.of()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.EMPTY));
        call(post(API), moderator, null).andExpect(status().isBadRequest());
        call(post(API), moderator, Map.of("name", "!!! ???")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.NO_LETTER));
        call(post(API), moderator, Map.of("name", "a".repeat(61))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.TOO_LONG));
        for (String same : List.of(sport.toUpperCase(), "the thao " + token, "Thể-thao" + token, "Khac", "nha o")) {
            call(post(API), moderator, Map.of("name", same)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.DUPLICATE))
                    .andExpect(jsonPath("$.data.name").value(ModeratorTopicService.DUPLICATE));
        }
        // 60 characters fit (an emoji counts as one, as in the VARCHAR(60) column)
        String sixty = "🍜" + "b".repeat(51) + token;
        call(post(API), moderator, Map.of("name", sixty)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(name) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?", Integer.class, sixty))
                .isEqualTo(60);

        // A hidden topic's name: the Moderator is sent to "Hiện" instead
        call(put(API + "/" + id + "/visibility"), moderator, Map.of("active", false)).andExpect(status().isOk());
        call(post(API), moderator, Map.of("name", sport)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.DUPLICATE_HIDDEN));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name LIKE ?", Integer.class,
                "%" + token)).isEqualTo(2);
    }

    // ---------------------------------------------------------------- rename

    @Test
    void renamingKeepsThePostsAndRefusesTakenNamesAndTheLockedTopics() throws Exception {
        long food = addTopic(name("Ẩm thực"));
        long sport = addTopic(name("Thể thao"));
        long post = blog("POST", "PUBLISHED", food);

        String renamed = name("Món ngon");
        call(put(API + "/" + food), moderator, Map.of("name", renamed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã đổi tên chủ đề thành “" + renamed + "”."))
                .andExpect(jsonPath("$.data.changed").value(true));
        assertThat(topicsOf(post)).containsExactly(food);
        call(get("/api/blogs/" + post), null).andExpect(jsonPath("$.data.topics[0].name").value(renamed));
        assertThat(logs("BLOG_TOPIC_RENAMED", food)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(JSON_UNQUOTE(old_value->'$.name'), ' > ', JSON_UNQUOTE(new_value->'$.name'))
                FROM activity_logs WHERE action = 'BLOG_TOPIC_RENAMED' AND target_id = ?""", String.class, food))
                .isEqualTo(name("Ẩm thực") + " > " + renamed);

        // The same name: nothing written or logged; another case or accents of its own name is a change
        call(put(API + "/" + food), moderator, Map.of("name", "  " + renamed + " ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Không có thay đổi nào."))
                .andExpect(jsonPath("$.data.changed").value(false));
        assertThat(logs("BLOG_TOPIC_RENAMED", food)).isEqualTo(1);
        call(put(API + "/" + food), moderator, Map.of("name", renamed.toUpperCase())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true));
        assertThat(logs("BLOG_TOPIC_RENAMED", food)).isEqualTo(2);

        // Another topic's name, an empty name, a missing topic
        call(put(API + "/" + food), moderator, Map.of("name", "the thao " + token)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.name").value(ModeratorTopicService.DUPLICATE));
        call(put(API + "/" + food), moderator, Map.of("name", "Khác")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.DUPLICATE));
        call(put(API + "/" + food), moderator, Map.of("name", " ")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.EMPTY));
        call(put(API + "/999999999"), moderator, Map.of("name", name("Mới"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(ModeratorTopicService.NOT_FOUND));
        assertThat(jdbc.queryForObject("SELECT name FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", String.class, sport))
                .isEqualTo(name("Thể thao"));

        // "Khác" and "Cảnh báo lừa đảo" keep their names
        call(put(API + "/" + otherId()), moderator, Map.of("name", name("Linh tinh"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Không thể đổi tên chủ đề “Khác”. " + ModeratorTopicService.LOCKED_OTHER));
        call(put(API + "/" + topicId(SCAM)), moderator, Map.of("name", name("Lừa đảo"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Không thể đổi tên chủ đề “" + SCAM + "”. "
                        + ModeratorTopicService.LOCKED_SCAM));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name IN ('Khác', ?)", Integer.class, SCAM))
                .isEqualTo(2);
    }

    // ---------------------------------------------------------------- hide / show

    @Test
    void aHiddenTopicLeavesEveryChoiceUntilItIsShownAgain() throws Exception {
        String hiddenName = name("Thể thao");
        long topic = addTopic(hiddenName);
        long housing = topicId("Nhà ở");
        long post = blog("POST", "PUBLISHED", topic, housing);
        choose(member, topic);

        call(put(API + "/" + topic + "/visibility"), moderator, Map.of("active", false)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã ẩn chủ đề “" + hiddenName
                        + "”. Thành viên không chọn hay lọc theo chủ đề này nữa."))
                .andExpect(jsonPath("$.data.active").value(false));
        assertThat(logs("BLOG_TOPIC_HIDDEN", topic)).isEqualTo(1);
        // Not offered when writing, filtering or choosing interests; the post shows only its other topic
        assertThat(composeNames()).doesNotContain(hiddenName);
        call(get("/api/blogs/overview"), null).andExpect(jsonPath("$.data.topics[*].name", not(hasItem(hiddenName))));
        call(get("/api/me/interests"), member).andExpect(jsonPath("$.data.topics[*].name", not(hasItem(hiddenName))));
        call(get("/api/blogs/" + post), null).andExpect(jsonPath("$.data.topics[*].name", not(hasItem(hiddenName))))
                .andExpect(jsonPath("$.data.topics[*].name", hasItem("Nhà ở")));
        // A Blog link filtering by it no longer filters (BlogFeedService keeps active topics only), as for an unknown id
        call(get("/api/blogs").param("topicIds", String.valueOf(topic)), null)
                .andExpect(jsonPath("$.data.filtered").value(false));
        call(post("/api/blogs"), member, newPost("Bài chọn chủ đề ẩn " + token, topic)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.topicIds").value(BlogWriteService.TOPICS_GONE));
        call(put("/api/me/interests"), member, Map.of("topicIds", List.of(topic))).andExpect(status().isBadRequest());
        // The Moderator still sees it, with its posts; the links were kept
        String body = body(call(get(API), moderator));
        assertThat((List<Boolean>) JsonPath.read(body, "$.data.topics[?(@.id == " + topic + ")].active")).containsExactly(false);
        assertThat((List<Integer>) JsonPath.read(body, "$.data.topics[?(@.id == " + topic + ")].posts")).containsExactly(1);
        assertThat(topicsOf(post)).contains(topic);

        // Hiding again changes nothing; "Hiện" brings everything back
        call(put(API + "/" + topic + "/visibility"), moderator, Map.of("active", false)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(false));
        assertThat(logs("BLOG_TOPIC_HIDDEN", topic)).isEqualTo(1);
        call(put(API + "/" + topic + "/visibility"), moderator, Map.of("active", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã hiện lại chủ đề “" + hiddenName + "”."));
        assertThat(logs("BLOG_TOPIC_SHOWN", topic)).isEqualTo(1);
        assertThat(composeNames()).contains(hiddenName);
        call(get("/api/blogs/" + post), null).andExpect(jsonPath("$.data.topics[*].name", hasItem(hiddenName)));
        call(get("/api/me/interests"), member)
                .andExpect(jsonPath("$.data.topics[?(@.chosen == true)].name", hasItem(hiddenName)));

        // "Khác" and "Cảnh báo lừa đảo" cannot be hidden; asking to show them changes nothing; no choice → 400
        call(put(API + "/" + otherId() + "/visibility"), moderator, Map.of("active", false))
                .andExpect(status().isBadRequest());
        call(put(API + "/" + topicId(SCAM) + "/visibility"), moderator, Map.of("active", false))
                .andExpect(status().isBadRequest());
        call(put(API + "/" + otherId() + "/visibility"), moderator, Map.of("active", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(false));
        call(put(API + "/" + topic + "/visibility"), moderator, Map.of()).andExpect(status().isBadRequest());
        call(put(API + "/999999999/visibility"), moderator, Map.of("active", false)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active AND (is_other OR name = ?)",
                Integer.class, SCAM)).isEqualTo(2);
    }

    // ---------------------------------------------------------------- order

    @Test
    void reorderingSavesTheWholeOrderAndKeepsKhacLast() throws Exception {
        long hidden = addTopic(name("Ẩn"));
        call(put(API + "/" + hidden + "/visibility"), moderator, Map.of("active", false)).andExpect(status().isOk());
        String body = body(call(get(API), moderator));
        List<Number> ids = JsonPath.read(body, "$.data.topics[?(@.other == false)].id");
        List<Long> reversed = new ArrayList<>(ids.stream().map(Number::longValue).toList());
        Collections.reverse(reversed);

        call(put(API + "/order"), moderator, Map.of("topicIds", reversed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã lưu thứ tự chủ đề."));
        List<Number> after = JsonPath.read(body(call(get(API), moderator)), "$.data.topics[*].id");
        List<Long> expected = new ArrayList<>(reversed);
        expected.add(otherId());
        assertThat(after.stream().map(Number::longValue).toList()).isEqualTo(expected);
        // Members get the same order (the hidden one left out), "Khác" last
        List<String> compose = composeNames();
        assertThat(compose.get(0)).isEqualTo(jdbc.queryForObject("SELECT name FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?",
                String.class, reversed.get(1)));
        assertThat(compose.get(compose.size() - 1)).isEqualTo("Khác");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM activity_logs WHERE action = 'BLOG_TOPIC_REORDERED' AND actor_id = ?""",
                Integer.class, moderator)).isEqualTo(1);

        // The same order again changes nothing
        call(put(API + "/order"), moderator, Map.of("topicIds", reversed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Không có thay đổi nào."));
        // A list that is not exactly the topics there are: one missing, "Khác" in it, a repeat, an unknown id
        List<Long> missing = reversed.subList(1, reversed.size());
        List<Long> withOther = new ArrayList<>(reversed);
        withOther.add(otherId());
        List<Long> repeated = new ArrayList<>(missing);
        repeated.add(reversed.get(1));
        List<Long> unknown = new ArrayList<>(missing);
        unknown.add(999_999_999L);
        for (List<Long> wrong : List.of(missing, withOther, repeated, unknown, List.<Long>of())) {
            call(put(API + "/order"), moderator, Map.of("topicIds", wrong)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(ModeratorTopicService.LIST_CHANGED));
        }
        call(put(API + "/order"), moderator, Map.of()).andExpect(status().isBadRequest());
        call(put(API + "/order"), moderator, Map.of("topicIds", java.util.Arrays.asList(reversed.get(0), null)))
                .andExpect(status().isBadRequest());
        assertThat(JsonPath.<List<Number>>read(body(call(get(API), moderator)), "$.data.topics[*].id")
                .stream().map(Number::longValue).toList()).isEqualTo(expected);

        // A topic added later goes last, still before "Khác"
        String late = name("Mới thêm");
        addTopic(late);
        List<String> names = boardNames();
        assertThat(names.subList(names.size() - 2, names.size())).containsExactly(late, "Khác");
    }

    // ---------------------------------------------------------------- delete (AF1)

    @Test
    void deletingMovesItsPostsAndQuestionsToKhacAndDropsTheMembersChoice() throws Exception {
        String goneName = name("Xin việc");
        long gone = addTopic(goneName);
        long kept = addTopic(name("Thể thao"));
        long other = otherId();
        long onlyGone = blog("POST", "PUBLISHED", gone);
        long withOther = blog("POST", "PUBLISHED", gone, other);
        long withKept = blog("QA", "PUBLISHED", gone, kept);
        long removed = blog("POST", "REMOVED", gone);
        long untouched = blog("POST", "PUBLISHED", kept);
        choose(member, gone, kept);

        call(delete(API + "/" + gone), moderator).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã xóa chủ đề “" + goneName
                        + "”. 3 bài viết và 1 câu hỏi chuyển sang “Khác”."))
                .andExpect(jsonPath("$.data.posts").value(3))
                .andExpect(jsonPath("$.data.questions").value(1))
                .andExpect(jsonPath("$.data.members").value(1));
        assertThat(topicsOf(onlyGone)).containsExactly(other);
        assertThat(topicsOf(withOther)).containsExactly(other);           // once, not twice
        assertThat(topicsOf(withKept)).containsExactlyInAnyOrder(kept, other);
        assertThat(topicsOf(removed)).containsExactly(other);
        assertThat(topicsOf(untouched)).containsExactly(kept);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", Integer.class, gone)).isZero();
        assertThat(jdbc.queryForList("SELECT topic_id FROM interactions WHERE user_id = ? AND kind = 'INTEREST'",
                Long.class, member))
                .containsExactly(kept);
        String detail = body(call(get("/api/blogs/" + onlyGone), null).andExpect(status().isOk()));
        assertThat((List<String>) JsonPath.read(detail, "$.data.topics[*].name")).containsExactly("Khác");
        assertThat(boardNames()).doesNotContain(goneName);
        assertThat(composeNames()).doesNotContain(goneName);
        assertThat(logs("BLOG_TOPIC_DELETED", gone)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(JSON_UNQUOTE(old_value->'$.name'), '|', old_value->'$.posts', '|', old_value->'$.questions')
                FROM activity_logs WHERE action = 'BLOG_TOPIC_DELETED' AND target_id = ?""", String.class, gone))
                .isEqualTo(goneName + "|3|1");

        // Again, "Khác", "Cảnh báo lừa đảo"; a topic nobody used says nothing about "Khác"
        call(delete(API + "/" + gone), moderator).andExpect(status().isNotFound());
        call(delete(API + "/" + other), moderator).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Không thể xóa chủ đề “Khác”. " + ModeratorTopicService.LOCKED_OTHER));
        call(delete(API + "/" + topicId(SCAM)), moderator).andExpect(status().isBadRequest());
        String emptyName = name("Chưa dùng");
        long empty = addTopic(emptyName);
        call(delete(API + "/" + empty), moderator).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã xóa chủ đề “" + emptyName + "”."));
    }

    // ---------------------------------------------------------------- posts filed under "Khác"

    @Test
    void khacListsPublishedPostsAndQuestionsOfActiveAccountsNewestFirst() throws Exception {
        long other = otherId();
        long housing = topicId("Nhà ở");
        Instant future = Instant.now().plus(Duration.ofDays(2));      // newer than any sample post
        long older = blog(author, "POST", "PUBLISHED", future, "Ngắn gọn.", other);
        long newer = blog(author, "QA", "PUBLISHED", future.plus(Duration.ofHours(1)),
                "Câu   hỏi\n\ndài " + "x".repeat(300), other, housing);
        long waiting = blog(author, "POST", "PROCESSING", future.plus(Duration.ofHours(2)), "Đang quét.", other);
        long locked = user("USER", "LOCKED");
        long hiddenAuthor = blog(locked, "POST", "PUBLISHED", future.plus(Duration.ofHours(3)), "Bị khóa.", other);

        String body = body(call(get(API + "/other-posts"), moderator).andExpect(status().isOk()));
        List<Number> ids = JsonPath.read(body, "$.data.items[*].id");
        assertThat(ids.stream().map(Number::longValue).toList()).startsWith(newer, older)
                .doesNotContain(waiting, hiddenAuthor);
        assertThat((Integer) JsonPath.read(body, "$.data.size")).isEqualTo(10);
        assertThat(((Number) JsonPath.read(body, "$.data.total")).longValue()).isGreaterThanOrEqualTo(2);
        assertThat((String) JsonPath.read(body, "$.data.items[0].kind")).isEqualTo("QA");
        assertThat((String) JsonPath.read(body, "$.data.items[0].authorName")).isEqualTo("Topic user");
        assertThat((List<String>) JsonPath.read(body, "$.data.items[0].topics")).containsExactly("Nhà ở");
        String excerpt = JsonPath.read(body, "$.data.items[0].excerpt");
        assertThat(excerpt).startsWith("Câu hỏi dài xxx").endsWith("…").hasSize(ModeratorTopicService.EXCERPT + 1);
        assertThat((String) JsonPath.read(body, "$.data.items[1].excerpt")).isEqualTo("Ngắn gọn.");

        // Pages are kept within 0–199; other roles cannot read it
        call(get(API + "/other-posts").param("page", "-5"), moderator).andExpect(jsonPath("$.data.page").value(0));
        call(get(API + "/other-posts").param("page", "100000"), moderator).andExpect(jsonPath("$.data.page").value(199))
                .andExpect(jsonPath("$.data.items.length()").value(0));
        call(get(API + "/other-posts"), member).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- at the same moment

    /**
     * A Moderator deletes a topic while a Member saves a post with it and another chooses it in "Chủ đề quan tâm": the
     * delete always succeeds, the others either come first (and their link moves to "Khác") or are told the topic is
     * gone; never a 500 or a link left pointing at nothing.
     */
    @Test
    void aDeleteAtTheSameMomentAsAPostOrAnInterestSaveNeverFails() throws Exception {
        long reader = user("USER", "ACTIVE");
        long other = otherId();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int round = 0; round < 6; round++) {
                long topic = addTopic(name("Đua " + round));
                String title = "Bài đua " + round + " " + token;
                CountDownLatch start = new CountDownLatch(1);
                Future<MvcResult> deleting = pool.submit(() -> {
                    start.await();
                    return call(delete(API + "/" + topic), moderator).andReturn();
                });
                Future<MvcResult> writing = pool.submit(() -> {
                    start.await();
                    return call(post("/api/blogs"), member, newPost(title, topic)).andReturn();
                });
                Future<MvcResult> choosing = pool.submit(() -> {
                    start.await();
                    return call(put("/api/me/interests"), reader, Map.of("topicIds", List.of(topic))).andReturn();
                });
                start.countDown();
                assertThat(deleting.get(60, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
                MvcResult written = writing.get(60, TimeUnit.SECONDS);
                int writeStatus = written.getResponse().getStatus();
                assertThat(writeStatus).as(written.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .isIn(200, 400);
                if (writeStatus == 200) {
                    long blogId = ((Number) JsonPath.read(written.getResponse().getContentAsString(StandardCharsets.UTF_8),
                            "$.data.id")).longValue();
                    assertThat(topicsOf(blogId)).containsExactly(other);
                } else {
                    assertThat(JsonPath.<String>read(written.getResponse().getContentAsString(StandardCharsets.UTF_8),
                            "$.data.topicIds")).isEqualTo(BlogWriteService.TOPICS_GONE);
                }
                MvcResult chosen = choosing.get(60, TimeUnit.SECONDS);
                assertThat(chosen.getResponse().getStatus())
                        .as(chosen.getResponse().getContentAsString(StandardCharsets.UTF_8)).isIn(200, 400);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_links WHERE topic_id = ?",
                        Integer.class, topic)).isZero();
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE topic_id = ? AND kind = 'INTEREST'",
                        Integer.class, topic)).isZero();
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", Integer.class, topic))
                        .isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Two Moderators add the same name (written differently) at the same moment: one topic, one "Chủ đề này đã có.". */
    @Test
    void twoModeratorsAddingTheSameNameAtOnceMakeOneTopic() throws Exception {
        long second = user("MODERATOR", "ACTIVE");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 4; round++) {
                String base = "Đồng thời " + round + " " + token;
                CountDownLatch start = new CountDownLatch(1);
                Future<Integer> a = pool.submit(() -> {
                    start.await();
                    return call(post(API), moderator, Map.of("name", base)).andReturn().getResponse().getStatus();
                });
                Future<Integer> b = pool.submit(() -> {
                    start.await();
                    return call(post(API), second, Map.of("name", base.toUpperCase().replace("Đ", "D")))
                            .andReturn().getResponse().getStatus();
                });
                start.countDown();
                List<Integer> statuses = new ArrayList<>(List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS)));
                Collections.sort(statuses);
                assertThat(statuses).containsExactly(200, 400);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name LIKE ?", Integer.class,
                        "%ng th%i " + round + " " + token)).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- one catalogue, several lists (V41)

    /**
     * The blog topics share {@code catalog_items} with the learning, FAQ and guide lists: a blog topic may carry the name
     * of a learning topic (only blog topics must differ from each other), and the Moderator's list never shows it.
     */
    @Test
    void aBlogTopicMayCarryTheNameOfALearningTopic() throws Exception {
        String shared = name("Đi tàu chung");
        String code = "k7" + token;
        jdbc.update("INSERT INTO catalog_items (scope, code, name, icon) VALUES ('LEARNING_TOPIC', ?, ?, 'train')",
                code, shared);
        try {
            assertThat(boardNames()).doesNotContain(shared);
            long topic = addTopic(shared);
            assertThat(jdbc.queryForObject("SELECT scope FROM catalog_items WHERE id = ?", String.class, topic))
                    .isEqualTo("BLOG_TOPIC");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE name = ?", Integer.class, shared))
                    .isEqualTo(2);
            call(post(API), moderator, Map.of("name", shared)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Chủ đề này đã có."));
        } finally {
            jdbc.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND code = ?", code);
        }
    }

    /**
     * A Moderator deletes a blog topic while the Academic Manager adds a learning topic: each locks its own list only
     * (through uq_catalog_scope_code), so both answer 200 every round and neither waits until a lock timeout.
     */
    @Test
    void aBlogTopicDeleteAndALearningTopicAddAtTheSameMomentBothSucceed() throws Exception {
        long manager = user("ACADEMIC_MANAGER", "ACTIVE");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 6; round++) {
                long topic = addTopic(name("Song song " + round));
                String learning = "Chủ đề học " + round + " " + token;
                CountDownLatch start = new CountDownLatch(1);
                Future<MvcResult> deleting = pool.submit(() -> {
                    start.await();
                    return call(delete(API + "/" + topic), moderator).andReturn();
                });
                Future<MvcResult> adding = pool.submit(() -> {
                    start.await();
                    return call(post("/api/academic/topics"), manager, Map.of("name", learning, "icon", "train"))
                            .andReturn();
                });
                start.countDown();
                MvcResult deleted = deleting.get(60, TimeUnit.SECONDS);
                MvcResult added = adding.get(60, TimeUnit.SECONDS);
                assertThat(deleted.getResponse().getStatus())
                        .as(deleted.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
                assertThat(added.getResponse().getStatus())
                        .as(added.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?",
                        Integer.class, topic)).isZero();
                assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND name = ?",
                        Integer.class, learning)).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM catalog_items WHERE scope = 'LEARNING_TOPIC' AND name LIKE ?",
                    "Chủ đề học % " + token);
        }
    }
}
