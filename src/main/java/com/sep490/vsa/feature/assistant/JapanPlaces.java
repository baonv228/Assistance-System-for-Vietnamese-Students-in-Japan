package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Names of Japanese prefectures, regions and big cities as members type them in Latin letters ("Osaka", "tokyo",
 * "Ōsaka"), so a question can be told to be about a place: "Vậy ở Tokyo thì sao?" after a question on rubbish in Osaka
 * changes only the place. Not a list of every municipality: a name that is missing is read as any other word.
 */
final class JapanPlaces {

    /** Folded, one word each, the longer spellings before those they start with. */
    private static final List<String> NAMES = List.of(
            "hokkaido", "aomori", "iwate", "miyagi", "akita", "yamagata", "fukushima", "ibaraki", "tochigi", "gunma",
            "saitama", "chiba", "tokyo", "tokio", "kanagawa", "niigata", "toyama", "ishikawa", "fukui", "yamanashi",
            "nagano", "gifu", "shizuoka", "aichi", "mie", "shiga", "kyoto", "osaka", "hyogo", "nara", "wakayama",
            "tottori", "shimane", "okayama", "hiroshima", "yamaguchi", "tokushima", "kagawa", "ehime", "kochi",
            "fukuoka", "saga", "nagasaki", "kumamoto", "oita", "miyazaki", "kagoshima", "okinawa",
            "sapporo", "sendai", "yokohama", "kawasaki", "sagamihara", "hamamatsu", "nagoya", "sakai", "kobe",
            "kitakyushu", "hakata", "utsunomiya", "kanazawa", "matsuyama", "naha",
            "kansai", "kanto", "tohoku", "chubu", "chugoku", "shikoku", "kyushu",
            "shinjuku", "shibuya", "ikebukuro", "ueno", "adachi", "edogawa", "arakawa", "itabashi", "toshima",
            "katsushika", "shinagawa", "minato", "setagaya", "nerima", "hachioji", "kawaguchi", "funabashi");
    private static final Pattern PLACE = Pattern.compile("(?<![\\p{L}\\p{N}])(" + String.join("|", NAMES)
            + ")(?![\\p{L}\\p{N}])");
    private static final Set<String> WORDS = Set.copyOf(NAMES);

    private JapanPlaces() {
    }

    /** True for a folded word that is one of the names. */
    static boolean isPlace(String folded) {
        return WORDS.contains(folded);
    }

    /** The places a text names, folded, in order; empty for none. */
    static Set<String> in(String text) {
        Set<String> places = new LinkedHashSet<>();
        Matcher matcher = PLACE.matcher(VietnameseText.fold(text));
        while (matcher.find()) {
            places.add(matcher.group(1));
        }
        return places;
    }

    /** The text with the place it names replaced by {@code place}; null when it does not name exactly one. */
    static String withPlace(String text, String place) {
        Set<String> named = in(text);
        if (named.size() != 1) {
            return null;
        }
        String result = Pattern.compile("(?<![\\p{L}\\p{N}])" + named.iterator().next() + "(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text)
                .replaceAll(Matcher.quoteReplacement(display(place)));
        // Typed with Japanese long vowels ("Ōsaka"): found folded, not in the text itself
        return result.equals(text) ? null : result;
    }

    /** "tokyo" → "Tokyo". */
    static String display(String place) {
        return place.isEmpty() ? place : Character.toUpperCase(place.charAt(0)) + place.substring(1);
    }
}
