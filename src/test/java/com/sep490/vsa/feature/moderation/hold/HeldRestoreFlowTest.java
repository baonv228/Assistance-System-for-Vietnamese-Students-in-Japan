package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.blog.CommentPublishService;
import com.sep490.vsa.feature.event.EventReviewPublishService;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ImageModerator;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.review.ReviewPublishService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A Moderator removes reported content ("Gỡ") that was edited after the report, then takes it back ("Khôi phục"): only
 * a version that may be shown is published by that, whatever kind of content it is.
 */
class HeldRestoreFlowTest extends HeldMarkerSupport {

    enum Kind {
        POST("BLOG", "blogs", "/api/blogs/", "Bài viết"),
        QUESTION("BLOG", "blogs", "/api/questions/", "Câu hỏi"),
        COMMENT("COMMENT", "comments", "/api/comments/", "Bình luận"),
        ANSWER("COMMENT", "comments", "/api/comments/", "Câu trả lời"),
        REVIEW("REVIEW", "reviews", "/api/reviews/", "Review"),
        EVENT_REVIEW("REVIEW", "reviews", "/api/event-reviews/", "Review");

        final String type;
        final String table;
        final String path;
        final String called;

        Kind(String type, String table, String path, String called) {
            this.type = type;
            this.table = table;
            this.path = path;
            this.called = called;
        }
    }

    @Autowired
    private BlogPublishService posts;
    @Autowired
    private CommentPublishService comments;
    @Autowired
    private ReviewPublishService reviews;
    @Autowired
    private EventReviewPublishService eventReviews;

    private Kind kind;
    private long id;
    /** Where everyone reads the content. */
    private String page;
    /** The author of the post a comment stands under. */
    private long owner;
    /** Only the text of this content holds it. */
    private String mark;

    @BeforeEach
    void pointsThatDoNotReachZero() {
        jdbc.update("UPDATE users SET points = 100 WHERE id = ?", author);
        mark = "nd" + token;
    }

    // ---------------------------------------------------------------- the steps

