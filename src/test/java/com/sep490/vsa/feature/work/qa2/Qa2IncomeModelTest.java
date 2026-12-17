package com.sep490.vsa.feature.work.qa2;

import com.sep490.vsa.feature.work.calc.IcsEvent;
import com.sep490.vsa.feature.work.calc.IcsWriter;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.ShiftTemplate;
import com.sep490.vsa.feature.work.calc.TemplateExpander;
import com.sep490.vsa.feature.work.calc.TemplateOccurrence;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.income.IncomeCalculator;
import com.sep490.vsa.feature.work.income.IncomeLine;
import com.sep490.vsa.feature.work.income.IncomeNotice;
import com.sep490.vsa.feature.work.income.IncomeNotices;
import com.sep490.vsa.feature.work.income.IncomeReport;
import com.sep490.vsa.feature.work.income.IncomeShift;
import com.sep490.vsa.feature.work.income.IncomeThreshold;
import com.sep490.vsa.feature.work.income.MinWage;
import com.sep490.vsa.feature.work.income.MinWageTable;
import com.sep490.vsa.feature.work.income.NightMinutes;
import com.sep490.vsa.feature.work.income.OvertimeMinutes;
import com.sep490.vsa.feature.work.income.ThresholdCheck;
import com.sep490.vsa.feature.work.income.ThresholdStatus;
import com.sep490.vsa.feature.work.income.WageTable;
import com.sep490.vsa.feature.work.income.WageVersion;
import com.sep490.vsa.feature.work.income.Yen;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WorkContext;
import com.sep490.vsa.feature.work.rules.WorkRuleEngine;
import com.sep490.vsa.feature.work.rules.WorkWarning;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Library-level oracle of the income core (no Spring, no database): the calculator is compared with a plain
 * minute-by-minute recount written from the contract only (§4, §5 and the stubs' Javadoc), on random schedules with a
 * fixed seed; plus the contract's own examples for night minutes, overtime, the comparable income, thresholds,
 * notices, template expansion, the .ics writer and LABOR_WEEK.
 */
class Qa2IncomeModelTest {

    private static final RuleBook RULES = RuleBook.defaults();
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    private static IncomeShift shift(long id, long place, LocalDateTime start, LocalDateTime end, int brk,
                                     Integer night) {
        return new IncomeShift(id, place, start, end, brk, night, ShiftSpan.Kind.ACTUAL);
    }

    private static LocalDateTime t(int month, int day, int hour, int minute) {
        return LocalDateTime.of(2026, month, day, hour, minute);
    }

    // ---------------------------------------------------------------- the recount (oracle)

    private static boolean nightMinute(LocalDateTime minute) {
        int h = minute.getHour();
        return h >= 22 || h < 5;
    }

    /** Night minutes of [start, end), one by one. */
    static int spanByMinute(LocalDateTime start, LocalDateTime end) {
        int n = 0;
        for (LocalDateTime m = start; m.isBefore(end); m = m.plusMinutes(1)) {
            if (nightMinute(m)) {
                n++;
            }
        }
        return n;
    }

    private static int duration(IncomeShift s) {
        return (int) ChronoUnit.MINUTES.between(s.start(), s.end());
    }

    /** Contract D-18: not said → the break goes outside 22:00–5:00 as far as it fits. */
    private static int modelNight(IncomeShift s) {
        int span = spanByMinute(s.start(), s.end());
        int forced = Math.max(0, s.breakMinutes() - (duration(s) - span));
        int nightBreak = s.nightBreakMinutes() == null ? forced : s.nightBreakMinutes();
        return Math.max(0, span - nightBreak);
    }

    private static Map<Long, Integer> modelOvertime(List<IncomeShift> shifts) {
        List<IncomeShift> order = new ArrayList<>(shifts);
        order.sort(Comparator.comparing(IncomeShift::start).thenComparingLong(IncomeShift::id));
        Map<Long, Integer> daily = new HashMap<>();
        Map<LocalDate, Integer> dayTotals = new HashMap<>();
        for (IncomeShift s : order) {
            int worked = duration(s) - s.breakMinutes();
            int before = dayTotals.getOrDefault(s.start().toLocalDate(), 0);
            int after = before + worked;
            dayTotals.put(s.start().toLocalDate(), after);
            daily.put(s.id(), Math.max(0, after - Math.max(480, before)));
        }
        Map<Long, Integer> out = new HashMap<>();
        Map<LocalDate, Integer> weekTotals = new HashMap<>();
        for (IncomeShift s : order) {
            int regular = duration(s) - s.breakMinutes() - daily.get(s.id());
            LocalDate monday = s.start().toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            int before = weekTotals.getOrDefault(monday, 0);
            int after = before + regular;
            weekTotals.put(monday, after);
            out.put(s.id(), daily.get(s.id()) + Math.max(0, after - Math.max(2400, before)));
        }
        return out;
    }

    private static WageVersion wageOn(List<WageVersion> versions, long place, LocalDate day) {
        WageVersion found = null;
        for (WageVersion v : versions) {
            if (v.placeId() == place && !v.effectiveFrom().isAfter(day)
                    && (found == null || v.effectiveFrom().isAfter(found.effectiveFrom()))) {
                found = v;
            }
        }
        return found;
    }

    private static long halfUp(long numerator, long denominator) {
        return (2 * numerator + denominator) / (2 * denominator);
    }

    /** The lines the contract asks for, keyed "yyyy-MM:place". */
    private static Map<String, IncomeLine> model(List<IncomeShift> shifts, List<WageVersion> wages, LocalDate from,
                                                 LocalDate to) {
        Map<Long, Integer> overtime = modelOvertime(shifts);
        Map<String, long[]> acc = new TreeMap<>();
        Map<String, Map<LocalDate, Integer>> transport = new HashMap<>();
        Map<String, Boolean> estimated = new HashMap<>();
        for (IncomeShift s : shifts) {
            LocalDate day = s.start().toLocalDate();
            if (day.isBefore(from) || day.isAfter(to)) {
                continue;
            }
            String key = YearMonth.from(day) + ":" + s.placeId();
            long[] a = acc.computeIfAbsent(key, k -> new long[8]);
            int worked = duration(s) - s.breakMinutes();
            a[0]++;
            a[1] += worked;
            WageVersion w = wageOn(wages, s.placeId(), day);
            if (w == null) {
                a[2] += worked;
                continue;
            }
            int night = modelNight(s);
            int ot = overtime.get(s.id());
            a[3] += night;
            a[4] += ot;
            a[5] += (long) w.hourlyWageYen() * worked;
            a[6] += (long) w.hourlyWageYen() * night * w.nightPremiumPct();
            a[7] += (long) w.hourlyWageYen() * ot * 25;
            transport.computeIfAbsent(key, k -> new TreeMap<>()).putIfAbsent(day, w.transportYenPerDay());
            boolean est = s.nightBreakMinutes() == null && s.breakMinutes() > 0
                    && spanByMinute(s.start(), s.end()) > 0;
            estimated.merge(key, est, Boolean::logicalOr);
        }
        Map<String, IncomeLine> out = new TreeMap<>();
        acc.forEach((key, a) -> {
            String[] parts = key.split(":");
            Map<LocalDate, Integer> days = transport.getOrDefault(key, Map.of());
            long fares = days.values().stream().mapToLong(Integer::longValue).sum();
            out.put(key, new IncomeLine(YearMonth.parse(parts[0]), Long.parseLong(parts[1]), (int) a[0], (int) a[1],
                    (int) a[3], (int) a[4], days.size(), (int) a[2], estimated.getOrDefault(key, false),
                    halfUp(a[5], 60), halfUp(a[6], 6000), halfUp(a[7], 6000), fares));
        });
        return out;
    }

    // ---------------------------------------------------------------- random schedules

    @Test
    void randomSchedulesMatchAMinuteByMinuteRecount() {
        assertThat(RULES.limitAt(RuleBook.LABOR_DAY, LocalDate.of(2026, 3, 1))).contains(480);
        assertThat(RULES.limitAt(RuleBook.LABOR_WEEK, LocalDate.of(2026, 3, 1))).contains(2400);
        assertThat(RULES.rateAt(RuleBook.OVERTIME_PREMIUM, LocalDate.of(2026, 3, 1))).contains(25);
        Random random = new Random(20261216L);
        int linesChecked = 0;
        int withOvertime = 0;
        int withNight = 0;
        for (int round = 0; round < 60; round++) {
            List<WageVersion> wages = new ArrayList<>();
            long versionId = 1;
            int places = 1 + random.nextInt(3);
            for (long place = 1; place <= places; place++) {
                if (random.nextInt(5) == 0) {
                    continue;                                   // a place without any wage
                }
                LocalDate first = random.nextBoolean() ? WageVersion.FROM_START
                        : LocalDate.of(2026, 3, 1).plusDays(random.nextInt(30));
                wages.add(new WageVersion(versionId++, place, first, 900 + random.nextInt(800), random.nextInt(51),
                        random.nextInt(4) == 0 ? 0 : random.nextInt(1500)));
                if (random.nextBoolean()) {
                    wages.add(new WageVersion(versionId++, place, LocalDate.of(2026, 4, 1).plusDays(random.nextInt(20)),
                            900 + random.nextInt(800), random.nextInt(51), random.nextInt(1500)));
                }
            }
            List<IncomeShift> shifts = new ArrayList<>();
            long id = 1;
            for (LocalDate day = LocalDate.of(2026, 2, 23); !day.isAfter(LocalDate.of(2026, 5, 3));
                 day = day.plusDays(1)) {
                int count = random.nextInt(round % 3 == 0 ? 4 : 3);
                for (int k = 0; k < count; k++) {
                    LocalDateTime start = day.atStartOfDay().plusMinutes(random.nextInt(1440));
                    int length = 1 + random.nextInt(random.nextInt(3) == 0 ? 1440 : 600);
                    LocalDateTime end = start.plusMinutes(length);
                    int brk = random.nextInt(3) == 0 ? 0 : random.nextInt(Math.min(length, 120));
                    int span = spanByMinute(start, end);
                    int forced = Math.max(0, brk - (length - span));
                    Integer night = null;
                    if (random.nextBoolean() && Math.min(brk, span) >= forced) {
                        night = forced + random.nextInt(Math.min(brk, span) - forced + 1);
                    }
                    long place = 1 + random.nextInt(places);
                    shifts.add(new IncomeShift(id++, place, start, end, brk, night, ShiftSpan.Kind.ACTUAL));
                }
            }
            LocalDate from = LocalDate.of(2026, 3, 1);
            LocalDate to = LocalDate.of(2026, 4, 30);
            IncomeReport report = IncomeCalculator.compute(shifts, new WageTable(wages), RULES, from, to);
            Map<String, IncomeLine> expected = model(shifts, wages, from, to);
            Map<String, IncomeLine> actual = new TreeMap<>();
            for (IncomeLine line : report.lines()) {
                assertThat(actual.put(line.month() + ":" + line.placeId(), line)).as("one line per (month, place)")
                        .isNull();
            }
            assertThat(actual).as("round " + round).isEqualTo(expected);
            linesChecked += expected.size();
            for (IncomeLine l : expected.values()) {
                withOvertime += l.overtimeMinutes() > 0 ? 1 : 0;
                withNight += l.nightMinutes() > 0 ? 1 : 0;
            }
            // the overtime of every shift, also the ones outside [from, to]
            Map<Long, Integer> model = modelOvertime(shifts);
            model.values().removeIf(v -> v == 0);
            assertThat(OvertimeMinutes.of(shifts, RULES)).as("overtime round " + round).isEqualTo(model);
        }
        assertThat(linesChecked).isGreaterThan(150);
        assertThat(withOvertime).as("the data reaches overtime").isGreaterThan(50);
        assertThat(withNight).as("the data reaches night work").isGreaterThan(50);
    }

    @Test
    void nightSpanMatchesAMinuteByMinuteCountAndNeverExceedsTheWork() {
        Random random = new Random(7);
        for (int i = 0; i < 3000; i++) {
            LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0).plusMinutes(random.nextInt(400 * 1440));
            int length = 1 + random.nextInt(1440);
            LocalDateTime end = start.plusMinutes(length);
            assertThat(NightMinutes.span(start, end)).as(start + " → " + end).isEqualTo(spanByMinute(start, end));
            int brk = random.nextInt(length);
            Integer declared = random.nextBoolean() ? null : random.nextInt(brk + 1);
            IncomeShift s = shift(1, 1, start, end, brk, declared);
            int worked = NightMinutes.worked(s);
            assertThat(worked).as(s.toString()).isBetween(0, Math.min(NightMinutes.span(s), length - brk));
            assertThat(NightMinutes.assumedNightBreak(s)).isBetween(0, brk);
        }
        // the contract's examples
        assertThat(NightMinutes.span(t(12, 1, 18, 0), t(12, 2, 2, 0))).isEqualTo(240);
        assertThat(NightMinutes.span(t(12, 1, 21, 0), t(12, 1, 23, 0))).isEqualTo(60);
        assertThat(NightMinutes.span(t(12, 1, 4, 0), t(12, 1, 6, 0))).isEqualTo(60);
        assertThat(NightMinutes.span(t(12, 1, 22, 0), t(12, 2, 5, 0))).isEqualTo(420);
        assertThat(NightMinutes.span(t(12, 1, 5, 0), t(12, 1, 22, 0))).isZero();
        assertThat(NightMinutes.span(t(12, 1, 23, 0), t(12, 2, 23, 0))).isEqualTo(420);
        assertThat(NightMinutes.worked(shift(1, 1, t(12, 1, 18, 0), t(12, 2, 2, 0), 60, 0))).isEqualTo(240);
        assertThat(NightMinutes.worked(shift(1, 1, t(12, 1, 18, 0), t(12, 2, 2, 0), 60, 60))).isEqualTo(180);
        IncomeShift unsaid = shift(1, 1, t(12, 1, 18, 0), t(12, 2, 2, 0), 60, null);
        assertThat(NightMinutes.worked(unsaid)).isEqualTo(240);
        assertThat(NightMinutes.estimated(unsaid)).isTrue();
        assertThat(NightMinutes.estimated(shift(1, 1, t(12, 1, 18, 0), t(12, 2, 2, 0), 0, null))).isFalse();
        assertThat(NightMinutes.estimated(shift(1, 1, t(12, 1, 9, 0), t(12, 1, 17, 0), 60, null))).isFalse();
    }

    // ---------------------------------------------------------------- overtime examples (§5)

    @Test
    void overtimeExamplesOfTheContract() {
        // (a) 09:00–17:00 + 18:00–21:00 the same date: the second shift 180
        assertThat(OvertimeMinutes.of(List.of(shift(1, 1, t(11, 2, 9, 0), t(11, 2, 17, 0), 0, null),
                shift(2, 2, t(11, 2, 18, 0), t(11, 2, 21, 0), 0, null)), RULES)).isEqualTo(Map.of(2L, 180));
        // A 09:00–14:00 + B 15:00–20:00: B has 120
        assertThat(OvertimeMinutes.of(List.of(shift(1, 1, t(11, 2, 9, 0), t(11, 2, 14, 0), 0, null),
                shift(2, 2, t(11, 2, 15, 0), t(11, 2, 20, 0), 0, null)), RULES)).isEqualTo(Map.of(2L, 120));
        // (b) Mon–Fri 8 h + Sat 4 h: Saturday weekly 240
        List<IncomeShift> week = new ArrayList<>();
        for (int d = 2; d <= 6; d++) {
            week.add(shift(d, 1, t(11, d, 9, 0), t(11, d, 17, 0), 0, null));
        }
        week.add(shift(7, 2, t(11, 7, 9, 0), t(11, 7, 13, 0), 0, null));
        assertThat(OvertimeMinutes.of(week, RULES)).isEqualTo(Map.of(7L, 240));
        // Mon–Sat 7 h: Saturday 120 weekly
        List<IncomeShift> seven = new ArrayList<>();
        for (int d = 2; d <= 7; d++) {
            seven.add(shift(d, 1, t(11, d, 9, 0), t(11, d, 16, 0), 0, null));
        }
        assertThat(OvertimeMinutes.of(seven, RULES)).isEqualTo(Map.of(7L, 120));
        // (c) a 10-hour day in a week of five 8-hour days: daily 120, weekly 0
        List<IncomeShift> ten = new ArrayList<>();
        for (int d = 9; d <= 13; d++) {
            ten.add(shift(d, 1, t(11, d, 9, 0), t(11, d, d == 11 ? 19 : 17, 0), 0, null));
        }
        assertThat(OvertimeMinutes.of(ten, RULES)).isEqualTo(Map.of(11L, 120));
        // (d) 22:00 Sun → 07:00 Mon belongs to Sunday's week: Mon–Sat 40 h then the night shift is all weekly
        List<IncomeShift> sunday = new ArrayList<>();
        for (int d = 2; d <= 6; d++) {
            sunday.add(shift(d, 1, t(11, d, 9, 0), t(11, d, 17, 0), 0, null));
        }
        sunday.add(shift(8, 1, t(11, 8, 22, 0), t(11, 9, 6, 0), 60, null));
        assertThat(OvertimeMinutes.of(sunday, RULES)).isEqualTo(Map.of(8L, 420));
        // the next week starts again from 0
        List<IncomeShift> nextWeek = new ArrayList<>(sunday);
        nextWeek.add(shift(9, 1, t(11, 9, 9, 0), t(11, 9, 17, 0), 0, null));
        assertThat(OvertimeMinutes.of(nextWeek, RULES)).isEqualTo(Map.of(8L, 420));
        // (e) without LABOR_DAY / LABOR_WEEK versions: nothing
        assertThat(OvertimeMinutes.of(ten, new RuleBook(List.of()))).isEmpty();
        // a day of exactly 8 hours and a week of exactly 40 hours have none
        assertThat(OvertimeMinutes.of(week.subList(0, 5), RULES)).isEmpty();
    }

    @Test
    void theRequirementExamplesAndHalfUp() {
        List<IncomeShift> shifts = new ArrayList<>();
        long id = 1;
        for (LocalDate d = LocalDate.of(2026, 10, 1); shifts.size() < 20; d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() <= 5) {
                shifts.add(shift(id++, 1, d.atTime(9, 0), d.atTime(13, 0), 0, null));
            }
        }
        for (LocalDate d = LocalDate.of(2026, 11, 2); shifts.size() < 40; d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() <= 5) {
                shifts.add(shift(id++, 1, d.atTime(9, 0), d.atTime(13, 0), 0, null));
            }
        }
        WageTable raise = new WageTable(List.of(new WageVersion(1, 1, WageVersion.FROM_START, 1100, 25, 0),
                new WageVersion(2, 1, LocalDate.of(2026, 11, 1), 1200, 25, 0)));
        IncomeReport report = IncomeCalculator.compute(shifts, raise, RULES, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31));
        assertThat(IncomeReport.sum(report.month(YearMonth.of(2026, 10))).grossYen()).isEqualTo(88_000);
        assertThat(IncomeReport.sum(report.month(YearMonth.of(2026, 11))).grossYen()).isEqualTo(96_000);

        WageTable night = new WageTable(List.of(new WageVersion(1, 1, WageVersion.FROM_START, 1200, 25, 0)));
        IncomeLine line = IncomeCalculator.compute(List.of(shift(1, 1, t(12, 1, 18, 0), t(12, 2, 2, 0), 60, 60)),
                night, RULES, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).lines().get(0);
        assertThat(line.baseYen()).isEqualTo(8400);
        assertThat(line.nightYen()).isEqualTo(900);

        // .5 rounds up once per (month, place)
        assertThat(Yen.roundHalfUp(5025, 10)).isEqualTo(503);
        assertThat(Yen.roundHalfUp(5024, 10)).isEqualTo(502);
        assertThat(Yen.roundHalfUp(0, 60)).isZero();
        WageTable odd = new WageTable(List.of(new WageVersion(1, 1, WageVersion.FROM_START, 1005, 25, 0)));
        IncomeLine two = IncomeCalculator.compute(List.of(shift(1, 1, t(12, 2, 9, 0), t(12, 2, 9, 30), 0, null),
                        shift(2, 1, t(12, 3, 9, 0), t(12, 3, 9, 30), 0, null)), odd, RULES, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31)).lines().get(0);
        assertThat(two.baseYen()).as("1,005 × 60 / 60, not 503 + 503").isEqualTo(1005);
        assertThat(IncomeCalculator.compute(List.of(), odd, RULES, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31)).lines()).isEmpty();
        assertThat(IncomeCalculator.compute(List.of(shift(1, 1, t(12, 2, 9, 0), t(12, 2, 9, 30), 0, null)), odd,
                RULES, LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)).lines()).isEmpty();
    }

    // ---------------------------------------------------------------- comparable income (D-26, D-27)

    @Test
    void comparableIncomeExamples() {
        IncomeLine nov = new IncomeLine(YearMonth.of(2026, 11), 1, 5, 600, 0, 0, 5, 0, false, 10_000, 0, 0, 2_000);
        IncomeLine dec = new IncomeLine(YearMonth.of(2026, 12), 1, 1, 300, 0, 0, 1, 0, false, 5_000, 0, 0, 0);
        List<IncomeLine> lines = List.of(nov, dec);
        assertThat(IncomeCalculator.comparable(lines, Map.of(), Map.of(), RULES)).isEqualTo(15_000);
        String novKey = IncomeCalculator.key(YearMonth.of(2026, 11), 1);
        assertThat(novKey).isEqualTo("2026-11:1");
        assertThat(IncomeCalculator.comparable(lines, Map.of(novKey, 20_000L), Map.of(novKey, 1_000L), RULES))
                .as("recorded replaces the estimate").isEqualTo(19_000 + 5_000);
        assertThat(IncomeCalculator.comparable(lines, Map.of(novKey, 20_000L), Map.of(), RULES))
                .as("no recorded transport = 0").isEqualTo(20_000 + 5_000);
        assertThat(IncomeCalculator.comparable(lines, Map.of("2026-03:7", 7_000L), null, RULES))
                .as("a month only recorded").isEqualTo(15_000 + 7_000);
        Map<String, Long> twoPlaces = Map.of("2026-10:1", 300_000L, "2026-10:2", 300_000L);
        Map<String, Long> fares = Map.of("2026-10:1", 100_000L, "2026-10:2", 100_000L);
        assertThat(IncomeCalculator.comparable(List.of(), twoPlaces, fares, RULES))
                .as("150,000 a month, places together").isEqualTo(450_000);
        IncomeLine far = new IncomeLine(YearMonth.of(2026, 12), 2, 20, 1200, 0, 0, 20, 0, false, 20_000, 0, 0, 200_000);
        assertThat(IncomeCalculator.comparable(List.of(far), Map.of(), Map.of(), RULES)).isEqualTo(70_000);
        assertThat(IncomeCalculator.comparable(List.of(), Map.of("2026-10:1", 1_000L), Map.of("2026-10:1", 5_000L),
                RULES)).as("never below 0").isZero();
        assertThat(IncomeCalculator.comparable(List.of(nov), Map.of("2026-10:1", 1_000L), Map.of("2026-10:1", 5_000L),
                RULES)).as("a negative month lowers the year").isEqualTo(10_000 - 4_000);
        assertThat(IncomeCalculator.comparable(List.of(far), Map.of(), Map.of(), new RuleBook(List.of())))
                .as("no COMMUTE_NONTAX version: nothing taken off").isEqualTo(220_000);
    }

    // ---------------------------------------------------------------- thresholds (BR-W13)

    @Test
    void thresholdLevelsAndMessages() {
        IncomeThreshold noTax = new IncomeThreshold(1, "NO_TAX_SALARY", 2026, 1_780_000, "ALL", "Mốc A",
                "https://example.test/a", LocalDate.of(2026, 12, 16), "VERIFIED", null);
        IncomeThreshold unverified = new IncomeThreshold(2, "QA", 2026, 1_000_000, "ALL", "Mốc B",
                "https://example.test/b", null, "UNVERIFIED", null);
        IncomeThreshold zero = new IncomeThreshold(3, "ZERO", 2026, 0, "ALL", "Mốc C", "https://example.test/c",
                null, "UNVERIFIED", null);
        List<ThresholdStatus> statuses = ThresholdCheck.compare(1_602_000, List.of(noTax, unverified, zero));
        assertThat(statuses).hasSize(3);
        assertThat(statuses.get(0).level()).isEqualTo("NEAR");
        assertThat(statuses.get(0).remainingYen()).isEqualTo(178_000);
        assertThat(statuses.get(0).message()).isEqualTo("Thu nhập ước tính để so mốc là 1.602.000 yên, sắp đạt mốc"
                + " tham khảo “Mốc A” (1.780.000 yên), còn 178.000 yên.");
        assertThat(statuses.get(1).level()).isEqualTo("OVER");
        assertThat(statuses.get(1).remainingYen()).isEqualTo(-602_000);
        assertThat(statuses.get(1).message()).isEqualTo("Thu nhập ước tính để so mốc là 1.602.000 yên, cao hơn mốc"
                + " tham khảo “Mốc B” (số liệu chưa xác minh) (1.000.000 yên) 602.000 yên. Hãy hỏi nơi làm hoặc cơ quan"
                + " thuế về nghĩa vụ thuế của bạn.");
        assertThat(ThresholdCheck.compare(1_601_999, List.of(noTax)).get(0).message()).isEqualTo("Thu nhập ước tính"
                + " để so mốc là 1.601.999 yên, thấp hơn mốc tham khảo “Mốc A” (1.780.000 yên) 178.001 yên.");
        assertThat(ThresholdCheck.compare(1_780_000, List.of(noTax)).get(0).level()).isEqualTo("NEAR");
        assertThat(ThresholdCheck.compare(1_780_001, List.of(noTax)).get(0).level()).isEqualTo("OVER");
        assertThat(ThresholdCheck.compare(0, List.of(noTax)).get(0).level()).isEqualTo("BELOW");
        assertThat(ThresholdCheck.compare(0, List.of(zero)).get(0).level()).isEqualTo("NEAR");
        assertThat(ThresholdCheck.compare(1, List.of(zero)).get(0).level()).isEqualTo("OVER");
        for (long income : new long[]{0, 1, 1_601_999, 1_602_000, 1_780_000, 1_780_001, 50_000_000}) {
            for (ThresholdStatus s : ThresholdCheck.compare(income, List.of(noTax, unverified, zero))) {
                assertNoBanned(s.message());
            }
        }
    }

    // ---------------------------------------------------------------- notices (BR-W12)

    @Test
    void minimumWageStretchesAndOtherNotices() {
        MinWage fy2025 = new MinWage(1, "13", LocalDate.of(2025, 10, 3), 1226, 2025, "https://example.test/2025",
                LocalDate.of(2026, 12, 16), "VERIFIED", null);
        MinWage fy2026 = new MinWage(2, "13", LocalDate.of(2026, 10, 1), 1280, 2026, "https://example.test/2026",
                LocalDate.of(2026, 12, 16), "VERIFIED", null);
        MinWage rumour = new MinWage(3, "13", LocalDate.of(2027, 4, 1), 5000, null, "https://example.test/x", null,
                "UNVERIFIED", null);
        MinWageTable table = new MinWageTable(List.of(fy2025, fy2026, rumour));
        List<WageVersion> wages = List.of(new WageVersion(1, 9, WageVersion.FROM_START, 1200, 25, 0),
                new WageVersion(2, 9, LocalDate.of(2027, 1, 1), 1250, 25, 0));
        List<IncomeNotice> notices = IncomeNotices.minimumWage(9, "Lawson", "13", "Tokyo", wages, table,
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31));
        assertThat(notices).extracting(IncomeNotice::from).containsExactly(LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 10, 1), LocalDate.of(2027, 1, 1));
        assertThat(notices).as("from 01/04/2027 the row in force is UNVERIFIED: no warning")
                .extracting(IncomeNotice::to).containsExactly(LocalDate.of(2026, 9, 30),
                LocalDate.of(2026, 12, 31), LocalDate.of(2027, 3, 31));
        IncomeNotice second = notices.get(1);
        assertThat(second.code()).isEqualTo("MIN_WAGE_BELOW");
        assertThat(second.severity()).isEqualTo(Severity.WARNING);
        assertThat(second.amountYen()).isEqualTo(1200L);
        assertThat(second.referenceYen()).isEqualTo(1280L);
        assertThat(second.sourceUrl()).isEqualTo("https://example.test/2026");
        assertThat(second.message()).isEqualTo("Lương giờ 1.200 yên ở “Lawson” từ 01/10/2026 đến 31/12/2026 thấp hơn"
                + " lương tối thiểu của Tokyo (1.280 yên/giờ từ 01/10/2026). Hãy xem lại hợp đồng hoặc hỏi nơi làm.");
        assertThat(notices.get(2).amountYen()).isEqualTo(1250L);
        assertThat(notices.get(2).referenceYen()).isEqualTo(1280L);

        // equal wage, same minimum on both sides of a version change → one stretch
        List<WageVersion> same = List.of(new WageVersion(1, 9, WageVersion.FROM_START, 1200, 25, 0),
                new WageVersion(2, 9, LocalDate.of(2026, 11, 1), 1200, 30, 500));
        assertThat(IncomeNotices.minimumWage(9, "Lawson", "13", "Tokyo", same, table, LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 12, 31))).hasSize(1);
        assertThat(IncomeNotices.minimumWage(9, "Lawson", null, null, same, table, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31))).extracting(IncomeNotice::code).containsExactly("NO_PREFECTURE");
        assertThat(IncomeNotices.minimumWage(9, "Lawson", null, null, List.of(), table, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31))).isEmpty();
        assertThat(IncomeNotices.minimumWage(9, "Lawson", "13", "Tokyo", List.of(new WageVersion(1, 9,
                WageVersion.FROM_START, 1280, 25, 0)), table, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31)))
                .as("1,280 is not below 1,280").hasSize(0);

        List<IncomeNotice> night = IncomeNotices.nightPremium(9, "Lawson", List.of(
                new WageVersion(1, 9, WageVersion.FROM_START, 1300, 20, 0),
                new WageVersion(2, 9, LocalDate.of(2026, 11, 1), 1300, 25, 0),
                new WageVersion(3, 9, LocalDate.of(2027, 1, 1), 1300, 0, 0)), RULES, LocalDate.of(2026, 12, 16));
        assertThat(night).hasSize(2);
        assertThat(night.get(0).message()).isEqualTo("Phụ cấp làm đêm bạn nhập cho “Lawson” (20%) thấp hơn mức tối"
                + " thiểu 25% của Luật Lao động cho giờ làm từ 22:00 đến 5:00.");
        assertThat(night.get(0).severity()).isEqualTo(Severity.INFO);
        assertThat(night.get(0).sourceUrl()).isEqualTo(RuleBook.LABOR_ACT_URL);

        assertThat(IncomeNotices.noWage(90).message()).isEqualTo("Có " + WorkFormat.minutes(90) + " làm việc chưa có"
                + " mức lương nên chưa được tính vào thu nhập. Hãy thêm lương theo giờ cho nơi làm.");
        assertThat(IncomeNotices.noWage(90).minutes()).isEqualTo(90);
        assertThat(IncomeNotices.overtimeEstimated(360).message()).isEqualTo("Có " + WorkFormat.minutes(360)
                + " làm việc có thể được tính là làm thêm giờ (quá 8 giờ/ngày hoặc 40 giờ/tuần, cộng mọi nơi làm)."
                + " Nơi nào trả phần phụ cấp này còn tùy hợp đồng.");
        assertThat(IncomeNotices.nightEstimated().message()).isEqualTo("Có ca làm qua 22:00 chưa ghi phút nghỉ trong"
                + " khung đêm; sổ coi giờ nghỉ nằm ngoài khung đêm nên phụ cấp đêm chỉ là ước tính.");
        List<IncomeNotice> all = new ArrayList<>(notices);
        all.addAll(night);
        all.add(IncomeNotices.noWage(90));
        all.add(IncomeNotices.overtimeEstimated(360));
        all.add(IncomeNotices.nightEstimated());
        all.forEach(n -> assertNoBanned(n.message()));
    }

    private static void assertNoBanned(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
            assertThat(lower).as(text).doesNotContain(phrase);
        }
        assertThat(lower).as(text).doesNotContain("miễn thuế");
    }

    // ---------------------------------------------------------------- templates

    @Test
    void templateExpansionMatchesAPlainLoop() {
        Random random = new Random(11);
        for (int round = 0; round < 200; round++) {
            List<ShiftTemplate> templates = new ArrayList<>();
            int count = 1 + random.nextInt(4);
            for (long id = 1; id <= count; id++) {
                LocalTime start = LocalTime.of(random.nextInt(24), random.nextInt(4) * 15);
                LocalTime end = LocalTime.of(random.nextInt(24), random.nextInt(4) * 15);
                ShiftTemplate probe = new ShiftTemplate(id, id, 1, start, end, 0, null, true);
                int brk = random.nextInt(Math.min(probe.durationMinutes(), 90));
                templates.add(new ShiftTemplate(id, 10 + id, 1 + random.nextInt(127), start, end, brk,
                        random.nextBoolean() ? null : random.nextInt(brk + 1), random.nextInt(5) != 0));
            }
            LocalDate from = LocalDate.of(2026, 12, 1).plusDays(random.nextInt(30));
            LocalDate to = from.plusDays(random.nextInt(62));
            List<TemplateOccurrence> expected = new ArrayList<>();
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                for (ShiftTemplate tpl : templates) {
                    int bit = 1 << (d.getDayOfWeek().getValue() - 1);
                    if (tpl.active() && (tpl.weekdaysMask() & bit) != 0) {
                        int startMin = tpl.start().getHour() * 60 + tpl.start().getMinute();
                        int endMin = tpl.end().getHour() * 60 + tpl.end().getMinute();
                        int length = endMin > startMin ? endMin - startMin : endMin - startMin + 1440;
                        LocalDateTime s = d.atTime(tpl.start());
                        expected.add(new TemplateOccurrence(tpl.id() + ":" + d, tpl.id(), tpl.placeId(), d, s,
                                s.plusMinutes(length), tpl.breakMinutes(), tpl.nightBreakMinutes()));
                    }
                }
            }
            expected.sort(Comparator.comparing(TemplateOccurrence::start).thenComparingLong(TemplateOccurrence::templateId));
            assertThat(TemplateExpander.expand(templates, from, to)).as("round " + round).isEqualTo(expected);
        }
        ShiftTemplate allWeek = new ShiftTemplate(1, 1, ShiftTemplate.mask(EnumSet.allOf(DayOfWeek.class)),
                LocalTime.of(9, 0), LocalTime.of(9, 0), 0, null, true);
        assertThat(allWeek.durationMinutes()).isEqualTo(1440);
        assertThat(TemplateExpander.expand(List.of(allWeek), LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1)))
                .isEmpty();
        assertThat(ShiftTemplate.mask(Set.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY))).isEqualTo(1 | 64);
    }

    // ---------------------------------------------------------------- .ics

    @Test
    void icsFileFollowsRfc5545() {
        Instant start = LocalDateTime.of(2026, 12, 18, 18, 0).atZone(JAPAN).toInstant();
        String longName = "Làm thêm · " + "Nhà hàng Việt Nam ở Shinjuku – món ăn quê hương đậm đà ".repeat(3);
        List<IcsEvent> events = List.of(
                new IcsEvent("work-shift-1@senpaioi", start, start.plusSeconds(4 * 3600), "Làm thêm · A; B, C\\D",
                        "Nghỉ 30 phút\nChờ xác nhận\r\nTừ Sổ làm thêm, Senpai ơi\u0007", false, 7),
                new IcsEvent("work-shift-2@senpaioi", start, start.plusSeconds(60), longName, null, true, 0));
        Instant stamp = Instant.parse("2026-12-16T03:00:00Z");
        String ics = IcsWriter.write("Sổ làm thêm", events, stamp);
        for (int i = 0; i < ics.length(); i++) {
            if (ics.charAt(i) == '\n') {
                assertThat(ics.charAt(i - 1)).as("CRLF at " + i).isEqualTo('\r');
            }
        }
        String[] physical = ics.split("\r\n");
        for (String line : physical) {
            byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
            assertThat(bytes.length).as(line).isLessThanOrEqualTo(75);
            assertThat(new String(bytes, StandardCharsets.UTF_8)).as("no broken UTF-8 character").isEqualTo(line);
        }
        List<String> lines = List.of(ics.replace("\r\n ", "").split("\r\n"));
        assertThat(lines.subList(0, 9)).containsExactly("BEGIN:VCALENDAR", "VERSION:2.0",
                "PRODID:-//Senpai oi//So lam them//VI", "CALSCALE:GREGORIAN", "METHOD:PUBLISH",
                "X-WR-CALNAME:Sổ làm thêm", "X-WR-TIMEZONE:Asia/Tokyo", "REFRESH-INTERVAL;VALUE=DURATION:PT6H",
                "X-PUBLISHED-TTL:PT6H");
        assertThat(lines.get(lines.size() - 1)).isEqualTo("END:VCALENDAR");
        assertThat(lines).contains("UID:work-shift-1@senpaioi", "DTSTAMP:20261216T030000Z",
                "DTSTART:20261218T090000Z", "DTEND:20261218T130000Z", "SUMMARY:Làm thêm · A\\; B\\, C\\\\D",
                "DESCRIPTION:Nghỉ 30 phút\\nChờ xác nhận\\nTừ Sổ làm thêm\\, Senpai ơi", "STATUS:CONFIRMED",
                "SEQUENCE:7", "TRANSP:OPAQUE", "STATUS:CANCELLED", "SUMMARY:" + longName.replace(",", "\\,"));
        assertThat(lines.stream().filter(l -> l.startsWith("DESCRIPTION")).count()).as("null description: none")
                .isEqualTo(1);
        assertThat(lines.stream().filter("BEGIN:VEVENT"::equals).count()).isEqualTo(2);
        assertThat(ics).doesNotContain("\u0007");
        assertThat(IcsWriter.write("Sổ làm thêm", List.of(), stamp)).startsWith("BEGIN:VCALENDAR\r\n")
                .endsWith("END:VCALENDAR\r\n");
    }

    // ---------------------------------------------------------------- LABOR_WEEK (D-13)

    private static ShiftSpan span(long id, LocalDateTime start, LocalDateTime end, int brk) {
        return new ShiftSpan(id, 1, start, end, brk, ShiftSpan.Kind.PLANNED);
    }

    @Test
    void laborWeekIsAnInfoForAMondayToSundayWeekOverFortyHours() {
        // a long vacation (term limit out of the way): Mon 28/12/2026 – Sun 03/01/2027
        VacationCalendar vacation = new VacationCalendar(List.of(new VacationCalendar.Period(1, "Đông",
                LocalDate.of(2026, 12, 24), LocalDate.of(2027, 1, 7))));
        List<ShiftSpan> over = new ArrayList<>();
        for (int d = 0; d < 5; d++) {
            LocalDate day = LocalDate.of(2026, 12, 28).plusDays(d);
            over.add(span(d + 1, day.atTime(9, 0), day.atTime(17, 0), 0));
        }
        List<ShiftSpan> exactly = new ArrayList<>(over);
        over.add(span(6, LocalDateTime.of(2027, 1, 2, 9, 0), LocalDateTime.of(2027, 1, 2, 10, 0), 0));

        WorkRuleEngine engine = new WorkRuleEngine();
        Evaluation evaluation = engine.evaluate(new WorkContext(over, vacation, RULES, 1440),
                LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 30));
        List<WorkWarning> week = evaluation.warnings().stream().filter(w -> "LABOR_WEEK".equals(w.ruleCode())).toList();
        assertThat(week).as(evaluation.warnings().toString()).hasSize(1);
        WorkWarning w = week.get(0);
        assertThat(w.code()).isEqualTo("LABOR_WEEK_INFO");
        assertThat(w.severity()).isEqualTo(Severity.INFO);
        assertThat(w.from()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(w.to()).isEqualTo(LocalDate.of(2027, 1, 3));
        assertThat(w.basis()).isEqualTo("PER_WEEK");
        assertThat(w.basisNote()).isEqualTo("Tuần tính từ thứ Hai đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ"
                + " ngày khác.");
        assertThat(w.message()).isEqualTo("Tuần " + WorkFormat.range(LocalDate.of(2026, 12, 28),
                LocalDate.of(2027, 1, 3)) + " bạn làm " + WorkFormat.minutes(2460) + " ở tất cả nơi làm cộng lại, quá "
                + WorkFormat.minutes(2400) + "/tuần giờ chuẩn của Luật Lao động; phần vượt có thể được tính là làm thêm"
                + " giờ.");
        assertNoBanned(w.message());
        assertThat(evaluation.warnings()).noneMatch(x -> x.severity().compareTo(Severity.WARNING) >= 0
                && "LABOR_WEEK".equals(x.ruleCode()));

        Evaluation forty = engine.evaluate(new WorkContext(exactly, vacation, RULES, 1440),
                LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 3));
        assertThat(forty.warnings()).noneMatch(x -> "LABOR_WEEK".equals(x.ruleCode()));
    }
}
