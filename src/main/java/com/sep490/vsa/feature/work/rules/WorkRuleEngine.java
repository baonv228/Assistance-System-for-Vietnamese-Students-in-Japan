package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;
import com.sep490.vsa.feature.work.calc.RollingWindows;
import com.sep490.vsa.feature.work.calc.ShiftSpan;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Runs every {@link WorkRule} under both allocations, keeps the worse level per window (BR-W03), groups consecutive
 * windows of the same rule and level into one warning (the worst window's numbers, {@code windowCount}), and answers
 * the questions the services ask. Spring-free; the service makes one instance ({@code new WorkRuleEngine()}).
 * <p>
 * Implementation notes (core agent):
 * <ul>
 *   <li>Per-date minutes are built once per allocation over [from − 7, to + 7] ({@link DayTotals}) and every 7-date
 *       window is read from prefix sums ({@link RollingWindows}): one evaluation is O(dates + shifts).</li>
 *   <li>A rule runs under the allocations it names ({@link WorkRule#allocations()}); for a rule run under both, the
 *       check of a key is the one with the higher severity (tie: higher forecast, then higher actual, then SPLIT) and
 *       {@code allocationSensitive} is set when the two severities differ (a key missing in one allocation = NORMAL
 *       there). The kept check keeps its own numbers and actualSeverity, so they always belong together.</li>
 *   <li>LABOR_DAY checks on a date that has a VACATION_DAY check are dropped (the stricter immigration limit already
 *       speaks for that date).</li>
 *   <li>Phase 2: a rule over Monday–Sunday weeks ({@link WorkRule#wholeWeeks()}, LABOR_WEEK) gets totals covering every
 *       week that meets [from, to] and keeps each check whose week meets the range (its Sunday may lie after
 *       {@code to}); its warning takes the source of the version on the Monday; it is never grouped (not in
 *       {@code GROUPED}), never asks for a confirmation (not in {@code CONFIRMED}) and, being INFO, never sets the
 *       status.</li>
 *   <li>Messages state figures, never that the member is within the law (BR-W15, {@link WorkWarnings#FORBIDDEN_PHRASES}).</li>
 * </ul>
 */
public final class WorkRuleEngine {

    /** Longest range {@link #evaluate} and {@link #capacities} accept (from..to, inclusive). */
    public static final int MAX_RANGE_DAYS = 400;

    /** Rule codes whose consecutive checks of one level form one warning. */
    private static final Set<String> GROUPED =
            Set.of(RuleBook.TERM_WEEK, RuleBook.VACATION_DAY, RuleBook.MIXED_WINDOW);

    /** Rule codes BR-W07 asks a confirmation for. */
    private static final Set<String> CONFIRMED = Set.of(RuleBook.TERM_WEEK, RuleBook.VACATION_DAY);

    private static final int WEEK = RollingWindows.WEEK;

    private static final Comparator<WindowCheck> CHECK_ORDER = Comparator.comparing(WindowCheck::to)
            .thenComparing(WindowCheck::ruleCode)
            .thenComparing(WindowCheck::shiftId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private static final Comparator<WorkWarning> WARNING_ORDER = Comparator
            .comparing(WorkWarning::severity, Comparator.reverseOrder())
            .thenComparing(WorkWarning::from, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WorkWarning::code)
            .thenComparing(WorkWarning::to, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WorkWarning::shiftId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private final List<WorkRule> rules;

    /** Codes of the rules over Monday–Sunday weeks ({@link WorkRule#wholeWeeks()}). */
    private final Set<String> wholeWeekCodes;

    public WorkRuleEngine() {
        this(defaultRules());
    }

    public WorkRuleEngine(List<WorkRule> rules) {
        this.rules = List.copyOf(rules);
        Set<String> weekly = new HashSet<>();
        for (WorkRule rule : this.rules) {
            if (rule.wholeWeeks()) {
                weekly.add(rule.code());
            }
        }
        this.wholeWeekCodes = Set.copyOf(weekly);
    }

    /**
     * TERM_WEEK, VACATION_DAY, MIXED_WINDOW, LABOR_DAY, LABOR_BREAK and (Phase 2) LABOR_WEEK rules
     * (PROHIBITED_WORKPLACE is per place).
     */
    public static List<WorkRule> defaultRules() {
        return List.of(new TermWeekLimitRule(), new VacationDayLimitRule(), new MixedWindowRule(),
                new LaborDayHoursRule(), new BreakRule(), new LaborWeekHoursRule());
    }

    public List<WorkRule> rules() {
        return rules;
    }

    /**
     * Warnings and checks of the windows / dates / shifts whose last date lies in [from, to]. from ≤ to and at most
     * {@link #MAX_RANGE_DAYS} dates, else IllegalArgumentException.
     */
    public Evaluation evaluate(WorkContext ctx, LocalDate from, LocalDate to) {
        requireRange(ctx, from, to);
        // [from − 7, to + 7], widened to whole Monday–Sunday weeks for the weekly rules (the same dates today: the
        // Monday on or before `from` and the Sunday on or after `to` are at most 6 dates away).
        LocalDate first = earlier(from.minusDays(WEEK), LaborWeekHoursRule.mondayOf(from));
        LocalDate last = later(to.plusDays(WEEK), LaborWeekHoursRule.sundayOf(to));
        Totals totals = Totals.of(ctx, first, last);
        Map<String, WindowCheck> merged = new HashMap<>();
        for (WorkRule rule : rules) {
            Set<Allocation> allocations = rule.allocations();
            boolean weeks = rule.wholeWeeks();
            Map<String, WindowCheck> split = allocations.contains(Allocation.SPLIT)
                    ? byKey(rule.check(ctx, totals.split, Allocation.SPLIT, from, to), from, to, weeks) : null;
            Map<String, WindowCheck> startDay = allocations.contains(Allocation.START_DAY)
                    ? byKey(rule.check(ctx, totals.startDay, Allocation.START_DAY, from, to), from, to, weeks) : null;
            Map<String, WindowCheck> ofRule;
            if (split != null && startDay != null) {
                ofRule = mergeAllocations(split, startDay);
            } else {
                ofRule = split != null ? split : startDay != null ? startDay : Map.of();
            }
            ofRule.forEach((key, check) -> merged.merge(key, check, (a, b) ->
                    withSensitivity(pick(a, b), a.allocationSensitive() || b.allocationSensitive())));
        }
        Set<LocalDate> vacationChecked = new HashSet<>();
        for (WindowCheck check : merged.values()) {
            if (RuleBook.VACATION_DAY.equals(check.ruleCode())) {
                vacationChecked.add(check.to());
            }
        }
        List<WindowCheck> checks = new ArrayList<>();
        for (WindowCheck check : merged.values()) {
            if (RuleBook.LABOR_DAY.equals(check.ruleCode()) && vacationChecked.contains(check.to())) {
                continue;
            }
            checks.add(check);
        }
        checks.sort(CHECK_ORDER);
        Severity status = Severity.NORMAL;
        for (WindowCheck check : checks) {
            if (check.severity().countsForStatus()) {
                status = Severity.worse(status, check.severity());
            }
        }
        return new Evaluation(from, to, warnings(ctx, checks, wholeWeekCodes), checks, status);
    }

    /** The TERM_WEEK window [end − 6, end] (term dates only); null when it holds no term date or no version applies. */
    public WindowSummary termWindow(WorkContext ctx, LocalDate end) {
        requireContext(ctx);
        Objects.requireNonNull(end, "end");
        Totals totals = Totals.of(ctx, end.minusDays(WEEK - 1), end);
        return termSummary(ctx, totals, end);
    }

    /** The VACATION_DAY numbers of the date; null when it is not a long-vacation date or no version applies. */
    public WindowSummary vacationDay(WorkContext ctx, LocalDate day) {
        requireContext(ctx);
        Objects.requireNonNull(day, "day");
        Totals totals = Totals.of(ctx, day, day);
        return vacationSummary(ctx, totals, day);
    }

    /**
     * The worst TERM_WEEK window or VACATION_DAY date whose last date lies in [from, to] (higher severity, then larger
     * forecast − limit, then earlier); null when no rule applies there. Same range rules as {@link #evaluate}.
     */
    public WindowSummary worst(WorkContext ctx, LocalDate from, LocalDate to) {
        requireRange(ctx, from, to);
        Totals totals = Totals.of(ctx, from.minusDays(WEEK), to.plusDays(WEEK));
        WindowSummary worst = null;
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            worst = worse(worst, termSummary(ctx, totals, day));
            worst = worse(worst, vacationSummary(ctx, totals, day));
        }
        return worst;
    }

    /**
     * The simulation's main result (QA report 16/12/2026, BUG-W002 / BUG-W003): among the windows and dates a shift
     * with minutes on {@code dates} counts in — the TERM_WEEK windows holding one of those dates that is a term date
     * (a vacation date's minutes are not counted there) and the VACATION_DAY dates among them — the worst one in
     * {@code after} (higher severity, then larger forecast − limit, then earlier), and that same window or date in
     * {@code baseline}, read under the allocation {@code after} shows there. Windows or dates the shift has no minutes
     * in are never taken, however bad they are. {@code baseline} and {@code after} hold the same vacations and rules;
     * {@code dates} are the shift's dates (start date to the date of its last minute, at most a few).
     */
    public WindowComparison compare(WorkContext baseline, WorkContext after, Collection<LocalDate> dates) {
        requireContext(baseline);
        requireContext(after);
        Objects.requireNonNull(dates, "dates");
        SortedSet<LocalDate> days = new TreeSet<>(dates);
        if (days.isEmpty()) {
            return WindowComparison.NONE;
        }
        LocalDate first = days.first();
        LocalDate last = days.last();
        requireRange(after, first, last);
        Totals withShift = Totals.of(after, first.minusDays(WEEK), last.plusDays(WEEK));
        Totals without = Totals.of(baseline, first.minusDays(WEEK), last.plusDays(WEEK));
        Set<LocalDate> windowEnds = new HashSet<>();
        Set<LocalDate> vacationDays = new HashSet<>();
        for (LocalDate day : days) {
            if (withShift.split.vacation(day)) {
                vacationDays.add(day);
            } else {
                for (int k = 0; k < WEEK; k++) {
                    windowEnds.add(day.plusDays(k));
                }
            }
        }
        WindowSummary worst = null;
        Allocation allocation = null;
        LocalDate kept = null;
        String keptRule = null;
        for (LocalDate day = first; !day.isAfter(last.plusDays(WEEK - 1)); day = day.plusDays(1)) {
            if (windowEnds.contains(day)) {
                WindowSummary candidate = termSummary(after, withShift, day);
                if (candidate != null && worse(worst, candidate) == candidate) {
                    worst = candidate;
                    allocation = termAllocation(withShift, day);
                    kept = day;
                    keptRule = RuleBook.TERM_WEEK;
                }
            }
            if (vacationDays.contains(day)) {
                WindowSummary candidate = vacationSummary(after, withShift, day);
                if (candidate != null && worse(worst, candidate) == candidate) {
                    worst = candidate;
                    allocation = vacationAllocation(withShift, day);
                    kept = day;
                    keptRule = RuleBook.VACATION_DAY;
                }
            }
        }
        if (worst == null) {
            return WindowComparison.NONE;
        }
        WindowSummary before = RuleBook.TERM_WEEK.equals(keptRule)
                ? termSummary(baseline, without, kept, allocation)
                : vacationSummary(baseline, without, kept, allocation);
        return new WindowComparison(before, worst, allocation);
    }

    /**
     * True when a shift with minutes on {@code dates} and the id {@code shiftId} counts in the check, so the check is
     * one the shift can change: a LABOR_BREAK check is that shift's own; a TERM_WEEK window holds one of the dates that
     * is a term date (its rule counts term dates only); any other check holds one of the dates.
     */
    public static boolean counts(WorkContext ctx, WindowCheck check, Collection<LocalDate> dates, long shiftId) {
        Objects.requireNonNull(check, "check");
        if (check.shiftId() != null) {
            return check.shiftId() == shiftId;
        }
        boolean term = RuleBook.TERM_WEEK.equals(check.ruleCode());
        for (LocalDate day : dates) {
            boolean inside = !day.isBefore(check.from()) && !day.isAfter(check.to());
            if (inside && (!term || ctx.vacations().at(day).isEmpty())) {
                return true;
            }
        }
        return false;
    }

    /** The warnings of some checks of one evaluation, grouped and sorted as {@link #evaluate} does. */
    public List<WorkWarning> warningsOf(WorkContext ctx, Collection<WindowCheck> checks) {
        requireContext(ctx);
        List<WindowCheck> sorted = new ArrayList<>(checks);
        sorted.sort(CHECK_ORDER);
        return warnings(ctx, sorted, wholeWeekCodes);
    }

    /**
     * Extra minutes that could still be worked on the date without any TERM_WEEK window or VACATION_DAY date going over
     * its limit, other shifts unchanged: term date → limit − max of the 7 windows holding it (term minutes); vacation
     * date → limit − that date's minutes; the smaller over both allocations; never below 0. A date where no rule
     * applies gets {@link Integer#MAX_VALUE}.
     * <p>
     * When the windows holding the date fall under different TERM_WEEK versions, each window's own limit is used (the
     * smallest headroom wins).
     */
    public int capacity(WorkContext ctx, LocalDate day) {
        requireContext(ctx);
        Objects.requireNonNull(day, "day");
        Totals totals = Totals.of(ctx, day.minusDays(WEEK), day.plusDays(WEEK));
        return capacity(ctx, totals, day);
    }

    /** {@link #capacity} of every date in [from, to]. Same range rules as {@link #evaluate}. */
    public SortedMap<LocalDate, Integer> capacities(WorkContext ctx, LocalDate from, LocalDate to) {
        requireRange(ctx, from, to);
        Totals totals = Totals.of(ctx, from.minusDays(WEEK), to.plusDays(WEEK));
        SortedMap<LocalDate, Integer> out = new TreeMap<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            out.put(d, capacity(ctx, totals, d));
        }
        return out;
    }

    /**
     * BR-W07: true when {@code after} holds a TERM_WEEK or VACATION_DAY check at LIMIT_EXCEEDED whose key is not at
     * LIMIT_EXCEEDED in {@code before}, or is but with a smaller forecast. Both cover the same range. A null
     * {@code before} counts as an evaluation without any check.
     */
    public static boolean needsConfirmation(Evaluation before, Evaluation after) {
        Objects.requireNonNull(after, "after");
        Map<String, WindowCheck> previous = new HashMap<>();
        if (before != null) {
            for (WindowCheck check : before.checks()) {
                previous.put(check.key(), check);
            }
        }
        for (WindowCheck check : after.checks()) {
            if (!CONFIRMED.contains(check.ruleCode()) || check.severity() != Severity.LIMIT_EXCEEDED) {
                continue;
            }
            WindowCheck old = previous.get(check.key());
            if (old == null || old.severity() != Severity.LIMIT_EXCEEDED
                    || old.forecastMinutes() < check.forecastMinutes()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Token the client sends back to confirm {@code after}: lowercase hex SHA-256 of the sorted lines
     * "ruleCode|to|forecastMinutes" of its TERM_WEEK / VACATION_DAY checks at LIMIT_EXCEEDED, joined by "\n";
     * "" when there is none.
     */
    public static String confirmToken(Evaluation after) {
        Objects.requireNonNull(after, "after");
        List<String> lines = new ArrayList<>();
        for (WindowCheck check : after.checks()) {
            if (CONFIRMED.contains(check.ruleCode()) && check.severity() == Severity.LIMIT_EXCEEDED) {
                lines.add(check.ruleCode() + "|" + check.to() + "|" + check.forecastMinutes());
            }
        }
        if (lines.isEmpty()) {
            return "";
        }
        lines.sort(Comparator.naturalOrder());
        return WorkWarnings.sha256(String.join("\n", lines));
    }

    // ---------------------------------------------------------------- merging and grouping

    /**
     * Checks of one allocation by key, the ones at NORMAL left out, and the ones whose last date lies outside
     * [from, to] — or, for a whole-week rule, whose dates do not meet [from, to].
     */
    private static Map<String, WindowCheck> byKey(List<WindowCheck> checks, LocalDate from, LocalDate to,
                                                  boolean wholeWeeks) {
        Map<String, WindowCheck> out = new LinkedHashMap<>();
        for (WindowCheck check : checks) {
            boolean outside = wholeWeeks
                    ? check.to().isBefore(from) || check.from().isAfter(to)
                    : check.to().isBefore(from) || check.to().isAfter(to);
            if (check.severity() == Severity.NORMAL || outside) {
                continue;
            }
            out.merge(check.key(), check, WorkRuleEngine::pick);
        }
        return out;
    }

    private static Map<String, WindowCheck> mergeAllocations(Map<String, WindowCheck> split,
                                                             Map<String, WindowCheck> startDay) {
        Map<String, WindowCheck> out = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>(split.keySet());
        keys.addAll(startDay.keySet());
        for (String key : keys) {
            WindowCheck s = split.get(key);
            WindowCheck d = startDay.get(key);
            Severity bySplit = s == null ? Severity.NORMAL : s.severity();
            Severity byStartDay = d == null ? Severity.NORMAL : d.severity();
            out.put(key, withSensitivity(pick(s, d), bySplit != byStartDay));
        }
        return out;
    }

    /** The worse of two checks of one key: higher severity, then higher forecast, then higher actual, then the first. */
    private static WindowCheck pick(WindowCheck a, WindowCheck b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        int bySeverity = a.severity().compareTo(b.severity());
        if (bySeverity != 0) {
            return bySeverity > 0 ? a : b;
        }
        if (a.forecastMinutes() != b.forecastMinutes()) {
            return a.forecastMinutes() > b.forecastMinutes() ? a : b;
        }
        return b.actualMinutes() > a.actualMinutes() ? b : a;
    }

    private static WindowCheck withSensitivity(WindowCheck c, boolean sensitive) {
        if (c.allocationSensitive() == sensitive) {
            return c;
        }
        return new WindowCheck(c.ruleCode(), c.from(), c.to(), c.shiftId(), c.actualMinutes(), c.forecastMinutes(),
                c.limitMinutes(), c.severity(), c.actualSeverity(), c.includesUnconfirmed(), sensitive);
    }

    /** Groups the merged checks (already in date order) into sorted warnings. */
    private static List<WorkWarning> warnings(WorkContext ctx, List<WindowCheck> checks, Set<String> weekly) {
        Map<String, List<WindowCheck>> grouped = new TreeMap<>();
        List<WorkWarning> out = new ArrayList<>();
        for (WindowCheck check : checks) {
            if (GROUPED.contains(check.ruleCode())) {
                grouped.computeIfAbsent(check.ruleCode(), k -> new ArrayList<>()).add(check);
            } else {
                out.add(warning(ctx, check, 1, check.includesUnconfirmed(), check.allocationSensitive(), weekly));
            }
        }
        for (List<WindowCheck> ofRule : grouped.values()) {
            ofRule.sort(Comparator.comparing(WindowCheck::to));
            List<WindowCheck> group = new ArrayList<>();
            for (WindowCheck check : ofRule) {
                if (!group.isEmpty()) {
                    WindowCheck last = group.get(group.size() - 1);
                    boolean continues = last.severity() == check.severity()
                            && last.to().plusDays(1).equals(check.to());
                    if (!continues) {
                        out.add(groupWarning(ctx, group, weekly));
                        group = new ArrayList<>();
                    }
                }
                group.add(check);
            }
            if (!group.isEmpty()) {
                out.add(groupWarning(ctx, group, weekly));
            }
        }
        out.sort(WARNING_ORDER);
        return out;
    }

    private static WorkWarning groupWarning(WorkContext ctx, List<WindowCheck> group, Set<String> weekly) {
        WindowCheck worst = group.get(0);
        boolean unconfirmed = false;
        boolean sensitive = false;
        for (WindowCheck check : group) {
            if (check.forecastMinutes() > worst.forecastMinutes()) {
                worst = check;
            }
            unconfirmed |= check.includesUnconfirmed();
            sensitive |= check.allocationSensitive();
        }
        return warning(ctx, worst, group.size(), unconfirmed, sensitive, weekly);
    }

    private static WorkWarning warning(WorkContext ctx, WindowCheck check, int windowCount, boolean unconfirmed,
                                       boolean sensitive, Set<String> weekly) {
        // A whole-week check uses the version on its Monday (the one it was checked with), the others the one on their
        // last date.
        Optional<RuleVersion> version = ctx.rules().at(check.ruleCode(),
                weekly.contains(check.ruleCode()) ? check.from() : check.to());
        Integer limit = check.limitMinutes();
        Integer remaining = limit == null ? null : Math.max(0, limit - check.forecastMinutes());
        Integer exceeded = limit == null ? null : Math.max(0, check.forecastMinutes() - limit);
        ShiftSpan shift = check.shiftId() == null ? null : shiftOf(ctx, check);
        return new WorkWarning(WarningTexts.code(check.ruleCode(), check.severity()), check.severity(),
                check.actualSeverity(), check.ruleCode(), WarningTexts.message(check, windowCount, shift),
                check.from(), check.to(), check.actualMinutes(), check.forecastMinutes(), limit, remaining, exceeded,
                version.map(RuleVersion::sourceUrl).orElse(null),
                version.map(RuleVersion::verification).orElse("UNVERIFIED"),
                WarningTexts.basis(check.ruleCode()), WarningTexts.basisNote(check.ruleCode(), sensitive),
                unconfirmed, sensitive, windowCount, check.shiftId());
    }

    private static ShiftSpan shiftOf(WorkContext ctx, WindowCheck check) {
        for (ShiftSpan shift : ctx.shifts()) {
            if (shift.id() == check.shiftId() && shift.start().toLocalDate().equals(check.to())) {
                return shift;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- summaries and capacity

    private static WindowSummary termSummary(WorkContext ctx, Totals totals, LocalDate end) {
        return termSummary(ctx, totals, end, null);
    }

    /** The allocation whose numbers a TERM_WEEK summary shows: the higher forecast, then the higher actual, then SPLIT. */
    private static Allocation termAllocation(Totals totals, LocalDate end) {
        int i = totals.splitSums.index(end);
        WindowSums s = totals.splitSums;
        WindowSums d = totals.startDaySums;
        boolean takeStartDay = d.termForecast[i] > s.termForecast[i]
                || (d.termForecast[i] == s.termForecast[i] && d.termActual[i] > s.termActual[i]);
        return takeStartDay ? Allocation.START_DAY : Allocation.SPLIT;
    }

    /** The TERM_WEEK summary with the numbers of {@code take}; null = {@link #termAllocation}. */
    private static WindowSummary termSummary(WorkContext ctx, Totals totals, LocalDate end, Allocation take) {
        Optional<Integer> limitOf = Levels.limit(ctx.rules(), RuleBook.TERM_WEEK, end);
        if (limitOf.isEmpty()) {
            return null;
        }
        int i = totals.splitSums.index(end);
        if (totals.splitSums.termDates[i] == 0) {
            return null;
        }
        int limit = limitOf.get();
        int warn = ctx.warnMinutes();
        WindowSums s = totals.splitSums;
        WindowSums d = totals.startDaySums;
        Allocation taken = take == null ? termAllocation(totals, end) : take;
        WindowSums c = taken == Allocation.START_DAY ? d : s;
        boolean sensitive = Levels.term(s.termForecast[i], warn, limit) != Levels.term(d.termForecast[i], warn, limit);
        int forecast = c.termForecast[i];
        int actual = c.termActual[i];
        return new WindowSummary(RuleBook.TERM_WEEK, end.minusDays(WEEK - 1), end, limit, actual, forecast - actual,
                forecast, Math.max(0, limit - forecast), Math.max(0, forecast - limit),
                Levels.term(forecast, warn, limit), Levels.term(actual, warn, limit), c.termPending[i] > 0, sensitive,
                c.vacationDates[i] > 0);
    }

    private static WindowSummary vacationSummary(WorkContext ctx, Totals totals, LocalDate day) {
        return vacationSummary(ctx, totals, day, null);
    }

    /** The allocation whose numbers a VACATION_DAY summary shows: the higher forecast, then the higher actual, then SPLIT. */
    private static Allocation vacationAllocation(Totals totals, LocalDate day) {
        DayTotals s = totals.split;
        DayTotals d = totals.startDay;
        boolean takeStartDay = d.forecast(day) > s.forecast(day)
                || (d.forecast(day) == s.forecast(day) && d.actual(day) > s.actual(day));
        return takeStartDay ? Allocation.START_DAY : Allocation.SPLIT;
    }

    /** The VACATION_DAY summary with the numbers of {@code take}; null = {@link #vacationAllocation}. */
    private static WindowSummary vacationSummary(WorkContext ctx, Totals totals, LocalDate day, Allocation take) {
        if (!totals.split.vacation(day)) {
            return null;
        }
        Optional<Integer> limitOf = Levels.limit(ctx.rules(), RuleBook.VACATION_DAY, day);
        if (limitOf.isEmpty()) {
            return null;
        }
        int limit = limitOf.get();
        DayTotals s = totals.split;
        DayTotals d = totals.startDay;
        Allocation taken = take == null ? vacationAllocation(totals, day) : take;
        DayTotals c = taken == Allocation.START_DAY ? d : s;
        boolean sensitive = Levels.day(s.forecast(day), limit) != Levels.day(d.forecast(day), limit);
        int forecast = c.forecast(day);
        int actual = c.actual(day);
        return new WindowSummary(RuleBook.VACATION_DAY, day, day, limit, actual, forecast - actual, forecast,
                Math.max(0, limit - forecast), Math.max(0, forecast - limit), Levels.day(forecast, limit),
                Levels.day(actual, limit), c.pending(day) > 0, sensitive, false);
    }

    /** Higher severity, then larger forecast − limit, then the one already kept (the earlier). */
    private static WindowSummary worse(WindowSummary kept, WindowSummary candidate) {
        if (candidate == null) {
            return kept;
        }
        if (kept == null) {
            return candidate;
        }
        int bySeverity = candidate.severity().compareTo(kept.severity());
        if (bySeverity != 0) {
            return bySeverity > 0 ? candidate : kept;
        }
        long keptOver = (long) kept.forecastMinutes() - kept.limitMinutes();
        long candidateOver = (long) candidate.forecastMinutes() - candidate.limitMinutes();
        return candidateOver > keptOver ? candidate : kept;
    }

    private static int capacity(WorkContext ctx, Totals totals, LocalDate day) {
        long room = Math.min(room(ctx, totals.split, totals.splitSums, day),
                room(ctx, totals.startDay, totals.startDaySums, day));
        if (room == Long.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) Math.max(0, Math.min(room, Integer.MAX_VALUE - 1L));
    }

    /** Headroom of the date under one allocation; Long.MAX_VALUE when no rule applies. */
    private static long room(WorkContext ctx, DayTotals totals, WindowSums sums, LocalDate day) {
        if (totals.vacation(day)) {
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.VACATION_DAY, day);
            return limit.isEmpty() ? Long.MAX_VALUE : (long) limit.get() - totals.forecast(day);
        }
        long room = Long.MAX_VALUE;
        for (int k = 0; k < WEEK; k++) {
            LocalDate end = day.plusDays(k);
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.TERM_WEEK, end);
            if (limit.isPresent()) {
                room = Math.min(room, (long) limit.get() - sums.termForecast[sums.index(end)]);
            }
        }
        return room;
    }

    // ---------------------------------------------------------------- arguments

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static void requireContext(WorkContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(ctx.rules(), "ctx.rules");
        Objects.requireNonNull(ctx.vacations(), "ctx.vacations");
    }

    private static void requireRange(WorkContext ctx, LocalDate from, LocalDate to) {
        requireContext(ctx);
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("from " + from + " is after to " + to);
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("At most " + MAX_RANGE_DAYS + " dates");
        }
    }

    /** Per-date totals and window sums of both allocations over one range. */
    private static final class Totals {
        final DayTotals split;
        final DayTotals startDay;
        final WindowSums splitSums;
        final WindowSums startDaySums;

        private Totals(DayTotals split, DayTotals startDay) {
            this.split = split;
            this.startDay = startDay;
            this.splitSums = WindowSums.of(split);
            this.startDaySums = WindowSums.of(startDay);
        }

        static Totals of(WorkContext ctx, LocalDate from, LocalDate to) {
            Map<Allocation, DayTotals> byAllocation = new EnumMap<>(Allocation.class);
            for (Allocation allocation : Allocation.values()) {
                byAllocation.put(allocation, DayTotals.of(from, to, ctx.shifts(), allocation, ctx.vacations()));
            }
            return new Totals(byAllocation.get(Allocation.SPLIT), byAllocation.get(Allocation.START_DAY));
        }
    }
}
