package com.sep490.vsa.common.usage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.sep490.vsa.common.usage.UsageCounters.ASSISTANT_QUESTIONS;
import static com.sep490.vsa.common.usage.UsageCounters.DAY;
import static com.sep490.vsa.common.usage.UsageCounters.PINS;
import static com.sep490.vsa.common.usage.UsageCounters.POSTS;
import static com.sep490.vsa.common.usage.UsageCounters.VIDEOS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Block K6, independent tester: the paths of {@code usage_counters} that {@link UsageCountersFlowTest} leaves out.
 * The profile's "today" numbers, an event review counted with the posts, and the lock paths of the member's DAY row
 * that a post shares with a comment, a chat message and "Xóa tài khoản", plus a chat message against an assistant
 * question. Same database and context as {@link UsageCountersFlowTest} ({@code asvsj_k6_test_20261217}); every test
 * makes its own members, so nothing else is touched.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_k6_test_20261217?createDatabaseIfNotExist=true"
                + "&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=8",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class UsageCountersTesterFlowTest {

    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    private static final String CSRF = "test-csrf-token";
    private static final String INSERT = """
            INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES (?, ?, ?, ?, ?)""";
    private static final int ROUNDS = 12;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    /** The assistant's search and model: no index is built and no test reaches Gemini. */
    @MockBean
    private HybridRetriever retriever;
    @MockBean
    private AssistantLlm llm;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private String tag;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        when(retriever.retrieve(anyString(), anyInt())).thenReturn(RetrievalResult.empty());
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(10, TimeUnit.SECONDS);
    }

    // ================================================================ reads

    /** "Tôi" reads today's POSTS / PINS / VIDEOS (0 when missing, never making a row); other days and counters not. */
    @Test
    void theProfileShowsTodaysPostsPinsAndVideosOnly() throws Exception {
        long u = member(1);
        JsonNode empty = data(call(get("/api/me/profile"), u, null)).path("today");
        assertThat(List.of(empty.path("posts").asInt(-1), empty.path("pins").asInt(-1), empty.path("videos").asInt(-1)))
                .containsExactly(0, 0, 0);
        assertThat(rows(u)).as("a read makes no row").isZero();

        Date today = Date.valueOf(today());
        Date yesterday = Date.valueOf(today().minusDays(1));
        jdbc.update(INSERT, today, u, u, DAY, 0);
        jdbc.update(INSERT, today, u, u, POSTS, 2);
        jdbc.update(INSERT, today, u, u, PINS, 1);
        jdbc.update(INSERT, today, u, u, VIDEOS, 1);
        jdbc.update(INSERT, today, u, u, ASSISTANT_QUESTIONS, 7);
        jdbc.update(INSERT, yesterday, u, u, POSTS, 3);
        jdbc.update(INSERT, yesterday, u, u, PINS, 2);
        JsonNode counted = data(call(get("/api/me/profile"), u, null)).path("today");
        assertThat(counted.path("posts").asInt()).isEqualTo(2);
        assertThat(counted.path("pins").asInt()).isEqualTo(1);
        assertThat(counted.path("videos").asInt()).isEqualTo(1);
        assertThat(counted.path("maxPosts").asInt()).isEqualTo(setting("posts_per_day", 3));
        assertThat(counted.path("maxPins").asInt()).isEqualTo(setting("pins_per_day", 2));
        assertThat(counted.path("maxVideos").asInt()).isEqualTo(setting("videos_per_day", 1));
        assertThat(rows(u)).isEqualTo(7);
    }

    // ================================================================ event reviews

    /**
     * An event review of a new account counts in POSTS with the posts (README 4.13, EventReviewService): at the limit it
     * is refused (429, nothing written, counter unchanged); one below, it goes through and the form shows the number.
     */
    @Test
    void anEventReviewCountsAsAPostOfTheDay() throws Exception {
        long u = member(1);
        long event = event(member(30));
        int limit = setting("posts_per_day", 3);
        jdbc.update(INSERT, Date.valueOf(today()), u, u, POSTS, limit);
        String review = "{\"rating\":5,\"content\":\"Lễ hội vui, đồ ăn ngon và rẻ.\"}";

        MockHttpServletResponse refused = call(post("/api/events/" + event + "/reviews"), u, review);
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(reviewsBy(u)).isZero();
        assertThat(amount(u, today(), POSTS)).isEqualTo(limit);

        jdbc.update("UPDATE usage_counters SET amount = ? WHERE usage_date = ? AND owner_key = ? AND counter = 'POSTS'",
                limit - 1, Date.valueOf(today()), u);
        assertThat(call(post("/api/events/" + event + "/reviews"), u, review).getStatus()).isEqualTo(200);
        assertThat(reviewsBy(u)).isEqualTo(1);
        assertThat(amount(u, today(), POSTS)).isEqualTo(limit);
        assertThat(amount(u, today(), VIDEOS)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter = 'DAY'""",
                Integer.class, Date.valueOf(today()), u)).isEqualTo(1);
        JsonNode quota = data(call(get("/api/events/" + event + "/review-form"), u, null)).path("quota");
        assertThat(quota.path("postsUsed").asInt()).isEqualTo(limit);
    }

    // ================================================================ lock paths of the DAY row

    /**
     * A comment (post row, then DAY) and a new post (DAY with its counters, then the users row for points) of one new
     * member at the same moment, on the member's first DAY row of the day: both always go through, no deadlock.
     */
    @Test
    void aCommentAndAPostOfOneNewMemberSentTogetherNeverDeadlock() throws Exception {
        long writer = member(30);
        long target = publishedPost(writer);
        long topic = topic();
        for (int i = 0; i < ROUNDS; i++) {
            int round = i;
            long u = member(1);
            List<Integer> statuses = together(
                    () -> status(post("/api/blogs/" + target + "/comments"), u,
                            "{\"content\":\"Cảm ơn bạn đã chia sẻ kinh nghiệm " + round + ".\",\"parentId\":null}"),
                    () -> status(post("/api/blogs"), u, newPost(topic, round)));
            assertThat(statuses).as("round %s", round).containsExactly(200, 200);
            assertThat(amount(u, today(), POSTS)).as("round %s", round).isEqualTo(1);
            assertThat(amount(u, today(), DAY)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments WHERE author_id = ? AND blog_id = ?",
                    Integer.class, u, target)).isEqualTo(1);
        }
    }

    /** A chat message (DAY, then the conversation) and a new post of one new member together: never a deadlock. */
    @Test
    void aChatMessageAndAPostOfOneNewMemberSentTogetherNeverDeadlock() throws Exception {
        long topic = topic();
        for (int i = 0; i < ROUNDS; i++) {
            int round = i;
            long u = member(1);
            long peer = member(30);
            List<Integer> statuses = together(
                    () -> status(post("/api/me/chats/with/" + peer + "/messages"), u,
                            "{\"content\":\"Chào bạn, mình muốn hỏi về nhà trọ gần ga " + round + ".\"}"),
                    () -> status(post("/api/blogs"), u, newPost(topic, round)));
            assertThat(statuses).as("round %s", round).containsExactly(200, 200);
            assertThat(amount(u, today(), POSTS)).as("round %s", round).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE sender_id = ?", Integer.class, u))
                    .isEqualTo(1);
        }
    }

    /**
     * The assistant (users row, then its own counters, never DAY) and a chat message (DAY, then the conversation) of one
     * member together: both finish every time.
     */
    @Test
    void anAssistantQuestionAndAChatMessageOfOneMemberNeverDeadlock() throws Exception {
        long u = member(30);
        for (int i = 0; i < ROUNDS; i++) {
            int round = i;
            long peer = member(30);
            List<Integer> statuses = together(
                    () -> status(post("/api/me/assistant/ask"), u,
                            "{\"conversationId\":null,\"question\":\"Thủ tục gia hạn visa du học cần giấy tờ gì?\"}"),
                    () -> status(post("/api/me/chats/with/" + peer + "/messages"), u,
                            "{\"content\":\"Chào bạn, mình hỏi chút về lịch đổ rác " + round + ".\"}"));
            assertThat(statuses).as("round %s", round).containsExactly(200, 200);
        }
        assertThat(amount(u, today(), ASSISTANT_QUESTIONS)).isEqualTo(ROUNDS);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter = 'DAY'""",
                Integer.class, Date.valueOf(today()), u)).isEqualTo(1);
    }

    /**
     * "Xóa tài khoản" while the member's post is being sent (the post's DAY row against the deletion's users row and its
     * range delete of the assistant counters): the deletion always succeeds, the post either goes first or is refused,
     * never a server error; the assistant counters go, DAY and POSTS stay (K6 decision: the numbers are kept).
     */
    @Test
    void deletingTheAccountWhileItsPostIsSentNeverFails() throws Exception {
        long topic = topic();
        int postsFirst = 0;
        for (int i = 0; i < ROUNDS; i++) {
            int round = i;
            long u = member(1);
            jdbc.update(INSERT, Date.valueOf(today()), u, u, ASSISTANT_QUESTIONS, 2);
            List<Integer> statuses = together(
                    () -> status(delete("/api/me"), u, null),
                    () -> {
                        // the post starts 0 to 100 ms later, so both orders are met
                        Thread.sleep((round % 6) * 20L);
                        return status(post("/api/blogs"), u, newPost(topic, round));
                    });
            assertThat(statuses.get(0)).as("round %s: Xóa tài khoản", round).isEqualTo(200);
            assertThat(statuses.get(1)).as("round %s: the post", round).isIn(200, 401, 403);
            assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, u))
                    .isEqualTo("DELETED");
            assertThat(amount(u, today(), ASSISTANT_QUESTIONS)).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM usage_counters WHERE user_id = ? AND counter LIKE 'ASSISTANT\\_%'""",
                    Integer.class, u)).isZero();
            if (statuses.get(1) == 200) {
                assertThat(amount(u, today(), POSTS)).as("round %s", round).isEqualTo(1);
                postsFirst++;
            }
        }
        System.out.println("K6T delete vs post: the post went through in " + postsFirst + " of " + ROUNDS + " rounds");
    }

    // ================================================================ helpers

    private static LocalDate today() {
        return LocalDate.now(JAPAN);
    }

    private long member(int ageDays) {
        String email = "k6t-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K6 Tester', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long topic() {
        return jdbc.queryForObject(
                "SELECT MIN(id) FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE", Long.class);
    }

    private String newPost(long topic, int round) {
        return "{\"title\":\"Bài thử K6T " + tag + " " + round + "\",\"content\":\"Mình ghi lại kinh nghiệm làm thẻ "
                + "cư trú ở phường.\",\"topicIds\":[" + topic + "],\"placeIds\":[]}";
    }

    private long publishedPost(long author) {
        String title = "Bài để bình luận K6T " + tag;
        jdbc.update("""
                INSERT INTO blogs (author_id, blog_type, title, content, status, created_at)
                VALUES (?, 'POST', ?, 'Kinh nghiệm thuê nhà ở Tokyo.', 'PUBLISHED', ?)""",
                author, title, Timestamp.from(Instant.now().minus(Duration.ofHours(1))));
        return jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
    }

    private long event(long createdBy) {
        String title = "Lễ hội K6T " + tag;
        jdbc.update("""
                INSERT INTO events (title, start_date, end_date, location_name, created_by)
                VALUES (?, ?, ?, 'Công viên Ueno', ?)""",
                title, Date.valueOf(today().minusDays(1)), Date.valueOf(today().plusDays(1)), createdBy);
        return jdbc.queryForObject("SELECT id FROM events WHERE title = ?", Long.class, title);
    }

    private int reviewsBy(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE author_id = ? AND event_id IS NOT NULL",
                Integer.class, userId);
    }

    private int setting(String key, int fallback) {
        List<String> values = jdbc.queryForList("SELECT setting_value FROM system_settings WHERE setting_key = ?",
                String.class, key);
        return values.isEmpty() ? fallback : Integer.parseInt(values.get(0).trim());
    }

    private int rows(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM usage_counters WHERE user_id = ?", Integer.class, userId);
    }

    private int amount(long userId, LocalDate day, String counter) {
        List<Integer> amounts = jdbc.queryForList("""
                SELECT amount FROM usage_counters WHERE usage_date = ? AND owner_key = ? AND counter = ?""",
                Integer.class, Date.valueOf(day), userId, counter);
        return amounts.isEmpty() ? 0 : amounts.get(0);
    }

    private int status(MockHttpServletRequestBuilder request, long userId, String body) throws Exception {
        MockHttpServletResponse response = call(request, userId, body);
        if (response.getStatus() >= 500) {
            System.out.println("K6T " + response.getStatus() + " " + response.getContentAsString(StandardCharsets.UTF_8));
        }
        return response.getStatus();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, long userId, String body)
            throws Exception {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K6 Tester", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        request.session(session).cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    /** Runs the requests released together on their own threads; their HTTP statuses in the order given. */
    @SafeVarargs
    private List<Integer> together(Callable<Integer>... requests) throws Exception {
        CyclicBarrier start = new CyclicBarrier(requests.length);
        List<Future<Integer>> running = new ArrayList<>();
        for (Callable<Integer> request : requests) {
            running.add(pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : running) {
            statuses.add(f.get(60, TimeUnit.SECONDS));
        }
        return statuses;
    }
}
