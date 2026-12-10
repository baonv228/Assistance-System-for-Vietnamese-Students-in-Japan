package com.sep490.vsa.feature.moderation.collisions;

import java.util.List;
import java.util.Optional;

/**
 * The banned-keyword filter as the collision tool asks it: which keyword it finds in a text, given the keyword list
 * and the list of everyday phrases to use. Implemented over the real filter by
 * {@code com.sep490.vsa.feature.moderation.ContentFilterProbe}, so the report never guesses what the server decides.
 */
public interface FilterProbe {

    /**
     * The first keyword the filter finds in {@code text}, as written in {@code keywords}, with {@code everydayPhrases}
     * in place of the filter's own list; empty when the text passes.
     */
    Optional<String> find(String text, List<String> keywords, List<String> everydayPhrases);

    /**
     * The everyday phrases to take as the filter's current list, in their order: {@code ContentFilter.EVERYDAY_PHRASES}
     * for the report, a frozen copy of it for the tests that pin a verdict ({@link FrozenInputs#probe()}).
     */
    List<String> everydayPhrases();
}
