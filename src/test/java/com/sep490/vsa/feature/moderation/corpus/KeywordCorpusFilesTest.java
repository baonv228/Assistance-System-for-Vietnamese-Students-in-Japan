package com.sep490.vsa.feature.moderation.corpus;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ModerationSchema;
import com.sep490.vsa.feature.moderation.corpus.CorpusSentence.Label;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The corpus files themselves: well formed, no sentence twice, the holdout no copy of the dev file. */
class KeywordCorpusFilesTest {

    /** Two sentences sharing this part of their words (or of their letter triples) are "the same sentence reworded". */
    private static final double SAME_WORDS = 0.6;
    private static final double SAME_LETTERS = 0.5;

    @ParameterizedTest
    @ValueSource(strings = {"dev", "holdout"})
    void everySentenceIsWellFormed(String file) throws IOException {
        KeywordTable table = KeywordTable.fromMigrations(CorpusSentence.MIGRATIONS);
        String letter = file.equals("dev") ? "D" : "H";
        Set<String> ids = new HashSet<>();
        for (CorpusSentence s : CorpusSentence.read(file)) {
            assertThat(s.id()).matches(letter + "-" + s.label() + "-\\d{3}");
            assertThat(ids.add(s.id())).as("id %s used once", s.id()).isTrue();
            assertThat(s.topic()).as("topic of %s", s.id()).matches("[a-z]+(-[a-z]+)*");
            assertThat(s.text()).as("text of %s", s.id()).isNotBlank().isEqualTo(s.text().strip());
            assertThat(s.keywords()).as("keywords in the note of %s", s.id()).allMatch(k -> table.level(k) != null);
            assertThat(!s.keywords().isEmpty() || switch (s.label()) {
                case OK -> s.plain();
                case MENTION -> s.note().startsWith("no-keyword");
                case BAD -> s.outsideList();
            }).as("the note of %s says which keyword, or that there is none", s.id()).isTrue();
            // what is written openly must really hold the word the note names
            if (s.label() == Label.MENTION || s.label() == Label.BAD && s.clear()) {
                assertThat(s.keywords()).as("keywords of %s", s.id())
                        .allMatch(k -> VietnameseText.squash(s.text()).contains(VietnameseText.squash(k)));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "holdout"})
    void bothFilesHaveTheAgreedMix(String file) {
        List<CorpusSentence> all = CorpusSentence.read(file);
        long ok = count(all, Label.OK);
        long mention = count(all, Label.MENTION);
        long bad = count(all, Label.BAD);
        assertThat(all.size()).isBetween(230, 260);
        assertThat(ok / (double) all.size()).isBetween(0.50, 0.60);
        assertThat(mention / (double) all.size()).isBetween(0.12, 0.18);
        assertThat(bad / (double) all.size()).isBetween(0.27, 0.33);
        // a third of the harmless ones is ordinary talk, half of the bad ones is disguised
        assertThat(all.stream().filter(CorpusSentence::plain).count() / (double) ok).isBetween(0.28, 0.42);
        assertThat(all.stream().filter(s -> s.label() == Label.BAD && s.clear()).count() / (double) bad).isBetween(0.45, 0.55);
    }

    @Test
    void noSentenceIsThereTwiceAndTheHoldoutIsNoCopyOfTheDevFile() {
        List<CorpusSentence> dev = CorpusSentence.read("dev");
        List<CorpusSentence> holdout = CorpusSentence.read("holdout");
        Map<String, String> seen = new HashMap<>();
        List<String> twice = new ArrayList<>();
        Stream.concat(dev.stream(), holdout.stream()).forEach(s -> {
            String before = seen.putIfAbsent(VietnameseText.squash(s.text()), s.id());
            if (before != null) {
                twice.add(before + " = " + s.id());
            }
        });
        assertThat(twice).as("the same sentence, accents, case and signs ignored").isEmpty();

        List<String> close = new ArrayList<>();
        for (CorpusSentence d : dev) {
            for (CorpusSentence h : holdout) {
                double words = shared(words(d.text()), words(h.text()));
                double letters = shared(triples(d.text()), triples(h.text()));
                if (words >= SAME_WORDS || letters >= SAME_LETTERS) {
                    close.add("%s ~ %s (words %.2f, letters %.2f)".formatted(d.id(), h.id(), words, letters));
                }
            }
        }
        assertThat(close).as("near-duplicates across the two files").isEmpty();
    }

    @Test
    void theKeywordTableAnswersLikeADatabaseWithV46() throws IOException {
        KeywordTable table = KeywordTable.fromMigrations(CorpusSentence.MIGRATIONS);
        List<KeywordTable.Row> byName = table.query("SELECT id, keyword, level FROM banned_keywords ORDER BY id",
                (rs, i) -> new KeywordTable.Row(rs.getLong("id"), rs.getString("keyword"), Level.valueOf(rs.getString("level"))));
        List<KeywordTable.Row> byIndex = table.query("SELECT k.id, k.keyword, k.level FROM banned_keywords k ORDER BY k.id",
                (rs, i) -> new KeywordTable.Row(rs.getLong(1), rs.getString(2), Level.valueOf(rs.getString(3))));
        assertThat(byName).isEqualTo(table.rows());
        assertThat(byIndex).isEqualTo(table.rows());
        assertThat(table.queryForList("SELECT keyword FROM banned_keywords", String.class)).contains("nhà cái", "fb88");
        assertThat(table.queryForList("SELECT id, level FROM banned_keywords").get(0)).containsEntry("level", "REVIEW");
        assertThat(new ModerationSchema(table, Clock.systemUTC()).ready()).isTrue();
        assertThatThrownBy(() -> table.queryForList("SELECT keyword FROM banned_keywords WHERE id = 1", String.class))
                .isInstanceOf(IllegalStateException.class);
    }

    private static long count(List<CorpusSentence> all, Label label) {
        return all.stream().filter(s -> s.label() == label).count();
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>(List.of(VietnameseText.fold(text).split("[^\\p{L}\\p{N}]+")));
        words.remove("");
        return words;
    }

    private static Set<String> triples(String text) {
        String letters = VietnameseText.squash(text);
        Set<String> triples = new HashSet<>();
        for (int i = 0; i + 3 <= letters.length(); i++) {
            triples.add(letters.substring(i, i + 3));
        }
        return triples;
    }

    /** What two sets share, of all they hold together (Jaccard). */
    private static double shared(Set<String> a, Set<String> b) {
        long both = a.stream().filter(b::contains).count();
        long all = a.size() + b.size() - both;
        return all == 0 ? 0 : both / (double) all;
    }
}
