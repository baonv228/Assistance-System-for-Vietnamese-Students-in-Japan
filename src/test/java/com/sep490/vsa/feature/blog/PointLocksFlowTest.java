package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.usage.UsageCounters;
import com.sep490.vsa.feature.blog.BlogWriteDtos.CreateRequest;
import com.sep490.vsa.feature.event.EventDtos.ReviewRequest;
import com.sep490.vsa.feature.event.EventReviewService;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.review.PinService;
import com.sep490.vsa.feature.review.ReviewDtos;
import com.sep490.vsa.feature.review.ReviewService;
import com.sep490.vsa.feature.user.PointService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two changes of one member's points at the same moment (a post saved while the scan of an earlier one ends, two best
 * answers that move) wait for each other and are both kept: no deadlock, which would lose the new post or leave the
 * scanned one waiting for the next retry. Against MySQL ({@code asvsj_test}), each call in its own real transaction.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@ActiveProfiles("local")
class PointLocksFlowTest {

    private static final int ROUNDS = 20;
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PointService points;
    @Autowired
    private BlogActionService actions;
    @Autowired
    private BlogWriteService writer;
    @Autowired
    private BlogPublishService publisher;
    @Autowired
    private ReviewService reviews;
    @Autowired
    private PinService pins;
    @Autowired
    private EventReviewService eventReviews;
    @Autowired
    private PlatformTransactionManager txManager;
    @MockBean
    private ImageModerator moderator;

    private final List<Long> users = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (long id : users) {
            jdbc.update("DELETE FROM blogs WHERE author_id = ?", id);
            jdbc.update("DELETE FROM reviews WHERE author_id = ?", id);
            jdbc.update("DELETE FROM events WHERE created_by = ?", id);
            jdbc.update("DELETE FROM places WHERE created_by = ?", id);
        }
        for (long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    /**
     * The order that used to deadlock, step by step: the first transaction has saved a post (its foreign key keeps the
     * author's row shared), the second starts to pay, then the first pays too.
     */
    @Test
    void aSavedPostIsPaidWhileAnotherPaymentOfItsAuthorWaits() throws Exception {
        long author = user();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        CountDownLatch saved = new CountDownLatch(1);
        CompletableFuture<Object> save = CompletableFuture.supplyAsync(() -> outcome(() -> tx.executeWithoutResult(s -> {
            long post = blog(author, "POST", "PUBLISHED");
            saved.countDown();
            awaitALockWait(author);
            points.add(author, PointService.BLOG_POST, "BLOG_CREATED", "BLOG", post);
        })));
        assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Object> scan = CompletableFuture.supplyAsync(() -> outcome(() -> tx.executeWithoutResult(s ->
                points.add(author, PointService.BLOG_POST, "BLOG_CREATED", "BLOG", 0L))));

        assertThat(List.of(save.get(30, TimeUnit.SECONDS), scan.get(30, TimeUnit.SECONDS))).containsOnly("OK");
        assertThat(points(author)).isEqualTo(20);
        assertThat(history(author)).isEqualTo(20);
    }

    /**
     * What is published and paid in one go asks for its author's row for writing before it writes anything that refers to
     * the author: while it waits it keeps no shared lock on that row, which MySQL before 8.0.29 could not turn into the
     * other one. (The day's counters exist already: the first of a day shares the row for a moment when it makes them.)
     */
    @Test
    void contentPaidAtOnceNeverSharesItsAuthorsRowFirst() throws Exception {
        long author = user();
        UsageCounters.lockDayAndCounters(jdbc, author, LocalDate.now(JAPAN), UsageCounters.PINS, UsageCounters.POSTS,
                UsageCounters.VIDEOS);
        long topic = jdbc.queryForObject("""
                SELECT MIN(id) FROM catalog_items
                WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE""", Long.class);
        String word = UUID.randomUUID().toString().substring(0, 8);
        double lat = 33 + ThreadLocalRandom.current().nextDouble(2);
        double lng = 131 + ThreadLocalRandom.current().nextDouble();
        long place = insert("""
                INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
                VALUES (?, 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', ?)""", "Quán " + word, author);
        Date yesterday = Date.valueOf(LocalDate.now(JAPAN).minusDays(1));
        long event = insert("""
                INSERT INTO events (title, start_date, end_date, location_name, created_by)
                VALUES (?, ?, ?, 'Công viên', ?)""", "Lễ hội " + word, yesterday, yesterday, author);

        Map<String, Runnable> contents = new LinkedHashMap<>();
        contents.put("post", () -> writer.create(principal(author), "POST", new CreateRequest("Bài " + word,
                "Nội dung " + word, List.of(topic), List.of(place), List.of()), null, null));
        contents.put("review", () -> reviews.create(principal(author),
                new ReviewDtos.CreateRequest(place, null, 5, "Quán sạch sẽ, nhân viên dễ thương."), null, null));
        contents.put("pin", () -> pins.create(principal(author), new ReviewDtos.PinRequest(lat, lng, null, "Pin " + word,
                null, "food", null, 5, "Quán nhỏ gần ga, món ăn ngon.", false), null));
        contents.put("event review", () -> eventReviews.create(principal(author), event,
                new ReviewRequest(5, "Lễ hội đông vui, nhiều món ăn ngon."), null, null));
        int paid = 0;
        for (Map.Entry<String, Runnable> content : contents.entrySet()) {
            CompletableFuture<Object> sent = new TransactionTemplate(txManager).execute(s -> {
                jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR SHARE", Long.class, author);
                CompletableFuture<Object> saving = CompletableFuture.supplyAsync(() -> outcome(content.getValue()));
                awaitALockWait(author);
                assertThat(sharedByTheWaitingOne(author)).as(content.getKey()).isZero();
                return saving;
            });
            assertThat(sent.get(30, TimeUnit.SECONDS)).as(content.getKey()).isEqualTo("OK");
            paid += 10;
            assertThat(points(author)).as(content.getKey()).isEqualTo(paid);
        }
    }

    @Test
    void aNewPostAndTheEndOfTwoScansAreAllPaid() throws Exception {
        long author = user();
        long topic = jdbc.queryForObject("""
                SELECT MIN(id) FROM catalog_items
                WHERE scope = 'BLOG_TOPIC' AND is_active = TRUE AND is_other = FALSE""", Long.class);
        for (int i = 0; i < ROUNDS; i++) {
            // The posts of the rounds before count as written a day earlier: a member writes 5 a day at most
            jdbc.update("UPDATE blogs SET created_at = created_at - INTERVAL 1 DAY WHERE author_id = ?", author);
            long first = blog(author, "POST", "PROCESSING");
            long second = blog(author, "QA", "PROCESSING");
            CreateRequest request = new CreateRequest("Bài lần " + i, "Nội dung lần " + i, List.of(topic), List.of(),
                    List.of());
            List<Object> results = CommentRulesFlowTest.together(
                    () -> outcome(() -> writer.create(principal(author), "POST", request, null, null)),
                    () -> outcome(() -> publisher.process(first)),
                    () -> outcome(() -> publisher.process(second)));
            assertThat(results).as("round %s", i).containsOnly("OK");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE author_id = ? AND status = 'PUBLISHED'",
                Integer.class, author)).isEqualTo(3 * ROUNDS);
        assertThat(points(author)).isEqualTo(30 * ROUNDS);
        assertThat(history(author)).isEqualTo(30 * ROUNDS);
    }

