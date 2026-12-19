package com.sep490.vsa.feature.media;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.BlogWriteRepository;
import com.sep490.vsa.feature.event.EventRepository;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.ImageModerator.Verdict;
import com.sep490.vsa.feature.review.ReviewRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K9 (V43): a photo or video belongs to at most one post or review ({@code media.blog_id} /
 * {@code media.review_id}, CHECK {@code ck_media_link}); the writers attach only a file that belongs to nothing yet;
 * deleting a post or review keeps its media rows, unlinked ({@code ON DELETE SET NULL}) and marked deleted, and an edit
 * that takes a file off unlinks it. Against MySQL ({@code asvsj_test}).
 * <p>
 * Same properties and mock as {@code BlogWriteFlowTest}, so the context is shared: the photo scanner is a mock that
 * passes every photo (the developer's own application-local.properties may hold a real OpenAI key, and no test calls
 * the internet).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MediaLinkRulesFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MediaStorage storage;
    @Autowired
    private BlogWriteRepository blogWrites;
    @Autowired
    private ReviewRepository reviews;
    @Autowired
    private EventRepository events;
    @MockBean
    private ImageModerator moderator;

    private final List<Long> users = new ArrayList<>();
    private final List<Long> eventIds = new ArrayList<>();
    private long author;
    private long topic;
    private long place;

    @BeforeEach
    void setUp() {
        when(moderator.engine()).thenReturn("OPENAI");
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{\"flagged\":false}"));
        author = user();
        topic = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Kinh nghiệm'",
                Long.class);
        place = place(author);
    }

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM blogs WHERE author_id = ?", id);           // media.blog_id set to NULL
            jdbc.update("DELETE FROM reviews WHERE author_id = ?", id);         // media.review_id set to NULL
        }
        for (long id : eventIds) {
            jdbc.update("DELETE FROM events WHERE id = ?", id);
        }
        for (long id : users) {
            jdbc.update("DELETE FROM places WHERE created_by = ?", id);
            for (String key : jdbc.queryForList("SELECT storage_key FROM media WHERE owner_id = ?", String.class, id)) {
                storage.delete(key);
            }
            jdbc.update("DELETE FROM media WHERE owner_id = ?", id);
        }
    }

    @Test
    void aFileBelongsToOnePostOrOneReviewAtMost() {
        long post = blog(author, "PUBLISHED");
        long review = review(author, place, "PUBLISHED");
        String key = file(author);
        jdbc.update("UPDATE media SET blog_id = ?, sort_order = 2 WHERE storage_key = ?", post, key);

        // the CHECK refuses a second owner, on UPDATE and on INSERT (MySQL error 3819, not a key violation)
        assertThatThrownBy(() -> jdbc.update("UPDATE media SET review_id = ? WHERE storage_key = ?", review, key))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_media_link");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO media (owner_id, blog_id, review_id, media_type, storage_key, mime_type, size_bytes)
                VALUES (?, ?, ?, 'IMAGE', ?, 'image/jpeg', 1)""", author, post, review,
                "blog/2026/12/" + UUID.randomUUID() + ".jpg"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_media_link");
        assertThat(owner(key)).isEqualTo(post + " - 2");

        // moving a file from a post to a review in one statement is one owner all along
        jdbc.update("UPDATE media SET blog_id = NULL, review_id = ? WHERE storage_key = ?", review, key);
        assertThat(owner(key)).isEqualTo("- " + review + " 2");
    }

    @Test
    void theWritersAttachOnlyAFileThatBelongsToNothingYet() {
        long post = blog(author, "PUBLISHED");
        long otherPost = blog(author, "PUBLISHED");
        long review = review(author, place, "PUBLISHED");
        long event = event(author, today().minusDays(1));
        long eventReview = eventReview(author, event);
        String key = file(author);
        long fileId = mediaId(key);
        blogWrites.linkMedia(post, fileId, 1);
        assertThat(owner(key)).isEqualTo(post + " - 1");

        // IllegalStateException, translated by @Repository like every exception leaving a repository
        assertThatThrownBy(() -> blogWrites.linkMedia(otherPost, fileId, 0)).isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class).hasMessageContaining("already attached");
        assertThatThrownBy(() -> reviews.linkMedia(review, fileId, 0)).isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class).hasMessageContaining("already attached");
        assertThatThrownBy(() -> events.linkMedia(eventReview, fileId, 0)).isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class).hasMessageContaining("already attached");
        assertThat(owner(key)).isEqualTo(post + " - 1");

        // a file of nothing is taken, with its slot
        String free = file(author);
        reviews.linkMedia(review, mediaId(free), 3);
        assertThat(owner(free)).isEqualTo("- " + review + " 3");
        String freeToo = file(author);
        events.linkMedia(eventReview, mediaId(freeToo), 0);
        assertThat(owner(freeToo)).isEqualTo("- " + eventReview + " 0");
    }

    @Test
    void deletingAPostKeepsItsMediaRowsUnlinkedAndDeleted() throws Exception {
        long post = created(mvc.perform(withCsrf(multipart("/api/blogs").file(json("post",
                        "{\"title\":\"Ảnh khu phố\",\"content\":\"Hai ảnh khu phố mình ở.\",\"topicIds\":[" + topic
                                + "],\"placeIds\":[]}")).file(photo()).file(photo()))
                .session(session(author, "USER"))));
        await().atMost(Duration.ofSeconds(15)).until(() -> "PUBLISHED".equals(
                jdbc.queryForObject("SELECT status FROM blogs WHERE id = ?", String.class, post)));
        List<String> keys = jdbc.queryForList("SELECT storage_key FROM media WHERE blog_id = ? ORDER BY sort_order, id",
                String.class, post);
        assertThat(keys).hasSize(2);
        assertThat(jdbc.queryForList("SELECT sort_order FROM media WHERE blog_id = ? ORDER BY sort_order", Integer.class,
                post)).containsExactly(0, 1);
        assertThat(mvc.perform(get("/media/" + keys.get(0))).andReturn().getResponse().getStatus()).isEqualTo(200);

        mvc.perform(withCsrf(delete("/api/blogs/" + post)).session(session(author, "USER"))).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE id = ?", Integer.class, post)).isZero();
        for (String key : keys) {
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT(blog_id IS NULL, review_id IS NULL, deleted_at IS NOT NULL) FROM media
                    WHERE storage_key = ?""", String.class, key)).isEqualTo("111");
            assertThat(mvc.perform(get("/media/" + key)).andReturn().getResponse().getStatus()).isEqualTo(404);
            assertThat(mvc.perform(get("/media/" + key).session(session(author, "USER"))).andReturn().getResponse()
                    .getStatus()).isEqualTo(404);
            assertThat(storage.resource(key)).isNull();
        }
    }

    @Test
    void deletingAnEventReviewKeepsItsMediaRowUnlinkedAndDeletesTheFile() throws Exception {
        long event = event(author, today().minusDays(1));
        long review = created(mvc.perform(withCsrf(multipart("/api/events/" + event + "/reviews").file(json("review",
                        "{\"rating\":5,\"content\":\"Lễ hội đông vui, pháo hoa đẹp.\"}")).file(photo()))
                .session(session(author, "USER"))));
        await().atMost(Duration.ofSeconds(15)).until(() -> "PUBLISHED".equals(
                jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, review)));
        String key = jdbc.queryForObject("SELECT storage_key FROM media WHERE review_id = ?", String.class, review);
        assertThat(storage.resource(key)).isNotNull();

        mvc.perform(withCsrf(delete("/api/event-reviews/" + review)).session(session(author, "USER")))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE id = ?", Integer.class, review)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(blog_id IS NULL, review_id IS NULL, deleted_at IS NOT NULL) FROM media
                WHERE storage_key = ?""", String.class, key)).isEqualTo("111");
        assertThat(storage.resource(key)).isNull();
    }

    @Test
    void anEditThatTakesAFileOffAReviewUnlinksIt() throws Exception {
        long review = created(mvc.perform(withCsrf(multipart("/api/reviews").file(json("review",
                        "{\"placeId\":" + place + ",\"rating\":4,\"content\":\"Quán sạch, có ảnh thực đơn.\"}"))
                        .file(photo()).file(photo()))
                .session(session(author, "USER"))));
        await().atMost(Duration.ofSeconds(15)).until(() -> "PUBLISHED".equals(
                jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, review)));
        List<Long> ids = jdbc.queryForList("SELECT id FROM media WHERE review_id = ? ORDER BY sort_order, id", Long.class,
                review);
        assertThat(ids).hasSize(2);
        long first = ids.get(0);
        long second = ids.get(1);

        mvc.perform(withCsrf(put("/api/reviews/" + review)).session(session(author, "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":4,\"content\":\"Quán sạch, có ảnh thực đơn.\",\"keepMediaIds\":[" + second
                                + "]}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(review_id IS NULL, deleted_at IS NOT NULL) FROM media WHERE id = ?""", String.class, first))
                .isEqualTo("11");
        assertThat(jdbc.queryForObject("SELECT CONCAT(review_id, ' ', sort_order, ' ', deleted_at IS NULL) FROM media "
                + "WHERE id = ?", String.class, second)).isEqualTo(review + " 0 1");
        String edit = mvc.perform(get("/api/reviews/" + review + "/edit").session(session(author, "USER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(ids(edit, "$.data.media[*].id")).containsExactly(second);
        assertThat(jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, review))
                .isEqualTo("PUBLISHED");
    }

    // ---------------------------------------------------------------- helpers

    /** "blog_id review_id sort_order" of a file, NULL as "-". */
    private String owner(String key) {
        return jdbc.queryForObject("""
                SELECT CONCAT(IFNULL(blog_id, '-'), ' ', IFNULL(review_id, '-'), ' ', sort_order) FROM media
                WHERE storage_key = ?""", String.class, key);
    }

    private long mediaId(String key) {
        return jdbc.queryForObject("SELECT id FROM media WHERE storage_key = ?", Long.class, key);
    }

    /** A stored photo and its media row that belongs to nothing yet. */
    private String file(long ownerId) {
        String key = "blog/2026/12/" + UUID.randomUUID() + ".jpg";
        byte[] bytes = ("bytes of " + key).getBytes(StandardCharsets.UTF_8);
        storage.put(key, bytes);
        jdbc.update("""
                INSERT INTO media (owner_id, media_type, storage_key, mime_type, size_bytes, scan_status)
                VALUES (?, 'IMAGE', ?, 'image/jpeg', ?, 'PASSED')""", ownerId, key, bytes.length);
        return key;
    }

    private long blog(long authorId, String status) {
        String title = "K9 " + UUID.randomUUID();
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status) VALUES (?, 'POST', ?, 'Ảnh', ?)",
                authorId, title, status);
        return jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
    }

    /** An ACTIVE place in Japan, away from other tests' places. */
    private long place(long createdBy) {
        String name = "K9 quán " + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", name, 33 + ThreadLocalRandom.current().nextDouble(3),
                131 + ThreadLocalRandom.current().nextDouble(8), createdBy);
        return jdbc.queryForObject("SELECT id FROM places WHERE name_vi = ?", Long.class, name);
    }

    private long review(long authorId, long placeId, String status) {
        jdbc.update("""
                INSERT INTO reviews (author_id, place_id, rating, content, status)
                VALUES (?, ?, 5, 'Quán ngon, có ảnh thực đơn.', ?)""", authorId, placeId, status);
        return jdbc.queryForObject("SELECT id FROM reviews WHERE author_id = ? AND place_id = ?", Long.class,
                authorId, placeId);
    }

    private long event(long createdBy, LocalDate start) {
        String title = "K9 lễ hội " + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO events (title, start_date, end_date, location_name, created_by)
                VALUES (?, ?, ?, 'Tokyo', ?)""", title, start, start.plusDays(3), createdBy);
        long id = jdbc.queryForObject("SELECT id FROM events WHERE title = ?", Long.class, title);
        eventIds.add(id);
        return id;
    }

    private long eventReview(long authorId, long eventId) {
        jdbc.update("""
                INSERT INTO reviews (author_id, event_id, event_year, rating, content, status)
                VALUES (?, ?, ?, 5, 'Lễ hội vui lắm.', 'PUBLISHED')""", authorId, eventId, today().getYear());
        return jdbc.queryForObject("SELECT id FROM reviews WHERE author_id = ? AND event_id = ?", Long.class,
                authorId, eventId);
    }

    private long user() {
        String email = "k9-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K9 Test', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private static LocalDate today() {
        return LocalDate.now(JAPAN);
    }

    private static List<Long> ids(String json, String path) {
        List<Number> found = JsonPath.read(json, path);
        return found.stream().map(Number::longValue).toList();
    }

    private static MockMultipartFile json(String part, String body) {
        return new MockMultipartFile(part, "", "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile photo() throws Exception {
        BufferedImage img = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new MockMultipartFile("images", "anh.png", "image/png", out.toByteArray());
    }

    private static long created(ResultActions result) throws Exception {
        String body = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"data\":\\{\"id\":(\\d+).*", "$1"));
    }

    private static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        return request.cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K9 Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
