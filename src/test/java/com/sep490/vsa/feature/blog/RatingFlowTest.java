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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Đánh giá từ cộng đồng" ({@link Ratings}): Members give 1–5 stars to the posts, comments and answers of others
 * ({@code PUT|DELETE /api/blogs|comments/{id}/rating}; questions are not rated); the post page, its comments and the
 * Blog's cards show the average once {@code rating_min_count} (3) ratings exist, counting raters whose account is
 * ACTIVE only, and the Blog sorts by it ("Đánh giá cao"). Runs on its own MySQL database; every post is found through a
 * word only this test uses.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_rating_test_20261209?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class RatingFlowTest {

    private static final String CSRF = "test-csrf-token";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private long author;
    private long a;
    private long b;
    private long c;
    private long staff;
    private final List<Long> blogs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // letters only, so the accent-folding search matches it exactly
        word = "rating" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user("USER");
        a = user("USER");
        b = user("USER");
        c = user("USER");
        staff = user("MODERATOR");
    }

    @AfterEach
    void cleanUp() {
        // ratings, comments and their ratings go with the post (ON DELETE CASCADE), comments newest first
        blogs.forEach(id -> {
            jdbc.update("DELETE FROM comments WHERE blog_id = ? AND parent_id IS NOT NULL", id);
            jdbc.update("DELETE FROM comments WHERE blog_id = ?", id);
            jdbc.update("DELETE FROM blogs WHERE id = ?", id);
        });
    }

    @Test
    void theAverageShowsFromThreeRatingsAndFollowsChangesAndRemovals() throws Exception {
        long post = blog("POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";

        // One rating: counted, but no average yet; the rater sees their own stars
        Map<String, Object> first = rating(rate(path, a, 5));
        assertThat(first).containsEntry("count", 1).containsEntry("needed", 2).containsEntry("mine", 5);
        assertThat(first.get("average")).isNull();
        assertThat(first.get("level")).isNull();
        assertThat(first.get("distribution")).isNull();

        rate(path, b, 4);
        Map<String, Object> third = rating(rate(path, c, 4));
        assertThat(third).containsEntry("count", 3).containsEntry("needed", 0).containsEntry("level", "HIGH")
                .containsEntry("mine", 4).containsEntry("distribution", List.of(0, 0, 0, 2, 1));
        assertThat(((Number) third.get("average")).doubleValue()).isEqualTo(4.3);

        // The post page: the same numbers, "mine" for the viewer only
        Map<String, Object> page = detailRating("/api/blogs/" + post, session(a, "USER"));
        assertThat(((Number) page.get("average")).doubleValue()).isEqualTo(4.3);
        assertThat(page).containsEntry("count", 3).containsEntry("mine", 5);
        assertThat(detailRating("/api/blogs/" + post, null)).containsEntry("mine", null).containsEntry("count", 3);
        assertThat(detailRating("/api/blogs/" + post, session(author, "USER"))).containsEntry("mine", null);

        // Changing one's stars replaces them (one rating per member); (1 + 4 + 4) / 3 = 3.0
        Map<String, Object> changed = rating(rate(path, a, 1));
        assertThat(((Number) changed.get("average")).doubleValue()).isEqualTo(3.0);
        assertThat(changed).containsEntry("count", 3).containsEntry("level", "MEDIUM").containsEntry("mine", 1)
                .containsEntry("distribution", List.of(1, 0, 0, 2, 0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING'", Integer.class, post))
                .isEqualTo(3);

        // Removing it hides the average again
        Map<String, Object> removed = rating(send(delete(path), a, status().isOk()));
        assertThat(removed).containsEntry("count", 2).containsEntry("needed", 1).containsEntry("mine", null);
        assertThat(removed.get("average")).isNull();
        send(delete(path), a, status().isOk());                       // removing twice changes nothing
    }

    @Test
    void lowAveragesAreMarkedLowAndLockedRatersDropOut() throws Exception {
        long post = blog("POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        rate(path, a, 1);
        rate(path, b, 2);
        Map<String, Object> low = rating(rate(path, c, 2));
        assertThat(low).containsEntry("level", "LOW");
        assertThat(((Number) low.get("average")).doubleValue()).isEqualTo(1.7);

        // A locked account's stars stop counting (nothing deleted) and count again once it is unlocked
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", a);
        Map<String, Object> locked = detailRating("/api/blogs/" + post, null);
        assertThat(locked).containsEntry("count", 2).containsEntry("needed", 1);
        assertThat(locked.get("average")).isNull();
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", a);
        assertThat(detailRating("/api/blogs/" + post, null)).containsEntry("count", 3).containsEntry("level", "LOW");
    }

    @Test
    void onlyMembersRateOthersPublishedContentWithOneToFiveStars() throws Exception {
        long post = blog("POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";

        assertThat(message(send(put(path).content("{\"stars\":5}"), author, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        // Only a JSON whole number 1–5 (RT-09): no decimal, text or boolean, even when it reads as a valid number
        for (String body : List.of("{\"stars\":0}", "{\"stars\":6}", "{}", "{\"stars\":null}", "{\"stars\":4.5}",
                "{\"stars\":5.0}", "{\"stars\":1e0}", "{\"stars\":\"4\"}", "{\"stars\":true}", "{\"stars\":[5]}",
                "{\"stars\":4294967301}", "null")) {
            assertThat(message(send(put(path).content(body), a, status().isBadRequest()))).as(body)
                    .isEqualTo(Ratings.BAD_STARS);
        }
        assertThat(message(send(put(path), a, status().isBadRequest()))).isEqualTo(Ratings.BAD_STARS);
        send(put(path).content("{\"stars\":5}"), staff, "MODERATOR", status().isForbidden());
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"stars\":5}")
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(status().isUnauthorized());

        // A post that is not published, a question through the Blog's path, a missing post: 404
        long waiting = blog("POST", "PROCESSING");
        send(put("/api/blogs/" + waiting + "/rating").content("{\"stars\":5}"), a, status().isNotFound());
        long question = blog("QA", "PUBLISHED");
        assertThat(message(send(put("/api/blogs/" + question + "/rating").content("{\"stars\":5}"), a,
                status().isNotFound()))).isEqualTo(BlogDetailService.NOT_FOUND);
        send(delete("/api/blogs/" + question + "/rating"), a, status().isNotFound());
        send(put("/api/blogs/999999999/rating").content("{\"stars\":5}"), a, status().isNotFound());
        // Questions are not rated (RT-05): their own rating path is gone and answers 404, never 500
        for (long id : List.of(question, post)) {
            send(put("/api/questions/" + id + "/rating").content("{\"stars\":5}"), a, status().isNotFound());
            send(delete("/api/questions/" + id + "/rating"), a, status().isNotFound());
        }
        // A post of a locked author is hidden, so it cannot be rated either
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", author);
        send(put(path).content("{\"stars\":5}"), a, status().isNotFound());
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", author);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id IN (?, ?, ?) AND kind = 'RATING'", Integer.class,
                post, waiting, question)).isZero();
    }

    @Test
    void commentsAndAnswersHaveTheirOwnStars() throws Exception {
        long question = blog("QA", "PUBLISHED");
        long answer = comment(question, b, null);
        long reply = comment(question, c, answer);
        String path = "/api/comments/" + answer + "/rating";

        assertThat(message(send(put(path).content("{\"stars\":4}"), b, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        rate(path, a, 5);
        rate(path, c, 4);
        Map<String, Object> shown = rating(rate(path, author, 5));       // the asker may rate answers
        assertThat(shown).containsEntry("count", 3).containsEntry("level", "HIGH").containsEntry("mine", 5);
        assertThat(((Number) shown.get("average")).doubleValue()).isEqualTo(4.7);
        rate("/api/comments/" + reply + "/rating", a, 2);

        // The question page carries each comment's rating; the question itself has none (questions are not rated)
        String page = body(get("/api/questions/" + question).session(session(a, "USER")));
        List<Map<String, Object>> answerRating = JsonPath.read(page, "$.data.comments[?(@.id == " + answer + ")].rating");
        assertThat(answerRating).hasSize(1);
        assertThat(answerRating.get(0)).containsEntry("count", 3).containsEntry("mine", 5);
        List<Map<String, Object>> replies = JsonPath.read(page, "$.data.comments[0].replies[*].rating");
        assertThat(replies.get(0)).containsEntry("count", 1).containsEntry("mine", 2).containsEntry("needed", 2);
        assertThat((Object) JsonPath.read(page, "$.data.rating")).isNull();

        // Removing one's stars on a comment; a deleted comment that keeps its reply as a placeholder loses its stars
        assertThat(rating(send(delete(path), c, status().isOk()))).containsEntry("count", 2);
        send(delete("/api/comments/" + answer), b, status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'RATING'", Integer.class,
                answer)).isZero();
        String after = body(get("/api/questions/" + question));
        assertThat((Object) JsonPath.read(after, "$.data.comments[0].rating")).isNull();
        send(put(path).content("{\"stars\":3}"), a, status().isNotFound());
    }

    @Test
    void cardsCarryTheAverageAndTheListsSortByIt() throws Exception {
        long best = blog("POST", "PUBLISHED");          // 5, 5, 5 → (15 + 9) / 6 = 4.0
        long single = blog("POST", "PUBLISHED");        // 5 → (5 + 9) / 4 = 3.5
        long none = blog("POST", "PUBLISHED");          // → 9 / 3 = 3.0
        long worst = blog("POST", "PUBLISHED");         // 1, 1, 1 → (3 + 9) / 6 = 2.0
        for (long rater : List.of(a, b, c)) {
            rate("/api/blogs/" + best + "/rating", rater, 5);
            rate("/api/blogs/" + worst + "/rating", rater, 1);
        }
        rate("/api/blogs/" + single + "/rating", a, 5);

        String list = body(get("/api/blogs?size=30&sort=RATING&q=" + word));
        assertThat(ids(list)).containsExactly(best, single, none, worst);
        assertThat(card(list, best)).containsEntry("count", 3).containsEntry("level", "HIGH")
                .containsEntry("distribution", null).containsEntry("mine", null);
        assertThat(card(list, single)).containsEntry("count", 1).containsEntry("average", null);
        assertThat(card(list, none)).containsEntry("count", 0).containsEntry("needed", 3);
        assertThat(card(list, worst)).containsEntry("level", "LOW");
        // the other sorts still work and still carry the rating
        assertThat(ids(body(get("/api/blogs?size=30&sort=NEWEST&q=" + word)))).containsExactly(worst, none, single, best);

        // Hỏi-Đáp has no "Đánh giá cao" any more: sort=RATING lists the newest first, and stars a question got before
        // (rows written here directly, as a manual test could have left them) are neither read nor shown on its card
        long asked = blog("QA", "PUBLISHED");
        long plain = blog("QA", "PUBLISHED");
        for (long rater : List.of(a, b, c)) {
            jdbc.update("INSERT INTO interactions (blog_id, user_id, kind, value) VALUES (?, ?, 'RATING', 5)", asked, rater);
        }
        String questions = body(get("/api/questions?size=30&sort=RATING&q=" + word));
        assertThat(ids(questions)).containsExactly(plain, asked);
        List<Object> questionRatings = JsonPath.read(questions, "$.data.items[*].rating");
        assertThat(questionRatings).isEmpty();
        assertThat(questions).doesNotContain("\"rating\"");
        assertThat((Object) JsonPath.read(body(get("/api/questions/" + asked)), "$.data.rating")).isNull();
    }

    @Test
    void oneMailboxGivesOneRatingPerItem() throws Exception {
        String box = "box" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        long writer = user("USER", box + "@test.local");
        long post = blog(writer, "POST", "PUBLISHED");
        long note = comment(post, a, null);
        String path = "/api/blogs/" + post + "/rating";

        // The author's second account ("+tag" of the same mailbox) is the author (R1), on a post and on a comment
        long writerAlt = user("USER", box + "+alt@test.local");
        assertThat(message(send(put(path).content("{\"stars\":5}"), writerAlt, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        long writerNote = comment(post, writer, null);
        assertThat(message(send(put("/api/comments/" + writerNote + "/rating").content("{\"stars\":5}"), writerAlt,
                status().isBadRequest()))).isEqualTo(Ratings.OWN_CONTENT);

        // Two accounts of one Gmail mailbox (dots, "+tag", case, googlemail.com): the second is refused (R2)
        long first = user("USER", "An.Nguyen" + box + "+x@GoogleMail.com");
        long second = user("USER", "annguyen" + box + "@gmail.com");
        rate(path, first, 4);
        assertThat(message(send(put(path).content("{\"stars\":2}"), second, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        rate(path, first, 5);                                          // the first may still change its stars
        rate("/api/comments/" + note + "/rating", second, 3);          // the rule is per item
        assertThat(message(send(put("/api/comments/" + note + "/rating").content("{\"stars\":3}"), first,
                status().isBadRequest()))).isEqualTo(Ratings.SAME_MAILBOX);

        // A locked second account still blocks; removing one's stars is never refused, and frees the item
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", first);
        assertThat(message(send(put(path).content("{\"stars\":2}"), second, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", first);
        send(delete(path), first, status().isOk());
        rate(path, second, 2);
        send(delete("/api/comments/" + note + "/rating"), second, status().isOk());

        // Dots count outside Gmail: "d.o…@test.local" and "do…@test.local" are two mailboxes
        rate(path, user("USER", "d.o" + box + "@test.local"), 3);
        rate(path, user("USER", "do" + box + "@test.local"), 3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING'", Integer.class, post))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE comment_id IN (?, ?) AND kind = 'RATING'",
                Integer.class, note, writerNote)).isZero();
    }

    @Test
    void deletingTheAccountDeletesTheStarsItGave() throws Exception {
        long post = blog("POST", "PUBLISHED");
        long note = comment(post, b, null);
        rate("/api/blogs/" + post + "/rating", a, 4);
        rate("/api/comments/" + note + "/rating", a, 2);
        rate("/api/blogs/" + post + "/rating", c, 5);

        send(delete("/api/me"), a, status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND blog_id IS NOT NULL", Integer.class, a))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND comment_id IS NOT NULL", Integer.class, a))
                .isZero();
        assertThat(detailRating("/api/blogs/" + post, null)).containsEntry("count", 1);
    }

    // ---------------------------------------------------------------- helpers

    private long user(String role) {
        return user(role, "rating-" + UUID.randomUUID() + "@test.local");
    }

    private long user(String role, String email) {
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Rating Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long blog(String type, String status) {
        return blog(author, type, status);
    }

    private long blog(long authorId, String type, String status) {
        // one second apart, so "Mới nhất" has a fixed order
        Instant created = Instant.now().minus(Duration.ofHours(1)).plusSeconds(blogs.size());
        jdbc.update("INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                authorId, type, "Đánh giá " + word + " " + blogs.size(), "Nội dung " + word, status,
                Timestamp.from(created), Timestamp.from(created));
        long id = jdbc.queryForObject("SELECT MAX(id) FROM blogs WHERE author_id = ?", Long.class, authorId);
        blogs.add(id);
        return id;
    }

    private long comment(long blogId, long writer, Long parentId) {
        jdbc.update("INSERT INTO comments (blog_id, author_id, parent_id, content, status) VALUES (?, ?, ?, ?, 'PUBLISHED')",
                blogId, writer, parentId, "Trả lời " + word);
        return jdbc.queryForObject("SELECT MAX(id) FROM comments WHERE blog_id = ?", Long.class, blogId);
    }

    private String rate(String path, long userId, int stars) throws Exception {
        return send(put(path).content("{\"stars\":" + stars + "}"), userId, status().isOk());
    }

    private String send(MockHttpServletRequestBuilder request, long userId, ResultMatcher expected) throws Exception {
        return send(request, userId, "USER", expected);
    }

    private String send(MockHttpServletRequestBuilder request, long userId, String role, ResultMatcher expected)
            throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).session(session(userId, role))
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(expected).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private Map<String, Object> detailRating(String path, MockHttpSession session) throws Exception {
        MockHttpServletRequestBuilder request = get(path);
        if (session != null) {
            request.session(session);
        }
        return cast(JsonPath.read(body(request), "$.data.rating"));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> rating(String json) {
        return cast(JsonPath.read(json, "$.data"));
    }

    private static String message(String json) {
        return JsonPath.read(json, "$.message");
    }

    private static List<Long> ids(String json) {
        List<Number> ids = JsonPath.read(json, "$.data.items[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    /** The rating of the card with this id. */
    private static Map<String, Object> card(String json, long id) {
        List<Map<String, Object>> cards = JsonPath.read(json, "$.data.items[?(@.id == " + id + ")].rating");
        assertThat(cards).as("card %d", id).hasSize(1);
        return cards.get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }

    private static MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "u" + userId + "@test.local", "Rating Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
    }
}
