package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.MediaReader;
import com.sep490.vsa.feature.moderation.judge.TextJudge;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Opinion;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * What the tests of held content share: their own database {@code asvsj_hold_test_20261227} (whatever an earlier test
 * left waiting is closed before each one, so the queue starts empty), a judge that answers what the test says, members
 * and content, and the calls.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_hold_test_20261227?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
abstract class HoldTestSupport {

    private static final String CSRF = "test-csrf-token";
    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockBean
    TextJudge judge;
    @MockBean
    ImageModerator images;
    /** Off, unless a test says what is written in the photos ({@link #photosSay}). */
    @MockBean
    MediaReader reader;

    final ObjectMapper json = new ObjectMapper();
    /** In every title and text a test writes, so it finds its own content only. */
    String token;
    long author;
    long moderator;

    /** What an earlier test left waiting or decided is out of the way. */
    void emptyTheQueue() {
        for (String table : List.of("blogs", "comments", "reviews")) {
            jdbc.update("UPDATE " + table + " SET status = 'REMOVED' WHERE status = 'PROCESSING'");
        }
        jdbc.update("UPDATE moderation_scans SET hold_state = 'CLOSED' WHERE hold_state IN ('WAIT_AI', 'WAIT_MOD')");
        jdbc.update("UPDATE moderation_scans SET decided_at = decided_at - INTERVAL 60 DAY WHERE decided_at > NOW() - INTERVAL 40 DAY");
        aiDecides(true);
    }

    @BeforeEach
    void setUpHeldContent() {
        try {
            emptyTheQueue();
        } catch (PessimisticLockingFailureException e) {
            // The background thread of the test before was still writing: once more
            emptyTheQueue();
        }
        when(images.engine()).thenReturn("OPENAI");
        when(images.check(any(byte[].class))).thenReturn(new ImageModerator.Verdict("PASS", "{}"));
        when(reader.engine()).thenReturn("GEMINI");
        when(reader.enabled()).thenReturn(false);
        noAi();
        token = "tk" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        author = member();
        moderator = user("MODERATOR", "Kiểm duyệt viên " + token);
    }

    // ---------------------------------------------------------------- the judge

    /** No key: held content waits for a Moderator at once. */
    void noAi() {
        when(judge.available()).thenReturn(false);
        when(judge.judge(any())).thenReturn(Opinion.UNAVAILABLE);
    }

    void aiSays(Decision decision, String note) {
        when(judge.available()).thenReturn(true);
        doReturn(new Opinion(decision, note, "test-model")).when(judge).judge(any());
    }

    void aiDecides(boolean on) {
        jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = 'keyword_ai_decide'", on ? "1" : "0");
    }

    void photosSay(String text) {
        when(reader.enabled()).thenReturn(true);
        when(reader.read(any(byte[].class), anyString()))
                .thenReturn(MediaReader.Reading.read(text, "", "", false, List.of(), "{}"));
    }

    // ---------------------------------------------------------------- people and content

    long member() {
        return user("USER", "Thành viên " + UUID.randomUUID().toString().substring(0, 6));
    }