    private Map<String, Object> body(String text) {
        if (kind == Kind.POST || kind == Kind.QUESTION) {
            Map<String, Object> blog = blogBody("Bài " + token, text + " " + mark);
            blog.put("keepMediaIds", List.of());
            return blog;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", text + " " + mark);
        if (kind == Kind.REVIEW || kind == Kind.EVENT_REVIEW) {
            body.put("rating", 5);
            body.put("keepMediaIds", List.of());
        }
        return body;
    }

    /** Harmless content of this kind, published and then reported by a member. */
    private void publishedAndReported(Kind of) {
        kind = of;
        String text = "Nội dung bình thường";
        switch (of) {
            case POST, QUESTION -> {
                id = sendBlog(author, of == Kind.POST ? "POST" : "QA", "Bài " + token, text + " " + mark).id();
                page = of.path + id;
            }
            case COMMENT, ANSWER -> {
                owner = member();
                long blog = publishedBlog(owner, of == Kind.COMMENT ? "POST" : "QA");
                sendComment(author, blog, null, text + " " + mark).ok();
                id = lastCommentOf(author);
                page = (of == Kind.COMMENT ? "/api/blogs/" : "/api/questions/") + blog;
            }
            case REVIEW -> {
                long place = place();
                Map<String, Object> body = body(text);
                body.put("placeId", place);
                id = post("/api/reviews", author, body).id();
                page = "/api/map/places/" + place + "/reviews";
            }
            default -> {
                long festival = event();
                id = post("/api/events/" + festival + "/reviews", author, body(text)).id();
                page = "/api/events/" + festival;
            }
        }
        assertThat(status(of.table, id)).isEqualTo("PUBLISHED");
        assertThat(shown()).isTrue();
        long reason = jdbc.queryForObject("SELECT MIN(id) FROM reason_options WHERE scope = 'REPORT'", Long.class);
        post(of.path + id + "/report", member(), Map.of("reasonId", reason, "note", "")).ok();
    }

    private void edit(String text, MockMultipartFile... photos) {
        switch (kind) {
            case COMMENT, ANSWER -> put(kind.path + id, author, body(text)).ok();
            case POST -> upload(HttpMethod.PUT, kind.path + id, author, "post", body(text), photos).ok();
            case QUESTION -> upload(HttpMethod.PUT, kind.path + id, author, "question", body(text), photos).ok();
            default -> upload(HttpMethod.PUT, kind.path + id, author, "review", body(text), photos).ok();
        }
    }

    private void editedIntoASuspiciousOne() {
        edit("Mọi người cẩn thận với " + word);
        awaitHold(kind.type, id, "WAIT_MOD");
        assertThat(status(kind.table, id)).isEqualTo("PROCESSING");
    }

    private long reportCase() {
        return jdbc.queryForObject("SELECT MAX(id) FROM report_cases WHERE target_type = ? AND target_id = ?", Long.class,
                kind.type, id);
    }

    private void remove() {
        long reason = get("/api/moderator/reports/" + reportCase(), moderator).ok().data().path("removeReasons").path(0)
                .path("id").asLong();
        int before = points(author);
        post("/api/moderator/reports/" + reportCase() + "/remove", moderator, Map.of("reasonId", reason, "note", "")).ok();
        assertThat(status(kind.table, id)).isEqualTo("REMOVED");
        assertThat(points(author)).isEqualTo(before - 20);
        assertThat(holdState(kind.type, id)).isNotIn("WAIT_AI", "WAIT_MOD");
        assertThat(waitingCount()).isZero();
    }

    /** @return what the Moderator reads */
    private String restore() {
        int before = points(author);
        Answer answer = post("/api/moderator/reports/" + reportCase() + "/restore", moderator, null).ok();
        assertThat(points(author)).as("the 20 points come back whatever it becomes").isEqualTo(before + 20);
        assertThat(post("/api/moderator/reports/" + reportCase() + "/restore", moderator, null).status()).isEqualTo(409);
        return answer.text("message");
    }

    private boolean shown() {
        return get(page, null).body().contains(mark);
    }

    private int waitingCount() {
        return get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt();
    }

    private String lastNotice() {
        List<String> notices = notifications(author);
        return notices.get(notices.size() - 1);
    }

    private void jobsRun() {
        later(5);
        posts.retryPending();
        comments.retryPending();
        reviews.retryPending();
        eventReviews.retryPending();
    }

    private String loggedStatus() {
        return jdbc.queryForObject("""
                SELECT new_value->>'$.status' FROM activity_logs WHERE action = 'REPORT_RESTORED' AND target_type = ?
                  AND target_id = ? ORDER BY id DESC LIMIT 1""", String.class, kind.type, id);
    }

    /** What another member hears when they try to change or delete the content. */
    private void assertOthersHear(int status, String message) {
        long other = member();
        List<Answer> answers = new ArrayList<>();
        answers.add(delete(kind.path + id, other));
        switch (kind) {
            case COMMENT, ANSWER -> answers.add(put(kind.path + id, other, body("Người khác sửa")));
            case POST, QUESTION -> {
                answers.add(get(kind.path + id + "/edit", other));
                answers.add(upload(HttpMethod.PUT, kind.path + id, other, kind == Kind.POST ? "post" : "question",
                        body("Người khác sửa")));
            }
            default -> {
                if (kind == Kind.REVIEW) {
                    answers.add(get(kind.path + id + "/edit", other));
                }
                answers.add(upload(HttpMethod.PUT, kind.path + id, other, "review", body("Người khác sửa")));
            }
        }
        assertThat(answers).extracting(Answer::status).containsOnly(status);
        assertThat(answers).extracting(Answer::message).containsOnly(message);
    }

    // ---------------------------------------------------------------- the cases

    /** An id says nothing about what waits, was refused or belongs to a locked account. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void toOtherMembersContentTheyCannotSeeIsNotThere(Kind of) {
        publishedAndReported(of);
        assertOthersHear(403, "Bạn không có quyền thực hiện thao tác này.");
        String missing = delete(of.path + 999_999_999L, member()).message();

        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", author);
        assertOthersHear(404, missing);
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", author);
        for (String hidden : List.of("PROCESSING", "REJECTED", "HIDDEN", "REMOVED")) {
            jdbc.update("UPDATE " + of.table + " SET status = ? WHERE id = ?", hidden, id);
            assertOthersHear(404, missing);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + of.table + " WHERE id = ?", Integer.class, id)).isOne();

        jdbc.update("UPDATE " + of.table + " SET status = 'REJECTED' WHERE id = ?", id);
        delete(of.path + id, author).ok();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + of.table + " WHERE id = ?", Integer.class, id)).isZero();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void whatWaitedForApprovalWaitsAgain(Kind of) {
        publishedAndReported(of);
        editedIntoASuspiciousOne();
        long first = holdId(of.type, id);
        String version = heldDetail(of.type, id).path("version").asText();
        remove();
        assertThat(holdState(of.type, id)).isEqualTo("CLOSED");
        assertClosedForModerators(moderator, first, version);
        aiSays(Decision.PUBLISH, "Không được hỏi.");

        assertThat(restore()).contains("hoàn 20 điểm").contains("“Chờ duyệt”").doesNotContain("Đã khôi phục");
        assertThat(status(of.table, id)).isEqualTo("PROCESSING");
        assertThat(holdState(of.type, id)).isEqualTo("WAIT_MOD");
        assertThat(holdId(of.type, id)).isGreaterThan(first);
        assertThat(loggedStatus()).isEqualTo("PROCESSING");
        assertThat(shown()).isFalse();
        assertThat(lastNotice()).startsWith(of.called).contains("đang chờ Moderator duyệt").contains("hoàn 20 điểm")
                .doesNotContain("khôi phục");

        jobsRun();
        assertThat(status(of.table, id)).isEqualTo("PROCESSING");
        verify(judge, never()).judge(any());
        assertThat(waitingCount()).isEqualTo(1);
        approve(moderator, of.type, id).ok();
        assertThat(status(of.table, id)).isEqualTo("PUBLISHED");
        assertThat(shown()).isTrue();
        assertThat(lastNotice()).contains("đã được duyệt và đã được đăng");
        if (of.type.equals("COMMENT")) {
            assertThat(notifications(owner)).as("announced when it was sent, not again").hasSize(1);
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void whatWasRefusedGoesBackToItsAuthor(Kind of) {
        publishedAndReported(of);
        editedIntoASuspiciousOne();
        refuse(moderator, of.type, id, "").ok();
        assertThat(status(of.table, id)).isEqualTo("REJECTED");
        remove();

        assertThat(restore()).contains("đã bị từ chối khi duyệt").doesNotContain("Đã khôi phục");
        assertThat(status(of.table, id)).isEqualTo("REJECTED");
        assertThat(loggedStatus()).isEqualTo("REJECTED");
        assertThat(lastNotice()).startsWith(of.called).contains("chưa được đăng vì đã bị từ chối khi duyệt")
                .doesNotContain("khôi phục");
        jobsRun();
        assertThat(status(of.table, id)).isEqualTo("REJECTED");
        assertThat(shown()).isFalse();
        assertThat(waitingCount()).isZero();
        // The author may still mend it
        edit("Nội dung đã sửa cho tử tế");
        assertThat(status(of.table, id)).isEqualTo("PUBLISHED");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void harmlessOrApprovedContentIsPublishedAgain(Kind of) {
        publishedAndReported(of);
        remove();
        assertThat(restore()).isEqualTo("Đã khôi phục nội dung và hoàn 20 điểm cho tác giả.");
        assertThat(status(of.table, id)).isEqualTo("PUBLISHED");
        assertThat(shown()).isTrue();
        assertThat(lastNotice()).endsWith(" đã được Moderator khôi phục. Bạn được hoàn 20 điểm.");
        assertThat(loggedStatus()).isEqualTo("PUBLISHED");
        assertThat(holds(of.type, id)).isZero();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void anApprovedVersionIsPublishedAgainWithoutASecondLook(Kind of) {
        publishedAndReported(of);
        editedIntoASuspiciousOne();
        approve(moderator, of.type, id).ok();
        remove();
        assertThat(restore()).isEqualTo("Đã khôi phục nội dung và hoàn 20 điểm cho tác giả.");
        assertThat(status(of.table, id)).isEqualTo("PUBLISHED");
        assertThat(shown()).isTrue();
        assertThat(holds(of.type, id)).isEqualTo(1);
    }

    /** Published while the word was not on the list yet: suspicious and approved by nobody. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void aWordAddedAfterItWasPublishedCounts(Kind of) {
        publishedAndReported(of);
        String later = addWord(Level.REVIEW);
        jdbc.update("UPDATE " + of.table + " SET content = CONCAT(content, ' ', ?) WHERE id = ?", later, id);
        remove();
        restore();
        assertThat(status(of.table, id)).isEqualTo("PROCESSING");
        assertThat(heldDetail(of.type, id).path("keyword").asText()).isEqualTo(later);

        jdbc.update("UPDATE " + of.table + " SET status = 'PUBLISHED' WHERE id = ?", id);
        post(of.path + id + "/report", member(), Map.of("reasonId", jdbc.queryForObject(
                "SELECT MIN(id) FROM reason_options WHERE scope = 'REPORT'", Long.class), "note", "")).ok();
        remove();
        changeLevel(later, Level.BLOCK);
        assertThat(restore()).contains("vì có từ khóa không được phép “" + later + "”");
        assertThat(status(of.table, id)).isEqualTo("REJECTED");
        assertThat(waitingCount()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"POST", "QUESTION", "REVIEW", "EVENT_REVIEW"})
    void aPhotoThatWasNotScannedYetIsScannedFirst(Kind of) {
        publishedAndReported(of);
        when(images.check(any(byte[].class))).thenReturn(new ImageModerator.Verdict("ERROR", "{}"));
        edit("Mọi người xem ảnh nhé", photo());
        await("a first try", () -> scans("ERROR") > 0);
        remove();

        assertThat(restore()).contains("khi ảnh hoặc video được quét xong").doesNotContain("Chờ duyệt");
        assertThat(status(of.table, id)).isEqualTo("PROCESSING");
        assertThat(holds(of.type, id)).isZero();
        assertThat(shown()).isFalse();
        assertThat(lastNotice()).contains("sẽ hiện lại khi ảnh hoặc video được quét xong").doesNotContain("khôi phục");

        when(images.check(any(byte[].class))).thenReturn(new ImageModerator.Verdict("PASS", "{}"));
        jdbc.update("UPDATE moderation_scans SET created_at = created_at - INTERVAL 2 HOUR WHERE target_type = 'MEDIA'");
        jobsRun();
        awaitStatus(of.table, id, "PUBLISHED");
        assertThat(shown()).isTrue();
    }

    private int scans(String result) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM moderation_scans s JOIN media m ON s.target_type = 'MEDIA' AND s.target_id = m.id
                WHERE COALESCE(m.blog_id, m.review_id) = ? AND s.result = ?""", Integer.class, id, result);
    }

    /** The word is in a photo that passed its scan: the same rules, and only a person decides. */
    @Test
    void aSuspiciousPhotoWaitsAgainAndARefusedOneIsNotPublished() {
        publishedAndReported(Kind.POST);
        photosSay("Ở đây có " + word);
        edit("Mọi người xem ảnh nhé", photo());
        awaitHold("BLOG", id, "WAIT_MOD");
        remove();
        assertThat(restore()).contains("“Chờ duyệt”");
        assertThat(heldDetail("BLOG", id).path("why").asText()).isEqualTo("MEDIA");
        refuse(moderator, "BLOG", id, "").ok();

        // Removed once more after the refusal
        jdbc.update("UPDATE report_cases SET decision = 'REMOVE' WHERE id = ?", reportCase());
        jdbc.update("UPDATE blogs SET status = 'REMOVED' WHERE id = ?", id);
        post("/api/moderator/reports/" + reportCase() + "/restore", moderator, null).ok();
        assertThat(status("blogs", id)).isEqualTo("REJECTED");
    }
}
