package com.sep490.vsa.feature.assistant.knowledge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QueryAliasesTest {

    @Test
    void wordsTheKnowledgeBaseDoesNotHoldAreReplacedByItsOwn() {
        assertThat(QueryAliases.rewrite("Baito ở đâu?", word -> false)).isEqualTo("làm thêm ở đâu?");
        assertThat(QueryAliases.rewrite("tìm part-time gần ga", word -> false)).isEqualTo("tìm làm thêm gần ga");
        assertThat(QueryAliases.rewrite("PART TIME", word -> false)).isEqualTo("làm thêm");
        assertThat(QueryAliases.rewrite("アルバイトを探す", word -> false)).isEqualTo("làm thêmを探す");
        assertThat(QueryAliases.rewrite("mất zairyu card", word -> false)).isEqualTo("mất thẻ cư trú");
        assertThat(QueryAliases.rewrite("tax return", word -> false)).isEqualTo("thuế return");
    }

    @Test
    void onlyWholeWordsAndOnlyWhileTheKnowledgeBaseDoesNotHoldThem() {
        // "tax" of "taxi" is not a word of its own
        assertThat(QueryAliases.rewrite("đi taxi", word -> false)).isEqualTo("đi taxi");
        assertThat(QueryAliases.rewrite("baito ở đâu", "baito"::equals)).isEqualTo("baito ở đâu");
        assertThat(QueryAliases.rewrite("gia hạn visa", word -> false)).isEqualTo("gia hạn visa");
        assertThat(QueryAliases.rewrite(null, word -> false)).isNull();
    }

    @Test
    void anExpiringVisaOrResidenceCardIsReadAsItsRenewal() {
        assertThat(QueryAliases.rewrite("visa em sắp hết hạn rồi, giờ làm gì?", word -> true))
                .isEqualTo("gia hạn thời gian lưu trú rồi, giờ làm gì?");
        assertThat(QueryAliases.rewrite("the cu tru sap het han thi sao", word -> true))
                .isEqualTo("gia hạn thời gian lưu trú thi sao");
        assertThat(QueryAliases.rewrite("Sắp đến hạn visa thì làm gì?", word -> true))
                .isEqualTo("Sắp gia hạn thời gian lưu trú thì làm gì?");
        // Already about the renewal, or about another paper: as typed
        for (String same : new String[]{"Visa sắp hết hạn, gia hạn thế nào?", "Thẻ ngân hàng sắp hết hạn",
                "Hộ chiếu hết hạn thì sao?"}) {
            assertThat(QueryAliases.rewrite(same, word -> true)).isEqualTo(same);
        }
    }

    @Test
    void someWordsGetTheirSubjectInFrontOfThem() {
        assertThat(QueryAliases.rewrite("gomi", word -> true)).isEqualTo("rác gomi");
        assertThat(QueryAliases.rewrite("ngày đổ gomi", word -> false)).isEqualTo("ngày đổ rác gomi");
        assertThat(QueryAliases.rewrite("ゴミの日", word -> true)).isEqualTo("rác ゴミの日");
    }
}
