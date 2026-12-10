package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.KeywordCollisionReport;
import com.sep490.vsa.feature.moderation.KeywordCollisionReport.Material;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Candidate;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Status;
import com.sep490.vsa.feature.moderation.collisions.CollisionFinder.Tier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Independent review of the keyword collision finder (part E). Each test is a concrete scenario that passes when the
 * tool is right; the ones failing today are the findings of the review.
 */
class CollisionReviewTest {

    private static final Path ORACLE_WORDS = Path.of("src/test/resources/moderation/collisions/oracle-words.txt");

    private static FilterProbe probe;
    private static List<String> keywords;
    private static CollisionFinder finder;
    private static Material material;

    /**
     * Frozen inputs ({@link FrozenInputs}), the everyday list included: the outcome cannot change with a commit to the
     * repository's documents or to {@code ContentFilter.EVERYDAY_PHRASES}.
     */
    @BeforeAll
    static void load(@TempDir Path dir) throws IOException {
        probe = FrozenInputs.probe();
        material = KeywordCollisionReport.material(FrozenInputs.options(dir, ORACLE_WORDS, null, dir), probe);
        keywords = material.keywordTexts();
        finder = new CollisionFinder(material.lexicon(), probe, keywords, material.inputs().settings());
    }

    private static Candidate candidate(String keyword, String phrase) {
        return finder.candidates(keyword).stream()
                .filter(c -> c.phrase().equals(phrase))
                .findFirst()
                .orElseThrow(() -> new AssertionError(phrase + " is no longer a candidate of " + keyword));
    }

    // ------------------------------------------------------------ verdict "thêm được"

    /**
     * The worst bug the brief names: a row the report offers as safe to add (fix_if_added and still_blocks_evasion
     * both true, with a ready-to-paste entry) lets an advertisement through that the current list refuses. The first
     * rows hold the keyword word for word ("cô gái điếm" is a prostitute); the last ones are a nonsense reading whose
     * text without accents is the advertisement typed without accents ("em gai goi gia re" = "em gái gọi giá rẻ").
     */
    @ParameterizedTest(name = "{1}  ->  {2}")
    @CsvSource(delimiter = '|', textBlock = """
            gái điếm           | cô gái điếm              | Có cô gái điếm phục vụ tận nơi
            gái làng chơi      | cô gái làng chơi         | Cần cô gái làng chơi phục vụ tận nơi
            việc nhẹ lương cao | công việc nhẹ lương cao  | Tuyển công việc nhẹ lương cao cho du học sinh
            nổ hũ đổi thưởng   | bùng nổ hũ đổi thưởng    | Bùng nổ hũ đổi thưởng, nạp 50k tặng 100k
            gái gọi giá rẻ     | em gái gợi giá rẻ        | em gai goi gia re phuc vu tan noi
            gái gọi cao cấp    | chị gái gợi cao cấp      | chi gai goi cao cap lien he ngay
            việc nhẹ lương cao | công việc nhé lương cáo  | tuyen cong viec nhe luong cao cho du hoc sinh
            """)
    void aRowMarkedSafeToAddNeverLetsTheAdvertisementThrough(String keyword, String phrase, String ad) {
        Status status = finder.status(candidate(keyword, phrase));
        List<String> everyday = probe.everydayPhrases();
        assertThat(probe.find(ad, keywords, everyday)).as("the filter refuses the advertisement today").isPresent();

        List<String> extended = new ArrayList<>(everyday);
        extended.add(status.accented());
        if (status.accentedNewer() != null) {
            extended.add(status.accentedNewer());
        }
        boolean adPassesOnceAdded = probe.find(ad, keywords, extended).isEmpty();
        boolean reportedSafe = Boolean.TRUE.equals(status.fixIfAdded())
                && Boolean.TRUE.equals(status.stillBlocksEvasion());

        assertThat(reportedSafe && adPassesOnceAdded)
                .as("report says \"%s\" is safe to add (leaks %s), but once added \"%s\" passes",
                        phrase, status.leaks(), ad)
                .isFalse();
    }

