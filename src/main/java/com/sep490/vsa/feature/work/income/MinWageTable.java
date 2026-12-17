package com.sep490.vsa.feature.work.income;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** The minimum wages by prefecture; {@link #on} = the row in force on a date (latest effectiveFrom ≤ day). FINAL. */
public final class MinWageTable {

    private final Map<String, TreeMap<LocalDate, MinWage>> byPrefecture = new TreeMap<>();

    public MinWageTable(Collection<MinWage> rows) {
        for (MinWage row : rows) {
            byPrefecture.computeIfAbsent(row.prefectureCode(), k -> new TreeMap<>()).put(row.effectiveFrom(), row);
        }
    }

    public static MinWageTable empty() {
        return new MinWageTable(List.of());
    }

    public Optional<MinWage> on(String prefectureCode, LocalDate day) {
        if (prefectureCode == null) {
            return Optional.empty();
        }
        TreeMap<LocalDate, MinWage> rows = byPrefecture.get(prefectureCode);
        if (rows == null) {
            return Optional.empty();
        }
        Map.Entry<LocalDate, MinWage> entry = rows.floorEntry(day);
        return entry == null ? Optional.empty() : Optional.of(entry.getValue());
    }

    /** The rows of a prefecture, oldest first. */
    public List<MinWage> of(String prefectureCode) {
        TreeMap<LocalDate, MinWage> rows = prefectureCode == null ? null : byPrefecture.get(prefectureCode);
        return rows == null ? List.of() : List.copyOf(rows.values());
    }

    /** The first date the row no longer applies (the next row's effectiveFrom), null = still applies. */
    public LocalDate endOf(MinWage row) {
        TreeMap<LocalDate, MinWage> rows = byPrefecture.get(row.prefectureCode());
        return rows == null ? null : rows.higherKey(row.effectiveFrom());
    }
}
