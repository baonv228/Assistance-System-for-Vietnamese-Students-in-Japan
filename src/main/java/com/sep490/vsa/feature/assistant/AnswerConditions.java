package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Conditions an answer may never leave out. The model is told to give a limit with its conditions, but one of them is
 * a matter of losing one's status, so the server checks it too: the 28 hours a week of a student hold only with the
 * permit for activities outside the status (retest TC006: the hours were given without it). When an answer names the
 * limit without the condition and a passage given to the model states it, the condition is added with that passage's
 * marker; nothing is added that no passage states.
 */
final class AnswerConditions {

    /**
     * @param limit     the answer names the limit
     * @param stated    the condition, in the answer or in a passage
     * @param sentence  the line added, without its marker
     */
    private record Condition(Pattern limit, Pattern stated, String sentence) {
    }

    private static final List<Condition> CONDITIONS = List.of(new Condition(
            pattern("(?<!\\p{N})28\\s*(?:giờ|tiếng|h)(?!\\p{L})"),
            pattern("(?:giấy phép|cấp phép|xin phép|được phép)[^.\\n]{0,40}ngoài tư cách|資格外活動|giấy phép làm thêm"),
            "Điều kiện: bạn cần có giấy phép hoạt động ngoài tư cách lưu trú (資格外活動許可) mới được làm thêm"));

    private AnswerConditions() {
    }

    /** The answer, with each condition it leaves out and passage n states added as a last line ending in "[n].". */
    static String complete(String answer, List<RetrievedChunk> passages) {
        String text = answer == null ? "" : Normalizer.normalize(answer, Normalizer.Form.NFC);
        String completed = answer;
        for (Condition condition : CONDITIONS) {
            if (!condition.limit().matcher(text).find() || condition.stated().matcher(text).find()) {
                continue;
            }
            for (int i = 0; i < passages.size(); i++) {
                String content = passages.get(i).content();
                if (content != null && condition.stated().matcher(Normalizer.normalize(content, Normalizer.Form.NFC))
                        .find()) {
                    completed = completed.stripTrailing() + "\n- " + condition.sentence() + " [" + (i + 1) + "].";
                    break;
                }
            }
        }
        return completed;
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(Normalizer.normalize(regex, Normalizer.Form.NFC),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
