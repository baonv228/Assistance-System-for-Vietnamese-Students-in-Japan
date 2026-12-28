package com.sep490.vsa.feature.moderation.hold;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The real filter with the real list of V46: the words that only name a subject wait, the solicitations are refused. */
class HeldRealWordsFlowTest extends HoldTestSupport {

    @Test
    void awarningThatNamesTheWordWaitsAndAnAdvertisementIsRefused() {
        Answer warning = sendBlog(author, "POST", "Cảnh báo lừa đảo " + token,
                "Có người nhắn mời mình vào nhà cái rồi đòi chuyển tiền, mọi người cẩn thận.").ok();
        assertThat(warning.text("status")).isEqualTo("PROCESSING");
        assertThat(warning.text("held")).isEqualTo("nhà cái");
        awaitHold("BLOG", warning.id(), "WAIT_MOD");
        assertThat(heldDetail("BLOG", warning.id()).path("why").asText()).isEqualTo("WORD");
        approve(moderator, "BLOG", warning.id()).ok();
        assertThat(get("/api/blogs/" + warning.id(), member()).ok().text("status")).isEqualTo("PUBLISHED");

        for (String advertisement : List.of("Nhận soi kèo mỗi tối", "Vào fb88 nhận thưởng", "Có dịch vụ kích dục",
                "Tham gia nhà cái uy tín ở đây")) {
            Answer refused = sendBlog(author, "POST", "Tin mới " + token, advertisement);
            assertThat(refused.status()).as(advertisement).isEqualTo(400);
            assertThat(refused.message()).startsWith("Chưa đăng được: nội dung chứa từ khóa không được phép “");
        }
    }

    @Test
    void aQuestionACommentAndAReviewWaitWithTheirWord() {
        Answer question = sendBlog(author, "QA", "Vay nóng ở Nhật có hợp pháp không? " + token, "").ok();
        assertThat(question.text("held")).isEqualTo("vay nóng");

        long blog = publishedBlog(member(), "POST");
        // Typed without accents: held the same way
        Answer comment = sendComment(author, blog, null, "canh giac voi may cho vay nong nhe moi nguoi").ok();
        assertThat(comment.message()).isEqualTo("Đã gửi. Bình luận có từ “vay nóng” nên cần được duyệt trước khi mọi "
                + "người thấy.");
        assertThat(commentCount(blog)).isZero();

        Map<String, Object> review = new LinkedHashMap<>();
        review.put("placeId", place());
        review.put("rating", 3);
        review.put("content", "Quán ngon nhưng ngay cạnh có chỗ quảng cáo nhà cái, hơi ồn.");
        assertThat(post("/api/reviews", author, review).ok().text("held")).isEqualTo("nhà cái");
        assertThat(get("/api/moderator/held", moderator).ok().data().path("waitingCount").asInt()).isEqualTo(3);
    }

    @Test
    void theWordInAPhotoWaitsToo() {
        photosSay("Đường dây nóng tư vấn cho người từng dính vào nhà cái");
        long id = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Tờ rơi ở phường " + token, "Mình chụp lại tờ rơi hỗ trợ"), photo()).id();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(heldDetail("BLOG", id).path("why").asText()).isEqualTo("MEDIA");
        assertThat(heldDetail("BLOG", id).path("keyword").asText()).isEqualTo("nhà cái");
        photosSay("Nhận soi kèo mỗi tối");
        long second = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Tờ rơi khác " + token, "Mình chụp lại tờ rơi"), photo()).id();
        awaitStatus("blogs", second, "REJECTED");
        assertThat(notifications(author)).last().asString().contains("“soi kèo”");
    }

    @Test
    void bothWordsOfAPhotoAreRemembered() {
        photosSay("nhà cái là gì\nmại dâm là gì");
        long id = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Hai câu hỏi " + token, "Mình chụp lại"), photo()).id();
        awaitHold("BLOG", id, "WAIT_MOD");
        assertThat(jdbc.queryForList("""
                SELECT w.keyword FROM moderation_scans s JOIN media m ON s.target_type = 'MEDIA' AND s.target_id = m.id,
                       JSON_TABLE(s.detail, '$.suspects[*]' COLUMNS (keyword VARCHAR(100) PATH '$.keyword')) w
                WHERE m.blog_id = ?""", String.class, id)).contains("nhà cái", "mại dâm").doesNotHaveDuplicates();
    }

    /** "soi kèo" refuses a text; two sentences that only happen to hold "soi" and "kèo" side by side are read by a person. */
    @Test
    void wordsThatOnlyMeetAcrossTheEndOfASentenceWait() {
        String text = "Đèn này để soi. Kèo dưới lịch treo tường của mình.";
        Answer sent = sendBlog(author, "POST", "Cái đèn " + token, text).ok();
        assertThat(sent.text("held")).isEqualTo("soi kèo");
        awaitHold("BLOG", sent.id(), "WAIT_MOD");
        assertThat(heldDetail("BLOG", sent.id()).path("why").asText()).isEqualTo("ACROSS_SENTENCES");

        photosSay(text);
        long photo = upload(HttpMethod.POST, "/api/blogs", author, "post",
                blogBody("Ảnh cái đèn " + token, "Mọi người xem ảnh"), photo()).id();
        awaitHold("BLOG", photo, "WAIT_MOD");
        assertThat(status("blogs", photo)).isEqualTo("PROCESSING");
        approve(moderator, "BLOG", photo).ok();
        assertThat(status("blogs", photo)).isEqualTo("PUBLISHED");
    }

    @Test
    void theNameOfAPinIsStillRefusedWithAnyWordOfTheList() {
        Map<String, Object> pin = new LinkedHashMap<>();
        pin.put("lat", 34.5);
        pin.put("lng", 135.5);
        pin.put("nameEn", "Vay nóng Osaka");
        pin.put("categoryId", "food");
        pin.put("rating", 5);
        pin.put("content", "Quán ngon, dễ tìm lắm.");
        pin.put("confirmDuplicate", true);
        assertThat(post("/api/map/pins", author, pin).status()).isEqualTo(400);
    }
}
