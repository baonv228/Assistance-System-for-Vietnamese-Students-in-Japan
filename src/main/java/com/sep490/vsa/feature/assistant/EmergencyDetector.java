package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Tells whether a question is about an emergency, so the assistant page shows the emergency numbers (110, 119, the
 * "Khẩn cấp" page) above the answer, whatever the answer is. The model's own {@code emergency} flag is added to this
 * (AssistantService): this list catches the clear cases even when the model is not asked (no passage found, no key).
 * <p>
 * The text is NFKC-normalised first, so full-width digits and letters count ("１１９", "１１０番"). Words are matched
 * whole, on the lower-cased text with its accents ("cháy nhà", not "chạy nhà"). A text typed entirely without accents
 * is also matched against the unaccented forms of the words that stay unambiguous without them ("cap cuu", "dong
 * dat"); words that turn into everyday ones without accents ("tự tử" → "tu tu" = "từ từ", "bị đánh" → "bi danh" = "bí
 * danh", "cháy" → "chay" = "chạy", "ngất" → "ngat" = "ngắt", "hôn mê" → "hon me" = "hơn mẹ", "treo cổ" → "treo co" =
 * "treo cờ") are only matched with their accents. "cháy" inside a question never counts ("rác cháy được"), only a
 * message that is nothing but the cry ("Cháy!", "cháy rồi", "cháy cháy"); nor "ngất" in "ngất ngây", "ngây ngất",
 * "ngất ngưởng" or "cao ngất". A question <i>about</i> emergency numbers ("gọi 119", "số khẩn
 * cấp") counts too: the card answers it best.
 */
public final class EmergencyDetector {

    /** Matched on the accented text (NFKC, lower case). */
    private static final List<String> ACCENTED = List.of(
            "cấp cứu", "xe cứu thương", "cứu thương", "tai nạn", "bất tỉnh", "ngất xỉu", "bị ngất", "hôn mê",
            "chảy máu", "mất máu", "khó thở", "ngừng thở", "không thở được", "đau ngực", "đau tim", "nhồi máu",
            "đột quỵ", "đột quị", "đột tử", "co giật", "động kinh", "ngộ độc", "quá liều", "bị thương", "gãy xương", "bỏng nặng",
            "chết đuối", "đuối nước", "bốc cháy", "cháy nhà", "hỏa hoạn", "hoả hoạn", "đang cháy", "bị cháy",
            "đám cháy", "có cháy", "rò rỉ gas", "rò rỉ ga", "rò rỉ khí ga", "động đất", "sóng thần", "bị cướp",
            "bị đánh", "bị đâm", "xe đâm", "đâm xe", "xe tông", "bị tông", "bị tấn công", "bị đe dọa", "bị đe doạ",
            "bị hiếp", "bị xâm hại", "bị bắt cóc", "bị theo dõi", "tự tử", "tự sát", "muốn chết", "nhảy lầu",
            "treo cổ", "tự làm hại", "tự hại", "khẩn cấp", "cứu với", "cứu tôi", "cứu mình", "cứu em", "gọi cảnh sát",
            "báo cảnh sát");
    /** Matched on the folded text, only when the whole text has no Vietnamese accent. */
    private static final List<String> UNACCENTED = List.of(
            "cap cuu", "xe cuu thuong", "cuu thuong", "tai nan", "bat tinh", "ngat xiu", "chay mau", "kho tho",
            "ngung tho", "khong tho duoc", "dau nguc", "nhoi mau", "dot quy", "dot tu", "co giat", "ngo doc",
            "qua lieu", "gay xuong", "chet duoi", "boc chay", "hoa hoan", "ro ri gas", "dong dat", "song than",
            "bi cuop", "xe tong", "bi tan cong", "bi de doa", "bi xam hai", "bi bat coc", "tu sat", "muon chet",
            "nhay lau", "khan cap", "goi canh sat", "bao canh sat");
    /**
     * "ngất" alone ("bạn mình ngất rồi"), not in "ngất ngây", "ngây ngất", "ngất ngưởng", "ngất ngư", "cao ngất" or
     * "ngất trời".
     */
    private static final Pattern FAINTED = Pattern.compile(Normalizer.normalize("(?<![\\p{L}\\p{N}])(?<!ngây )"
            + "(?<!cao )ngất(?![\\p{L}\\p{N}])(?! (?:ngây|ngưởng|ngư|trời)(?![\\p{L}\\p{N}]))", Normalizer.Form.NFC));
    /** A message that is only a cry of fire: "Cháy!", "cháy rồi", "Cháy cháy!!" (1–3 times, then rồi / kìa / ơi). */
    private static final Pattern FIRE_CRY = Pattern.compile(Normalizer.normalize(
            "cháy(?:[ !.,]+cháy){0,2}(?: (?:rồi|kìa|ơi))*[ !.]*", Normalizer.Form.NFC));
    /** Japanese words and the numbers themselves, matched anywhere. */
    private static final List<String> ANYWHERE = List.of("救急", "火事", "火災", "地震", "津波", "助けて", "110番",
            "119番", "#7119");
    /**
     * The emergency numbers as whole numbers ("gọi 110", "110, 119.", "119 là gì"), not inside longer numbers
     * ("1100", "1.110", "03-110…") or amounts ("110円", "110 yên").
     */
    private static final Pattern NUMBERS = Pattern.compile("(?<!\\p{N})(?<!\\p{N}[.,:/-])(110|119)"
            + "(?!\\p{N}|[.,:/]\\p{N}|\\s*(?:円|yen|yên|k\\b))");

    private static final List<Pattern> ACCENTED_PATTERNS = accentedPatterns();
    private static final List<Pattern> UNACCENTED_PATTERNS = UNACCENTED.stream().map(EmergencyDetector::word).toList();

    private EmergencyDetector() {
    }

    /** True when the text names an emergency or asks for the emergency numbers. */
    public static boolean detect(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normal = Normalizer.normalize(text, Normalizer.Form.NFKC);
        String lower = normal.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        for (String word : ANYWHERE) {
            if (lower.contains(word)) {
                return true;
            }
        }
        if (NUMBERS.matcher(lower).find() || FIRE_CRY.matcher(lower.strip()).matches()) {
            return true;
        }
        for (Pattern pattern : ACCENTED_PATTERNS) {
            if (pattern.matcher(lower).find()) {
                return true;
            }
        }
        if (!VietnameseText.hasDiacritics(normal)) {
            String folded = VietnameseText.fold(normal);
            for (Pattern pattern : UNACCENTED_PATTERNS) {
                if (pattern.matcher(folded).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Pattern> accentedPatterns() {
        List<Pattern> patterns = new ArrayList<>(ACCENTED.stream().map(EmergencyDetector::word).toList());
        patterns.add(FAINTED);
        return List.copyOf(patterns);
    }

    /** The words as a whole: no letter or digit right before or after. */
    private static Pattern word(String words) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(Normalizer.normalize(words, Normalizer.Form.NFC))
                + "(?![\\p{L}\\p{N}])");
    }
}
