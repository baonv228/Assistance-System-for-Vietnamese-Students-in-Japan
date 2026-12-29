package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.blog.CommentPublishService;
import com.sep490.vsa.feature.event.EventReviewPublishService;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.review.ReviewPublishService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.test.annotation.DirtiesContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The code on a database that has run V45 but not V46 (the shared server database keeps Flyway off): its own database
 * {@code asvsj_hold_v45_test_20261227}, migrated to V45 only. Every keyword refuses the text at once as before, nothing
 * waits, and posting, commenting, reviewing, pinning and the pages that show them work: no query names a new column.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_hold_v45_test_20261227?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.hikari.maximum-pool-size=4",
        "spring.flyway.target=45",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HeldBeforeV46FlowTest extends HoldTestSupport {

    @Autowired
    private BlogPublishService posts;
    @Autowired
    private CommentPublishService comments;
    @Autowired
    private ReviewPublishService reviews;
    @Autowired
    private EventReviewPublishService eventReviews;
    @Autowired
    private HoldCleanup cleanup;

    @Override
    void emptyTheQueue() {
        // Nothing is ever held here, and the columns do not exist
    }

    @BeforeEach
    void theDatabaseStopsAtV45() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '46'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND column_name IN ('hold_state', 'text_hash', 'open_hold')""",
                Integer.class)).isZero();
    }

    private Map<String, Object> review(Long placeId, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("placeId", placeId);
        body.put("rating", 5);
        body.put("content", content);
        body.put("keepMediaIds", List.of());
        return body;
    }

    @Test
    void aSuspiciousWordIsRefusedAtOnceAsBefore() {
        aiSays(Decision.PUBLISH, "Không được hỏi.");
        long blog = publishedBlog(member(), "POST");
        Answer sent = sendBlog(author, "POST", "Cảnh báo " + token, "Có người mời vào nhà cái, mọi người cẩn thận");
        assertThat(sent.status()).isEqualTo(400);
        assertThat(sent.message()).isEqualTo("Chưa đăng được: nội dung chứa từ khóa không được phép “nhà cái”. "
                + "Hãy sửa rồi gửi lại.");
        assertThat(sendComment(author, blog, null, "Cẩn thận vay nóng").status()).isEqualTo(400);
        assertThat(post("/api/reviews", author, review(place(), "Cạnh quán có chỗ vay nóng")).status()).isEqualTo(400);
        photosSay("Vào nhà cái ngay");
        long id = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).id();
        awaitStatus("blogs", id, "REJECTED");
        assertThat(notifications(author)).last().asString().contains("“nhà cái”");
        verify(judge, never()).judge(any());
    }

    @Test
    void postsQuestionsAndCommentsWorkAsBefore() {
        long reader = member();
        Answer sent = sendBlog(author, "POST", "Bài thường " + token, "Nội dung thường").ok();
        assertThat(sent.text("status")).isEqualTo("PUBLISHED");
        assertThat(sent.text("held")).isNull();
        long id = sent.id();
        assertThat(points(author)).isEqualTo(10);
        assertThat(get("/api/blogs/" + id + "/edit", author).ok().text("held")).isNull();
        editBlog(author, id, "Bài thường " + token, "Đã sửa").ok();
        sendComment(reader, id, null, "Cảm ơn bạn").ok();
        long comment = lastCommentOf(reader);
        sendComment(author, id, comment, "Không có gì").ok();
        put("/api/comments/" + comment, reader, Map.of("content", "Cảm ơn bạn nhiều")).ok();
        JsonNode page = get("/api/blogs/" + id, reader).ok().data();
        assertThat(page.path("comments").get(0).path("content").asText()).isEqualTo("Cảm ơn bạn nhiều");
        assertThat(page.path("comments").get(0).path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(page.path("comments").get(0).path("held").isNull()).isTrue();
        assertThat(commentCount(id)).isEqualTo(2);
        delete("/api/comments/" + comment, reader).ok();

        long question = sendBlog(author, "QA", "Câu hỏi thường " + token, "").id();
        sendComment(reader, question, null, "Bạn hỏi ở phường nhé").ok();
        put("/api/questions/" + question + "/best-answer", author, Map.of("answerId", lastCommentOf(reader))).ok();
        get("/api/questions/" + question, author).ok();

        get("/api/me/home", reader).ok();
        get("/api/me/for-you", reader).ok();
        get("/api/users/" + author, reader).ok();
        assertThat(get("/api/me/notifications/summary", author).ok().data().path("processing").asInt()).isZero();
        delete("/api/blogs/" + id, author).ok();
        delete("/api/questions/" + question, author).ok();
    }

    @Test
    void filesReviewsPinsAndEventsWorkAsBefore() {
        long reader = member();
        long post = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).id();
        awaitStatus("blogs", post, "PUBLISHED");
        String key = jdbc.queryForObject("SELECT storage_key FROM media WHERE blog_id = ?", String.class, post);
        assertThat(get("/media/" + key, null).status()).isEqualTo(200);
        jdbc.update("UPDATE blogs SET status = 'PROCESSING' WHERE id = ?", post);
        assertThat(get("/media/" + key, reader).status()).isEqualTo(404);
        assertThat(get("/media/" + key, moderator).status()).isEqualTo(404);
        jdbc.update("UPDATE blogs SET status = 'PUBLISHED' WHERE id = ?", post);

        long place = place();
        long review = post("/api/reviews", author, review(place, "Quán ngon, dễ tìm")).id();
        put("/api/reviews/" + review, author, review(null, "Quán ngon, chủ dễ thương")).ok();
        get("/api/reviews/" + review + "/edit", author).ok();
        assertThat(get("/api/map/places/" + place + "/reviews", reader).ok().data().path("items")).hasSize(1);
        delete("/api/reviews/" + review, author).ok();

        long festival = event();
        long eventReview = post("/api/events/" + festival + "/reviews", author, review(null, "Đông vui, nhiều đồ ăn")).id();
        put("/api/event-reviews/" + eventReview, author, review(null, "Đông vui, đồ ăn ngon")).ok();
        assertThat(get("/api/events/" + festival, reader).ok().data().path("reviews")).hasSize(1);
        get("/api/events/" + festival + "/review-form", author).ok();
        delete("/api/event-reviews/" + eventReview, author).ok();
        delete("/api/moderator/events/" + festival, moderator).ok();

        Map<String, Object> pin = review(null, "Quán ngon, dễ tìm lắm");
        pin.remove("placeId");
        pin.remove("keepMediaIds");
        pin.put("lat", 34.0 + Math.random());
        pin.put("lng", 136.0 + Math.random());
        pin.put("nameEn", "Hana " + token);
        pin.put("categoryId", "food");
        pin.put("confirmDuplicate", true);
        long pinned = post("/api/map/pins", author, pin).ok().data().path("placeId").asLong();
        assertThat(get("/api/moderator/pins/" + pinned, moderator).ok().data().path("scanning").asBoolean()).isFalse();
        post("/api/moderator/pins/" + pinned + "/approve", moderator, Map.of("nameVi", "", "categoryId", "")).ok();
        get("/api/map/places/" + pinned, reader).ok();
    }

    /** "Gỡ" then "Khôi phục", and merging two places reviewed by one member, touch no hold. */
    @Test
    void removedContentComesBackPublishedAsBefore() {
        jdbc.update("UPDATE users SET points = 100 WHERE id = ?", author);
        long blog = sendBlog(author, "POST", "Bài thường " + token, "Nội dung thường").id();
        long commented = publishedBlog(member(), "QA");
        sendComment(author, commented, null, "Bạn hỏi ở phường nhé").ok();
        long comment = lastCommentOf(author);
        long place = place();
        long review = post("/api/reviews", author, review(place, "Quán ngon, dễ tìm")).id();
        long reason = jdbc.queryForObject("SELECT MIN(id) FROM reason_options WHERE scope = 'REPORT'", Long.class);
        int before = points(author);
        Map<String, Long> reported = Map.of("blogs", blog, "comments", comment, "reviews", review);
        reported.forEach((table, id) -> {
            post("/api/" + table + "/" + id + "/report", member(), Map.of("reasonId", reason, "note", "")).ok();
            String type = Map.of("blogs", "BLOG", "comments", "COMMENT", "reviews", "REVIEW").get(table);
            String reports = "/api/moderator/reports/" + jdbc.queryForObject(
                    "SELECT MAX(id) FROM report_cases WHERE target_type = ? AND target_id = ?", Long.class, type, id);
            post(reports + "/remove", moderator, Map.of("reasonId", reason, "note", "")).ok();
            assertThat(status(table, id)).isEqualTo("REMOVED");
            assertThat(post(reports + "/restore", moderator, null).ok().text("message"))
                    .isEqualTo("Đã khôi phục nội dung và hoàn 20 điểm cho tác giả.");
            assertThat(status(table, id)).isEqualTo("PUBLISHED");
            assertThat(notifications(author)).last().asString()
                    .endsWith(" đã được Moderator khôi phục. Bạn được hoàn 20 điểm.");
        });
        assertThat(points(author)).isEqualTo(before);

        long merged = place();
        post("/api/reviews", author, review(merged, "Quán này cũng ngon")).ok();
        post("/api/moderator/merges", moderator, Map.of("keptId", place, "mergedId", merged, "fields", Map.of(),
                "confirmed", true)).ok();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE author_id = ?", Integer.class, author)).isEqualTo(1);
    }

    @Test
    void theQueueIsEmptyAndTheJobsRun() {
        JsonNode page = get("/api/moderator/held", moderator).ok().data();
        assertThat(page.path("ready").asBoolean()).isFalse();
        assertThat(page.path("items")).isEmpty();
        assertThat(page.path("total").asInt()).isZero();
        assertThat(page.path("waitingCount").asInt()).isZero();
        assertThat(get("/api/moderator/held?tab=DONE&kind=POST&page=3", moderator).ok().data().path("ready").asBoolean())
                .isFalse();
        assertThat(get("/api/moderator/held/1", moderator).status()).isEqualTo(404);
        assertThat(approve(moderator, 1, "x").status()).isEqualTo(404);
        assertThat(refuse(moderator, 1, "x", "").status()).isEqualTo(404);

        long waiting = sendBlog(author, "POST", "Bài đang chờ quét " + token, "Nội dung").id();
        jdbc.update("UPDATE blogs SET status = 'PROCESSING', created_at = NOW() - INTERVAL 5 MINUTE WHERE id = ?", waiting);
        long place = place();
        long review = post("/api/reviews", author, review(place, "Quán ngon, dễ tìm")).id();
        jdbc.update("UPDATE reviews SET status = 'PROCESSING', updated_at = NOW() - INTERVAL 5 MINUTE WHERE id = ?", review);
        posts.retryPending();
        reviews.retryPending();
        eventReviews.retryPending();
        comments.retryPending();
        cleanup.tidy();
        awaitStatus("blogs", waiting, "PUBLISHED");
        awaitStatus("reviews", review, "PUBLISHED");
        delete("/api/me", author).ok();
    }
}
