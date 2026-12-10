package com.sep490.vsa.feature.moderation;

import com.sep490.vsa.feature.moderation.collisions.FilterProbe;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link FilterProbe} over the real banned-keyword filter ({@link ContentFilter#findKeyword(String, List, List)}),
 * so the keyword collision report shows exactly what the server decides. Each list is prepared once and kept for the
 * life of the probe: the report asks thousands of times with the same keyword list and a few everyday lists per
 * candidate.
 */
public final class ContentFilterProbe implements FilterProbe {

    private final List<String> everydayPhrases;
    private final Map<List<String>, List<ContentFilter.Keyword>> prepared = new ConcurrentHashMap<>();

    /** The probe of the report: the filter with its own list, {@link ContentFilter#EVERYDAY_PHRASES}. */
    public ContentFilterProbe() {
        this.everydayPhrases = ContentFilter.EVERYDAY_PHRASES;
    }

    /**
     * The same filter, but {@link #everydayPhrases()} answers {@code everydayPhrases} instead of the live list: the
     * tests that pin a verdict use a frozen copy ({@code FrozenInputs.probe()}), so a teammate adding a phrase the
     * report suggests does not change them.
     */
    public ContentFilterProbe(List<String> everydayPhrases) {
        this.everydayPhrases = List.copyOf(Objects.requireNonNull(everydayPhrases, "everydayPhrases"));
    }

    @Override
    public Optional<String> find(String text, List<String> keywords, List<String> everydayPhrases) {
        return ContentFilter.findKeyword(text, prepared(keywords), prepared(everydayPhrases));
    }

    @Override
    public List<String> everydayPhrases() {
        return everydayPhrases;
    }

    private List<ContentFilter.Keyword> prepared(List<String> list) {
        return prepared.computeIfAbsent(List.copyOf(list), ContentFilter::prepare);
    }
}
