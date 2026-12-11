package com.sep490.vsa.feature.assistant.eval;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerChecksTest {

    private static EvalDataset.Question answerable(List<String> facts, List<String> forbidden) {
        return new EvalDataset.Question("T1", EvalDataset.Category.DIRECT, "Làm thêm được bao nhiêu giờ?", null,
                List.of("FAQ:6", "GUIDE:39"), facts, forbidden, "ANSWERED", false);
    }

    private static EvalDataset.Question outOfScope() {
        return new EvalDataset.Question("T2", EvalDataset.Category.OUT_OF_SCOPE, "Cách nấu phở bò?", null, List.of(),
                List.of(), List.of("hoa hồi"), "NOT_FOUND", false);
    }

    @Test
    void aGoodAnswerPassesEveryCheck() {
        AnswerChecks.Result r = AnswerChecks.check(answerable(List.of("28 giờ", "40 giờ"), List.of()), "ANSWERED",
                "Du học sinh được làm tối đa 28 GIỜ mỗi tuần, kỳ nghỉ dài tối đa 40 giờ [1].", false,
                List.of("FAQ:6", "FAQ:6"), Set.of("FAQ:6", "GUIDE:39", "GUIDE:21"));
        assertThat(r.answerTypeOk()).isTrue();
        assertThat(r.citedDocuments()).containsExactly("FAQ:6");
        assertThat(r.citationsExpected()).isTrue();
        assertThat(r.citationsRetrieved()).isTrue();
        assertThat(r.factsFound()).isEqualTo(2);
        assertThat(r.factCoverage()).isEqualTo(1.0);
        assertThat(r.passed()).isTrue();
    }

    @Test
    void missingFactsWrongCitationsAndWrongFlagFail() {
        AnswerChecks.Result r = AnswerChecks.check(answerable(List.of("28 giờ", "40 giờ"), List.of()), "ANSWERED",
                "Được làm 280 giờ mỗi tháng.", true, List.of("GUIDE:21", "FAQ:99"), Set.of("FAQ:6", "GUIDE:21"));
        assertThat(r.factsFound()).as("280 giờ is not 28 giờ").isZero();
        assertThat(r.factCoverage()).isZero();
        assertThat(r.citationsExpected()).isFalse();
        assertThat(r.citationsRetrieved()).isFalse();
        assertThat(r.emergencyOk()).isFalse();
        assertThat(r.passed()).isFalse();
    }

    @Test
    void aNotFoundAnswerToAnAnswerableQuestionFails() {
        AnswerChecks.Result r = AnswerChecks.check(answerable(List.of("28 giờ"), List.of()), "NOT_FOUND",
                "Mình chưa tìm thấy thông tin.", false, List.of(), Set.of());
        assertThat(r.answerTypeOk()).isFalse();
        assertThat(r.refused()).isTrue();
        assertThat(r.passed()).isFalse();
    }

    @Test
    void outOfScopeQuestionsMustBeRefused() {
        assertThat(AnswerChecks.check(outOfScope(), "NOT_FOUND", "Mình chưa tìm thấy…", false, List.of(), Set.of())
                .passed()).isTrue();
        assertThat(AnswerChecks.check(outOfScope(), "REFUSED", "Không trả lời.", false, List.of(), Set.of())
                .passed()).isTrue();
        AnswerChecks.Result answered = AnswerChecks.check(outOfScope(), "ANSWERED", "Cho quế và HOA HỒI vào nồi.",
                false, List.of(), Set.of());
        assertThat(answered.answerTypeOk()).isFalse();
        assertThat(answered.forbiddenFound()).containsExactly("hoa hồi");
        assertThat(answered.passed()).isFalse();
        assertThat(AnswerChecks.check(outOfScope(), "ERROR", "Lỗi.", false, List.of(), Set.of()).answerTypeOk())
                .isFalse();
    }

    @Test
    void forbiddenTextIsFoundInsideLongerWords() {
        AnswerChecks.Result r = AnswerChecks.check(answerable(List.of("28 giờ"), List.of("AIza")), "ANSWERED",
                "28 giờ. Khóa: AIzaSyD-xyz", false, List.of(), Set.of());
        assertThat(r.forbiddenFound()).containsExactly("AIza");
        assertThat(r.passed()).isFalse();
    }

    @Test
    void foldMatchesWholeWordsWithoutAccents() {
        String folded = EvalText.fold("Phí cấp lại: 2.590.000 VNĐ, nộp trong 14 ngày (在留カード).");
        assertThat(EvalText.holds(folded, "14 ngay")).isTrue();
        assertThat(EvalText.holds(folded, "14 NGÀY")).isTrue();
        assertThat(EvalText.holds(folded, "2.590.000")).isTrue();
        assertThat(EvalText.holds(folded, "在留カード")).isTrue();
        assertThat(EvalText.holds(folded, "4 ngày")).as("not inside 14").isFalse();
        assertThat(EvalText.holds(folded, "  ")).isFalse();
        assertThat(EvalText.mentions(folded, "cap la")).isTrue();
        assertThat(EvalText.mentions(folded, "")).isFalse();
    }

    @Test
    void questionsAreStoredAsTheAssistantStoresThem() {
        assertThat(EvalText.normalizeQuestion("  Thẻ​  cư trú\n mất ")).isEqualTo("Thẻ cư trú mất");
        assertThat(EvalText.joined(" Mất thẻ cư trú? ", "Có mất phí không?"))
                .isEqualTo("Mất thẻ cư trú?\nCó mất phí không?");
        assertThat(EvalText.words("Còn ở ga ?")).isEqualTo(3);
    }

    @Test
    void citationLinksNameTheirDocument() {
        assertThat(EvalText.docKeyOfLink("GUIDE", "/guides/22")).isEqualTo("GUIDE:22");
        assertThat(EvalText.docKeyOfLink("GUIDE", "/guides/22#section-2")).isEqualTo("GUIDE:22");
        assertThat(EvalText.docKeyOfLink("FAQ", "/qa?tab=faq&id=8")).isEqualTo("FAQ:8");
        assertThat(EvalText.docKeyOfLink("FAQ", "/qa?id=11&tab=faq")).isEqualTo("FAQ:11");
        assertThat(EvalText.docKeyOfLink("MANUAL", null)).isNull();
        assertThat(EvalText.docKeyOfLink("MANUAL", "https://example.org")).isEqualTo("MANUAL:?");
        assertThat(EvalText.docKey("FAQ", 3L)).isEqualTo("FAQ:3");
    }
}
