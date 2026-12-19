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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Đánh giá từ cộng đồng", Phase 1 and the mailbox rules, written from the agreed contract: strict stars (RT-09),
 * questions no longer rated (RT-05 = Q-B), {@code rating_min_count} kept within 3–20 (RT-04), one mailbox counted as
 * one person (RT-02 R1/R2), what can and cannot be rated, who may rate, "Xóa tài khoản" (RT-10), the life of a rating
 * and the "Đánh giá cao" order. Same database and Spring context as {@link RatingFlowTest}; every post is found
 * through a word only this test uses, and the setting is put back to 3 after each test.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_rating_test_20261209?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class RatingRulesFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final String MIN_COUNT = "rating_min_count";
    private static final String FOUR = "{\"stars\":4}";
    private static final String FIVE = "{\"stars\":5}";
    private static final String MISSING_POST = "/api/blogs/999999999/rating";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private long author;
    private long a;
    private long b;
    private long c;
    private final List<Long> blogs = new ArrayList<>();
    private final Map<Long, String> emails = new HashMap<>();

    @BeforeEach
    void setUp() {
        // letters only, so the accent-folding search matches it exactly; "rrules" never occurs in RatingFlowTest's words
        word = "rrules" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user("USER");
        a = user("USER");
        b = user("USER");
        c = user("USER");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("UPDATE system_settings SET setting_value = '3' WHERE setting_key = ?", MIN_COUNT);
        // ratings, comments and their ratings go with the post (ON DELETE CASCADE), replies first
        blogs.forEach(id -> {
            jdbc.update("DELETE FROM comments WHERE blog_id = ? AND parent_id IS NOT NULL", id);
            jdbc.update("DELETE FROM comments WHERE blog_id = ?", id);
            jdbc.update("DELETE FROM blogs WHERE id = ?", id);
        });
    }

    // ---------------------------------------------------------------- 1. strict stars (RT-09)

    @Test
    void starsMustBeAWholeJsonNumberFromOneToFive() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";

        List<String> bad = List.of("{\"stars\":4.5}", "{\"stars\":5.0}", "{\"stars\":1e0}", "{\"stars\":\"4\"}",
                "{\"stars\":true}", "{\"stars\":null}", "{}", "{\"stars\":0}", "{\"stars\":6}", "{\"stars\":-1}",
                "{\"stars\":4294967297}", "{\"stars\":[4]}");
        for (String body : bad) {
            assertThat(message(send(put(path).content(body), a, status().isBadRequest())))
                    .as(body).isEqualTo(Ratings.BAD_STARS);
        }
        assertThat(message(send(put(path), a, status().isBadRequest()))).as("no body").isEqualTo(Ratings.BAD_STARS);
        assertThat(blogRows(post)).isZero();

        assertThat(rating(rate(path, a, 4))).containsEntry("count", 1).containsEntry("mine", 4);
        assertThat(blogRows(post)).isEqualTo(1);
        // a bad body later changes nothing
        assertThat(message(send(put(path).content("{\"stars\":2.0}"), a, status().isBadRequest())))
                .isEqualTo(Ratings.BAD_STARS);
        assertThat(blogStars(post, a)).isEqualTo(4);

        // the same rule for comments
        long comment = comment(post, b, null);
        String commentPath = "/api/comments/" + comment + "/rating";
        for (String body : List.of("{\"stars\":4.5}", "{\"stars\":\"5\"}")) {
            assertThat(message(send(put(commentPath).content(body), a, status().isBadRequest())))
                    .as(body).isEqualTo(Ratings.BAD_STARS);
        }
        assertThat(commentRows(comment)).isZero();
        rate(commentPath, a, 5);
        assertThat(commentRows(comment)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 2. questions are not rated (Q-B)

    @Test
    void questionsAreNotRatedButTheirAnswersAre() throws Exception {
        long older = blog(author, "QA", "PUBLISHED");
        long question = blog(author, "QA", "PUBLISHED");
        long answer = comment(question, b, null);
        // stars a question got before the rule (manual tests) stay in the table and show nowhere
        for (long rater : List.of(a, b, c)) {
            jdbc.update("INSERT INTO interactions (blog_id, user_id, kind, value) VALUES (?, ?, 'RATING', 5)", older, rater);
        }

        send(put("/api/questions/" + question + "/rating").content(FOUR), a, status().isNotFound());
        send(delete("/api/questions/" + question + "/rating"), a, status().isNotFound());
        send(put("/api/questions/" + older + "/rating").content(FOUR), a, status().isNotFound());
        send(put("/api/blogs/" + question + "/rating").content(FOUR), a, status().isNotFound());
        send(delete("/api/blogs/" + question + "/rating"), a, status().isNotFound());
        assertThat(blogRows(question)).isZero();
        assertThat(blogRows(older)).isEqualTo(3);

        // the question page: no rating of the question, each answer keeps its own
        Map<String, Object> page = cast(JsonPath.read(
                body(get("/api/questions/" + question).session(session(a, "USER"))), "$.data"));
        assertThat(page.get("rating")).isNull();
        Map<String, Object> rated = cast(JsonPath.read(body(get("/api/questions/" + older)), "$.data"));
        assertThat(rated.get("rating")).isNull();
        assertThat(commentRating("/api/questions/" + question, answer)).isNotNull().containsEntry("count", 0);
        assertThat(rating(rate("/api/comments/" + answer + "/rating", a, 4)))
                .containsEntry("count", 1).containsEntry("mine", 4);

        // the list: no rating on the cards, and "Đánh giá cao" is gone (answered in the newest-first order)
        String list = body(get("/api/questions?size=30&q=" + word));
        List<Map<String, Object>> cards = JsonPath.read(list, "$.data.items");
        assertThat(cards).hasSize(2).allSatisfy(card -> assertThat(card).doesNotContainKey("rating"));
        assertThat(ids(list)).containsExactly(question, older);
        assertThat(ids(body(get("/api/questions?size=30&sort=RATING&q=" + word)))).containsExactly(question, older);
    }

    // ---------------------------------------------------------------- 3. rating_min_count within 3–20 (RT-04)

    @Test
    void theAverageShowsFromTheSettingKeptWithinThreeToTwenty() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        String detail = "/api/blogs/" + post;
        rate(path, a, 5);
        rate(path, b, 4);

        // a stored 1 or 2 is read as 3: two ratings show no average
        for (String stored : List.of("1", "2")) {
            setMinCount(stored);
            Map<String, Object> two = detailRating(detail, null);
            assertThat(two).as(stored).containsEntry("count", 2).containsEntry("needed", 1);
            assertThat(two.get("average")).as(stored).isNull();
            assertThat(two.get("level")).as(stored).isNull();
            assertThat(two.get("distribution")).as(stored).isNull();
        }

        rate(path, c, 4);
        for (String stored : List.of("1", "2", "3")) {
            setMinCount(stored);
            Map<String, Object> three = detailRating(detail, null);
            assertThat(three).as(stored).containsEntry("count", 3).containsEntry("needed", 0)
                    .containsEntry("level", "HIGH");
            assertThat(average(three)).as(stored).isEqualTo(4.3);
        }

        // 5: three ratings are not enough, on the page, in the answer to a rating and on the cards
        setMinCount("5");
        Map<String, Object> answer = rating(rate(path, c, 4));
        assertThat(answer).containsEntry("count", 3).containsEntry("needed", 2).containsEntry("mine", 4);
        assertThat(answer.get("average")).isNull();
        assertThat(answer.get("level")).isNull();
        assertThat(answer.get("distribution")).isNull();
        assertThat(detailRating(detail, null)).containsEntry("needed", 2);
        Map<String, Object> card = card(body(get("/api/blogs?size=30&q=" + word)), post);
        assertThat(card).containsEntry("needed", 2);
        assertThat(card.get("average")).isNull();

        // a value stored above the range is read as 20
        setMinCount("25");
        assertThat(detailRating(detail, null)).containsEntry("count", 3).containsEntry("needed", 17);
    }

    @Test
    void theAdminSetsTheMinimumOnlyWithinThreeToTwenty() throws Exception {
        long admin = user("ADMIN");
        String path = "/api/admin/settings/" + MIN_COUNT;
        setMinCount("3");

        for (String value : List.of("1", "2", "21")) {
            send(put(path).content(settingBody(value)), admin, "ADMIN", status().isBadRequest());
            assertThat(setting()).as(value).isEqualTo("3");
        }
        send(put(path).content(settingBody("20")), admin, "ADMIN", status().is2xxSuccessful());
        assertThat(setting()).isEqualTo("20");
        send(put(path).content(settingBody("3")), admin, "ADMIN", status().is2xxSuccessful());
        assertThat(setting()).isEqualTo("3");
    }

    // ---------------------------------------------------------------- 4. R1: the author's mailbox

    @Test
    void anAccountOfTheAuthorsMailboxIsTreatedAsTheAuthor() throws Exception {
        String local = "rt" + hex(12);
        long owner = user("USER", local + "@gmail.com");
        long alt = user("USER", dotted(local) + "+x@GoogleMail.com");
        long alt2 = user("USER", local + "+y@gmail.com");
        long post = blog(owner, "POST", "PUBLISHED");
        long comment = comment(blog(author, "POST", "PUBLISHED"), owner, null);
        String postPath = "/api/blogs/" + post + "/rating";
        String commentPath = "/api/comments/" + comment + "/rating";

        assertThat(message(send(put(postPath).content(FIVE), alt, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        assertThat(message(send(put(commentPath).content(FIVE), alt, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        assertThat(blogRows(post)).isZero();
        assertThat(commentRows(comment)).isZero();

        // the stars are checked before the mailbox, and an item that is not shown answers 404 before it
        assertThat(message(send(put(postPath).content("{\"stars\":0}"), alt, status().isBadRequest())))
                .isEqualTo(Ratings.BAD_STARS);
        long hidden = blog(owner, "POST", "HIDDEN");
        send(put("/api/blogs/" + hidden + "/rating").content(FIVE), alt, status().isNotFound());

        // R1 comes before R2: with a row of the alt kept from before the rule, another alt still hears OWN_CONTENT
        jdbc.update("INSERT INTO interactions (blog_id, user_id, kind, value) VALUES (?, ?, 'RATING', 5)", post, alt);
        assertThat(message(send(put(postPath).content(FOUR), alt2, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);

        // removing is never blocked by the mailbox rules
        Map<String, Object> removed = rating(send(delete(postPath), alt, status().isOk()));
        assertThat(removed).containsEntry("count", 0);
        assertThat(removed.get("mine")).isNull();
        assertThat(blogRows(post)).isZero();
        send(delete(commentPath), alt, status().isOk());
        // but the author removing on their own content is still refused, as before
        assertThat(message(send(delete(postPath), owner, status().isBadRequest()))).isEqualTo(Ratings.OWN_CONTENT);

        // another mailbox is another person
        rate(postPath, a, 4);
        rate(commentPath, a, 4);
        // outside Gmail the dots count: a.b…@example.com and ab…@example.com are two mailboxes
        String plain = "ab" + hex(10);
        long dottedWriter = user("USER", "a.b" + plain.substring(2) + "@example.com");
        long undotted = user("USER", plain + "@example.com");
        rate("/api/blogs/" + blog(dottedWriter, "POST", "PUBLISHED") + "/rating", undotted, 4);
    }

    // ---------------------------------------------------------------- 5. R2: one mailbox, one rating per item

    @Test
    void oneMailboxRatesEachPostOnce() throws Exception {
        String local = "rm" + hex(10);
        long first = user("USER", local + "+1@example.com");
        long second = user("USER", local + "+2@example.com");
        long upper = user("USER", local.toUpperCase(Locale.ROOT) + "@EXAMPLE.COM");
        long post = blog(author, "POST", "PUBLISHED");
        long other = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";

        rate(path, first, 4);
        assertThat(message(send(put(path).content(FIVE), second, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(message(send(put(path).content(FIVE), upper, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(blogRows(post)).isEqualTo(1);
        assertThat(blogStars(post, first)).isEqualTo(4);

        // the rule is per item: the mailbox may rate another post
        rate("/api/blogs/" + other + "/rating", second, 5);
        // removing a rating one never gave is never blocked
        Map<String, Object> nothing = rating(send(delete(path), second, status().isOk()));
        assertThat(nothing).containsEntry("count", 1);
        assertThat(nothing.get("mine")).isNull();
        // the account that rated may change its own stars
        assertThat(rating(rate(path, first, 2))).containsEntry("mine", 2);

        // once it takes its rating back, another account of the mailbox may rate, and the first is then refused
        send(delete(path), first, status().isOk());
        rate(path, second, 3);
        assertThat(message(send(put(path).content(FIVE), first, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(blogRows(post)).isEqualTo(1);
        assertThat(blogStars(post, second)).isEqualTo(3);
    }

    @Test
    void oneMailboxRatesEachCommentOnceEvenWhileTheFirstAccountIsLocked() throws Exception {
        String local = "rc" + hex(10);
        long first = user("USER", local + "+1@example.com");
        long second = user("USER", local + "+2@example.com");
        long upper = user("USER", local.toUpperCase(Locale.ROOT) + "@EXAMPLE.COM");
        long post = blog(author, "POST", "PUBLISHED");
        long comment = comment(post, b, null);
        String postPath = "/api/blogs/" + post + "/rating";
        String commentPath = "/api/comments/" + comment + "/rating";

        rate(commentPath, first, 5);
        assertThat(message(send(put(commentPath).content(FOUR), second, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(commentRows(comment)).isEqualTo(1);
        // the comment and its post are two items
        rate(postPath, second, 4);

        // a locked account's stars do not count, but its row still holds the mailbox's place
        lock(first);
        try {
            assertThat(message(send(put(commentPath).content(FOUR), upper, status().isBadRequest())))
                    .isEqualTo(Ratings.SAME_MAILBOX);
            assertThat(commentRows(comment)).isEqualTo(1);
        } finally {
            unlock(first);
        }

        // "Xóa tài khoản" deletes the account's ratings (RT-10), so the mailbox may rate again
        send(delete("/api/me"), first, status().isOk());
        assertThat(commentRows(comment)).isZero();
        assertThat(rating(rate(commentPath, upper, 4))).containsEntry("count", 1).containsEntry("mine", 4);
    }

    @Test
    void changingIsRefusedWhileAnotherAccountOfTheMailboxHoldsARatingButRemovingIsNot() throws Exception {
        String local = "rl" + hex(10);
        long first = user("USER", local + "+1@example.com");
        long second = user("USER", local + "+2@example.com");
        long post = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        // two rows of one mailbox kept from before the rule
        jdbc.update("INSERT INTO interactions (blog_id, user_id, kind, value) VALUES (?, ?, 'RATING', 5), (?, ?, 'RATING', 1)",
                post, first, post, second);

        assertThat(message(send(put(path).content("{\"stars\":3}"), second, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(message(send(put(path).content(FOUR), first, status().isBadRequest())))
                .isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(blogStars(post, first)).isEqualTo(5);
        assertThat(blogStars(post, second)).isEqualTo(1);

        send(delete(path), second, status().isOk());
        assertThat(blogStars(post, second)).isNull();
        assertThat(rating(rate(path, first, 4))).containsEntry("mine", 4).containsEntry("count", 1);
    }

    @Test
    void theChecksRunInTheAgreedOrder() throws Exception {
        long editor = user("ACADEMIC_MANAGER");
        long own = blog(author, "POST", "PUBLISHED");
        long hidden = blog(author, "POST", "HIDDEN");
        String ownPath = "/api/blogs/" + own + "/rating";
        String hiddenPath = "/api/blogs/" + hidden + "/rating";
        String bad = "{\"stars\":9}";

        // signed in first, then the role, then the stars, then the item
        guest(put(MISSING_POST).content(bad), status().isUnauthorized());
        send(put(MISSING_POST).content(bad), editor, "ACADEMIC_MANAGER", status().isForbidden());
        assertThat(message(send(put(MISSING_POST).content(bad), a, status().isBadRequest())))
                .isEqualTo(Ratings.BAD_STARS);
        send(put(MISSING_POST).content(FOUR), a, status().isNotFound());

        // for the author: the stars, then the item, then "own content"
        assertThat(message(send(put(ownPath).content(bad), author, status().isBadRequest())))
                .isEqualTo(Ratings.BAD_STARS);
        send(put(hiddenPath).content(FOUR), author, status().isNotFound());
        assertThat(message(send(put(ownPath).content(FOUR), author, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);

        // removing: an item not shown answers 404, one's own content 400
        send(delete(hiddenPath), author, status().isNotFound());
        assertThat(message(send(delete(ownPath), author, status().isBadRequest()))).isEqualTo(Ratings.OWN_CONTENT);

        // the same for a comment
        long mine = comment(own, author, null);
        String commentPath = "/api/comments/" + mine + "/rating";
        assertThat(message(send(put(commentPath).content(bad), author, status().isBadRequest())))
                .isEqualTo(Ratings.BAD_STARS);
        assertThat(message(send(put(commentPath).content(FOUR), author, status().isBadRequest())))
                .isEqualTo(Ratings.OWN_CONTENT);
        assertThat(blogRows(own) + commentRows(mine)).isZero();
    }

    // ---------------------------------------------------------------- 6. what can be rated

    @Test
    void aHiddenPostCannotBeRatedAndGetsItsRatingsBackWhenShownAgain() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        rate(path, a, 5);
        rate(path, b, 4);
        rate(path, c, 4);
        long d = user("USER");

        setStatus("blogs", post, "HIDDEN");
        send(put(path).content(FIVE), d, status().isNotFound());
        send(put(path).content("{\"stars\":1}"), a, status().isNotFound());
        send(delete(path), a, status().isNotFound());              // nor taken back while hidden
        assertThat(blogRows(post)).isEqualTo(3);
        assertThat(blogStars(post, a)).isEqualTo(5);

        setStatus("blogs", post, "PUBLISHED");
        Map<String, Object> shown = detailRating("/api/blogs/" + post, null);
        assertThat(shown).containsEntry("count", 3).containsEntry("level", "HIGH");
        assertThat(average(shown)).isEqualTo(4.3);
    }

    @Test
    void commentsThatAreNotShownCannotBeRated() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        long removed = comment(post, b, null);
        setStatus("comments", removed, "REMOVED");
        long hidden = comment(post, b, null);
        setStatus("comments", hidden, "HIDDEN");
        long byLocked = comment(post, c, null);
        long hiddenPost = blog(author, "POST", "PUBLISHED");
        long underHidden = comment(hiddenPost, b, null);
        setStatus("blogs", hiddenPost, "HIDDEN");

        lock(c);
        try {
            for (long id : List.of(removed, hidden, byLocked, underHidden)) {
                send(put("/api/comments/" + id + "/rating").content(FOUR), a, status().isNotFound());
                assertThat(commentRows(id)).as("comment %d", id).isZero();
            }
        } finally {
            unlock(c);
        }

        // shown again: the same comments can be rated
        rate("/api/comments/" + byLocked + "/rating", a, 4);
        setStatus("blogs", hiddenPost, "PUBLISHED");
        rate("/api/comments/" + underHidden + "/rating", a, 4);
    }

    // ---------------------------------------------------------------- 7. who may rate

    @Test
    void staffAccountsCannotRate() throws Exception {
        long admin = user("ADMIN");
        long editor = user("ACADEMIC_MANAGER");
        long post = blog(author, "POST", "PUBLISHED");
        long comment = comment(post, b, null);
        String postPath = "/api/blogs/" + post + "/rating";
        String commentPath = "/api/comments/" + comment + "/rating";

        for (Map.Entry<Long, String> staff : Map.of(admin, "ADMIN", editor, "ACADEMIC_MANAGER").entrySet()) {
            long id = staff.getKey();
            String role = staff.getValue();
            send(put(postPath).content(FIVE), id, role, status().isForbidden());
            send(put(commentPath).content(FIVE), id, role, status().isForbidden());
            send(delete(postPath), id, role, status().isForbidden());
            send(delete(commentPath), id, role, status().isForbidden());
        }
        assertThat(blogRows(post)).isZero();
        assertThat(commentRows(comment)).isZero();
    }

    @Test
    void aRaterLockedMeanwhileIsSignedOutAndWritesNothing() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        long other = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        rate(path, a, 4);

        lock(a);
        try {
            send(put(path).content("{\"stars\":1}"), a, status().isUnauthorized());
            send(put("/api/blogs/" + other + "/rating").content(FIVE), a, status().isUnauthorized());
            send(delete(path), a, status().isUnauthorized());
            assertThat(blogStars(post, a)).isEqualTo(4);
            assertThat(blogRows(other)).isZero();
        } finally {
            unlock(a);
        }
    }

    @Test
    void aLockedRatersStarsOnACommentDropOutUntilUnlocked() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        long comment = comment(post, author, null);
        String path = "/api/comments/" + comment + "/rating";
        String detail = "/api/blogs/" + post;
        rate(path, a, 5);
        rate(path, b, 4);
        rate(path, c, 4);
        assertThat(commentRating(detail, comment)).containsEntry("count", 3).containsEntry("level", "HIGH");

        lock(a);
        try {
            Map<String, Object> locked = commentRating(detail, comment);
            assertThat(locked).containsEntry("count", 2).containsEntry("needed", 1);
            assertThat(locked.get("average")).isNull();
            assertThat(commentRows(comment)).isEqualTo(3);           // nothing deleted
        } finally {
            unlock(a);
        }
        Map<String, Object> back = commentRating(detail, comment);
        assertThat(back).containsEntry("count", 3).containsEntry("level", "HIGH");
        assertThat(average(back)).isEqualTo(4.3);
    }

    // ---------------------------------------------------------------- 8. "Xóa tài khoản" (RT-10)

    @Test
    void deletingTheAccountDeletesItsRatings() throws Exception {
        long leaving = user("USER");
        long post = blog(author, "POST", "PUBLISHED");
        long elsewhere = blog(author, "POST", "PUBLISHED");
        long comment = comment(post, author, null);
        String postPath = "/api/blogs/" + post + "/rating";
        String commentPath = "/api/comments/" + comment + "/rating";
        rate(postPath, leaving, 5);
        rate(postPath, a, 4);
        rate(postPath, b, 4);
        rate(commentPath, leaving, 2);
        rate(commentPath, a, 3);
        rate("/api/blogs/" + elsewhere + "/rating", leaving, 1);

        send(delete("/api/me"), leaving, status().isOk());

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, leaving))
                .isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND blog_id IS NOT NULL", Integer.class, leaving))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'RATING' AND comment_id IS NOT NULL", Integer.class,
                leaving)).isZero();
        // the other members' stars stay
        assertThat(blogStars(post, a)).isEqualTo(4);
        assertThat(blogStars(post, b)).isEqualTo(4);
        assertThat(commentStars(comment, a)).isEqualTo(3);
        Map<String, Object> left = detailRating("/api/blogs/" + post, null);
        assertThat(left).containsEntry("count", 2).containsEntry("needed", 1);
        assertThat(left.get("average")).isNull();                   // back below the minimum: no average, no bars
        assertThat(left.get("distribution")).isNull();
        assertThat(commentRating("/api/blogs/" + post, comment)).containsEntry("count", 1);
        assertThat(detailRating("/api/blogs/" + elsewhere, null)).containsEntry("count", 0);
    }

    // ---------------------------------------------------------------- 9. the life of a rating

    @Test
    void removingTwiceEditingACommentAndDeletingThePostKeepTheRowsRight() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        long comment = comment(post, b, null);
        String postPath = "/api/blogs/" + post + "/rating";
        String commentPath = "/api/comments/" + comment + "/rating";

        // removing twice: both 200, no row left
        rate(postPath, a, 5);
        Map<String, Object> once = rating(send(delete(postPath), a, status().isOk()));
        assertThat(once).containsEntry("count", 0);
        assertThat(once.get("mine")).isNull();
        assertThat(rating(send(delete(postPath), a, status().isOk()))).containsEntry("count", 0);
        assertThat(blogRows(post)).isZero();

        // editing a comment keeps its stars
        rate(commentPath, a, 5);
        rate(commentPath, c, 4);
        rate(commentPath, author, 4);
        send(put("/api/comments/" + comment).content("{\"content\":\"Bình luận đã sửa " + word + " cho rõ hơn\"}"),
                b, status().isOk());
        assertThat(commentRows(comment)).isEqualTo(3);
        Map<String, Object> kept = commentRating("/api/blogs/" + post, comment);
        assertThat(kept).containsEntry("count", 3).containsEntry("level", "HIGH");
        assertThat(average(kept)).isEqualTo(4.3);

        // deleting a comment without replies deletes its stars
        long lone = comment(post, c, null);
        rate("/api/comments/" + lone + "/rating", a, 2);
        send(delete("/api/comments/" + lone), c, status().isOk());
        assertThat(commentRows(lone)).isZero();

        // deleting the post deletes its stars and those of its comments
        rate(postPath, a, 3);
        rate(postPath, c, 2);
        send(delete("/api/blogs/" + post), author, status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE id = ?", Integer.class, post)).isZero();
        assertThat(blogRows(post)).isZero();
        assertThat(commentRows(comment)).isZero();
    }

    // ---------------------------------------------------------------- 10. "Đánh giá cao" order

    @Test
    void equalBayesianScoresPutTheItemWithMoreRatingsFirst() throws Exception {
        long many = blog(author, "POST", "PUBLISHED");      // older: 4, 4, 4 → (12 + 9) / 6 = 3.5
        long one = blog(author, "POST", "PUBLISHED");       // newer: 5 → (5 + 9) / 4 = 3.5
        for (long rater : List.of(a, b, c)) {
            rate("/api/blogs/" + many + "/rating", rater, 4);
        }
        rate("/api/blogs/" + one + "/rating", a, 5);

        assertThat(ids(body(get("/api/blogs?size=30&sort=RATING&q=" + word)))).containsExactly(many, one);
    }

    @Test
    void equalScoreAndCountGoNewestFirstAndPagesNeverRepeatAPost() throws Exception {
        // two posts of the same second, neither rated (3.0), then two newer posts with one 4★ each (3.25)
        Instant same = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(3));
        long twinA = blogAt(author, "POST", "PUBLISHED", same);
        long twinB = blogAt(author, "POST", "PUBLISHED", same);
        long older = blog(author, "POST", "PUBLISHED");
        long newer = blog(author, "POST", "PUBLISHED");
        rate("/api/blogs/" + older + "/rating", a, 4);
        rate("/api/blogs/" + newer + "/rating", a, 4);

        String query = "/api/blogs?sort=RATING&q=" + word;
        List<Long> all = ids(body(get(query + "&size=30")));
        assertThat(all).hasSize(4);
        assertThat(all.subList(0, 2)).containsExactly(newer, older);
        assertThat(all.subList(2, 4)).containsExactlyInAnyOrder(twinA, twinB);

        // one post a page (the smallest page BlogFeedQuery allows): every post once, in the same order, every time
        for (int round = 0; round < 2; round++) {
            List<Long> paged = new ArrayList<>();
            for (int page = 0; page < all.size(); page++) {
                paged.addAll(ids(body(get(query + "&size=1&page=" + page))));
            }
            assertThat(paged).as("round %d", round).containsExactlyElementsOf(all);
        }
    }

    @Test
    void postsKeepTheirRatingInTheBlogListAndOnForYou() throws Exception {
        long post = blog(author, "POST", "PUBLISHED");
        String path = "/api/blogs/" + post + "/rating";
        rate(path, a, 5);
        rate(path, b, 4);
        rate(path, c, 4);
        long viewer = user("USER");

        Map<String, Object> card = card(body(get("/api/blogs?size=30&q=" + word)), post);
        assertThat(card).containsEntry("count", 3).containsEntry("level", "HIGH");

        String forYou = body(get("/api/me/for-you?q=" + word).session(session(viewer, "USER")));
        List<Map<String, Object>> ratings = JsonPath.read(forYou, "$.data.items[?(@.id == " + post + ")].rating");
        assertThat(ratings).hasSize(1);
        assertThat(ratings.get(0)).containsEntry("count", 3).containsEntry("level", "HIGH");
        assertThat(average(ratings.get(0))).isEqualTo(4.3);
    }

    // ---------------------------------------------------------------- helpers

    private long user(String role) {
        return user(role, "rrules-" + UUID.randomUUID() + "@test.local");
    }

    private long user(String role, String email) {
        Timestamp joined = Timestamp.from(Instant.now().minus(Duration.ofDays(30)));
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                    VALUES (?, 'Rating Rules Test', ?, 'ACTIVE', TRUE, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, email);
            ps.setString(2, role);
            ps.setTimestamp(3, joined);
            return ps;
        }, key);
        long id = key.getKey().longValue();
        emails.put(id, email);
        return id;
    }

    /** A post or question, one second after the previous one, so "Mới nhất" has a fixed order. */
    private long blog(long authorId, String type, String status) {
        Instant created = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1))
                .plusSeconds(blogs.size());
        return blogAt(authorId, type, status, created);
    }

    private long blogAt(long authorId, String type, String status, Instant created) {
        String title = "Đánh giá " + word + " " + blogs.size();
        String content = "Nội dung " + word;
        Timestamp at = Timestamp.from(created);
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO blogs (author_id, blog_type, title, content, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, authorId);
            ps.setString(2, type);
            ps.setString(3, title);
            ps.setString(4, content);
            ps.setString(5, status);
            ps.setTimestamp(6, at);
            ps.setTimestamp(7, at);
            return ps;
        }, key);
        long id = key.getKey().longValue();
        blogs.add(id);
        return id;
    }

    private long comment(long blogId, long writer, Long parentId) {
        String content = "Trả lời " + word;
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO comments (blog_id, author_id, parent_id, content, status)
                    VALUES (?, ?, ?, ?, 'PUBLISHED')""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, blogId);
            ps.setLong(2, writer);
            ps.setObject(3, parentId);
            ps.setString(4, content);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private void setStatus(String table, long id, String status) {
        // table is one of the two constants used above, never user input
        jdbc.update("UPDATE " + table + " SET status = ? WHERE id = ?", status, id);
    }

    private void lock(long userId) {
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId);
    }

    private void unlock(long userId) {
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", userId);
    }

    private void setMinCount(String value) {
        jdbc.update("UPDATE system_settings SET setting_value = ? WHERE setting_key = ?", value, MIN_COUNT);
    }

    private String setting() {
        return jdbc.queryForObject("SELECT setting_value FROM system_settings WHERE setting_key = ?", String.class,
                MIN_COUNT);
    }

    private static String settingBody(String value) {
        return "{\"settingValue\":\"" + value + "\"}";
    }

    private int blogRows(long blogId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING'", Integer.class, blogId);
    }

    private int commentRows(long commentId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'RATING'", Integer.class,
                commentId);
    }

    private Integer blogStars(long blogId, long userId) {
        List<Integer> stars = jdbc.queryForList("SELECT value FROM interactions WHERE blog_id = ? AND user_id = ? AND kind = 'RATING'",
                Integer.class, blogId, userId);
        return stars.isEmpty() ? null : stars.get(0);
    }

    private Integer commentStars(long commentId, long userId) {
        List<Integer> stars = jdbc.queryForList(
                "SELECT value FROM interactions WHERE comment_id = ? AND user_id = ? AND kind = 'RATING'", Integer.class, commentId,
                userId);
        return stars.isEmpty() ? null : stars.get(0);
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

    /** A request without a session (a guest), with a valid CSRF token so only the missing sign-in matters. */
    private String guest(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF))
                .andExpect(expected).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private Map<String, Object> detailRating(String path, MockHttpSession session) throws Exception {
        MockHttpServletRequestBuilder request = get(path);
        if (session != null) {
            request.session(session);
        }
        return cast(JsonPath.read(body(request), "$.data.rating"));
    }

    /** The rating of a top-level comment (or answer) on the post or question page, read as a guest. */
    private Map<String, Object> commentRating(String detailPath, long commentId) throws Exception {
        List<Map<String, Object>> found = JsonPath.read(body(get(detailPath)),
                "$.data.comments[?(@.id == " + commentId + ")].rating");
        assertThat(found).as("comment %d", commentId).hasSize(1);
        return found.get(0);
    }

    private MockHttpSession session(long userId, String role) {
        // the principal carries the account's real email, as SessionSignIn puts it there
        AppUserPrincipal me = new AppUserPrincipal(userId, emails.getOrDefault(userId, "u" + userId + "@test.local"),
                "Rating Rules Test", role, "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        return session;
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

    /** The rating of the list card with this id. */
    private static Map<String, Object> card(String json, long id) {
        List<Map<String, Object>> cards = JsonPath.read(json, "$.data.items[?(@.id == " + id + ")].rating");
        assertThat(cards).as("card %d", id).hasSize(1);
        return cards.get(0);
    }

    private static double average(Map<String, Object> rating) {
        Object value = rating.get("average");
        assertThat(value).as("average").isNotNull();
        return ((Number) value).doubleValue();
    }

    /** Lower-case letters and digits, for unique email local parts. */
    private static String hex(int length) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, length);
    }

    /** "abc" → "a.b.c": the same Gmail mailbox written with dots. */
    private static String dotted(String local) {
        return String.join(".", local.split(""));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }
}
