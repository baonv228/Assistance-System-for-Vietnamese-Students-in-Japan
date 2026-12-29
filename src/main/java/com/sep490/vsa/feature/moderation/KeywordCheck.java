package com.sep490.vsa.feature.moderation;

import java.util.List;

/** What the Admin's keyword list asks the filter ({@link ContentFilter}) before a keyword is saved. */
public final class KeywordCheck {

    private KeywordCheck() {
    }

    /**
     * Whether the filter finds this keyword in a text that is just the keyword. False for one that is, or stands inside,
     * an everyday phrase the filter always skips ("nhà thờ", "bạn gái gọi") and for one without any letter or digit:
     * saved, it would sit in the list and never do anything (QLT-21).
     */
    public static boolean findsItself(String keyword) {
        return keyword != null && !keyword.isBlank()
                && ContentFilter.findKeyword(keyword, ContentFilter.prepare(List.of(keyword))).isPresent();
    }
}
