package com.sep490.vsa.feature.moderation.hold;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.blog.BlogPublishService;
import com.sep490.vsa.feature.event.EventReviewPublishService;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.judge.TextJudge.Decision;
import com.sep490.vsa.feature.review.ReviewPublishService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Reviews of places and events and the first review of a pin, and a suspicious word read in a photo. */
class HeldReviewsFlowTest extends HeldMarkerSupport {

    @Autowired
    private BlogPublishService posts;
    @Autowired
    private ReviewPublishService reviews;
    @Autowired
    private EventReviewPublishService eventReviews;

    private Map<String, Object> review(Long placeId, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (placeId != null) {
            body.put("placeId", placeId);
        }
        body.put("rating", 5);
        body.put("content", content);
        body.put("keepMediaIds", List.of());
        return body;
    }

    // ---------------------------------------------------------------- places

    @Test
    void aPlaceReviewWaitsAndCountsNowhereUntilItIsApproved() {
        long place = place();
        long other = member();
        Answer sent = post("/api/reviews", author, review(place, "Trước quán có " + word + " " + token)).ok();
        long id = sent.id();
        assertThat(sent.text("status")).isEqualTo("PROCESSING");
        assertThat(sent.text("held")).isEqualTo(word);
        assertThat(sent.message()).isEqualTo("Đã gửi. Review có từ “" + word + "” nên cần được duyệt trước khi mọi "
                + "người thấy. Bạn sẽ nhận thông báo khi có kết quả.");
        awaitHold("REVIEW", id, "WAIT_MOD");
        assertThat(points(author)).isZero();

        JsonNode own = get("/api/map/places/" + place + "/reviews", author).ok().data().path("items").get(0);
        assertThat(own.path("held").asText()).isEqualTo(word);
        assertThat(own.path("status").asText()).isEqualTo("PROCESSING");
        assertThat(get("/api/reviews/" + id + "/edit", author).ok().text("held")).isEqualTo(word);
        for (Long viewer : new Long[]{other, null}) {
            assertThat(get("/api/map/places/" + place + "/reviews", viewer).ok().data().path("items")).isEmpty();
            assertThat(get("/api/map/places/" + place, viewer).ok().body()).contains("\"reviewCount\":0");
            assertThat(get("/api/home/reviews", viewer).ok().body()).doesNotContain(token);
            assertThat(get("/api/users/" + author + "/reviews", viewer).ok().data().path("items")).isEmpty();
        }
        assertThat(get("/api/home", null).ok().body()).doesNotContain(token);

        JsonNode detail = heldDetail("REVIEW", id);
        assertThat(detail.path("kind").asText()).isEqualTo("REVIEW");
        String name = jdbc.queryForObject("SELECT name_vi FROM places WHERE id = ?", String.class, place);
        assertThat(detail.path("title").asText()).isEqualTo(name);
        approve(moderator, "REVIEW", id).ok();
        assertThat(get("/api/map/places/" + place + "/reviews", other).ok().data().path("items").get(0).path("held").isNull())
                .isTrue();
        assertThat(get("/api/map/places/" + place, other).ok().body()).contains("\"reviewCount\":1");
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).containsExactly("Review về “" + name + "” đã được duyệt và đã được đăng. +10 điểm.");

        // Edited with the word again: away until it is approved, not paid twice
        Answer edited = put("/api/reviews/" + id, author, review(null, "Vẫn có " + word + " trước quán")).ok();
        assertThat(edited.text("held")).isEqualTo(word);
        awaitHold("REVIEW", id, "WAIT_MOD");
        assertThat(get("/api/map/places/" + place, other).ok().body()).contains("\"reviewCount\":0");
        refuse(moderator, "REVIEW", id, "").ok();
        assertThat(status("reviews", id)).isEqualTo("REJECTED");
        put("/api/reviews/" + id, author, review(null, "Quán ngon, chủ dễ thương")).ok();
        assertThat(status("reviews", id)).isEqualTo("PUBLISHED");
        assertThat(points(author)).isEqualTo(10);

