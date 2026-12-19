package com.sep490.vsa.feature.blog;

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
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Star ratings sent at the same moment (Phụ lục 1, row 18): many members on one post, one member's two clicks in two
 * tabs, two accounts of one mailbox, ratings while an Admin locks one of the raters and while the rater deletes the
 * account. Every request goes through MockMvc on its own thread, so
 * each runs in its own real transaction, like BlogRaceFlowTest; every wait is bounded. Same database and Spring
 * context as {@link RatingFlowTest}.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_rating_test_20261209?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class RatingRaceFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final int ROUNDS = 5;
    private static final int LOCK_ROUNDS = 3;
    private static final long WAIT_SECONDS = 30;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private long author;
    private final List<Long> blogs = new ArrayList<>();
    private final Map<Long, String> emails = new ConcurrentHashMap<>();

    /** What one request answered: its HTTP status and body. */
    private record Reply(int status, String body) {
    }

    @BeforeEach
    void setUp() {
        word = "rrace" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user("USER");
    }

    @AfterEach
    void cleanUp() {
        // ratings, comments and their ratings go with the post (ON DELETE CASCADE), replies first
        blogs.forEach(id -> {
            jdbc.update("DELETE FROM comments WHERE blog_id = ? AND parent_id IS NOT NULL", id);
            jdbc.update("DELETE FROM comments WHERE blog_id = ?", id);
            jdbc.update("DELETE FROM blogs WHERE id = ?", id);
        });
    }

    @Test
    void tenMembersRatingOnePostAtOnceAreAllCounted() throws Exception {
        long post = blog();
        String path = "/api/blogs/" + post + "/rating";
        List<Callable<Object>> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            calls.add(request(put(path).content(stars(i % 5 + 1)), user("USER"), "USER"));
        }

        List<Object> results = together(calls);
        for (int i = 0; i < results.size(); i++) {
            Reply reply = reply(results.get(i));
            assertThat(reply.status()).as("rater %d: %s", i, reply.body()).isEqualTo(200);
            Map<String, Object> answer = rating(reply.body());
            assertThat(answer).as("rater %d", i).containsEntry("mine", i % 5 + 1);
            assertThat(((Number) answer.get("count")).intValue()).as("rater %d", i).isBetween(1, 10);
        }
        assertThat(rows(post)).isEqualTo(10);
        // 1 + 2 + 3 + 4 + 5, twice = 30 / 10 = 3.0
        Map<String, Object> shown = detailRating(post, null);
        assertThat(shown).containsEntry("count", 10).containsEntry("level", "MEDIUM")
                .containsEntry("distribution", List.of(2, 2, 2, 2, 2));
        assertThat(((Number) shown.get("average")).doubleValue()).isEqualTo(3.0);
    }

    @Test
    void oneMembersTwoRatingsAtOnceLeaveOneRowThatTheLastAnswerShows() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long post = blog();
            String path = "/api/blogs/" + post + "/rating";
            // two other ratings first, so the average and the bars show
            rateNow(path, user("USER"), 3);
            rateNow(path, user("USER"), 3);
            long member = user("USER");

            List<Object> results = together(List.of(
                    request(put(path).content(stars(5)), member, "USER"),
                    request(put(path).content(stars(2)), member, "USER")));
            Reply five = reply(results.get(0));
            Reply two = reply(results.get(1));
            assertThat(five.status()).as("round %d: %s", round, five.body()).isEqualTo(200);
            assertThat(two.status()).as("round %d: %s", round, two.body()).isEqualTo(200);
            Map<String, Object> fiveAnswer = rating(five.body());
            Map<String, Object> twoAnswer = rating(two.body());
            // each answer is the rating as that request left it
            assertThat(fiveAnswer).as("round %d", round).containsEntry("mine", 5).containsEntry("count", 3);
            assertThat(twoAnswer).as("round %d", round).containsEntry("mine", 2).containsEntry("count", 3);

            List<Integer> kept = jdbc.queryForList("SELECT value FROM interactions WHERE blog_id = ? AND user_id = ? AND kind = 'RATING'",
                    Integer.class, post, member);
            assertThat(kept).as("round %d", round).hasSize(1);
            int stars = kept.get(0);
            assertThat(stars).as("round %d", round).isIn(2, 5);
            assertThat(rows(post)).isEqualTo(3);

            // the request that committed last is the one whose stars stayed; its answer is what the page shows now
            Map<String, Object> now = detailRating(post, session(member, "USER"));
            assertThat(now).as("round %d", round).containsEntry("mine", stars);
            assertThat(stars == 5 ? fiveAnswer : twoAnswer).as("round %d", round).isEqualTo(now);
        }
    }

    @Test
    void twoAccountsOfOneMailboxRatingAtOnceLeaveOneRating() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String local = "rr" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            long first = user("USER", local + "+1@example.com");
            long second = user("USER", local + "+2@example.com");
            long post = blog();
            long comment = comment(post, author);

            // the post row is locked first, so the second request sees the first one's row (no extra lock needed)
            for (String path : List.of("/api/blogs/" + post + "/rating", "/api/comments/" + comment + "/rating")) {
                List<Object> results = together(List.of(
                        request(put(path).content(stars(5)), first, "USER"),
                        request(put(path).content(stars(1)), second, "USER")));
                Reply one = reply(results.get(0));
                Reply two = reply(results.get(1));
                assertThat(List.of(one.status(), two.status())).as("round %d %s: %s / %s", round, path, one.body(),
                        two.body()).containsExactlyInAnyOrder(200, 400);
                Reply refused = one.status() == 400 ? one : two;
                assertThat((String) JsonPath.read(refused.body(), "$.message")).isEqualTo(Ratings.SAME_MAILBOX);
                Long kept = path.startsWith("/api/blogs/")
                        ? jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING'", Long.class, post)
                        : jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'RATING'", Long.class,
                                comment);
                assertThat(kept).as("round %d %s", round, path).isEqualTo(1L);
            }
        }
    }

    @Test
    void ratingsWhileAnAdminLocksARaterAllFinishAndStayConsistent() throws Exception {
        long admin = user("ADMIN");
        for (int round = 0; round < LOCK_ROUNDS; round++) {
            long target = user("USER");
            long second = user("USER");
            long third = user("USER");
            long fourth = user("USER");
            long post = blog();
            long comment = comment(post, author);
            comment(post, target);              // so the lock also locks this post (AuthorStatusSync)
            String postPath = "/api/blogs/" + post + "/rating";
            String commentPath = "/api/comments/" + comment + "/rating";

            List<Object> results = together(List.of(
                    request(put("/api/admin/users/" + target + "/status")
                            .content("{\"status\":\"LOCKED\",\"reason\":\"Kiểm thử khóa khi đang đánh giá\"}"),
                            admin, "ADMIN"),
                    request(put(postPath).content(stars(5)), target, "USER"),
                    request(put(commentPath).content(stars(4)), target, "USER"),
                    request(put(postPath).content(stars(4)), second, "USER"),
                    request(put(postPath).content(stars(3)), third, "USER"),
                    request(put(commentPath).content(stars(2)), fourth, "USER")));

            Reply lock = reply(results.get(0));
            assertThat(lock.status()).as("round %d lock: %s", round, lock.body()).isEqualTo(200);
            Reply targetPost = reply(results.get(1));
            Reply targetComment = reply(results.get(2));
            // before the lock: rated; after it: signed out (401) or refused as not an active member (403)
            assertThat(targetPost.status()).as("round %d: %s", round, targetPost.body()).isIn(200, 401, 403);
            assertThat(targetComment.status()).as("round %d: %s", round, targetComment.body()).isIn(200, 401, 403);
            for (int i = 3; i < results.size(); i++) {
                Reply other = reply(results.get(i));
                assertThat(other.status()).as("round %d call %d: %s", round, i, other.body()).isEqualTo(200);
            }

            assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, target))
                    .isEqualTo("LOCKED");
            boolean postRated = targetPost.status() == 200;
            boolean commentRated = targetComment.status() == 200;
            // a row exactly when the request said it was saved
            assertThat(stars("blog_id", post, target)).as("round %d", round)
                    .isEqualTo(postRated ? 5 : null);
            assertThat(stars("comment_id", comment, target)).as("round %d", round)
                    .isEqualTo(commentRated ? 4 : null);
            assertThat(stars("blog_id", post, second)).isEqualTo(4);
            assertThat(stars("blog_id", post, third)).isEqualTo(3);
            assertThat(stars("comment_id", comment, fourth)).isEqualTo(2);

            // the locked account's stars do not count, and count again once it is unlocked
            assertThat(detailRating(post, null)).as("round %d", round).containsEntry("count", 2);
            assertThat(commentRating(post, comment)).as("round %d", round).containsEntry("count", 1);
            jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", target);
            assertThat(detailRating(post, null)).as("round %d", round).containsEntry("count", postRated ? 3 : 2);
            assertThat(commentRating(post, comment)).as("round %d", round)
                    .containsEntry("count", commentRated ? 2 : 1);
        }
    }

    @Test
    void ratingsWhileTheRaterDeletesTheAccountLeaveNoStarsOfTheDeletedAccount() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long leaving = user("USER");
            long other = user("USER");
            long post = blog();
            long comment = comment(post, author);
            if (round % 2 == 1) {
                // then "Xóa tài khoản" also locks this post first (comment recount), like the rating does
                comment(post, leaving);
            }
            String postPath = "/api/blogs/" + post + "/rating";
            String commentPath = "/api/comments/" + comment + "/rating";

            List<Object> results = together(List.of(
                    request(delete("/api/me"), leaving, "USER"),
                    request(put(postPath).content(stars(1)), leaving, "USER"),
                    request(put(commentPath).content(stars(2)), leaving, "USER"),
                    request(put(postPath).content(stars(4)), other, "USER")));

            Reply deleted = reply(results.get(0));
            assertThat(deleted.status()).as("round %d delete: %s", round, deleted.body()).isEqualTo(200);
            for (int i = 1; i <= 2; i++) {
                Reply rated = reply(results.get(i));
                // before the deletion: saved, then deleted with the account; after it: signed out or refused
                assertThat(rated.status()).as("round %d call %d: %s", round, i, rated.body()).isIn(200, 401, 403);
            }
            Reply others = reply(results.get(3));
            assertThat(others.status()).as("round %d other: %s", round, others.body()).isEqualTo(200);

            assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, leaving))
                    .isEqualTo("DELETED");
            // whatever the order, nothing the deleted account gave is left
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND blog_id IS NOT NULL", Integer.class,
                    leaving)).as("round %d", round).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND comment_id IS NOT NULL", Integer.class,
                    leaving)).as("round %d", round).isZero();
            assertThat(stars("blog_id", post, other)).as("round %d", round).isEqualTo(4);
            assertThat(detailRating(post, null)).as("round %d", round).containsEntry("count", 1);
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Runs the calls at the same moment, each on its own thread; a result is the call's value or its exception. */
    private static List<Object> together(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return call.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            assertThat(ready.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("threads ready").isTrue();
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /** One request, ready to run on another thread; the session is built now, on the test's thread. */
    private Callable<Object> request(MockHttpServletRequestBuilder request, long userId, String role) {
        MockHttpSession session = session(userId, role);
        return () -> {
            MvcResult result = mvc.perform(request.contentType(MediaType.APPLICATION_JSON).session(session)
                    .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF)).andReturn();
            return new Reply(result.getResponse().getStatus(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        };
    }

    /** The reply of a call; an exception (an error no handler turned into an answer, a deadlock…) fails the test. */
    private static Reply reply(Object result) {
        if (result instanceof Exception e) {
            throw new AssertionError("The request failed: " + e, e);
        }
        return (Reply) result;
    }

    private void rateNow(String path, long userId, int stars) throws Exception {
        mvc.perform(put(path).content(stars(stars)).contentType(MediaType.APPLICATION_JSON)
                        .session(session(userId, "USER"))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(status().isOk());
    }

    private static String stars(int stars) {
        return "{\"stars\":" + stars + "}";
    }

    private long user(String role) {
        return user(role, "rrace-" + UUID.randomUUID() + "@test.local");
    }

    private long user(String role, String email) {
        Timestamp joined = Timestamp.from(Instant.now().minus(Duration.ofDays(30)));
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                    VALUES (?, 'Rating Race Test', ?, 'ACTIVE', TRUE, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, email);
            ps.setString(2, role);
            ps.setTimestamp(3, joined);
            return ps;
        }, key);
        long id = key.getKey().longValue();
        emails.put(id, email);
        return id;
    }

    private long blog() {
        String title = "Đánh giá cùng lúc " + word + " " + blogs.size();
        String content = "Nội dung " + word;
        Timestamp at = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1))
                .plusSeconds(blogs.size()));
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at)
                    VALUES (?, 'POST', ?, ?, 'PUBLISHED', ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, author);
            ps.setString(2, title);
            ps.setString(3, content);
            ps.setTimestamp(4, at);
            ps.setTimestamp(5, at);
            return ps;
        }, key);
        long id = key.getKey().longValue();
        blogs.add(id);
        return id;
    }

    /** A published top-level comment, counted on its post like one sent through the page. */
    private long comment(long blogId, long writer) {
        String content = "Bình luận " + word;
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO comments (blog_id, author_id, content, status)
                    VALUES (?, ?, ?, 'PUBLISHED')""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, blogId);
            ps.setLong(2, writer);
            ps.setString(3, content);
            return ps;
        }, key);
        jdbc.update("UPDATE blogs SET comment_count = comment_count + 1 WHERE id = ?", blogId);
        return key.getKey().longValue();
    }

    private int rows(long blogId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING'", Integer.class, blogId);
    }

    /** The stars one user gave one item, or null; the column (blog_id, comment_id) is one of the constants above. */
    private Integer stars(String column, long id, long userId) {
        List<Integer> stars = jdbc.queryForList("SELECT value FROM interactions WHERE " + column
                + " = ? AND user_id = ? AND kind = 'RATING'", Integer.class, id, userId);
        return stars.isEmpty() ? null : stars.get(0);
    }

    private Map<String, Object> detailRating(long post, MockHttpSession session) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/blogs/" + post);
        if (session != null) {
            request.session(session);
        }
        return cast(JsonPath.read(body(request), "$.data.rating"));
    }

    private Map<String, Object> commentRating(long post, long commentId) throws Exception {
        List<Map<String, Object>> found = JsonPath.read(body(get("/api/blogs/" + post)),
                "$.data.comments[?(@.id == " + commentId + ")].rating");
        assertThat(found).as("comment %d", commentId).hasSize(1);
        return found.get(0);
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, emails.getOrDefault(userId, "u" + userId + "@test.local"),
                "Rating Race Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    private static Map<String, Object> rating(String json) {
        return cast(JsonPath.read(json, "$.data"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }
}
