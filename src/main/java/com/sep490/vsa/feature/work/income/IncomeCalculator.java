package com.sep490.vsa.feature.work.income;

import com.sep490.vsa.feature.work.rules.RuleBook;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Estimated income (Phase 2, requirement §7.3, BR-W10/W11/W19, D-17…D-21). Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests; signatures fixed):
 * <ol>
 *   <li>{@code shifts} is the set to count (the caller passes COMPLETED shifts only for "đã làm", every non-cancelled
 *       shift for the forecast) and must hold every such shift of the whole Monday–Sunday weeks that meet
 *       [from, to] (for the weekly overtime). Only shifts whose start date is in [from, to] are reported.</li>
 *   <li>For each reported shift: wage = {@code wages.on(placeId, startDate)}. No wage → its minutes go to
 *       {@code minutesWithoutWage} only (and {@code minutes}, {@code shifts}); nothing else of it is counted.</li>
 *   <li>With a wage w: base numerator += w × minutes; night numerator += w × {@link NightMinutes#worked} ×
 *       w.nightPremiumPct; overtime numerator += w × overtime(shift) × OVERTIME_PREMIUM ratePct on the start date
 *       (no version → 0); the start date joins the transport days of (month, place) with w.transportYenPerDay
 *       (a date counts once per place even with two shifts; it takes the version in force that date).</li>
 *   <li>Per (month, place): baseYen = roundHalfUp(base numerator, 60), nightYen = roundHalfUp(night numerator, 6,000),
 *       overtimeYen = roundHalfUp(overtime numerator, 6,000), transportYen = Σ transport of its days.</li>
 *   <li>Worked minutes count work, never breaks; a shift crossing midnight belongs to its start date (and month).</li>
 * </ol>
 * Examples: 1,100 yen × 80 h in October = 88,000; with a version of 1,200 from 1 November, November's 80 h = 96,000 and
 * October stays 88,000. 18:00–02:00, break 60 (night break declared 60), 1,200 yen, 25 %: base 8,400, night 900.
 * <p>
 * Implementation notes (core agent): {@code nightMinutes}, {@code overtimeMinutes} and {@code nightEstimated} of a line
 * come from its shifts with a wage, like the money; the overtime itself is worked out over every given shift (hours
 * without a wage still count toward 8 h / 40 h). from &gt; to → an empty report.
 */
public final class IncomeCalculator {

    private IncomeCalculator() {
    }

    /** Lines per (month, place) for the shifts starting in [from, to]. */
    public static IncomeReport compute(List<IncomeShift> shifts, WageTable wages, RuleBook rules, LocalDate from,
                                       LocalDate to) {
        Objects.requireNonNull(shifts, "shifts");
        Objects.requireNonNull(wages, "wages");
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to) || shifts.isEmpty()) {
            return IncomeReport.empty();
        }
        int[] overtime = OvertimeMinutes.perShift(shifts, rules);
        Map<YearMonth, Map<Long, Accumulator>> byMonth = new TreeMap<>();
        Map<LocalDate, Integer> overtimeRates = new HashMap<>();
        for (int i = 0; i < shifts.size(); i++) {
            IncomeShift shift = shifts.get(i);
            LocalDate day = shift.startDate();
            if (day.isBefore(from) || day.isAfter(to)) {
                continue;
            }
            Accumulator line = byMonth.computeIfAbsent(YearMonth.from(day), k -> new TreeMap<>())
                    .computeIfAbsent(shift.placeId(), k -> new Accumulator());
            int minutes = shift.minutes();
            line.shifts++;
            line.minutes += minutes;
            Optional<WageVersion> wageOf = wages.on(shift.placeId(), day);
            if (wageOf.isEmpty()) {
                line.minutesWithoutWage += minutes;
                continue;
            }
            WageVersion wage = wageOf.get();
            long hourly = wage.hourlyWageYen();
            int night = NightMinutes.worked(shift);
            int overtimeRate = overtimeRates.computeIfAbsent(day,
                    d -> rules.rateAt(RuleBook.OVERTIME_PREMIUM, d).orElse(0));
            line.baseNumerator = Math.addExact(line.baseNumerator, Math.multiplyExact(hourly, minutes));
            line.nightNumerator = Math.addExact(line.nightNumerator,
                    Math.multiplyExact(Math.multiplyExact(hourly, night), (long) wage.nightPremiumPct()));
            line.overtimeNumerator = Math.addExact(line.overtimeNumerator,
                    Math.multiplyExact(Math.multiplyExact(hourly, overtime[i]), (long) overtimeRate));
            line.nightMinutes += night;
            line.overtimeMinutes += overtime[i];
            line.nightEstimated |= NightMinutes.estimated(shift);
            // One transport allowance per date and place, from the version in force that date.
            line.transportDays.putIfAbsent(day, wage.transportYenPerDay());
        }
        List<IncomeLine> lines = new ArrayList<>();
        byMonth.forEach((month, places) -> places.forEach((placeId, a) -> lines.add(a.line(month, placeId))));
        return new IncomeReport(List.copyOf(lines));
    }

    /**
     * The income to compare with a yearly reference threshold (Phase 3, D-26, D-27). Each (month, place) key
     * ("yyyy-MM:placeId", {@link #key}) found in the estimate lines or in {@code recordedGross} contributes its gross and
     * transport: the recorded ones when the member entered a pay record for it ({@code recordedGross} holds the key;
     * a missing transport in {@code recordedTransport} counts 0), the estimate line's otherwise. Per month:
     * Σ gross − min(Σ transport, COMMUTE_NONTAX amountYen on the month's first date; no version → Σ transport is not
     * taken off). Result = Σ over the months, never below 0.
     * <p>
     * Implementation notes (core agent): a key whose recorded gross is null counts as not recorded; estimate lines
     * sharing a key add up; null maps count as empty.
     */
    public static long comparable(List<IncomeLine> lines, Map<String, Long> recordedGross,
                                  Map<String, Long> recordedTransport, RuleBook rules) {
        Objects.requireNonNull(rules, "rules");
        Map<String, Long> gross = recordedGross == null ? Map.of() : recordedGross;
        Map<String, Long> transport = recordedTransport == null ? Map.of() : recordedTransport;
        // month → [Σ gross, Σ transport]
        Map<YearMonth, long[]> months = new TreeMap<>();
        if (lines != null) {
            for (IncomeLine line : lines) {
                if (line.month() == null || gross.get(key(line.month(), line.placeId())) != null) {
                    continue;
                }
                long[] sums = months.computeIfAbsent(line.month(), k -> new long[2]);
                sums[0] += line.grossYen();
                sums[1] += line.transportYen();
            }
        }
        for (Map.Entry<String, Long> recorded : gross.entrySet()) {
            if (recorded.getValue() == null) {
                continue;
            }
            YearMonth month = monthOf(recorded.getKey());
            long[] sums = months.computeIfAbsent(month, k -> new long[2]);
            sums[0] += recorded.getValue();
            Long fare = transport.get(recorded.getKey());
            sums[1] += fare == null ? 0 : fare;
        }
        long total = 0;
        for (Map.Entry<YearMonth, long[]> month : months.entrySet()) {
            long[] sums = month.getValue();
            Optional<Integer> cap = rules.amountAt(RuleBook.COMMUTE_NONTAX, month.getKey().atDay(1));
            long untaxed = cap.map(c -> Math.min(sums[1], (long) c)).orElse(0L);
            total += sums[0] - untaxed;
        }
        return Math.max(0, total);
    }

    /** "yyyy-MM:placeId", the key of {@link #comparable}'s maps. */
    public static String key(YearMonth month, long placeId) {
        return month + ":" + placeId;
    }

    /** The month of a {@link #key}; IllegalArgumentException when the key is not of that form. */
    static YearMonth monthOf(String key) {
        int colon = key == null ? -1 : key.indexOf(':');
        if (colon < 0) {
            throw new IllegalArgumentException("Not a month key: " + key);
        }
        try {
            return YearMonth.parse(key.substring(0, colon));
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Not a month key: " + key, e);
        }
    }

    /** Exact numerators of one (month, place); rounded once when the line is made (D-19). */
    private static final class Accumulator {
        int shifts;
        int minutes;
        int nightMinutes;
        int overtimeMinutes;
        int minutesWithoutWage;
        boolean nightEstimated;
        long baseNumerator;
        long nightNumerator;
        long overtimeNumerator;
        final Map<LocalDate, Integer> transportDays = new TreeMap<>();

        IncomeLine line(YearMonth month, long placeId) {
            long transport = 0;
            for (int perDay : transportDays.values()) {
                transport += perDay;
            }
            return new IncomeLine(month, placeId, shifts, minutes, nightMinutes, overtimeMinutes, transportDays.size(),
                    minutesWithoutWage, nightEstimated, Yen.roundHalfUp(baseNumerator, 60),
                    Yen.roundHalfUp(nightNumerator, 6_000), Yen.roundHalfUp(overtimeNumerator, 6_000), transport);
        }
    }
}
