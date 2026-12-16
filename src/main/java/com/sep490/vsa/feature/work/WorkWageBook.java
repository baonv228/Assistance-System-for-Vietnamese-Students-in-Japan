package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.WorkDtos.Wage;
import com.sep490.vsa.feature.work.WorkShiftRepository.PlaceStart;
import com.sep490.vsa.feature.work.income.WageTable;
import com.sep490.vsa.feature.work.income.WageVersion;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A member's wage versions with what the page shows of each (contract §6.1): the last date a version applies, the
 * non-cancelled shifts whose start date it covers and whether it applies today. Built from one read of the versions
 * and one of the shifts' start dates.
 */
final class WorkWageBook {

    /** What a place's JSON carries about its wages. */
    record PlaceWages(Wage current, int count, Wage next) {

        static final PlaceWages NONE = new PlaceWages(null, 0, null);
    }

    private final WageTable table;
    private final Map<Long, Integer> shiftCounts = new HashMap<>();

    WorkWageBook(List<WageVersion> versions, List<PlaceStart> starts) {
        this.table = new WageTable(versions);
        for (PlaceStart start : starts) {
            table.on(start.placeId(), start.startDate()).ifPresent(v -> shiftCounts.merge(v.id(), 1, Integer::sum));
        }
    }

    WageTable table() {
        return table;
    }

    List<WageVersion> of(long placeId) {
        return table.of(placeId);
    }

    /** The JSON of one version. */
    Wage view(WageVersion v, LocalDate today) {
        LocalDate end = table.endOf(v);
        boolean current = !today.isBefore(v.effectiveFrom()) && (end == null || today.isBefore(end));
        return new Wage(v.id(), v.placeId(), v.fromStart() ? null : v.effectiveFrom(),
                end == null ? null : end.minusDays(1), v.hourlyWageYen(), v.nightPremiumPct(), v.transportYenPerDay(),
                shiftCounts.getOrDefault(v.id(), 0), current);
    }

    /** The versions of the place, oldest first, as JSON. */
    List<Wage> views(long placeId, LocalDate today) {
        return table.of(placeId).stream().map(v -> view(v, today)).toList();
    }

    /** The place's version on today, its number of versions and the earliest one starting after today. */
    PlaceWages place(long placeId, LocalDate today) {
        List<WageVersion> versions = table.of(placeId);
        if (versions.isEmpty()) {
            return PlaceWages.NONE;
        }
        Wage current = table.on(placeId, today).map(v -> view(v, today)).orElse(null);
        Wage next = versions.stream().filter(v -> v.effectiveFrom().isAfter(today)).findFirst()
                .map(v -> view(v, today)).orElse(null);
        return new PlaceWages(current, versions.size(), next);
    }
}
