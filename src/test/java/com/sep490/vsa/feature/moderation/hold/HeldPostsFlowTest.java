package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Opinion;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A post or question holding a suspicious word: who sees it, who decides, and what the author hears. */
class HeldPostsFlowTest extends HeldMarkerSupport {

    @Autowired
    private BlogPublishService posts;

    private String title() {
        return "Hỏi về " + word + " " + token;
    }

    private long held(long by) {
        writtenLongAgo(by);
        Answer sent = sendBlog(by, "POST", title(), "Mọi người cẩn thận nhé " + token);
        assertThat(sent.ok().text("status")).isEqualTo("PROCESSING");
        return sent.id();
    }

    // ---------------------------------------------------------------- waiting

    @Test
    void aPostWithASuspiciousWordWaitsAndOnlyItsAuthorSeesIt() {
        long other = member();
        Answer sent = sendBlog(author, "POST", title(), "Mọi người cẩn thận nhé " + token).ok();
        long id = sent.id();
        assertThat(sent.text("status")).isEqualTo("PROCESSING");
        assertThat(sent.text("held")).isEqualTo(word);
        assertThat(sent.message()).isEqualTo("Đã gửi. Bài có từ “" + word + "” nên cần được duyệt trước khi mọi người "
                + "thấy. Bạn sẽ nhận thông báo khi có kết quả.");
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(points(author)).isZero();
        assertThat(notifications(author)).isEmpty();

        // The author reads it, with the word it waits for; the edit form has it too
        Answer own = get("/api/blogs/" + id, author).ok();
        assertThat(own.text("status")).isEqualTo("PROCESSING");
        assertThat(own.text("held")).isEqualTo(word);
        assertThat(get("/api/blogs/" + id + "/edit", author).ok().text("held")).isEqualTo(word);
        assertThat(get("/api/blogs?q=" + token, author).ok().data().path("totalItems").asInt()).isEqualTo(1);

        assertHiddenFrom(id, other, author);
        assertHiddenFrom(id, null, author);
        // A Moderator reads it on the "Chờ duyệt" page, not on the member site
        assertThat(get("/api/blogs/" + id, moderator).status()).isEqualTo(404);
    }

    /** Every list a post of somebody else could appear in. */
    private void assertHiddenFrom(long id, Long viewer, long writer) {
        assertThat(get("/api/blogs/" + id, viewer).status()).isEqualTo(404);
        assertThat(get("/api/blogs?q=" + token, viewer).ok().data().path("totalItems").asInt()).isZero();
        assertThat(get("/api/search?q=" + token, viewer).ok().data().path("posts").path("total").asInt()).isZero();
        assertThat(get("/api/blogs/overview", viewer).ok().body()).doesNotContain(token);
        assertThat(get("/api/users/" + writer, viewer).ok().data().path("postCount").asInt()).isZero();
        assertThat(get("/api/users/" + writer + "/posts", viewer).ok().data().path("items")).isEmpty();
        if (viewer != null) {
            assertThat(get("/api/me/for-you?q=" + token, viewer).ok().data().path("items")).isEmpty();
            assertThat(get("/api/me/home", viewer).ok().body()).doesNotContain(token);
            assertThat(get("/api/me/saved", viewer).ok().body()).doesNotContain(token);
        }
    }

    @Test
    void anEditThatAddsTheWordTakesThePublishedPostAwayFromEverybodyUntilItIsApproved() {
        long other = member();
        long place = place();
        long id = publishedBlog(author, "POST");
        long scam = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = 'Cảnh báo lừa đảo'",
                Long.class);
        jdbc.update("INSERT INTO content_links (blog_id, topic_id) VALUES (?, ?)", id, scam);
        jdbc.update("INSERT INTO content_links (blog_id, place_id) VALUES (?, ?)", id, place);
        post("/api/blogs/" + id + "/save", other, null).ok();
        post("/api/blogs/" + id + "/like", other, null).ok();
        sendComment(other, id, null, "Cảm ơn bạn đã chia sẻ").ok();
        jdbc.update("UPDATE blogs SET like_count = 900, created_at = ? WHERE id = ?", Timestamp.from(Instant.now()), id);
        assertThat(get("/api/blogs/overview", null).ok().body()).as("it is a featured post").contains(token);
        assertThat(get("/api/blogs/scam-warnings?placeId=" + place, null).ok().data()).isNotEmpty();
        assertThat(get("/api/me/saved", other).ok().body()).contains(token);
        int likes = jdbc.queryForObject("SELECT like_count FROM blogs WHERE id = ?", Integer.class, id);

