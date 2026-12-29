package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.blog.CommentPublishService;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Opinion;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Two people, or a person and the AI or the job, act on the same held content at the same moment (real threads against
 * MySQL): one after the other, no 500, nothing paid or announced twice, and nothing published that nobody read.
 */
class HeldRacesFlowTest extends HeldMarkerSupport {

    private static final int ROUNDS = 6;

    @Autowired
    private BlogPublishService posts;
    @Autowired
    private CommentPublishService comments;

    private long heldPost() {
        writtenLongAgo(author);
        long id = sendBlog(author, "POST", "Hỏi về " + word + " " + token, "Mọi người cẩn thận nhé").id();
        awaitHold("BLOG", id, "WAIT_MOD");
        return id;
    }

    private long heldComment(long blog, long by, Long parent) {
        sendComment(by, blog, parent, "Cẩn thận " + word).ok();
        long id = lastCommentOf(by);
        awaitHold("COMMENT", id, "WAIT_MOD");
        return id;
    }

    private String version(String type, long id) {
        return heldDetail(type, id).path("version").asText();
    }

    private static List<Integer> statuses(List<Answer> answers) {
        return answers.stream().map(Answer::status).toList();
    }

    @RepeatedTest(ROUNDS)
    void twoModeratorsApproveAtOnce() {
        long second = user("MODERATOR", "Người thứ hai " + token);
        long id = heldPost();
        long hold = holdId("BLOG", id);
        String version = version("BLOG", id);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> approve(second, hold, version), () -> approve(moderator, hold, version)));
        assertThat(statuses(answers)).containsExactlyInAnyOrder(200, 409, 409);
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @RepeatedTest(ROUNDS)
    void oneApprovesWhileAnotherRefuses() {
        long second = user("MODERATOR", "Người thứ hai " + token);
        long id = heldPost();
        long hold = holdId("BLOG", id);
        String version = version("BLOG", id);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> refuse(second, hold, version, "")));
        assertThat(statuses(answers)).containsExactlyInAnyOrder(200, 409);
        boolean approved = answers.get(0).status() == 200;
        assertThat(status("blogs", id)).isEqualTo(approved ? "PUBLISHED" : "REJECTED");
        assertThat(points(author)).isEqualTo(approved ? 10 : 0);
        assertThat(notifications(author)).hasSize(1);
    }

    @RepeatedTest(ROUNDS)
    void theAuthorEditsWhileAModeratorApproves() {
        long id = heldPost();
        long hold = holdId("BLOG", id);
        String version = version("BLOG", id);
        String edited = "Bản mới " + word + " " + token;
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> editBlog(author, id, edited, "Chưa ai đọc bản này")));
        assertThat(answers.get(1).status()).isEqualTo(200);
        assertThat(answers.get(0).status()).isIn(200, 404, 409);
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(status("blogs", id)).as("the new version was read by nobody").isEqualTo("PROCESSING");
        assertThat(jdbc.queryForObject("SELECT title FROM blogs WHERE id = ?", String.class, id)).isEqualTo(edited);
        assertThat(get("/api/blogs/" + id, member()).status()).isEqualTo(404);
        boolean first = answers.get(0).status() == 200;
        assertThat(points(author)).isEqualTo(first ? 10 : 0);
        approve(moderator, "BLOG", id).ok();
        assertThat(points(author)).isEqualTo(10);
    }

    @RepeatedTest(ROUNDS)
    void theAuthorDeletesWhileAModeratorApproves() {
        long id = heldPost();
        long hold = holdId("BLOG", id);
        String version = version("BLOG", id);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> delete("/api/blogs/" + id, author)));
        assertThat(answers.get(1).status()).isEqualTo(200);
        assertThat(answers.get(0).status()).isIn(200, 404, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE id = ?", Integer.class, id)).isZero();
        assertThat(points(author)).as("paid and taken back, or never paid").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM moderation_scans WHERE id = ? AND open_hold IS NOT NULL",
                Integer.class, hold)).isZero();
    }

    @RepeatedTest(ROUNDS)
    void theAccountIsDeletedWhileAModeratorDecides() {
        long blog = publishedBlog(member(), "POST");
        long id = heldPost();
        long comment = heldComment(blog, author, null);
        long hold = holdId("BLOG", id);
        long commentHold = holdId("COMMENT", comment);
        String version = version("BLOG", id);
        String commentVersion = version("COMMENT", comment);
        List<Answer> answers = together(List.of(() -> delete("/api/me", author),
                () -> approve(moderator, hold, version), () -> approve(moderator, commentHold, commentVersion)));
        assertThat(answers.get(0).status()).as(answers.get(0).body()).isEqualTo(200);
        assertThat(answers.get(1).status()).isIn(200, 409);
        assertThat(answers.get(2).status()).isIn(200, 409);
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, author)).isEqualTo("DELETED");
        assertThat(points(author)).as("a deleted account keeps no points").isZero();
        assertThat(commentCount(blog)).isZero();
        assertThat(get("/api/blogs/" + id, member()).status()).isEqualTo(404);
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
    }

    @RepeatedTest(ROUNDS)
    void anAdminLocksTheAccountWhileAModeratorApproves() {
        long admin = user("ADMIN", "Admin " + token);
        long blog = publishedBlog(member(), "POST");
        long comment = heldComment(blog, author, null);
        long hold = holdId("COMMENT", comment);
        String version = version("COMMENT", comment);
        List<Answer> answers = together(List.of(
                () -> put("/api/admin/users/" + author + "/status", admin, Map.of("status", "LOCKED", "reason", "Thử")),
                () -> approve(moderator, hold, version)));
        assertThat(answers.get(0).status()).as(answers.get(0).body()).isEqualTo(200);
        assertThat(answers.get(1).status()).isIn(200, 409);
        assertThat(commentCount(blog)).as("comments of a locked account are not counted").isZero();
    }

    @Test
    void manyCommentsOfOnePostAreApprovedTogether() {
        long owner = member();
        long blog = publishedBlog(owner, "POST");
        List<Callable<Answer>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            long id = heldComment(blog, member(), null);
            long hold = holdId("COMMENT", id);
            String version = version("COMMENT", id);
            calls.add(() -> approve(moderator, hold, version));
        }
        assertThat(statuses(together(calls))).containsOnly(200);
        assertThat(commentCount(blog)).isEqualTo(6);
        assertThat(notifications(owner)).hasSize(6);
    }

    /** The review and its hold are taken in one order by both, so one waits for the other. */
    @RepeatedTest(ROUNDS)
    void aPinIsRejectedWhileItsReviewIsApproved() {
        Map<String, Object> pin = new HashMap<>(Map.of("lat", 34 + Math.random(), "lng", 132 + Math.random(),
                "nameEn", "Hana " + token, "categoryId", "food", "rating", 5, "content", "Trước quán có " + word,
                "confirmDuplicate", true));
        Answer sent = post("/api/map/pins", author, pin).ok();
        long place = sent.data().path("placeId").asLong();
        long id = sent.data().path("reviewId").asLong();
        awaitHold("REVIEW", id, "WAIT_MOD");
        long hold = holdId("REVIEW", id);
        String version = version("REVIEW", id);
        long reason = get("/api/moderator/pins/" + place, moderator).ok().data().path("rejectReasons").get(0).path("id").asLong();
        long second = user("MODERATOR", "Người thứ hai " + token);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> post("/api/moderator/pins/" + place + "/reject", second, Map.of("reasonId", reason))));
        assertThat(answers.get(1).status()).isEqualTo(200);
        assertThat(answers.get(0).status()).isIn(200, 409);
        assertThat(status("places", place)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE id = ?", Integer.class, id)).isZero();
        assertThat(holdState("REVIEW", id)).isEqualTo(answers.get(0).status() == 200 ? "APPROVED" : "CLOSED");
        assertThat(points(author)).as("paid and taken back, or never paid").isZero();
    }

    /** The merge drops the held review (its author has a newer one on the kept place) while it is approved. */
    @RepeatedTest(ROUNDS)
    void twoPlacesAreMergedWhileAReviewIsApproved() {
        long kept = place();
        long merged = place();
        Map<String, Object> text = Map.of("rating", 5, "content", "Trước quán có " + word);
        Map<String, Object> older = new HashMap<>(text);
        older.put("placeId", merged);
        long id = post("/api/reviews", author, older).ok().id();
        awaitHold("REVIEW", id, "WAIT_MOD");
        jdbc.update("UPDATE reviews SET created_at = created_at - INTERVAL 1 DAY WHERE id = ?", id);
        post("/api/reviews", author, Map.of("placeId", kept, "rating", 4, "content", "Quán ngon, dễ tìm")).ok();
        long hold = holdId("REVIEW", id);
        String version = version("REVIEW", id);
        long second = user("MODERATOR", "Người thứ hai " + token);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> post("/api/moderator/merges", second, Map.of("keptId", kept, "mergedId", merged, "fields", Map.of(),
                        "confirmed", true))));
        assertThat(answers.get(1).status()).isEqualTo(200);
        assertThat(answers.get(0).status()).isIn(200, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE author_id = ?", Integer.class, author)).isEqualTo(1);
        assertThat(holdState("REVIEW", id)).isEqualTo(answers.get(0).status() == 200 ? "APPROVED" : "CLOSED");
    }

    /** Several events go at once while new content is held: closing holds locks no gaps between their rows. */
    @RepeatedTest(ROUNDS)
    void eventsAreDeletedWhileReviewsArrive() {
        List<Long> festivals = List.of(event(), event(), event());
        for (long festival : festivals) {
            long id = post("/api/events/" + festival + "/reviews", member(), Map.of("rating", 5, "content",
                    "Gần lễ hội có " + word)).ok().id();
            awaitHold("REVIEW", id, "WAIT_MOD");
        }
        long open = event();
        List<Callable<Answer>> calls = new ArrayList<>();
        festivals.forEach(festival -> calls.add(() -> delete("/api/moderator/events/" + festival, moderator)));
        for (int i = 0; i < 4; i++) {
            long by = member();
            calls.add(() -> post("/api/events/" + open + "/reviews", by, Map.of("rating", 5, "content",
                    "Gần lễ hội có " + word)));
        }
        assertThat(statuses(together(calls))).containsOnly(200);
        await("holds", () -> jdbc.queryForObject("SELECT COUNT(*) FROM moderation_scans WHERE hold_state = 'WAIT_MOD'",
                Integer.class) == 4);
    }

    @RepeatedTest(ROUNDS)
    void theWriterEditsACommentWhileItIsApproved() {
        long owner = member();
        long blog = publishedBlog(owner, "POST");
        long id = heldComment(blog, author, null);
        long hold = holdId("COMMENT", id);
        String version = version("COMMENT", id);
        List<Answer> answers = together(List.of(() -> approve(moderator, hold, version),
                () -> put("/api/comments/" + id, author, Map.of("content", "Viết lại cho gọn"))));
        assertThat(answers.get(0).status()).isIn(200, 404, 409);
        assertThat(answers.get(1).status()).isEqualTo(200);
        assertThat(status("comments", id)).isEqualTo("PUBLISHED");
        assertThat(commentCount(blog)).isEqualTo(1);
        assertThat(notifications(owner)).as("announced once").hasSize(1);
    }

    @RepeatedTest(ROUNDS)
    void theJobRunsWhileAModeratorDecidesAndAMemberReports() {
        long owner = member();
        long blog = publishedBlog(owner, "POST");
        long id = heldComment(blog, author, null);
        long post = heldPost();
        later(5);
        long hold = holdId("COMMENT", id);
        long postHold = holdId("BLOG", post);
        String version = version("COMMENT", id);
        String postVersion = version("BLOG", post);
        long reason = get("/api/blogs/" + blog, owner).ok().data().path("reportReasons").path(0).path("id").asLong();
        long reporter = member();
        List<Integer> results = together(List.of(
                () -> approve(moderator, hold, version).status(),
                () -> approve(moderator, postHold, postVersion).status(),
                () -> {
                    comments.retryPending();
                    return 200;
                },
                () -> {
                    posts.retryPending();
                    return 200;
                },
                () -> post("/api/blogs/" + blog + "/report", reporter, Map.of("reasonId", reason, "note", "")).status(),
                () -> post("/api/blogs/" + blog + "/like", reporter, null).status()));
        assertThat(results).containsOnly(200);
        assertThat(status("comments", id)).isEqualTo("PUBLISHED");
        assertThat(status("blogs", post)).isEqualTo("PUBLISHED");
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(owner)).hasSize(1);
    }

    /** Twelve posts sent together by a member with one free place left: the limit is counted under a lock. */
    @Test
    void theLimitHoldsForPostsSentTogether() {
        for (int i = 0; i < 8; i++) {
            heldPost();
        }
        List<Callable<Answer>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String title = "Bài gửi cùng lúc " + i + " " + word;
            calls.add(() -> sendBlog(author, "POST", title, "Nội dung"));
        }
        List<Integer> statuses = statuses(together(calls));
        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(2);
        assertThat(statuses.stream().filter(s -> s == 429)).hasSize(4);
    }

    // ---------------------------------------------------------------- the AI

    @Test
    void anAnswerAboutAnOlderVersionIsDroppedAndTheNewVersionIsRead() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch edited = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicBoolean inTransaction = new AtomicBoolean();
        when(judge.available()).thenReturn(true);
        doAnswer(call -> {
            inTransaction.compareAndSet(false, TransactionSynchronizationManager.isActualTransactionActive());
            if (calls.incrementAndGet() == 1) {
                asked.countDown();
                edited.await(20, TimeUnit.SECONDS);
                return new Opinion(Decision.PUBLISH, "Bản cũ vô hại.", "test-model");
            }
            return new Opinion(Decision.REFUSE, "Bản mới mời gọi.", "test-model");
        }).when(judge).judge(any());
        long id = sendBlog(author, "POST", "Bản một " + word, "Vô hại").id();
        assertThat(asked.await(20, TimeUnit.SECONDS)).isTrue();
        // While the AI reads, nothing is locked: the author edits at once
        editBlog(author, id, "Bản hai " + word, "Mời gọi").ok();
        edited.countDown();
        awaitStatus("blogs", id, "REJECTED");
        assertThat(calls.get()).isEqualTo(2);
        assertThat(inTransaction).as("no transaction is open while the AI is asked").isFalse();
        assertThat(points(author)).isZero();
        assertThat(notifications(author)).hasSize(1).first().asString().contains("“Bản hai " + word + "”");
    }

    @Test
    void anAnswerForAPostDeletedMeanwhileIsDropped() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch deleted = new CountDownLatch(1);
        when(judge.available()).thenReturn(true);
        doAnswer(call -> {
            asked.countDown();
            deleted.await(20, TimeUnit.SECONDS);
            return new Opinion(Decision.PUBLISH, "Vô hại.", "test-model");
        }).when(judge).judge(any());
        long id = upload(HttpMethod.POST, "/api/blogs", author, "post", blogBody("Bản một " + word, "Vô hại"), photo()).id();
        assertThat(asked.await(20, TimeUnit.SECONDS)).isTrue();
        // Not in the Moderators' queue while the AI reads it
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        delete("/api/blogs/" + id, author).ok();
        deleted.countDown();
        Thread.sleep(300);
        assertThat(points(author)).isZero();
        assertThat(notifications(author)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_transactions WHERE user_id = ?", Integer.class, author))
                .isZero();
    }
}
