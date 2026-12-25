package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The parts of a question that asks about several things at once ("Em bị mất thẻ cư trú và cần đi khám, em phải chuẩn
 * bị gì cho từng việc?" → "Em bị mất thẻ cư trú", "cần đi khám"): each is searched on its own, because one search of
 * the whole question keeps to the subject its passages match best (retest TC025: the health insurance guide was never
 * found, so the answer said there was nothing about seeing a doctor).
 */
final class QuestionParts {

    /** Searched apart at most; a list of more things keeps the first ones. */
    static final int MAX_PARTS = 3;

    /** Sentence and clause signs, and the words that join two things. */
    private static final Pattern JOINTS = Pattern.compile("[;:?!\\n、。？！]+|[.,]+(?=\\s|$)|(?<![\\p{L}\\p{N}])(?:"
            + Normalizer.normalize("và|với|cũng như|đồng thời|ngoài ra|còn|rồi", Normalizer.Form.NFC)
            + ")(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Two things compared are one question ("PET và lon nhôm bỏ cùng một loại rác được không?"). */
    private static final Pattern COMPARED = Pattern.compile("(?<![\\p{L}\\p{N}])(?:cung (?:mot |1 )?(?:loai|nhom|tui|"
            + "thung|kieu|cho|ngay|nhau)|(?:chung|lan) (?:duoc|voi|nhau|mot)|giong|khac (?:nhau|gi|voi|cho nao))"
            + "(?![\\p{L}\\p{N}])");

    private QuestionParts() {
    }

    /**
     * True when the question compares its things: each is still searched on its own (one of them may be all a guide
     * holds), but the model is asked for one answer.
     */
    static boolean compared(String question) {
        return question != null && COMPARED.matcher(VietnameseText.fold(question)).find();
    }

    /** The parts naming a subject of their own, in order; empty when the question has fewer than two. */
    static List<String> of(String question) {
        if (question == null) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        for (String piece : JOINTS.split(Normalizer.normalize(question, Normalizer.Form.NFC))) {
            String part = piece.strip();
            if (FollowUpSearch.words(part) >= 2 && AskedSubject.named(part) && parts.size() < MAX_PARTS) {
                parts.add(part);
            }
        }
        return parts.size() < 2 ? List.of() : List.copyOf(parts);
    }
}
