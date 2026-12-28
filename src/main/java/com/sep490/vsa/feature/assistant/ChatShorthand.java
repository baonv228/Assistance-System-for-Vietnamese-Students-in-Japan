package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Abbreviations of Vietnamese chat written out for the search: "visa e sắp hết hạn r, h lm j?" → "visa em sắp hết hạn
 * rồi, h làm gì?" (retest TC020: "lm" is a word of no passage, so it weighed on the keyword coverage and the question
 * found nothing). Only forms with one common reading: "đk" (đăng ký / điều kiện), "bh", "bt" and "bn" stay as typed,
 * and "h" is written out only after a number ("28 h"): alone it means "now", while "giờ" is a word of a subject
 * (working hours). In a text typed without accents they are written without accents too.
 */
final class ChatShorthand {

    /** Lower case as typed → written out. One-letter forms count only in lower case or at the start of the text. */
    private static final Map<String, String> FORMS = Map.ofEntries(
            Map.entry("e", "em"), Map.entry("a", "anh"), Map.entry("r", "rồi"), Map.entry("h", "giờ"),
            Map.entry("j", "gì"), Map.entry("k", "không"), Map.entry("v", "vậy"), Map.entry("z", "vậy"),
            Map.entry("ko", "không"), Map.entry("hok", "không"), Map.entry("hong", "không"), Map.entry("khg", "không"),
            Map.entry("lm", "làm"), Map.entry("đc", "được"), Map.entry("dc", "được"), Map.entry("đx", "được"),
            Map.entry("mk", "mình"), Map.entry("mik", "mình"), Map.entry("vs", "với"), Map.entry("cx", "cũng"),
            Map.entry("ntn", "như thế nào"), Map.entry("ng", "người"), Map.entry("trc", "trước"),
            Map.entry("trk", "trước"), Map.entry("bjo", "bây giờ"), Map.entry("bjờ", "bây giờ"),
            Map.entry("bgio", "bây giờ"), Map.entry("gjo", "giờ"), Map.entry("jo", "giờ"), Map.entry("wa", "quá"),
            Map.entry("ns", "nói"), Map.entry("mn", "mọi người"), Map.entry("mng", "mọi người"),
            Map.entry("dhs", "du học sinh"), Map.entry("đki", "đăng ký"), Map.entry("dki", "đăng ký"),
            Map.entry("sđt", "số điện thoại"), Map.entry("sdt", "số điện thoại"), Map.entry("đsq", "đại sứ quán"),
            Map.entry("dsq", "đại sứ quán"), Map.entry("tlsq", "tổng lãnh sự quán"), Map.entry("lsq", "lãnh sự quán"));

    /** A word of its own: no letter, digit, dot or hyphen next to it ("e-mail", "k.o", "3k" are left alone). */
    private static final Pattern WORD = Pattern.compile("(?<![\\p{L}\\p{N}._-])[\\p{L}]{1,4}(?![\\p{L}\\p{N}_-]|\\.\\p{L})");
    /** A number right before the word: "10 k" is an amount, "28 h" are hours. */
    private static final Pattern AFTER_NUMBER = Pattern.compile("\\p{N}[\\s\\p{Z}]*$");

    private ChatShorthand() {
    }

    /** The text with its abbreviations written out; the text itself when it holds none. */
    static String expand(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        Matcher matcher = WORD.matcher(nfc);
        StringBuilder out = new StringBuilder();
        boolean changed = false;
        while (matcher.find()) {
            String word = matcher.group();
            String full = written(nfc, word, matcher.start());
            if (full != null) {
                changed = true;
                matcher.appendReplacement(out, Matcher.quoteReplacement(full));
            }
        }
        return changed ? matcher.appendTail(out).toString() : text;
    }

    private static String written(String text, String word, int start) {
        boolean first = text.substring(0, start).isBlank();
        // "tầng E", "loại A", "visa V": a capital inside the text is a name, not an abbreviation
        if (word.length() == 1 && !first && Character.isUpperCase(word.charAt(0))) {
            return null;
        }
        String full = FORMS.get(word.toLowerCase(Locale.ROOT));
        if (full == null) {
            return null;
        }
        if (AFTER_NUMBER.matcher(text.substring(0, start)).find() != "h".equalsIgnoreCase(word)) {
            return null;
        }
        if (!VietnameseText.hasDiacritics(text)) {
            full = VietnameseText.fold(full);
        }
        return first && Character.isUpperCase(word.charAt(0))
                ? Character.toUpperCase(full.charAt(0)) + full.substring(1) : full;
    }
}
