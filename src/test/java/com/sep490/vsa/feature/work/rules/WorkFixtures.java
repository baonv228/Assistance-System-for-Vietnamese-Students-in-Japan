package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.ShiftSpan.Kind;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.calc.VacationCalendar.Period;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

/** Builders shared by the rule tests: a member's sheet (shifts, vacations, rule book, warn threshold). */
final class WorkFixtures {

    /** Monday 14/12/2026; the window ending on Sunday 20/12 is [14/12, 20/12]. */
    static final LocalDate MON = LocalDate.of(2026, 12, 14);
    static final LocalDate SUN = LocalDate.of(2026, 12, 20);
    static final int LIMIT = 1680;
    static final int WARN = 1440;

    private WorkFixtures() {
    }

    static LocalDate d(String value) {
        return LocalDate.parse(value);
    }

    static Sheet sheet() {
        return new Sheet();
    }

    /** A member's records as the engine sees them. */
    static final class Sheet {
        final List<ShiftSpan> shifts = new ArrayList<>();
        final List<Period> vacations = new ArrayList<>();
        RuleBook rules = RuleBook.defaults();
        int warn = WARN;
        private long nextId = 1;

        Sheet shift(String start, String end, int breakMinutes, Kind kind) {
            return shift(1, start, end, breakMinutes, kind);
        }

        Sheet shift(long place, String start, String end, int breakMinutes, Kind kind) {
            shifts.add(new ShiftSpan(nextId++, place, LocalDateTime.parse(start), LocalDateTime.parse(end),
                    breakMinutes, kind));
            return this;
        }

        /** One shift of {@code minutes} (≤ 960, no break) from 08:00 on the date. */
        Sheet on(LocalDate day, int minutes, Kind kind) {
            LocalDateTime start = day.atTime(8, 0);
            shifts.add(new ShiftSpan(nextId++, 1, start, start.plusMinutes(minutes), 0, kind));
            return this;
        }

        /**
         * {@code minutes} spread over consecutive dates from {@code first}, at most 360 a date (one shift a date, so no
         * labour reminder fires).
         */
        Sheet spread(LocalDate first, int minutes, Kind kind) {
            LocalDate day = first;
            int left = minutes;
            while (left > 0) {
                int today = Math.min(360, left);
                on(day, today, kind);
                left -= today;
                day = day.plusDays(1);
            }
            return this;
        }

        Sheet vacation(String start, String end) {
            vacations.add(new Period(vacations.size() + 1, "Kỳ nghỉ " + (vacations.size() + 1), LocalDate.parse(start),
                    LocalDate.parse(end)));
            return this;
        }

        Sheet rules(RuleBook rules) {
            this.rules = rules;
            return this;
        }

        Sheet warn(int warn) {
            this.warn = warn;
            return this;
        }

        long lastId() {
            return nextId - 1;
        }

        WorkContext ctx() {
            return new WorkContext(shifts, new VacationCalendar(vacations), rules, warn);
        }
    }

    /** The default rule book without the rows of the given rule. */
    static RuleBook without(String ruleCode) {
        return new RuleBook(RuleBook.defaults().versions().stream().filter(v -> !v.ruleCode().equals(ruleCode))
                .toList());
    }

    /** The default rule book with the rows of {@code ruleCode} replaced by {@code versions}. */
    static RuleBook replacing(String ruleCode, RuleVersion... versions) {
        List<RuleVersion> all = new ArrayList<>(without(ruleCode).versions());
        all.addAll(List.of(versions));
        return new RuleBook(all);
    }

    static RuleVersion version(String ruleCode, String from, String to, Integer limit) {
        return new RuleVersion(ruleCode, LocalDate.parse(from), to == null ? null : LocalDate.parse(to), limit,
                "https://example.test/" + ruleCode, LocalDate.of(2026, 12, 15), "VERIFIED", "test");
    }

    static List<WindowCheck> checks(Evaluation evaluation, String ruleCode) {
        return evaluation.checks().stream().filter(c -> c.ruleCode().equals(ruleCode)).toList();
    }

    static WindowCheck check(Evaluation evaluation, String ruleCode, LocalDate to) {
        return evaluation.checks().stream().filter(c -> c.ruleCode().equals(ruleCode) && c.to().equals(to))
                .findFirst().orElse(null);
    }

    static List<WorkWarning> warnings(Evaluation evaluation, String ruleCode) {
        return evaluation.warnings().stream().filter(w -> w.ruleCode().equals(ruleCode)).toList();
    }

    static List<WorkWarning> warnings(Evaluation evaluation, Predicate<WorkWarning> filter) {
        return evaluation.warnings().stream().filter(filter).toList();
    }

    /**
     * A random sheet for the property and message tests: dense shifts (some crossing midnight, some with breaks, every
     * kind) on [lo, hi] and 0–3 vacations.
     */
    static WorkContext randomContext(Random random, LocalDate lo, LocalDate hi, int warn) {
        int days = (int) (hi.toEpochDay() - lo.toEpochDay()) + 1;
        List<ShiftSpan> shifts = new ArrayList<>();
        int count = random.nextInt(days * 2 + 1);
        Kind[] kinds = Kind.values();
        for (int i = 0; i < count; i++) {
            LocalDateTime start = lo.atStartOfDay().plusMinutes(15L * random.nextInt(days * 96));
            int duration = random.nextInt(10) == 0 ? 1 + random.nextInt(ShiftMinutes.MAX_SHIFT_MINUTES)
                    : 30 + random.nextInt(691);
            int breakMinutes = random.nextInt(3) == 0 ? 0 : random.nextInt(Math.min(91, duration));
            shifts.add(new ShiftSpan(i + 1, 1 + random.nextInt(3), start, start.plusMinutes(duration), breakMinutes,
                    kinds[random.nextInt(kinds.length)]));
        }
        List<Period> periods = new ArrayList<>();
        LocalDate cursor = lo.minusDays(10);
        int vacationCount = random.nextInt(4);
        for (int i = 0; i < vacationCount; i++) {
            LocalDate start = cursor.plusDays(random.nextInt(Math.max(1, days / 2)));
            LocalDate end = start.plusDays(random.nextInt(20));
            periods.add(new Period(i + 1, "Kỳ nghỉ " + (i + 1), start, end));
            cursor = end.plusDays(1);
        }
        return new WorkContext(shifts, new VacationCalendar(periods), RuleBook.defaults(), warn);
    }
}
