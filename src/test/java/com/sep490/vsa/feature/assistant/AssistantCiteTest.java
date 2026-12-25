package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.AssistantDtos.StoredCitation;
import com.sep490.vsa.feature.assistant.AssistantService.Cited;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** How the model's [n] markers are checked, renumbered and turned into sources (AssistantService.cite). */
class AssistantCiteTest {

    private static RetrievedChunk passage(long chunkId, long documentId, String title, String heading) {
        return new RetrievedChunk(chunkId, documentId, "GUIDE", documentId, title, heading, "Nội dung " + chunkId,
                "/guides/" + documentId, "https://www.moj.go.jp/isa/", 0.03, 1, 1);
    }

    private static final List<RetrievedChunk> PASSAGES = List.of(
            passage(11, 1, "Thẻ cư trú", "Khi bị mất"),
            passage(12, 2, "Đăng ký địa chỉ", "Ở đâu"),
            passage(13, 3, "Làm thêm", "Số giờ"));

    @Test
    void markersAreRenumberedByFirstAppearance() {
        Cited cited = AssistantService.cite("Đi báo cảnh sát [3]. Rồi lên tòa thị chính [1].", PASSAGES);
        assertThat(cited.text()).isEqualTo("Đi báo cảnh sát [1]. Rồi lên tòa thị chính [2].");
        assertThat(cited.citations()).extracting(StoredCitation::n, StoredCitation::chunkId, StoredCitation::title)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, 13L, "Làm thêm"),
                        org.assertj.core.groups.Tuple.tuple(2, 11L, "Thẻ cư trú"));
        assertThat(cited.citations().get(0).link()).isEqualTo("/guides/3");
        assertThat(cited.citations().get(0).sourceUrl()).isEqualTo("https://www.moj.go.jp/isa/");
        assertThat(cited.citations().get(0).documentId()).isEqualTo(3L);
    }

    @Test
    void unknownMarkersGoWithTheSpaceBeforeThem() {
        Cited cited = AssistantService.cite("Câu một [7]. Câu hai [2]. Câu ba [0].", PASSAGES);
        assertThat(cited.text()).isEqualTo("Câu một. Câu hai [1]. Câu ba.");
        assertThat(cited.citations()).hasSize(1);
    }

    @Test
    void listsOfMarkersAndFullWidthBracketsAreSplit() {
        Cited cited = AssistantService.cite("Cần mang hộ chiếu [2, 3]. Và thẻ ［1］.", PASSAGES);
        assertThat(cited.text()).isEqualTo("Cần mang hộ chiếu [1][2]. Và thẻ [3].");
        assertThat(cited.citations()).extracting(StoredCitation::chunkId).containsExactly(12L, 13L, 11L);
    }

    @Test
    void aListWrittenOnOneLineGetsItsLinesBack() {
        Cited cited = AssistantService.cite("Bạn cần làm: - Kiểm tra ngày hết hạn [1]. - Hỏi trường về giấy tờ [2]."
                + " Giờ làm: 8:30 - 17:15.", PASSAGES);
        assertThat(cited.text()).isEqualTo("Bạn cần làm:\n- Kiểm tra ngày hết hạn [1].\n- Hỏi trường về giấy tờ [2]."
                + " Giờ làm: 8:30 - 17:15.");
    }

    @Test
    void passagesOfOneDocumentAndHeadingShareANumber() {
        List<RetrievedChunk> passages = List.of(passage(21, 5, "Rác", "Phân loại"), passage(22, 5, "Rác", "Phân loại"),
                passage(23, 6, "Rác lớn", "Đăng ký"));
        Cited cited = AssistantService.cite("Rác cháy được [1][2]. Rác lớn phải đăng ký [3]. Xem thêm [2].", passages);
        assertThat(cited.text()).isEqualTo("Rác cháy được [1]. Rác lớn phải đăng ký [2]. Xem thêm [1].");
        assertThat(cited.citations()).extracting(StoredCitation::chunkId).containsExactly(21L, 23L);
    }

    @Test
    void noValidMarkerMeansNoAnswer() {
        assertThat(AssistantService.cite("Câu trả lời không có nguồn.", PASSAGES).citations()).isEmpty();
        assertThat(AssistantService.cite("Nguồn sai [9].", PASSAGES).citations()).isEmpty();
        assertThat(AssistantService.cite("", PASSAGES).citations()).isEmpty();
        assertThat(AssistantService.cite(null, PASSAGES).citations()).isEmpty();
        assertThat(AssistantService.cite("Có nguồn [1].", List.of()).citations()).isEmpty();
    }

    @Test
    void markdownBecomesPlainText() {
        Cited cited = AssistantService.cite("## Các bước\r\n**Bước 1:** đến quầy [1]\n* Mang hộ chiếu [2]\n• Nộp phí [2]"
                + "\n\n\n\nXong [1]", PASSAGES);
        assertThat(cited.text()).isEqualTo("Các bước\nBước 1: đến quầy [1]\n- Mang hộ chiếu [2]\n- Nộp phí [2]\n\nXong [1]");
    }

    @Test
    void longAnswersAreCut() {
        String sentence = "Đây là một câu khá dài để thử cắt câu trả lời [1]. ";
        Cited cited = AssistantService.cite(sentence.repeat(100), PASSAGES);
        assertThat(cited.text().codePointCount(0, cited.text().length())).isLessThanOrEqualTo(AssistantService.ANSWER_MAX);
        assertThat(cited.text()).endsWith("…");
        assertThat(cited.citations()).hasSize(1);
    }
}
