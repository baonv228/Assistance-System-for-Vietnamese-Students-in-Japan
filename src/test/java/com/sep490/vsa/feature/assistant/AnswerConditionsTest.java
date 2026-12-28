package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The permit that goes with the 28 hours a week (retest TC006) is never left out when a passage states it. */
class AnswerConditionsTest {

    private static final RetrievedChunk HOURS = passage(1, "Tính tổng giờ làm",
            "Ví dụ làm 15 giờ ở cửa hàng A và 13 giờ ở cửa hàng B là 28 giờ trong tuần, đã chạm giới hạn.");
    private static final RetrievedChunk PERMIT = passage(2, "Tổng quan",
            "Du học sinh muốn làm thêm cần giấy phép hoạt động ngoài tư cách lưu trú khi thuộc diện yêu cầu. Giới hạn là"
                    + " 28 giờ mỗi tuần.");

    private static RetrievedChunk passage(long id, String heading, String content) {
        return new RetrievedChunk(id, 39, "GUIDE", 39L, "Điều kiện làm thêm của du học sinh", heading, content,
                "/guides/39", null, 1, null, null);
    }

    @Test
    void theLimitWithoutThePermitGetsItFromThePassageThatStatesIt() {
        String answer = "Bạn được làm tối đa 28 giờ mỗi tuần, tính tổng mọi nơi [1].";
        assertThat(AnswerConditions.complete(answer, List.of(HOURS, PERMIT))).startsWith(answer)
                .endsWith("(資格外活動許可) mới được làm thêm [2].");
    }

    @Test
    void nothingIsAddedWhenItIsThereAlreadyOrNoPassageStatesIt() {
        String with = "Cần giấy phép hoạt động ngoài tư cách lưu trú, tối đa 28 giờ/tuần [2].";
        assertThat(AnswerConditions.complete(with, List.of(HOURS, PERMIT))).isEqualTo(with);
        String without = "Tối đa 28 tiếng một tuần [1].";
        assertThat(AnswerConditions.complete(without, List.of(HOURS))).isEqualTo(without);
        String other = "Nộp đơn trong 14 ngày [1].";
        assertThat(AnswerConditions.complete(other, List.of(HOURS, PERMIT))).isEqualTo(other);
        assertThat(AnswerConditions.complete("Khoảng 128 giờ [1].", List.of(PERMIT))).isEqualTo("Khoảng 128 giờ [1].");
    }
}
