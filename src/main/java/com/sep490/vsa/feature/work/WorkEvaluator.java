package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.WorkVacationRepository.VacationRow;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WindowCheck;
import com.sep490.vsa.feature.work.rules.WindowSummary;
import com.sep490.vsa.feature.work.rules.WorkContext;
import com.sep490.vsa.feature.work.rules.WorkRuleEngine;
import com.sep490.vsa.feature.work.rules.WorkWarning;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Between the services and the rule engine (contract §6 "Context loading", BR-W07, BR-W24, BR-W25): loads what the
 * rules need about one member ({@link State}), evaluates the affected dates and asks for the member's confirmation when
 * a change makes a limit go over. The rule versions ({@code work_rule_versions}) and {@code work_warn_minutes} are read
 * on every request, so a new version or an Admin change applies at once.
 */
@Component
class WorkEvaluator {

    static final String WARN_SETTING = "work_warn_minutes";
    static final int DEFAULT_WARN_MINUTES = 1440;
    /** Said when the engine asks for a confirmation without a LIMIT_EXCEEDED message (never with the real engine). */
    static final String OVER_LIMIT = "Thay đổi này làm tổng giờ vượt giới hạn.";
    /**
     * Id of the one shift being proposed and not saved yet (create, check), as the engine expects (contract §5). When
     * several unsaved shifts are simulated at once (copy week), each copy has its own negative id instead.
     */
    static final long SIMULATED_ID = 0;

    private static final Comparator<WorkWarning> WARNING_ORDER = Comparator
            .comparing(WorkWarning::severity, Comparator.reverseOrder())
            .thenComparing(WorkWarning::from, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WorkWarning::code, Comparator.nullsLast(Comparator.naturalOrder()));

    private final WorkRuleEngine engine = new WorkRuleEngine();
    private final WorkShiftRepository shifts;
    private final WorkVacationRepository vacations;
    private final SystemSettings settings;
    private final JdbcTemplate jdbc;