    /**
     * Tier A ("a dictionary entry covers or crosses the keyword's letters") is given on the strength of an entry over
     * syllables spelled exactly as the keyword, so a reading whose re-accented syllables have no support at all
     * ("nhé", "cáo", "gợi", "chối") comes first in sections 1 and 2. 81 addable tier-A rows of the fixture report are
     * like this.
     */
    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '|', textBlock = """
            việc nhẹ lương cao | công việc nhé lương cáo
            gái gọi giá rẻ     | em gái gợi giá rẻ
            gái làng chơi      | cô gái làng chối
            """)
    void tierANeedsAnEntryOverASyllableThatIsReadDifferently(String keyword, String phrase) {
        assertThat(candidate(keyword, phrase).tier()).isNotEqualTo(Tier.A);
    }

    /**
     * Shows why the crossing rule cannot be the safety net for the rows above: "bạn gái gọi" (on the everyday list,
     * "gọi" the verb) and "cô gái điếm" (the keyword itself) have the same shape, a kinship compound crossing the
     * keyword's first word. Passes today; it documents the limit of {@code uncrossedKeyword}.
     */
    @Test
    void crossingRuleCannotTellAnAcceptedPhraseFromAnAdvertisement() {
        assertThat(finder.uncrossedKeyword(List.of("bạn", "gái", "gọi"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("cô", "gái", "điếm"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("bùng", "nổ", "hũ", "đổi", "thưởng"))).isEmpty();
        assertThat(finder.uncrossedKeyword(List.of("nhắn", "đi", "khách"))).isPresent();
    }

    // ------------------------------------------------------------ oracle with a larger dictionary

    /**
     * The oracle's 445 entries hold every compound the everyday phrases need and few competitors. Padded with the
     * word pairs that occur at least twice in the frozen knowledge-base text (real Vietnamese prose, a fixed test
     * resource), the finder must still find what it finds with the fixture alone. Today "gái bao nhiêu" and
     * "trai bao nhiêu" drop out of the top 30 (with the docs/ pairs added too, also "da gà", "gái bao giờ", "trai bao
     * giờ").
     */
    @Test
    void oracleRecallHoldsWhenTheDictionaryGrows(@TempDir Path dir) throws IOException {
        TreeMap<String, Integer> pairs = new TreeMap<>();
        for (String line : FrozenInputs.kbText().split("\n")) {
            String previous = null;
            for (String word : line.split("[^\\p{L}\\p{M}]+")) {
                String w = word.toLowerCase(Locale.ROOT);
                if (w.length() < 2 || !VietSyllables.isValid(w)) {
                    previous = null;
                    continue;
                }
                String syllable = VietSyllables.canonical(w);
                if (previous != null) {
                    pairs.merge(previous + " " + syllable, 1, Integer::sum);
                }
                previous = syllable;
            }
        }
        List<String> lines = new ArrayList<>(Files.readAllLines(ORACLE_WORDS, StandardCharsets.UTF_8));
        pairs.forEach((pair, count) -> {
            if (count >= 2) {
                lines.add(pair);
            }
        });
        Path padded = dir.resolve("padded.txt");
        Files.write(padded, lines, StandardCharsets.UTF_8);

        Material big = KeywordCollisionReport.material(
                FrozenInputs.options(dir.resolve("migrations"), padded, null, dir), probe);
        assertThat(big.inputs().dictionaryStats().entries()).isGreaterThan(1500);
        CollisionFinder bigFinder = new CollisionFinder(big.lexicon(), probe, big.keywordTexts(), big.inputs().settings());
        List<Candidate> small = new ArrayList<>();
        List<Candidate> large = new ArrayList<>();
        for (String keyword : keywords) {
            small.addAll(finder.candidates(keyword));
            large.addAll(bigFinder.candidates(keyword));
        }
        List<String> lost = new ArrayList<>();
        for (String phrase : probe.everydayPhrases()) {
            if (match(phrase, small).isPresent() && match(phrase, large).isEmpty()) {
                lost.add(phrase);
            }
        }
        assertThat(lost).as("everyday phrases found with the fixture but lost with a larger dictionary").isEmpty();
    }

    /** The oracle test's rule: a candidate is a run of the phrase holding the keyword, or holds the phrase. */
    private static Optional<Candidate> match(String phrase, List<Candidate> candidates) {
        UnaryOperator<String> key = VietSyllables::canonical;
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

    // ------------------------------------------------------------ inputs

    /**
     * Flyway refuses two migrations of one version (the repo has two V28). Decision (orchestrator): the tool does not
     * stop; it reads both in name order and reports the conflict loudly through {@code versionConflicts}.
     */
    @Test
    void twoMigrationsWithOneVersionAreReportedAndStillRead(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("V28__assistant.sql"),
                "CREATE TABLE t (id INT);\nINSERT INTO banned_keywords (keyword) VALUES ('a b');\n");
        Files.writeString(dir.resolve("V28__more_keywords.sql"),
                "INSERT INTO banned_keywords (keyword) VALUES ('x y');\n");
        assertThat(BannedKeywordSource.versionConflicts(dir))
                .containsExactly("V28: V28__assistant.sql, V28__more_keywords.sql — Flyway sẽ từ chối chạy");
        assertThat(BannedKeywordSource.fromMigrations(dir)).containsExactly(
                new BannedKeywordSource.SourcedKeyword("a b", "V28__assistant.sql"),
                new BannedKeywordSource.SourcedKeyword("x y", "V28__more_keywords.sql"));
    }

    /** A keyword written inside a stored procedure is silently skipped instead of making the tool stop. */
    @Test
    void anInsertTheReaderCannotPlaceStopsTheTool() {
        String sql = "DELIMITER //\nCREATE PROCEDURE add_kw() BEGIN\n"
                + "  INSERT INTO banned_keywords (keyword) VALUES ('kèo mới');\nEND //\nDELIMITER ;\nCALL add_kw();\n";
        assertThatThrownBy(() -> SqlStrings.rowChanges(sql, "banned_keywords", "keyword"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** An unterminated string is read to the end of the file instead of being refused. */
    @Test
    void anUnterminatedStringIsRefused() {
        assertThatThrownBy(() -> SqlStrings.insertedRows(
                "INSERT INTO banned_keywords (keyword) VALUES ('a);\n", "banned_keywords"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sqlEdgeCasesAreReadAsMysqlDoes() {
        String t = "banned_keywords";
        assertThat(SqlStrings.insertedRows("INSERT INTO banned_keywords (keyword) VALUES ('a);b'), ('c');", t))
                .containsExactly(List.of("a);b"), List.of("c"));
        assertThat(SqlStrings.insertedRows(
                "INSERT INTO banned_keywords (keyword) VALUES ('c\\'d'), ('e''f'), ('g\\\\'), ('h\\nx');", t))
                .containsExactly(List.of("c'd"), List.of("e'f"), List.of("g\\"), List.of("h\nx"));
        assertThat(SqlStrings.insertedRows("INSERT INTO banned_keywords (keyword) VALUES ('a'), /* ('b'), */ ('c')"
                + " -- ('d'),\n , ('e') # ('f')\n;", t))
                .containsExactly(List.of("a"), List.of("c"), List.of("e"));
        assertThat(SqlStrings.insertedRows("INSERT INTO `asvsj`.`banned_keywords` (`keyword`) VALUES (\"a'b\");", t))
                .containsExactly(List.of("a'b"));
        assertThat(SqlStrings.insertedRows("INSERT INTO banned_keywords (keyword) VALUES (X'C3A0'), (_utf8mb4'c');", t))
                .containsExactly(List.of("à"), List.of("c"));
        assertThatThrownBy(() -> SqlStrings.rowChanges(
                "DELETE FROM banned_keywords WHERE keyword LIKE 'a%';", t, "keyword"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SqlStrings.rowChanges(
                "UPDATE banned_keywords SET keyword = 'b' WHERE keyword = 'a';", t, "keyword"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void migrationVersionsCompareAsFlywayDoes() {
        assertThat(BannedKeywordSource.compareVersions(BannedKeywordSource.version("V26_1__x.sql").orElseThrow(),
                BannedKeywordSource.version("V26__y.sql").orElseThrow())).isPositive();
        assertThat(BannedKeywordSource.compareVersions(BannedKeywordSource.version("V26_1__x.sql").orElseThrow(),
                BannedKeywordSource.version("V27__y.sql").orElseThrow())).isNegative();
        assertThat(BannedKeywordSource.compareVersions(BannedKeywordSource.version("V10__x.sql").orElseThrow(),
                BannedKeywordSource.version("V9__y.sql").orElseThrow())).isPositive();
        assertThat(BannedKeywordSource.version("R__repeatable.sql")).isEmpty();
    }

    @Test
    void corpusExtractionKeepsVisibleTextOnly() {
        assertThat(CorpusSources.jsonStrings("{\"k\":\"a\\\"b\",\"e\":\"\\ud83d\\ude00x\",\"u\":\"\\u0110\\u1ED9\"}"))
                .contains("a\"b", "😀x", "Độ");
        String html = CorpusSources.htmlText("<p title='Tiêu đề'>Xin <b>chào</b>&nbsp;bạn &#7899;"
                + "<script>var s='không'</script><!-- 'ẩn' --></p>");
        assertThat(html).contains("Tiêu đề", "chào", "ớ").doesNotContain("không", "ẩn");
    }

    // ------------------------------------------------------------ phonology

    @ParameterizedTest
    @ValueSource(strings = {"xoong", "soóc", "thuở", "huơ", "khuếch", "huỳnh", "ngoặc", "hươu", "khuỷu", "khuya",
            "ngoèo", "gìn", "giữa", "quốc", "quạ", "quỳnh", "kỳ", "ghế", "nghiêng", "boong", "uỵch", "buýt", "ỉa",
            "ĐƯỜNG", "Hoà", "khoẻ", "thuỷ"})
    void realSyllablesAreValidInEveryForm(String syllable) {
        String nfd = Normalizer.normalize(syllable, Normalizer.Form.NFD);
        assertThat(VietSyllables.isValid(syllable)).isTrue();
        assertThat(VietSyllables.isValid(nfd)).isTrue();
        assertThat(VietSyllables.canonical(nfd)).isEqualTo(VietSyllables.canonical(syllable));
        assertThat(VietSyllables.spellings(VietSyllables.fold(syllable)))
                .contains(VietSyllables.canonical(syllable));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ka", "ko", "ce", "ci", "ngi", "nge", "gha", "ngha", "qa", "gii", "bac", "bàc", "bảt",
            "hòan", "gía", "qúa", "coa", "cuy", "bơc", "bơng", "đy"})
    void impossibleSyllablesAreRefused(String syllable) {
        assertThat(VietSyllables.isValid(syllable)).isFalse();
    }

    @Test
    void stopCodasTakeOnlySacOrNang() {
        assertThat(VietSyllables.spellings("quoc")).containsExactlyInAnyOrder("quốc", "quộc");
        assertThat(VietSyllables.spellings("khuech")).containsExactlyInAnyOrder("khuếch", "khuệch");
    }

    /** Low: interjections and the open rime "ươ" ("hươ tay") are refused, so such readings are never offered. */
    @ParameterizedTest
    @ValueSource(strings = {"hươ", "ừm", "hừm"})
    void interjectionsAndRareRimesAreValid(String syllable) {
        assertThat(VietSyllables.isValid(syllable)).isTrue();
    }

    // ------------------------------------------------------------ report

    @Test
    void csvFieldsAreQuotedAsRfc4180() {
        assertThat(CollisionReport.csvField("a,b")).isEqualTo("\"a,b\"");
        assertThat(CollisionReport.csvField("x\"y")).isEqualTo("\"x\"\"y\"");
        assertThat(CollisionReport.csvField("dòng\nhai")).isEqualTo("\"dòng\nhai\"");
        assertThat(CollisionReport.csvField("a|b")).isEqualTo("a|b");
    }

    /**
     * Sanity: the probe the review uses sees the frozen copy of the shipped list, exactly as frozen, so the scenarios
     * above test the real filter's matching on inputs a commit cannot change.
     */
    @Test
    void probeUsesTheFrozenEverydayList() {
        assertThat(probe.everydayPhrases()).containsExactlyElementsOf(FrozenInputs.everydayPhrases());
        assertThat(Set.copyOf(probe.everydayPhrases())).contains("có bác nào", "bạn gái gọi");
        assertThat(keywords).contains("gái điếm", "việc nhẹ lương cao", "gái gọi giá rẻ");
    }
}
