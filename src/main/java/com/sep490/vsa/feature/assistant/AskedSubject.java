package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText.Term;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Whether a question says what it is about. "Cần mang theo những giấy tờ nào?" or "Cái thẻ của em bị vấn đề rồi, giờ
 * làm sao?" name only an aspect (papers, a fee, a deadline, "a card"), so they are about whatever was asked before, and
 * alone they can only be asked back: searched alone, the first one was answered from the papers to prepare before
 * leaving for Japan, right after a question on a lost residence card (retest TC030), and the second one found nothing
 * (TC026). Words that name a subject of the guides on their own ("rác", "visa", "đăng ký", "gia hạn", "cọc") are never
 * aspects.
 * <p>
 * In a text typed with accents a word is compared as it was typed ("giá" is an aspect, the "gia" of "gia đình" is not);
 * in a text typed without, any accents fit.
 */
final class AskedSubject {

    private static final Set<String> ASPECTS = Set.of(
            "giấy", "tờ", "hồ", "sơ", "đơn", "mẫu", "mang", "theo", "chuẩn", "bị", "thủ", "tục", "bước", "quy", "trình",
            "phí", "lệ", "tiền", "giá", "tốn", "tổng", "cộng", "đóng", "trả", "nộp", "gửi", "lấy", "nhận", "điền",
            "hạn", "chót", "thời", "gian", "ngày", "giờ", "bây", "sớm", "muộn", "trước", "sau", "kết", "quả",
            "chỗ", "nơi", "việc", "từng", "loại", "gồm", "cái", "thứ", "chi", "tiết", "cụ", "thể", "thông", "tin",
            "điều", "kiện", "tối", "thiểu", "đa", "mất", "hỏng", "lỗi", "sai", "vấn", "đề", "trục", "trặc", "sự", "cố",
            "thẻ", "sắp", "còn", "online", "ok");
    /** Subjects written with words of the list above: "sự kiện" is no "sự cố", "gửi tiền" is a matter of its own. */
    private static final Set<String> SUBJECTS = Set.of("gia hạn", "thời tiết", "sự kiện", "gửi tiền", "tiền gửi",
            "nhận tiền", "mất tiền", "đơn giá");

    private static final Set<String> ASPECT_KEYS = keys(ASPECTS);
    private static final Set<String> ASPECTS_FOLDED = folded(ASPECTS);
    private static final Set<String> SUBJECT_KEYS = keys(SUBJECTS);
    private static final Set<String> SUBJECTS_FOLDED = folded(SUBJECTS);

    private AskedSubject() {
    }

    /**
     * True for a question of two words or more holding aspects only: at least one word the search weighs, and every
     * one of them an aspect. Not for a single word, which is a topic ("thẻ", "tiền"), nor for one without any word of
     * content ("ở đâu?"), which {@link KnowledgeText#hasContent} already tells.
     */
    static boolean missing(String question) {
        List<Term> terms = KnowledgeText.terms(question);
        return terms.size() >= 2 && terms.stream().anyMatch(Term::content) && names(question, terms).isEmpty();
    }

    /** True when the text holds a word naming a subject of its own. */
    static boolean named(String text) {
        return !names(text, KnowledgeText.terms(text)).isEmpty();
    }

    /** True when the only subject the text names is a place ("Vậy ở Tokyo thì sao?"). */
    static boolean onlyPlace(String text) {
        List<String> names = names(text, KnowledgeText.terms(text));
        return !names.isEmpty() && names.stream().allMatch(JapanPlaces::isPlace);
    }

    /** True when the question speaks of a card ("thẻ") without saying which. */
    static boolean card(String question) {
        String card = KnowledgeText.accentKey("thẻ");
        return KnowledgeText.terms(question).stream().anyMatch(term -> card.equals(term.accent()));
    }

    /** The words (or pairs of {@link #SUBJECTS}) naming a subject, folded. */
    private static List<String> names(String text, List<Term> terms) {
        boolean accented = VietnameseText.hasDiacritics(text);
        Predicate<Term> aspect = term -> accented ? ASPECT_KEYS.contains(key(term))
                : ASPECTS_FOLDED.contains(term.folded());
        List<String> names = new ArrayList<>();
        for (int i = 0; i < terms.size(); i++) {
            Term term = terms.get(i);
            if (term.content() && !aspect.test(term)) {
                names.add(term.folded());
            }
            if (i + 1 < terms.size()) {
                Term next = terms.get(i + 1);
                String folded = term.folded() + " " + next.folded();
                if (accented ? SUBJECT_KEYS.contains(key(term) + " " + key(next)) : SUBJECTS_FOLDED.contains(folded)) {
                    names.add(folded);
                }
            }
        }
        return names;
    }

    /** The word as typed: with its accents, or bare. */
    private static String key(Term term) {
        return term.accent() == null ? term.folded() : term.accent();
    }

    private static Set<String> keys(Set<String> phrases) {
        return phrases.stream().map(phrase -> KnowledgeText.accentedTokens(phrase).stream()
                .map(KnowledgeText::accentKey).collect(Collectors.joining(" "))).collect(Collectors.toUnmodifiableSet());
    }

    private static Set<String> folded(Set<String> phrases) {
        return phrases.stream().map(phrase -> String.join(" ", KnowledgeText.tokens(phrase)))
                .collect(Collectors.toUnmodifiableSet());
    }
}