    WorkEvaluator(WorkShiftRepository shifts, WorkVacationRepository vacations, SystemSettings settings,
                  JdbcTemplate jdbc) {
        this.shifts = shifts;
        this.vacations = vacations;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    WorkRuleEngine engine() {
        return engine;
    }

    /** Every row of {@code work_rule_versions}. */
    List<RuleVersion> versions() {
        return jdbc.query("""
                SELECT rule_code, effective_from, effective_to, limit_minutes, rate_pct, amount_yen, source_url,
                       verified_on, verification, note
                FROM work_rule_versions ORDER BY rule_code, effective_from""",
                (rs, i) -> new RuleVersion(rs.getString("rule_code"), rs.getObject("effective_from", LocalDate.class),
                        rs.getObject("effective_to", LocalDate.class), intOrNull(rs, "limit_minutes"),
                        rs.getString("source_url"), rs.getObject("verified_on", LocalDate.class),
                        rs.getString("verification"), rs.getString("note"), intOrNull(rs, "rate_pct"),
                        intOrNull(rs, "amount_yen")));
    }

    private static Integer intOrNull(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    RuleBook ruleBook() {
        return new RuleBook(versions());
    }

    int warnMinutes() {
        return settings.getInt(WARN_SETTING, DEFAULT_WARN_MINUTES);
    }

    /**
     * The member's non-cancelled shifts whose counted time overlaps [from − 8 days, to + 9 days) Japan time, the
     * vacations meeting that stretch, the rules and the warn threshold: enough to evaluate the windows ending in
     * [from, to] and the capacity of those dates.
     */
    State load(long userId, LocalDate from, LocalDate to, Instant now) {
        LocalDate first = from.minusDays(8);
        LocalDate last = to.plusDays(9);
        List<ShiftSpan> spans = new ArrayList<>();
        for (ShiftRow row : shifts.overlapping(userId, WorkTime.startOf(first), WorkTime.startOf(last), false)) {
            row.span(now).ifPresent(spans::add);
        }
        List<VacationCalendar.Period> periods = vacations.overlapping(userId, first, last).stream()
                .map(VacationRow::period).toList();
        return new State(spans, periods, ruleBook(), warnMinutes());
    }

    /** The warnings and checks of the windows / dates ending in the ranges (see {@link #plan}). */
    Evaluation evaluate(WorkContext ctx, List<DateRange> ranges) {
        List<DateRange> plan = plan(ranges);
        if (plan.size() == 1) {
            return engine.evaluate(ctx, plan.get(0).from(), plan.get(0).to());
        }
        // A Monday–Sunday week (LABOR_WEEK) meeting two pieces is checked by both: kept once (same rule, code, dates,
        // shift for warnings; WindowCheck.key plus first date for checks)
        Map<String, WorkWarning> warnings = new LinkedHashMap<>();
        Map<String, WindowCheck> checks = new LinkedHashMap<>();
        Severity status = Severity.NORMAL;
        for (DateRange range : plan) {
            Evaluation part = engine.evaluate(ctx, range.from(), range.to());
            for (WorkWarning w : part.warnings()) {
                warnings.putIfAbsent(w.ruleCode() + "|" + w.code() + "|" + w.from() + "|" + w.to() + "|" + w.shiftId(), w);
            }
            for (WindowCheck c : part.checks()) {
                checks.putIfAbsent(c.key() + "|" + c.from(), c);
            }
            status = Severity.worse(status, part.status());
        }
        List<WorkWarning> sorted = new ArrayList<>(warnings.values());
        sorted.sort(WARNING_ORDER);
        return new Evaluation(plan.get(0).from(), plan.get(plan.size() - 1).to(), sorted,
                new ArrayList<>(checks.values()), status);
    }

    /** The worst TERM_WEEK window or VACATION_DAY date ending in the ranges; null when no rule applies there. */
    WindowSummary worst(WorkContext ctx, List<DateRange> ranges) {
        WindowSummary worst = null;
        for (DateRange range : plan(ranges)) {
            WindowSummary part = engine.worst(ctx, range.from(), range.to());
            if (part != null && (worst == null || worse(part, worst))) {
                worst = part;
            }
        }
        return worst;
    }

    /**
     * BR-W07: when the change from {@code before} to {@code after} makes a limit go over (or further over) on a window
     * of the ranges and {@code confirmToken} is not the token of {@code after}, 409 WMSG-05 with the warnings and the
     * token to send back; nothing is written. Otherwise the evaluation of {@code after}.
     */
    Evaluation requireConfirmation(State before, State after, List<DateRange> ranges, String confirmToken) {
        Evaluation old = evaluate(before.context(), ranges);
        Evaluation now = evaluate(after.context(), ranges);
        if (WorkRuleEngine.needsConfirmation(old, now)) {
            String expected = WorkRuleEngine.confirmToken(now);
            if (!expected.equals(confirmToken == null ? "" : confirmToken)) {
                List<WorkWarning> shown = atLeastWarning(now.warnings());
                String first = shown.stream().filter(w -> w.severity() == Severity.LIMIT_EXCEEDED)
                        .map(WorkWarning::message).filter(Objects::nonNull).findFirst().orElse(OVER_LIMIT);
                throw WorkException.confirmation(first + WorkException.ASK_TO_SAVE, shown, expected);
            }
        }
        return now;
    }

    /**
     * The warnings of a just-saved new shift, which the engine saw as the simulated shift 0: its LABOR_BREAK warning
     * names the saved id instead, so the page can point at it.
     */
    static List<WorkWarning> savedAs(List<WorkWarning> warnings, long id) {
        return warnings.stream().map(w -> w.shiftId() == null || w.shiftId() != SIMULATED_ID ? w
                : new WorkWarning(w.code(), w.severity(), w.actualSeverity(), w.ruleCode(), w.message(), w.from(),
                        w.to(), w.actualMinutes(), w.forecastMinutes(), w.limitMinutes(), w.remainingMinutes(),
                        w.exceededMinutes(), w.sourceUrl(), w.verification(), w.basis(), w.basisNote(),
                        w.includesUnconfirmed(), w.allocationSensitive(), w.windowCount(), id)).toList();
    }

    /** WARNING and higher (no INFO), in the engine's order. */
    static List<WorkWarning> atLeastWarning(List<WorkWarning> warnings) {
        return warnings.stream().filter(w -> w.severity().compareTo(Severity.WARNING) >= 0).toList();
    }

    /**
     * The ranges as the engine takes them (at most {@link WorkRuleEngine#MAX_RANGE_DAYS} dates each): one range from
     * the first date to the last when that is short enough, else the ranges merged where they meet and cut in pieces
     * (e.g. a shift moved from three years ago to next month: the windows in between are not affected).
     */
    static List<DateRange> plan(List<DateRange> ranges) {
        List<DateRange> sorted = ranges.stream().sorted(Comparator.comparing(DateRange::from)).toList();
        LocalDate min = sorted.get(0).from();
        LocalDate max = sorted.stream().map(DateRange::to).max(Comparator.naturalOrder()).orElseThrow();
        if (ChronoUnit.DAYS.between(min, max) + 1 <= WorkRuleEngine.MAX_RANGE_DAYS) {
            return List.of(new DateRange(min, max));
        }
        List<DateRange> merged = new ArrayList<>();
        for (DateRange range : sorted) {
            DateRange last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && !range.from().isAfter(last.to().plusDays(1))) {
                merged.set(merged.size() - 1, new DateRange(last.from(),
                        range.to().isAfter(last.to()) ? range.to() : last.to()));
            } else {
                merged.add(range);
            }
        }
        List<DateRange> pieces = new ArrayList<>();
        for (DateRange range : merged) {
            LocalDate from = range.from();
            while (!from.isAfter(range.to())) {
                LocalDate to = from.plusDays(WorkRuleEngine.MAX_RANGE_DAYS - 1L);
                if (to.isAfter(range.to())) {
                    to = range.to();
                }
                pieces.add(new DateRange(from, to));
                from = to.plusDays(1);
            }
        }
        return pieces;
    }

    /** Higher severity, then larger forecast − limit, then earlier (the order of {@code WorkRuleEngine.worst}). */
    private static boolean worse(WindowSummary a, WindowSummary b) {
        int bySeverity = a.severity().compareTo(b.severity());
        if (bySeverity != 0) {
            return bySeverity > 0;
        }
        int overA = a.forecastMinutes() - a.limitMinutes();
        int overB = b.forecastMinutes() - b.limitMinutes();
        if (overA != overB) {
            return overA > overB;
        }
        return a.to().isBefore(b.to());
    }

    /** Dates from..to, inclusive, from ≤ to. */
    record DateRange(LocalDate from, LocalDate to) {

        DateRange {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            if (to.isBefore(from)) {
                LocalDate swap = from;
                from = to;
                to = swap;
            }
        }

        /** Windows ending on these dates: the first date to the last date + 6 (BR-W25). */
        static DateRange affected(LocalDate first, LocalDate last) {
            return new DateRange(first, last.plusDays(6));
        }
    }

    /**
     * What the rules know about one member, before or after a change: the shifts as {@link ShiftSpan}s, the long
     * vacations, the rule versions and the warn threshold. Immutable; the {@code with…} methods give a changed copy.
     */
    record State(List<ShiftSpan> shifts, List<VacationCalendar.Period> periods, RuleBook rules, int warnMinutes) {

        State {
            shifts = List.copyOf(shifts);
            periods = List.copyOf(periods);
        }

        WorkContext context() {
            return new WorkContext(shifts, new VacationCalendar(periods), rules, warnMinutes);
        }

        State withoutShift(long id) {
            return new State(shifts.stream().filter(s -> s.id() != id).toList(), periods, rules, warnMinutes);
        }

        State withShift(ShiftSpan span) {
            List<ShiftSpan> next = new ArrayList<>(shifts);
            next.add(span);
            return new State(next, periods, rules, warnMinutes);
        }

        State withoutVacation(long id) {
            return new State(shifts, periods.stream().filter(p -> p.id() != id).toList(), rules, warnMinutes);
        }

        State withVacation(VacationCalendar.Period period) {
            List<VacationCalendar.Period> next = new ArrayList<>(periods);
            next.add(period);
            next.sort(Comparator.comparing(VacationCalendar.Period::start));
            return new State(shifts, next, rules, warnMinutes);
        }
    }
}
