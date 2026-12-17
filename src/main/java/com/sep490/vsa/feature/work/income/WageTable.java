package com.sep490.vsa.feature.work.income;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The wage versions of a member's places (BR-W19): the wage of a shift is the version of its place in force on the
 * shift's start date, never the current one, so a raise from November leaves October as it was. FINAL.
 */
public final class WageTable {

    private final Map<Long, TreeMap<LocalDate, WageVersion>> byPlace = new TreeMap<>();

    public WageTable(Collection<WageVersion> versions) {
        for (WageVersion v : versions) {
            byPlace.computeIfAbsent(v.placeId(), k -> new TreeMap<>()).put(v.effectiveFrom(), v);
        }
    }

    public static WageTable empty() {
        return new WageTable(List.of());
    }

    /** The version of the place in force on the date (latest effectiveFrom ≤ day), if any. */
    public Optional<WageVersion> on(long placeId, LocalDate day) {
        TreeMap<LocalDate, WageVersion> versions = byPlace.get(placeId);
        if (versions == null) {
            return Optional.empty();
        }
        Map.Entry<LocalDate, WageVersion> entry = versions.floorEntry(day);
        return entry == null ? Optional.empty() : Optional.of(entry.getValue());
    }

    /** The versions of the place, oldest first. */
    public List<WageVersion> of(long placeId) {
        TreeMap<LocalDate, WageVersion> versions = byPlace.get(placeId);
        return versions == null ? List.of() : List.copyOf(versions.values());
    }

    /** The first date the version no longer applies (the next version's effectiveFrom), null = still applies. */
    public LocalDate endOf(WageVersion version) {
        TreeMap<LocalDate, WageVersion> versions = byPlace.get(version.placeId());
        if (versions == null) {
            return null;
        }
        return versions.higherKey(version.effectiveFrom());
    }

    public boolean isEmpty() {
        return byPlace.isEmpty();
    }

    /** Every version, by place then date. */
    public List<WageVersion> all() {
        List<WageVersion> out = new ArrayList<>();
        byPlace.values().forEach(m -> out.addAll(m.values()));
        out.sort(Comparator.comparingLong(WageVersion::placeId).thenComparing(WageVersion::effectiveFrom));
        return out;
    }
}
