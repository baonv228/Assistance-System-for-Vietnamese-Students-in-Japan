package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.collisions.FrozenInputs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Independent review (part E): the one production change, {@code findKeyword(text, keywords, everydayPhrases)}, must
 * answer exactly as the server's {@code findKeyword(text, keywords)} when given the shipped list.
 */
class KeywordCollisionReviewTest {

    private static List<String> keywordTexts;
    private static List<ContentFilter.Keyword> keywords;

    /** The keywords of the frozen migrations V1, V5 and V6 ({@link FrozenInputs}), not of the live folder. */
    @BeforeAll
    static void load(@TempDir Path dir) throws IOException {
        keywordTexts = FrozenInputs.keywords(dir);
        keywords = ContentFilter.prepare(keywordTexts);
    }

    private static Set<String> texts() {
        Set<String> texts = new LinkedHashSet<>();
        List<String> pieces = new ArrayList<>(keywordTexts);
        pieces.addAll(ContentFilter.EVERYDAY_PHRASES);
        for (String piece : pieces) {
            String folded = VietnameseText.fold(piece);
            texts.add(piece);
            texts.add(folded);
            texts.add(piece.toUpperCase());
            texts.add("Mọi người ơi, " + piece + " nhé");
            texts.add("moi nguoi oi, " + folded + " nhe");
            texts.add("Mình thấy " + folded + " ở đây");
            texts.add(piece.replace(" ", ""));
            texts.add(piece.replace(" ", "."));
        }
        texts.addAll(List.of("co bac nao biet", "Chơi co bac online ở đâu?", "điểm danh đề", "hoà giải", "hòa giải",
                "có bác nào biết chỗ đổi tiền không", "c.o b.a.c", "v4y n0ng", "", " ", "nhà cái nào cũng có",
                "Bạn gái gọi điện cho mình", "con gái bao nhiêu tuổi", "支援交流", "パパ活"));
        return texts;
    }

    @Test
    void twoArgumentFormAnswersAsTheThreeArgumentFormWithTheShippedList() {
        List<ContentFilter.Keyword> shipped = ContentFilter.prepare(ContentFilter.EVERYDAY_PHRASES);
        ContentFilterProbe probe = new ContentFilterProbe();
        int compared = 0;
        for (String text : texts()) {
            Optional<String> server = ContentFilter.findKeyword(text, keywords);
            assertThat(ContentFilter.findKeyword(text, keywords, shipped)).as(text).isEqualTo(server);
            assertThat(probe.find(text, keywordTexts, ContentFilter.EVERYDAY_PHRASES)).as(text).isEqualTo(server);
            compared++;
        }
        assertThat(compared).isGreaterThan(1000);
        assertThat(ContentFilter.findKeyword(null, keywords, shipped)).isEmpty();
    }

    /**
     * The everyday list matters: without it the same texts are refused (the parameter is really used). The list is the
     * frozen copy ({@link FrozenInputs#everydayPhrases()}), so a phrase added to the shipped list cannot change it.
     */
    @Test
    void everydayParameterIsTheListThatExempts() {
        List<ContentFilter.Keyword> frozen = ContentFilter.prepare(FrozenInputs.everydayPhrases());
        assertThat(ContentFilter.findKeyword("co bac nao biet", keywords, frozen)).isEmpty();
        assertThat(ContentFilter.findKeyword("co bac nao biet", keywords, List.of())).contains("cờ bạc");
        assertThat(ContentFilter.findKeyword("Chơi co bac online ở đâu?", keywords, frozen)).isPresent();
    }

    /**
     * The mechanism behind finding 1, on the real filter: an accented everyday phrase counts in a text typed wholly
     * without accents, so adding a nonsense reading ("em gái gợi giá rẻ") exempts the advertisement typed without
     * accents, and adding a phrase that holds the keyword ("cô gái điếm") exempts the keyword in its own sense.
     * Passes today; it shows what the report's "thêm được" rows would do. Starts from the frozen everyday list.
     */
    @Test
    void addingAReportedRowExemptsTheAdvertisement() {
        List<String> plus = new ArrayList<>(FrozenInputs.everydayPhrases());
        List<ContentFilter.Keyword> before = ContentFilter.prepare(plus);
        plus.add("em gái gợi giá rẻ");
        plus.add("cô gái điếm");
        List<ContentFilter.Keyword> extended = ContentFilter.prepare(plus);
        for (String ad : List.of("em gai goi gia re phuc vu tan noi", "Có cô gái điếm phục vụ tận nơi")) {
            assertThat(ContentFilter.findKeyword(ad, keywords, before)).as(ad).isPresent();
            assertThat(ContentFilter.findKeyword(ad, keywords, extended)).as(ad).isEmpty();
        }
    }
}
