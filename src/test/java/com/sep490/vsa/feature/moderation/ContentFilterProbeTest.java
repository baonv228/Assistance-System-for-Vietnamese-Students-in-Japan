package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder;
import com.sep490.vsa.feature.moderation.collisions.FilterProbe;
import com.sep490.vsa.feature.moderation.collisions.FrozenInputs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The three-argument {@link ContentFilter#findKeyword(String, List, List)} added for the keyword collision report
 * decides exactly as the server's two-argument call when given the filter's own everyday list, and
 * {@link ContentFilterProbe} passes another list through unchanged.
 */
class ContentFilterProbeTest {

    private static final Path FILTER_TEST =
            Path.of("src/test/java/com/sep490/vsa/feature/moderation/ContentFilterTest.java");
    /** A Java string literal on one line. */
    private static final Pattern JAVA_STRING = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern CO_BAC = Pattern.compile("co\\W*bac");

    private static List<String> keywords;
    /** Texts made from the keywords and the everyday phrases: the counts below hold whatever ContentFilterTest has. */
    private static Set<String> generated;
    /** Those and every string of ContentFilterTest. */
    private static Set<String> texts;

    private final ContentFilterProbe probe = new ContentFilterProbe();

    /**
     * The keywords of the frozen migrations V1, V5 and V6 ({@link FrozenInputs}: a later migration cannot change what
     * this class pins), and many texts: the keywords, the phrases, every string of ContentFilterTest.
     */
    @BeforeAll
    static void readKeywordsAndTexts(@TempDir Path dir) throws IOException {
        keywords = FrozenInputs.keywords(dir);
        generated = new LinkedHashSet<>();
        for (String keyword : keywords) {
            String bare = VietnameseText.fold(keyword);
            generated.addAll(List.of(keyword, bare, CollisionFinder.evasionSentence(bare),
                    "Có ai biết " + keyword + " không?", "co ai biet " + bare + " khong"));
        }
        for (String phrase : ContentFilter.EVERYDAY_PHRASES) {
            generated.addAll(List.of(phrase, VietnameseText.fold(phrase), "Hôm qua " + phrase + " rồi"));
        }
        texts = new LinkedHashSet<>(javaStrings(Files.readString(FILTER_TEST)));
        texts.addAll(generated);
    }

    @Test
    void theDefaultEverydayListDecidesAsTheServersCall() {
        List<ContentFilter.Keyword> prepared = ContentFilter.prepare(keywords);
        List<ContentFilter.Keyword> everyday = ContentFilter.prepare(ContentFilter.EVERYDAY_PHRASES);
        int blocked = 0;
        for (String text : texts) {
            Optional<String> server = ContentFilter.findKeyword(text, prepared);
            assertThat(ContentFilter.findKeyword(text, prepared, everyday)).as(text).isEqualTo(server);
            assertThat(probe.find(text, keywords, ContentFilter.EVERYDAY_PHRASES)).as(text).isEqualTo(server);
            blocked += server.isPresent() && generated.contains(text) ? 1 : 0;
        }
        // Both outcomes occur many times among the generated texts alone, so the comparison says something
        assertThat(generated).hasSizeGreaterThan(700);
        assertThat(blocked).isGreaterThan(200).isLessThan(generated.size() - 100);
        assertThat(probe.everydayPhrases()).isSameAs(ContentFilter.EVERYDAY_PHRASES);
    }

    @Test
    void withoutEverydayPhrasesTheirTextsAreRefused() {
        assertThat(probe.find("Có bác nào biết chỗ đổi bằng lái không?", keywords, ContentFilter.EVERYDAY_PHRASES))
                .isEmpty();
        assertThat(probe.find("co bac nao biet", keywords, List.of())).contains("cờ bạc");
        assertThat(probe.find("Chủ nhật đi nhà thờ", keywords, List.of())).isEmpty();
        assertThat(probe.find("chu nhat di nha tho", keywords, List.of())).contains("nhà thổ");
    }

    /**
     * The frozen copy of the everyday list ({@link FrozenInputs#everydayPhrases}, used by every test that pins a
     * verdict) against the live list: a teammate adding or removing a phrase is expected, so a difference is only
     * printed, never a failure. What must hold: the frozen probe answers the frozen copy and asks the real filter
     * with the list it is given.
     */
    @Test
    void theFrozenEverydayListIsComparedWithTheLiveOne() {
        List<String> frozen = FrozenInputs.everydayPhrases();
        List<String> live = ContentFilter.EVERYDAY_PHRASES;
        List<String> added = live.stream().filter(p -> !frozen.contains(p)).toList();
        List<String> removed = frozen.stream().filter(p -> !live.contains(p)).toList();
        if (added.isEmpty() && removed.isEmpty()) {
            System.out.println("everyday-phrases.txt = ContentFilter.EVERYDAY_PHRASES (" + frozen.size() + ")");
        } else {
            System.out.println("ContentFilter.EVERYDAY_PHRASES differs from everyday-phrases.txt (expected after a "
                    + "teammate's change; the pinned tests keep the copy): added " + added + ", removed " + removed);
        }
        assertThat(frozen).hasSize(44).doesNotHaveDuplicates().startsWith("có bác nào").endsWith("風俗営業等の従事");
        FilterProbe frozenProbe = FrozenInputs.probe();
        assertThat(frozenProbe.everydayPhrases()).isEqualTo(frozen);
        List<ContentFilter.Keyword> prepared = ContentFilter.prepare(keywords);
        List<ContentFilter.Keyword> preparedFrozen = ContentFilter.prepare(frozen);
        for (String text : generated) {
            assertThat(frozenProbe.find(text, keywords, frozen)).as(text)
                    .isEqualTo(ContentFilter.findKeyword(text, prepared, preparedFrozen));
        }
    }

    @Test
    void addingAPhraseExemptsTheTextItCoversAndNothingElse() {
        // The frozen copy: a phrase a teammate adds to the live list later must not change what this test shows
        List<String> current = FrozenInputs.everydayPhrases();
        List<String> added = new ArrayList<>(current);
        added.add("có bác");
        // Today "co bac" alone is refused: only "có bác nào / sĩ / ai" are everyday phrases
        assertThat(find("co bac", current)).contains("cờ bạc");
        assertThat(find("co bac nao biet", current)).isEmpty();
        // With "có bác" the same letters typed without any accent pass, alone or in an unaccented text: that is the
        // gap the report warns about ("co bac" is "cờ bạc" typed without accents too)
        assertThat(find("co bac", added)).isEmpty();
        assertThat(find("co bac oi cho em hoi", added)).isEmpty();
        // An everyday phrase matched only without accents counts only when the whole text has none
        assertThat(find("Chơi co bac online ở đâu?", added)).contains("cờ bạc");
        assertThat(find(CollisionFinder.evasionSentence("co bac"), added)).contains("cờ bạc");
        // Written with accents the keyword is never covered by a phrase with other accents
        assertThat(find("cờ bạc", added)).contains("cờ bạc");
        assertThat(find("Có bác nào chơi cờ bạc không", added)).contains("cờ bạc");
        // Nothing else changes: every text without those letters decides as before
        int compared = 0;
        for (String text : texts) {
            if (!CO_BAC.matcher(VietnameseText.fold(text)).find()) {
                assertThat(find(text, added)).as(text).isEqualTo(find(text, current));
                compared += generated.contains(text) ? 1 : 0;
            }
        }
        assertThat(compared).isGreaterThan(700);
    }

    @Test
    void theProbeKeepsItsOwnCopyOfEachList() {
        List<String> everyday = new ArrayList<>(List.of("có bác"));
        assertThat(probe.find("co bac", keywords, everyday)).isEmpty();
        everyday.clear();
        assertThat(probe.find("co bac", keywords, everyday)).contains("cờ bạc");
        assertThat(probe.find("co bac", keywords, List.of("có bác"))).isEmpty();
    }

    private Optional<String> find(String text, List<String> everyday) {
        return probe.find(text, keywords, everyday);
    }

    /** The string literals of a Java source, escapes decoded. */
    static List<String> javaStrings(String source) {
        List<String> strings = new ArrayList<>();
        Matcher m = JAVA_STRING.matcher(source);
        while (m.find()) {
            strings.add(unescape(m.group(1)));
        }
        return strings;
    }

    private static String unescape(String literal) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c != '\\' || i + 1 == literal.length()) {
                out.append(c);
                continue;
            }
            char next = literal.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'u' -> {
                    out.append((char) Integer.parseInt(literal.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }
}
