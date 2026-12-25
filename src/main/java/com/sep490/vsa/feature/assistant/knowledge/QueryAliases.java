package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.common.text.VietnameseText;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words Vietnamese students in Japan use for a subject that the guides and FAQ write another way: slang from Japanese
 * ("baito" = làm thêm), Japanese terms written in Latin letters ("zeikin" = thuế) and English ("garbage" = rác). A
 * question is searched with the knowledge base's own word in their place ("baito ở đâu" → "làm thêm ở đâu"), because
 * a word no passage holds weighs most in the keyword coverage and finds nothing. A word is replaced only while the
 * knowledge base does not hold it (the caller says), so a guide that starts using "baito" is found by it again. A few
 * Japanese words the guides use only in passing ("gomi" in a guide on rác) keep their place and get the subject's word
 * in front of them ({@link #EXPANSIONS}). The model still reads the question as typed.
 */
final class QueryAliases {

    /** Written as typed (case and accents ignored, whole words only) → the knowledge base's word. */
    static final Map<String, String> ALIASES = aliases(
            "baito", "làm thêm",
            "arubaito", "làm thêm",
            "arbeit", "làm thêm",
            "アルバイト", "làm thêm",
            "バイト", "làm thêm",
            "part time", "làm thêm",
            "part-time", "làm thêm",
            "parttime", "làm thêm",
            "zairyu card", "thẻ cư trú",
            "zairyuu card", "thẻ cư trú",
            "zairyu kado", "thẻ cư trú",
            "zairyuu kado", "thẻ cư trú",
            "zairyu", "thẻ cư trú",
            "zairyuu", "thẻ cư trú",
            "residence card", "thẻ cư trú",
            "passport", "hộ chiếu",
            "tax", "thuế",
            "taxes", "thuế",
            "zeikin", "thuế",
            "税金", "thuế",
            "garbage", "rác",
            "trash", "rác",
            "rubbish", "rác",
            "rent", "tiền thuê nhà",
            "yachin", "tiền thuê nhà",
            "家賃", "tiền thuê nhà",
            "bank", "ngân hàng",
            "ginko", "ngân hàng",
            "ginkou", "ngân hàng",
            "insurance", "bảo hiểm",
            "pension", "lương hưu Nenkin",
            "earthquake", "động đất",
            "jishin", "động đất",
            "地震", "động đất",
            "police", "cảnh sát",
            "keisatsu", "cảnh sát",
            "ambulance", "cấp cứu",
            "kyukyusha", "cấp cứu",
            "bicycle", "xe đạp",
            "jitensha", "xe đạp",
            "densha", "tàu điện");

    /**
     * Written as typed → the subject's word put in front, always ("gomi" → "rác gomi"): the guides hold the word, but
     * not as their subject, so a question of this word alone was never found by its title or heading.
     */
    static final Map<String, String> EXPANSIONS = aliases(
            "gomi", "rác",
            "ゴミ", "rác",
            "ごみ", "rác");

    /**
     * A visa, status or residence card that expires, in either order (folded): the guides call what to do then "gia hạn
     * thời gian lưu trú", so "visa em sắp hết hạn, làm gì?" found nothing sure (retest TC020). Not a bank card or a
     * passport.
     */
    private static final Pattern STAY_EXPIRES = Pattern.compile("(?<![\\p{L}\\p{N}])(?:(?:visa|thi thuc|tu cach luu tru|"
            + "thoi han luu tru|the cu tru|zairyuu? (?:card|kado))(?: [^.?!,;]{0,24})? (?:het|qua|toi|den|dao) han"
            + "|(?:het|qua|toi|den|dao) han (?:cua )?(?:visa|thi thuc|the cu tru|luu tru|tu cach))(?![\\p{L}\\p{N}])");
    private static final String STAY_RENEWAL = "gia hạn thời gian lưu trú";

    private static final Map<String, Pattern> PATTERNS = patterns(ALIASES);
    private static final Map<String, Pattern> EXPANSION_PATTERNS = patterns(EXPANSIONS);

    private QueryAliases() {
    }

    /**
     * The question with each alias the knowledge base does not hold ({@code known} false for its text) replaced by
     * the knowledge base's word, each word of {@link #EXPANSIONS} preceded by its subject, and an expiring visa or
     * residence card replaced by the renewal the guides write about; the question itself when nothing changed.
     */
    static String rewrite(String query, Predicate<String> known) {
        if (query == null || query.isBlank()) {
            return query;
        }
        String text = query;
        for (Map.Entry<String, Pattern> alias : PATTERNS.entrySet()) {
            Matcher matcher = alias.getValue().matcher(text);
            if (matcher.find() && !known.test(alias.getKey())) {
                text = matcher.replaceAll(Matcher.quoteReplacement(ALIASES.get(alias.getKey())));
            }
        }
        for (Map.Entry<String, Pattern> expansion : EXPANSION_PATTERNS.entrySet()) {
            String subject = Matcher.quoteReplacement(EXPANSIONS.get(expansion.getKey()));
            text = expansion.getValue().matcher(text).replaceAll(subject + " $0");
        }
        return renewal(text);
    }

    /**
     * "visa em sắp hết hạn rồi" → "gia hạn thời gian lưu trú rồi": in place of the member's words, which no guide holds
     * and which kept the search from being sure; in front of them when the folded text does not line up with it.
     */
    private static String renewal(String query) {
        String text = Normalizer.normalize(query, Normalizer.Form.NFC);
        String folded = VietnameseText.fold(text);
        Matcher expires = STAY_EXPIRES.matcher(folded);
        if (folded.contains("gia han") || !expires.find()) {
            return query;
        }
        return folded.length() != text.length() ? STAY_RENEWAL + " " + query
                : text.substring(0, expires.start()) + STAY_RENEWAL + text.substring(expires.end());
    }

    private static Map<String, String> aliases(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return Map.copyOf(map);
    }

    /**
     * Longer aliases first, so "アルバイト" is replaced before "バイト" inside it could be. A Latin alias is a whole
     * word ("tax", not the "tax" of "taxi"); a Japanese one is found inside a sentence, which has no spaces.
     */
    private static Map<String, Pattern> patterns(Map<String, String> aliases) {
        Map<String, Pattern> patterns = new LinkedHashMap<>();
        aliases.keySet().stream().sorted((a, b) -> b.length() - a.length() != 0 ? b.length() - a.length()
                : a.compareTo(b)).forEach(alias -> {
            boolean japanese = KnowledgeText.isJapanese(alias.codePointAt(0));
            String body = Pattern.quote(alias).replace(" ", "\\E[\\s\\p{Z}_-]+\\Q");
            patterns.put(alias, Pattern.compile(japanese ? body : "(?<![\\p{L}\\p{N}])" + body + "(?![\\p{L}\\p{N}])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
        });
        return patterns;
    }
}
