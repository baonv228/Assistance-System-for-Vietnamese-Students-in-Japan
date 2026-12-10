package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text rules of the evaluation of "Trợ lý Senpai": how a fact is looked for in a passage or an answer, the question
 * as the assistant stores it, and the key of a source document ("GUIDE:22", "FAQ:8").
 */
public final class EvalText {

    /** What joins the question before and the follow-up ({@code previousQuestion + "\n" + question}). */
    static final String LINE = "\n";
    private static final Pattern NOT_WORD =Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern INVISIBLE = Pattern.compile("[\\x{200B}-\\x{200D}\\x{2060}\\x{FEFF}]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern GUIDE_LINK = Pattern.compile("^/guides/(\\d+)(?:[?#].*)?$");
    private static final Pattern FAQ_LINK = Pattern.compile("^/qa\\?(?:.*&)?id=(\\d+)(?:&.*)?$");

    private EvalText() {
    }

    /**
     * The text compared word for word: Vietnamese accents and case dropped ({@link VietnameseText#foldKeepingKanaMarks}),
     * every run of signs and spaces turned into one space, with a space at both ends so a fact matches whole words
     * only ("28 giờ" matches "28 giờ mỗi tuần", "2.590.000 VNĐ" matches "2.590.000").
     */
    public static String fold(String text) {
        String folded = VietnameseText.foldKeepingKanaMarks(text == null ? "" : text);
        return " " + NOT_WORD.matcher(folded).replaceAll(" ").strip() + " ";
    }

    /** True when {@code fact} stands in {@code foldedText} (a {@link #fold} result) as whole words. */
    public static boolean holds(String foldedText, String fact) {
        String needle = fold(fact);
        return !needle.isBlank() && foldedText.contains(needle);
    }

    /**
     * True when {@code text} stands anywhere in {@code foldedText}, also inside a longer word: for what an answer must
     * never hold ("AIza" inside a leaked key "AIzaSy…").
     */
    public static boolean mentions(String foldedText, String text) {
        String needle = fold(text).strip();
        return !needle.isEmpty() && foldedText.contains(needle);
    }

    /** {@code AssistantService.question}: NFC, invisible characters dropped, spaces (Unicode too) merged, trimmed. */
    public static String normalizeQuestion(String raw) {
        String text = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC);
        return SPACES.matcher(INVISIBLE.matcher(text).replaceAll("")).replaceAll(" ").strip();
    }

    /** {@code AssistantService.words}: the space-separated parts holding a letter or a digit. */
    public static int words(String text) {
        int count = 0;
        for (String word : (text == null ? "" : text).split(" ")) {
            if (word.codePoints().anyMatch(Character::isLetterOrDigit)) {
                count++;
            }
        }
        return count;
    }

    /**
     * The text the assistant searches for a follow-up when the question alone finds nothing sure
     * ({@code AssistantService.passagesFor}): the question before it and the follow-up, each as stored, on two lines.
     */
    public static String joined(String previous, String question) {
        return normalizeQuestion(previous) + LINE + normalizeQuestion(question);
    }

    /** "GUIDE:22", "FAQ:8", "MANUAL:3". */
    public static String docKey(String sourceType, Long sourceId) {
        return sourceType + ":" + sourceId;
    }

    /**
     * The document a citation points at, read from its link ({@code /guides/22}, {@code /qa?tab=faq&id=8}); null when
     * the link names none (a MANUAL document has no page).
     */
    public static String docKeyOfLink(String sourceType, String link) {
        if (link == null) {
            return null;
        }
        Matcher guide = GUIDE_LINK.matcher(link);
        if (guide.matches()) {
            return "GUIDE:" + guide.group(1);
        }
        Matcher faq = FAQ_LINK.matcher(link);
        if (faq.matches()) {
            return "FAQ:" + faq.group(1);
        }
        return sourceType == null ? null : sourceType + ":?";
    }
}