        Map<String, Object> body = blogBody("Cảnh báo " + word + " " + token, "Đừng tin họ");
        body.put("topicIds", List.of(scam));
        body.put("placeIds", List.of(place));
        body.put("keepMediaIds", List.of());
        Answer saved = put("/api/blogs/" + id, author, body).ok();
        assertThat(saved.text("status")).isEqualTo("PROCESSING");
        assertThat(saved.message()).isEqualTo("Đã lưu thay đổi. Bài có từ “" + word + "” nên cần được duyệt trước khi "
                + "mọi người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
        awaitHold("BLOG", id, "WAIT_MOD");
        assertHiddenFrom(id, other, author);
        assertHiddenFrom(id, null, author);
        assertThat(get("/api/blogs/scam-warnings?placeId=" + place, null).ok().data()).isEmpty();
        assertThat(post("/api/blogs/" + id + "/like", other, null).status()).isEqualTo(404);
        assertThat(sendComment(other, id, null, "Còn ở đây không").status()).isEqualTo(404);

        approve(moderator, "BLOG", id).ok();
        assertThat(get("/api/blogs/" + id, other).ok().text("status")).isEqualTo("PUBLISHED");
        assertThat(get("/api/blogs/scam-warnings?placeId=" + place, null).ok().data()).isNotEmpty();
        assertThat(jdbc.queryForObject("SELECT like_count FROM blogs WHERE id = ?", Integer.class, id)).isEqualTo(likes);
        assertThat(commentCount(id)).isEqualTo(1);
    }

    @Test
    void aWordThatIsRefusedOutrightIsNeverHeld() {
        String blocked = addWord(Level.BLOCK);
        Answer sent = sendBlog(author, "POST", "Rủ nhau " + word + " " + token, "Vào " + blocked + " nhé");
        assertThat(sent.status()).isEqualTo(400);
        assertThat(sent.message()).isEqualTo("Chưa đăng được: nội dung chứa từ khóa không được phép “" + blocked
                + "”. Hãy sửa rồi gửi lại.");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM blogs WHERE author_id = ?", Integer.class, author)).isZero();
    }

