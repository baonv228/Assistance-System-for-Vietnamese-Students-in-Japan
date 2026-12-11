package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.VietSyllables.Tone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class VietSyllablesTest {

    /**
     * Frozen Vietnamese text only, never a file teammates edit (src/main, docs, the assistant's snapshot): the text of
     * the guides and FAQ of senpaioi.com as fetched on 07/12/2026 ({@link FrozenInputs#kbText()}, pinned by SHA-256)
     * and text written for this test (everyday chat, banned-keyword words, rare rimes; see its header).
     */
    private static final Path SYLLABLE_TEXT = Path.of("src/test/resources/moderation/collisions/syllable-corpus.txt");

    /** Tokens of the corpus that hold a Vietnamese letter but are no syllable, with the reason. */
    private static final Map<String, String> NOT_SYLLABLES = Map.of(
            "vnđ", "the currency abbreviation VNĐ (Việt Nam đồng) in the snapshot, read letter by letter");

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{M}]+");
    private static final char BYTE_ORDER_MARK = 0xFEFF;
    /** Letters only Vietnamese writes (tone or quality mark, or đ), lower case NFC. */
    private static final String VIETNAMESE_LETTERS = nfc(
            "àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ");

    /** Folded onsets and rimes (with some impossible ones) whose combinations feed the round trip. */
    private static final List<String> FOLDED_ONSETS = List.of("", "b", "c", "ch", "d", "g", "gh", "gi", "h", "k",
            "kh", "l", "m", "n", "ng", "ngh", "nh", "p", "ph", "q", "qu", "r", "s", "t", "th", "tr", "v", "x");
    private static final List<String> FOLDED_RIMES = List.of("a", "ai", "ao", "au", "ay", "am", "an", "ang", "anh",
            "ap", "at", "ac", "ach", "e", "eo", "em", "en", "eng", "ep", "et", "ec", "enh", "ech", "eu", "i", "ia",
            "iu", "im", "in", "inh", "ip", "it", "ich", "ieu", "iem", "ien", "ieng", "iep", "iet", "iec", "yeu", "yen",
            "yem", "yet", "yeng", "o", "oi", "om", "on", "ong", "op", "ot", "oc", "oong", "ooc", "u", "ua", "ui", "um",
            "un", "ung", "up", "ut", "uc", "uoi", "uom", "uon", "uong", "uot", "uoc", "uu", "uou", "uop", "uoc", "y",
            "oa", "oai", "oay", "oao", "oam", "oan", "oang", "oanh", "oap", "oat", "oac", "oach", "oe", "oeo", "oen",
            "oet", "oeng", "uan", "uang", "uat", "uay", "ue", "uenh", "uech", "uen", "uet", "uo", "uy", "uyn", "uynh",
            "uyt", "uych", "uyu", "uya", "uyen", "uyet", "ya", "ye", "onh", "och", "unh", "uch", "oo", "ou", "ei");

    // ---------------------------------------------------------------- 1. corpus recall

    @Test
    void everyVietnameseWordOfTheCorpusIsValidAndSpelledBack() throws IOException {
        Set<String> tokens = corpusTokens();
        List<String> problems = new ArrayList<>();
        Set<String> exceptionsSeen = new TreeSet<>();
        Set<String> lowerCase = new TreeSet<>();
        int checked = 0;
        for (String token : tokens) {
            String lower = token.toLowerCase(Locale.ROOT);
            if (NOT_SYLLABLES.containsKey(lower)) {
                exceptionsSeen.add(lower);
                continue;
            }
            checked++;
            lowerCase.add(lower);
            if (!VietSyllables.isValid(token)) {
                problems.add(token + " is not valid");
            } else if (!VietSyllables.isValid(Normalizer.normalize(token, Normalizer.Form.NFD))) {
                problems.add(token + " is not valid in NFD");
            } else if (!VietSyllables.spellings(VietSyllables.fold(token)).contains(VietSyllables.canonical(token))) {
                problems.add(token + ": spellings(" + VietSyllables.fold(token) + ") = "
                        + VietSyllables.spellings(VietSyllables.fold(token)) + " misses "
                        + VietSyllables.canonical(token));
            }
        }
        System.out.printf("VietSyllablesTest: checked %d distinct Vietnamese tokens (%d in lower case) of the frozen "
                + "KB text and %s%n", checked, lowerCase.size(), SYLLABLE_TEXT.getFileName());

        assertThat(problems).isEmpty();
        assertThat(lowerCase).hasSizeGreaterThan(800);
        assertThat(exceptionsSeen).containsExactlyInAnyOrderElementsOf(NOT_SYLLABLES.keySet());
        assertThat(NOT_SYLLABLES.keySet()).noneMatch(VietSyllables::isValid);
    }

    // ---------------------------------------------------------------- 2. round trip

    @Test
    void everySpellingIsValidCanonicalAndFoldsBack() throws IOException {
        Set<String> folded = new TreeSet<>();
        for (String token : corpusTokens()) {
            folded.add(VietSyllables.fold(token));
        }
        for (String onset : FOLDED_ONSETS) {
            for (String rime : FOLDED_RIMES) {
                folded.add(onset + rime);
            }
        }
        folded.addAll(List.of("bac", "sung", "mai", "co", "gi", "gin", "git", "gieng", "qua", "quy", "quoc", "da",
                "hoa", "khuyu", "khuya", "ngoao", "ngoeo", "xoong", "sooc", "nguyen", "nguyech", "nghieng", "giuong",
                "oach", "uych", "y", "i", "a", "o", "u", "e", "dd", "ddi", "nghiengg"));

        Set<String> all = new TreeSet<>();
        List<String> problems = new ArrayList<>();
        for (String f : folded) {
            List<String> spellings = VietSyllables.spellings(f);
            if (!isSortedWithoutRepeats(spellings)) {
                problems.add(f + ": not sorted or repeated " + spellings);
            }
            if (VietSyllables.validWithoutMarks(f) != spellings.contains(f)) {
                problems.add(f + ": validWithoutMarks disagrees with spellings");
            }
            for (String s : spellings) {
                all.add(s);
                if (!VietSyllables.isValid(s)) {
                    problems.add(s + " (from " + f + ") is not valid");
                }
                if (!VietSyllables.fold(s).equals(f)) {
                    problems.add(s + " folds to " + VietSyllables.fold(s) + ", not " + f);
                }
                if (!VietSyllables.canonical(s).equals(s)) {
                    problems.add(s + " is not canonical: " + VietSyllables.canonical(s));
                }
                if (!s.equals(nfc(s)) || !s.equals(s.toLowerCase(Locale.ROOT))) {
                    problems.add(s + " is not NFC lower case");
                }
                List<String> placements = VietSyllables.placements(s);
                if (!placements.get(0).equals(s)
                        || !placements.stream().allMatch(p -> VietSyllables.isValid(p)
                        && VietSyllables.canonical(p).equals(s) && VietSyllables.fold(p).equals(f))) {
                    problems.add(s + ": placements " + placements);
                }
            }
        }
        System.out.printf("VietSyllablesTest: %d folded forms give %d distinct syllables%n", folded.size(), all.size());
        assertThat(problems).isEmpty();
    }

    // ---------------------------------------------------------------- 3. exact expectations

    static Stream<Arguments> exactSpellings() {
        return Stream.of(
                Arguments.of("bac", List.of("bác", "bạc", "bấc", "bậc", "bắc", "bặc")),
                Arguments.of("sung", List.of("sung", "sùng", "súng", "sủng", "sũng", "sụng",
                        "sưng", "sừng", "sứng", "sửng", "sững", "sựng")),
                Arguments.of("mai", List.of("mai", "mài", "mái", "mải", "mãi", "mại")),
                Arguments.of("cuoc", List.of("cuốc", "cuộc", "cước", "cược")),
                // canonical = traditional placement on the first vowel of open oa
                Arguments.of("hoa", List.of("hoa", "hòa", "hóa", "hỏa", "hõa", "họa")),
                // the onset gi sharing its i with the rime i: "gì"
                Arguments.of("gi", List.of("gi", "gì", "gí", "gỉ", "gĩ", "gị")),
                Arguments.of("qua", List.of("qua", "quà", "quá", "quả", "quã", "quạ")),
                Arguments.of("da", List.of("da", "dà", "dá", "dả", "dã", "dạ", "đa", "đà", "đá", "đả", "đã", "đạ")),
                Arguments.of("ca", List.of("ca", "cà", "cá", "cả", "cã", "cạ")),
                Arguments.of("nha", List.of("nha", "nhà", "nhá", "nhả", "nhã", "nhạ")),
                Arguments.of("cai", List.of("cai", "cài", "cái", "cải", "cãi", "cại")),
                Arguments.of("gai", List.of("gai", "gài", "gái", "gải", "gãi", "gại")),
                Arguments.of("ga", List.of("ga", "gà", "gá", "gả", "gã", "gạ")),
                Arguments.of("bao", List.of("bao", "bào", "báo", "bảo", "bão", "bạo")),
                Arguments.of("khach", List.of("khách", "khạch")),
                Arguments.of("nguyen", List.of("nguyên", "nguyền", "nguyến", "nguyển", "nguyễn", "nguyện")),
                Arguments.of("nghieng", List.of("nghiêng", "nghiềng", "nghiếng", "nghiểng", "nghiễng", "nghiệng")),
                // three vowels, open: the mark on the middle one ("khuya" has no tone, the others follow the rule)
                Arguments.of("khuya", List.of("khuya", "khuỳa", "khuýa", "khuỷa", "khuỹa", "khuỵa")),
                Arguments.of("khuyu", List.of("khuyu", "khuỳu", "khuýu", "khuỷu", "khuỹu", "khuỵu")),
                Arguments.of("xoong", List.of("xoong", "xoòng", "xoóng", "xoỏng", "xoõng", "xoọng")),
                Arguments.of("quoc", List.of("quốc", "quộc")),
                // the interjection rime ưm ("ừm", "hừm") next to um, alone or after h only
                Arguments.of("um", List.of("um", "ùm", "úm", "ủm", "ũm", "ụm", "ưm", "ừm", "ứm", "ửm", "ữm", "ựm")),
                Arguments.of("hum", List.of("hum", "hùm", "húm", "hủm", "hũm", "hụm",
                        "hưm", "hừm", "hứm", "hửm", "hữm", "hựm")),
                Arguments.of("bum", List.of("bum", "bùm", "búm", "bủm", "bũm", "bụm")),
                Arguments.of("nhum", List.of("nhum", "nhùm", "nhúm", "nhủm", "nhũm", "nhụm")),
                Arguments.of("dum", List.of("dum", "dùm", "dúm", "dủm", "dũm", "dụm",
                        "đum", "đùm", "đúm", "đủm", "đũm", "đụm")),
                Arguments.of("hu", List.of("hu", "hù", "hú", "hủ", "hũ", "hụ", "hư", "hừ", "hứ", "hử", "hữ", "hự")),
                // after h the medial rime uơ is also written ươ ("huơ" / "hươ tay"), the mark on ơ
                Arguments.of("huo", List.of("huơ", "huờ", "huớ", "huở", "huỡ", "huợ",
                        "hươ", "hườ", "hướ", "hưở", "hưỡ", "hượ")));
    }

    @ParameterizedTest(name = "spellings({0})")
    @MethodSource("exactSpellings")
    void spellingsAreExactlyTheValidSyllables(String folded, List<String> expected) {
        List<String> spellings = VietSyllables.spellings(folded);
        assertThat(spellings).containsExactlyInAnyOrderElementsOf(nfc(expected));
        assertThat(isSortedWithoutRepeats(spellings)).isTrue();
    }

    @Test
    void spellingsHoldTheRealWordsAndNothingImpossible() {
        assertThat(VietSyllables.spellings("co")).hasSize(18)
                .containsAll(nfc(List.of("có", "cờ", "cô", "cỏ", "cổ", "cơ", "cố", "cộ", "cọ", "cỡ")));
        assertThat(VietSyllables.spellings("goi")).hasSize(18)
                .containsAll(nfc(List.of("gọi", "gói", "gối", "gội", "gợi", "gởi", "gỏi")));
        assertThat(VietSyllables.spellings("dam")).hasSize(36)
                .containsAll(nfc(List.of("dâm", "đám", "đàm", "dầm", "dám", "đâm", "đầm", "dăm", "đắm", "đảm")));
        assertThat(VietSyllables.spellings("de")).hasSize(24)
                .containsAll(nfc(List.of("dễ", "để", "đề", "dê", "đè", "dè", "dẻ", "đế", "đê", "dệ")));
        assertThat(VietSyllables.spellings("lo")).hasSize(18)
                .containsAll(nfc(List.of("lo", "lò", "lọ", "lỗ", "lố", "lộ", "lơ", "lờ", "lở", "lỡ")));
        assertThat(VietSyllables.spellings("tho")).hasSize(18)
                .containsAll(nfc(List.of("thơ", "thọ", "thô", "thổ", "thờ", "thở", "thó", "thỏ")));
        assertThat(VietSyllables.spellings("nuoi")).hasSize(12)
                .containsAll(nfc(List.of("nuôi", "nuối", "nười"))).doesNotContain("nuoi");
        assertThat(VietSyllables.spellings("duong")).hasSize(24)
                .containsAll(nfc(List.of("đường", "dương", "dường", "đương", "dưỡng", "dượng", "đuông")));
        // a stop rime: only sắc / nặng, and ă / â never stand without a coda
        assertThat(VietSyllables.spellings("cuoc")).doesNotContain("cuôc", nfc("cuồc"), nfc("cuỗc"));
        assertThat(VietSyllables.spellings("ca")).doesNotContain(nfc("că"), nfc("câ"), nfc("cắ"));
        // k / c and the onset gi
        assertThat(VietSyllables.spellings("ka")).isEmpty();
        assertThat(VietSyllables.spellings("ci")).isEmpty();
        assertThat(VietSyllables.spellings("ky")).containsAll(nfc(List.of("ky", "kỳ", "ký", "kỷ", "kỹ", "kỵ")));
        assertThat(VietSyllables.spellings("gin")).contains(nfc("gìn"));
        assertThat(VietSyllables.spellings("gieng")).contains(nfc("giếng"), nfc("giêng"));
        assertThat(VietSyllables.spellings("giuong")).contains(nfc("giường"));
        // new placement never comes out of spellings
        assertThat(VietSyllables.spellings("khoe")).contains(nfc("khỏe")).doesNotContain(nfc("khoẻ"));
        assertThat(VietSyllables.spellings("thuy")).contains(nfc("thủy")).doesNotContain(nfc("thuỷ"));
        // open ươ only after h ("hươ"): elsewhere it misspells uơ ("thưở" for "thuở")
        assertThat(VietSyllables.spellings("thuo")).contains(nfc("thuở")).doesNotContain(nfc("thươ"), nfc("thưở"));
        assertThat(VietSyllables.spellings("khuo")).doesNotContain(nfc("khươ"));
        assertThat(VietSyllables.spellings("uo")).doesNotContain(nfc("ươ"));
        // ưm only in the interjections "ừm", "hừm"
        assertThat(Stream.of("bừm", "cưm", "đừm", "nhừm", "tửm", "lừm", "xưm", "khừm", "giừm").map(VietSyllablesTest::nfc))
                .noneMatch(VietSyllables::isValid);
        // spellings takes folded letters only
        assertThat(VietSyllables.spellings("Bac")).isEmpty();
        assertThat(VietSyllables.spellings(nfc("bác"))).isEmpty();
        assertThat(VietSyllables.spellings("")).isEmpty();
    }

    // ---------------------------------------------------------------- 4. valid / invalid tables

    @ParameterizedTest
    @ValueSource(strings = {
            "ẵm", "ngoằn", "ngoèo", "khuỷu", "khuya", "huỵch", "nguệch", "thuở", "quặp", "giếng", "gìn", "xoong",
            "soóc", "oách", "uỵch", "ngoạm", "khuâng", "quầng", "khuấy", "khuỵu", "quạu", "loét", "hoen", "kẻng",
            "ếch", "kếch", "yểng", "huơ", "quờ", "giẻ", "gieo", "giễu", "giuộc", "nghĩa", "góa", "goá", "boong",
            "chược", "đứt", "nứt", "ngửi", "rượu", "hươu", "cứu", "ỉa", "ỉu", "uể", "ủy", "uỷ", "oằn", "uyên", "yếm",
            "ý", "kỳ", "lý", "tỷ", "mỹ", "hy", "quốc", "quýt", "quít", "quỳnh", "quyết", "quyển", "buýt", "việt",
            "người", "đường", "nghiêng", "nguyễn", "khuyên", "chuyện", "giữa", "già", "gió", "giường", "quý", "quá",
            "yêu", "yên", "hoà", "hòa", "khoẻ", "khỏe", "thủy", "thuỷ", "huỳnh", "xuân", "thuế", "huy", "ngoái",
            "xoáy", "hoặc", "khoe", "toán", "hoàn", "hoạch", "oan", "ước", "ở", "ăn", "ẩn", "ích", "kênh", "bác",
            "bạc", "học", "hộp", "lớp", "giúp", "giun", "kìa", "mía", "múa", "mưa", "cửa", "giũa", "tuổi", "muốn",
            "buồm", "bướm", "cướp", "tiếp", "kịp", "gì", "ghế", "ghiền", "nghe", "kia", "cua", "cũ", "cùi", "cuốn",
            "quơ", "quê", "quân", "quăng", "tuýp", "khoằm", "ngoẻo", "toẹt", "nguýt", "huých", "xuềnh", "oẳn", "ụt",
            "ịt", "nguều", "quều", "quên", "quọ", "xy", "hươ", "ừm", "hừm", "ưm", "Việt", "NGƯỜI", "ĐƯỜNG"})
    void validSyllables(String syllable) {
        assertThat(VietSyllables.isValid(syllable)).as(syllable).isTrue();
        assertThat(VietSyllables.isValid(Normalizer.normalize(syllable, Normalizer.Form.NFD))).as("NFD").isTrue();
        assertThat(VietSyllables.isValid(syllable.toUpperCase(Locale.ROOT))).as("upper case").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // a stop rime needs sắc or nặng
            "bac", "khach", "chat", "dap", "hoc", "viêt", "bàc", "bảt", "bãp", "hỏc", "mầt", "chàch", "tìch", "nhàp",
            "viềt",
            // ă and â never stand open, iê / uô / ươ are never open
            "bă", "bâ", "tră", "ă", "â", "biê", "iê", "uô", "ươ", "bươ", "muô",
            // c / k, g / gh, ng / ngh, q
            "ka", "ko", "kư", "ce", "ci", "cê", "cy", "ge", "gê", "gha", "ghu", "ghơ", "nge", "ngi", "ngê", "ngha",
            "nghu", "qa", "qưa", "qo",
            // iê without an onset is written yê; y after b
            "yen", "iên", "iêu", "by",
            // ch / nh only after a, ê, i; written eo, not eu
            "ech", "enh", "onh", "unh", "ôch", "uch", "anhh", "eu", "ơu", "ăi", "âi", "oo",
            // tone mark in a place standard spelling never uses
            "hòan", "qúa", "gía", "muá", "ngoaì", "thủơ",
            // not Vietnamese
            "fa", "ja", "wa", "za", "café", "hello", "online", "xyz", "nb", "tk", "vnđ", "", "a1", "ō"})
    void invalidSyllables(String syllable) {
        assertThat(VietSyllables.isValid(syllable)).as(syllable).isFalse();
        assertThat(VietSyllables.isValid(Normalizer.normalize(syllable, Normalizer.Form.NFD))).as("NFD").isFalse();
    }

    // ---------------------------------------------------------------- 5. tone, canonical, placements, fold

    @Test
    void toneIsReadFromTheMark() {
        assertThat(VietSyllables.tone("ngang")).isEqualTo(Tone.LEVEL);
        assertThat(VietSyllables.tone("đi")).isEqualTo(Tone.LEVEL);
        assertThat(VietSyllables.tone("huyền")).isEqualTo(Tone.FALLING);
        assertThat(VietSyllables.tone("hoà")).isEqualTo(Tone.FALLING);
        assertThat(VietSyllables.tone("sắc")).isEqualTo(Tone.RISING);
        assertThat(VietSyllables.tone("Hỏi")).isEqualTo(Tone.QUESTION);
        assertThat(VietSyllables.tone("ngã")).isEqualTo(Tone.TUMBLING);
        assertThat(VietSyllables.tone("NẶNG")).isEqualTo(Tone.HEAVY);
        assertThat(VietSyllables.tone(Normalizer.normalize("lượng", Normalizer.Form.NFD))).isEqualTo(Tone.HEAVY);
        assertThat(VietSyllables.tone(Normalizer.normalize("ổ", Normalizer.Form.NFD))).isEqualTo(Tone.QUESTION);
        assertThat(VietSyllables.tone("ư")).isEqualTo(Tone.LEVEL);
    }

    @Test
    void canonicalPutsTheMarkAtTheTraditionalPlace() {
        assertThat(VietSyllables.canonical("hoà")).isEqualTo(nfc("hòa"));
        assertThat(VietSyllables.canonical("hòa")).isEqualTo(nfc("hòa"));
        assertThat(VietSyllables.canonical("HÒA")).isEqualTo(nfc("hòa"));
        assertThat(VietSyllables.canonical("HOÀ")).isEqualTo(nfc("hòa"));
        assertThat(VietSyllables.canonical("Khoẻ")).isEqualTo(nfc("khỏe"));
        assertThat(VietSyllables.canonical(Normalizer.normalize("khoẻ", Normalizer.Form.NFD))).isEqualTo(nfc("khỏe"));
        assertThat(VietSyllables.canonical("thuỷ")).isEqualTo(nfc("thủy"));
        assertThat(VietSyllables.canonical("uỷ")).isEqualTo(nfc("ủy"));
        assertThat(VietSyllables.canonical("hoá")).isEqualTo(nfc("hóa"));
        assertThat(VietSyllables.canonical("hoạ")).isEqualTo(nfc("họa"));
        // everything else is written one way
        assertThat(VietSyllables.canonical("hoàn")).isEqualTo(nfc("hoàn"));
        assertThat(VietSyllables.canonical("QUÁ")).isEqualTo(nfc("quá"));
        assertThat(VietSyllables.canonical("quý")).isEqualTo(nfc("quý"));
        assertThat(VietSyllables.canonical("ngoái")).isEqualTo(nfc("ngoái"));
        assertThat(VietSyllables.canonical("Người")).isEqualTo(nfc("người"));
        assertThat(VietSyllables.canonical(Normalizer.normalize("Đường", Normalizer.Form.NFD))).isEqualTo(nfc("đường"));
        // letters of a valid syllable with the mark elsewhere: moved
        assertThat(VietSyllables.canonical("hòan")).isEqualTo(nfc("hoàn"));
        assertThat(VietSyllables.canonical("qúa")).isEqualTo(nfc("quá"));
        assertThat(VietSyllables.canonical("gía")).isEqualTo(nfc("giá"));
        // no syllable: NFC lower case, else unchanged
        assertThat(VietSyllables.canonical("Online")).isEqualTo("online");
        assertThat(VietSyllables.canonical("VNĐ")).isEqualTo(nfc("vnđ"));
        assertThat(VietSyllables.canonical(Normalizer.normalize("Café", Normalizer.Form.NFD))).isEqualTo(nfc("café"));
        assertThat(VietSyllables.canonical("bàc")).isEqualTo(nfc("bàc"));
    }

    @Test
    void placementsListTheTraditionalThenTheNewerSpelling() {
        assertThat(VietSyllables.placements("hòa")).containsExactlyElementsOf(nfc(List.of("hòa", "hoà")));
        assertThat(VietSyllables.placements("hoà")).containsExactlyElementsOf(nfc(List.of("hòa", "hoà")));
        assertThat(VietSyllables.placements("HÒA")).containsExactlyElementsOf(nfc(List.of("hòa", "hoà")));
        assertThat(VietSyllables.placements("Khoẻ")).containsExactlyElementsOf(nfc(List.of("khỏe", "khoẻ")));
        assertThat(VietSyllables.placements(Normalizer.normalize("hoá", Normalizer.Form.NFD)))
                .containsExactlyElementsOf(nfc(List.of("hóa", "hoá")));
        assertThat(VietSyllables.placements("thủy")).containsExactlyElementsOf(nfc(List.of("thủy", "thuỷ")));
        assertThat(VietSyllables.placements("ủy")).containsExactlyElementsOf(nfc(List.of("ủy", "uỷ")));
        assertThat(VietSyllables.placements("họa")).containsExactlyElementsOf(nfc(List.of("họa", "hoạ")));
        // one spelling only: no tone, a coda, the u of qu, three vowels
        assertThat(VietSyllables.placements("hoa")).containsExactly("hoa");
        assertThat(VietSyllables.placements("hoàn")).containsExactly(nfc("hoàn"));
        assertThat(VietSyllables.placements("quý")).containsExactly(nfc("quý"));
        assertThat(VietSyllables.placements("quả")).containsExactly(nfc("quả"));
        assertThat(VietSyllables.placements("ngoái")).containsExactly(nfc("ngoái"));
        assertThat(VietSyllables.placements("thuyền")).containsExactly(nfc("thuyền"));
        assertThat(VietSyllables.placements("người")).containsExactly(nfc("người"));
        assertThat(VietSyllables.placements("Online")).containsExactly("online");
    }

    @Test
    void foldDropsEveryMark() {
        assertThat(VietSyllables.fold("Đường")).isEqualTo("duong");
        assertThat(VietSyllables.fold("hoà")).isEqualTo("hoa");
        assertThat(VietSyllables.fold(Normalizer.normalize("Khoẻ", Normalizer.Form.NFD))).isEqualTo("khoe");
        assertThat(VietSyllables.fold("ĐẠI")).isEqualTo("dai");
        assertThat(VietSyllables.fold("nghiêng")).isEqualTo("nghieng");
    }

    @Test
    void validWithoutMarksTellsWhetherTheBareLettersAreASyllable() {
        assertThat(Stream.of("sung", "mai", "co", "gi", "hoa", "quy", "nghe", "khuya", "xoong", "a", "y"))
                .allMatch(VietSyllables::validWithoutMarks);
        assertThat(Stream.of("bac", "khach", "chat", "dap", "online", "casino", "ka", "ce", "ngi", "nghieng", "Sung", ""))
                .noneMatch(VietSyllables::validWithoutMarks);
    }

    // ---------------------------------------------------------------- 6. not Vietnamese

    @ParameterizedTest
    @ValueSource(strings = {"online", "casino", "game", "sex", "happy", "baccarat", "fb", "pachinko", "zalo", "web"})
    void foreignWordsHaveNoSpelling(String folded) {
        assertThat(VietSyllables.spellings(folded)).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    /** Distinct tokens (NFC, as written) of the corpus that hold a Vietnamese letter, sorted. */
    private static Set<String> corpusTokens() throws IOException {
        List<String> texts = new ArrayList<>(List.of(FrozenInputs.kbText()));
        for (String line : Files.readAllLines(SYLLABLE_TEXT, StandardCharsets.UTF_8)) {
            String text = !line.isEmpty() && line.charAt(0) == BYTE_ORDER_MARK ? line.substring(1) : line;
            if (!text.startsWith("#")) {
                texts.add(text);
            }
        }
        Set<String> tokens = new TreeSet<>();
        for (String text : texts) {
            Matcher token = TOKEN.matcher(nfc(text));
            while (token.find()) {
                String word = token.group();
                if (word.toLowerCase(Locale.ROOT).chars().anyMatch(c -> VIETNAMESE_LETTERS.indexOf(c) >= 0)) {
                    tokens.add(word);
                }
            }
        }
        return tokens;
    }

    private static boolean isSortedWithoutRepeats(List<String> list) {
        for (int i = 1; i < list.size(); i++) {
            if (list.get(i - 1).compareTo(list.get(i)) >= 0) {
                return false;
            }
        }
        return true;
    }

    private static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static List<String> nfc(List<String> texts) {
        return texts.stream().map(VietSyllablesTest::nfc).toList();
    }
}
