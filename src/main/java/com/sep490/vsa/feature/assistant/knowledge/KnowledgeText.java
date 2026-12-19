package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.common.text.VietnameseText;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Text helpers of the knowledge base: the words the keyword search and the offline embeddings see, the question words
 * they ignore, and the hashes that tell a changed passage from an unchanged one.
 * <p>
 * Words: {@link VietnameseText#foldKeepingKanaMarks} (lower case, Vietnamese accents dropped, đ → d, Japanese voicing
 * marks kept so カード and カート stay apart), split at anything that is not a letter or digit. Japanese runs (no
 * spaces) become overlapping pairs of characters: 在留カード → 在留 留カ カー ード, so a Japanese term is found inside a
 * longer sentence.
 */
public final class KnowledgeText {

    /**
     * Question and filler words that say nothing about the subject (folded): {@code FaqMatcher.COMMON} of feature/faq
     * (package-private there, so copied), plus "cach" (cách), "may" (mấy) and "muon" (muốn), which a question holds
     * whatever it asks. "the" stays common as in FaqMatcher ("thế"); "thẻ cư trú" is still found by its word pairs.
     */
    public static final Set<String> COMMON = Set.of(
            "a", "ah", "ai", "anh", "ban", "bao", "bi", "biet", "bn", "cac", "can", "chi", "cho", "chu", "chua", "co",
            "cua", "cung", "da", "dang", "dau", "day", "dc", "de", "den", "di", "do", "du", "duoc", "em", "gi", "giup",
            "hay", "hoc", "hoi", "j", "k", "khi", "khong", "ko", "la", "lam", "lau", "len", "ma", "minh", "moi", "mot",
            "nao", "nay", "nen", "neu", "nguoi", "nha", "nhat", "nhe", "nhieu", "nhu", "nhung", "ntn", "o", "oi",
            "phai", "ra", "roi", "sang", "sao", "se", "sinh", "the", "thi", "thoi", "toi", "tu", "va", "vao", "vay",
            "ve", "vi", "viet", "voi", "z",
            "cach", "may", "muon");

    /**
     * The question words of {@link #COMMON} as they are written with their accents: a word typed with accents is a
     * question word only when it is one of these ("người", "làm", "đâu"), so "thẻ", "vé", "đau", "nhà", "đăng",
     * "vay", "thời" typed with accents are words of the subject although they fold to common words ("the", "ve",
     * "dau", "nha", "dang", "vay", "thoi"). The second line: fillers of a question typed with accents ("cả… lẫn", "cùng
     * lúc", "xem", "hơn", "khoảng", "đầy" of "đầy đủ ra") whose letters without accents are words of a subject ("cá",
     * "lần", "lục"), so only {@link #COMMON} keeps them for text typed without accents. Compared by
     * {@link #accentKey}.
     */
    static final Set<String> ACCENTED_COMMON = Set.of(
            "ah", "ai", "anh", "bạn", "bao", "bị", "biết", "bn", "các", "cần", "chỉ", "chị", "chi", "cho", "chứ",
            "chưa", "có", "của", "cũng", "đã", "dạ", "đang", "đâu", "đây", "đấy", "dc", "để", "đến", "đi", "đó", "do",
            "đỡ", "du", "đủ", "dù", "được", "em", "gì", "giúp", "hay", "học", "hỏi", "hơi", "khi", "không", "ko",
            "là", "làm", "lâu", "lên", "mà", "mình", "mới", "mỗi", "mọi", "một", "nào", "này", "nay", "nên", "nếu",
            "người", "nha", "nhá", "nhật", "nhất", "nhé", "nhỉ", "nhiều", "nhiêu", "như", "những", "nhưng", "ntn",
            "ơi", "phải", "ra", "rồi", "sang", "sao", "sẽ", "sinh", "thế", "thì", "thôi", "tôi", "tới", "từ", "tự",
            "và", "vào", "vậy", "về", "vì", "việt", "viết", "với", "cách", "mấy", "muốn", "hả", "vâng", "ấy", "kia",
            "cả", "lẫn", "cùng", "lúc", "hẳn", "xem", "hơn", "khoảng", "lắm", "rất", "quá", "nữa", "luôn", "thật",
            "đều", "vừa", "hết", "gồm", "đầy");
    private static final Set<String> ACCENTED_COMMON_KEYS = ACCENTED_COMMON.stream().map(KnowledgeText::accentKey)
            .collect(Collectors.toUnmodifiableSet());
    /** The five tone marks (NFD): moved to the end by {@link #accentKey}. */
    private static final String TONE_MARKS = "̣̀́̃̉";

