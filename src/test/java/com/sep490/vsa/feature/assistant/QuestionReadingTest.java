package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.eval.EvalDataset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How a question is read before it is searched: abbreviations, whether it names its subject, the things it asks about,
 * the place it names. The questions marked TC are those of the retest of 120 cases.
 */
class QuestionReadingTest {

    // ---------------------------------------------------------------- abbreviations

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // TC020; "h" alone means "now" and stays: "giờ" is a word of a subject (working hours)
            "visa e sắp hết hạn r, h lm j?|visa em sắp hết hạn rồi, h làm gì?",
            "làm thêm 28 h đc ko|làm thêm 28 giờ được không",
            "ng nước ngoài đki bảo hiểm ntn|người nước ngoài đăng ký bảo hiểm như thế nào",
            "E bị mất thẻ|Em bị mất thẻ",
            "sđt đsq là j|số điện thoại đại sứ quán là gì",
            // without accents: written without accents too, so the text is still read as typed without
            "visa e sap het han r|visa em sap het han roi",
    })
    void abbreviationsAreWrittenOut(String typed, String read) {
        assertThat(ChatShorthand.expand(typed)).isEqualTo(read);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Gia hạn visa cần chuẩn bị gì?",
            "Loại visa E có được làm thêm không?",
            "lương 200 k một tháng",
            "Gửi e-mail cho trường thế nào?",
            "đk làm thêm",
            "Bằng lái loại A",
            "ゴミ",
    })
    void otherTextsStayAsTyped(String text) {
        assertThat(ChatShorthand.expand(text)).isEqualTo(text);
    }

    // ---------------------------------------------------------------- does the question name its subject?

    @ParameterizedTest
    @ValueSource(strings = {
            // TC030, second line; TC026
            "Cần mang theo những giấy tờ nào?",
            "Cái thẻ của em bị vấn đề rồi, giờ làm sao?",
            "Mất bao lâu?",
            "Nộp hồ sơ ở đâu?",
            "Lệ phí bao nhiêu?",
            "Mất thẻ thì làm gì?",
            "phi bao nhieu",
            "can chuan bi giay to gi",
    })
    void questionsNamingOnlyAnAspect(String question) {
        assertThat(AskedSubject.missing(question)).isTrue();
        assertThat(AskedSubject.named(question)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Mất thẻ cư trú thì làm gì?",
            "Gia hạn cần chuẩn bị gì?",
            "gia han can gi",
            "Đăng ký địa chỉ ở đâu?",
            "Thời tiết tháng này thế nào?",
            "Có sự kiện gì không?",
            "Gửi tiền thế nào?",
            "Phân loại rác thế nào?",
            "Đi khám bệnh cần mang gì?",
            "Tiền cọc nhà là gì?",
            "Hộ chiếu hết hạn thì sao?",
            "Vậy ở Tokyo thì sao?",
            "Gia đình em sang thì cần giấy tờ gì?",
            // a single word is a topic; a text without any word of content is told apart elsewhere
            "thẻ",
            "ở đâu?",
    })
    void otherQuestionsAreNotAskedBack(String question) {
        assertThat(AskedSubject.missing(question)).isFalse();
    }

    @Test
    void aCardThatIsNotNamed() {
        assertThat(AskedSubject.card("Cái thẻ của em bị vấn đề rồi, giờ làm sao?")).isTrue();
        assertThat(AskedSubject.card("Cần mang theo những giấy tờ nào?")).isFalse();
        assertThat(AskedSubject.card("Có thể nộp ở đâu?")).isFalse();
    }

    // ---------------------------------------------------------------- places

    @Test
    void aQuestionNamingOnlyAPlaceMovesThePreviousOneThere() {
        assertThat(AskedSubject.onlyPlace("Vậy ở Tokyo thì sao?")).isTrue();
        assertThat(AskedSubject.onlyPlace("con o osaka thi sao")).isTrue();
        assertThat(AskedSubject.onlyPlace("Vậy rác ở Tokyo thì sao?")).isFalse();
        assertThat(AskedSubject.onlyPlace("Cần mang gì?")).isFalse();

        // TC031
        assertThat(FollowUpSearch.joined("Em muốn biết cách phân loại rác tại Osaka.", "Vậy ở Tokyo thì sao?"))
                .isEqualTo("Em muốn biết cách phân loại rác tại Tokyo.");
        // The previous question names no place, or two: both questions together
        assertThat(FollowUpSearch.joined("Cách phân loại rác?", "Ở Tokyo thì sao?"))
                .isEqualTo("Cách phân loại rác?\nỞ Tokyo thì sao?");
        assertThat(FollowUpSearch.joined("Rác ở Osaka và Kobe?", "Ở Tokyo thì sao?")).contains("\n");
    }

    // ---------------------------------------------------------------- the evaluation's questions

    /** Every question the guides answer keeps being searched: none is taken for one the assistant answers itself. */
    @Test
    void noQuestionOfTheEvaluationIsAnsweredByARuleMeantForAnother() throws IOException {
        EvalDataset dataset;
        try (InputStream in = getClass().getResourceAsStream("/assistant/eval/questions.json")) {
            dataset = EvalDataset.read(in);
        }
        for (EvalDataset.Question q : dataset.questions()) {
            String read = ChatShorthand.expand(SmallTalk.withoutCourtesy(q.question()));
            assertThat(AssistantLimits.detect(read)).as(q.id()).isNull();
            assertThat(ContactQuestions.mayAsk(read)).as(q.id()).isFalse();
            if (q.previous() == null) {
                assertThat(AskedSubject.missing(read)).as(q.id()).isFalse();
            }
        }
    }

    // ---------------------------------------------------------------- several things at once

    @Test
    void theThingsAQuestionAsksAbout() {
        // TC025
        assertThat(QuestionParts.of("Em bị mất thẻ cư trú và cần đi khám, em phải chuẩn bị gì cho từng việc?"))
                .containsExactly("Em bị mất thẻ cư trú", "cần đi khám");
        assertThat(QuestionParts.of("Gia hạn visa cần gì? Mở tài khoản ngân hàng cần gì?"))
                .containsExactly("Gia hạn visa cần gì", "Mở tài khoản ngân hàng cần gì");
        assertThat(QuestionParts.of("Gia hạn visa cần chuẩn bị gì?")).isEmpty();
        assertThat(QuestionParts.of("Mất thẻ cư trú, cần giấy tờ gì?")).isEmpty();
        assertThat(QuestionParts.of("Tiền điện 5.000 yên có đắt không?")).isEmpty();
        assertThat(QuestionParts.of("Visa gia đình, bảo hiểm y tế, thuế cư trú, tiền nhà trọ")).hasSize(3);
        assertThat(QuestionParts.of(null)).isEmpty();
    }

    /** TC009: compared, two things are one question (a yes or a no), never two answers. */
    @ParameterizedTest
    @ValueSource(strings = {"Chai nhựa PET và lon nhôm ở Nhật bỏ cùng một loại rác được không?",
            "Thẻ cư trú và hộ chiếu khác nhau thế nào?", "敷金 với 礼金 khác nhau thế nào?",
            "Chai PET và lon nhôm bỏ chung được không?"})
    void twoThingsComparedAreOneQuestion(String question) {
        assertThat(QuestionParts.compared(question)).isTrue();
    }

    @Test
    void thingsThatHappenTogetherAreStillSeveral() {
        String both = "Mất hộ chiếu và mất thẻ cư trú cùng lúc thì phải làm những gì?";
        assertThat(QuestionParts.of(both)).hasSize(2);
        assertThat(QuestionParts.compared(both)).isFalse();
        assertThat(QuestionParts.compared("Gia hạn visa cần gì? Mở tài khoản ngân hàng cần gì?")).isFalse();
    }
}
