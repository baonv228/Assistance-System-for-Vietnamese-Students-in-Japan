package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Material;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Candidate;
import com.sep490.vsa.feature.moderation.collisions.FilterProbe;
import com.sep490.vsa.feature.moderation.collisions.FrozenInputs;
import com.sep490.vsa.feature.moderation.collisions.VietSyllables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The finder must rediscover, on the real keywords, real Vietnamese text and a small honest dictionary, every
 * Vietnamese phrase the team already put into {@link ContentFilter#EVERYDAY_PHRASES} by hand: if it cannot find
 * those, the report would miss the next ones too.
 *
 * <p>Inputs are frozen ({@link FrozenInputs}): the keywords of migrations V1, V5 and V6, a corpus of two fixed files
 * ({@code kb-text.txt} and {@code everyday-text.txt}) and the everyday list, {@code everyday-phrases.txt} (a copy of
 * the list on 09/12/2026: the filter is asked with it, and its 39 Latin-script phrases are the ones to find), so the
 * recall measured here cannot change with a teammate's commit to the documents or to the list. Recall on these
 * inputs: 35 of 39, the 4 left being {@link #EXCEPTIONS}. A failure names each phrase as a REGRESSION (no longer found)
 * or an EXCEPTION found after all.
 *
 * <p>The fixture {@code oracle-words.txt} holds only genuine dictionary words and compounds (none of the everyday
 * phrases unless it is a dictionary word itself, such as "nhà thờ" or "mưa dầm"), and many unrelated ones, so the
 * ranking is really tested. A phrase counts as found when, after the report's top-K cut, some candidate C of some
 * keyword holds the keyword's letters inside both C and the phrase, and C's canonical syllables are a consecutive run
 * of the phrase's, or the phrase's a run of C's.
 */
class KeywordCollisionOracleTest {

    static final Path ORACLE_WORDS = Path.of("src/test/resources/moderation/collisions/oracle-words.txt");

    /**
     * Everyday phrases the finder cannot rediscover as written, and why. Keep this list to what is truly unfindable
     * from a dictionary and the frozen text; the test fails when one of them is found after all.
     */
    private static final Map<String, String> EXCEPTIONS = exceptions();

    private static Map<String, String> exceptions() {
        Map<String, String> exceptions = new LinkedHashMap<>();
        exceptions.put("nhà cái nào cũng", "the keyword \"nhà cái\" written exactly; it is harmless only by the words "
                + "after it (\"cái nào cũng\"), which no dictionary entry links to it");
        String sameText = "found as the same text typed without accents, read with \"bản\" or \"bạn\" (\"ban dam …\" "
                + "→ \"bản %s\"): the frozen corpus holds them at least eight times as often as \"bàn\" or \"bận\" "
                + "(75 and 60 against 7 and 2), and neither the dictionary nor the corpus holds the three-word phrase "
                + "that would tell the readings apart. For the "
                + "filter the readings are equal: the accented \"%s\" never matches \"bán dâm\", only the text "
                + "without accents does, and adding any reading exempts that text";
        exceptions.put("bàn đàm phán", String.format(sameText, "đàm phán", "bàn đàm phán"));
        exceptions.put("bận đám cưới", String.format(sameText, "đám cưới", "bận đám cưới"));
        exceptions.put("bận đám giỗ", String.format(sameText, "đám giỗ", "bận đám giỗ"));
        return exceptions;
    }

    @Test
    void rediscoversTheVietnamesePhrasesOfTheEverydayList(@TempDir Path temp) throws IOException {
        FilterProbe probe = FrozenInputs.probe();
        Material material = KeywordCollisionReport.material(
                FrozenInputs.options(temp, ORACLE_WORDS, null, temp), probe);
        CollisionFinder finder = new CollisionFinder(material.lexicon(), probe, material.keywordTexts(),
                material.inputs().settings());
        List<Candidate> candidates = new ArrayList<>();
        for (String keyword : material.keywordTexts()) {
            candidates.addAll(finder.candidates(keyword));
        }
        assertThat(material.inputs().dictionaryStats().entries()).isBetween(300, 1000);
        // No candidate is a banned keyword in other company with no dictionary word crossing it
        assertThat(candidates).allMatch(c -> finder.uncrossedKeyword(c.syllables()).isEmpty());

        List<String> phrases = FrozenInputs.oraclePhrases();
        assertThat(phrases).hasSize(39).doesNotHaveDuplicates();
        assertThat(EXCEPTIONS.keySet()).allMatch(phrases::contains);
        int found = 0;
        List<String> problems = new ArrayList<>();
        for (String phrase : phrases) {
            Optional<Candidate> hit = match(phrase, candidates, VietSyllables::canonical);
            boolean exception = EXCEPTIONS.containsKey(phrase);
            System.out.println((hit.isPresent() ? "  found   " : exception ? "  except  " : "  MISSED  ") + phrase
                    + hit.map(c -> "  <- " + c.keyword() + ": " + c.phrase()).orElse(""));
            if (hit.isPresent()) {
                found++;
                if (exception) {
                    problems.add("EXCEPTION \"" + phrase + "\" is found now (" + hit.get().keyword() + ": "
                            + hit.get().phrase() + "): take it off EXCEPTIONS");
                }
            } else if (!exception) {
                problems.add("REGRESSION \"" + phrase + "\" is no longer found: a change to the finder or its "
                        + "inputs lost it");
            }
        }
        System.out.printf("Oracle recall: %d/%d (%d exceptions)%n", found, phrases.size(), EXCEPTIONS.size());

        assertThat(problems).as("oracle phrases (REGRESSION = no longer found, EXCEPTION = found after all)")
                .isEmpty();
        // The readings the finder prefers still reach the same text typed without accents, in a longer phrase
        for (String phrase : List.of("bàn đàm phán", "bận đám cưới", "bận đám giỗ")) {
            Optional<Candidate> sameText = match(phrase, candidates.stream()
                    .filter(c -> c.syllables().size() > c.to() - c.from()).toList(), VietnameseText::fold);
            assertThat(sameText).as(phrase + " typed without accents").isPresent();
        }
        assertThat(found).isEqualTo(phrases.size() - EXCEPTIONS.size());
    }

    /**
     * A candidate whose syllables (compared through {@code key}) are a run of the phrase's holding the keyword's
     * letters, or that holds the phrase as a run around its keyword letters.
     */
    private static Optional<Candidate> match(String phrase, List<Candidate> candidates, UnaryOperator<String> key) {
        List<String> p = new ArrayList<>();
        for (String word : phrase.split(" ")) {
            p.add(key.apply(word));
        }
        for (Candidate c : candidates) {
            List<String> s = c.syllables().stream().map(key).toList();
            for (int at = 0; at + s.size() <= p.size(); at++) {
                if (p.subList(at, at + s.size()).equals(s)) {
                    return Optional.of(c);
                }
            }
            for (int at = 0; at + p.size() <= s.size(); at++) {
                if (s.subList(at, at + p.size()).equals(p) && at <= c.from() && c.to() <= at + p.size()) {
                    return Optional.of(c);
                }
            }
        }
        return Optional.empty();
    }
}