    private static final Pattern WORD_SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** One Vietnamese syllable without accents: initial consonant, one to three vowels, final consonant. */
    private static final Pattern SYLLABLE = Pattern.compile(
            "(ngh|ng|nh|ch|gh|gi|kh|ph|qu|th|tr|[bcdghklmnpqrstvx])?[aeiouy]{1,3}(ch|ng|nh|[cmnpt])?");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /**
     * One word of a question as the search weighs it.
     *
     * @param folded   the word as {@link #tokens} gives it
     * @param accent   {@link #accentKey} of the word as typed when it was typed with Vietnamese accents (then a passage
     *                 holds it only with the same accents: "mưa" is not "mua"), null otherwise (any accents match)
     * @param content  a word of the subject: Japanese, or two characters or more and not a question word
     *                 ({@link #COMMON}; {@link #ACCENTED_COMMON} for a word typed with accents)
     */
    public record Term(String folded, String accent, boolean content) {

        /** True when {@code words} ({@link #tokens}) and {@code accents} ({@link #accentKeys}) hold this word. */
        public boolean in(Set<String> words, Set<String> accents) {
            return words.contains(folded) && (accent == null || accents.contains(accent));
        }
    }

    private KnowledgeText() {
    }

    /**
     * The words of a question in order, with how they were typed (see {@link Term}). Same length and order as
     * {@link #tokens}.
     */
    public static List<Term> terms(String text) {
        List<String> folded = tokens(text);
        List<String> accented = accentedTokens(text);
        boolean aligned = folded.size() == accented.size();
        List<Term> terms = new ArrayList<>(folded.size());
        for (int i = 0; i < folded.size(); i++) {
            String word = folded.get(i);
            String typed = aligned ? accented.get(i) : word;
            boolean marked = !isJapanese(word.codePointAt(0)) && VietnameseText.hasDiacritics(typed);
            boolean content = marked
                    ? word.codePointCount(0, word.length()) >= 2 && !ACCENTED_COMMON_KEYS.contains(accentKey(typed))
                    : meaningful(word);
            terms.add(new Term(word, marked ? accentKey(typed) : null, content));
        }
        return terms;
    }

    /** True when the text holds a word of a subject ({@link Term#content}): "visa", "đau", "ゴミ"; not "đi", "???". */
    public static boolean hasContent(String text) {
        return terms(text).stream().anyMatch(Term::content);
    }