    long user(String role, String name) {
        return insert("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, ?, ?, 'ACTIVE', TRUE, ?)""", "hold-" + UUID.randomUUID() + "@test.local", name, role,
                Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
    }

    /** A post or question already published, written by {@code by}. */
    long publishedBlog(long by, String type) {
        return insert("""
                INSERT INTO blogs (author_id, blog_type, title, content, status, created_at)
                VALUES (?, ?, ?, 'Nội dung bình thường', 'PUBLISHED', ?)""", by, type, "Bài có sẵn " + token,
                Timestamp.from(Instant.now().minus(Duration.ofHours(5))));
    }

    long publishedComment(long blogId, long by, Long parent) {
        long id = insert("""
                INSERT INTO comments (blog_id, author_id, parent_id, content, status, created_at, updated_at)
                VALUES (?, ?, ?, 'Bình luận có sẵn', 'PUBLISHED', ?, ?)""", blogId, by, parent,
                Timestamp.from(Instant.now().minus(Duration.ofHours(4))),
                Timestamp.from(Instant.now().minus(Duration.ofHours(4))));
        jdbc.update("UPDATE blogs SET comment_count = comment_count + 1 WHERE id = ?", blogId);
        return id;
    }

    long place() {
        return insert("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', ?)""", "Quán " + UUID.randomUUID().toString().substring(0, 8),
                moderator);
    }

    /** An event that started yesterday (Japan), so its reviews are open. */
    long event() {
        LocalDate yesterday = LocalDate.now(JAPAN).minusDays(1);
        return insert("INSERT INTO events (title, start_date, end_date, location_name, created_by) VALUES (?, ?, ?, ?, ?)",
                "Lễ hội " + token, Date.valueOf(yesterday), Date.valueOf(yesterday.plusDays(3)), "Công viên", moderator);
    }

    long insert(String sql, Object... args) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(c -> {
            var ps = c.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    // ---------------------------------------------------------------- calls

    /** An answer: its status, message and data. */
    record Answer(int status, String message, JsonNode data, String body) {

        Answer ok() {
            assertThat(status).as(body).isEqualTo(200);
            return this;
        }

        long id() {
            return ok().data.path("id").asLong();
        }

        String text(String field) {
            JsonNode value = data.path(field);
            return value.isNull() || value.isMissingNode() ? null : value.asText();
        }
    }

    Answer call(HttpMethod method, String path, Long userId, Object body) {
        MockHttpServletRequestBuilder call = request(method, path);
        if (body != null) {
            call.contentType(MediaType.APPLICATION_JSON).content(write(body));
        }
        return send(call, userId);
    }

    Answer get(String path, Long userId) {
        return call(HttpMethod.GET, path, userId, null);
    }

    Answer post(String path, Long userId, Object body) {
        return call(HttpMethod.POST, path, userId, body);
    }

    Answer put(String path, Long userId, Object body) {
        return call(HttpMethod.PUT, path, userId, body);
    }

    Answer delete(String path, Long userId) {
        return call(HttpMethod.DELETE, path, userId, null);
    }

    /** Multipart with a JSON part and photos. */
    Answer upload(HttpMethod method, String path, long userId, String part, Object body, MockMultipartFile... photos) {
        MockMultipartHttpServletRequestBuilder call = multipart(method, path);
        call.file(new MockMultipartFile(part, "", "application/json", write(body).getBytes(StandardCharsets.UTF_8)));
        for (MockMultipartFile photo : photos) {
            call.file(photo);
        }
        return send(call, userId);
    }

    private Answer send(MockHttpServletRequestBuilder call, Long userId) {
        call.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
        if (userId != null) {
            call.session(session(userId));
        }
        try {
            MockHttpServletResponse response = mvc.perform(call).andReturn().getResponse();
            String text = response.getContentAsString(StandardCharsets.UTF_8);
            JsonNode body = text.startsWith("{") ? json.readTree(text) : json.nullNode();
            return new Answer(response.getStatus(), body.path("message").asText(null), body.path("data"), text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private MockHttpSession session(long userId) {
        Map<String, Object> u = jdbc.queryForMap("SELECT display_name, role FROM users WHERE id = ?", userId);
        String role = (String) u.get("role");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                new AppUserPrincipal(userId, "u" + userId + "@test.local", (String) u.get("display_name"), role, "/"),
                null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }

    String write(Object body) {
        try {
            return json.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static MockMultipartFile photo() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "png", out);
            return new MockMultipartFile("images", "anh.png", "image/png", out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Map<String, Object> blogBody(String title, String content) {
        long topic = jdbc.queryForObject("""
                SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE
                ORDER BY sort_order, id LIMIT 1""", Long.class);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("content", content);
        body.put("topicIds", List.of(topic));
        body.put("placeIds", List.of());
        body.put("externalPlaceIds", List.of());
        return body;
    }

    /** The member's posts were written a month ago: neither the posts of a day nor "the same post again" stop the next. */
    void writtenLongAgo(long by) {
        jdbc.update("UPDATE blogs SET created_at = created_at - INTERVAL 31 DAY WHERE author_id = ?", by);
    }

    /** @param type POST or QA */
    Answer sendBlog(long by, String type, String title, String content) {
        return post("QA".equals(type) ? "/api/questions" : "/api/blogs", by, blogBody(title, content), "QA".equals(type)
                ? "question" : "post");
    }

    /** Questions take multipart only, so both kinds are sent that way. */
    private Answer post(String path, long by, Map<String, Object> body, String part) {
        return upload(HttpMethod.POST, path, by, part, body);
    }

    Answer editBlog(long by, long id, String title, String content, Long... keepMedia) {
        String type = jdbc.queryForObject("SELECT blog_type FROM blogs WHERE id = ?", String.class, id);
        Map<String, Object> body = blogBody(title, content);
        body.put("keepMediaIds", List.of(keepMedia));
        return upload(HttpMethod.PUT, ("QA".equals(type) ? "/api/questions/" : "/api/blogs/") + id, by,
                "QA".equals(type) ? "question" : "post", body);
    }

    Answer sendComment(long by, long blogId, Long parent, String content) {
        jdbc.update("UPDATE comments SET created_at = created_at - INTERVAL 1 HOUR WHERE author_id = ?", by);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        body.put("parentId", parent);
        String type = jdbc.queryForObject("SELECT blog_type FROM blogs WHERE id = ?", String.class, blogId);
        return post("QA".equals(type) ? "/api/questions/" + blogId + "/answers" : "/api/blogs/" + blogId + "/comments",
                by, body);
    }

    long lastCommentOf(long by) {
        return jdbc.queryForObject("SELECT MAX(id) FROM comments WHERE author_id = ?", Long.class, by);
    }

    // ---------------------------------------------------------------- what is stored

    String status(String table, long id) {
        return jdbc.queryForObject("SELECT status FROM " + table + " WHERE id = ?", String.class, id);
    }

    int points(long userId) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
    }

    int commentCount(long blogId) {
        return jdbc.queryForObject("SELECT comment_count FROM blogs WHERE id = ?", Integer.class, blogId);
    }

    /** The newest hold of this content: its state; null when it was never held. */
    String holdState(String type, long id) {
        List<String> states = jdbc.queryForList("""
                SELECT hold_state FROM moderation_scans WHERE target_type = ? AND target_id = ? AND hold_state IS NOT NULL
                ORDER BY id DESC LIMIT 1""", String.class, type, id);
        return states.isEmpty() ? null : states.get(0);
    }

    long holdId(String type, long id) {
        return jdbc.queryForObject("""
                SELECT MAX(id) FROM moderation_scans WHERE target_type = ? AND target_id = ? AND hold_state IS NOT NULL""",
                Long.class, type, id);
    }

    int holds(String type, long id) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM moderation_scans WHERE target_type = ? AND target_id = ? AND hold_state IS NOT NULL""",
                Integer.class, type, id);
    }

    /** Makes the open holds and everything waiting look {@code minutes} older, for the background jobs. */
    void later(int minutes) {
        jdbc.update("UPDATE moderation_scans SET created_at = created_at - INTERVAL ? MINUTE WHERE hold_state IN ('WAIT_AI', 'WAIT_MOD')", minutes);
        for (String table : List.of("blogs", "comments", "reviews")) {
            jdbc.update("UPDATE " + table + " SET created_at = created_at - INTERVAL ? MINUTE, updated_at = updated_at - INTERVAL ? MINUTE "
                    + "WHERE status = 'PROCESSING'", minutes, minutes);
        }
    }

    /** The texts of this user's notifications, oldest first. */
    List<String> notifications(long userId) {
        return jdbc.queryForList("SELECT content FROM notifications WHERE user_id = ? ORDER BY id", String.class, userId);
    }

    // ---------------------------------------------------------------- the Moderators' page

    JsonNode heldDetail(String type, long id) {
        return get("/api/moderator/held/" + holdId(type, id), moderator).ok().data();
    }

    Answer approve(long by, String type, long id) {
        return approve(by, holdId(type, id), heldDetail(type, id).path("version").asText());
    }

    Answer approve(long by, long holdId, String version) {
        return post("/api/moderator/held/" + holdId + "/approve", by, Map.of("version", version));
    }

    /** The hold is there and closed: every answer about it is 409, in words that say why. */
    void assertClosedForModerators(long by, long holdId, String version) {
        for (Answer answer : List.of(get("/api/moderator/held/" + holdId, by), approve(by, holdId, version),
                refuse(by, holdId, version, ""))) {
            assertThat(answer.status()).isEqualTo(409);
            assertThat(answer.message()).isEqualTo("Nội dung này vừa được sửa hoặc đã được xử lý.");
        }
    }

    /** No hold with this id, or its content was deleted. */
    void assertGoneForModerators(long by, long holdId, String version) {
        for (Answer answer : List.of(get("/api/moderator/held/" + holdId, by), approve(by, holdId, version),
                refuse(by, holdId, version, ""))) {
            assertThat(answer.status()).isEqualTo(404);
            assertThat(answer.message()).isEqualTo("Không tìm thấy nội dung này.");
        }
    }

    Answer refuse(long by, String type, long id, String note) {
        return refuse(by, holdId(type, id), heldDetail(type, id).path("version").asText(), note);
    }

    Answer refuse(long by, long holdId, String version, String note) {
        return post("/api/moderator/held/" + holdId + "/refuse", by,
                Map.of("version", version, "reason", "Quảng cáo hoặc mời gọi", "note", note));
    }

    // ---------------------------------------------------------------- waiting and running together

    void await(String what, BooleanSupplier done) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).as("still waiting for: " + what).isLessThan(end);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** A job's call returns at once for content the background thread is just looking at, so the outcome is waited for. */
    void awaitStatus(String table, long id, String status) {
        await(table + " " + id + " " + status, () -> status.equals(status(table, id)));
    }

    /** Waits until the background thread has finished with this content. */
    void awaitHold(String type, long id, String state) {
        await(type + " " + id + " " + state, () -> state.equals(holdState(type, id)));
    }

    /** Starts all the calls at the same moment, each on a thread of its own, and returns their results in order. */
    static <T> List<T> together(List<Callable<T>> calls) {
        ExecutorService threads = Executors.newFixedThreadPool(calls.size());
        try {
            CyclicBarrier start = new CyclicBarrier(calls.size());
            List<Future<T>> running = new ArrayList<>();
            for (Callable<T> call : calls) {
                running.add(threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> f : running) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            threads.shutdownNow();
        }
    }
}
