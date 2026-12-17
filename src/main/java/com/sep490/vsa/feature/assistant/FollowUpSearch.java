package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * What "Trợ lý Senpai" searches for a question asked right after another one in the same conversation. Public and
 * free of side effects, so the evaluation ({@code feature/assistant/eval}) runs this very rule over its own search.
 * <ul>
 *   <li>A question that refers back by its words ({@link Kind#WORDED}: it starts with "còn", "thế", "vậy", "nếu",
 *       "thì", "nó", "cái đó", "ở đó"… or holds "nó", "đó", "đấy", "ấy") is searched together with the previous
 *       question first ("Thế có mất phí không?" after a question about a lost residence card). That joined search is
 *       used when it is sure, unless the question alone keeps to a subject of its own that the joined search lost: at
 *       least {@value #ONE_SUBJECT} of its {@code topK} passages come from one document, and none of them from the
 *       joined search's best document ("Còn gia hạn visa thì sao?" after "Cách phân loại rác ở Nhật?" stays on the
 *       visa guide). When the joined search is not sure, the question alone.</li>
 *   <li>Any other question is searched alone first, as before: only a short one (at most {@value #SHORT_WORDS} words,
 *       {@link Kind#SHORT}) that finds nothing sure is searched again together with the previous question, kept when
 *       that is sure and its passages hold one of the short question's own words of a subject ({@link Found#holdsAsked}:
 *       "phí bao nhiêu?" after a question about renewing a visa; not "đau" after "visa", whose joined search is sure of
 *       the visa only). So a new topic is never pushed out by an earlier one ("Gia hạn visa cần chuẩn bị gì?" right
 *       after "Cách phân loại rác ở Nhật?" is searched alone).</li>
 *   <li>The question alone is searched without its opening follow-up words ({@link #withoutOpener}: "Còn gia hạn
 *       visa thì sao?" → "gia hạn visa thì sao?"), which say nothing about the subject but weigh on the keyword
 *       coverage ("còn" is not a question word of the search). Only in a text typed with accents: "con", "the",
 *       "thi" without accents may be "con", "thẻ", "thi".</li>
 * </ul>
 * Measured with the offline evaluation (docs/assistant/evaluation.md): the rule of before found the expected document
 * first for 5 of the 9 follow-ups, this one for 6, and the questions asked without a previous one are unchanged.
 */
public final class FollowUpSearch {

    /** A question of at most this many words (Vietnamese syllables) may lean on the previous one ("Còn ở ga?"). */
    public static final int SHORT_WORDS = 4;
    /** Passages of one document, among the question alone's, that make it keep to a subject of its own. */
    public static final int ONE_SUBJECT = 3;
    /** What joins the previous question and the follow-up in the joined search. */
    public static final String JOINER = "\n";
    /** Opening follow-up words left out of the question alone, one after the other ("Thế còn …"). */
    static final int OPENERS_DROPPED = 3;

    static final Set<String> OPENERS = Set.of("còn", "vậy", "thế", "nếu", "thì", "nó", "rồi", "nhưng",
            "cái đó", "cái này", "chỗ đó", "ở đó", "như vậy", "sau đó", "ngoài ra", "trường hợp");
    static final Set<String> OPENERS_UNACCENTED = Set.of("con", "vay", "the", "neu", "thi", "no", "nhung",
            "cai do", "cai nay", "cho do", "o do", "nhu vay", "sau do", "ngoai ra", "truong hop");
    /** Words that point back at something said before, anywhere in a text typed with accents. */
    static final Set<String> REFERRING = Set.of("nó", "đó", "đấy", "ấy");

    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** A leading opener (two words first) and the signs and spaces after it. */
    private static final Pattern OPENER = Pattern.compile("^(?:" + String.join("|", OPENERS.stream()
            .sorted((a, b) -> b.length() - a.length()).toList()) + ")(?![\\p{L}\\p{N}])[\\s\\p{Z}\\p{P}]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private FollowUpSearch() {
    }

    /** How a question may lean on the one before it. */
    public enum Kind {
        /** A question of its own. */
        NONE,
        /** Only short ({@value #SHORT_WORDS} words or fewer). */
        SHORT,
        /** Refers back by its words: an opener or a referring word (see the class comment). */
        WORDED
    }

    /**
     * One search as this rule reads it.
     *
     * @param sure       the search found passages good enough to answer from
     * @param documents  the document of each passage, best first (any key that tells documents apart)
     * @param holdsAsked the passages hold at least one word of a subject of the question asked (not of the previous
     *                   one), or that question has none ("ở đâu?")
     */
    public record Found(boolean sure, List<String> documents, boolean holdsAsked) {

        public Found {
            documents = documents == null ? List.of() : List.copyOf(documents);
        }

        /** A search whose passages are taken to hold the question's words. */
        public Found(boolean sure, List<String> documents) {
            this(sure, documents, true);
        }
    }

    /**
     * The search used.
     *
     * @param query  the text searched
     * @param result its result
     * @param joined true when that text is the previous question and this one together
     */
    public record Choice<R>(String query, R result, boolean joined) {
    }

    public static Kind kind(String question) {
        String text = question == null ? "" : question.strip();
        boolean accented = VietnameseText.hasDiacritics(text);
        String lower = accented ? Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                : VietnameseText.fold(text);
        List<String> tokens = NOT_WORD.splitAsStream(lower).filter(t -> !t.isEmpty()).toList();
        if (!tokens.isEmpty()) {
            Set<String> openers = accented ? OPENERS : OPENERS_UNACCENTED;
            if (openers.contains(tokens.get(0))
                    || tokens.size() > 1 && openers.contains(tokens.get(0) + " " + tokens.get(1))) {
                return Kind.WORDED;
            }
            if (accented && tokens.stream().anyMatch(REFERRING::contains)) {
                return Kind.WORDED;
            }
        }
        return words(text) <= SHORT_WORDS ? Kind.SHORT : Kind.NONE;
    }

    /** True when the question may lean on the one before it ({@link Kind#SHORT} or {@link Kind#WORDED}). */
    public static boolean looksLikeFollowUp(String question) {
        return kind(question) != Kind.NONE;
    }

    /** The joined search's text: the previous question and this one on two lines. */
    public static String joined(String previousQuestion, String question) {
        return previousQuestion + JOINER + question;
    }

    /**
     * The question without its opening follow-up words and the signs after them, in a text typed with accents ("Còn
     * gia hạn visa thì sao?" → "gia hạn visa thì sao?", "Thế còn động đất?" → "động đất?"; at most
     * {@value #OPENERS_DROPPED}); the question itself otherwise, and the words kept when nothing else would be left.
     */
    public static String withoutOpener(String question) {
        if (question == null || !VietnameseText.hasDiacritics(question)) {
            return question;
        }
        String original = Normalizer.normalize(question, Normalizer.Form.NFC).strip();
        String text = original;
        for (int i = 0; i < OPENERS_DROPPED; i++) {
            String rest = OPENER.matcher(text).replaceFirst("");
            if (rest.equals(text) || rest.codePoints().noneMatch(Character::isLetterOrDigit)) {
                break;
            }
            text = rest;
        }
        return text.equals(original) ? question : text;
    }

    /**
     * Runs the rule (see the class comment) with {@code search}, which is called once or twice and never with the same
     * text twice.
     *
     * @param question         the question as stored
     * @param previousQuestion the question asked before it in the conversation, null or blank for none
     * @param search           runs one search
     * @param read             how the rule reads a result
     */
    public static <R> Choice<R> search(String question, String previousQuestion, Function<String, R> search,
                                       Function<R, Found> read) {
        String alone = withoutOpener(question);
        if (previousQuestion == null || previousQuestion.isBlank()) {
            return new Choice<>(alone, search.apply(alone), false);
        }
        String joined = joined(previousQuestion, question);
        Kind kind = kind(question);
        if (kind == Kind.WORDED) {
            R together = search.apply(joined);
            Found found = read.apply(together);
            R own = search.apply(alone);
            if (!found.sure() || ownSubject(read.apply(own), found)) {
                return new Choice<>(alone, own, false);
            }
            return new Choice<>(joined, together, true);
        }
        R own = search.apply(alone);
        if (kind == Kind.NONE || read.apply(own).sure()) {
            return new Choice<>(alone, own, false);
        }
        R together = search.apply(joined);
        Found found = read.apply(together);
        return found.sure() && found.holdsAsked() ? new Choice<>(joined, together, true)
                : new Choice<>(alone, own, false);
    }

    /**
     * True when the question alone keeps to a subject of its own that the joined search lost: at least
     * {@value #ONE_SUBJECT} of its passages from one document, and none from the joined search's best document.
     */
    static boolean ownSubject(Found alone, Found joined) {
        if (joined.documents().isEmpty() || alone.documents().contains(joined.documents().get(0))) {
            return false;
        }
        Map<String, Integer> counts = new HashMap<>();
        for (String document : alone.documents()) {
            if (counts.merge(document, 1, Integer::sum) >= ONE_SUBJECT) {
                return true;
            }
        }
        return false;
    }

    /** The space-separated parts holding a letter or a digit. */
    static int words(String text) {
        int count = 0;
        for (String word : (text == null ? "" : text).split(" ")) {
            if (word.codePoints().anyMatch(Character::isLetterOrDigit)) {
                count++;
            }
        }
        return count;
    }
}
