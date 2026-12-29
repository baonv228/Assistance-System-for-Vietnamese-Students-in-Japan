package com.sep490.vsa.feature.moderation;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Whether a text tells its readers where to go or whom to contact. Wider than the link rule of the filter (BR-22), which
 * leaves out what a member may write (Japanese landlines, a bare @name): here a wrong "yes" only means that a person
 * reads the text instead of the AI deciding alone.
 */
public final class ContactCheck {

    /** Any phone number, landlines and toll-free ones too: "+" or 0, then 8 to 13 digits; not the zeros of an amount. */
    private static final Pattern PHONE = Pattern.compile(
            "(?<!\\d)(?<!\\d[.,])(?:\\+\\d|0)(?:[ \\t.()\\-\\u2010-\\u2015\\u2212\\u30FC]{0,3}\\d){8,13}(?!\\d)");
    /** Eight digits or more in a row: a bank account, a card, a phone number of any country. */
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d{8}");
    /** "@abc_123", "name@mail". */
    private static final Pattern HANDLE = Pattern.compile(
            "(?<![\\p{L}\\p{N}@])@[A-Za-z0-9_.]{3}|[A-Za-z0-9._+-]@[A-Za-z0-9-]{2}");
    /** "fb: Nguyen Van A", "ins = abc"; Zalo, LINE and Telegram ids are the filter's own rule. */
    private static final Pattern ACCOUNT = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:fb|facebook|messenger|ig|ins|insta|instagram|discord|skype|zalo|line|telegram)"
                    + "\\s{0,3}[:=]\\s{0,3}[\\p{L}\\p{N}@]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private ContactCheck() {
    }

    /** True when the text holds a link, a phone or account number, an e-mail address or an account name. */
    public static boolean holdsContact(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (!ContentFilter.links(text).isEmpty() || !ContentFilter.contacts(text).isEmpty()) {
            return true;
        }
        String copy = ContentFilter.unmask(text);
        return List.of(PHONE, LONG_NUMBER, HANDLE, ACCOUNT).stream().anyMatch(pattern -> pattern.matcher(copy).find());
    }
}
