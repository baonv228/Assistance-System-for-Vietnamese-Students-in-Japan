package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.CommentPublishService;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Comments, answers and replies holding a suspicious word. */
class HeldCommentsFlowTest extends HeldMarkerSupport {

    @Autowired
    private CommentPublishService comments;

    private long owner;
    private long blog;

    @BeforeEach
    void aPostOfSomebodyElse() {
        owner = member();
        blog = publishedBlog(owner, "POST");
    }

    private long heldComment(long by, Long parent) {
        Answer sent = sendComment(by, blog, parent, "Cẩn thận " + word + " " + token).ok();
        assertThat(sent.message()).contains("“" + word + "”");
        long id = lastCommentOf(by);
        awaitHold("COMMENT", id, "WAIT_MOD");
        return id;
    }

    /** The comment as this viewer gets it on the post's page; null when it is not there. */
    private JsonNode seen(long blogId, long commentId, Long viewer) {
        String type = jdbc.queryForObject("SELECT blog_type FROM blogs WHERE id = ?", String.class, blogId);
        JsonNode page = get(("QA".equals(type) ? "/api/questions/" : "/api/blogs/") + blogId, viewer).ok().data();
        return find(page.path("comments"), commentId);
    }

    private static JsonNode find(JsonNode nodes, long id) {
        for (JsonNode node : nodes) {
            if (node.path("id").asLong() == id) {
                return node;
            }
            JsonNode below = find(node.path("replies"), id);
            if (below != null) {
                return below;
            }
        }
        return null;
    }

    private Answer edit(long by, long commentId, String content) {
        return put("/api/comments/" + commentId, by, Map.of("content", content));
    }

    // ---------------------------------------------------------------- first publication

    @Test
    void aHeldCommentIsItsWritersOnlyAndNobodyIsToldUntilItIsApproved() {
        long parentAuthor = member();
        long parent = publishedComment(blog, parentAuthor, null);
        Answer sent = sendComment(author, blog, parent, "Cẩn thận " + word + " " + token).ok();
        long id = lastCommentOf(author);
        assertThat(sent.message()).isEqualTo("Đã gửi. Bình luận có từ “" + word
                + "” nên cần được duyệt trước khi mọi người thấy.");
        awaitHold("COMMENT", id, "WAIT_MOD");

        assertThat(commentCount(blog)).isEqualTo(1);
        assertThat(notifications(owner)).isEmpty();
        assertThat(notifications(parentAuthor)).isEmpty();
        JsonNode mine = seen(blog, id, author);
        assertThat(mine.path("status").asText()).isEqualTo("PROCESSING");
        assertThat(mine.path("held").asText()).isEqualTo(word);
        assertThat(mine.path("content").asText()).isEqualTo("Cẩn thận " + word + " " + token);
        assertThat(seen(blog, id, owner)).isNull();
        assertThat(seen(blog, id, null)).isNull();
        assertThat(get("/api/blogs/" + blog, owner).ok().body()).doesNotContain(word);
        long third = member();
        assertThat(post("/api/comments/" + id + "/like", third, null).status()).isEqualTo(404);
        assertThat(sendComment(third, blog, id, "Trả lời").status()).as("as under a comment that is gone").isEqualTo(400);

        JsonNode detail = heldDetail("COMMENT", id);
        assertThat(detail.path("kind").asText()).isEqualTo("COMMENT");
        assertThat(detail.path("title").asText()).isEqualTo("Bài có sẵn " + token);
        assertThat(detail.path("context").asText()).isEqualTo("Bình luận có sẵn");
        approve(moderator, "COMMENT", id).ok();
        assertThat(status("comments", id)).isEqualTo("PUBLISHED");
        assertThat(commentCount(blog)).isEqualTo(2);
        JsonNode shown = seen(blog, id, owner);
        assertThat(shown.path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(shown.path("held").isNull()).isTrue();
        assertThat(notifications(owner)).hasSize(1).first().asString().contains("đã bình luận bài");
        assertThat(notifications(parentAuthor)).hasSize(1).first().asString().contains("đã trả lời bình luận của bạn");
        assertThat(notifications(author)).containsExactly("Bình luận của bạn ở “Bài có sẵn " + token
                + "” đã được duyệt và đã được đăng.");

        // Held and approved a second time: nobody hears of the same comment twice
        edit(author, id, "Vẫn là " + word + ", viết lại").ok();
        awaitHold("COMMENT", id, "WAIT_MOD");
        assertThat(commentCount(blog)).isEqualTo(1);
        approve(moderator, "COMMENT", id).ok();
        assertThat(commentCount(blog)).isEqualTo(2);
        assertThat(notifications(owner)).hasSize(1);
        assertThat(notifications(parentAuthor)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_logs WHERE target_type = 'COMMENT' AND target_id = ?",
                Integer.class, id)).isEqualTo(2);
    }

