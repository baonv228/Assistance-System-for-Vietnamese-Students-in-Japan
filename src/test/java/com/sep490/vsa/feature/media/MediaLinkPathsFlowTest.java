package com.sep490.vsa.feature.media;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.ImageModerator.Verdict;
import com.sep490.vsa.feature.report.ReportCaseService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K9 (V43): the paths that read or write {@code media.blog_id} / {@code media.review_id} and that no other test
 * runs end to end (K9 exam correction 3): event reviews (their files, the album, reorder and removal on edit, a deleted
 * event), the files of a report case for the Moderator, the daily purge of removed content and the merge of two places
 * reviewed by one member. Against MySQL ({@code asvsj_test}).
 * <p>
 * Same properties and mock as {@code BlogWriteFlowTest}, so the context is shared: the photo scanner is a mock that
 * passes every photo.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MediaLinkPathsFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final String PUBLIC = "max-age=86400, public";
    private static final String OWNER_ONLY = "no-store, private";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MediaStorage storage;
    @Autowired
    private ReportCaseService reportCases;
    @MockBean
    private ImageModerator moderator;

    private final List<Long> users = new ArrayList<>();
    private final List<Long> eventIds = new ArrayList<>();
    private long author;
    private long other;
    private long mod;

    @BeforeEach
    void setUp() {
        when(moderator.engine()).thenReturn("OPENAI");
        when(moderator.check(any(byte[].class))).thenReturn(new Verdict("PASS", "{\"flagged\":false}"));
        author = user("USER");
        other = user("USER");
        mod = user("MODERATOR");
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
            // Merged places first: they point at the place they were merged into
            jdbc.update("DELETE FROM places WHERE created_by = ? ORDER BY merged_into_id IS NULL", id);
            for (String key : jdbc.queryForList("SELECT storage_key FROM media WHERE owner_id = ?", String.class, id)) {
                storage.delete(key);
            }
            jdbc.update("DELETE FROM media WHERE owner_id = ?", id);
        }
    }

    @Test
    void anEventReviewKeepsItsPhotosInOrderThroughEditsAndHidesThemWithTheEvent() throws Exception {
        LocalDate yesterday = LocalDate.now(ZoneId.of("Asia/Tokyo")).minusDays(1);
        long event = event(yesterday);
        long review = created(mvc.perform(withCsrf(multipart("/api/events/" + event + "/reviews")
                        .file(json("review", "{\"rating\":5,\"content\":\"Lễ hội đông vui, pháo hoa đẹp.\"}"))
                        .file(photo(10)).file(photo(20)))
                .session(session(author, "USER"))));
        awaitStatus(review, "PUBLISHED");
        List<Long> files = filesOfReview(review);
        assertThat(files).hasSize(2);
        long first = files.get(0);
        long second = files.get(1);
        assertThat(files).isSorted();                                    // upload order: sort 0, 1

        // the review and the album list them in that order
        String detail = body(mvc.perform(get("/api/events/" + event)));
        assertThat(ids(detail, "$.data.reviews[?(@.id == " + review + ")].media[*].id")).containsExactly(first, second);
        assertThat(JsonPath.<List<String>>read(detail, "$.data.album[*].url"))
                .containsExactly("/media/" + key(first), "/media/" + key(second));

        // reordered, plus a new photo: second, first, new
        mvc.perform(withCsrf(multipart(HttpMethod.PUT, "/api/event-reviews/" + review)
                        .file(json("review", "{\"rating\":5,\"content\":\"Lễ hội đông vui, pháo hoa đẹp.\",\"keepMediaIds\":["
                                + second + "," + first + "]}"))
                        .file(photo(30)))
                .session(session(author, "USER"))).andExpect(status().isOk());
        awaitStatus(review, "PUBLISHED");
        List<Long> reordered = filesOfReview(review);
        assertThat(reordered).hasSize(3).startsWith(second, first);
        long added = reordered.get(2);
        detail = body(mvc.perform(get("/api/events/" + event)));
        assertThat(ids(detail, "$.data.reviews[?(@.id == " + review + ")].media[*].id"))
                .containsExactly(second, first, added);
        assertThat(JsonPath.<List<String>>read(detail, "$.data.album[*].url"))
                .containsExactly("/media/" + key(second), "/media/" + key(first), "/media/" + key(added));

        // only the first kept: the other two leave the review, marked deleted
        mvc.perform(withCsrf(put("/api/event-reviews/" + review)).session(session(author, "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":5,\"content\":\"Lễ hội đông vui, pháo hoa đẹp.\",\"keepMediaIds\":[" + first
                                + "]}"))
                .andExpect(status().isOk());
        assertThat(filesOfReview(review)).containsExactly(first);
        assertThat(jdbc.queryForObject("SELECT sort_order FROM media WHERE id = ?", Integer.class, first)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(review_id IS NULL, deleted_at IS NOT NULL) FROM media WHERE id IN (?, ?)""",
                String.class, second, added)).containsExactly("11", "11");
        assertThat(storage.resource(key(second))).isNull();

        // public while the event is shown; once it is deleted only the owner still gets the file
        assertThat(fetch(key(first), null).getHeader("Cache-Control")).isEqualTo(PUBLIC);
        jdbc.update("UPDATE events SET deleted_at = UTC_TIMESTAMP() WHERE id = ?", event);
        assertThat(fetch(key(first), null).getStatus()).isEqualTo(404);
        assertThat(fetch(key(first), session(other, "USER")).getStatus()).isEqualTo(404);
        MockHttpServletResponse mine = fetch(key(first), session(author, "USER"));
        assertThat(mine.getStatus()).isEqualTo(200);
        assertThat(mine.getHeader("Cache-Control")).isEqualTo(OWNER_ONLY);
    }

    @Test
    void theModeratorSeesTheFilesOfAReportedPostInItsOrderWhileTheCaseIsOpen() throws Exception {
        long post = blog("PUBLISHED");
        long late = file(author, "blog");
        long early = file(author, "blog");
        jdbc.update("UPDATE media SET blog_id = ?, sort_order = 1 WHERE id = ?", post, late);
        jdbc.update("UPDATE media SET blog_id = ?, sort_order = 0 WHERE id = ?", post, early);
        long kase = reportCase("BLOG", post);

        String detail = body(mvc.perform(get("/api/moderator/reports/" + kase).session(session(mod, "MODERATOR"))));
        assertThat(ids(detail, "$.data.media[*].id")).containsExactly(early, late);
        assertThat(JsonPath.<List<String>>read(detail, "$.data.media[*].url"))
                .containsExactly("/media/" + key(early), "/media/" + key(late));

        jdbc.update("UPDATE blogs SET status = 'HIDDEN' WHERE id = ?", post);
        assertStaffOnly(key(early));

        moderatorAct(kase, "dismiss").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM blogs WHERE id = ?", String.class, post)).isEqualTo("PUBLISHED");
        jdbc.update("UPDATE blogs SET status = 'HIDDEN' WHERE id = ?", post);
        assertThat(fetch(key(early), session(mod, "MODERATOR")).getStatus()).isEqualTo(404);
    }

    @Test
    void theModeratorSeesTheFilesOfAReportedReviewWhileTheCaseIsOpen() throws Exception {
        long place = place("K9 quán " + UUID.randomUUID(), 35.1 + ThreadLocalRandom.current().nextDouble(0.5), 136.5);
        long review = review(author, place, Instant.now());
        long late = file(author, "review");
        long early = file(author, "review");
        jdbc.update("UPDATE media SET review_id = ?, sort_order = 1 WHERE id = ?", review, late);
        jdbc.update("UPDATE media SET review_id = ?, sort_order = 0 WHERE id = ?", review, early);
        long kase = reportCase("REVIEW", review);

        String detail = body(mvc.perform(get("/api/moderator/reports/" + kase).session(session(mod, "MODERATOR"))));
        assertThat(ids(detail, "$.data.media[*].id")).containsExactly(early, late);

        jdbc.update("UPDATE reviews SET status = 'HIDDEN' WHERE id = ?", review);
        assertStaffOnly(key(late));

        moderatorAct(kase, "dismiss").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, review))
                .isEqualTo("PUBLISHED");
        jdbc.update("UPDATE reviews SET status = 'HIDDEN' WHERE id = ?", review);
        assertThat(fetch(key(late), session(mod, "MODERATOR")).getStatus()).isEqualTo(404);
    }

    @Test
    void thePurgeOfRemovedContentKeepsTheirMediaRowsUnlinkedAndDeletesTheFiles() {
        Timestamp past = Timestamp.from(Instant.now().minus(Duration.ofDays(1)));
        long post = blog("REMOVED");
        jdbc.update("UPDATE blogs SET purge_at = ? WHERE id = ?", past, post);
        long postFile = file(author, "blog");
        long postFileToo = file(author, "blog");
        jdbc.update("UPDATE media SET blog_id = ?, sort_order = 0 WHERE id = ?", post, postFile);
        jdbc.update("UPDATE media SET blog_id = ?, sort_order = 1 WHERE id = ?", post, postFileToo);
        long place = place("K9 quán " + UUID.randomUUID(), 34.1 + ThreadLocalRandom.current().nextDouble(0.5), 133.5);
        long review = review(author, place, Instant.now());
        jdbc.update("UPDATE reviews SET status = 'REMOVED', purge_at = ? WHERE id = ?", past, review);
        long reviewFile = file(author, "review");
        jdbc.update("UPDATE media SET review_id = ? WHERE id = ?", review, reviewFile);
        List<String> keys = List.of(key(postFile), key(postFileToo), key(reviewFile));

        // other tests may have left expired rows: run until this test's rows are gone (200 of each a run)
        for (int run = 0; run < 20 && jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM blogs WHERE id = ?) + (SELECT COUNT(*) FROM reviews WHERE id = ?)""",
                Integer.class, post, review) > 0; run++) {
            reportCases.purgeRemoved();
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE id = ?", Integer.class, post)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE id = ?", Integer.class, review)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(link_count, deleted_at IS NOT NULL) FROM media WHERE id IN (?, ?, ?)""", String.class,
                postFile, postFileToo, reviewFile)).containsExactly("01", "01", "01");
        for (String key : keys) {
            assertThat(storage.resource(key)).isNull();
        }
    }

    @Test
    void mergingTwoPlacesDropsTheOlderReviewOfOneMemberWithItsPhoto() throws Exception {
        double lat = 34.6 + ThreadLocalRandom.current().nextDouble(0.5);
        double lng = 135.2 + ThreadLocalRandom.current().nextDouble(0.5);
        String word = UUID.randomUUID().toString().substring(0, 8);
        long kept = place("Phở Hà Nội " + word, lat, lng);
        long merged = place("Pho Ha Noi " + word, lat + 0.0001, lng);
        long olderReview = review(author, merged, Instant.now().minus(Duration.ofDays(9)));
        long newerReview = review(author, kept, Instant.now().minus(Duration.ofDays(1)));
        long olderPhoto = file(author, "review");
        long newerPhoto = file(author, "review");
        jdbc.update("UPDATE media SET review_id = ? WHERE id = ?", olderReview, olderPhoto);
        jdbc.update("UPDATE media SET review_id = ? WHERE id = ?", newerReview, newerPhoto);

        mvc.perform(withCsrf(post("/api/moderator/merges")).session(session(mod, "MODERATOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keptId\":" + kept + ",\"mergedId\":" + merged + ",\"fields\":{},\"confirmed\":true}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE id = ?", Integer.class, olderReview)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(link_count, deleted_at IS NOT NULL) FROM media WHERE id = ?""", String.class, olderPhoto))
                .isEqualTo("01");
        assertThat(storage.resource(key(olderPhoto))).isNull();
        String reviews = body(mvc.perform(get("/api/map/places/" + kept + "/reviews")));
        assertThat(JsonPath.<List<String>>read(reviews, "$.data.items[*].media[*].url"))
                .containsExactly("/media/" + key(newerPhoto));
        assertThat(fetch(key(newerPhoto), null).getHeader("Cache-Control")).isEqualTo(PUBLIC);
    }

    // ---------------------------------------------------------------- helpers

    /** Shown to an active Moderator (no-store) while the case is open; another member and guests get 404. */
    private void assertStaffOnly(String key) throws Exception {
        MockHttpServletResponse staff = fetch(key, session(mod, "MODERATOR"));
        assertThat(staff.getStatus()).isEqualTo(200);
        assertThat(staff.getHeader("Cache-Control")).isEqualTo(OWNER_ONLY);
        assertThat(fetch(key, session(other, "USER")).getStatus()).isEqualTo(404);
        assertThat(fetch(key, null).getStatus()).isEqualTo(404);
    }

    private MockHttpServletResponse fetch(String key, MockHttpSession session) throws Exception {
        MockHttpServletRequestBuilder request = get("/media/" + key);
        return mvc.perform(session == null ? request : request.session(session)).andReturn().getResponse();
    }

    private ResultActions moderatorAct(long caseId, String action) throws Exception {
        return mvc.perform(withCsrf(post("/api/moderator/reports/" + caseId + "/" + action))
                .session(session(mod, "MODERATOR")).contentType(MediaType.APPLICATION_JSON).content("{}"));
    }

    /** An open Moderator case with one report of {@code other} (as a Member's report makes it). */
    private long reportCase(String type, long targetId) {
        jdbc.update("""
                INSERT INTO report_cases (target_type, target_id, handler_role, report_count, priority)
                VALUES (?, ?, 'MODERATOR', 1, 'NORMAL')""", type, targetId);
        long id = jdbc.queryForObject("""
                SELECT id FROM report_cases WHERE target_type = ? AND target_id = ? AND status = 'OPEN'""",
                Long.class, type, targetId);
        long reason = jdbc.queryForObject("SELECT MIN(id) FROM reason_options WHERE scope = 'REPORT'", Long.class);
        jdbc.update("INSERT INTO reports (case_id, reporter_id, reason_id) VALUES (?, ?, ?)", id, other, reason);
        return id;
    }

    private void awaitStatus(long reviewId, String status) {
        await().atMost(Duration.ofSeconds(15)).until(() -> status.equals(
                jdbc.queryForObject("SELECT status FROM reviews WHERE id = ?", String.class, reviewId)));
    }

    /** The files of a review in the order its pages show them. */
    private List<Long> filesOfReview(long reviewId) {
        return jdbc.queryForList("""
                SELECT id FROM media WHERE review_id = ? AND deleted_at IS NULL ORDER BY sort_order, id""",
                Long.class, reviewId);
    }

    private String key(long mediaId) {
        return jdbc.queryForObject("SELECT storage_key FROM media WHERE id = ?", String.class, mediaId);
    }

    /** A stored photo that passed the scan and belongs to nothing yet. */
    private long file(long ownerId, String folder) {
        String key = folder + "/2026/12/" + UUID.randomUUID() + ".jpg";
        byte[] bytes = ("bytes of " + key).getBytes(StandardCharsets.UTF_8);
        storage.put(key, bytes);
        jdbc.update("""
                INSERT INTO media (owner_id, media_type, storage_key, mime_type, size_bytes, scan_status)
                VALUES (?, 'IMAGE', ?, 'image/jpeg', ?, 'PASSED')""", ownerId, key, bytes.length);
        return jdbc.queryForObject("SELECT id FROM media WHERE storage_key = ?", Long.class, key);
    }

    private long blog(String status) {
        String title = "K9 " + UUID.randomUUID();
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status) VALUES (?, 'POST', ?, 'Ảnh', ?)",
                author, title, status);
        return jdbc.queryForObject("SELECT id FROM blogs WHERE title = ?", Long.class, title);
    }

    private long place(String name, double lat, double lng) {
        jdbc.update("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", name, lat, lng, mod);
        // the newest: "Pho Ha Noi x" equals "Phở Hà Nội x" for the column's collation (accents ignored)
        return jdbc.queryForObject("SELECT MAX(id) FROM places WHERE name_vi = ?", Long.class, name);
    }

    private long review(long authorId, long placeId, Instant at) {
        jdbc.update("""
                INSERT INTO reviews (author_id, place_id, rating, content, status, created_at, updated_at)
                VALUES (?, ?, 4, 'Phở ngon, nước dùng trong.', 'PUBLISHED', ?, ?)""",
                authorId, placeId, Timestamp.from(at), Timestamp.from(at));
        return jdbc.queryForObject("SELECT id FROM reviews WHERE author_id = ? AND place_id = ?", Long.class,
                authorId, placeId);
    }

    private long event(LocalDate start) {
        String title = "K9 lễ hội " + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO events (title, start_date, end_date, location_name, created_by)
                VALUES (?, ?, ?, 'Tokyo', ?)""", title, start, start.plusDays(3), mod);
        long id = jdbc.queryForObject("SELECT id FROM events WHERE title = ?", Long.class, title);
        eventIds.add(id);
        return id;
    }

    private long user(String role) {
        String email = "k9-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K9 Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(String json, String path) {
        List<Number> found = JsonPath.read(json, path);
        return found.stream().map(Number::longValue).toList();
    }

    private static MockMultipartFile json(String part, String body) {
        return new MockMultipartFile(part, "", "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    /** A small PNG of one grey level (photos of one review are told apart by their ids, not their bytes). */
    private static MockMultipartFile photo(int grey) throws Exception {
        BufferedImage img = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 48; y++) {
                img.setRGB(x, y, (grey << 16) | (grey << 8) | grey);
            }
        }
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
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "K9 Test", role,
                "MODERATOR".equals(role) ? "/moderator" : "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