    @Test
    void aQuestionWaitsTheSameWay() {
        long other = member();
        Answer sent = sendBlog(author, "QA", title(), "").ok();
        long id = sent.id();
        assertThat(sent.text("held")).isEqualTo(word);
        assertThat(sent.message()).isEqualTo("Đã gửi. Câu hỏi có từ “" + word + "” nên cần được duyệt trước khi mọi "
                + "người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(get("/api/questions/" + id, author).ok().text("held")).isEqualTo(word);
        assertThat(get("/api/questions/" + id, other).status()).isEqualTo(404);
        assertThat(get("/api/questions?q=" + token, other).ok().data().path("totalItems").asInt()).isZero();
        assertThat(heldDetail("BLOG", id).path("kind").asText()).isEqualTo("QA");

        approve(moderator, "BLOG", id).ok();
        assertThat(get("/api/questions/" + id, other).ok().text("status")).isEqualTo("PUBLISHED");
        assertThat(get("/api/questions/" + id, author).ok().text("held")).isNull();
        assertThat(notifications(author)).hasSize(1).first().asString()
                .startsWith("Câu hỏi “" + title() + "” đã được duyệt và đã được đăng.");
    }

    // ---------------------------------------------------------------- the Moderators' page

    @Test
    void aModeratorReadsTheQueueAndApproves() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");

        JsonNode page = get("/api/moderator/held", moderator).ok().data();
        assertThat(page.path("ready").asBoolean()).isTrue();
        assertThat(page.path("size").asInt()).isEqualTo(10);
        assertThat(page.path("total").asInt()).isEqualTo(1);
        assertThat(page.path("waitingCount").asInt()).isEqualTo(1);
        JsonNode item = page.path("items").get(0);
        assertThat(names(item)).containsExactlyInAnyOrder("id", "kind", "title", "excerpt", "keyword", "why",
                "authorName", "heldAt", "files", "edited", "ai", "result", "decidedBy", "decidedAt", "reason");
        assertThat(item.path("id").asLong()).isEqualTo(holdId("BLOG", id));
        assertThat(item.path("kind").asText()).isEqualTo("POST");
        assertThat(item.path("title").asText()).isEqualTo(title());
        assertThat(item.path("excerpt").asText()).isEqualTo("Mọi người cẩn thận nhé " + token);
        assertThat(item.path("keyword").asText()).isEqualTo(word);
        assertThat(item.path("why").asText()).isEqualTo("WORD");
        assertThat(item.path("ai").isNull()).isTrue();
        assertThat(item.path("result").isNull()).isTrue();
        assertThat(get("/api/moderator/held?kind=QA", moderator).ok().data().path("total").asInt()).isZero();
        assertThat(get("/api/moderator/held?kind=QA", moderator).ok().data().path("waitingCount").asInt()).isEqualTo(1);

        JsonNode detail = heldDetail("BLOG", id);
        assertThat(names(detail)).containsAll(names(item)).contains("text", "context", "media", "author",
                "refuseReasons", "version");
        assertThat(detail.path("text").asText()).isEqualTo("Mọi người cẩn thận nhé " + token);
        assertThat(names(detail.path("author"))).containsExactlyInAnyOrder("id", "name", "joinedAt", "refusedBefore");
        assertThat(detail.path("author").path("refusedBefore").asInt()).isZero();
        assertThat(detail.path("refuseReasons")).hasSize(4);

        Answer approved = approve(moderator, "BLOG", id).ok();
        assertThat(approved.message()).isEqualTo("Đã duyệt. Nội dung đã được đăng.");
        assertThat(status("blogs", id)).isEqualTo("PUBLISHED");
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).containsExactly("Bài viết “" + title()
                + "” đã được duyệt và đã được đăng. +10 điểm.");
        assertThat(get("/api/blogs/" + id, member()).ok().text("held")).isNull();
        assertThat(jdbc.queryForMap("SELECT action, target_type, actor_id FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                id)).containsEntry("action", "HELD_APPROVED").containsEntry("actor_id", moderator);

        // The queue is empty, the decision is under "Đã xử lý"
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        JsonNode done = get("/api/moderator/held?tab=DONE", moderator).ok().data().path("items").get(0);
        assertThat(done.path("result").asText()).isEqualTo("APPROVED");
        assertThat(done.path("decidedBy").asText()).isEqualTo("Kiểm duyệt viên " + token);
        assertThat(done.path("decidedAt").isNull()).isFalse();

        // A second click, or another Moderator with the page still open
        Answer again = approve(moderator, "BLOG", id);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.message()).isEqualTo("Nội dung này vừa được sửa hoặc đã được xử lý.");
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).hasSize(1);
    }

    private static Set<String> names(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void aModeratorRefusesWithAReasonAndTheAuthorCanSendItAgain() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        long hold = holdId("BLOG", id);
        String version = heldDetail("BLOG", id).path("version").asText();

        Answer none = post("/api/moderator/held/" + hold + "/refuse", moderator, Map.of("version", version));
        assertThat(none.status()).isEqualTo(400);
        assertThat(none.message()).isEqualTo("Hãy chọn lý do từ chối.");
        assertThat(post("/api/moderator/held/" + hold + "/refuse", moderator,
                Map.of("version", version, "reason", "Lý do tự nghĩ")).message()).isEqualTo("Hãy chọn lý do từ chối.");
        assertThat(refuse(moderator, hold, version, "x".repeat(201)).status()).isEqualTo(400);
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");

        Answer refused = refuse(moderator, hold, version, "xem mục 3.").ok();
        assertThat(refused.message()).isEqualTo("Đã từ chối. Tác giả đã được báo lý do.");
        assertThat(status("blogs", id)).isEqualTo("REJECTED");
        assertThat(points(author)).isZero();
        assertThat(notifications(author)).containsExactly("Bài viết “" + title() + "” chưa được đăng. Lý do: quảng cáo hoặc mời gọi"
                + " (có từ “" + word + "”). Ghi chú: xem mục 3. Bạn có thể sửa rồi gửi lại.");
        assertThat(jdbc.queryForObject("SELECT action FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                String.class, id)).isEqualTo("HELD_REFUSED");
        assertThat(jdbc.queryForObject("SELECT description FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                String.class, id)).endsWith(" (từ khóa “" + word + "”): Quảng cáo hoặc mời gọi: xem mục 3.");
        JsonNode done = get("/api/moderator/held?tab=DONE", moderator).ok().data().path("items").get(0);
        assertThat(done.path("result").asText()).isEqualTo("REFUSED");
        assertThat(done.path("reason").asText()).isEqualTo("Quảng cáo hoặc mời gọi: xem mục 3.");

        // Without the word it is published at once, and paid once
        Answer clean = editBlog(author, id, "Hỏi về chuyện khác " + token, "Nội dung mới").ok();
        assertThat(clean.text("status")).isEqualTo("PUBLISHED");
        assertThat(clean.text("held")).isNull();
        assertThat(points(author)).isEqualTo(10);
        // What the author wrote since is not shown under the old decision
        assertThat(get("/api/moderator/held?tab=DONE", moderator).ok().data().path("items").get(0).path("excerpt").asText())
                .isEmpty();
        long second = held(author);
        awaitHold("BLOG", second, "WAIT_MOD");
        assertThat(heldDetail("BLOG", second).path("author").path("refusedBefore").asInt()).isEqualTo(1);
    }

    @Test
    void onlyModeratorsReachTheQueueAndAnUnknownHoldIs404() {
        assertThat(get("/api/moderator/held", author).status()).isEqualTo(403);
        assertThat(get("/api/moderator/held", null).status()).isEqualTo(401);
        assertThat(get("/api/moderator/held", user("ADMIN", "Admin " + token)).status()).isEqualTo(403);
        assertGoneForModerators(moderator, 999_999_999L, "x");
        // The rows of the photo scans live in the same table and are nobody's hold
        long scan = insert("""
                INSERT INTO moderation_scans (target_type, target_id, engine, result, detail)
                VALUES ('MEDIA', 1, 'OPENAI', 'PASS', '{}')""");
        assertGoneForModerators(moderator, scan, "x");
    }

    @Test
    void aDecisionAboutAnOlderVersionIsRefused() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        long read = holdId("BLOG", id);
        String version = heldDetail("BLOG", id).path("version").asText();
        editBlog(author, id, title() + " bản hai", "Khác hẳn " + token).ok();
        awaitHold("BLOG", id, "WAIT_MOD");

        // The hold that was read is closed; the new one with the old version: changed too
        assertClosedForModerators(moderator, read, version);
        assertThat(approve(moderator, holdId("BLOG", id), version).status()).isEqualTo(409);
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");
        approve(moderator, "BLOG", id).ok();
        assertThat(status("blogs", id)).isEqualTo("PUBLISHED");
    }

    @Test
    void aVersionApprovedOnceIsNotHeldAgain() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        approve(moderator, "BLOG", id).ok();

        // The same words with another topic
        Answer same = editBlog(author, id, title(), "Mọi người cẩn thận nhé " + token).ok();
        assertThat(same.text("status")).isEqualTo("PUBLISHED");
        assertThat(same.text("held")).isNull();
        // Other words around it: read again, without paying twice
        assertThat(editBlog(author, id, title(), "Viết thêm " + token).ok().text("held")).isEqualTo(word);
        awaitHold("BLOG", id, "WAIT_MOD");
        approve(moderator, "BLOG", id).ok();
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).hasSize(2).last().asString().doesNotContain("điểm");
    }

    // ---------------------------------------------------------------- the AI

    @Test
    void theAiPublishesWhatItIsSureAbout() {
        aiSays(Decision.PUBLISH, "Bài cảnh báo.");
        long id = held(author);
        await("published by the AI", () -> "PUBLISHED".equals(status("blogs", id)));
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).containsExactly("Bài viết “" + title()
                + "” đã được duyệt và đã được đăng. +10 điểm.");
        assertThat(jdbc.queryForMap("SELECT action, actor_id FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                id)).containsEntry("action", "HELD_APPROVED").containsEntry("actor_id", null);
        JsonNode done = get("/api/moderator/held?tab=DONE", moderator).ok().data().path("items").get(0);
        assertThat(done.path("decidedBy").asText()).isEqualTo("AI");
        assertThat(done.path("ai").path("decision").asText()).isEqualTo("PUBLISH");
        assertThat(done.path("ai").path("note").asText()).isEqualTo("Bài cảnh báo.");

        ArgumentCaptor<com.sep490.vsa.feature.moderation.judge.TextJudge.Question> asked =
                ArgumentCaptor.forClass(com.sep490.vsa.feature.moderation.judge.TextJudge.Question.class);
        verify(judge).judge(asked.capture());
        assertThat(asked.getValue().kind()).isEqualTo("POST");
        assertThat(asked.getValue().title()).isEqualTo(title());
        assertThat(asked.getValue().text()).isEqualTo("Mọi người cẩn thận nhé " + token);
        assertThat(asked.getValue().keyword()).isEqualTo(word);
    }

    @Test
    void theAiRefusesAnAdvertisementWithAFixedReason() {
        aiSays(Decision.REFUSE, "Mời gọi vay tiền.");
        long id = held(author);
        await("refused by the AI", () -> "REJECTED".equals(status("blogs", id)));
        assertThat(notifications(author)).containsExactly("Bài viết “" + title() + "” chưa được đăng. Lý do: nội dung giống"
                + " quảng cáo hoặc mời gọi (có từ “" + word + "”). Bạn có thể sửa rồi gửi lại.");
        assertThat(jdbc.queryForObject("SELECT description FROM activity_logs WHERE target_type = 'BLOG' AND target_id = ?",
                String.class, id)).endsWith(" (từ khóa “" + word + "”): nội dung giống quảng cáo hoặc mời gọi.");
        assertThat(points(author)).isZero();
        assertThat(get("/api/moderator/held?tab=DONE", moderator).ok().data().path("items").get(0).path("reason").asText())
                .isEqualTo("nội dung giống quảng cáo hoặc mời gọi");
    }

    @Test
    void anUnsureOrMissingAnswerIsAModeratorsWithTheHint() {
        aiSays(Decision.MODERATOR, "Chưa rõ ý.");
        long unsure = held(author);
        awaitHold("BLOG", unsure, "WAIT_MOD");
        assertThat(heldDetail("BLOG", unsure).path("ai").path("note").asText()).isEqualTo("Chưa rõ ý.");

        when(judge.judge(any())).thenReturn(Opinion.UNAVAILABLE);
        long missing = held(member());
        awaitHold("BLOG", missing, "WAIT_MOD");
        assertThat(heldDetail("BLOG", missing).path("ai").isNull()).isTrue();

        when(judge.judge(any())).thenThrow(new IllegalStateException("broken"));
        long broken = held(member());
        awaitHold("BLOG", broken, "WAIT_MOD");

        aiDecides(false);
        aiSays(Decision.PUBLISH, "Bài cảnh báo.");
        long hint = held(member());
        awaitHold("BLOG", hint, "WAIT_MOD");
        assertThat(status("blogs", hint)).isEqualTo("PROCESSING");
        assertThat(heldDetail("BLOG", hint).path("ai").path("decision").asText()).isEqualTo("PUBLISH");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).isEqualTo(4);
    }

    @Test
    void theAiReadsEachVersionOnceAndThreeVersionsAtMost() {
        aiDecides(false);
        aiSays(Decision.MODERATOR, "Chưa rõ ý.");
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        for (int run = 0; run < 3; run++) {
            later(5);
            posts.retryPending();
        }
        verify(judge, times(1)).judge(any());
        assertThat(holds("BLOG", id)).as("one hold, not one a run").isEqualTo(1);

        for (int version = 2; version <= 3; version++) {
            editBlog(author, id, title(), "Bản " + version + " " + token).ok();
            awaitHold("BLOG", id, "WAIT_MOD");
        }
        verify(judge, times(3)).judge(any());
        editBlog(author, id, title(), "Bản 4 " + token).ok();
        awaitHold("BLOG", id, "WAIT_MOD");
        // Going back to a version that was read costs nothing either, and keeps the hint
        editBlog(author, id, title(), "Bản 2 " + token).ok();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(heldDetail("BLOG", id).path("ai").path("note").asText()).isEqualTo("Chưa rõ ý.");
        posts.retryPending();
        verify(judge, times(3)).judge(any());
    }

    // ---------------------------------------------------------------- the job every 2 minutes

    @Test
    void theJobNeverPublishesWhatWaitsForAModerator() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        later(60);
        posts.retryPending();
        posts.retryPending();
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");
        assertThat(holdState("BLOG", id)).isEqualTo("WAIT_MOD");
        assertThat(notifications(author)).isEmpty();
        verify(judge, never()).judge(any());
    }

    @Test
    void theJobPicksUpWhatAServerThatStoppedLeftForTheAi() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        jdbc.update("UPDATE moderation_scans SET hold_state = 'WAIT_AI' WHERE id = ?", holdId("BLOG", id));
        aiSays(Decision.PUBLISH, "Bài cảnh báo.");
        later(2);
        posts.retryPending();
        awaitStatus("blogs", id, "PUBLISHED");
        assertThat(points(author)).isEqualTo(10);
    }

    @Test
    void aWordThatLeftTheListReleasesThePostAndOneThatIsNowBannedRefusesIt() {
        long released = held(author);
        String other = addWord(Level.REVIEW);
        long banned = sendBlog(author, "POST", "Chuyện " + other + " " + token, "Nội dung").id();
        awaitHold("BLOG", released, "WAIT_MOD");
        awaitHold("BLOG", banned, "WAIT_MOD");
        long bannedHold = holdId("BLOG", banned);
        String version = heldDetail("BLOG", banned).path("version").asText();

        removeWord(word);
        changeLevel(other, Level.BLOCK);
        // The Moderator's page still lists it; approving is no longer possible
        assertThat(approve(moderator, bannedHold, version).status()).isEqualTo(409);
        later(2);
        posts.retryPending();
        awaitStatus("blogs", released, "PUBLISHED");
        assertThat(holdState("BLOG", released)).isEqualTo("CLOSED");
        awaitStatus("blogs", banned, "REJECTED");
        assertThat(holdState("BLOG", banned)).isEqualTo("CLOSED");
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).hasSize(2);
        assertThat(notifications(author).get(1)).isEqualTo("Bài viết “Chuyện " + other + " " + token
                + "” chưa được đăng vì có từ khóa không được phép “" + other + "”. Bạn có thể sửa bài rồi gửi lại.");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
    }

    // ---------------------------------------------------------------- limits

    @Test
    void oneMemberHasTenContentsWaitingAtMost() {
        long blog = publishedBlog(member(), "POST");
        long first = held(author);
        for (int i = 2; i <= 9; i++) {
            held(author);
        }
        sendComment(author, blog, null, "Bình luận " + word).ok();
        writtenLongAgo(author);
        Answer eleventh = sendBlog(author, "POST", title(), "Bài thứ mười một");
        assertThat(eleventh.status()).isEqualTo(429);
        assertThat(eleventh.message()).isEqualTo("Bạn đang có 10 nội dung chờ duyệt. Hãy đợi kết quả rồi gửi tiếp.");
        assertThat(sendComment(author, blog, null, "Thêm " + word).status()).isEqualTo(429);

        // One of the ten can still be corrected, and anything without the word is sent as usual
        editBlog(author, first, title(), "Sửa lại " + token).ok();
        sendBlog(author, "POST", "Bài bình thường " + token, "Nội dung").ok();
        awaitHold("BLOG", first, "WAIT_MOD");
        approve(moderator, "BLOG", first).ok();
        held(author);
    }

    @Test
    void aHeldPostCountsTowardTheDailyLimitOfANewAccount() {
        jdbc.update("UPDATE users SET created_at = NOW() - INTERVAL 1 DAY WHERE id = ?", author);
        for (int i = 0; i < 3; i++) {
            held(author);
        }
        assertThat(sendBlog(author, "POST", "Bài thứ tư " + token, "Nội dung").status()).isEqualTo(429);
    }

    // ---------------------------------------------------------------- deleted, locked

    /** The report case of what was published before stays open: both queues work, in either order. */
    @Test
    void aReportedPostThatIsEditedIntoASuspiciousOneIsInBothQueues() {
        long dismissed = reportedThenHeld("một");
        long removed = reportedThenHeld("hai");
        long caseOfFirst = caseOf(dismissed);
        long caseOfSecond = caseOf(removed);
        int before = points(author);
        post("/api/moderator/reports/" + caseOfFirst + "/dismiss", moderator, null).ok();
        assertThat(status("blogs", dismissed)).as("a wrong report publishes nothing that waits").isEqualTo("PROCESSING");
        approve(moderator, "BLOG", dismissed).ok();
        assertThat(status("blogs", dismissed)).isEqualTo("PUBLISHED");

        long hold = holdId("BLOG", removed);
        String version = heldDetail("BLOG", removed).path("version").asText();
        long reason = get("/api/moderator/reports/" + caseOfSecond, moderator).ok().data().path("removeReasons").path(0)
                .path("id").asLong();
        post("/api/moderator/reports/" + caseOfSecond + "/remove", moderator, Map.of("reasonId", reason, "note", "")).ok();
        assertThat(points(author)).isEqualTo(Math.max(0, before - 20));
        assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).isZero();
        assertClosedForModerators(moderator, hold, version);
        later(5);
        posts.retryPending();
        assertThat(status("blogs", removed)).isEqualTo("REMOVED");
    }

    private long reportedThenHeld(String name) {
        long id = sendBlog(author, "POST", "Bài " + name + " " + token, "Nội dung thường " + name).id();
        long reason = get("/api/blogs/" + id, author).ok().data().path("reportReasons").path(0).path("id").asLong();
        post("/api/blogs/" + id + "/report", member(), Map.of("reasonId", reason, "note", "")).ok();
        editBlog(author, id, "Bài " + name + " có " + word, "Nội dung đã sửa " + name).ok();
        awaitHold("BLOG", id, "WAIT_MOD");
        return id;
    }

    private long caseOf(long blog) {
        return jdbc.queryForObject("SELECT id FROM report_cases WHERE target_type = 'BLOG' AND target_id = ?", Long.class, blog);
    }

    @Test
    void aPostDeletedByItsAuthorLeavesTheQueue() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        long hold = holdId("BLOG", id);
        String version = heldDetail("BLOG", id).path("version").asText();
        delete("/api/blogs/" + id, author).ok();
        assertThat(jdbc.queryForObject("SELECT hold_state FROM moderation_scans WHERE id = ?", String.class, hold))
                .isEqualTo("CLOSED");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        assertGoneForModerators(moderator, hold, version);
    }

    @Test
    void aLockedAuthorsPostWaitsUntilTheAccountIsUnlockedAgain() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        long hold = holdId("BLOG", id);
        String version = heldDetail("BLOG", id).path("version").asText();
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", author);
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        assertThat(approve(moderator, hold, version).status()).isEqualTo(409);
        later(5);
        posts.retryPending();
        assertThat(holdState("BLOG", id)).isEqualTo("WAIT_MOD");
        assertThat(notifications(author)).isEmpty();

        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", author);
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isEqualTo(1);
        approve(moderator, "BLOG", id).ok();
    }

    /** The setting comes with V46: a database that lost its row leaves every decision to a person. */
    @Test
    void withoutTheSettingAModeratorDecides() {
        aiSays(Decision.PUBLISH, "Hỏi đáp.");
        jdbc.update("DELETE FROM system_settings WHERE setting_key = 'keyword_ai_decide'");
        try {
            long id = held(author);
            awaitHold("BLOG", id, "WAIT_MOD");
            assertThat(heldDetail("BLOG", id).path("ai").path("note").asText()).isEqualTo("Hỏi đáp.");
        } finally {
            jdbc.update("INSERT INTO system_settings (setting_key, setting_value) VALUES ('keyword_ai_decide', '1')");
        }
    }

    /** Written as a Member, before they were made a Moderator. */
    @Test
    void aModeratorDecidesNothingAboutTheirOwnContent() {
        long id = held(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        jdbc.update("UPDATE users SET role = 'MODERATOR' WHERE id = ?", author);
        assertThat(get("/api/moderator/held", author).ok().data().path("items")).hasSize(1);
        for (Answer answer : List.of(approve(author, "BLOG", id), refuse(author, "BLOG", id, ""))) {
            assertThat(answer.status()).isEqualTo(400);
            assertThat(answer.message()).isEqualTo("Bạn không thể duyệt nội dung của chính mình.");
        }
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");
        assertThat(points(author)).isZero();
        approve(moderator, "BLOG", id).ok();
        assertThat(status("blogs", id)).isEqualTo("PUBLISHED");
    }

    /** The AI may answer otherwise the second time: a text of the member it or a Moderator refused is read by a person. */
    @Test
    void aRefusedTextSentAgainIsReadByAPerson() {
        aiSays(Decision.REFUSE, "Mời gọi.");
        long first = held(author);
        awaitStatus("blogs", first, "REJECTED");
        aiSays(Decision.PUBLISH, "Hỏi đáp.");
        long again = held(author);
        awaitHold("BLOG", again, "WAIT_MOD");
        delete("/api/blogs/" + first, author).ok();
        long third = held(author);
        awaitHold("BLOG", third, "WAIT_MOD");
        verify(judge, times(1)).judge(any());
        assertThat(status("blogs", again)).isEqualTo("PROCESSING");
        // A question with the same words is the same type of content
        writtenLongAgo(author);
        long question = sendBlog(author, "QA", title(), "Mọi người cẩn thận nhé " + token).ok().id();
        awaitHold("BLOG", question, "WAIT_MOD");

        // Somebody else's text, and another text of the same member, are asked about as usual
        long others = held(member());
        awaitStatus("blogs", others, "PUBLISHED");
        long changed = sendBlog(author, "POST", title(), "Nội dung khác hẳn").ok().id();
        awaitStatus("blogs", changed, "PUBLISHED");
        verify(judge, times(3)).judge(any());

        // Refused by a Moderator, more than 30 days ago: a new question for the AI
        jdbc.update("UPDATE moderation_scans SET decided_at = decided_at - INTERVAL 31 DAY WHERE hold_state = 'REFUSED'");
        awaitStatus("blogs", held(author), "PUBLISHED");
    }

    /** The header polls faster while something is being read by a machine, not for days until a Moderator comes. */
    @Test
    void theBellDoesNotPollForWhatWaitsForAPerson() {
        long blog = publishedBlog(member(), "POST");
        long id = held(author);
        sendComment(author, blog, null, "Bình luận " + word).ok();
        long comment = lastCommentOf(author);
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(processing()).isZero();
        jdbc.update("UPDATE moderation_scans SET hold_state = 'WAIT_AI' WHERE id IN (?, ?)", holdId("BLOG", id),
                holdId("COMMENT", comment));
        assertThat(processing()).isEqualTo(2);
    }

    private int processing() {
        return get("/api/me/notifications/summary", author).ok().data().path("processing").asInt();
    }
}