    /**
     * The word as typed with its accents, the tone mark moved to the end, so the two ways of placing it compare
     * equal ("hóa" / "hoá", "thủy" / "thuỷ") while other accents stay apart ("mưa" ≠ "mua", "lạnh" ≠ "lãnh").
     */
    public static String accentKey(String word) {
        String nfd = Normalizer.normalize(word.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder base = new StringBuilder(nfd.length());
        char tone = 0;
        for (int i = 0; i < nfd.length(); i++) {
            char c = nfd.charAt(i);
            if (TONE_MARKS.indexOf(c) >= 0) {
                tone = c;
            } else {
                base.append(c);
            }
        }
        String key = Normalizer.normalize(base, Normalizer.Form.NFC);
        return tone == 0 ? key : key + '\'' + (TONE_MARKS.indexOf(tone) + 1);
    }

    /** {@link #accentKey} of every word of a text that carries Vietnamese accents (the others need none). */
    public static Set<String> accentKeys(String text) {
        Set<String> keys = new HashSet<>();
        for (String word : accentedTokens(text)) {
            if (!isJapanese(word.codePointAt(0)) && VietnameseText.hasDiacritics(word)) {
                keys.add(accentKey(word));
            }
        }
        return keys;
    }

    /**
     * True when the text holds at least one of the question's words of a subject, as {@link Term#in} reads it; true
     * too when the question has none ("ở đâu?" has nothing a passage must hold).
     */
    public static boolean holdsAnyContent(List<Term> question, String text) {
        List<Term> content = question.stream().filter(Term::content).toList();
        if (content.isEmpty()) {
            return true;
        }
        Set<String> words = new HashSet<>(tokens(text));
        Set<String> accents = accentKeys(text);
        return content.stream().anyMatch(term -> term.in(words, accents));
    }

    /** The words of a text in order (see the class comment); empty for null or blank text. */
    public static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return new ArrayList<>();
        }
        return split(VietnameseText.foldKeepingKanaMarks(text));
    }

    /**
     * The same words with their Vietnamese accents kept (NFC, lower case): "động đất" → [động, đất], so a question typed
     * with accents can prefer the passages that hold its words exactly ("đồng đặt" folds to the same "dong dat").
     */
    public static List<String> accentedTokens(String text) {
        if (text == null || text.isBlank()) {
            return new ArrayList<>();
        }
        return split(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
    }

    private static List<String> split(String folded) {
        List<String> tokens = new ArrayList<>();
        StringBuilder japanese = new StringBuilder();
        StringBuilder word = new StringBuilder();
        int i = 0;
        while (i < folded.length()) {
            int cp = folded.codePointAt(i);
            if (isJapanese(cp)) {
                flushWord(word, tokens);
                japanese.appendCodePoint(cp);
            } else {
                flushJapanese(japanese, tokens);
                if (Character.isLetterOrDigit(cp)) {
                    word.appendCodePoint(cp);
                } else {
                    flushWord(word, tokens);
                }
            }
            i += Character.charCount(cp);
        }
        flushWord(word, tokens);
        flushJapanese(japanese, tokens);
        return tokens;
    }

    /** True for a word the search weighs: Japanese, or two characters or more and not a question word. */
    public static boolean meaningful(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        return isJapanese(token.codePointAt(0)) || token.codePointCount(0, token.length()) >= 2 && !COMMON.contains(token);
    }

    /**
     * {@link #meaningful} for a word of {@link #accentedTokens}: a word with Vietnamese accents is a question word only
     * when it is one of {@link #ACCENTED_COMMON} ("làm", "đâu"; not "thẻ", "đau").
     */
    public static boolean meaningfulAccented(String token) {
        String folded = VietnameseText.foldKeepingKanaMarks(token);
        if (!folded.isEmpty() && !isJapanese(folded.codePointAt(0)) && VietnameseText.hasDiacritics(token)) {
            return folded.codePointCount(0, folded.length()) >= 2 && !ACCENTED_COMMON_KEYS.contains(accentKey(token));
        }
        return meaningful(folded);
    }

    /**
     * True when a folded word has the shape of one Vietnamese syllable ("khu", "bien", "nguyen"); not a loanword or
     * term of several syllables ("visa", "gomi", "nenkin", "konbini") nor an abbreviation ("atm", "jlpt").
     */
    public static boolean vietnameseSyllable(String folded) {
        return folded != null && SYLLABLE.matcher(folded).matches();
    }

    /** True when both words come from the same kind of run (two Japanese pairs, or two Latin words). */
    public static boolean sameScript(String a, String b) {
        return isJapanese(a.codePointAt(0)) == isJapanese(b.codePointAt(0));
    }

    /** Han, Hiragana, Katakana (incl. the long-vowel mark ー and half-width katakana). */
    static boolean isJapanese(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || cp == 0x30FC || cp == 0xFF70 || cp == 0x3005;
    }

    /** NFC, single spaces, trimmed: the form whose hash tells whether a passage changed. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return SPACES.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll(" ").strip();
    }

    /** Lower-case {@link #normalize}: two passages with this equal are the same passage (indexed once). */
    public static String dedupeKey(String content) {
        return sha256(normalize(content).toLowerCase(Locale.ROOT));
    }

    /** Hex SHA-256 of the UTF-8 bytes. */
    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    private static void flushWord(StringBuilder word, List<String> tokens) {
        if (word.isEmpty()) {
            return;
        }
        for (String part : WORD_SPLIT.split(word)) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        word.setLength(0);
    }

    private static void flushJapanese(StringBuilder run, List<String> tokens) {
        if (run.isEmpty()) {
            return;
        }
        int[] cps = run.codePoints().toArray();
        if (cps.length == 1) {
            tokens.add(new String(cps, 0, 1));
        } else {
            for (int i = 0; i + 1 < cps.length; i++) {
                tokens.add(new String(cps, i, 2));
            }
        }
        run.setLength(0);
    }
}
