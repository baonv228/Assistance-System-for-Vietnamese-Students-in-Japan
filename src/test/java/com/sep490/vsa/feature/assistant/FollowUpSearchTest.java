package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.FollowUpSearch.Choice;
import com.sep490.vsa.feature.assistant.FollowUpSearch.Found;
import com.sep490.vsa.feature.assistant.FollowUpSearch.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Which questions lean on the one before them, and which search {@link FollowUpSearch} uses for them. */
class FollowUpSearchTest {

    static final String PREVIOUS = "Mất thẻ cư trú thì làm gì?";

    @ParameterizedTest
    @ValueSource(strings = {
            "Còn nếu mất ở ga thì sao?",
            "Vậy phí cấp lại là bao nhiêu tiền?",
            "Thế còn người làm thêm thì có được không?",
            "Nếu quá hạn mười bốn ngày thì bị phạt gì?",
            "Cái đó nộp ở văn phòng nào vậy bạn?",
            "Thủ tục đó mất khoảng bao nhiêu ngày?",
            "Giấy ấy có cần dịch sang tiếng Nhật không?",
            "Nó có mất phí không?",
            "Trường hợp mất ở ga thì báo ai trước?",
            "Thế có mất phí không?",
            "Còn ở ga?",
            "con neu mat o ga thi lam the nao",
            "vay phi cap lai la bao nhieu tien",
    })
    void questionsReferringBackByTheirWords(String question) {
        assertThat(FollowUpSearch.kind(question)).as(question).isEqualTo(Kind.WORDED);
        assertThat(FollowUpSearch.looksLikeFollowUp(question)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tem mua ở đâu?", "Đầy đủ ra", "đau"})
    void shortQuestions(String question) {
        assertThat(FollowUpSearch.kind(question)).as(question).isEqualTo(Kind.SHORT);
        assertThat(FollowUpSearch.looksLikeFollowUp(question)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mất bao lâu?", "Cần mang gì?", "phi bao nhieu", "Cần mang theo những giấy tờ nào?",
            "Hồ sơ gồm những loại giấy tờ nào và nộp trước hạn bao nhiêu ngày?", "Ở Tokyo thì sao?"})
    void questionsNamingNoSubjectOfTheirOwn(String question) {
        assertThat(FollowUpSearch.kind(question)).as(question).isEqualTo(Kind.OPEN);
        assertThat(FollowUpSearch.looksLikeFollowUp(question)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Gia hạn visa cần chuẩn bị gì?",
            "Cách phân loại rác ở Nhật thế nào?",
            "Du học sinh được làm thêm bao nhiêu giờ?",
            "Mới sang Nhật cần đăng ký địa chỉ ở đâu?",
            "Mất thẻ cư trú thì phải làm những gì?",
            // "vậy" at the end is a question particle, not a word pointing back
            "Thủ tục gia hạn thời gian lưu trú cần những giấy tờ gì vậy bạn ơi",
            "gia han visa can chuan bi gi",
    })
    void questionsOfTheirOwn(String question) {
        assertThat(FollowUpSearch.kind(question)).as(question).isEqualTo(Kind.NONE);
        assertThat(FollowUpSearch.looksLikeFollowUp(question)).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Còn gia hạn visa thì sao?|gia hạn visa thì sao?",
            "Thế còn động đất?|động đất?",
            "Còn nếu mất ở ga thì sao?|mất ở ga thì sao?",
            "Vậy thì, sau đó nộp ở đâu?|nộp ở đâu?",
            "Thế, có mất phí không?|có mất phí không?",
            "CÒN ở ga?|ở ga?",
            "Cái đó nộp ở đâu?|nộp ở đâu?",
            "Ở đó có mở cửa Chủ nhật không?|có mở cửa Chủ nhật không?",
            "Thế?|Thế?",
            "Còn|Còn",
            "Cònga thì sao?|Cònga thì sao?",
            "Gia hạn visa cần gì?|Gia hạn visa cần gì?",
            "con o ga thi sao|con o ga thi sao",
            "the suica dung the nao|the suica dung the nao",
    })
    void theAloneSearchLeavesOutAnOpeningFollowUpWord(String question, String searched) {
        assertThat(FollowUpSearch.withoutOpener(question)).isEqualTo(searched);
    }

    /** A search whose results are set per text; records the texts searched. */
    static final class FakeSearch {
        final Map<String, Found> results = new HashMap<>();
        final List<String> asked = new ArrayList<>();

        FakeSearch on(String text, boolean sure, String... documents) {
            results.put(text, new Found(sure, List.of(documents)));
            return this;
        }

        /** Sure or not, but no passage holds a word of the subject of the question asked. */
        FakeSearch elsewhere(String text, boolean sure, String... documents) {
            results.put(text, new Found(sure, List.of(documents), false));
            return this;
        }

        Choice<Found> run(String question, String previous) {
            return FollowUpSearch.search(question, previous, text -> {
                asked.add(text);
                return results.getOrDefault(text, new Found(false, List.of()));
            }, found -> found);
        }
    }

    @Test
    void aShortQuestionIsNotJoinedWhenTheJoinedPassagesAreOnlyAboutThePreviousOne() {
        // "đau" after a question on visa: joined, sure on the visa guide, but none of its passages holds "đau"
        String visa = "Gia hạn visa cần gì?";
        FakeSearch search = new FakeSearch()
                .on("đau", false, "G24")
                .elsewhere(visa + "\nđau", true, "G34", "G34", "G44");
        Choice<Found> choice = search.run("đau", visa);
        assertThat(choice.joined()).isFalse();
        assertThat(choice.query()).isEqualTo("đau");
        // The same joined search holding the asked word is kept
        search.on(visa + "\nđau", true, "G34", "G34", "G44");
        assertThat(search.run("đau", visa).joined()).isTrue();
    }

    @Test
    void withoutAPreviousQuestionTheQuestionIsSearchedAloneOnce() {
        FakeSearch search = new FakeSearch().on("gia hạn visa thì sao?", true, "G34");
        Choice<Found> choice = search.run("Còn gia hạn visa thì sao?", "  ");
        assertThat(choice.query()).isEqualTo("gia hạn visa thì sao?");
        assertThat(choice.joined()).isFalse();
        assertThat(search.asked).containsExactly("gia hạn visa thì sao?");
        assertThat(new FakeSearch().run("Mất bao lâu?", null).query()).isEqualTo("Mất bao lâu?");
    }

    @Test
    void aQuestionReferringBackIsSearchedWithThePreviousOneFirst() {
        // F01: alone, "phí" is sure in passages of several documents; joined, the residence card FAQ
        FakeSearch search = new FakeSearch()
                .on(PREVIOUS + "\nThế có mất phí không?", true, "F8", "F8", "G22")
                .on("có mất phí không?", true, "G36", "G37", "G23", "G23", "F10");
        Choice<Found> choice = search.run("Thế có mất phí không?", PREVIOUS);
        assertThat(choice.query()).isEqualTo(PREVIOUS + "\nThế có mất phí không?");
        assertThat(choice.joined()).isTrue();
        assertThat(choice.result().documents()).containsExactly("F8", "F8", "G22");
        // It names no subject of its own: what it finds alone does not matter
        assertThat(search.asked).containsExactly(PREVIOUS + "\nThế có mất phí không?");
    }

    @Test
    void aQuestionNamingOnlyAnAspectIsAboutThePreviousOne() {
        // Retest TC030: alone, sure on the papers to prepare before leaving for Japan
        String papers = "Cần mang theo những giấy tờ nào?";
        String lost = "Em bị mất thẻ cư trú.";
        FakeSearch search = new FakeSearch().on(papers, true, "F2", "F2", "F2").on(lost + "\n" + papers, true, "F8");
        Choice<Found> choice = search.run(papers, lost);
        assertThat(choice.joined()).isTrue();
        assertThat(choice.result().documents()).containsExactly("F8");
        // Also when it opens with "vậy", and never as a subject of its own
        FakeSearch opened = new FakeSearch().on("cần mang theo những giấy tờ nào?", true, "F2", "F2", "F2")
                .on(lost + "\nVậy cần mang theo những giấy tờ nào?", true, "F8");
        assertThat(opened.run("Vậy cần mang theo những giấy tờ nào?", lost).joined()).isTrue();
        // Nothing sure together: still never searched alone
        FakeSearch neither = new FakeSearch();
        assertThat(neither.run(papers, lost).joined()).isTrue();
        assertThat(neither.asked).containsExactly(lost + "\n" + papers);
    }

    @Test
    void aQuestionNamingAnotherPlaceSearchesThePreviousOneThere() {
        // Retest TC031
        String moved = "Em muốn biết cách phân loại rác tại Tokyo.";
        FakeSearch search = new FakeSearch().on(moved, true, "G25", "F5")
                .on("ở Tokyo thì sao?", true, "G30", "G30", "G30");
        Choice<Found> choice = search.run("Vậy ở Tokyo thì sao?", "Em muốn biết cách phân loại rác tại Osaka.");
        assertThat(choice.joined()).isTrue();
        assertThat(choice.query()).isEqualTo(moved);
    }

    @Test
    void aQuestionKeepingToASubjectOfItsOwnIsSearchedAlone() {
        String rac = "Cách phân loại rác ở Nhật?";
        // Joined, the garbage guide is sure; alone, three passages of the visa guide and none of the garbage one
        FakeSearch search = new FakeSearch()
                .on(rac + "\nCòn gia hạn visa thì sao?", true, "F5", "G25", "G25", "G25", "G25")
                .on("gia hạn visa thì sao?", false, "G34", "G34", "G44", "G34", "G44");
        Choice<Found> choice = search.run("Còn gia hạn visa thì sao?", rac);
        assertThat(choice.query()).isEqualTo("gia hạn visa thì sao?");
        assertThat(choice.joined()).isFalse();

        // Two passages of one document are not a subject of its own
        search.on("gia hạn visa thì sao?", true, "G34", "G44", "G34", "G26", "F2");
        assertThat(search.run("Còn gia hạn visa thì sao?", rac).joined()).isTrue();

        // Nor three when one of its passages is of the joined search's best document
        search.on("gia hạn visa thì sao?", true, "G34", "G34", "G34", "F5");
        assertThat(search.run("Còn gia hạn visa thì sao?", rac).joined()).isTrue();
    }

    @Test
    void aJoinedSearchThatIsNotSureGivesTheQuestionAlone() {
        FakeSearch search = new FakeSearch().on("mua tem ở đâu?", false, "G36");
        Choice<Found> choice = search.run("Thế mua tem ở đâu?", PREVIOUS);
        assertThat(choice.query()).isEqualTo("mua tem ở đâu?");
        assertThat(choice.joined()).isFalse();
        assertThat(search.asked).containsExactly(PREVIOUS + "\nThế mua tem ở đâu?", "mua tem ở đâu?");
    }

    @Test
    void aShortQuestionIsJoinedOnlyWhenAloneItFindsNothingSure() {
        FakeSearch sure = new FakeSearch().on("Tem mua ở đâu?", true, "G22");
        assertThat(sure.run("Tem mua ở đâu?", PREVIOUS).joined()).isFalse();
        assertThat(sure.asked).containsExactly("Tem mua ở đâu?");

        FakeSearch joined = new FakeSearch().on(PREVIOUS + "\nTem mua ở đâu?", true, "F8");
        Choice<Found> choice = joined.run("Tem mua ở đâu?", PREVIOUS);
        assertThat(choice.joined()).isTrue();
        assertThat(joined.asked).containsExactly("Tem mua ở đâu?", PREVIOUS + "\nTem mua ở đâu?");

        FakeSearch neither = new FakeSearch();
        assertThat(neither.run("Tem mua ở đâu?", PREVIOUS).query()).isEqualTo("Tem mua ở đâu?");
        assertThat(neither.asked).hasSize(2);
    }

    @Test
    void aQuestionOfItsOwnIsNeverJoined() {
        // F09: "Gia hạn visa cần chuẩn bị gì?" right after the garbage question, also when alone it is not sure
        FakeSearch search = new FakeSearch();
        Choice<Found> choice = search.run("Gia hạn visa cần chuẩn bị gì?", "Cách phân loại rác ở Nhật?");
        assertThat(choice.query()).isEqualTo("Gia hạn visa cần chuẩn bị gì?");
        assertThat(search.asked).containsExactly("Gia hạn visa cần chuẩn bị gì?");
    }
}
