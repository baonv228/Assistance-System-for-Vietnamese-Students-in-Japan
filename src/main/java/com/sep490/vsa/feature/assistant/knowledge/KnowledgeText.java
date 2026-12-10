package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.common.text.VietnameseText;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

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

    private static final Pattern WORD_SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private KnowledgeText() {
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

    /** {@link #meaningful} for a word of {@link #accentedTokens}. */
    public static boolean meaningfulAccented(String token) {
        return meaningful(VietnameseText.foldKeepingKanaMarks(token));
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
