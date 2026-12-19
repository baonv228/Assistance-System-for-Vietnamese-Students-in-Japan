package com.sep490.vsa.feature.interaction;

import com.jayway.jsonpath.JsonPath;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.Ratings;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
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
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Block K8 (V42): one {@code interactions} table for likes, saves, ratings, guide progress, flash cards, "Chủ đề quan
 * tâm" and chat blocks. One behaviour per new UNIQUE key and CHECK, through the APIs the pages call: doing a thing
 * twice keeps one row, the kinds on one item stay apart (a like is not a save, a save of a phrase is not a flash card,
 * a like is not a rating for the mailbox rule or for "Dành cho bạn"), the cascades, the constraints the database itself
 * refuses, two members liking one Map review at once (exam correction 4) and "Xóa tài khoản". Runs on its own database
 * (the same Spring context as {@link InteractionsMigrationFlowTest}); every row hangs on accounts, posts and items this
 * test makes, found through a word only it uses.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_interactions_test_20261217?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/interactions-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class InteractionKindsFlowTest {

    private static final String CSRF = "test-csrf-token";
    private static final Timestamp LONG_AGO = Timestamp.valueOf("2026-01-01 00:00:00");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private long author;
    private long member;
    private final Map<Long, String> emails = new HashMap<>();
    private int phrases;

    @BeforeEach
    void setUp() {
        word = "kinter" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user("USER");
        member = user("USER");
    }

    // ---------------------------------------------------------------- 1, 2: one post

    @Test
    void doingTheSameThingTwiceKeepsOneRowAndTheFirstTime() throws Exception {
        long post = blog(author);

        send(post("/api/blogs/" + post + "/like"), member, status().isOk());
        send(post("/api/blogs/" + post + "/like"), member, status().isOk());
        assertThat(rows("blog_id", post, "LIKE", member)).isEqualTo(1);
        assertThat((int) JsonPath.read(detail(post, member), "$.data.likeCount")).isEqualTo(1);

        send(post("/api/blogs/" + post + "/save"), member, status().isOk());
        jdbc.update("UPDATE interactions SET created_at = ? WHERE blog_id = ? AND kind = 'SAVE' AND user_id = ?",
                LONG_AGO, post, member);
        send(post("/api/blogs/" + post + "/save"), member, status().isOk());
        assertThat(rows("blog_id", post, "SAVE", member)).isEqualTo(1);
        assertThat(time("created_at", "blog_id", post, "SAVE", member)).isEqualTo(LONG_AGO);

        rate("/api/blogs/" + post, member, 5);
        jdbc.update("UPDATE interactions SET created_at = ?, updated_at = ? WHERE blog_id = ? AND kind = 'RATING' "
                + "AND user_id = ?", LONG_AGO, LONG_AGO, post, member);
        rate("/api/blogs/" + post, member, 3);
        assertThat(rows("blog_id", post, "RATING", member)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM interactions WHERE blog_id = ? AND kind = 'RATING' "
                + "AND user_id = ?", Integer.class, post, member)).isEqualTo(3);
        assertThat(time("created_at", "blog_id", post, "RATING", member)).isEqualTo(LONG_AGO);
        assertThat(time("updated_at", "blog_id", post, "RATING", member)).isAfter(LONG_AGO);
    }

    @Test
    void theKindsOnOnePostStayApart() throws Exception {
        long post = blog(author);
        long likedOnly = blog(author);

        send(post("/api/blogs/" + post + "/like"), member, status().isOk());
        send(post("/api/blogs/" + post + "/save"), member, status().isOk());
        rate("/api/blogs/" + post, member, 3);
        send(post("/api/blogs/" + likedOnly + "/like"), member, status().isOk());
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND user_id = ?", post, member))
                .isEqualTo(3);

        send(delete("/api/blogs/" + post + "/like"), member, status().isOk());
        String detail = detail(post, member);
        assertThat((boolean) JsonPath.read(detail, "$.data.viewer.liked")).isFalse();
        assertThat((boolean) JsonPath.read(detail, "$.data.viewer.saved")).isTrue();
        assertThat((int) JsonPath.read(detail, "$.data.rating.mine")).isEqualTo(3);

        // "Đã lưu" lists SAVE rows only: the post liked and rated is there, the one only liked is not
        assertThat(savedPosts(member)).contains(post).doesNotContain(likedOnly);
        send(delete("/api/blogs/" + post + "/save"), member, status().isOk());
        assertThat(savedPosts(member)).doesNotContain(post);
        assertThat(rows("blog_id", post, "RATING", member)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 3: the mailbox rule reads ratings only

    @Test
    void aLikeOfAnotherAccountOfTheMailboxDoesNotStopARating() throws Exception {
        String local = "k8mb" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        long a = user("USER", local + "@test.local");
        long b = user("USER", local + "+tag@test.local");
        long post = blog(author);

        send(post("/api/blogs/" + post + "/like"), b, status().isOk());
        rate("/api/blogs/" + post, a, 4);
        String refused = send(put("/api/blogs/" + post + "/rating").content("{\"stars\":5}"), b,
                status().isBadRequest());
        assertThat((String) JsonPath.read(refused, "$.message")).isEqualTo(Ratings.SAME_MAILBOX);
        assertThat(rows("blog_id", post, "LIKE", b)).isEqualTo(1);
        assertThat(rows("blog_id", post, "RATING", b)).isZero();
    }

    // ---------------------------------------------------------------- 4: a comment emptied by its writer

    @Test
    void anEmptiedCommentLosesItsLikesAndRatings() throws Exception {
        long post = blog(author);
        long writer = user("USER");
        long comment = comment(post, writer, null);
        comment(post, author, comment);

        send(post("/api/comments/" + comment + "/like"), member, status().isOk());
        rate("/api/comments/" + comment, member, 4);
        assertThat(rows("comment_id", comment, "LIKE", member)).isEqualTo(1);
        assertThat(rows("comment_id", comment, "RATING", member)).isEqualTo(1);

        send(delete("/api/comments/" + comment), writer, status().isOk());
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE comment_id = ?", comment)).isZero();
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, ' ', like_count) FROM comments WHERE id = ?",
                String.class, comment)).isEqualTo("REMOVED 0");
    }

    // ---------------------------------------------------------------- 5, 6: guides

    @Test
    void savingAGuideIsNotMarkingItDone() throws Exception {
        long guide = guide(false);
        String base = "/api/guides/" + guide;

        send(post(base + "/save"), member, status().isOk());
        String viewer = send(get(base + "/viewer"), member, status().isOk());
        assertThat((boolean) JsonPath.read(viewer, "$.data.saved")).isTrue();
        assertThat((boolean) JsonPath.read(viewer, "$.data.progress.done")).isFalse();

        send(post(base + "/done"), member, status().isOk());
        send(delete(base + "/save"), member, status().isOk());
        viewer = send(get(base + "/viewer"), member, status().isOk());
        assertThat((boolean) JsonPath.read(viewer, "$.data.saved")).isFalse();
        assertThat((boolean) JsonPath.read(viewer, "$.data.progress.done")).isTrue();

        send(post(base + "/done"), member, status().isOk());
        assertThat(rows("guide_id", guide, "DONE", member)).isEqualTo(1);
        assertThat(rows("guide_id", guide, "SAVE", member)).isZero();
    }

    @Test
    void aTaskTickedTwiceIsOneRow() throws Exception {
        long guide = guide(true);
        List<Long> tasks = jdbc.queryForList("SELECT id FROM guide_preparation_tasks WHERE guide_id = ? ORDER BY id",
                Long.class, guide);
        String tick = "/api/guides/" + guide + "/preparation/" + tasks.get(0);

        send(put(tick).content("{\"completed\":true}"), member, status().isOk());
        String progress = send(put(tick).content("{\"completed\":true}"), member, status().isOk());
        assertThat((int) JsonPath.read(progress, "$.data.completed")).isEqualTo(1);
        assertThat(rows("guide_task_id", tasks.get(0), "DONE", member)).isEqualTo(1);
        String viewer = send(get("/api/guides/" + guide + "/viewer"), member, status().isOk());
        assertThat((int) JsonPath.read(viewer, "$.data.progress.tasksDone")).isEqualTo(1);

        progress = send(put(tick).content("{\"completed\":false}"), member, status().isOk());
        assertThat((int) JsonPath.read(progress, "$.data.completed")).isZero();
        assertThat(rows("guide_task_id", tasks.get(0), "DONE", member)).isZero();
    }

    // ---------------------------------------------------------------- 7: a phrase saved and practised

    @Test
    void aSavedPhraseIsNotAFlashCardAnswer() throws Exception {
        long phrase = phrase();
        String base = "/api/phrases/" + phrase;

        send(post(base + "/save"), member, status().isOk());
        assertThat(phraseIds("learned")).doesNotContain(phrase);
        List<Boolean> savedCard = JsonPath.read(send(get("/api/phrases?mine=saved"), member, status().isOk()),
                "$.data[?(@.id == " + phrase + ")].learned");
        assertThat(savedCard).containsExactly(false);
        assertThat(rows("phrase_id", phrase, "CARD", member)).isZero();

        send(post(base + "/flash").content("{\"learned\":true}"), member, status().isOk());
        assertThat(phraseIds("learned")).contains(phrase);
        assertThat(jdbc.queryForObject("SELECT value FROM interactions WHERE phrase_id = ? AND kind = 'CARD' "
                + "AND user_id = ?", Integer.class, phrase, member)).isEqualTo(1);
        Timestamp answered = time("answered_at", "phrase_id", phrase, "CARD", member);
        assertThat(answered).isNotNull();

        send(delete(base + "/flash"), member, status().isOk());
        assertThat(phraseIds("learned")).doesNotContain(phrase);
        assertThat(jdbc.queryForObject("SELECT value FROM interactions WHERE phrase_id = ? AND kind = 'CARD' "
                + "AND user_id = ?", Integer.class, phrase, member)).isNull();
        assertThat(time("answered_at", "phrase_id", phrase, "CARD", member)).isEqualTo(answered);

        send(post(base + "/save"), member, status().isOk());
        assertThat(rows("phrase_id", phrase, "SAVE", member)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 8: saves follow a merge

    @Test
    void aMergeMovesTheSavesOfThePlace() throws Exception {
        long moderator = user("MODERATOR");
        long gone = place("Quán gộp " + word, 35.700000, 139.700000);
        long kept = place("Quán giữ " + word, 35.700100, 139.700100);
        long other = user("USER");

        send(post("/api/map/places/" + gone + "/save"), member, status().isOk());
        send(post("/api/map/places/" + kept + "/save"), member, status().isOk());
        send(post("/api/map/places/" + gone + "/save"), other, status().isOk());

        send(post("/api/moderator/merges").content("""
                {"keptId": %d, "mergedId": %d, "fields": {}, "confirmed": true}""".formatted(kept, gone)),
                moderator, "MODERATOR", status().isOk());
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE place_id = ? AND kind = 'SAVE'", kept))
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE place_id = ? AND kind = 'SAVE'", gone)).isZero();
    }

    // ---------------------------------------------------------------- 9: reviews

    @Test
    void aReviewLikedTwiceIsOneRow() throws Exception {
        long event = event();
        long eventReview = review(null, event);
        send(post("/api/event-reviews/" + eventReview + "/like"), member, status().isOk());
        String state = send(post("/api/event-reviews/" + eventReview + "/like"), member, status().isOk());
        assertThat((int) JsonPath.read(state, "$.data.likeCount")).isEqualTo(1);
        assertThat(rows("review_id", eventReview, "LIKE", member)).isEqualTo(1);

        long mapReview = review(place("Quán review " + word, 35.71, 139.71), null);
        send(post("/api/reviews/" + mapReview + "/like"), member, status().isOk());
        state = send(post("/api/reviews/" + mapReview + "/like"), member, status().isOk());
        assertThat((int) JsonPath.read(state, "$.data.count")).isEqualTo(1);
        assertThat(rows("review_id", mapReview, "LIKE", member)).isEqualTo(1);
        assertThat(count("SELECT like_count FROM reviews WHERE id = ?", mapReview)).isEqualTo(1);
    }

    /** Exam correction 4: the review row is locked first, so two likes at once never deadlock. */
    @Test
    void twoMembersLikingOneMapReviewAtOnceNeverFail() throws Exception {
        long review = review(place("Quán đông " + word, 35.72, 139.72), null);
        long second = user("USER");
        String path = "/api/reviews/" + review + "/like";
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                for (boolean on : List.of(true, false)) {
                    CyclicBarrier start = new CyclicBarrier(2);
                    List<Future<Integer>> calls = new ArrayList<>();
                    for (long who : List.of(member, second)) {
                        Callable<Integer> call = () -> {
                            start.await(10, TimeUnit.SECONDS);
                            return mvc.perform(with(on ? post(path) : delete(path), who, "USER"))
                                    .andReturn().getResponse().getStatus();
                        };
                        calls.add(pool.submit(call));
                    }
                    for (Future<Integer> call : calls) {
                        assertThat(call.get(30, TimeUnit.SECONDS)).as("round %d %s", round, on).isEqualTo(200);
                    }
                    int likes = count("SELECT COUNT(*) FROM interactions WHERE review_id = ? AND kind = 'LIKE'",
                            review);
                    assertThat(likes).as("round %d %s", round, on).isEqualTo(on ? 2 : 0);
                    assertThat(count("SELECT like_count FROM reviews WHERE id = ?", review)).isEqualTo(likes);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- 10: chat blocks

    @Test
    void aMemberBlockedTwiceIsListedOnce() throws Exception {
        long other = user("USER");
        send(post("/api/me/chats/blocks/" + other), member, status().isOk());
        send(post("/api/me/chats/blocks/" + other), member, status().isOk());
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND member_id = ? AND kind = 'BLOCK'",
                member, other)).isEqualTo(1);
        List<Number> listed = JsonPath.read(send(get("/api/me/chats/blocks"), member, status().isOk()),
                "$.data[*].peer.id");
        assertThat(listed.stream().map(Number::longValue).toList()).containsOnlyOnce(other);

        assertFails("INSERT INTO interactions (user_id, kind, member_id) VALUES (" + member + ", 'BLOCK', " + member
                + ")", "ck_inter_block_self");
    }

    // ---------------------------------------------------------------- 11: "Chủ đề quan tâm"

    @Test
    void interestsSavedAgainKeepTheirTimeAndGoWithTheirTopic() throws Exception {
        long moderator = user("MODERATOR");
        long a = topic("K8 chủ đề A " + word);
        long b = topic("K8 chủ đề B " + word);
        String body = "{\"topicIds\":[" + a + "," + b + "]}";

        send(put("/api/me/interests").content(body), member, status().isOk());
        jdbc.update("UPDATE interactions SET created_at = ? WHERE user_id = ? AND kind = 'INTEREST'", LONG_AGO,
                member);
        send(put("/api/me/interests").content(body), member, status().isOk());
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ? AND kind = 'INTEREST'", member))
                .isEqualTo(2);
        assertThat(time("created_at", "topic_id", a, "INTEREST", member)).isEqualTo(LONG_AGO);

        send(delete("/api/moderator/blog-topics/" + a), moderator, "MODERATOR", status().isOk());
        assertThat(jdbc.queryForList("SELECT topic_id FROM interactions WHERE user_id = ? AND kind = 'INTEREST'",
                Long.class, member)).containsExactly(b);
    }

    // ---------------------------------------------------------------- 12: "Dành cho bạn"

    @Test
    void aRatingAloneIsNotEngagement() throws Exception {
        long post = blog(author);
        rate("/api/blogs/" + post, member, 4);
        assertThat(engaged(post)).isFalse();
        send(post("/api/blogs/" + post + "/like"), member, status().isOk());
        assertThat(engaged(post)).isTrue();
    }

    // ---------------------------------------------------------------- 13: what the database refuses

    @Test
    void theDatabaseRefusesRowsThatBreakTheRules() {
        long post = blog(author);
        long comment = comment(post, author, null);
        long review = review(place("Quán luật " + word, 35.73, 139.73), null);
        long phrase = phrase();
        long m = member;

        assertFails("INSERT INTO interactions (user_id, kind, blog_id, comment_id) VALUES (%d, 'LIKE', %d, %d)"
                .formatted(m, post, comment), "ck_inter_one_target");
        // no item breaks ck_inter_one_target and ck_inter_kind_target; MySQL names one of them
        assertFails("INSERT INTO interactions (user_id, kind) VALUES (%d, 'LIKE')".formatted(m), "ck_inter_one_target",
                "ck_inter_kind_target");
        assertFails("INSERT INTO interactions (user_id, kind, comment_id) VALUES (%d, 'SAVE', %d)"
                .formatted(m, comment), "ck_inter_kind_target");
        assertFails("INSERT INTO interactions (user_id, kind, review_id, value) VALUES (%d, 'RATING', %d, 3)"
                .formatted(m, review), "ck_inter_kind_target");
        assertFails("INSERT INTO interactions (user_id, kind, blog_id) VALUES (%d, 'RATING', %d)".formatted(m, post),
                "ck_inter_value");
        assertFails("INSERT INTO interactions (user_id, kind, blog_id, value) VALUES (%d, 'RATING', %d, 6)"
                .formatted(m, post), "ck_inter_value");
        assertFails("INSERT INTO interactions (user_id, kind, blog_id, value) VALUES (%d, 'LIKE', %d, 1)"
                .formatted(m, post), "ck_inter_value");
        assertFails("INSERT INTO interactions (user_id, kind, phrase_id, value) VALUES (%d, 'CARD', %d, 2)"
                .formatted(m, phrase), "ck_inter_value");
        assertFails("INSERT INTO interactions (user_id, kind, phrase_id, answered_at) VALUES (%d, 'SAVE', %d, NOW(3))"
                .formatted(m, phrase), "ck_inter_answered");
        // an unknown kind breaks ck_inter_kind and ck_inter_kind_target; MySQL names one of them
        assertFails("INSERT INTO interactions (user_id, kind, blog_id) VALUES (%d, 'FOO', %d)".formatted(m, post),
                "ck_inter_kind");
        assertFails("INSERT INTO interactions (user_id, kind, topic_id) VALUES (%d, 'INTEREST', 999999999)"
                .formatted(m), "fk_inter_topic");
        jdbc.update("INSERT INTO interactions (user_id, kind, blog_id) VALUES (?, 'LIKE', ?)", m, post);
        assertFails("INSERT INTO interactions (user_id, kind, blog_id) VALUES (%d, 'LIKE', %d)".formatted(m, post),
                "uq_inter_blog");
        assertThat(rows("blog_id", post, "LIKE", m)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 14: "Xóa tài khoản"

    @Test
    void deletingTheAccountTakesRatingsInterestsAndAnswerTimesOnly() throws Exception {
        long leaving = user("USER");
        long post = blog(author);
        long guide = guide(false);
        long learned = phrase();
        long practised = phrase();
        long other = user("USER");
        long topic = topic("K8 chủ đề rời " + word);

        send(post("/api/blogs/" + post + "/like"), leaving, status().isOk());
        send(post("/api/blogs/" + post + "/save"), leaving, status().isOk());
        rate("/api/blogs/" + post, leaving, 5);
        send(post("/api/guides/" + guide + "/done"), leaving, status().isOk());
        send(post("/api/phrases/" + learned + "/flash").content("{\"learned\":true}"), leaving, status().isOk());
        // a card answered without a mark left (as the old answer log could hold)
        jdbc.update("INSERT INTO interactions (user_id, phrase_id, kind, answered_at) VALUES (?, ?, 'CARD', NOW(3))",
                leaving, practised);
        send(put("/api/me/interests").content("{\"topicIds\":[" + topic + "]}"), leaving, status().isOk());
        send(post("/api/me/chats/blocks/" + other), leaving, status().isOk());

        send(delete("/api/me"), leaving, status().isOk());

        assertThat(jdbc.queryForList("SELECT CONCAT(kind, ' ', IFNULL(value, '-'), ' ', "
                + "IF(answered_at IS NULL, '-', 'answered')) FROM interactions WHERE user_id = ? ORDER BY kind",
                String.class, leaving)).containsExactly("BLOCK - -", "CARD 1 -", "DONE - -", "LIKE - -", "SAVE - -");
        assertThat(count("SELECT like_count FROM blogs WHERE id = ?", post)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private int rows(String column, long id, String kind, long userId) {
        // column is one of the item columns named in this class, never input
        return count("SELECT COUNT(*) FROM interactions WHERE " + column + " = ? AND kind = ? AND user_id = ?", id,
                kind, userId);
    }

    private Timestamp time(String timeColumn, String column, long id, String kind, long userId) {
        return jdbc.queryForObject("SELECT " + timeColumn + " FROM interactions WHERE " + column
                + " = ? AND kind = ? AND user_id = ?", Timestamp.class, id, kind, userId);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** The statement is refused, naming the constraint (or one of the constraints it breaks). */
    private void assertFails(String sql, String... constraints) {
        Throwable failure = catchThrowable(() -> jdbc.execute(sql));
        assertThat(failure).as(sql).isInstanceOf(DataAccessException.class);
        assertThat(List.of(constraints)).as(failure.getMessage()).anyMatch(c -> failure.getMessage().contains(c));
    }

    private void rate(String itemPath, long userId, int stars) throws Exception {
        send(put(itemPath + "/rating").content("{\"stars\":" + stars + "}"), userId, status().isOk());
    }

    private String detail(long post, long viewer) throws Exception {
        return send(get("/api/blogs/" + post), viewer, status().isOk());
    }

    private List<Long> savedPosts(long userId) throws Exception {
        List<Number> ids = JsonPath.read(send(get("/api/me/saved"), userId, status().isOk()), "$.data.posts[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private List<Long> phraseIds(String mine) throws Exception {
        List<Number> ids = JsonPath.read(send(get("/api/phrases?mine=" + mine), member, status().isOk()),
                "$.data[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private boolean engaged(long post) throws Exception {
        List<Boolean> found = JsonPath.read(send(get("/api/me/for-you?q=" + word), member, status().isOk()),
                "$.data.items[?(@.id == " + post + ")].engaged");
        assertThat(found).as("post %d in /for-you", post).hasSize(1);
        return found.get(0);
    }

    private String send(MockHttpServletRequestBuilder request, long userId, ResultMatcher expected) throws Exception {
        return send(request, userId, "USER", expected);
    }

    private String send(MockHttpServletRequestBuilder request, long userId, String role, ResultMatcher expected)
            throws Exception {
        return mvc.perform(with(request, userId, role)).andExpect(expected).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request, long userId, String role) {
        return request.contentType(MediaType.APPLICATION_JSON).session(session(userId, role))
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }

    private MockHttpSession session(long userId, String role) {
        AppUserPrincipal me = new AppUserPrincipal(userId, emails.getOrDefault(userId, "u" + userId + "@test.local"),
                "Interactions Test", role, "MODERATOR".equals(role) ? "/moderator" : "/");
        MockHttpSession session = new MockHttpSession();
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new UsernamePasswordAuthenticationToken(me, null, authorities)));
        return session;
    }

    private long user(String role) {
        return user(role, "kinter-" + UUID.randomUUID() + "@test.local");
    }

    private long user(String role, String email) {
        long id = insert("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Interactions Test', ?, 'ACTIVE', TRUE, ?)""",
                email, role, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        emails.put(id, email);
        return id;
    }

    private long blog(long authorId) {
        return insert("""
                INSERT INTO blogs (author_id, blog_type, title, content, status)
                VALUES (?, 'POST', ?, ?, 'PUBLISHED')""", authorId, "Bài " + word, "Nội dung " + word);
    }

    private long comment(long blogId, long writer, Long parentId) {
        return insert("""
                INSERT INTO comments (blog_id, author_id, parent_id, content, status)
                VALUES (?, ?, ?, ?, 'PUBLISHED')""", blogId, writer, parentId, "Bình luận " + word);
    }

    private long place(String name, double lat, double lng) {
        return insert("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", name, lat, lng, author);
    }

    /** A published review by the author: of a place, or of an event (this year). */
    private long review(Long placeId, Long eventId) {
        Integer year = eventId == null ? null : LocalDate.now(ZoneId.of("Asia/Tokyo")).getYear();
        return insert("""
                INSERT INTO reviews (author_id, place_id, event_id, event_year, rating, content, status)
                VALUES (?, ?, ?, ?, 4, 'Đi vui, đông người nhưng đáng đi.', 'PUBLISHED')""",
                author, placeId, eventId, year);
    }

    private long event() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Tokyo"));
        return insert("""
                INSERT INTO events (title, start_date, end_date, location_name, created_by)
                VALUES (?, ?, ?, 'Công viên Ueno', ?)""", "Lễ hội " + word, Date.valueOf(today.minusDays(1)),
                Date.valueOf(today.plusDays(1)), author);
    }

    /** A published guide; with {@code checklist} two tasks and "Hướng dẫn chuẩn bị" on. */
    private long guide(boolean checklist) {
        long id = insert("""
                INSERT INTO guide_items (stage_code, title, published, preparation_enabled, created_by)
                VALUES ('PRE', ?, TRUE, ?, ?)""", "Cẩm nang " + word, checklist, author);
        if (checklist) {
            for (int i = 0; i < 2; i++) {
                jdbc.update("INSERT INTO guide_preparation_tasks (guide_id, title, sort_order) VALUES (?, ?, ?)", id,
                        "Việc " + i + " " + word, i);
            }
        }
        return id;
    }

    private long phrase() {
        return insert("""
                INSERT INTO phrases (category_id, kind, japanese, romaji, meaning_vi, created_by)
                VALUES ('food', 'PHRASE', ?, 'tesuto', 'Câu thử', ?)""", "テスト" + word + (++phrases), author);
    }

    private long topic(String name) {
        return insert("""
                INSERT INTO catalog_items (scope, name, sort_order, is_active, is_other)
                VALUES ('BLOG_TOPIC', ?, 99, TRUE, FALSE)""", name);
    }

    private long insert(String sql, Object... args) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }
}
