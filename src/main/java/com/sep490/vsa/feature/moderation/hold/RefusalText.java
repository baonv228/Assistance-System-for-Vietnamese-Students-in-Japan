package com.sep490.vsa.feature.moderation.hold;

import java.util.Locale;
import java.util.regex.Pattern;

/** The words around a refusal: what the author of held content reads, and the end of a sentence somebody typed. */
final class RefusalText {

    /** A sentence that ends already, a closing quote or bracket after its last sign included. */
    private static final Pattern ENDED = Pattern.compile("[.!?…。！？][”’\"')\\]]?$");

    private RefusalText() {
    }

    /**
     * What stands after "chưa được đăng" ({@link HeldContent#refuse}): ". Lý do: quảng cáo hoặc mời gọi (có từ
     * “casino”). Ghi chú: xem mục 3."
     *
     * @param note the Moderator's own words, "" = none
     */
    static String why(Hold hold, String reason, String note) {
        return ". Lý do: " + reason.substring(0, 1).toLowerCase(Locale.ROOT) + reason.substring(1) + " ("
                + (hold.inMedia() ? "ảnh hoặc video " : "") + "có từ “" + hold.keyword() + "”)."
                + (note.isEmpty() ? "" : " Ghi chú: " + sentence(note));
    }

    /** The text with a full stop, unless it ends a sentence already. */
    static String sentence(String text) {
        return ENDED.matcher(text).find() ? text : text + ".";
    }
}
