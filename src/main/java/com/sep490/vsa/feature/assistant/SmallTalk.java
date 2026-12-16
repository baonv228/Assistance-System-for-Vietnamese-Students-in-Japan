package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a Member says to Trợ lý Senpai that is not a question: a greeting, thanks, a call for help without saying what
 * about, "bạn là ai", "ok", "tạm biệt". Such a message is answered by the assistant itself, without searching the
 * knowledge base or asking the model, and does not count towards the day's questions. Only a whole message of such
 * words is small talk ("chào bạn", "cảm ơn nhiều nha", "xin chaof"): "chào bạn, mất thẻ cư trú thì sao?" is a question,
 * searched without its greeting ({@link #withoutCourtesy}).
 * <p>
 * Words are compared without accents (a short message of these words has no other reading), after leaving out
 * particles, pronouns and the assistant's name ({@link #FILLERS}); a Telex tone letter left at the end of a word
 * ("chaof", "camr") is read without it.
 */
final class SmallTalk {

    /** What the message is, the most useful answer first when a message holds several ("chào, giúp mình với"). */
    enum Kind {
        HELP, WHO, THANKS, BYE, GREETING, ACK
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    /** Telex tone and mark letters a word may keep when the keyboard did not turn them into accents. */
    private static final Pattern TELEX_TAIL = Pattern.compile("[sfrxjwz]$");

    /** Words left out before the phrases are compared (folded): particles, pronouns, the assistant's name. */
    static final Set<String> FILLERS = Set.of("a", "ah", "oi", "nhe", "nha", "nhaa", "nhi", "ha", "ne", "ban",
            "minh", "em", "toi", "anh", "chi", "to", "tui", "cac", "moi", "nguoi", "senpai", "sempai", "tro", "ly",
            "ad", "admin", "bot", "nhieu", "luon", "voi", "me", "so", "much", "very", "u", "you", "rat", "vay", "day",
            "z", "the");
    /** Particles left out at the end of a question ("… cần gì ạ", "… nhé"). */
    private static final Set<String> PARTICLES = Set.of("a", "ah", "oi", "nhe", "nha", "nhaa", "nhi", "ha", "ne");

    /** Whole phrases (folded, fillers left out) and what they are. */
    static final Map<String, Kind> PHRASES = phrases();

    /** Words of the phrases, for the Telex rule. */
    private static final Set<String> VOCABULARY = vocabulary();
    private static final int LONGEST_PHRASE = 4;
    /** At most this many words for a message to be small talk at all. */
    private static final int MAX_WORDS = 12;

    /** Leading words that greet or call the assistant before a question, as words of {@link #PHRASES} or names. */
    private static final Set<String> CALLS = Set.of("senpai", "sempai", "tro", "ly", "ad", "admin", "bot", "oi", "a",
            "ban", "minh", "em", "cac", "moi", "nguoi", "nha", "nhe");
    /** Phrases left out in front of a question; at its end only thanks (and particles) are. */
    private static final Set<Kind> LEADING = Set.of(Kind.GREETING, Kind.THANKS);

    private SmallTalk() {
    }

    /** What the message is, or null when it is (or holds) a question. */
    static Kind detect(String message) {
        List<String> words = words(message);
        if (words.isEmpty() || words.size() > MAX_WORDS) {
            return null;
        }
        List<String> rest = words.stream().filter(w -> !FILLERS.contains(w)).toList();
        if (rest.isEmpty()) {
            return null;
        }
        Kind best = null;
        int i = 0;
        while (i < rest.size()) {
            int matched = 0;
            Kind kind = null;
            for (int n = Math.min(LONGEST_PHRASE, rest.size() - i); n >= 1 && matched == 0; n--) {
                kind = PHRASES.get(String.join(" ", rest.subList(i, i + n)));
                if (kind != null) {
                    matched = n;
                }
            }
            if (matched == 0) {
                return null;
            }
            if (best == null || kind.ordinal() < best.ordinal()) {
                best = kind;
            }
            i += matched;
        }
        return best;
    }

    /**
     * The question without the greeting or call in front of it and the thanks after it ("Chào bạn, cho mình hỏi gia
     * hạn visa cần gì? Cảm ơn nhiều" → "cho mình hỏi gia hạn visa cần gì?"), so these words, which no passage holds,
     * do not weigh in the search. The question itself when it holds nothing else.
     */
    static String withoutCourtesy(String question) {
        if (question == null || question.isBlank()) {
            return question;
        }
        String text = Normalizer.normalize(question, Normalizer.Form.NFC);
        List<int[]> spans = new ArrayList<>();
        List<String> words = new ArrayList<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            spans.add(new int[]{matcher.start(), matcher.end()});
            words.add(read(matcher.group()));
        }
        int from = 0;
        int to = words.size();
        boolean changed = true;
        while (changed && from < to) {
            changed = false;
            int n = courtesyAt(words, from, to, true);
            if (n > 0) {
                from += n;
                changed = true;
            }
        }
        changed = true;
        while (changed && from < to) {
            changed = false;
            int n = courtesyAt(words, from, to, false);
            if (n > 0) {
                to -= n;
                changed = true;
            }
        }
        if (from >= to || from == 0 && to == words.size()
                || words.subList(from, to).stream().allMatch(FILLERS::contains)) {
            return question;
        }
        int start = spans.get(from)[0];
        int end = to < words.size() ? textEnd(text, spans.get(to - 1)[1]) : text.length();
        return text.substring(start, end).strip();
    }

    /** The end of the last word kept and the signs right after it ("cần gì?" keeps its "?"), up to the next space. */
    private static int textEnd(String text, int end) {
        int i = end;
        while (i < text.length() && !Character.isWhitespace(text.charAt(i)) && !Character.isLetterOrDigit(
                text.charAt(i))) {
            i++;
        }
        return i;
    }

    /**
     * How many words at the start ({@code leading}) or the end of words[from, to) are a call or a courtesy phrase:
     * a greeting, a name or particle in front; thanks or an "ok" at the end. 0 for none.
     */
    private static int courtesyAt(List<String> words, int from, int to, boolean leading) {
        for (int n = Math.min(LONGEST_PHRASE + 1, to - from); n >= 1; n--) {
            List<String> part = leading ? words.subList(from, from + n) : words.subList(to - n, to);
            // Compared as detect reads a message ("cảm ơn nhiều" = "cảm ơn"), but the word next to the question
            // is a word of the phrase: "hello thẻ cư trú" keeps "thẻ" ("the" is a filler of "bạn là ai thế")
            String inner = leading ? part.get(part.size() - 1) : part.get(0);
            Kind kind = FILLERS.contains(inner) ? null
                    : PHRASES.get(String.join(" ", part.stream().filter(w -> !FILLERS.contains(w)).toList()));
            boolean courtesy = kind != null && (leading ? LEADING.contains(kind) : kind == Kind.THANKS);
            if (courtesy || n == 1 && leading && CALLS.contains(part.get(0)) && from + 1 < to
                    && isCall(words, from, to)) {
                return n;
            }
        }
        if (!leading && PARTICLES.contains(words.get(to - 1)) && to - 1 > from) {
            return 1;
        }
        return 0;
    }

    /** A name or particle in front counts only when a greeting or call is right before or after it. */
    private static boolean isCall(List<String> words, int from, int to) {
        String word = words.get(from);
        if (Set.of("senpai", "sempai", "ad", "admin", "bot").contains(word)) {
            return true;
        }
        if ("tro".equals(word)) {
            return from + 1 < to && "ly".equals(words.get(from + 1));
        }
        // "ơi", "ạ", "bạn", "mọi người"… only after a greeting or name already left out: a question may start with
        // "bạn" ("bạn ơi cho mình hỏi" is fine, "bạn bè" is not)
        return from > 0 || from + 1 < to && "oi".equals(words.get(from + 1));
    }

    /** The words of a message, folded, Telex tails read away. */
    private static List<String> words(String message) {
        if (message == null) {
            return List.of();
        }
        List<String> words = new ArrayList<>();
        Matcher matcher = WORD.matcher(Normalizer.normalize(message, Normalizer.Form.NFC));
        while (matcher.find()) {
            words.add(read(matcher.group()));
        }
        return words;
    }

    /** One word folded; "chaof" → "chao" when the word without its last letter is a word of the phrases. */
    private static String read(String word) {
        String folded = VietnameseText.fold(word);
        if (!VOCABULARY.contains(folded) && folded.length() > 2 && TELEX_TAIL.matcher(folded).find()) {
            String shorter = folded.substring(0, folded.length() - 1);
            if (VOCABULARY.contains(shorter)) {
                return shorter;
            }
        }
        return folded;
    }

    /** The answer to a message of this kind. */
    static String reply(Kind kind, boolean documents) {
        return switch (kind) {
            case GREETING -> "Chào bạn! Mình là Trợ lý Senpai. Mình trả lời câu hỏi về cuộc sống, học tập, làm thêm và"
                    + " thủ tục ở Nhật dựa trên Cẩm nang và Câu hỏi thường gặp của Senpai ơi, kèm nguồn để bạn tự kiểm"
                    + " tra. Bạn cứ hỏi cụ thể nhé, ví dụ:";
            case HELP -> "Mình sẵn sàng giúp bạn! Bạn đang cần hỏi về chuyện gì? Hãy kể cụ thể một chút, ví dụ “làm"
                    + " mất thẻ cư trú”, “gia hạn visa” hay “đăng ký địa chỉ”, mình sẽ tìm trong Cẩm nang cho"
                    + " bạn.\nNếu bạn hoặc ai đó đang gặp nguy hiểm, hãy gọi ngay 110 (cảnh sát) hoặc 119 (cấp cứu,"
                    + " cứu hỏa).";
            case WHO -> "Mình là Trợ lý Senpai của Senpai ơi. Mình trả lời câu hỏi về cuộc sống và thủ tục ở Nhật,"
                    + " chỉ dựa trên Cẩm nang và Câu hỏi thường gặp đã được kiểm duyệt, và luôn ghi nguồn."
                    + (documents ? " Mình cũng đọc và giải thích giúp ảnh thư từ, giấy tờ tiếng Nhật (bấm “Đọc giấy"
                    + " tờ”)." : "")
                    + " Điều gì kho chưa có, bạn có thể hỏi cộng đồng ở Hỏi-Đáp.";
            case THANKS -> "Không có gì đâu bạn! Nếu còn thắc mắc gì về cuộc sống ở Nhật, bạn cứ hỏi mình nhé.";
            case BYE -> "Tạm biệt bạn! Khi cần, bạn cứ quay lại hỏi mình nhé.";
            case ACK -> "Ok bạn! Cần hỏi thêm gì bạn cứ nhắn mình nhé.";
        };
    }

    /** True when the answer of this kind ends with example questions to tap ({@link AssistantService#SUGGESTIONS}). */
    static boolean offersQuestions(Kind kind) {
        return kind == Kind.GREETING || kind == Kind.HELP || kind == Kind.WHO;
    }

    private static Map<String, Kind> phrases() {
        Map<String, Kind> map = new HashMap<>();
        put(map, Kind.GREETING, "chao", "xin chao", "chao buoi sang", "chao buoi chieu", "chao buoi toi", "hello",
                "helo", "hellu", "hi", "hii", "hey", "alo", "allo", "yo", "hola", "good morning",
                "good afternoon", "good evening", "konnichiwa", "konichiwa", "ohayo", "ohayou", "こんにちは", "おはよう",
                "おはようございます", "こんばんは", "xin chao buoi sang");
        put(map, Kind.THANKS, "cam on", "camon", "cam on lam", "xin cam on", "thanks", "thank", "thank you",
                "thanks you", "thankyou", "thx", "tks", "ty", "arigato", "arigatou", "ありがとう", "ありがとうございます",
                "cam ta");
        put(map, Kind.HELP, "help", "giup", "giup do", "giup voi", "giup do voi", "can giup", "can giup do",
                "can tro giup", "can ho tro", "ho tro", "xin giup", "xin giup do", "can su giup do", "giup em",
                "cuu tro", "tro giup", "cuu");
        put(map, Kind.WHO, "la ai", "ten gi", "who are you", "what can you do", "lam duoc gi", "giup duoc gi",
                "co the lam gi", "lam gi duoc", "biet lam gi", "co the giup gi", "ho tro duoc gi", "biet gi");
        put(map, Kind.BYE, "tam biet", "bye", "bye bye", "goodbye", "good bye", "hen gap lai", "see you",
                "sayonara", "さようなら", "chao tam biet");
        put(map, Kind.ACK, "ok", "oke", "okay", "okie", "oki", "okey", "uk", "uh", "um", "uhm", "vang", "da", "duoc",
                "duoc roi", "ok roi", "hieu roi", "da hieu", "biet roi", "tot", "tot qua", "tuyet", "tuyet voi",
                "hay qua", "great", "nice", "cool", "da vang");
        return Map.copyOf(map);
    }

    /** Each phrase folded and without its fillers, as {@link #detect} reads a message. */
    private static void put(Map<String, Kind> map, Kind kind, String... phrases) {
        for (String phrase : phrases) {
            List<String> words = new ArrayList<>();
            Matcher matcher = WORD.matcher(phrase);
            while (matcher.find()) {
                String word = VietnameseText.fold(matcher.group());
                if (!FILLERS.contains(word)) {
                    words.add(word);
                }
            }
            if (!words.isEmpty()) {
                map.putIfAbsent(String.join(" ", words), kind);
            }
        }
    }

    private static Set<String> vocabulary() {
        Set<String> words = new HashSet<>(FILLERS);
        for (String phrase : PHRASES.keySet()) {
            words.addAll(List.of(phrase.split(" ")));
        }
        return Set.copyOf(words);
    }
}
