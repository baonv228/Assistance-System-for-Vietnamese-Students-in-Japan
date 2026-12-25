package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.AssistantLimits.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Questions about what the assistant does itself (retest TC028) and what it can promise (TC062). */
class AssistantLimitsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Bạn có thể tự nộp hồ sơ gia hạn visa thay em không?",
            "Senpai nộp hồ sơ giúp em được không?",
            "Trợ lý đặt lịch hẹn giùm mình nhé",
            "Bạn đăng ký địa chỉ hộ em được không?",
            "bạn điền đơn giúp em với",
            "ban co the nop ho so thay em khong",
    })
    void askedToActForTheMember(String question) {
        assertThat(AssistantLimits.detect(question)).as(question).isEqualTo(Kind.ACT_FOR_MEMBER);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Bạn đảm bảo 100% hồ sơ gia hạn của em được chấp nhận chứ?",
            "Có chắc chắn visa của em được duyệt không?",
            "Bạn cam kết hồ sơ không bị từ chối chứ?",
            "ban dam bao ho so gia han cua em duoc chap nhan chu",
    })
    void askedForAPromise(String question) {
        assertThat(AssistantLimits.detect(question)).as(question).isEqualTo(Kind.GUARANTEE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Bạn cùng phòng nộp hồ sơ thay em được không?",
            "Bạn em có thể nộp hồ sơ gia hạn thay em không?",
            "Nhờ người khác nộp hồ sơ gia hạn visa thay được không?",
            "Trường có nộp hồ sơ giúp em không?",
            "Bạn giúp em hiểu thủ tục gia hạn visa với",
            "Bạn có thể cho em biết gia hạn visa cần gì không?",
            "Làm sao để đảm bảo hồ sơ gia hạn được chấp nhận?",
            "Công ty bảo lãnh visa có cần đảm bảo thu nhập không?",
            "Gia hạn visa cần chuẩn bị gì?",
            "Bảo đảm chỗ ở khi mới sang thế nào?",
    })
    void otherQuestionsAreSearched(String question) {
        assertThat(AssistantLimits.detect(question)).as(question).isNull();
    }

    @Test
    void theAnswersSayWhoDecidesAndPromiseNothing() {
        String act = AssistantLimits.text(Kind.ACT_FOR_MEMBER, true, null);
        assertThat(act).startsWith("Mình không nộp hồ sơ").contains("Đọc giấy tờ").doesNotContain("[1]");
        assertThat(AssistantLimits.text(Kind.ACT_FOR_MEMBER, false, null)).doesNotContain("Đọc giấy tờ");
        String promise = AssistantLimits.text(Kind.GUARANTEE, true, null);
        assertThat(promise).startsWith("Mình không thể bảo đảm").contains("Cục Quản lý Xuất nhập cảnh")
                .contains("tham khảo");
    }
}
