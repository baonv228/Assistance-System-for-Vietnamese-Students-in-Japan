package com.sep490.vsa.feature.assistant.knowledge;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeTextTest {

    @Test
    void theToneMarksPlaceDoesNotCountOtherAccentsDo() {
        assertThat(KnowledgeText.accentKey("hóa")).isEqualTo(KnowledgeText.accentKey("hoá"));
        assertThat(KnowledgeText.accentKey("thủy")).isEqualTo(KnowledgeText.accentKey("thuỷ"));
        assertThat(KnowledgeText.accentKey("Mưa")).isEqualTo(KnowledgeText.accentKey("mưa"));
        assertThat(KnowledgeText.accentKey("mưa")).isNotEqualTo(KnowledgeText.accentKey("mua"));
        assertThat(KnowledgeText.accentKey("lạnh")).isNotEqualTo(KnowledgeText.accentKey("lãnh"));
        assertThat(KnowledgeText.accentKeys("Mưa to, mua sim")).containsExactly(KnowledgeText.accentKey("mưa"));
    }

    @Test
    void wordsOfTheSubjectAreReadWithTheirAccents() {
        List<KnowledgeText.Term> terms = KnowledgeText.terms("Đau bụng thì đi đâu?");
        assertThat(terms).extracting(KnowledgeText.Term::folded).containsExactly("dau", "bung", "thi", "di", "dau");
        // "đau" is a word of the subject, "đâu" (where) a question word, although both fold to "dau"
        assertThat(terms).extracting(KnowledgeText.Term::content).containsExactly(true, true, false, false, false);
        // Without accents only the folded list decides: "dau" is a question word
        assertThat(KnowledgeText.terms("dau bung")).extracting(KnowledgeText.Term::content).containsExactly(false, true);
        assertThat(KnowledgeText.terms("dau bung").get(1).accent()).isNull();
        // Fillers typed with accents: "cả … lẫn", "cùng lúc", "xem"
        assertThat(KnowledgeText.terms("cả hộ chiếu lẫn thẻ cùng lúc")).extracting(KnowledgeText.Term::content)
                .containsExactly(false, true, true, false, true, false, false);
    }

    @Test
    void aTextWithoutAWordOfASubjectHasNoContent() {
        for (String text : List.of("đi", "người", "???", "ở đâu?", "làm sao", "", "   ")) {
            assertThat(KnowledgeText.hasContent(text)).as(text).isFalse();
        }
        for (String text : List.of("visa", "đau", "nhà", "ゴミ", "rác ở đâu", "gia han")) {
            assertThat(KnowledgeText.hasContent(text)).as(text).isTrue();
        }
    }

    @Test
    void vietnameseSyllablesAreToldFromTermsOfTheirOwn() {
        for (String word : List.of("khu", "bien", "nguyen", "truong", "rac", "sim", "tuyet", "nghieng")) {
            assertThat(KnowledgeText.vietnameseSyllable(word)).as(word).isTrue();
        }
        for (String word : List.of("visa", "gomi", "nenkin", "konbini", "atm", "jlpt", "suica", "kbqwerty")) {
            assertThat(KnowledgeText.vietnameseSyllable(word)).as(word).isFalse();
        }
    }

    @Test
    void aPassageHoldsAWordAskedOnlyWithItsAccents() {
        List<KnowledgeText.Term> rain = KnowledgeText.terms("mưa");
        assertThat(KnowledgeText.holdsAnyContent(rain, "Mua SIM ở cửa hàng")).isFalse();
        assertThat(KnowledgeText.holdsAnyContent(rain, "Trời mưa to")).isTrue();
        assertThat(KnowledgeText.holdsAnyContent(KnowledgeText.terms("mua"), "Trời mưa to")).isTrue();
        // Nothing to hold: true
        assertThat(KnowledgeText.holdsAnyContent(KnowledgeText.terms("ở đâu?"), "Rác")).isTrue();
        KnowledgeText.Term card = KnowledgeText.terms("thẻ").get(0);
        assertThat(card.in(Set.of("the"), KnowledgeText.accentKeys("thẻ cư trú"))).isTrue();
        assertThat(card.in(Set.of("the"), KnowledgeText.accentKeys("như thế nào"))).isFalse();
    }
}
