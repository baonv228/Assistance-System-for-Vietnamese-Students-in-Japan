package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Analysis;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Candidate;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Doubt;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Finding;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Kind;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Settings;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Skip;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Status;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Tier;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Verdict;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link CollisionFinder} on a small hand-made lexicon, with the real filter behind the statuses. */
class CollisionFinderTest {

    private static final List<String> DICTIONARY = List.of("bạn gái", "gọi điện", "đám cưới", "đàm phán",
            "khách sạn", "nổi da gà", "cô bác", "bác sĩ", "nhà thờ", "chủ hòa", "đi chơi", "đề tài", "nhắn tin");
    private static final String CORPUS = """
            Có bác nào biết chỗ đổi bằng lái không?
            Mình bận lắm, cái bàn này đẹp.
            Bạn ơi, có cô bác ở đây. Hôm nay mình bận việc.
            Có bác sĩ nói tiếng Việt không?
            Mình nhắn tin cho bạn rồi.
            """;
    private static final List<String> KEYWORDS = List.of("cờ bạc", "gái gọi", "bán dâm", "đi khách", "đá gà",
            "nhà thổ", "hoà giải", "cá cược online", "nhận đi khách", "số đề", "パパ活", "fb88");

    /** The real filter with the frozen everyday list: a phrase a teammate adds later changes no verdict here. */
    private final FilterProbe probe = FrozenInputs.probe();
    private final Lexicon lexicon = lexicon();

    private static Lexicon lexicon() {
        return Lexicon.builder(VietSyllables::canonical).addWords(DICTIONARY).addCorpusText(CORPUS).build();
    }

    private CollisionFinder finder(Settings settings) {
        return new CollisionFinder(lexicon, probe, KEYWORDS, settings);
    }

    private List<Candidate> candidates(String keyword) {
        return finder(Settings.defaults()).candidates(keyword);
    }

    private static Optional<Candidate> phrase(List<Candidate> candidates, String phrase) {
        return candidates.stream().filter(c -> c.phrase().equals(phrase)).findFirst();
    }

