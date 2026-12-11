package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.moderation.collisions.Lexicon.Match;
import com.sep490.vsa.feature.moderation.collisions.Lexicon.Stats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LexiconTest {

    private static final Path SAMPLE = Path.of("src/test/resources/moderation/collisions/lexicon-sample.txt");

    /** Stand-in for {@code VietSyllables::canonical}: lower case, NFC, the newer placement of three rimes moved back. */
    private static final Map<String, String> TRADITIONAL_PLACEMENT = Map.of(
            nfc("hoà"), nfc("hòa"), nfc("khoẻ"), nfc("khỏe"), nfc("thuỷ"), nfc("thủy"));

    private static String canonical(String syllable) {
        String lower = nfc(syllable).toLowerCase(Locale.ROOT);
        return TRADITIONAL_PLACEMENT.getOrDefault(lower, lower);
    }

    private static Lexicon sample() throws IOException {
        return Lexicon.builder(LexiconTest::canonical).addWordList(SAMPLE).build();
    }

    // ---------------------------------------------------------------- word lists

    @Test
    void readsTheSampleWordList() throws IOException {
        Lexicon lexicon = sample();

        assertThat(lexicon.entries()).containsExactlyInAnyOrderElementsOf(entries(
                "bổ sung", "bạn gái", "bạn", "bàn", "bán", "bàn bạc", "con gái", "gọi điện", "đám cưới", "đám giỗ",
                "đàm phán", "mưa dầm", "mưa dầm dề", "dầm dề", "đăm đắm", "khách sạn", "phở bò", "bao nhiêu",
                "bao giờ", "cái gì", "hòa bình", "khỏe mạnh", "thủy điện", "ô tô", "hà nội", "có", "có đi có lại",
                "có thể", "cô bác", "bác sĩ", "ngày mai", "mai mốt", "nhà thờ", "xin chào", "cảm ơn",
                "ăn cây nào rào cây nấy", "lo lắng", "internet", "bánh mì", "tiếng nhật", "du học sinh",
                "thẻ cư trú", "trường học", "đi chợ", "nào", "biết"));
        assertThat(lexicon.entries()).isSortedAccordingTo(Comparator.comparing(entry -> String.join(" ", entry)));
        assertThat(lexicon.entries()).allSatisfy(entry -> assertThat(entry).allSatisfy(syllable -> {
            assertThat(Normalizer.isNormalized(syllable, Normalizer.Form.NFC)).as(syllable).isTrue();
            assertThat(syllable).isEqualTo(syllable.toLowerCase(Locale.ROOT));
        }));
        assertThat(lexicon.entryCount()).isEqualTo(46);
        assertThat(lexicon.maxEntryLength()).isEqualTo(6);
        // skipped: 7 syllables, "covid-19", "123", "xin chào!", "...", Japanese; duplicates: "cái_gì", "hoà bình",
        // "khỏe mạnh" (after "khoẻ mạnh"), "ô tô" (after "ô-tô"), a second "bạn gái"
        assertThat(lexicon.stats()).isEqualTo(new Stats(46, 6, 5));
        // the BOM line, the TAB columns, the comment, the line that starts with a TAB
        assertThat(lexicon.isEntry(entry("bổ sung"))).isTrue();
        assertThat(lexicon.isEntry(entry("khách sạn"))).isTrue();
        assertThat(lexicon.isEntry(entry("phở bò"))).isTrue();
        assertThat(lexicon.isEntry(entry("danh từ"))).isFalse();
        assertThat(lexicon.isEntry(entry("hotel"))).isFalse();
        assertThat(lexicon.isEntry(entry("không phải mục"))).isFalse();
        assertThat(lexicon.isEntry(entry("cột thừa"))).isFalse();
        assertThat(lexicon.isEntry(entry("một hai ba bốn năm sáu bảy"))).isFalse();
        assertThat(lexicon.isEntry(List.of("ありがとう"))).isFalse();
    }

    @Test
    void readsBomCrlfLoneCrAndBadBytes(@TempDir Path dir) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        bytes.writeBytes("bổ sung\r\nđám cưới\rmưa dầm\nx".getBytes(StandardCharsets.UTF_8));
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xFE});
        bytes.writeBytes("y\r\n\r\ncái gì".getBytes(StandardCharsets.UTF_8));
        Path file = dir.resolve("words.txt");
        Files.write(file, bytes.toByteArray());

        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical).addWordList(file).build();

        assertThat(lexicon.entries()).containsExactlyInAnyOrderElementsOf(
                entries("bổ sung", "đám cưới", "mưa dầm", "cái gì"));
        assertThat(lexicon.stats()).isEqualTo(new Stats(4, 1, 0));
    }

    @Test
    void addWordsReadsEachLikeALineOfAWordList() {
        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical)
                .addWords(List.of("Bạn gái\tdanh từ", "# chú thích", "", "ô-tô", "ô tô", "đàm_phán", "hai\ndòng",
                        "xin chào!", "  khoẻ  mạnh  "))
                .build();

        assertThat(lexicon.entries()).containsExactlyInAnyOrderElementsOf(
                entries("bạn gái", "ô tô", "đàm phán", "hai", "dòng", "khỏe mạnh"));
        assertThat(lexicon.stats()).isEqualTo(new Stats(6, 1, 1));
    }

    @Test
    void aSyllableTheCanonicaliserRejectsIsKeptAsWritten() {
        Lexicon lexicon = Lexicon.builder(syllable -> {
                    if (syllable.equals("online")) {
                        throw new IllegalArgumentException("not a Vietnamese syllable");
                    }
                    return syllable.equals("wifi") ? null : canonical(syllable);
                })
                .addWords(List.of("Online", "wifi", "hoà bình"))
                .addCorpusText("Dùng wifi để học online")
                .build();

        assertThat(lexicon.entries()).containsExactlyInAnyOrderElementsOf(entries("hòa bình", "online", "wifi"));
        assertThat(lexicon.count("ONLINE")).isEqualTo(1);
        assertThat(lexicon.count("wifi", "để")).isEqualTo(1);
    }

    @Test
    void isEntryCanonicalisesItsInput() throws IOException {
        Lexicon lexicon = sample();

        assertThat(List.of(
                List.of("hòa", "bình"), List.of("hoà", "bình"), List.of("HOÀ", "BÌNH"), List.of("Hoà", "Bình"),
                List.of(nfd("hoà"), nfd("bình")), List.of(nfd("HÒA"), "bình"),
                List.of("khoẻ", "mạnh"), List.of("khỏe", "mạnh"), List.of("thủy", "điện"), List.of("Thuỷ", "Điện"),
                List.of("mưa", "dầm"), List.of(nfd("mưa"), nfd("dầm")), List.of("Hà", "Nội"), List.of("HÀ", "NỘI"),
                List.of("ô", "tô"), List.of("có")))
                .allSatisfy(syllables -> assertThat(lexicon.isEntry(syllables)).as("%s", syllables).isTrue());
        assertThat(List.of(
                List.of("hoa", "binh"), List.of("hòa"), List.of("bình", "hòa"), List.of("mua", "dam"),
                List.of("mưa", "dầm", "dề", "dề"), List.<String>of()))
                .allSatisfy(syllables -> assertThat(lexicon.isEntry(syllables)).as("%s", syllables).isFalse());
    }

    // ---------------------------------------------------------------- accent-insensitive search

    @Test
    void findsEntriesHoldingOneFoldedSyllable() throws IOException {
        Lexicon lexicon = sample();

        assertThat(lexicon.entriesWithFolded(run("dam"))).containsExactlyElementsOf(entries(
                "dầm dề", "mưa dầm", "mưa dầm dề", "đàm phán", "đám cưới", "đám giỗ", "đăm đắm"));
        assertThat(lexicon.entriesWithFoldedAt(run("dam"))).containsExactly(
                at("dầm dề", 0), at("mưa dầm", 1), at("mưa dầm dề", 1), at("đàm phán", 0), at("đám cưới", 0),
                at("đám giỗ", 0), at("đăm đắm", 0), at("đăm đắm", 1));
        assertThat(lexicon.entriesWithFolded(run("ban"))).containsExactlyElementsOf(
                entries("bàn", "bàn bạc", "bán", "bạn", "bạn gái"));
        assertThat(lexicon.entriesWithFolded(run("co"))).containsExactlyElementsOf(
                entries("có", "có thể", "có đi có lại", "cô bác"));
        assertThat(lexicon.entriesWithFoldedAt(run("co"))).containsExactly(
                at("có", 0), at("có thể", 0), at("có đi có lại", 0), at("có đi có lại", 2), at("cô bác", 0));
        assertThat(lexicon.entriesWithFoldedAt(run("mai"))).containsExactly(at("mai mốt", 0), at("ngày mai", 1));
        assertThat(lexicon.entriesWithFoldedAt(run("cay"))).containsExactly(
                at("ăn cây nào rào cây nấy", 1), at("ăn cây nào rào cây nấy", 4));
    }

    @Test
    void findsAFoldedRunAtTheStartInTheMiddleAndAtTheEnd() throws IOException {
        Lexicon lexicon = sample();

        assertThat(lexicon.entriesWithFoldedAt(run("co di"))).containsExactly(at("có đi có lại", 0));
        assertThat(lexicon.entriesWithFoldedAt(run("di co"))).containsExactly(at("có đi có lại", 1));
        assertThat(lexicon.entriesWithFoldedAt(run("co lai"))).containsExactly(at("có đi có lại", 2));
        assertThat(lexicon.entriesWithFoldedAt(run("mua dam"))).containsExactly(at("mưa dầm", 0), at("mưa dầm dề", 0));
        assertThat(lexicon.entriesWithFoldedAt(run("dam de"))).containsExactly(at("dầm dề", 0), at("mưa dầm dề", 1));
        assertThat(lexicon.entriesWithFoldedAt(run("dam cuoi"))).containsExactly(at("đám cưới", 0));
        assertThat(lexicon.entriesWithFoldedAt(run("dam dam"))).containsExactly(at("đăm đắm", 0));
        assertThat(lexicon.entriesWithFoldedAt(run("cay nao rao"))).containsExactly(at("ăn cây nào rào cây nấy", 1));
        assertThat(lexicon.entriesWithFoldedAt(run("an cay nao rao cay nay")))
                .containsExactly(at("ăn cây nào rào cây nấy", 0));
        assertThat(lexicon.entriesWithFolded(run("dam cuoi"))).containsExactlyElementsOf(entries("đám cưới"));
    }

    @Test
    void findsNothingForRunsNoEntryHolds() throws IOException {
        Lexicon lexicon = sample();

        assertThat(lexicon.entriesWithFolded(run("xyz"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(run("gai goi"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(run("phan dam"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(run("dam phan xyz"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(run("cay nay an"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(run("co di co lai co di co"))).isEmpty();
        assertThat(lexicon.entriesWithFoldedAt(run("an cay nao rao cay nay nay"))).isEmpty();
        assertThat(lexicon.entriesWithFolded(List.of())).isEmpty();
        assertThat(lexicon.entriesWithFoldedAt(List.of())).isEmpty();
    }

    @Test
    void foldsARunGivenWithAccentsOrCapitals() throws IOException {
        Lexicon lexicon = sample();

        assertThat(lexicon.entriesWithFolded(List.of("ĐÁM"))).isEqualTo(lexicon.entriesWithFolded(run("dam")));
        assertThat(lexicon.entriesWithFoldedAt(List.of("Đàm", nfd("PHÁN")))).containsExactly(at("đàm phán", 0));
    }

    @Test
    void isImmutable() throws IOException {
        Lexicon.Builder builder = Lexicon.builder(LexiconTest::canonical).addWordList(SAMPLE).addCorpusText("có thể");
        Lexicon first = builder.build();
        builder.addWords(List.of("đám ma")).addCorpusText("có thể có");
        Lexicon second = builder.build();

        assertThat(first.entryCount()).isEqualTo(46);
        assertThat(first.count("có")).isEqualTo(1);
        assertThat(first.totalSyllables()).isEqualTo(2);
        assertThat(first.stats()).isEqualTo(new Stats(46, 6, 5));
        assertThat(second.entryCount()).isEqualTo(47);
        assertThat(second.count("có")).isEqualTo(3);
        assertThatThrownBy(() -> first.entries().add(List.of("x"))).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.entries().get(0).add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.entriesWithFolded(run("dam")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.entriesWithFoldedAt(run("dam")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.entriesWithFoldedAt(run("dam")).get(0).entry().add("x"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // ---------------------------------------------------------------- corpus counts

    @Test
    void countsSyllablesAndPairsOfVietnameseLinesOnly() {
        String text = String.join("\n",
                "The quick brown fox and the lazy dog.",
                "Có thể có  bác   nào biết, có thể không.",
                "Năm 2026 có lễ hội.",
                "CÓ THỂ",
                nfd("có thể"),
                "hoà bình và hòa bình",
                "có\tthể",
                "có",
                "thể",
                "Müller und Söhne, naïve");
        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical)
                .addWords(List.of("đám cưới"))
                .addCorpusText(text)
                .build();

        assertThat(lexicon.count("có")).isEqualTo(8);
        assertThat(lexicon.count("thể")).isEqualTo(6);
        assertThat(lexicon.count("Có")).isEqualTo(8);
        assertThat(lexicon.count(nfd("có"))).isEqualTo(8);
        assertThat(lexicon.count("có", "thể")).isEqualTo(5);
        assertThat(lexicon.count("CÓ", nfd("THỂ"))).isEqualTo(5);
        // line ends break pairs ("có\tthể" / "có", "có" / "thể"), several spaces do not
        assertThat(lexicon.count("thể", "có")).isEqualTo(1);
        assertThat(lexicon.count("có", "bác")).isEqualTo(1);
        assertThat(lexicon.count("bác", "nào")).isEqualTo(1);
        // punctuation and digits break pairs
        assertThat(lexicon.count("biết", "có")).isZero();
        assertThat(lexicon.count("thể", "không")).isEqualTo(1);
        assertThat(lexicon.count("năm", "có")).isZero();
        assertThat(lexicon.count("có", "lễ")).isEqualTo(1);
        // both placements count as one syllable
        assertThat(lexicon.count("hòa")).isEqualTo(2);
        assertThat(lexicon.count("hoà")).isEqualTo(2);
        assertThat(lexicon.count("HOÀ")).isEqualTo(2);
        assertThat(lexicon.count("hoà", "bình")).isEqualTo(2);
        assertThat(lexicon.count("bình", "và")).isEqualTo(1);
        assertThat(lexicon.count("và", "hòa")).isEqualTo(1);
        // lines without a Vietnamese letter are not read
        assertThat(lexicon.count("the")).isZero();
        assertThat(lexicon.count("quick")).isZero();
        assertThat(lexicon.count("müller")).isZero();
        assertThat(lexicon.count("naïve")).isZero();
        assertThat(lexicon.totalSyllables()).isEqualTo(26);

        assertThat(lexicon.known("bình")).isTrue();
        assertThat(lexicon.known("HOÀ")).isTrue();
        assertThat(lexicon.known("đám")).isTrue();
        assertThat(lexicon.known("Cưới")).isTrue();
        assertThat(lexicon.known("quick")).isFalse();
        assertThat(lexicon.known("xyz")).isFalse();
        assertThat(lexicon.known("cuoi")).isFalse();
    }

    @Test
    void otherScriptsBreakPairsAndSpacesOfAnyKindKeepThem() {
        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical)
                .addCorpusText("Cảm ơn ありがとう bạn\r\nĐi ngay\r\nありがとう\rcó thể có thể")
                .build();

        assertThat(lexicon.count("cảm", "ơn")).isEqualTo(1);
        assertThat(lexicon.count("ơn", "bạn")).isZero();
        assertThat(lexicon.count("ありがとう")).isZero();
        assertThat(lexicon.count("đi", "ngay")).isEqualTo(1);
        assertThat(lexicon.count("ngay")).isEqualTo(1);
        assertThat(lexicon.count("có", "thể")).isEqualTo(2);
        assertThat(lexicon.count("thể", "có")).isZero();
        assertThat(lexicon.totalSyllables()).isEqualTo(9);
        assertThat(lexicon.known("ありがとう")).isFalse();
    }

    /**
     * Real Vietnamese prose: the frozen copy of the assistant's knowledge-base text (never the assistant team's own
     * snapshot, which they refresh). The counts are checked against a plain search of the same text.
     */
    @Test
    void countsTheFrozenKnowledgeBaseText() throws IOException {
        String text = FrozenInputs.kbText();

        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical).addCorpusText(text).build();

        // every line holding these words has a Vietnamese letter, so the lexicon counts each one the search finds
        assertThat(lexicon.count("có")).isEqualTo(occurrences(text, "có")).isGreaterThan(50);
        assertThat(lexicon.count("và")).isEqualTo(occurrences(text, "và")).isGreaterThan(50);
        assertThat(lexicon.count("có", "thể")).isEqualTo(occurrences(text, "có\\h+thể")).isGreaterThan(5);
        assertThat(lexicon.count("nhật", "bản")).isEqualTo(occurrences(text, "nhật\\h+bản")).isGreaterThan(5);
        // "media" stands only in the image paths ("/media/guide/…jpg"), lines without a Vietnamese letter
        assertThat(occurrences(text, "media")).isGreaterThan(10);
        assertThat(lexicon.count("media")).isZero();
        assertThat(lexicon.totalSyllables()).isGreaterThan(10_000);
        assertThat(lexicon.entryCount()).isZero();
        assertThat(lexicon.maxEntryLength()).isZero();
    }

    /** Whole-word matches of the regex {@code words} in the text, any case: a count made without the lexicon. */
    private static long occurrences(String text, String words) {
        return Pattern.compile("(?<![\\p{L}\\p{M}])" + words + "(?![\\p{L}\\p{M}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(nfc(text)).results().count();
    }

    // ---------------------------------------------------------------- speed

    @Test
    void buildsAndSearchesALargeListQuickly(@TempDir Path dir) throws IOException {
        List<String> pool = syntheticSyllables();
        Random random = new Random(20261209L);
        Set<String> lines = new LinkedHashSet<>();
        while (lines.size() < 80_000) {
            int length = 1 + random.nextInt(4);
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < length; i++) {
                line.append(i == 0 ? "" : " ").append(pool.get(random.nextInt(pool.size())));
            }
            lines.add(line.toString());
        }
        Path file = dir.resolve("synthetic.txt");
        Files.write(file, lines, StandardCharsets.UTF_8);

        long started = System.nanoTime();
        Lexicon lexicon = Lexicon.builder(LexiconTest::canonical).addWordList(file).build();
        long buildMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(lexicon.entryCount()).isEqualTo(80_000);
        assertThat(buildMillis).as("ms to build 80,000 entries").isLessThan(3_000);

        List<List<String>> runs = new ArrayList<>();
        for (int i = 0; i < 100_000; i++) {
            List<String> entry = lexicon.entries().get(random.nextInt(lexicon.entryCount()));
            int from = random.nextInt(entry.size());
            runs.add(i % 2 == 0 || from == entry.size() - 1
                    ? List.of(VietnameseText.fold(entry.get(from)))
                    : List.of(VietnameseText.fold(entry.get(from)), VietnameseText.fold(entry.get(from + 1))));
        }
        started = System.nanoTime();
        long found = 0;
        for (List<String> run : runs) {
            found += lexicon.entriesWithFolded(run).size();
        }
        long lookupMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(found).as("every run comes from an entry").isGreaterThanOrEqualTo(100_000);
        assertThat(lookupMillis).as("ms for 100,000 lookups").isLessThan(2_000);

        started = System.nanoTime();
        long matches = 0;
        for (List<String> run : runs) {
            matches += lexicon.entriesWithFoldedAt(run).size();
        }
        long positionMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(matches).isGreaterThanOrEqualTo(found);
        assertThat(positionMillis).as("ms for 100,000 lookups with positions").isLessThan(2_000);
    }

    /** About 16,000 Vietnamese-looking syllables: onsets × vowels with each tone × endings. */
    private static List<String> syntheticSyllables() {
        String[] onsets = {"", "b", "c", "ch", "d", "đ", "g", "h", "k", "kh", "l", "m", "n", "ng", "nh", "ph", "s",
                "t", "th", "tr", "v", "x"};
        String[] tones = {"", "̀", "́", "̉", "̃", "̣"};
        String[] endings = {"", "c", "m", "n", "ng", "nh", "p", "t", "i", "u"};
        List<String> syllables = new ArrayList<>();
        for (String onset : onsets) {
            for (char vowel : "aăâeêioôơuưy".toCharArray()) {
                for (String tone : tones) {
                    for (String ending : endings) {
                        syllables.add(nfc(onset + vowel + tone + ending));
                    }
                }
            }
        }
        return syllables;
    }

    // ---------------------------------------------------------------- helpers

    private static List<String> entry(String text) {
        return List.of(nfc(text).split(" "));
    }

    private static List<List<String>> entries(String... texts) {
        return Arrays.stream(texts).map(LexiconTest::entry).toList();
    }

    private static Match at(String entry, int from) {
        return new Match(entry(entry), from);
    }

    private static List<String> run(String folded) {
        return List.of(folded.split(" "));
    }

    private static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static String nfd(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD);
    }
}
