package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Structure of a written Vietnamese syllable: onset + rime + tone, parsed from the spelling (never from the
 * pronunciation). Used by the keyword collision finder to add accents back to an unaccented banned keyword
 * ("co bac" → "có bác", "cô bác", "cờ bạc"…), so {@link #spellings(String)} must list every structurally valid
 * syllable with the given letters and nothing a Vietnamese reader would call impossible. Whether a syllable is a
 * common word is not decided here.
 *
 * <p>Rules: the onset is written as in standard orthography (k / gh / ngh only before i, y, e, ê, and c / g / ng
 * never there; q only as "qu"; "gi" shares its i with a rime that starts with i: "gì", "gìn", "giếng"); the rime
 * comes from an explicit inventory ({@link #PLAIN}, {@link #MEDIAL}, {@link #AFTER_QU}); a rime closed by p, t, c or
 * ch takes only sắc or nặng; the tone mark sits on the vowel with a quality mark (on ơ in ươ), else on the last vowel
 * before a consonant coda, else (open rime) on the only vowel, the first of two or the middle of three. The open rimes
 * oa, oe and uy also have the newer placement on their second vowel ("hoà", "khoẻ", "thuỷ"): it is accepted as input
 * everywhere, the traditional one ("hòa", "khỏe", "thủy") is canonical.
 *
 * <p>Input may be NFC or NFD in any case; output is always NFC lower case.
 */
public final class VietSyllables {

    /** The six tones, in the usual order: ngang, huyền, sắc, hỏi, ngã, nặng. */
    public enum Tone {
        LEVEL(0), FALLING(0x300), RISING(0x301), QUESTION(0x309), TUMBLING(0x303), HEAVY(0x323);

        /** The combining mark that writes the tone; none for {@link #LEVEL}. */
        private final char mark;

        Tone(int mark) {
            this.mark = (char) mark;
        }
    }

    private static final char BREVE = 0x306;
    private static final char CIRCUMFLEX = 0x302;
    private static final char HORN = 0x31B;

    /** Letters of written Vietnamese, vowel letters with their quality mark (no f, j, w, z). */
    private static final String LETTERS = nfc("aăâbcdđeêghiklmnoôơpqrstuưvxy");
    /** The same alphabet without marks: the letters {@link #spellings(String)} accepts. */
    private static final String FOLDED_LETTERS = "abcdeghiklmnopqrstuvxy";
    private static final String VOWELS = nfc("aăâeêioôơuưy");
    private static final String MARKED_VOWELS = nfc("ăâêôơư");
    private static final String HORNED_PAIR = nfc("ươ");

    /** Written onsets, longest first so "ngh" is tried before "ng" and "gi" before "g". */
    private static final List<String> ONSETS = List.of("ngh", "ng", "nh", "ch", "gh", "gi", "kh", "ph", "qu", "th",
            "tr", "b", "c", "d", "đ", "g", "h", "k", "l", "m", "n", "p", "r", "s", "t", "v", "x", "");

    /**
     * Rimes without the medial w, written as after a consonant onset: "iê" here is written "yê" without an onset
     * ("yêu") and "ê" after "gi" ("giếng"). "oong" / "ooc" are loans (xoong, soóc).
     */
    private static final Set<String> PLAIN = nfcSet(
            "a", "ai", "ao", "au", "ay", "am", "an", "ang", "anh", "ap", "at", "ac", "ach",
            "ăm", "ăn", "ăng", "ăp", "ăt", "ăc",
            "âm", "ân", "âng", "âp", "ât", "âc", "âu", "ây",
            "e", "eo", "em", "en", "eng", "ep", "et", "ec",
            "ê", "êu", "êm", "ên", "ênh", "êp", "êt", "êch",
            "i", "ia", "iu", "im", "in", "inh", "ip", "it", "ich",
            "iêu", "iêm", "iên", "iêng", "iêp", "iêt", "iêc",
            "o", "oi", "om", "on", "ong", "op", "ot", "oc", "oong", "ooc",
            "ô", "ôi", "ôm", "ôn", "ông", "ôp", "ôt", "ôc",
            "ơ", "ơi", "ơm", "ơn", "ơp", "ơt",
            "u", "ua", "ui", "um", "un", "ung", "up", "ut", "uc",
            "uôi", "uôm", "uôn", "uông", "uôt", "uôc",
            "ư", "ưa", "ưi", "ưu", "ưng", "ưt", "ưc",
            "ươi", "ươu", "ươm", "ươn", "ương", "ươp", "ươt", "ươc");

    /**
     * Rimes with the medial w, written o before a, ă, e and u before â, ê, y, ơ ("hoa", "hoặc", "khoe", "xuân",
     * "thuế", "huy", "thuở"). Rare ones kept because they are written: oam / oap ("oàm oạp", "ngoạm"), oao
     * ("ngoao"), oăm ("mũi khoằm"), oeo ("ngoằn ngoèo"), uêu ("nguều ngoào"), uyn ("màn tuyn"), uyp ("tuýp"),
     * uyu ("khuỷu"), uya ("khuya"). After a labial onset only in loans ("buýt", "tiền boa", "phuy"): accepted.
     */
    private static final Set<String> MEDIAL = nfcSet(
            "oa", "oai", "oay", "oao", "oam", "oan", "oang", "oanh", "oap", "oat", "oac", "oach",
            "oăm", "oăn", "oăng", "oăt", "oăc",
            "oe", "oeo", "oen", "oet",
            "uân", "uâng", "uât", "uây",
            "uê", "uêu", "uênh", "uêch",
            "uơ",
            "uy", "uyn", "uynh", "uyp", "uyt", "uych", "uyu", "uya", "uyên", "uyêt");

    /**
     * Rimes after "qu" (the u belongs to the onset spelling): every {@link #MEDIAL} rime without its medial letter
     * ("qua", "quăng", "quân", "quê", "quý", "quyên", "quơ"), plus the ones only "qu" has: "qui" / "quít" (variants of
     * "quy" / "quýt"), "quọ", "quốc", "quạu", "quặp", "quên", "quết".
     */
    private static final Set<String> AFTER_QU = Stream.concat(
                    MEDIAL.stream().map(rime -> rime.substring(1)),
                    nfcSet("i", "it", "o", "ôc", "au", "ăp", "ên", "êt").stream())
            .collect(Collectors.toUnmodifiableSet());

    /**
     * Onsets written with a bare y as the whole rime: "ý", "hy", "kỳ", "lý", "mỹ", "sỹ", "tỷ", "vỹ", names ("Ny",
     * "Thy") and "ô-xy".
     */
    private static final Set<String> Y_ONSETS = Set.of("", "h", "k", "l", "m", "n", "s", "t", "th", "v", "x");

    /**
     * Open "ươ", only after h: "hươ" ("hươ tay", "hươ vòi") is the dictionary variant of "huơ", i.e. the medial
     * rime uơ written with ư. It is not the diphthong ươ, which is never open (open it is written ưa). After any
     * other onset the same spelling is a misspelling ("thưở" for "thuở"), so it is not accepted there.
     */
    private static final String OPEN_UO_AFTER_H = nfc("ươ");

    /**
     * "ưm", only alone or after h: it is written only in the interjections "ừm" / "ưm" and "hừm", which people type in
     * posts and comments. No word has it after another onset ("bừm", "lừm", "nhừm" are no Vietnamese).
     */
    private static final String INTERJECTION_UM = nfc("ưm");

    /** Open rimes whose tone mark may also sit on the second vowel ("hoà", "khoẻ", "thuỷ"). */
    private static final Set<String> TWO_PLACEMENTS = Set.of("oa", "oe", "uy");

    private static final Map<String, List<String>> SPELLINGS = new ConcurrentHashMap<>();

    /** The longest syllables have 7 letters (ngh + iêng: "nghiêng"). */
    private static final int MAX_LETTERS = 7;

    private VietSyllables() {
    }

    // ---------------------------------------------------------------- public API

    /**
     * NFC lower case with the tone mark at its canonical place: "HOÀ", "hoà" and "hòa" all give "hòa". A string
     * whose letters form a valid syllable gets its mark moved even from a wrong place ("hòan" → "hoàn", "gía" →
     * "giá"); anything else (not Vietnamese, a stop rime with a tone it cannot take) comes back NFC lower case,
     * otherwise unchanged.
     */
    public static String canonical(String syllable) {
        return placements(syllable).get(0);
    }

    /**
     * The spellings of the syllable that Vietnamese text uses: the canonical one first, then the newer placement
     * when it differs (only open oa, oe, uy with a tone: ["hòa", "hoà"]). A string that is not a syllable gives
     * itself, NFC lower case.
     */
    public static List<String> placements(String syllable) {
        String lower = nfc(syllable.toLowerCase(Locale.ROOT));
        Written written = Written.of(syllable);
        Parse parse = written == null ? null : analyze(written.base());
        if (parse == null || !parse.takes(written.tone())) {
            return List.of(lower);
        }
        String canonical = compose(written.base(), written.tone(), parse.tonePos());
        if (written.tone() == Tone.LEVEL || parse.altPos() < 0) {
            return List.of(canonical);
        }
        return List.of(canonical, compose(written.base(), written.tone(), parse.altPos()));
    }

    /**
     * True for a structurally valid Vietnamese syllable in any case, NFC or NFD, with its tone mark at one of the
     * two accepted places: "hòa", "hoà", "KHỎE", "quý", "gìn" are valid; "bac" (a stop rime needs sắc or nặng), "ka",
     * "ngi", "bă", "qúa", "hòan" are not.
     */
    public static boolean isValid(String syllable) {
        Written written = Written.of(syllable);
        if (written == null) {
            return false;
        }
        Parse parse = analyze(written.base());
        if (parse == null || !parse.takes(written.tone())) {
            return false;
        }
        return written.tone() == Tone.LEVEL
                || written.tonePos() == parse.tonePos()
                || written.tonePos() == parse.altPos();
    }

    /** Lower case without tone and vowel marks, đ → d: "Đường" → "duong" ({@link VietnameseText#fold}). */
    public static String fold(String syllable) {
        return VietnameseText.fold(syllable);
    }

    /**
     * Every valid syllable whose {@link #fold} is exactly {@code folded}, canonical, sorted by
     * {@link String#compareTo}: "bac" → [bác, bạc, bấc, bậc, bắc, bặc]. A string that is not lower-case unaccented
     * letters of the Vietnamese alphabet ("Bac", "bác", "fb") gives an empty list, as does "online".
     */
    public static List<String> spellings(String folded) {
        Objects.requireNonNull(folded, "folded");
        return SPELLINGS.computeIfAbsent(folded, VietSyllables::spell);
    }

    /** True when the bare letters are themselves a valid syllable: "sung", "mai", "gi" yes; "bac", "khach" no. */
    public static boolean validWithoutMarks(String folded) {
        return spellings(folded).contains(folded);
    }

    /**
     * The tone written on the syllable: the first tone mark found, {@link Tone#LEVEL} when there is none. Does not
     * check that the syllable is valid.
     */
    public static Tone tone(String syllable) {
        String nfd = Normalizer.normalize(syllable, Normalizer.Form.NFD);
        for (int i = 0; i < nfd.length(); i++) {
            Tone tone = toneOf(nfd.charAt(i));
            if (tone != null) {
                return tone;
            }
        }
        return Tone.LEVEL;
    }

    // ---------------------------------------------------------------- reading a written syllable

    /**
     * A syllable split into its letters (lower case, vowel quality marks kept, NFC) and its tone; {@code tonePos} is
     * the index in {@code base} of the letter carrying the tone mark, -1 for {@link Tone#LEVEL}.
     */
    private record Written(String base, Tone tone, int tonePos) {

        /** Null when the text holds anything but letters of the alphabet, one quality mark each, one tone mark. */
        static Written of(String syllable) {
            String nfd = Normalizer.normalize(syllable, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
            StringBuilder base = new StringBuilder(nfd.length());
            Tone tone = Tone.LEVEL;
            int tonePos = -1;
            int i = 0;
            while (i < nfd.length()) {
                char letter = nfd.charAt(i++);
                char quality = 0;
                while (i < nfd.length() && isMark(nfd.charAt(i))) {
                    char mark = nfd.charAt(i++);
                    Tone markTone = toneOf(mark);
                    if (markTone != null && tone == Tone.LEVEL) {
                        tone = markTone;
                        tonePos = base.length();
                    } else if ((mark == BREVE || mark == CIRCUMFLEX || mark == HORN) && quality == 0) {
                        quality = mark;
                    } else {
                        return null;
                    }
                }
                char marked = withQuality(letter, quality);
                if (marked == 0 || LETTERS.indexOf(marked) < 0) {
                    return null;
                }
                base.append(marked);
            }
            return base.isEmpty() ? null : new Written(base.toString(), tone, tonePos);
        }
    }

    private static boolean isMark(char c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static Tone toneOf(char mark) {
        for (Tone tone : Tone.values()) {
            if (tone != Tone.LEVEL && tone.mark == mark) {
                return tone;
            }
        }
        return null;
    }

    /** The letter with its quality mark (a + breve → ă), 0 when that mark does not go on that letter. */
    private static char withQuality(char letter, char quality) {
        if (quality == 0) {
            return letter;
        }
        boolean fits = switch (quality) {
            case BREVE -> letter == 'a';
            case CIRCUMFLEX -> letter == 'a' || letter == 'e' || letter == 'o';
            case HORN -> letter == 'o' || letter == 'u';
            default -> false;
        };
        return fits ? Normalizer.normalize(String.valueOf(letter) + quality, Normalizer.Form.NFC).charAt(0) : 0;
    }

    // ---------------------------------------------------------------- structure

    /**
     * Where the tone mark of a valid syllable goes: {@code tonePos} (canonical) and {@code altPos} (the newer
     * placement of open oa / oe / uy, else -1), as indexes into its letters; {@code stop} for a rime closed by
     * p, t, c or ch.
     */
    private record Parse(int tonePos, int altPos, boolean stop) {

        /** A stop rime takes only sắc or nặng ("bác", "bạc"; never "bac", "bàc"). */
        boolean takes(Tone tone) {
            return !stop || tone == Tone.RISING || tone == Tone.HEAVY;
        }
    }

    /** Splits the letters (quality marks kept, no tone) into onset + rime; null when they are no syllable. */
    private static Parse analyze(String base) {
        for (String onset : ONSETS) {
            if (!base.startsWith(onset)) {
                continue;
            }
            String rime = base.substring(onset.length());
            if (!rime.isEmpty() && rimeFits(onset, rime)) {
                int start = onset.length();
                int[] places = tonePlaces(rime);
                return new Parse(start + places[0], places[1] < 0 ? -1 : start + places[1], isStop(rime));
            }
        }
        return null;
    }

    /** Spelling rules between a written onset and the written rime after it. */
    private static boolean rimeFits(String onset, String rime) {
        return switch (onset) {
            case "qu" -> AFTER_QU.contains(rime);
            // gi + a rime starting with i is written with one i (g + "ì", "in", "iêng"): see case "g"
            case "gi" -> PLAIN.contains(rime) && rime.charAt(0) != 'i';
            case "" -> withoutOnset(rime);
            case "c" -> PLAIN.contains(rime) && !front(rime);
            case "k" -> rime.equals("y") || PLAIN.contains(rime) && front(rime);
            case "gh", "ngh" -> PLAIN.contains(rime) && front(rime);
            case "g" -> rime.charAt(0) == 'i'
                    // the onset gi sharing its i: "gì", "gìn", "gịt", "giếng" (not ia / iu: "gia", "giu" are gi + a, u)
                    ? PLAIN.contains(rime) && !rime.equals("ia") && !rime.equals("iu")
                    : !front(rime) && (PLAIN.contains(rime) || MEDIAL.contains(rime));
            case "ng" -> !front(rime) && (PLAIN.contains(rime) || MEDIAL.contains(rime));
            case "h" -> rime.equals(OPEN_UO_AFTER_H) || rime.equals(INTERJECTION_UM) || afterConsonant(onset, rime);
            default -> afterConsonant(onset, rime);
        };
    }

    /** Onsets without a spelling rule of their own (b, ch, d, đ, h, kh, l, m, n, nh, p, ph, r, s, t, th, tr, v, x). */
    private static boolean afterConsonant(String onset, String rime) {
        return PLAIN.contains(rime) || MEDIAL.contains(rime) || rime.equals("y") && Y_ONSETS.contains(onset);
    }

    /** Rimes standing alone: iê is written yê ("yêu", "yên"), a bare y is fine ("ý"), so is "ưm" ("ừm"). */
    private static boolean withoutOnset(String rime) {
        if (rime.equals("y") || rime.equals(INTERJECTION_UM)) {
            return true;
        }
        if (rime.startsWith(nfc("yê"))) {
            return PLAIN.contains(nfc("iê") + rime.substring(2));
        }
        if (rime.startsWith(nfc("iê"))) {
            return false;
        }
        return PLAIN.contains(rime) || MEDIAL.contains(rime);
    }

    /** Rimes starting with i, e or ê, which take k / gh / ngh and never c / g / ng. */
    private static boolean front(String rime) {
        char first = rime.charAt(0);
        return first == 'i' || first == 'e' || first == 'ê';
    }

    private static boolean isStop(String rime) {
        char last = rime.charAt(rime.length() - 1);
        return last == 'p' || last == 't' || last == 'c' || rime.endsWith("ch");
    }

    /**
     * Indexes in the rime of the canonical tone place and of the newer one (-1 when there is none): the vowel with a
     * quality mark (ơ in ươ), else the last vowel before a consonant coda, else the only vowel, the first of two or
     * the middle of three.
     */
    private static int[] tonePlaces(String rime) {
        int vowels = 0;
        while (vowels < rime.length() && VOWELS.indexOf(rime.charAt(vowels)) >= 0) {
            vowels++;
        }
        String cluster = rime.substring(0, vowels);
        int place;
        int horned = cluster.indexOf(HORNED_PAIR);
        int marked = firstMarked(cluster);
        if (horned >= 0) {
            place = horned + 1;
        } else if (marked >= 0) {
            place = marked;
        } else if (vowels < rime.length()) {
            place = vowels - 1;
        } else {
            place = vowels == 3 ? 1 : 0;
        }
        return new int[] {place, TWO_PLACEMENTS.contains(rime) ? 1 : -1};
    }

    private static int firstMarked(String cluster) {
        for (int i = 0; i < cluster.length(); i++) {
            if (MARKED_VOWELS.indexOf(cluster.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- writing

    private static String compose(String base, Tone tone, int tonePos) {
        StringBuilder out = new StringBuilder(base.length() + 1);
        for (int i = 0; i < base.length(); i++) {
            out.append(base.charAt(i));
            if (i == tonePos && tone != Tone.LEVEL) {
                out.append(tone.mark);
            }
        }
        return nfc(out.toString());
    }

    private static List<String> spell(String folded) {
        if (folded.isEmpty() || folded.length() > MAX_LETTERS) {
            return List.of();
        }
        for (int i = 0; i < folded.length(); i++) {
            if (FOLDED_LETTERS.indexOf(folded.charAt(i)) < 0) {
                return List.of();
            }
        }
        Set<String> out = new TreeSet<>();
        expand(folded, new StringBuilder(), out);
        return List.copyOf(out);
    }

    /** Tries every quality mark on every letter (a → a ă â, e → e ê, o → o ô ơ, u → u ư, d → d đ). */
    private static void expand(String folded, StringBuilder base, Set<String> out) {
        int at = base.length();
        if (at == folded.length()) {
            Parse parse = analyze(base.toString());
            if (parse != null) {
                for (Tone tone : Tone.values()) {
                    if (parse.takes(tone)) {
                        out.add(compose(base.toString(), tone, parse.tonePos()));
                    }
                }
            }
            return;
        }
        for (char letter : variants(folded.charAt(at))) {
            base.append(letter);
            expand(folded, base, out);
            base.setLength(at);
        }
    }

    private static char[] variants(char letter) {
        String variants = switch (letter) {
            case 'a' -> "aăâ";
            case 'e' -> "eê";
            case 'o' -> "oôơ";
            case 'u' -> "uư";
            case 'd' -> "dđ";
            default -> String.valueOf(letter);
        };
        return nfc(variants).toCharArray();
    }

    private static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static Set<String> nfcSet(String... rimes) {
        Set<String> set = new HashSet<>();
        for (String rime : rimes) {
            if (!set.add(nfc(rime))) {
                throw new IllegalStateException("rime listed twice: " + rime);
            }
        }
        return Set.copyOf(set);
    }
}