    @Test
    void aHeldCommentEditedIntoAHarmlessOneIsPublishedAtOnceAndAnnouncedOnce() {
        long id = heldComment(author, null);
        // Held twice before it is ever shown: still not announced
        edit(author, id, "Bản hai " + word).ok();
        awaitHold("COMMENT", id, "WAIT_MOD");
        assertThat(notifications(owner)).isEmpty();
        Answer clean = edit(author, id, "Viết lại cho gọn").ok();
        assertThat(find(clean.data().path("comments"), id).path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(holdState("COMMENT", id)).isEqualTo("CLOSED");
        assertThat(commentCount(blog)).isEqualTo(1);
        assertThat(notifications(owner)).hasSize(1);
        edit(author, id, "Sửa thêm lần nữa").ok();
        assertThat(notifications(owner)).hasSize(1);
        assertThat(notifications(author)).isEmpty();
    }

    @Test
    void aRefusedCommentStaysWithItsWriterWhoCanEditOrDeleteIt() {
        long id = heldComment(author, null);
        refuse(moderator, "COMMENT", id, "").ok();
        assertThat(status("comments", id)).isEqualTo("REJECTED");
        assertThat(notifications(author)).containsExactly("Bình luận của bạn ở “Bài có sẵn " + token
                + "” chưa được đăng. Lý do: quảng cáo hoặc mời gọi (có từ “" + word + "”). Bạn có thể sửa rồi gửi lại.");
        assertThat(seen(blog, id, author).path("status").asText()).isEqualTo("REJECTED");
        assertThat(seen(blog, id, author).path("held").isNull()).isTrue();
        assertThat(seen(blog, id, owner)).isNull();
        assertThat(notifications(owner)).isEmpty();
        assertThat(edit(owner, id, "Sửa của người khác").status()).isEqualTo(404);
        assertThat(delete("/api/comments/" + id, owner).status()).isEqualTo(404);

        edit(author, id, "Viết lại").ok();
        assertThat(status("comments", id)).isEqualTo("PUBLISHED");
        assertThat(notifications(owner)).hasSize(1);

        long second = heldComment(author, null);
        refuse(moderator, "COMMENT", second, "").ok();
        delete("/api/comments/" + second, author).ok();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments WHERE id = ?", Integer.class, second)).isZero();
        assertThat(commentCount(blog)).isEqualTo(1);
    }

    @Test
    void theAiReadsACommentUnderThePostItAnswers() {
        aiSays(Decision.PUBLISH, "Lời cảnh báo.");
        sendComment(author, blog, null, "Cẩn thận " + word).ok();
        long id = lastCommentOf(author);
        await("published by the AI", () -> "PUBLISHED".equals(status("comments", id)));
        assertThat(commentCount(blog)).isEqualTo(1);
        assertThat(notifications(owner)).hasSize(1);
        org.mockito.Mockito.verify(judge).judge(org.mockito.ArgumentMatchers.argThat(q -> "COMMENT".equals(q.kind())
                && q.title() == null && q.context().equals("Bài có sẵn " + token) && q.text().equals("Cẩn thận " + word)));
    }

    // ---------------------------------------------------------------- published before

    @Test
    void aCommentWithRepliesBecomesAPlaceholderWhileItWaits() {
        long id = publishedComment(blog, author, null);
        long reply = publishedComment(blog, member(), id);
        edit(author, id, "Đổi thành " + word + " " + token).ok();
        awaitHold("COMMENT", id, "WAIT_MOD");
        assertThat(commentCount(blog)).isEqualTo(1);

        JsonNode others = seen(blog, id, owner);
        assertThat(others.path("removed").asBoolean()).isTrue();
        assertThat(others.toString()).doesNotContain(word);
        assertThat(others.path("held").isNull()).isTrue();
        assertThat(others.path("status").isNull() || !"PROCESSING".equals(others.path("status").asText())).isTrue();
        assertThat(find(others.path("replies"), reply)).isNotNull();
        JsonNode mine = seen(blog, id, author);
        assertThat(mine.path("removed").asBoolean()).isFalse();
        assertThat(mine.path("content").asText()).contains(word);

        approve(moderator, "COMMENT", id).ok();
        assertThat(seen(blog, id, owner).path("removed").asBoolean()).isFalse();
        assertThat(commentCount(blog)).isEqualTo(2);
        assertThat(notifications(owner)).as("the comment was there before").isEmpty();
    }

    @Test
    void aBestAnswerStopsCountingWhileItWaits() {
        long question = publishedBlog(owner, "QA");
        long answer = publishedComment(question, author, null);
        put("/api/questions/" + question + "/best-answer", owner, Map.of("answerId", answer)).ok();
        int points = points(author);
        assertThat(solved(question)).isTrue();

        edit(author, answer, "Trả lời lại: " + word).ok();
        awaitHold("COMMENT", answer, "WAIT_MOD");
        assertThat(heldDetail("COMMENT", answer).path("kind").asText()).isEqualTo("ANSWER");
        assertThat(solved(question)).isFalse();
        assertThat(seen(question, answer, owner)).isNull();
        approve(moderator, "COMMENT", answer).ok();
        assertThat(solved(question)).isTrue();
        assertThat(seen(question, answer, owner).path("best").asBoolean()).isTrue();
        assertThat(points(author)).as("neither taken nor paid again").isEqualTo(points);
        assertThat(notifications(author)).last().asString().startsWith("Câu trả lời của bạn ở “Bài có sẵn " + token);
    }

    private boolean solved(long question) {
        JsonNode items = get("/api/questions?status=SOLVED&q=" + token, null).ok().data().path("items");
        for (JsonNode item : items) {
            if (item.path("id").asLong() == question) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- limits

    @Test
    void heldAndRefusedCommentsCountTowardTheLimitsAgainstSpam() {
        heldComment(author, null);
        Answer soon = post("/api/blogs/" + blog + "/comments", author, Map.of("content", "Gửi tiếp ngay"));
        assertThat(soon.status()).isEqualTo(429);
        assertThat(soon.message()).startsWith("Bạn bình luận hơi nhanh.");

        // The same long text on a fourth post, three of them never shown
        String same = "Nhắn mình để được tư vấn " + word + " nhanh nhất trong ngày hôm nay nhé";
        for (int i = 0; i < 3; i++) {
            long other = publishedBlog(owner, "POST");
            sendComment(author, other, null, same).ok();
            long id = lastCommentOf(author);
            awaitHold("COMMENT", id, "WAIT_MOD");
            refuse(moderator, "COMMENT", id, "").ok();
        }
        Answer fourth = sendComment(author, publishedBlog(owner, "POST"), null, same);
        assertThat(fourth.status()).isIn(400, 429);
        assertThat(fourth.message()).startsWith("Bạn đã gửi nội dung này ở nhiều bài khác.");
    }

    @Test
    void aNewAccountsHeldCommentsCountTowardItsTwentyADay() {
        jdbc.update("UPDATE users SET created_at = NOW() - INTERVAL 1 DAY WHERE id = ?", author);
        for (int i = 0; i < 20; i++) {
            insert("INSERT INTO comments (blog_id, author_id, content, status, created_at) VALUES (?, ?, 'x', ?, NOW() - INTERVAL 20 SECOND)",
                    blog, author, i % 2 == 0 ? "PROCESSING" : "REJECTED");
        }
        Answer next = post("/api/blogs/" + blog + "/comments", author, Map.of("content", "Bình luận thứ 21"));
        // A minute after midnight in Japan the rows above belong to yesterday
        if (java.time.LocalTime.now(JAPAN).isAfter(java.time.LocalTime.of(0, 1))) {
            assertThat(next.status()).isEqualTo(429);
            assertThat(next.message()).startsWith("Bạn đã đạt giới hạn bình luận trong ngày");
        }
    }

    // ---------------------------------------------------------------- the post, the writer, the list change meanwhile

    @Test
    void aCommentOnAPostThatWasHiddenMeanwhileWaitsWithIt() {
        long id = heldComment(author, null);
        long hold = holdId("COMMENT", id);
        String version = heldDetail("COMMENT", id).path("version").asText();
        jdbc.update("UPDATE blogs SET status = 'HIDDEN' WHERE id = ?", blog);
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        assertThat(approve(moderator, hold, version).status()).isEqualTo(409);
        later(5);
        comments.retryPending();
        assertThat(status("comments", id)).isEqualTo("PROCESSING");
        assertThat(holdState("COMMENT", id)).isEqualTo("WAIT_MOD");

        jdbc.update("UPDATE blogs SET status = 'PUBLISHED' WHERE id = ?", blog);
        approve(moderator, hold, version).ok();
        assertThat(commentCount(blog)).isEqualTo(1);
    }

    @Test
    void deletingTheCommentOrItsPostClosesTheHold() {
        long first = heldComment(author, null);
        long firstHold = holdId("COMMENT", first);
        delete("/api/comments/" + first, author).ok();
        assertThat(jdbc.queryForObject("SELECT hold_state FROM moderation_scans WHERE id = ?", String.class, firstHold))
                .isEqualTo("CLOSED");

        long second = heldComment(member(), null);
        long secondHold = holdId("COMMENT", second);
        String version = heldDetail("COMMENT", second).path("version").asText();
        delete("/api/blogs/" + blog, owner).ok();
        assertThat(jdbc.queryForObject("SELECT hold_state FROM moderation_scans WHERE id = ?", String.class, secondHold))
                .isEqualTo("CLOSED");
        assertGoneForModerators(moderator, secondHold, version);
    }

    /** The job reads the comments, not the holds: one whose hold was closed by mistake never waits for ever. */
    @Test
    void aWaitingCommentWithoutAHoldIsLookedAtAgain() {
        long suspicious = heldComment(author, null);
        long second = member();
        sendComment(second, blog, null, "Chuyện " + word).ok();
        long harmless = lastCommentOf(second);
        awaitHold("COMMENT", harmless, "WAIT_MOD");
        jdbc.update("UPDATE moderation_scans SET hold_state = 'CLOSED' WHERE id IN (?, ?)", holdId("COMMENT", suspicious),
                holdId("COMMENT", harmless));
        jdbc.update("UPDATE comments SET content = 'Cảm ơn bạn' WHERE id = ?", harmless);
        later(2);
        comments.retryPending();
        awaitStatus("comments", harmless, "PUBLISHED");
        awaitHold("COMMENT", suspicious, "WAIT_MOD");
        assertThat(status("comments", suspicious)).isEqualTo("PROCESSING");
        assertThat(holds("COMMENT", suspicious)).isEqualTo(2);
        approve(moderator, "COMMENT", suspicious).ok();
        assertThat(commentCount(blog)).isEqualTo(2);
        assertThat(notifications(owner)).hasSize(2);
    }

    @Test
    void theJobReleasesRefusesAndAsksAboutComments() {
        String other = addWord(Level.REVIEW);
        long released = heldComment(author, null);
        long second = member();
        sendComment(second, blog, null, "Chuyện " + other).ok();
        long banned = lastCommentOf(second);
        awaitHold("COMMENT", banned, "WAIT_MOD");
        String third = addWord(Level.REVIEW);
        long fourthMember = member();
        sendComment(fourthMember, blog, null, "Chuyện " + third).ok();
        long left = lastCommentOf(fourthMember);
        awaitHold("COMMENT", left, "WAIT_MOD");
        comments.retryPending();
        assertThat(status("comments", released)).as("not older than a minute").isEqualTo("PROCESSING");

        removeWord(word);
        changeLevel(other, Level.BLOCK);
        jdbc.update("UPDATE moderation_scans SET hold_state = 'WAIT_AI' WHERE id = ?", holdId("COMMENT", left));
        aiSays(Decision.REFUSE, "Mời gọi.");
        later(2);
        comments.retryPending();
        awaitStatus("comments", released, "PUBLISHED");
        awaitStatus("comments", banned, "REJECTED");
        awaitStatus("comments", left, "REJECTED");
        assertThat(notifications(second)).containsExactly("Bình luận của bạn ở “Bài có sẵn " + token
                + "” chưa được đăng vì có từ khóa không được phép “" + other + "”. Bạn có thể sửa rồi gửi lại.");
        assertThat(commentCount(blog)).isEqualTo(1);
        assertThat(notifications(owner)).hasSize(1);
    }
}
