package com.sep490.vsa.feature.assistant;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks personal numbers in what the assistant read from a photo of a letter, as "[số]", after the model was asked to
 * do the same (a second layer: the reading is stored and shown). Caught: a My Number (12 digits, alone or as 4-4-4),
 * a residence card number (2 letters, 8 digits, 2 letters), a passport number (1–2 letters and 7 digits) and the one
 * number after a bank-account label (口座番号, "số tài khoản", "account number"). Full-width digits and letters count,
 * and the groups of a number may be separated by any space (the ideographic space U+3000 of Japanese text, no-break
 * spaces) or dash (‐, –, −, ー, －…).
 * <p>
 * A 12-digit number the Member needs to act on the letter stays readable: one whose nearest label before it is a
 * tracking, inquiry, payment, receipt or customer number (お問い合わせ番号, 追跡番号, 払込番号, 受付番号, お客様番号, "mã
 * tra cứu", "mã thanh toán"…), unless a My Number label (個人番号, マイナンバー, "số định danh"…) is nearer. Without a
 * label it is masked: privacy wins when unsure. Amounts ("12,000円", "¥123,456,789,012"), dates ("2026年12月8日",
 * "2026/12/08"), postal codes ("〒123-4567") and office phone numbers ("03-1234-5678") are left alone.
 */
public final class PersonalNumbers {

    public static final String MASK = "[số]";

    private static final String D = "[0-9０-９]";
    private static final String UPPER = "[A-ZＡ-Ｚ]";
    /** Dashes a number's groups may be written with. */
    private static final String DASH = "\\-‐‑‒–—―−ー－";
    /** Between the groups of a number: spaces of every kind (not a line break) or a dash, at most three. */
    private static final String GROUP_GAP = "[\\t\\p{Zs}" + DASH + "]{0,3}";
    /** Spaces of every kind, line breaks too (between a label and its number, before "円"). */
    private static final String ANY_SPACE = "[\\s\\p{Z}]*";
    /**
     * 12 digits, maybe 4-4-4; not part of a longer number ("1,234…", "…012.50", "03-…"), an amount ("…円", "¥…") or a
     * date ("…/…"). A comma or full stop right after it in a sentence is fine.
     */
    private static final Pattern MY_NUMBER = Pattern.compile(
            "(?<![0-9０-９¥￥$/／])(?<![0-9０-９][,，.．" + DASH + "])"
                    + D + "{4}" + GROUP_GAP + D + "{4}" + GROUP_GAP + D + "{4}"
                    + "(?![0-9０-９/／]|[,，.．][0-9０-９]|" + ANY_SPACE + "(?:円|yen|yên|đồng))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern RESIDENCE_CARD = Pattern.compile(
            "(?<![A-Za-zＡ-Ｚａ-ｚ0-9０-９])" + UPPER + "{2}" + D + "{8}" + UPPER + "{2}(?![A-Za-zＡ-Ｚａ-ｚ0-9０-９])");
    private static final Pattern PASSPORT = Pattern.compile(
            "(?<![A-Za-zＡ-Ｚａ-ｚ0-9０-９])" + UPPER + "{1,2}" + D + "{7}(?![A-Za-zＡ-Ｚａ-ｚ0-9０-９])");
    /**
     * The label stays, the one number after it goes: digits, maybe in groups joined by dashes ("0012-3456789"), never
     * a second number after a space ("口座番号 1234567 2026": only 1234567). An account type may stand between
     * ("口座番号（普通）1234567").
     */
    private static final Pattern ACCOUNT = Pattern.compile(
            "((?:口座番号|口座|(?<![\\p{L}\\p{N}])(?:số tài khoản|so tai khoan|số tk|stk|account number|account no\\.?))"
                    + ANY_SPACE + "[:：]?" + ANY_SPACE
                    + "(?:[(（]?(?:普通預金|当座預金|普通|当座|貯蓄|総合)[)）]?" + ANY_SPACE + "[:：]?" + ANY_SPACE + ")?)"
                    + "(" + D + "+(?:[" + DASH + "]" + D + "+)*)(?![0-9０-９])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** An account number has at least this many digits ("口座 2026年…" is a year). */
    private static final int ACCOUNT_MIN_DIGITS = 6;

    /** How far before a 12-digit number its label is looked for (characters, line breaks included). */
    private static final int LABEL_REACH = 40;
    /** Labels (lower case) of a My Number: the number is masked even after a tracking label further back. */
    private static final List<String> MY_NUMBER_LABELS = List.of("個人番号", "マイナンバー", "my number", "mynumber",
            "số định danh", "mã định danh", "định danh cá nhân", "mã số cá nhân", "số cá nhân", "so dinh danh",
            "ma dinh danh", "ma so ca nhan");
    /** Labels (lower case) of numbers the Member needs: delivery tracking, inquiries, payments, receipts, customers. */
    private static final List<String> KEEP_LABELS = List.of(
            "お問い合わせ", "お問合せ", "問い合わせ", "問合せ", "追跡", "伝票", "送り状", "荷物", "不在", "再配達",
            "受付番号", "払込", "払い込み", "支払番号", "支払い番号", "お支払", "収納", "決済", "確認番号", "お客様番号",
            "注文番号", "予約番号", "コンビニ",
            "mã tra cứu", "số tra cứu", "mã vận đơn", "số vận đơn", "mã theo dõi", "mã bưu kiện", "bưu kiện",
            "giao lại", "mã thanh toán", "số thanh toán", "mã số thanh toán", "mã tiếp nhận", "số tiếp nhận",
            "mã xác nhận", "số xác nhận", "mã khách hàng", "số khách hàng", "mã đơn hàng", "mã đặt chỗ", "konbini",
            "ma tra cuu", "ma van don", "ma thanh toan", "ma khach hang",
            "tracking", "inquiry", "payment", "receipt", "customer number", "reference number", "confirmation number");

    private PersonalNumbers() {
    }

    /** The text with every personal number replaced by {@link #MASK}; null stays null. */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = ACCOUNT.matcher(text).replaceAll(m -> Matcher.quoteReplacement(
                digits(m.group(2)) >= ACCOUNT_MIN_DIGITS ? m.group(1) + MASK : m.group()));
        result = RESIDENCE_CARD.matcher(result).replaceAll(Matcher.quoteReplacement(MASK));
        Matcher number = MY_NUMBER.matcher(result);
        StringBuilder out = new StringBuilder();
        while (number.find()) {
            String before = result.substring(Math.max(0, number.start() - LABEL_REACH), number.start());
            number.appendReplacement(out, Matcher.quoteReplacement(keep(before) ? number.group() : MASK));
        }
        number.appendTail(out);
        return PASSPORT.matcher(out.toString()).replaceAll(Matcher.quoteReplacement(MASK));
    }

    /** True when the nearest label before a 12-digit number is a tracking/payment one, not a My Number one. */
    private static boolean keep(String before) {
        String lower = before.toLowerCase(Locale.ROOT);
        int keepAt = lastIndex(lower, KEEP_LABELS);
        return keepAt >= 0 && keepAt > lastIndex(lower, MY_NUMBER_LABELS);
    }

    private static int lastIndex(String text, List<String> labels) {
        int last = -1;
        for (String label : labels) {
            last = Math.max(last, text.lastIndexOf(label));
        }
        return last;
    }

    private static int digits(String text) {
        return (int) text.chars().filter(Character::isDigit).count();
    }
}