        put("/api/reviews/" + id, author, review(null, "Lại có " + word + " trước quán")).ok();
        awaitHold("REVIEW", id, "WAIT_MOD");
        delete("/api/reviews/" + id, author).ok();
        assertThat(holdState("REVIEW", id)).isEqualTo("CLOSED");
        assertThat(points(author)).isZero();
    }

    @Test
    void theAiAndTheJobTreatReviewsLikePosts() {
        aiSays(Decision.PUBLISH, "Chỉ kể về khu phố.");
        long first = post("/api/reviews", author, review(place(), "Trước quán có " + word)).id();
        await("published by the AI", () -> "PUBLISHED".equals(status("reviews", first)));
        long festival = event();
        long second = post("/api/events/" + festival + "/reviews", author, review(null, "Gần lễ hội có " + word)).id();
        await("published by the AI", () -> "PUBLISHED".equals(status("reviews", second)));
        assertThat(points(author)).isEqualTo(20);

        noAi();
        long third = post("/api/reviews", author, review(place(), "Trước quán có " + word)).id();
        long fourth = post("/api/events/" + event() + "/reviews", author, review(null, "Gần lễ hội có " + word)).id();
        awaitHold("REVIEW", third, "WAIT_MOD");
        awaitHold("REVIEW", fourth, "WAIT_MOD");
        later(5);
        reviews.retryPending();
        eventReviews.retryPending();
        assertThat(status("reviews", third)).isEqualTo("PROCESSING");
        assertThat(status("reviews", fourth)).isEqualTo("PROCESSING");
        removeWord(word);
        reviews.retryPending();
        eventReviews.retryPending();
        awaitStatus("reviews", third, "PUBLISHED");
        awaitStatus("reviews", fourth, "PUBLISHED");
        assertThat(points(author)).isEqualTo(40);
    }

    /** Nobody could see the review, and points and a notification would say the opposite. */
    @Test
    void aReviewOfARemovedPlaceWaitsUntilThePlaceIsBack() {
        long place = place();
        long id = post("/api/reviews", author, review(place, "Trước quán có " + word)).ok().id();
        awaitHold("REVIEW", id, "WAIT_MOD");
        long hold = holdId("REVIEW", id);
        String version = heldDetail("REVIEW", id).path("version").asText();
        for (String gone : List.of("REMOVED", "REJECTED")) {
            jdbc.update("UPDATE places SET status = ? WHERE id = ?", gone, place);
            assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).as(gone).isZero();
            assertThat(approve(moderator, hold, version).status()).as(gone).isEqualTo(409);
            assertThat(refuse(moderator, hold, version, "").status()).as(gone).isEqualTo(409);
        }
        later(5);
        reviews.retryPending();
        assertThat(status("reviews", id)).isEqualTo("PROCESSING");
        assertThat(points(author)).isZero();
        assertThat(notifications(author)).isEmpty();

        jdbc.update("UPDATE places SET status = 'ACTIVE' WHERE id = ?", place);
        assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).isEqualTo(1);
        approve(moderator, hold, version).ok();
        assertThat(status("reviews", id)).isEqualTo("PUBLISHED");
    }

    @Test
    void mergingTwoPlacesClosesTheHoldOfTheReviewItDrops() {
        long kept = place();
        long merged = place();
        long older = post("/api/reviews", author, review(merged, "Trước quán có " + word)).ok().id();
        awaitHold("REVIEW", older, "WAIT_MOD");
        long hold = holdId("REVIEW", older);
        String version = heldDetail("REVIEW", older).path("version").asText();
        jdbc.update("UPDATE reviews SET created_at = created_at - INTERVAL 1 DAY WHERE id = ?", older);
        long newer = post("/api/reviews", author, review(kept, "Quán ngon, dễ tìm")).ok().id();
        long other = member();
        long moved = post("/api/reviews", other, review(merged, "Cạnh quán có " + word)).ok().id();
        awaitHold("REVIEW", moved, "WAIT_MOD");

        post("/api/moderator/merges", moderator, Map.of("keptId", kept, "mergedId", merged, "fields", Map.of(),
                "confirmed", true)).ok();
        assertThat(jdbc.queryForList("SELECT id FROM reviews WHERE author_id = ?", Long.class, author)).containsExactly(newer);
        assertThat(holdState("REVIEW", older)).isEqualTo("CLOSED");
        assertClosedForModerators(moderator, hold, version);
        assertThat(holdState("REVIEW", moved)).as("moved to the kept place, still waiting").isEqualTo("WAIT_MOD");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).isEqualTo(1);
        approve(moderator, "REVIEW", moved).ok();
        assertThat(get("/api/map/places/" + kept + "/reviews", null).ok().data().path("items")).hasSize(2);
    }

    // ---------------------------------------------------------------- events

    @Test
    void anEventReviewWaitsAndItsPhotoIsNotInTheAlbum() {
        long festival = event();
        long other = member();
        Answer sent = upload(HttpMethod.POST, "/api/events/" + festival + "/reviews", author, "review",
                review(null, "Gần lễ hội có " + word + " " + token), photo()).ok();
        long id = sent.id();
        assertThat(sent.text("held")).isEqualTo(word);
        awaitHold("REVIEW", id, "WAIT_MOD");
        await("scan", () -> scanned("review_id", id).stream().allMatch("PASSED"::equals));

        JsonNode mine = get("/api/events/" + festival, author).ok().data();
        assertThat(mine.path("reviews").get(0).path("held").asText()).isEqualTo(word);
        assertThat(get("/api/events/" + festival + "/review-form", author).ok().data().path("review").path("held").asText())
                .isEqualTo(word);
        JsonNode theirs = get("/api/events/" + festival, other).ok().data();
        assertThat(theirs.path("reviews")).isEmpty();
        assertThat(theirs.path("albumCount").asInt()).isZero();
        assertThat(theirs.toString()).doesNotContain(token.substring(0, 6) + "x").contains("\"reviewCount\":0");

        JsonNode detail = heldDetail("REVIEW", id);
        assertThat(detail.path("kind").asText()).isEqualTo("EVENT_REVIEW");
        assertThat(detail.path("title").asText()).isEqualTo("Lễ hội " + token);
        assertThat(detail.path("files").asInt()).isEqualTo(1);
        String url = detail.path("media").get(0).path("url").asText();
        assertThat(detail.path("media").get(0).path("type").asText()).isEqualTo("IMAGE");
        assertThat(get(url, moderator).status()).as("a Moderator may look at the photo").isEqualTo(200);
        assertThat(get(url, other).status()).isEqualTo(404);
        assertThat(get(url, null).status()).isEqualTo(404);

        approve(moderator, "REVIEW", id).ok();
        assertThat(get("/api/events/" + festival, other).ok().data().path("albumCount").asInt()).isEqualTo(1);
        assertThat(get(url, null).status()).isEqualTo(200);
        assertThat(points(author)).isEqualTo(10);
        assertThat(notifications(author)).containsExactly("Review “Lễ hội " + token
                + "” đã được duyệt và đã được đăng. +10 điểm.");
    }

    @Test
    void deletingTheEventClosesTheHoldsOfItsReviews() {
        long festival = event();
        long id = post("/api/events/" + festival + "/reviews", author, review(null, "Gần lễ hội có " + word)).id();
        awaitHold("REVIEW", id, "WAIT_MOD");
        delete("/api/moderator/events/" + festival, moderator).ok();
        assertThat(holdState("REVIEW", id)).isEqualTo("CLOSED");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
    }

    private List<String> scanned(String column, long id) {
        return new ArrayList<>(jdbc.queryForList("SELECT scan_status FROM media WHERE deleted_at IS NULL AND "
                + column + " = ?", String.class, id));
    }

    // ---------------------------------------------------------------- pins

    private Map<String, Object> pin(String name, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lat", 33 + ThreadLocalRandom.current().nextDouble(3));
        body.put("lng", 131 + ThreadLocalRandom.current().nextDouble(8));
        body.put("nameEn", name);
        body.put("categoryId", "food");
        body.put("rating", 5);
        body.put("content", text);
        body.put("confirmDuplicate", true);
        return body;
    }

    @Test
    void aPinWaitsForItsFirstReviewToBeDecided() {
        String name = "Hana " + token;
        // The name of a pin is refused with any word of the list, the review may wait
        assertThat(post("/api/map/pins", author, pin("Hana " + word, "Quán ngon, dễ tìm")).status()).isEqualTo(400);
        Answer sent = post("/api/map/pins", author, pin(name, "Trước quán có " + word)).ok();
        assertThat(sent.text("held")).isEqualTo(word);
        assertThat(sent.text("reviewStatus")).isEqualTo("PROCESSING");
        assertThat(sent.message()).isEqualTo("Đã gửi ghim kèm review. Chờ Moderator duyệt. Review đầu tiên có từ “"
                + word + "” nên cần được duyệt trước khi mọi người thấy.");
        long place = sent.data().path("placeId").asLong();
        long id = sent.data().path("reviewId").asLong();
        awaitHold("REVIEW", id, "WAIT_MOD");

        JsonNode detail = get("/api/moderator/pins/" + place, moderator).ok().data();
        assertThat(detail.path("scanning").asBoolean()).isTrue();
        assertThat(detail.path("review").path("held").asText()).isEqualTo(word);
        Answer early = post("/api/moderator/pins/" + place + "/approve", moderator, Map.of("nameVi", "", "categoryId", ""));
        assertThat(early.status()).isEqualTo(409);
        assertThat(early.message()).isEqualTo("Review đầu tiên của ghim đang chờ duyệt vì có từ “" + word
                + "”. Hãy duyệt hoặc từ chối review đó ở “Chờ duyệt” trước.");
        assertThat(status("places", place)).isEqualTo("PENDING");

        approve(moderator, "REVIEW", id).ok();
        assertThat(notifications(author)).containsExactly("Review đầu tiên về “" + name
                + "” đã được duyệt. Review sẽ hiển thị cho mọi người khi ghim được Moderator duyệt. +10 điểm.");
        assertThat(get("/api/map/places/" + place, member()).status()).isEqualTo(404);
        JsonNode after = get("/api/moderator/pins/" + place, moderator).ok().data();
        assertThat(after.path("scanning").asBoolean()).isFalse();
        assertThat(after.path("review").path("held").isNull()).isTrue();
        post("/api/moderator/pins/" + place + "/approve", moderator, Map.of("nameVi", "", "categoryId", "")).ok();
        assertThat(get("/api/map/places/" + place, member()).ok().body()).contains("\"reviewCount\":1");
    }

    @Test
    void rejectingThePinDeletesTheHeldReviewAndClosesItsHold() {
        Answer sent = post("/api/map/pins", author, pin("Hana " + token, "Trước quán có " + word)).ok();
        long place = sent.data().path("placeId").asLong();
        long id = sent.data().path("reviewId").asLong();
        awaitHold("REVIEW", id, "WAIT_MOD");
        long hold = holdId("REVIEW", id);
        String version = heldDetail("REVIEW", id).path("version").asText();
        long reason = get("/api/moderator/pins/" + place, moderator).ok().data().path("rejectReasons").get(0).path("id").asLong();
        post("/api/moderator/pins/" + place + "/reject", moderator, Map.of("reasonId", reason)).ok();
        assertThat(holdState("REVIEW", id)).isEqualTo("CLOSED");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("total").asInt()).isZero();
        assertThat(points(author)).isZero();
        assertClosedForModerators(moderator, hold, version);
    }

    // ---------------------------------------------------------------- a word in a photo

    @Test
    void aSuspiciousWordInAPhotoIsAlwaysLookedAtByAPerson() {
        aiSays(Decision.PUBLISH, "Không được hỏi.");
        photosSay("Ở đây có " + word);
        Answer sent = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).ok();
        long id = sent.id();
        assertThat(sent.text("held")).as("not known before the scan").isNull();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(scanned("blog_id", id)).containsExactly("PASSED");
        verify(judge, never()).judge(any());
        assertThat(get("/api/blogs/" + id, author).ok().text("held")).isEqualTo(word);
        JsonNode detail = heldDetail("BLOG", id);
        assertThat(detail.path("why").asText()).isEqualTo("MEDIA");
        assertThat(detail.path("media")).hasSize(1);
        later(5);
        posts.retryPending();
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");
        assertThat(holds("BLOG", id)).isEqualTo(1);

        refuse(moderator, "BLOG", id, "").ok();
        assertThat(notifications(author)).containsExactly("Bài viết “Bài có ảnh " + token
                + "” chưa được đăng. Lý do: quảng cáo hoặc mời gọi (ảnh hoặc video có từ “" + word
                + "”). Bạn có thể sửa rồi gửi lại.");
        long media = jdbc.queryForObject("SELECT id FROM media WHERE blog_id = ? AND deleted_at IS NULL", Long.class, id);
        // Sent again with the same photo: a person looks again; without it: published
        assertThat(editBlog(author, id, "Bài có ảnh " + token, "Mọi người xem ảnh nhé", media).ok().text("status"))
                .isEqualTo("PROCESSING");
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(editBlog(author, id, "Bài hết ảnh " + token, "Mọi người đọc nhé").ok().text("status"))
                .isEqualTo("PUBLISHED");
        assertThat(points(author)).isEqualTo(10);
    }

    /** The text of the photo is not kept, so every word of the list in it is. */
    @Test
    void everyWordOfAPhotoCountsWhenTheListChanges() {
        String second = addWord(Level.REVIEW);
        String third = addWord(Level.REVIEW);
        photosSay("Ở đây có " + word + "\nvà có " + second + "\ncuối cùng là " + third);
        long id = photoPost();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(heldDetail("BLOG", id).path("keyword").asText()).isEqualTo(word);

        removeWord(word);
        jobRuns();
        assertThat(status("blogs", id)).as("two other words are still there").isEqualTo("PROCESSING");
        assertThat(holdState("BLOG", id)).isEqualTo("WAIT_MOD");
        assertThat(heldDetail("BLOG", id).path("keyword").asText()).isEqualTo(second);

        changeLevel(third, Level.BLOCK);
        jobRuns();
        awaitStatus("blogs", id, "REJECTED");
        assertThat(notifications(author)).containsExactly("Bài viết “Bài có ảnh " + token
                + "” chưa được đăng vì ảnh hoặc video có từ khóa không được phép “" + third
                + "”. Bạn có thể sửa bài rồi gửi lại.");
    }

    @Test
    void aPhotoIsReleasedOnceItsLastWordLeavesTheList() {
        String second = addWord(Level.REVIEW);
        photosSay("Ở đây có " + word + "\nvà có " + second);
        long id = photoPost();
        awaitHold("BLOG", id, "WAIT_MOD");
        removeWord(second);
        jobRuns();
        assertThat(status("blogs", id)).isEqualTo("PROCESSING");
        removeWord(word);
        jobRuns();
        awaitStatus("blogs", id, "PUBLISHED");
    }

    /** Written by the build before: one word under its own names. */
    @Test
    void aScanThatKeptOnlyOneWordIsStillRead() {
        photosSay("Ở đây có " + word);
        long id = photoPost();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(jdbc.update("""
                UPDATE moderation_scans s JOIN media m ON s.target_type = 'MEDIA' AND s.target_id = m.id
                SET s.detail = JSON_SET(JSON_REMOVE(s.detail, '$.suspects'),
                                        '$.suspectKeywordId', JSON_EXTRACT(s.detail, '$.suspects[0].id'),
                                        '$.suspectKeyword', JSON_EXTRACT(s.detail, '$.suspects[0].keyword'),
                                        '$.suspectWhy', JSON_EXTRACT(s.detail, '$.suspects[0].why'))
                WHERE m.blog_id = ? AND JSON_CONTAINS_PATH(s.detail, 'one', '$.suspects')""", id)).isEqualTo(1);
        jobRuns();
        assertThat(holdState("BLOG", id)).isEqualTo("WAIT_MOD");
        changeLevel(word, Level.BLOCK);
        jobRuns();
        awaitStatus("blogs", id, "REJECTED");
    }

    private long photoPost() {
        return upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).ok().id();
    }

    private void jobRuns() {
        later(5);
        posts.retryPending();
    }

    @Test
    void anApprovedPhotoIsNotHeldAgainAndABannedWordInItRefusesThePost() {
        photosSay("Ở đây có " + word);
        long id = upload(HttpMethod.POST, "/api/reviews", author, "review", review(place(), "Quán ngon, xem ảnh nhé"),
                photo()).id();
        awaitHold("REVIEW", id, "WAIT_MOD");
        approve(moderator, "REVIEW", id).ok();
        assertThat(status("reviews", id)).isEqualTo("PUBLISHED");

        String banned = addWord(Level.BLOCK);
        photosSay("Vào " + banned);
        long second = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).id();
        await("refused by the scan", () -> "REJECTED".equals(status("blogs", second)));
        assertThat(holds("BLOG", second)).isZero();
        assertThat(notifications(author)).last().asString().contains("ảnh hoặc video có từ khóa không được phép “"
                + banned + "”");
    }

    @Test
    void aWordThatBecameBannedRefusesAPhotoThatWaits() {
        photosSay("Ở đây có " + word);
        long id = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Bài có ảnh " + token, "Mọi người xem ảnh"), photo()).id();
        awaitHold("BLOG", id, "WAIT_MOD");
        changeLevel(word, Level.BLOCK);
        later(5);
        posts.retryPending();
        awaitStatus("blogs", id, "REJECTED");
        assertThat(notifications(author)).containsExactly("Bài viết “Bài có ảnh " + token
                + "” chưa được đăng vì ảnh hoặc video có từ khóa không được phép “" + word
                + "”. Bạn có thể sửa bài rồi gửi lại.");
    }
}