    private static List<String> phrases(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::phrase).toList();
    }

    @Test
    void readsTheKeywordsOwnLettersWithOtherAccents() {
        List<Candidate> found = candidates("cờ bạc");
        Candidate coBac = phrase(found, "có bác").orElseThrow();
        assertThat(coBac.kind()).isEqualTo(Kind.ACCENT);
        assertThat(List.of(coBac.from(), coBac.to())).containsExactly(0, 2);
        assertThat(coBac.keepsKeyword()).isFalse();
        // A reading that is itself a dictionary word is a compound
        assertThat(phrase(found, "cô bác").orElseThrow().kind()).isEqualTo(Kind.COMPOUND);
        assertThat(phrase(found, "cô bác").orElseThrow().entries()).containsExactly("cô bác");
    }

    @Test
    void neverListsTheKeywordItselfNorItsLettersWithoutAccents() {
        for (String keyword : List.of("cờ bạc", "gái gọi", "bán dâm", "đá gà", "hoà giải", "nhà thổ")) {
            List<String> own = words(keyword, VietSyllables::canonical);
            List<String> bare = words(keyword, VietnameseText::fold);
            for (Candidate c : candidates(keyword)) {
                assertThat(c.syllables()).as(keyword).isNotEqualTo(own).isNotEqualTo(bare);
                // Both tone-mark placements count as the keyword: "hòa giải" is "hoà giải"
                assertThat(c.syllables().equals(List.of("hòa", "giải"))).isFalse();
                if (!c.keepsKeyword()) {
                    assertThat(c.span()).isNotEqualTo(bare);
                }
            }
        }
    }

    @Test
    void findsDictionaryWordsRunningIntoOutOfAndAroundTheKeyword() {
        Candidate banGaiGoi = phrase(candidates("gái gọi"), "bạn gái gọi").orElseThrow();
        assertThat(List.of(banGaiGoi.from(), banGaiGoi.to(), banGaiGoi.kind())).containsExactly(1, 3, Kind.COMPOUND);
        assertThat(banGaiGoi.keepsKeyword()).isTrue();
        Candidate gaiGoiDien = phrase(candidates("gái gọi"), "gái gọi điện").orElseThrow();
        assertThat(List.of(gaiGoiDien.from(), gaiGoiDien.to())).containsExactly(0, 2);
        assertThat(phrase(candidates("đi khách"), "đi khách sạn")).isPresent();
        Candidate noiDaGa = phrase(candidates("đá gà"), "nổi da gà").orElseThrow();
        assertThat(List.of(noiDaGa.from(), noiDaGa.to(), noiDaGa.keepsKeyword())).containsExactly(1, 3, false);
        assertThat(phrase(candidates("nhà thổ"), "nhà thờ").orElseThrow().kind()).isEqualTo(Kind.COMPOUND);
    }

    @Test
    void fillsTheKeywordsOtherPositionsWithItsOwnAndTheOtherKnownSpellings() {
        Settings everything = Settings.defaults().withTopPerKeyword(500).withReadings(50, 50);
        List<String> found = phrases(finder(everything).candidates("bán dâm"));
        // "bận" and "bàn" are in the corpus, "bán" is the keyword's own spelling; "bản" is known to nobody
        assertThat(found).contains("bận đám cưới", "bàn đàm phán", "bán đám cưới", "bạn đàm phán");
        assertThat(found).doesNotContain("bản đám cưới", "bản đàm phán");
        // One spelling per position: the keyword's own
        List<String> own = phrases(finder(everything.withFillMax(1)).candidates("bán dâm"));
        assertThat(own).contains("bán đám cưới").doesNotContain("bận đám cưới", "bàn đàm phán");
    }

    @Test
    void keepsTheBestReadingsOfEachTextTypedWithoutAccents() {
        Settings settings = Settings.defaults();
        List<Candidate> found = candidates("bán dâm");
        assertThat(found).hasSizeLessThanOrEqualTo(settings.topPerKeyword());
        Map<String, Integer> perText = new HashMap<>();
        int letters = 0;
        for (Candidate c : found) {
            if (c.syllables().size() == 2) {
                letters++;
            } else if (!c.keepsKeyword()) {
                perText.merge(VietnameseText.fold(c.phrase()) + '|' + c.from(), 1, Integer::sum);
            }
        }
        assertThat(letters).isBetween(1, settings.accentReadings());
        assertThat(perText.values()).allMatch(n -> n <= settings.readingsPerFold());
        // The letters alone come first, then the longer texts
        int firstLonger = 0;
        while (found.get(firstLonger).syllables().size() == 2) {
            firstLonger++;
        }
        assertThat(found.subList(firstLonger, found.size())).allMatch(c -> c.syllables().size() > 2);
        // "ban dam cuoi" keeps its best readings ("bạn đám cưới", "bận đám cưới"), one with one per text
        assertThat(found).filteredOn(c -> VietnameseText.fold(c.phrase()).equals("ban dam cuoi"))
                .hasSize(settings.readingsPerFold());
        List<Candidate> one = finder(settings.withReadings(settings.accentReadings(), 1)).candidates("bán dâm");
        assertThat(one).filteredOn(c -> VietnameseText.fold(c.phrase()).equals("ban dam cuoi")).hasSize(1);
        assertThat(finder(settings.withTopPerKeyword(3)).candidates("bán dâm")).hasSize(3);
    }

    @Test
    void limitsTheContextAndTheBeam() {
        Settings noContext = new Settings(30, 8, 1, 0, 2000, 10, 3.0, 1.0);
        assertThat(finder(noContext).candidates("gái gọi")).allMatch(c -> c.syllables().size() == 2);
        Settings narrowBeam = Settings.defaults().withBeamWidth(1);
        assertThat(finder(narrowBeam).candidates("cờ bạc")).filteredOn(c -> c.kind() == Kind.ACCENT).hasSize(1);
        assertThat(candidates("cờ bạc")).filteredOn(c -> c.kind() == Kind.ACCENT).hasSizeGreaterThan(3);
        assertThatThrownBy(() -> Settings.defaults().withTopPerKeyword(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Settings.defaults().withBeamWidth(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSpanAlwaysFoldsToTheKeywordsLetters() {
        for (String keyword : KEYWORDS) {
            if (CollisionFinder.skipOf(keyword).isPresent()) {
                continue;
            }
            List<String> folded = words(keyword, VietnameseText::fold);
            for (Candidate c : candidates(keyword)) {
                assertThat(c.span().stream().map(VietnameseText::fold).toList()).as(c.phrase()).isEqualTo(folded);
                assertThat(c.to() - c.from()).isEqualTo(folded.size());
                assertThat(c.keyword()).isEqualTo(keyword);
                for (String syllable : c.syllables()) {
                    if (!VietSyllables.spellings(VietnameseText.fold(syllable)).isEmpty()) {
                        assertThat(VietSyllables.canonical(syllable)).isEqualTo(syllable);
                    }
                }
            }
        }
    }

    @Test
    void wordsWithoutAVietnameseReadingStayAsWritten() {
        List<Candidate> found = candidates("cá cược online");
        assertThat(found).isNotEmpty();
        assertThat(found).allMatch(c -> c.span().get(2).equals("online"));
        assertThat(phrases(found)).contains("ca cuộc online");
    }

    @Test
    void skipsKeywordsWithoutVietnameseSyllables() {
        assertThat(CollisionFinder.skipOf("パパ活")).contains(Skip.NOT_LATIN);
        assertThat(CollisionFinder.skipOf("風俗")).contains(Skip.NOT_LATIN);
        assertThat(CollisionFinder.skipOf("fb88")).contains(Skip.NO_VIETNAMESE_SYLLABLE);
        assertThat(CollisionFinder.skipOf("sugar daddy")).contains(Skip.NO_VIETNAMESE_SYLLABLE);
        assertThat(CollisionFinder.skipOf("cờ bạc")).isEmpty();
        Analysis skipped = finder(Settings.defaults()).analyse("パパ活");
        assertThat(skipped.analysed()).isFalse();
        assertThat(skipped.findings()).isEmpty();
        assertThat(candidates("fb88")).isEmpty();
    }

    @Test
    void isDeterministic() {
        CollisionFinder other = new CollisionFinder(lexicon(), FrozenInputs.probe(), KEYWORDS,
                Settings.defaults());
        for (String keyword : KEYWORDS) {
            assertThat(other.analyse(keyword)).isEqualTo(finder(Settings.defaults()).analyse(keyword));
        }
    }

    @Test
    void scoresWithTheDocumentedFormula() {
        Candidate coBac = phrase(candidates("cờ bạc"), "có bác").orElseThrow();
        double u = (log(lexicon.count("có")) + log(lexicon.count("bác"))) / 2;
        assertThat(coBac.score()).isCloseTo(u + log(lexicon.count("có", "bác")), within());
        // A pair inside a dictionary word weighs entryWeight
        Candidate coBacWord = phrase(candidates("cờ bạc"), "cô bác").orElseThrow();
        double u2 = (log(lexicon.count("cô")) + log(lexicon.count("bác"))) / 2;
        assertThat(coBacWord.score()).isCloseTo(u2 + Settings.defaults().entryWeight(), within());
        // Unknown syllables are penalised: "gai" is neither in the dictionary nor in the corpus
        Optional<Candidate> unknown = candidates("gái gọi").stream()
                .filter(c -> c.syllables().contains("gai")).findFirst();
        unknown.ifPresent(c -> assertThat(c.evidence()).contains("lạ: gai"));
    }

    @Test
    void statusesAreWhatTheFilterSays() {
        List<String> everyday = probe.everydayPhrases();
        int blocked = 0;
        for (String keyword : KEYWORDS) {
            for (Finding finding : finder(Settings.defaults()).analyse(keyword).findings()) {
                Status s = finding.status();
                String accented = finding.candidate().phrase();
                assertThat(s.accented()).isEqualTo(accented);
                assertThat(s.blockedAccented()).isEqualTo(find(accented, everyday));
                assertThat(s.unaccented()).isEqualTo(VietnameseText.fold(accented));
                assertThat(s.blockedUnaccented()).isEqualTo(find(s.unaccented(), everyday));
                if (s.accentedNewer() != null) {
                    assertThat(s.blockedAccentedNewer()).isEqualTo(find(s.accentedNewer(), everyday));
                }
                for (String phrase : s.exemptUnaccented()) {
                    assertThat(find(s.unaccented(), List.of(phrase))).isNull();
                    assertThat(find(s.unaccented(), List.of())).isNotNull();
                }
                if (!s.blocked()) {
                    assertThat(s.fixIfAdded()).isNull();
                    continue;
                }
                blocked++;
                List<String> added = new ArrayList<>(everyday);
                added.addAll(s.everydayEntries());
                boolean fix = find(accented, added) == null && find(s.unaccented(), added) == null
                        && (s.accentedNewer() == null || find(s.accentedNewer(), added) == null);
                assertThat(s.fixIfAdded()).as(accented).isEqualTo(fix);
                assertThat(s.stillBlocksEvasion()).isEqualTo(s.leaks().isEmpty());
                for (String leak : s.leaks()) {
                    assertThat(find(leak, everyday)).isNotNull();
                    assertThat(find(leak, added)).isNull();
                }
                for (String open : s.alreadyOpen()) {
                    assertThat(find(open, everyday)).isNull();
                }
            }
        }
        assertThat(blocked).isGreaterThan(10);
    }

    @Test
    void theKnownGapCoBacOpensAGapWhenAdded() {
        Finding coBac = finder(Settings.defaults()).analyse("cờ bạc").findings().stream()
                .filter(f -> f.candidate().phrase().equals("có bác")).findFirst().orElseThrow();
        Status s = coBac.status();
        assertThat(s.blockedAccented()).isNull();
        assertThat(s.blockedUnaccented()).isEqualTo("cờ bạc");
        assertThat(s.fixIfAdded()).isTrue();
        assertThat(s.stillBlocksEvasion()).isFalse();
        assertThat(s.leaks()).contains("co bac");
        assertThat(s.opensGap()).isTrue();
        // "co bac si" (kept as "cô bác sĩ", two dictionary words) is exempted by the everyday phrase "có bác sĩ"
        Finding doctor = finder(Settings.defaults()).analyse("cờ bạc").findings().stream()
                .filter(f -> f.candidate().phrase().equals("cô bác sĩ")).findFirst().orElseThrow();
        assertThat(doctor.status().exemptUnaccented()).containsExactly("có bác sĩ");
        assertThat(doctor.status().blocked()).isFalse();
    }

    @Test
    void aReadingThatOnlyLeavesAccentsOutIsAWayOfHidingTheKeyword() {
        CollisionFinder finder = finder(Settings.defaults());
        Candidate daGa = reading("đá gà", List.of("đá", "ga"), 0);
        assertThat(CollisionFinder.partlyUnaccented(daGa)).isEqualTo("đá ga");
        // One bare word in a text typed with accents is read as written ("ga", a station): nothing refuses it
        assertThat(finder.status(daGa).blockedAccented()).isNull();
        // Two in a row are the keyword hidden: the filter refuses them, and adding the phrase would let that through
        Candidate danhLoDe = reading("đánh lô đề", List.of("danh", "lo", "đề"), 0);
        assertThat(CollisionFinder.partlyUnaccented(danhLoDe)).isEqualTo("danh lo đề");
        Status s = new CollisionFinder(lexicon, probe, List.of("đánh lô đề"), Settings.defaults()).status(danhLoDe);
        assertThat(s.blockedAccented()).isEqualTo("đánh lô đề");
        assertThat(s.leaks()).contains("danh lo đề");
        assertThat(s.stillBlocksEvasion()).isFalse();
        assertThat(CollisionFinder.partlyUnaccented(reading("cờ bạc", List.of("co", "bạc"), 0))).isEqualTo("co bạc");
        // Both tone-mark placements are the keyword itself
        assertThat(CollisionFinder.partlyUnaccented(reading("hoà giải", List.of("hòa", "giai"), 0)))
                .isEqualTo("hòa giai");
        // Another accent is another word: "có bác" is not "cờ bạc" with accents left out
        assertThat(CollisionFinder.partlyUnaccented(phrase(candidates("cờ bạc"), "có bác").orElseThrow())).isNull();
        assertThat(CollisionFinder.partlyUnaccented(reading("cờ bạc", List.of("co", "bác"), 0))).isNull();
        // Only the keyword's letters count, not the words around them
        assertThat(CollisionFinder.partlyUnaccented(phrase(candidates("đá gà"), "nổi da gà").orElseThrow()))
                .isEqualTo("da gà");
        assertThat(CollisionFinder.partlyUnaccented(reading("đá gà", List.of("nổi", "đá", "gà"), 1))).isNull();
    }

    private static Candidate reading(String keyword, List<String> syllables, int from) {
        int to = from + keyword.split(" ").length;
        return new Candidate(keyword, syllables, from, to, Kind.ACCENT, false, 0, Tier.C, List.of(), "");
    }

    @Test
    void dropsPhrasesHoldingABannedKeywordWordForWordUnlessADictionaryWordCrossesIt() {
        CollisionFinder finder = finder(Settings.defaults());
        assertThat(finder.uncrossedKeyword(List.of("nhắn", "đi", "khách"))).contains("đi khách");
        assertThat(finder.uncrossedKeyword(List.of("số", "đề", "nghị"))).contains("số đề");
        // Either tone-mark placement is the keyword
        assertThat(finder.uncrossedKeyword(List.of("hòa", "giải"))).contains("hoà giải");
        assertThat(finder.uncrossedKeyword(List.of("hoà", "giải"))).contains("hoà giải");
        // Crossed: an entry starting before and ending inside, or starting inside and ending after
        assertThat(finder.uncrossedKeyword(List.of("bạn", "gái", "gọi"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("gái", "gọi", "điện"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("số", "đề", "tài"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("chủ", "hòa", "giải"))).isEmpty();
        // An entry that only touches, holds or starts with the keyword crosses nothing
        assertThat(finder.uncrossedKeyword(List.of("đi", "khách", "đi", "chơi"))).contains("đi khách");
        assertThat(finder.uncrossedKeyword(List.of("nhắn", "tin", "đi", "khách"))).contains("đi khách");
        // Every occurrence needs its own crossing word: "khách sạn" crosses "đi khách", nothing crosses "số đề"
        assertThat(finder.uncrossedKeyword(List.of("đi", "khách", "sạn", "số", "đề"))).contains("số đề");
        assertThat(finder.uncrossedKeyword(List.of("có", "bác"))).isEmpty();

        // Taken out before the list is cut, counted, and better candidates take their places
        CollisionFinder wide = finder(Settings.defaults().withTopPerKeyword(30).withReadings(50, 50));
        Analysis analysis = wide.analyse("nhận đi khách");
        List<String> phrases = analysis.findings().stream().map(f -> f.candidate().phrase()).toList();
        assertThat(phrases).doesNotContain("nhắn đi khách", "nhân đi khách");
        assertThat(analysis.findings()).allMatch(f -> wide.uncrossedKeyword(f.candidate().syllables()).isEmpty());
        assertThat(analysis.verbatimDropped()).isPositive();
        assertThat(analysis.findings()).hasSize(30);
        for (String keyword : KEYWORDS) {
            assertThat(wide.candidates(keyword)).allMatch(c -> wide.uncrossedKeyword(c.syllables()).isEmpty());
        }
        // Kept when crossed: the keyword itself inside a longer dictionary phrase
        assertThat(phrase(candidates("số đề"), "số đề tài")).hasValueSatisfying(c -> {
            assertThat(c.keepsKeyword()).isTrue();
            assertThat(c.tier()).isEqualTo(Tier.A);
        });
        assertThat(phrase(candidates("gái gọi"), "bạn gái gọi")).isPresent();
        assertThat(finder.analyse("cờ bạc").verbatimDropped()).isZero();
    }

    @Test
    void ranksTheEvidenceOfEachCandidate() {
        CollisionFinder finder = finder(Settings.defaults());
        // A: a dictionary word covers or crosses the keyword's letters
        assertThat(finder.candidate("cờ bạc", List.of("cô", "bác"), 0).tier()).isEqualTo(Tier.A);
        assertThat(finder.candidate("gái gọi", List.of("bạn", "gái", "gọi"), 1).tier()).isEqualTo(Tier.A);
        assertThat(finder.candidate("đá gà", List.of("nổi", "da", "gà"), 1).tier()).isEqualTo(Tier.A);
        assertThat(finder.candidate("số đề", List.of("số", "đề", "tài"), 0).tier()).isEqualTo(Tier.A);
        // B: no such word, but a pair touching the letters is in the corpus ("Có bác nào biết…", "bác nào")
        assertThat(finder.candidate("cờ bạc", List.of("có", "bác"), 0).tier()).isEqualTo(Tier.B);
        assertThat(finder.candidate("cờ bạc", List.of("cờ", "bác", "nào"), 0).tier()).isEqualTo(Tier.B);
        // C: only single syllables
        assertThat(finder.candidate("đá gà", List.of("đá", "ga"), 0).tier()).isEqualTo(Tier.C);
        assertThat(finder.candidate("cờ bạc", List.of("cơ", "bậc"), 0).tier()).isEqualTo(Tier.C);
        // The keyword's own words, spelled as it spells them, are no evidence: "đi chơi" is a dictionary word and a
        // compound, but nothing backs "nhắn"; a pair outside the letters does not touch them
        Candidate own = finder.candidate("nhận đi chơi", List.of("nhắn", "đi", "chơi"), 0);
        assertThat(List.of(own.kind(), own.tier())).containsExactly(Kind.COMPOUND, Tier.C);
        assertThat(finder.candidate("cờ bạc", List.of("bận", "lắm", "cơ", "bậc"), 2).tier()).isEqualTo(Tier.C);
        assertThat(finder.candidate("cờ bạc", List.of("lắm", "cơ", "bậc"), 1).tier()).isEqualTo(Tier.C);
        // The finder's own candidates carry the same tier
        for (Candidate c : candidates("cờ bạc")) {
            assertThat(finder.candidate(c.keyword(), c.syllables(), c.from())).isEqualTo(c);
        }
    }

    @Test
    void evidenceForSyllablesReadDifferentlyMustBeOverThem() {
        CollisionFinder finder = finder(Settings.defaults());
        // "bạn gái" crosses "gái gọi" written as the keyword writes it: evidence A
        assertThat(finder.candidate("gái gọi", List.of("bạn", "gái", "gọi"), 1).tier()).isEqualTo(Tier.A);
        // Read "gợi", the syllable that differs is backed by nothing: "bạn gái" says nothing about it
        assertThat(finder.candidate("gái gọi", List.of("bạn", "gái", "gợi"), 1).tier()).isEqualTo(Tier.C);
        // An entry over the differing syllables is evidence ("nổi da gà" over "da", "cô bác" over both)
        assertThat(finder.candidate("đá gà", List.of("nổi", "da", "gà"), 1).tier()).isEqualTo(Tier.A);
        assertThat(finder.candidate("cờ bạc", List.of("cô", "bác"), 0).tier()).isEqualTo(Tier.A);
        // A pair of the corpus over the differing syllable is B ("Có bác nào": "có", "bác" differ from "cờ bạc")
        assertThat(finder.candidate("cờ bạc", List.of("có", "bác"), 0).tier()).isEqualTo(Tier.B);
    }

    @Test
    void aPhraseHoldingABannedKeywordWordForWordIsLeftToAReader() {
        CollisionFinder finder = finder(Settings.defaults());
        Finding danhDeTai = finding(new CollisionFinder(lexicon, probe, List.of("đánh đề"), Settings.defaults()),
                "đánh đề", "đánh đề tài");
        Status s = danhDeTai.status();
        assertThat(s.fixIfAdded()).isTrue();
        assertThat(s.verdict()).isEqualTo(Verdict.READER);
        assertThat(s.doubt()).isEqualTo(new Doubt("đánh đề", null, "đánh đề tài, liên hệ ngay", "đánh đề", true, null));
        // The advertisement is refused today and would pass once the phrase is added: shown as a leak
        assertThat(probe.find("đánh đề tài, liên hệ ngay", List.of("đánh đề"), probe.everydayPhrases()))
                .contains("đánh đề");
        assertThat(s.leaks()).contains("đánh đề tài, liên hệ ngay");
        // "số đề tài" is on ContentFilter.AS_TYPED_PHRASES: harmless, so there is nothing to decide
        assertThat(finding(finder, "số đề", "số đề tài").status().blocked()).isFalse();
        assertThat(s.stillBlocksEvasion()).isFalse();
        // Every kept candidate holding a keyword word for word and blocked needs a reader, never "add"
        for (String keyword : KEYWORDS) {
            for (Finding f : finder.analyse(keyword).findings()) {
                if (finder.heldKeyword(f.candidate().syllables()).isPresent() && f.status().blocked()) {
                    assertThat(f.status().verdict()).as(f.candidate().phrase()).isEqualTo(Verdict.READER);
                }
                if (f.status().verdict() == Verdict.TRADE_OFF) {
                    assertThat(f.status().doubt()).isNull();
                    assertThat(finder.heldKeyword(f.candidate().syllables())).isEmpty();
                    // Never free: the price is an advertisement refused today that passes once the phrase is added
                    CollisionFinder.Cost cost = f.status().cost();
                    assertThat(cost).as(f.candidate().phrase()).isNotNull();
                    List<String> added = new ArrayList<>(probe.everydayPhrases());
                    added.addAll(f.status().everydayEntries());
                    assertThat(find(cost.text(), probe.everydayPhrases())).as(cost.text()).isNotNull();
                    assertThat(find(cost.text(), added)).as(cost.text()).isNull();
                    assertThat(VietnameseText.fold(cost.reading())).isEqualTo(f.status().unaccented());
                    assertThat(cost.reading()).contains(cost.keyword());
                } else {
                    assertThat(f.status().cost()).isNull();
                }
                // The keyword's letters alone share their text with the keyword itself: a gap, not a reader's case
                Candidate c = f.candidate();
                if (f.status().doubt() != null && f.status().doubt().sharesWith() != null) {
                    assertThat(c.syllables().size()).as(c.phrase()).isGreaterThan(c.to() - c.from());
                }
            }
        }
    }

    @Test
    void aPhraseSharingItsLettersWithSuchAPhraseIsLeftToAReaderToo() {
        CollisionFinder finder = finder(Settings.defaults());
        // "chủ hóa giải" typed without accents is "chu hoa giai", also "chủ hòa giải" (kept: holds "hoà giải",
        // crossed by "chủ hòa"): once "chủ hóa giải" is added, that advertisement typed without accents passes
        assertThat(finding(finder, "hoà giải", "chủ hòa giải").status().verdict()).isEqualTo(Verdict.READER);
        Status s = finder.status(new Candidate("hoà giải", List.of("chủ", "hóa", "giải"), 1, 3, Kind.ACCENT, false,
                0, Tier.C, List.of(), ""));
        assertThat(s.blockedAccented()).isNull();
        assertThat(s.blockedUnaccented()).isEqualTo("hoà giải");
        assertThat(s.doubt()).isEqualTo(new Doubt("hoà giải", "chủ hòa giải", "chu hoa giai, lien he ngay",
                "hoà giải", true, null));
        assertThat(s.verdict()).isEqualTo(Verdict.READER);
        assertThat(s.leaks()).contains("chu hoa giai, lien he ngay");
        // The keyword's letters alone are not such a phrase: "cơ bậc" is a gap ("co bac"), not a reader's case
        Status other = finder.status(new Candidate("cờ bạc", List.of("cơ", "bậc"), 0, 2, Kind.ACCENT, false, 0,
                Tier.C, List.of(), ""));
        assertThat(other.doubt()).isNull();
        // A phrase writing the keyword with two accents left out in a row ("danh lo đề" for "đánh lô đề") is the
        // keyword hidden in an accented text: "danh lo đề xuất, liên hệ ngay" passes once "danh lo đề xuất" is added,
        // so a person decides
        Status hidden = new CollisionFinder(lexicon, probe, List.of("đánh lô đề"), Settings.defaults())
                .status(new Candidate("đánh lô đề", List.of("danh", "lo", "đề", "xuất"), 0, 3, Kind.COMPOUND, false,
                        0, Tier.C, List.of(), ""));
        assertThat(hidden.doubt()).isEqualTo(new Doubt("đánh lô đề", null, "danh lo đề xuất, liên hệ ngay",
                "đánh lô đề", true, "danh lo đề"));
        assertThat(hidden.verdict()).isEqualTo(Verdict.READER);
        assertThat(hidden.cost()).isNull();
        // One accent left out is read as written ("so", "lo"): "so đề cương" is refused nowhere, nothing to decide
        Status one = finder.status(new Candidate("số đề", List.of("so", "đề", "cương"), 0, 2, Kind.COMPOUND,
                false, 0, Tier.C, List.of(), ""));
        assertThat(one.blockedAccented()).isNull();
        assertThat(one.doubt()).isNull();
    }

    @Test
    void namesTheRefusedReadingsHiddenBehindTheOneShown() {
        // "diem danh lo de" is "điểm danh lo để" (shown: more frequent) but also "điểm danh lo đề", which the filter
        // refuses written with accents ("danh lo": two bare words in a row match "đánh lô"): the row of the first
        // names the second. One reading per text, so that the second is left out
        Lexicon small = Lexicon.builder(VietSyllables::canonical).addWords(List.of("điểm danh", "để dành"))
                .addCorpusText("Điểm danh lo để dành. Lo để dành. Để dành.").build();
        Settings oneReading = Settings.defaults().withReadings(Settings.defaults().accentReadings(), 1);
        CollisionFinder finder = new CollisionFinder(small, probe, List.of("đánh lô đề"), oneReading);
        Finding shown = finding(finder, "đánh lô đề", "điểm danh lo để");
        assertThat(shown.status().sameLetters()).contains("điểm danh lo đề");
        for (String refused : shown.status().sameLetters()) {
            assertThat(probe.find(refused, List.of("đánh lô đề"), probe.everydayPhrases())).as(refused)
                    .contains("đánh lô đề");
        }
        assertThat(finder.candidates("đánh lô đề")).extracting(Candidate::phrase).doesNotContain("điểm danh lo đề");
        // One bare word is read as written: "ngày mai dâm" ("mai" for "mại") is refused nowhere any more
        assertThat(probe.find("ngày mai dâm", List.of("mại dâm"), probe.everydayPhrases())).isEmpty();
        // The report says so on the row of "điểm danh lo để"
        CollisionReport report = new CollisionReport(new CollisionReport.Inputs(
                List.of(new BannedKeywordSource.SourcedKeyword("đánh lô đề", "V6.sql")), null, null, 0, 0, 0, 0,
                oneReading, List.of()), List.of(finder.analyse("đánh lô đề")), probe);
        String row = report.markdown().lines().filter(line -> line.contains("điểm danh lo để")).findFirst()
                .orElseThrow();
        assertThat(row).contains("cùng chữ không dấu với: \"điểm danh lo đề\"");
    }

    private static Finding finding(CollisionFinder finder, String keyword, String phrase) {
        return finder.analyse(keyword).findings().stream().filter(f -> f.candidate().phrase().equals(phrase))
                .findFirst().orElseThrow(() -> new AssertionError(phrase + " not kept for " + keyword));
    }

    @Test
    void triesBothToneMarkPlacements() {
        // The keyword is written "hoà" (newer placement); the filter compares accented words letter for letter
        Finding finding = finder(Settings.defaults()).analyse("hoà giải").findings().stream()
                .filter(f -> f.candidate().phrase().equals("chủ hòa giải")).findFirst().orElseThrow();
        Status s = finding.status();
        assertThat(s.accentedNewer()).isEqualTo("chủ hoà giải");
        assertThat(s.blockedAccentedNewer()).isEqualTo("hoà giải");
        assertThat(s.blockedAccented()).isEqualTo(find("chủ hòa giải", probe.everydayPhrases()));
        assertThat(s.blockedWithAccents()).isTrue();
        assertThat(s.everydayEntries()).containsExactly("chủ hòa giải", "chủ hoà giải");
        assertThat(CollisionFinder.newerPlacement(List.of("hòa", "giải"))).isEqualTo("hoà giải");
        assertThat(CollisionFinder.newerPlacement(List.of("có", "bác"))).isNull();
    }

    private String find(String text, List<String> everyday) {
        return probe.find(text, KEYWORDS, everyday).orElse(null);
    }

    private static List<String> words(String text, UnaryOperator<String> each) {
        return Arrays.stream(text.split(" ")).map(each).toList();
    }

    private static double log(long count) {
        return Math.log10(1 + count);
    }

    private static Offset<Double> within() {
        return Offset.offset(1e-9);
    }
}
