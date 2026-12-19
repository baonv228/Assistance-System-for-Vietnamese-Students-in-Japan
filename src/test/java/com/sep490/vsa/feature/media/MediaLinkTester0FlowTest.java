package com.sep490.vsa.feature.media;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.BlogWriteRepository;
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
import org.springframework.http.HttpMethod;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K9 (V43), independent tester 0: what the implementer's tests leave open.
 * <ul>
 *   <li>An edit that reorders the photos of a post or a place review writes {@code media.sort_order} through
 *   {@code setMediaOrder(…, id, …) WHERE blog_id|review_id = ?}, and the pages read that order (post page, Blog card,
 *   Map reviews).</li>
 *   <li>{@code keepMediaIds} naming a file of another post or review never moves or touches that file.</li>
 *   <li>Two writers racing for one free file ({@code linkMedia}'s guarded UPDATE): the second waits for the first's
 *   row lock and then attaches only if the first rolled back, under READ COMMITTED and REPEATABLE READ; the file never
 *   ends up with two owners.</li>
 * </ul>
 * Same properties and mock as {@code BlogWriteFlowTest} / {@code MediaLinkRulesFlowTest}, so the Spring context is
 * shared; against MySQL {@code asvsj_test}; no call to the internet.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MediaLinkTester0FlowTest {

    private static final String CSRF = "test-csrf-token";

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
    private PlatformTransactionManager transactions;
    @MockBean
    private ImageModerator moderator;

    private final List<Long> users = new ArrayList<>();
    private long author;
    private long other;
    private long topic;

    @BeforeEach
    void setUp() {
        when(moderator.engine()).thenReturn("OPENAI");
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{\"flagged\":false}"));
        author = user();
        other = user();
        topic = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Kinh nghiệm'",
                Long.class);
    }

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM blogs WHERE author_id = ?", id);           // media.blog_id set to NULL
            jdbc.update("DELETE FROM reviews WHERE author_id = ?", id);         // media.review_id set to NULL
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
    void aPostEditReordersItsPhotosAndNeverTakesAFileOfAnotherPostOrReview() throws Exception {
        String word = "k9t" + UUID.randomUUID().toString().substring(0, 8);
        long postA = created(mvc.perform(withCsrf(multipart("/api/blogs").file(json("post", postBody(word, null)))
                        .file(photo(40)).file(photo(50)).file(photo(60)))
                .session(session(author, "USER"))));
        long postB = created(mvc.perform(withCsrf(multipart("/api/blogs").file(json("post", postBody(word + "b", null)))
                        .file(photo(70)))
                .session(session(other, "USER"))));
        awaitBlog(postA, "PUBLISHED");
        awaitBlog(postB, "PUBLISHED");
        List<Long> a = filesOfPost(postA);
        assertThat(a).hasSize(3).isSorted();
        long b0 = filesOfPost(postB).get(0);
        long place = place(other);
        long review = review(other, place);
        String reviewKey = file(other);
        long r0 = mediaId(reviewKey);
        reviews.linkMedia(review, r0, 0);

        // keep a2, a0 in that order; b0 (another member's post) and r0 (a review) named too, a1 left out
        mvc.perform(withCsrf(multipart(HttpMethod.PUT, "/api/blogs/" + postA).file(json("post",
                        postBody(word, List.of(a.get(2), b0, r0, a.get(0))))))
                .session(session(author, "USER"))).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT status FROM blogs WHERE id = ?", String.class, postA))
                .isEqualTo("PUBLISHED");
        assertThat(filesOfPost(postA)).containsExactly(a.get(2), a.get(0));
        assertThat(owner(a.get(2))).isEqualTo(postA + " - 0 live");
        assertThat(owner(a.get(0))).isEqualTo(postA + " - 1 live");
        assertThat(owner(a.get(1))).isEqualTo("- - 1 deleted");                  // unlinked, slot kept, discarded
        assertThat(owner(b0)).isEqualTo(postB + " - 0 live");                    // untouched
        assertThat(owner(r0)).isEqualTo("- " + review + " 0 live");              // untouched

        // the post page and the Blog card read the new order; the other post still shows its photo
        String detail = body(mvc.perform(get("/api/blogs/" + postA)));
        assertThat(ids(detail, "$.data.media[*].id")).containsExactly(a.get(2), a.get(0));
        String feed = body(mvc.perform(get("/api/blogs?size=30&q=" + word)));
        assertThat(ids(feed, "$.data.items[?(@.id == " + postA + ")].media[*].id")).containsExactly(a.get(2), a.get(0));
        assertThat(ids(feed, "$.data.items[?(@.id == " + postB + ")].media[*].id")).containsExactly(b0);
        assertThat(mvc.perform(get("/media/" + key(b0))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(get("/media/" + key(a.get(1)))).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void aPlaceReviewEditReordersItsPhotosAndNeverTakesAFileOfAnotherReviewOrPost() throws Exception {
        long place = place(author);
        long mine = created(mvc.perform(withCsrf(multipart("/api/reviews").file(json("review",
                        "{\"placeId\":" + place + ",\"rating\":4,\"content\":\"Quán sạch, có ảnh thực đơn.\"}"))
                        .file(photo(40)).file(photo(50)))
                .session(session(author, "USER"))));
        long theirs = created(mvc.perform(withCsrf(multipart("/api/reviews").file(json("review",
                        "{\"placeId\":" + place + ",\"rating\":5,\"content\":\"Món ăn ngon, giá hợp lý.\"}"))
                        .file(photo(60)))
                .session(session(other, "USER"))));
        awaitReview(mine, "PUBLISHED");
        awaitReview(theirs, "PUBLISHED");
        List<Long> x = filesOfReview(mine);
        assertThat(x).hasSize(2).isSorted();
        long z = filesOfReview(theirs).get(0);
        long post = blog(other);
        String postKey = file(other);
        long p0 = mediaId(postKey);
        blogWrites.linkMedia(post, p0, 0);

        mvc.perform(withCsrf(put("/api/reviews/" + mine)).session(session(author, "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":4,\"content\":\"Quán sạch, có ảnh thực đơn.\",\"keepMediaIds\":["
                                + x.get(1) + "," + z + "," + p0 + "," + x.get(0) + "]}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, mine))
                .isEqualTo("PUBLISHED");
        assertThat(filesOfReview(mine)).containsExactly(x.get(1), x.get(0));
        assertThat(owner(x.get(1))).isEqualTo("- " + mine + " 0 live");
        assertThat(owner(x.get(0))).isEqualTo("- " + mine + " 1 live");
        assertThat(owner(z)).isEqualTo("- " + theirs + " 0 live");               // untouched
        assertThat(owner(p0)).isEqualTo(post + " - 0 live");                     // untouched

        String map = body(mvc.perform(get("/api/map/places/" + place + "/reviews")));
        assertThat(ids(map, "$.data.items[?(@.id == " + mine + ")].media[*].id")).containsExactly(x.get(1), x.get(0));
        assertThat(ids(map, "$.data.items[?(@.id == " + theirs + ")].media[*].id")).containsExactly(z);
        String edit = body(mvc.perform(get("/api/reviews/" + mine + "/edit").session(session(author, "USER"))));
        assertThat(ids(edit, "$.data.media[*].id")).containsExactly(x.get(1), x.get(0));
    }

    @Test
    void twoWritersRacingForOneFreeFileLeaveItWithOneOwner() throws Exception {
        for (int isolation : new int[]{TransactionDefinition.ISOLATION_READ_COMMITTED,
                TransactionDefinition.ISOLATION_REPEATABLE_READ}) {
            // the first commits: the second waited for its row lock, then found the file taken
            Race taken = race(isolation, true);
            assertThat(taken.secondError()).as("isolation %s", isolation).isInstanceOf(DataAccessException.class)
                    .hasRootCauseInstanceOf(IllegalStateException.class).hasMessageContaining("already attached");
            assertThat(owner(taken.fileId())).isEqualTo(taken.post() + " - 4 live");

            // the first rolls back: the second, still waiting, attaches the file
            Race free = race(isolation, false);
            assertThat(free.secondError()).as("isolation %s", isolation).isNull();
            assertThat(owner(free.fileId())).isEqualTo("- " + free.review() + " 7 live");
        }
    }

    // ---------------------------------------------------------------- helpers

    private record Race(long post, long review, long fileId, Throwable secondError) {
    }

    /**
     * A post-writer attaches a free file and holds its transaction open; a review-writer then tries the same file
     * (must wait: the guarded UPDATE locks the row); the first commits or rolls back, the second finishes.
     */
    private Race race(int isolation, boolean firstCommits) throws Exception {
        long post = blog(author);
        long review = review(author, place(author));
        long fileId = mediaId(file(author));
        TransactionTemplate first = new TransactionTemplate(transactions);
        first.setIsolationLevel(isolation);
        first.setTimeout(30);
        TransactionTemplate second = new TransactionTemplate(transactions);
        second.setIsolationLevel(isolation);
        second.setTimeout(30);
        CountDownLatch linked = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> writerOne = pool.submit(() -> first.executeWithoutResult(s -> {
                blogWrites.linkMedia(post, fileId, 4);
                linked.countDown();
                try {
                    if (!finish.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the test never released the first writer");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                if (!firstCommits) {
                    s.setRollbackOnly();
                }
            }));
            assertThat(linked.await(20, TimeUnit.SECONDS)).isTrue();
            Future<Throwable> writerTwo = pool.submit(() -> {
                try {
                    second.executeWithoutResult(s -> reviews.linkMedia(review, fileId, 7));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Thread.sleep(800);
            assertThat(writerTwo.isDone()).as("the second writer waits for the first's row lock").isFalse();
            finish.countDown();
            writerOne.get(30, TimeUnit.SECONDS);
            Throwable error = writerTwo.get(30, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT MAX(link_count) FROM media WHERE id = ?", Integer.class, fileId))
                    .isEqualTo(1);
            return new Race(post, review, fileId, error);
        } finally {
            finish.countDown();
            pool.shutdownNow();
        }
    }

    /** "blog_id review_id sort_order live|deleted" of a file, NULL as "-". */
    private String owner(long fileId) {
        return jdbc.queryForObject("""
                SELECT CONCAT(IFNULL(blog_id, '-'), ' ', IFNULL(review_id, '-'), ' ', sort_order, ' ',
                              IF(deleted_at IS NULL, 'live', 'deleted'))
                FROM media WHERE id = ?""", String.class, fileId);
    }

    private List<Long> filesOfPost(long postId) {
        return jdbc.queryForList("""
                SELECT id FROM media WHERE blog_id = ? AND deleted_at IS NULL ORDER BY sort_order, id""",
                Long.class, postId);
    }

    private List<Long> filesOfReview(long reviewId) {
        return jdbc.queryForList("""
                SELECT id FROM media WHERE review_id = ? AND deleted_at IS NULL ORDER BY sort_order, id""",
                Long.class, reviewId);
    }

    private String key(long fileId) {
        return jdbc.queryForObject("SELECT storage_key FROM media WHERE id = ?", String.class, fileId);
    }

    private long mediaId(String key) {
        return jdbc.queryForObject("SELECT id FROM media WHERE storage_key = ?", Long.class, key);
    }

    private void awaitBlog(long id, String status) {
        await().atMost(Duration.ofSeconds(15)).until(() -> status.equals(
                jdbc.queryForObject("SELECT status FROM blogs WHERE id = ?", String.class, id)));
    }

    private void awaitReview(long id, String status) {
        await().atMost(Duration.ofSeconds(15)).until(() -> status.equals(
                jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, id)));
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

    private long blog(long authorId) {
        String title = "K9 tester " + UUID.randomUUID();
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status) VALUES (?, 'POST', ?, 'Ảnh', "
                + "'PUBLISHED')", authorId, title);
        return jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
    }

    /** An ACTIVE place in Japan, away from other tests' places. */
    private long place(long createdBy) {
        String name = "K9 tester quán " + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", name, 33 + ThreadLocalRandom.current().nextDouble(3),
                131 + ThreadLocalRandom.current().nextDouble(8), createdBy);
        return jdbc.queryForObject("SELECT id FROM places WHERE name_vi = ?", Long.class, name);
    }

    private long review(long authorId, long placeId) {
        jdbc.update("""
                INSERT INTO reviews (author_id, place_id, rating, content, status)
                VALUES (?, ?, 5, 'Quán ngon, có ảnh thực đơn.', 'PUBLISHED')""", authorId, placeId);
        return jdbc.queryForObject("SELECT id FROM reviews WHERE author_id = ? AND place_id = ?", Long.class,
                authorId, placeId);
    }

    private long user() {
        String email = "k9t0-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K9 Tester', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private String postBody(String word, List<Long> keepMediaIds) {
        return "{\"title\":\"Ảnh khu phố " + word + "\",\"content\":\"Ba ảnh khu phố mình ở, " + word
                + ".\",\"topicIds\":[" + topic + "],\"placeIds\":[]"
                + (keepMediaIds == null ? "" : ",\"keepMediaIds\":" + keepMediaIds) + "}";
    }

    private static List<Long> ids(String json, String path) {
        List<Number> found = JsonPath.read(json, path);
        return found.stream().map(Number::longValue).toList();
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static MockMultipartFile json(String part, String body) {
        return new MockMultipartFile(part, "", "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile photo(int width) throws Exception {
        BufferedImage img = new BufferedImage(width, 48, BufferedImage.TYPE_INT_RGB);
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
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K9 Tester", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
