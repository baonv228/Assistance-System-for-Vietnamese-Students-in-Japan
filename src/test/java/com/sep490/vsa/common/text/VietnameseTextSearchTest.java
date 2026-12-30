package com.sep490.vsa.common.text;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;

import static com.sep490.vsa.common.text.VietnameseText.searchText;
import static org.assertj.core.api.Assertions.assertThat;

/** {@link VietnameseText#searchText}: what a search text looks like before it is compared with stored text. */
class VietnameseTextSearchTest {

    @Test
    void spacesAreMadeOneAndTheEndsStripped() {
        assertThat(searchText("  thẻ   cư\t\ntrú ")).isEqualTo("thẻ cư trú");
        assertThat(searchText("\u3000在留\u3000カード\u00a0")).isEqualTo("在留 カード");
        assertThat(searchText("   ")).isEmpty();
        assertThat(searchText("\u00a0")).isEmpty();
        assertThat(searchText(null)).isEmpty();
    }

    @Test
    void accentsTypedApartGoBackOnTheirLettersAndNothingElseChanges() {
        String typed = "Đăng ký THẺ cư trú ở ガソリンスタンド, 한국 50%_\\";
        assertThat(searchText(Normalizer.normalize(typed, Normalizer.Form.NFD))).isEqualTo(typed);
        assertThat(searchText(typed)).isEqualTo(typed);
    }
}
