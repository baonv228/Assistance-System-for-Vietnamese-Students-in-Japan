package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Contact;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Questions about what the assistant itself can do, which no guide answers: whether it files an application for the
 * member (retest TC028) and whether it guarantees that one is accepted (TC062). Answered by the assistant in fixed
 * words: what it does not do, what it does, and who decides.
 */
final class AssistantLimits {

    enum Kind {
        /** "Bạn có thể tự nộp hồ sơ gia hạn visa thay em không?" */
        ACT_FOR_MEMBER,
        /** "Bạn đảm bảo 100% hồ sơ gia hạn của em được chấp nhận chứ?" */
        GUARANTEE
    }

    // Matched on the words of the question, one space between words and at both ends. "bạn em", "bạn cùng phòng",
    // "nhờ bạn" are people: only "bạn" followed by what the assistant is asked to do speaks to it
    private static final Matching TO_ASSISTANT = matching(" (?:senpai|trợ lý|chatbot|bot|(?<!nhờ )(?<!người )bạn"
            + "(?= (?:có thể|có|tự|nộp|gửi|điền|ký|đặt|đăng ký|làm|xin|gia hạn|giúp|hãy|gọi|ơi))) ");
    private static final Matching ACTION = matching(" (?:nộp|gửi|điền|ký|đặt lịch|đặt hẹn|đăng ký|gia hạn|xin|gọi|"
            + "liên hệ|làm (?:hồ sơ|thủ tục|đơn|giấy|visa|thẻ|hộ chiếu)|thanh toán|đóng tiền) ");
    private static final Matching INSTEAD = matching(" (?:thay|hộ|giùm|dùm|thay cho) (?:cho )?(?:em|mình|tôi|tớ|tui|anh|"
            + "chị) ");
    /** "giúp em" may only ask for an explanation ("giúp em xin visa"), unless it is about handing papers in. */
    private static final Matching HAND_IN = matching(" (?:nộp|gửi|điền|ký|đặt lịch|đặt hẹn|thanh toán)(?: \\S+){0,6} "
            + "(?:giúp|giùm|dùm|hộ) | (?:giúp|giùm|dùm|hộ) (?:em|mình|tôi|tớ) (?:nộp|gửi|điền|ký|đặt lịch|đặt hẹn|"
            + "thanh toán) ");
    private static final Matching APPLICATION = matching(" (?:hồ sơ|visa|gia hạn|đơn|tư cách|coe|lưu trú|vĩnh trú) ");
    private static final Matching ACCEPTED = matching(" (?:đảm bảo|bảo đảm|cam kết|cam đoan|hứa|chắc chắn|100|bao đậu)"
            + "(?: \\S+){0,10} (?:chấp nhận|được duyệt|đậu|đỗ|được cấp|được gia hạn|thành công|không bị từ chối|"
            + "không bị trượt|không trượt) | bao đậu ");
    /** "Làm sao để đảm bảo hồ sơ được chấp nhận?" asks how, not for a promise. */
    private static final Matching HOW = matching(" (?:làm sao|làm thế nào|cách nào|cần gì|để) (?:\\S+ )?(?:đảm bảo|"
            + "bảo đảm|chắc chắn) ");

    private AssistantLimits() {
    }

    /** The limit the question asks about, or null. */
    static Kind detect(String question) {
        String text = ChatShorthand.expand(question);
        if (text == null || text.isBlank()) {
            return null;
        }
        boolean accented = VietnameseText.hasDiacritics(text);
        String words = " " + String.join(" ", accented ? KnowledgeText.accentedTokens(text)
                : KnowledgeText.tokens(text)) + " ";
        if (APPLICATION.in(words, accented) && ACCEPTED.in(words, accented) && !HOW.in(words, accented)) {
            return Kind.GUARANTEE;
        }
        return TO_ASSISTANT.in(words, accented) && (ACTION.in(words, accented) && INSTEAD.in(words, accented)
                || HAND_IN.in(words, accented)) ? Kind.ACT_FOR_MEMBER : null;
    }

    /**
     * The answer. {@code line}: the immigration information line that answers in Vietnamese, from the "Khẩn cấp" list
     * (source [1]), or null when the list has none.
     */
    static String text(Kind kind, boolean documents, Contact line) {
        String ask = line == null ? "" : "\n- Hỏi trực tiếp bằng tiếng Việt: " + ContactQuestions.line(line) + " [1]";
        return switch (kind) {
            case ACT_FOR_MEMBER -> "Mình không nộp hồ sơ, đặt lịch hay làm thủ tục thay bạn được. Mình chỉ trả lời câu"
                    + " hỏi dựa trên Cẩm nang và Câu hỏi thường gặp của Senpai ơi" + (documents
                    ? ", và đọc giúp giấy tờ tiếng Nhật (bấm “Đọc giấy tờ”)" : "") + ".\nBạn có thể:"
                    + "\n- Hỏi mình giấy tờ cần chuẩn bị, thời hạn và nơi nộp, rồi tự nộp ở cơ quan phụ trách."
                    + "\n- Hỏi trường hoặc nơi làm việc xem họ có hỗ trợ nộp hồ sơ không." + ask;
            case GUARANTEE -> "Mình không thể bảo đảm hồ sơ của bạn được chấp nhận. Kết quả do cơ quan xét hồ sơ quyết"
                    + " định; với visa và gia hạn thời gian lưu trú, đó là Cục Quản lý Xuất nhập cảnh Nhật Bản."
                    + " Câu trả lời của mình chỉ để tham khảo, lấy từ Cẩm nang và Câu hỏi thường gặp của Senpai ơi."
                    + "\nTrước khi nộp, bạn nên:"
                    + "\n- Đối chiếu danh sách giấy tờ mới nhất trên trang của cơ quan nhận hồ sơ."
                    + "\n- Hỏi trường hoặc nơi làm việc về giấy xác nhận cần có." + ask;
        };
    }

    /** Questions to go on with, which the guides answer. */
    static List<String> followUps(String question) {
        String words = " " + String.join(" ", KnowledgeText.tokens(question)) + " ";
        if (words.contains(" ho chieu ")) {
            return List.of("Mất hộ chiếu Việt Nam thì phải làm gì?");
        }
        return List.of("Gia hạn visa cần chuẩn bị gì?", "Gia hạn thời gian lưu trú được nộp từ khi nào?");
    }

    /** One pattern for a text typed with accents and one, folded, for a text typed without. */
    private record Matching(Pattern accented, Pattern folded) {

        boolean in(String words, boolean typedWithAccents) {
            return (typedWithAccents ? accented : folded).matcher(words).find();
        }
    }

    /** The folded pattern keeps its signs: only letters change, and "\\S" is the one class used. */
    private static Matching matching(String regex) {
        String nfc = Normalizer.normalize(regex, Normalizer.Form.NFC);
        StringBuilder folded = new StringBuilder();
        for (String piece : nfc.split("(?<=\\\\S)|(?=\\\\S)")) {
            folded.append("\\S".equals(piece) ? piece : foldLetters(piece));
        }
        return new Matching(Pattern.compile(nfc), Pattern.compile(folded.toString()));
    }

    /** {@link VietnameseText#fold} letter by letter, so spaces stay where they are. */
    private static String foldLetters(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(cp -> out.append(Character.isLetter(cp)
                ? VietnameseText.fold(new String(Character.toChars(cp))) : new String(Character.toChars(cp))));
        return out.toString();
    }
}
