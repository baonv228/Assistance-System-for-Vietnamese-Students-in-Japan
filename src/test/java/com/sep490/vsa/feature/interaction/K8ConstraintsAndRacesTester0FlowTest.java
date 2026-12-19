package com.sep490.vsa.feature.interaction;

import com.sep490.vsa.common.security.AppUserPrincipal;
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
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Block K8, independent tester (round 0). Two things the block's own tests leave open:
 * <ol>
 *   <li>the whole kind × item matrix of {@code ck_inter_kind_target} (7 kinds × 9 item columns, each allowed pair
 *   accepted and every other refused), every one of the nine UNIQUE keys refusing a second row of the same kind while
 *   other kinds and other members share the item, the value and answer-time rules on UPDATE as well as INSERT, and the
 *   ON DELETE CASCADE of each item key;</li>
 *   <li>members acting on the same items with every kind at once (likes, saves, ratings, guide progress, ticks, flash
 *   cards, interests, blocks both ways), on and off, several rounds: every call answers 200 (no deadlock or lock
 *   timeout in the one shared table) and the rows and counters end where they must.</li>
 * </ol>
 * Same Spring context and database as {@link InteractionKindsFlowTest}; every row hangs on accounts and items this test
 * makes.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_interactions_test_20261217?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/interactions-test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class K8ConstraintsAndRacesTester0FlowTest {

    private static final String CSRF = "test-csrf-token";

    /** The item columns, in table order, with the UNIQUE key each one leads. */
    private static final Map<String, String> KEY_OF = new LinkedHashMap<>();

    static {
        KEY_OF.put("blog_id", "uq_inter_blog");
        KEY_OF.put("comment_id", "uq_inter_comment");
        KEY_OF.put("review_id", "uq_inter_review");
        KEY_OF.put("place_id", "uq_inter_place");
        KEY_OF.put("guide_id", "uq_inter_guide");
        KEY_OF.put("guide_task_id", "uq_inter_task");
        KEY_OF.put("phrase_id", "uq_inter_phrase");
        KEY_OF.put("topic_id", "uq_inter_topic");
        KEY_OF.put("member_id", "uq_inter_member");
    }

    /** Which item columns each kind takes (the spec's table, written down here independently of V42). */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "LIKE", Set.of("blog_id", "comment_id", "review_id"),
            "SAVE", Set.of("blog_id", "place_id", "guide_id", "phrase_id"),
            "RATING", Set.of("blog_id", "comment_id"),
            "DONE", Set.of("guide_id", "guide_task_id"),
            "CARD", Set.of("phrase_id"),
            "INTEREST", Set.of("topic_id"),
            "BLOCK", Set.of("member_id"));

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String word;
    private long author;

    @BeforeEach
    void setUp() {
        word = "k8t0" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        author = user();
    }

    // ---------------------------------------------------------------- 1. the rules the table itself keeps

    @Test
    void everyKindTakesOnlyItsItemsEveryKeyHoldsTheKindAndEveryItemKeyCascades() {
        long member = user();
        long second = user();
        long blocked = user();
        long post = blog();
        long comment = comment(post);
        long place = place("Quán ma trận " + word, 35.74, 139.74);
        long review = review(place, null);
        long guide = guide(false);
        long checklist = guide(true);
        long task = jdbc.queryForObject("SELECT MIN(id) FROM guide_preparation_tasks WHERE guide_id = ?", Long.class,
                checklist);
        long phrase = phrase();
        long topic = topic();
        Map<String, Long> item = new LinkedHashMap<>();
        item.put("blog_id", post);
        item.put("comment_id", comment);
        item.put("review_id", review);
        item.put("place_id", place);
        item.put("guide_id", guide);
        item.put("guide_task_id", task);
        item.put("phrase_id", phrase);
        item.put("topic_id", topic);
        item.put("member_id", blocked);

        // 7 × 9: each allowed pair is accepted (and kept, so the kinds of one item sit side by side), the rest refused
        int accepted = 0;
        for (String kind : List.of("LIKE", "SAVE", "RATING", "DONE", "CARD", "INTEREST", "BLOCK")) {
            for (Map.Entry<String, Long> target : item.entrySet()) {
                String sql = insert(member, kind, target.getKey(), target.getValue());
                if (ALLOWED.get(kind).contains(target.getKey())) {
                    jdbc.update(sql);
                    accepted++;
                } else {
                    assertFails(sql, "ck_inter_kind_target");
                }
            }
        }
        assertThat(accepted).isEqualTo(14);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ?", member)).isEqualTo(14);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND user_id = ?", post, member))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE phrase_id = ? AND user_id = ?", phrase, member))
                .isEqualTo(2);

        // every key: the same kind on the same item twice is refused by the key the item column leads; another
        // member may do the same thing (the key holds user_id)
        for (Map.Entry<String, Set<String>> rule : ALLOWED.entrySet()) {
            for (String column : rule.getValue()) {
                assertFails(insert(member, rule.getKey(), column, item.get(column)), KEY_OF.get(column));
                jdbc.update(insert(second, rule.getKey(), column, item.get(column)));
            }
        }
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ?", second)).isEqualTo(14);

        // values, on UPDATE too: RATING 1–5 only, CARD 0 / 1 / NULL, every other kind none
        long rating = rowId(member, "RATING", "blog_id", post);
        for (String bad : List.of("0", "6", "-1", "NULL")) {
            assertFails("UPDATE interactions SET value = " + bad + " WHERE id = " + rating, "ck_inter_value");
        }
        for (String good : List.of("1", "5")) {
            jdbc.update("UPDATE interactions SET value = " + good + " WHERE id = " + rating);
        }
        long card = rowId(member, "CARD", "phrase_id", phrase);
        for (String bad : List.of("2", "-1", "127")) {
            assertFails("UPDATE interactions SET value = " + bad + " WHERE id = " + card, "ck_inter_value");
        }
        for (String good : List.of("0", "1", "NULL")) {
            jdbc.update("UPDATE interactions SET value = " + good + " WHERE id = " + card);
        }
        for (String kind : List.of("LIKE", "SAVE", "DONE", "INTEREST", "BLOCK")) {
            String column = ALLOWED.get(kind).iterator().next();
            long row = rowId(member, kind, column, item.get(column));
            assertFails("UPDATE interactions SET value = 0 WHERE id = " + row, "ck_inter_value");
            assertFails("UPDATE interactions SET answered_at = NOW(3) WHERE id = " + row, "ck_inter_answered");
        }
        assertFails("UPDATE interactions SET answered_at = NOW(3) WHERE id = " + rating, "ck_inter_answered");
        // the last answer keeps its milliseconds, one before midnight too (DATETIME(3), never rounded to the next day)
        jdbc.update("UPDATE interactions SET answered_at = '2026-12-31 23:59:59.999' WHERE id = " + card);
        assertThat(jdbc.queryForObject("SELECT DATE_FORMAT(answered_at, '%Y-%m-%d %H:%i:%s.%f') FROM interactions "
                + "WHERE id = " + card, String.class)).isEqualTo("2026-12-31 23:59:59.999000");

        // one item only, the kind fitting it, never oneself
        long like = rowId(member, "LIKE", "blog_id", post);
        assertFails("UPDATE interactions SET comment_id = " + comment + " WHERE id = " + like, "ck_inter_one_target");
        assertFails("UPDATE interactions SET blog_id = NULL WHERE id = " + like, "ck_inter_one_target",
                "ck_inter_kind_target");
        long placeSave = rowId(member, "SAVE", "place_id", place);
        assertFails("UPDATE interactions SET kind = 'LIKE' WHERE id = " + placeSave, "ck_inter_kind_target");
        assertFails("UPDATE interactions SET kind = 'FOO' WHERE id = " + placeSave, "ck_inter_kind",
                "ck_inter_kind_target");
        long block = rowId(member, "BLOCK", "member_id", blocked);
        assertFails("UPDATE interactions SET member_id = " + member + " WHERE id = " + block, "ck_inter_block_self");

        // each item key cascades: the rows of an item go with it, the other rows stay
        int before = count("SELECT COUNT(*) FROM interactions WHERE user_id IN (?, ?)", member, second);
        jdbc.update("DELETE FROM comments WHERE id = ?", comment);
        jdbc.update("DELETE FROM guide_preparation_tasks WHERE id = ?", task);
        jdbc.update("DELETE FROM phrases WHERE id = ?", phrase);
        jdbc.update("DELETE FROM catalog_items WHERE id = ?", topic);
        jdbc.update("DELETE FROM users WHERE id = ?", blocked);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE comment_id = ? OR guide_task_id = ? OR phrase_id = ? "
                + "OR topic_id = ? OR member_id = ?", comment, task, phrase, topic, blocked)).isZero();
        // comment LIKE+RATING, task DONE, phrase SAVE+CARD, topic INTEREST, member BLOCK: 7 a member
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id IN (?, ?)", member, second))
                .isEqualTo(before - 14);
        jdbc.update("DELETE FROM users WHERE id = ?", second);
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ?", second)).isZero();
        assertThat(count("SELECT COUNT(*) FROM interactions WHERE user_id = ?", member)).isEqualTo(7);
    }

    // ---------------------------------------------------------------- 2. every kind at once

    @Test
    void membersDoingEveryKindOnTheSameItemsAtOnceNeverFail() throws Exception {
        int n = 6;
        List<Long> members = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            members.add(user());
        }
        long post = blog();
        long comment = comment(post);
        long place = place("Quán cùng lúc " + word, 35.75, 139.75);
        long review = review(place, null);
        long eventReview = review(null, event());
        long guide = guide(false);
        long checklist = guide(true);
        long task = jdbc.queryForObject("SELECT MIN(id) FROM guide_preparation_tasks WHERE guide_id = ?", Long.class,
                checklist);
        long phrase = phrase();
        long topicA = topic();
        long topicB = topic();

        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            for (int round = 0; round < 3; round++) {
                for (boolean on : List.of(true, false)) {
                    int stars = 1 + round + (on ? 1 : 0);
                    boolean learned = round % 2 == 0;
                    CyclicBarrier start = new CyclicBarrier(n);
                    ConcurrentLinkedQueue<String> problems = new ConcurrentLinkedQueue<>();
                    List<Future<?>> calls = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        long me = members.get(i);
                        long partner = members.get(i ^ 1);
                        List<MockHttpServletRequestBuilder> steps = new ArrayList<>(on ? List.of(
                                post("/api/blogs/" + post + "/like"),
                                post("/api/blogs/" + post + "/save"),
                                put("/api/blogs/" + post + "/rating").content("{\"stars\":" + stars + "}"),
                                post("/api/comments/" + comment + "/like"),
                                put("/api/comments/" + comment + "/rating").content("{\"stars\":" + stars + "}"),
                                post("/api/map/places/" + place + "/save"),
                                post("/api/reviews/" + review + "/like"),
                                post("/api/event-reviews/" + eventReview + "/like"),
                                post("/api/guides/" + guide + "/save"),
                                post("/api/guides/" + guide + "/done"),
                                put("/api/guides/" + checklist + "/preparation/" + task)
                                        .content("{\"completed\":true}"),
                                post("/api/phrases/" + phrase + "/save"),
                                post("/api/phrases/" + phrase + "/flash").content("{\"learned\":" + learned + "}"),
                                put("/api/me/interests").content("{\"topicIds\":[" + topicA + "," + topicB + "]}"),
                                post("/api/me/chats/blocks/" + partner)) : List.of(
                                delete("/api/blogs/" + post + "/like"),
                                delete("/api/blogs/" + post + "/save"),
                                delete("/api/blogs/" + post + "/rating"),
                                delete("/api/comments/" + comment + "/like"),
                                delete("/api/comments/" + comment + "/rating"),
                                delete("/api/map/places/" + place + "/save"),
                                delete("/api/reviews/" + review + "/like"),
                                delete("/api/event-reviews/" + eventReview + "/like"),
                                delete("/api/guides/" + guide + "/save"),
                                delete("/api/guides/" + guide + "/done"),
                                put("/api/guides/" + checklist + "/preparation/" + task)
                                        .content("{\"completed\":false}"),
                                delete("/api/phrases/" + phrase + "/save"),
                                delete("/api/phrases/" + phrase + "/flash"),
                                put("/api/me/interests").content("{\"topicIds\":[]}"),
                                delete("/api/me/chats/blocks/" + partner)));
                        // each member in its own order, so different kinds hit the table at the same moment
                        Collections.shuffle(steps, new Random(31L * round + 7L * i + (on ? 1 : 0)));
                        String phase = "round " + round + (on ? " on" : " off") + " member " + i;
                        Callable<Void> call = () -> {
                            start.await(20, TimeUnit.SECONDS);
                            for (MockHttpServletRequestBuilder step : steps) {
                                MockHttpServletResponse response = mvc.perform(with(step, me)).andReturn().getResponse();
                                if (response.getStatus() != 200) {
                                    problems.add(phase + ": " + response.getStatus() + " "
                                            + response.getContentAsString(StandardCharsets.UTF_8));
                                }
                            }
                            return null;
                        };
                        calls.add(pool.submit(call));
                    }
                    for (Future<?> call : calls) {
                        call.get(120, TimeUnit.SECONDS);
                    }
                    assertThat(problems).as("round %d %s", round, on).isEmpty();

                    int each = on ? n : 0;
                    String ids = members.toString().replace("[", "(").replace("]", ")");
                    String mine = " AND user_id IN " + ids;
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'LIKE'" + mine,
                            post)).isEqualTo(each);
                    assertThat(count("SELECT like_count FROM blogs WHERE id = ?", post)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'SAVE'" + mine,
                            post)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE blog_id = ? AND kind = 'RATING' "
                            + "AND value = ?" + mine, post, stars)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'LIKE'" + mine,
                            comment)).isEqualTo(each);
                    assertThat(count("SELECT like_count FROM comments WHERE id = ?", comment)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE comment_id = ? AND kind = 'RATING'"
                            + mine, comment)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE place_id = ? AND kind = 'SAVE'" + mine,
                            place)).isEqualTo(each);
                    for (long r : List.of(review, eventReview)) {
                        assertThat(count("SELECT COUNT(*) FROM interactions WHERE review_id = ? AND kind = 'LIKE'"
                                + mine, r)).isEqualTo(each);
                        assertThat(count("SELECT like_count FROM reviews WHERE id = ?", r)).isEqualTo(each);
                    }
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE guide_id = ? AND kind = 'SAVE'" + mine,
                            guide)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE guide_id = ? AND kind = 'DONE'" + mine,
                            guide)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE guide_task_id = ? AND kind = 'DONE'"
                            + mine, task)).isEqualTo(each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE phrase_id = ? AND kind = 'SAVE'" + mine,
                            phrase)).isEqualTo(each);
                    // one card a member, answered once a round; the mark is the round's answer, then cleared
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE phrase_id = ? AND kind = 'CARD' "
                            + "AND answered_at IS NOT NULL" + mine, phrase)).isEqualTo(n);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE phrase_id = ? AND kind = 'CARD' AND "
                            + (on ? "value = " + (learned ? 1 : 0) : "value IS NULL") + mine, phrase)).isEqualTo(n);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE kind = 'INTEREST' AND topic_id IN (?, ?)"
                            + mine, topicA, topicB)).isEqualTo(2 * each);
                    assertThat(count("SELECT COUNT(*) FROM interactions WHERE kind = 'BLOCK' AND member_id IN " + ids
                            + mine)).isEqualTo(each);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String insert(long userId, String kind, String column, long id) {
        String value = switch (kind) {
            case "RATING" -> "3";
            case "CARD" -> "1";
            default -> "NULL";
        };
        return "INSERT INTO interactions (user_id, kind, " + column + ", value) VALUES (" + userId + ", '" + kind
                + "', " + id + ", " + value + ")";
    }

    private long rowId(long userId, String kind, String column, long id) {
        return jdbc.queryForObject("SELECT id FROM interactions WHERE user_id = ? AND kind = ? AND " + column + " = ?",
                Long.class, userId, kind, id);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /** The statement is refused, naming the constraint (or one of the constraints it breaks). */
    private void assertFails(String sql, String... constraints) {
        Throwable failure = catchThrowable(() -> jdbc.execute(sql));
        assertThat(failure).as(sql).isInstanceOf(DataAccessException.class);
        assertThat(List.of(constraints)).as(sql + " → " + failure.getMessage())
                .anyMatch(c -> failure.getMessage().contains(c));
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request, long userId) {
        AppUserPrincipal me = new AppUserPrincipal(userId, "k8t0-" + userId + "@test.local", "K8 Tester", "USER", "/");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(me, null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return request.contentType(MediaType.APPLICATION_JSON).session(session)
                .cookie(new Cookie("XSRF-TOKEN", CSRF)).header("X-XSRF-TOKEN", CSRF);
    }

    private long user() {
        return insert("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'K8 Tester', 'USER', 'ACTIVE', TRUE, ?)""",
                "k8t0-" + UUID.randomUUID() + "@test.local", Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
    }

    private long blog() {
        return insert("""
                INSERT INTO blogs (author_id, blog_type, title, content, status)
                VALUES (?, 'POST', ?, ?, 'PUBLISHED')""", author, "Bài " + word, "Nội dung " + word);
    }

    private long comment(long blogId) {
        return insert("""
                INSERT INTO comments (blog_id, author_id, content, status)
                VALUES (?, ?, ?, 'PUBLISHED')""", blogId, author, "Bình luận " + word);
    }

    private long place(String name, double lat, double lng) {
        return insert("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', ?, ?, 'TEAM', 'ACTIVE', ?)""", name, lat, lng, author);
    }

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
                VALUES ('food', 'PHRASE', ?, 'tesuto', 'Câu thử', ?)""", "テスト" + word + UUID.randomUUID(), author);
    }

    private long topic() {
        return insert("""
                INSERT INTO catalog_items (scope, name, sort_order, is_active, is_other)
                VALUES ('BLOG_TOPIC', ?, 99, TRUE, FALSE)""", "K8T0 " + word + " " + UUID.randomUUID().toString()
                .substring(0, 8));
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
