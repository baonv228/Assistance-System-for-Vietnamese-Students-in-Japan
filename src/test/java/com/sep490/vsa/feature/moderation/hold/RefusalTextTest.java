package com.sep490.vsa.feature.moderation.hold;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The words of a refusal; no database. */
class RefusalTextTest {

    private static Hold hold(boolean inMedia) {
        return new Hold(1, HoldGate.BLOG, 2, Hold.WAIT_MOD, "v", 3, "casino", inMedia ? Hold.MEDIA : "WORD", List.of(),
                4L, false, null, null, null, null, Instant.EPOCH);
    }

    private static String notice(boolean inMedia, String reason, String note) {
        return "Bài viết “T” chưa được đăng" + RefusalText.why(hold(inMedia), reason, note)
                + " Bạn có thể sửa rồi gửi lại.";
    }

    @Test
    void theReasonComesFirstAndTheWordStandsInBrackets() {
        assertThat(notice(false, "Quảng cáo hoặc mời gọi", "")).isEqualTo("Bài viết “T” chưa được đăng. Lý do: quảng cáo"
                + " hoặc mời gọi (có từ “casino”). Bạn có thể sửa rồi gửi lại.");
        assertThat(notice(true, HoldAiStep.AI_REASON, "")).isEqualTo("Bài viết “T” chưa được đăng. Lý do: nội dung giống"
                + " quảng cáo hoặc mời gọi (ảnh hoặc video có từ “casino”). Bạn có thể sửa rồi gửi lại.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "xem mục 3 | xem mục 3.",
            "Xem mục 3. | Xem mục 3.",
            "Đừng đăng lại! | Đừng đăng lại!",
            "Bạn viết cho ai? | Bạn viết cho ai?",
            "Còn nhiều chỗ khác… | Còn nhiều chỗ khác…",
            "Còn nhiều chỗ khác... | Còn nhiều chỗ khác...",
            "Bỏ câu “Gọi ngay!” | Bỏ câu “Gọi ngay!”",
            "Bỏ câu “Gọi ngay” | Bỏ câu “Gọi ngay”.",
            "Xem mục 3 (Quy tắc) | Xem mục 3 (Quy tắc).",
            "禁止です。 | 禁止です。"})
    void aNoteEndsWithOneStop(String note, String shown) {
        assertThat(RefusalText.sentence(note)).isEqualTo(shown);
        assertThat(notice(false, "Có dấu hiệu lừa đảo", note)).isEqualTo("Bài viết “T” chưa được đăng. Lý do: có dấu hiệu"
                + " lừa đảo (có từ “casino”). Ghi chú: " + shown + " Bạn có thể sửa rồi gửi lại.");
    }
}