    /** Two questions, the same two helpers: one asker moves the +5 from the first to the second, the other back. */
    @Test
    void twoBestAnswersMovingInOppositeDirectionsAreBothKept() throws Exception {
        long asker = user();
        long other = user();
        long one = user();
        long two = user();
        for (int i = 0; i < ROUNDS; i++) {
            long question = blog(asker, "QA", "PUBLISHED");
            long back = blog(other, "QA", "PUBLISHED");
            long oneHere = answer(question, one);
            long twoHere = answer(question, two);
            long oneThere = answer(back, one);
            long twoThere = answer(back, two);
            actions.chooseBest(principal(asker), question, oneHere);
            actions.chooseBest(principal(other), back, twoThere);

            List<Object> results = CommentRulesFlowTest.together(
                    () -> outcome(() -> actions.chooseBest(principal(asker), question, twoHere)),
                    () -> outcome(() -> actions.chooseBest(principal(other), back, oneThere)));
            assertThat(results).as("round %s", i).containsOnly("OK");
        }
        assertThat(List.of(points(one), points(two))).containsOnly(PointService.BEST_ANSWER * ROUNDS);
        assertThat(List.of(history(one), history(two))).containsOnly(PointService.BEST_ANSWER * ROUNDS);
    }

    // ---------------------------------------------------------------- helpers

    private static Object outcome(Runnable action) {
        try {
            action.run();
            return "OK";
        } catch (ApiException e) {
            return e.getStatus() + " " + e.getMessage();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    /** Locks on the member's row that the transaction waiting for this row already has. */
    private int sharedByTheWaitingOne(long userId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM performance_schema.data_locks has
                JOIN performance_schema.data_locks waits ON waits.engine_transaction_id = has.engine_transaction_id
                    AND waits.object_schema = has.object_schema AND waits.object_name = has.object_name
                    AND waits.lock_data = has.lock_data AND waits.lock_status = 'WAITING'
                WHERE has.object_schema = DATABASE() AND has.object_name = 'users' AND has.lock_status = 'GRANTED'
                  AND has.lock_data = ?""", Integer.class, String.valueOf(userId));
    }

    /** Until another transaction waits for a row this member's transaction keeps (at most 5 s). */
    private void awaitALockWait(long userId) {
        for (int i = 0; i < 100; i++) {
            Integer waiting = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM performance_schema.data_locks
                    WHERE object_schema = DATABASE() AND object_name = 'users' AND lock_status = 'WAITING'
                      AND lock_data = ?""", Integer.class, String.valueOf(userId));
            if (waiting != null && waiting > 0) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("Nobody waits for the member's row");
    }

    private long user() {
        String email = "locks-" + UUID.randomUUID() + "@test.local";
        jdbc.update("""
                INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at)
                VALUES (?, 'Người thử khóa', 'USER', 'ACTIVE', TRUE, ?)""",
                email, Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private long blog(long authorId, String type, String status) {
        return insert("INSERT INTO blogs (author_id, blog_type, title, content, status) VALUES (?, ?, 'Bài thử khóa', "
                + "'Nội dung', ?)", authorId, type, status);
    }

    private long answer(long blogId, long authorId) {
        return insert("INSERT INTO comments (blog_id, author_id, content, status) VALUES (?, ?, 'Trả lời', 'PUBLISHED')",
                blogId, authorId);
    }

    private long insert(String sql, Object... args) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private int points(long userId) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id = ?", Integer.class, userId);
    }

    private int history(long userId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?",
                Integer.class, userId);
    }

    private static AppUserPrincipal principal(long userId) {
        return new AppUserPrincipal(userId, "u" + userId + "@test.local", "Người thử khóa", "USER", "/");
    }
}
