package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.Blocking;
import com.sep490.vsa.feature.work.WorkDtos.Bucket;
import com.sep490.vsa.feature.work.WorkDtos.CheckResult;
import com.sep490.vsa.feature.work.WorkDtos.Day;
import com.sep490.vsa.feature.work.WorkDtos.MonthTotals;
import com.sep490.vsa.feature.work.WorkDtos.NextShift;
import com.sep490.vsa.feature.work.WorkDtos.NoSummary;
import com.sep490.vsa.feature.work.WorkDtos.Overview;
import com.sep490.vsa.feature.work.WorkDtos.PlaceMinutes;
import com.sep490.vsa.feature.work.WorkDtos.Rules;
import com.sep490.vsa.feature.work.WorkDtos.Shift;
import com.sep490.vsa.feature.work.WorkDtos.Statistics;
import com.sep490.vsa.feature.work.WorkDtos.Summary;
import com.sep490.vsa.feature.work.WorkDtos.Totals;
import com.sep490.vsa.feature.work.WorkDtos.VacationRef;
import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkShiftChecks.Draft;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.Severity;
import com.sep490.vsa.feature.work.rules.WindowCheck;
import com.sep490.vsa.feature.work.rules.WindowComparison;
import com.sep490.vsa.feature.work.rules.WindowSummary;
import com.sep490.vsa.feature.work.rules.WorkContext;
import com.sep490.vsa.feature.work.rules.WorkRuleEngine;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;

/**
 * What the member reads about their own hours (FR-04, FR-05, FR-06, FR-07, FR-11): the week overview, "Kiểm tra nhận thêm
 * ca", statistics and the rules in force. Read-only transactions that lock nothing and write nothing (BR-W21).
 * Minutes per date use {@link Allocation#SPLIT}; warnings and window numbers come from the rule engine.
 */
@Service
public class WorkInsightService {

    static final int STATISTICS_MAX_DAYS = 400;
    static final int PENDING_LISTED = 20;
    static final String BAD_DATE = "Ngày không hợp lệ.";
    static final String BAD_BY = "Cách nhóm không hợp lệ.";
    private static final DateTimeFormatter MONTH_KEY = DateTimeFormatter.ofPattern("uuuu-MM");
    private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("MM/uuuu");

    private final MemberGuard guard;
    private final WorkShiftRepository shifts;
    private final WorkPlaceRepository places;
    private final WorkShiftChecks checks;
    private final WorkEvaluator evaluator;
    private final WorkIncomeService income;
    private final Clock clock;

    public WorkInsightService(MemberGuard guard, WorkShiftRepository shifts, WorkPlaceRepository places,
                              WorkShiftChecks checks, WorkEvaluator evaluator, WorkIncomeService income, Clock clock) {
        this.guard = guard;
        this.shifts = shifts;
        this.places = places;
        this.checks = checks;
        this.evaluator = evaluator;
        this.income = income;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- Home summary (contract §6.6)

    /**
     * The member Home's card: today's window (or vacation date) with its status, the shifts waiting for confirmation and
     * the next shift. Hours only, never money. Without places only {@code hasPlaces:false}, nothing else computed.
     */
    @Transactional(readOnly = true)
    public Object summary(AppUserPrincipal me) {
        long userId = guard.member(me);
        if (!places.hasAny(userId)) {
            return new NoSummary(false);
        }
        Instant now = clock.instant();
        LocalDate today = WorkTime.today(clock);
        LocalDate monday = WorkTime.monday(today);
        WorkContext ctx = evaluator.load(userId, monday, monday.plusDays(12), now).context();
        WorkRuleEngine engine = evaluator.engine();
        WindowSummary current = ctx.vacations().at(today).isPresent() ? engine.vacationDay(ctx, today)
                : engine.termWindow(ctx, today);
        ThisWeek week = thisWeek(engine, ctx, today);
        Severity status = evaluator.evaluate(ctx, List.of(new DateRange(today, today))).status();
        NextShift next = shifts.nextAfter(userId, now).map(row -> new NextShift(WorkTime.format(row.start()),
                WorkTime.format(row.end()), row.placeName(), row.colorIndex())).orElse(null);
        return new Summary(true, today, status, current, week.week(), week.worst(), shifts.countPending(userId, now),
                next, WorkWarnings.DISCLAIMER);
    }

    // ---------------------------------------------------------------- overview

    @Transactional(readOnly = true)
    public Overview overview(AppUserPrincipal me, String dateText) {
        long userId = guard.member(me);
        Instant now = clock.instant();
        LocalDate today = WorkTime.today(clock);
        LocalDate date = date(dateText, today);
        LocalDate weekStart = WorkTime.monday(date);
        LocalDate weekEnd = weekStart.plusDays(6);
        LocalDate monthStart = date.withDayOfMonth(1);
        LocalDate monthEnd = date.with(TemporalAdjusters.lastDayOfMonth());

        List<DateRange> warningRanges = List.of(new DateRange(weekStart, weekStart.plusDays(12)),
                new DateRange(today, today.plusDays(41)));
        LocalDate loadFrom = min(min(min(weekStart, today), monthStart), WorkTime.monday(today));
        LocalDate loadTo = max(max(weekStart.plusDays(12), today.plusDays(41)), monthEnd);
        State state = evaluator.load(userId, loadFrom, loadTo, now);
        WorkContext ctx = state.context();
        WorkRuleEngine engine = evaluator.engine();
        Evaluation evaluation = evaluator.evaluate(ctx, warningRanges);

        Optional<VacationCalendar.Period> vacationToday = ctx.vacations().at(today);
        WindowSummary current = vacationToday.isPresent() ? engine.vacationDay(ctx, today)
                : engine.termWindow(ctx, today);
        VacationRef currentVacation = vacationToday
                .map(p -> new VacationRef(p.id(), p.name(), p.start(), p.end())).orElse(null);
        ThisWeek thisWeek = thisWeek(engine, ctx, today);

        DayTotals week = DayTotals.of(weekStart, weekEnd, state.shifts(), Allocation.SPLIT, ctx.vacations());
        SortedMap<LocalDate, Integer> capacities = engine.capacities(ctx, weekStart, weekEnd);
        // a shift is listed on its start date, while its minutes count on every date they fall on (BUG-W001: a night
        // shift from Sunday before the week counted in the calendar but not in "Theo nơi làm")
        List<ShiftRow> weekRows = shifts.startingIn(userId, WorkTime.startOf(weekStart),
                WorkTime.startOf(weekEnd.plusDays(1)), true, true);
        List<ShiftRow> weekMinutes = shifts.overlapping(userId, WorkTime.startOf(weekStart),
                WorkTime.startOf(weekEnd.plusDays(1)), false);
        Map<LocalDate, List<Shift>> byDate = new LinkedHashMap<>();
        for (ShiftRow row : weekRows) {
            byDate.computeIfAbsent(row.start().toLocalDate(), d -> new ArrayList<>()).add(WorkViews.shift(row, now));
        }
        List<Day> days = new ArrayList<>();
        int weekActual = 0;
        int weekPlanned = 0;
        for (LocalDate day = weekStart; !day.isAfter(weekEnd); day = day.plusDays(1)) {
            Optional<VacationCalendar.Period> vacation = ctx.vacations().at(day);
            Integer capacity = capacities.get(day);
            if (capacity == null) {
                capacity = engine.capacity(ctx, day);
            }
            days.add(new Day(day, vacation.isPresent(), vacation.map(VacationCalendar.Period::name).orElse(null),
                    week.actual(day), week.planned(day), week.forecast(day), week.pending(day),
                    capacity == Integer.MAX_VALUE ? null : capacity, byDate.getOrDefault(day, List.of())));
            weekActual += week.actual(day);
            weekPlanned += week.planned(day);
        }

        DayTotals month = DayTotals.of(monthStart, monthEnd, state.shifts(), Allocation.SPLIT, ctx.vacations());
        int monthActual = 0;
        int monthPlanned = 0;
        for (LocalDate day = monthStart; !day.isAfter(monthEnd); day = day.plusDays(1)) {
            monthActual += month.actual(day);
            monthPlanned += month.planned(day);
        }

        List<Shift> pending = WorkViews.shifts(shifts.pending(userId, now, PENDING_LISTED), now);
        int pendingCount = shifts.countPending(userId, now);
        return new Overview(today, date, weekStart, weekEnd, places.hasAny(userId), evaluation.status(), current,
                currentVacation, thisWeek.week(), thisWeek.worst(), days, new Totals(weekActual, weekPlanned, weekActual + weekPlanned),
                new MonthTotals(monthStart.format(MONTH_KEY), monthActual, monthPlanned, monthActual + monthPlanned),
                byPlace(weekMinutes, weekStart, weekEnd), pending, pendingCount, evaluation.warnings(),
                WorkViews.rules(ctx.rules(), today), ctx.warnMinutes(), WorkWarnings.DISCLAIMER,
                income.overviewIncome(userId, today, now));
    }

    /** This calendar week's TERM_WEEK numbers and, only when it is worse, the worst window or date reaching into it. */
    record ThisWeek(WindowSummary week, WindowSummary worst) {
    }

    /**
     * The status card follows the week calendar of the page, Monday–Sunday (user request 16/12/2026), while the 28-hour
     * check stays on every 7 consecutive dates (D-01): {@code week} = the TERM_WEEK window Monday–Sunday of today (null
     * when it holds no term date or no version applies); {@code worst} = the worst of what meets that week (the
     * TERM_WEEK windows ending Monday … the Saturday after, the VACATION_DAY dates Monday … Sunday), kept only when its
     * level is higher than the week's, so the card can name a window across two weeks that the week's own total does
     * not show. Worst = higher level, then more minutes past the limit, then earlier. The context must hold the shifts of
     * Monday − 7 … Sunday + 13 (a load of Monday … Monday + 12 does).
     */
    static ThisWeek thisWeek(WorkRuleEngine engine, WorkContext ctx, LocalDate today) {
        LocalDate monday = WorkTime.monday(today);
        LocalDate sunday = monday.plusDays(6);
        WindowSummary week = engine.termWindow(ctx, sunday);
        WindowSummary worst = engine.worst(ctx, monday, sunday);
        for (LocalDate end = sunday.plusDays(1); !end.isAfter(sunday.plusDays(6)); end = end.plusDays(1)) {
            worst = worseOf(worst, engine.termWindow(ctx, end));
        }
        boolean worse = worst != null && (week == null || worst.severity().compareTo(week.severity()) > 0);
        return new ThisWeek(week, worse ? worst : null);
    }

    private static WindowSummary worseOf(WindowSummary kept, WindowSummary candidate) {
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
        int byExcess = Integer.compare(candidate.forecastMinutes() - candidate.limitMinutes(),
                kept.forecastMinutes() - kept.limitMinutes());
        if (byExcess != 0) {
            return byExcess > 0 ? candidate : kept;
        }
        return candidate.to().isBefore(kept.to()) ? candidate : kept;
    }

    private LocalDate date(String text, LocalDate today) {
        Problems problems = new Problems();
        LocalDate day = WorkRange.date(text, today, "date", problems);
        if (day != null && !WorkRange.inReadWindow(day, today)) {
            problems.limit("date", WorkRange.READ_WINDOW);
        }
        problems.throwIfAny();
        return day;
    }

    // ---------------------------------------------------------------- check

    /**
     * "Kiểm tra nhận thêm ca" (FR-07, BR-W21): the shift as typed, against the member's schedule; validated like a
     * create, or with {@code shiftId} like the update of that shift (a COMPLETED one keeps worked times, so its end
     * may not be later than now + 5 minutes), the overlap reported in {@code blocking}. Nothing is locked or written.
     */
    @Transactional(readOnly = true)
    public CheckResult check(AppUserPrincipal me, JsonNode body) {
        long userId = guard.member(me);
        Problems problems = new Problems();
        Long shiftId = WorkInput.longValue(body, "shiftId", problems, WorkException.SHIFT_NOT_FOUND);
        problems.throwIfAny();
        ShiftRow existing = shiftId == null ? null
                : shifts.find(userId, shiftId).orElseThrow(WorkException::shiftNotFound);
        if (existing != null && existing.cancelled()) {
            existing = null;
        }
        Draft draft = checks.read(body, problems, null, true);
        boolean completed = existing != null && existing.completed();
        checks.validate(userId, draft, existing, completed, problems);
        problems.throwIfAny();

        Instant now = clock.instant();
        List<Blocking> blocking = new ArrayList<>();
        checks.overlap(userId, draft, existing == null ? 0 : existing.id()).ifPresent(other -> blocking.add(
                new Blocking("OVERLAP", WorkShiftChecks.overlapMessage(other), other.id())));

        List<DateRange> ranges = new ArrayList<>();
        ranges.add(DateRange.affected(draft.firstDate(), draft.lastDate()));
        if (existing != null) {
            ranges.add(DateRange.affected(existing.start().toLocalDate(),
                    WorkTime.lastDate(existing.start(), existing.end())));
        }
        LocalDate first = ranges.stream().map(DateRange::from).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = ranges.stream().map(DateRange::to).max(Comparator.naturalOrder()).orElseThrow();
        State before = evaluator.load(userId, first, last, now);
        State without = existing == null ? before : before.withoutShift(existing.id());
        long spanId = existing == null ? WorkEvaluator.SIMULATED_ID : existing.id();
        State after = without.withShift(draft.span(spanId, checks.kind(draft, completed)));
        Evaluation old = evaluator.evaluate(before.context(), ranges);
        Evaluation next = evaluator.evaluate(after.context(), ranges);

        // The main result and the warnings speak of the windows and dates the proposed shift counts in, never of
        // another date's warning (BUG-W002); "before" is that same window or date without the shift, under the same
        // allocation (BUG-W003). The confirmation still compares the whole ranges, with the old version.
        WorkRuleEngine engine = evaluator.engine();
        WorkContext withShift = after.context();
        List<LocalDate> dates = draft.firstDate().datesUntil(draft.lastDate().plusDays(1)).toList();
        WindowComparison compared = engine.compare(without.context(), withShift, dates);
        List<WindowCheck> own = new ArrayList<>();
        List<WindowCheck> others = new ArrayList<>();
        for (WindowCheck check : next.checks()) {
            (WorkRuleEngine.counts(withShift, check, dates, spanId) ? own : others).add(check);
        }

        int capacity = engine.capacity(without.context(), draft.firstDate());
        boolean limited = capacity != Integer.MAX_VALUE;
        return new CheckResult(draft.minutes(), ShiftMinutes.crossesMidnight(draft.start(), draft.end()), blocking,
                compared.before(), compared.after(), compared.addedMinutes(),
                compared.allocation() == null ? null : compared.allocation().name(),
                engine.warningsOf(withShift, own), engine.warningsOf(withShift, others),
                WorkRuleEngine.needsConfirmation(old, next), limited ? Math.max(0, capacity) : null,
                limited ? draft.firstDate() : null, WorkWarnings.DISCLAIMER);
    }

    // ---------------------------------------------------------------- statistics

    @Transactional(readOnly = true)
    public Statistics statistics(AppUserPrincipal me, String fromText, String toText, String byText) {
        long userId = guard.member(me);
        Instant now = clock.instant();
        LocalDate today = WorkTime.today(clock);
        String by = byText == null || byText.isBlank() ? "WEEK" : byText.strip().toUpperCase();
        if (!by.equals("WEEK") && !by.equals("MONTH")) {
            Problems problems = new Problems();
            problems.add("by", BAD_BY);
            problems.throwIfAny();
        }
        LocalDate thisMonday = WorkTime.monday(today);
        WorkRange range = WorkRange.parse(fromText, toText, thisMonday.minusWeeks(11), thisMonday.plusDays(6),
                STATISTICS_MAX_DAYS, today);
        LocalDate from;
        LocalDate to;
        if (by.equals("WEEK")) {
            from = WorkTime.monday(range.from());
            to = WorkTime.monday(range.to()).plusDays(6);
        } else {
            from = range.from().withDayOfMonth(1);
            to = range.to().with(TemporalAdjusters.lastDayOfMonth());
        }
        // the limit holds for the dates read, whole weeks or months (a range of 395 dates may widen past 400)
        if (ChronoUnit.DAYS.between(from, to) + 1 > STATISTICS_MAX_DAYS) {
            Problems problems = new Problems();
            problems.limit("to", WorkRange.tooLong(STATISTICS_MAX_DAYS));
            problems.throwIfAny();
        }
        State state = evaluator.load(userId, from, to, now);
        VacationCalendar calendar = state.context().vacations();
        DayTotals totals = DayTotals.of(from, to, state.shifts(), Allocation.SPLIT, calendar);

        List<Bucket> buckets = new ArrayList<>();
        LocalDate start = from;
        while (!start.isAfter(to)) {
            LocalDate end = by.equals("WEEK") ? start.plusDays(6) : start.with(TemporalAdjusters.lastDayOfMonth());
            int actual = 0;
            int planned = 0;
            int vacationDays = 0;
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
                actual += totals.actual(day);
                planned += totals.planned(day);
                if (totals.vacation(day)) {
                    vacationDays++;
                }
            }
            String label = by.equals("WEEK") ? WorkFormat.range(start, end) : start.format(MONTH_LABEL);
            buckets.add(new Bucket(start, end, label, actual, planned, actual + planned, vacationDays));
            start = end.plusDays(1);
        }
        int actual = buckets.stream().mapToInt(Bucket::actualMinutes).sum();
        int planned = buckets.stream().mapToInt(Bucket::plannedMinutes).sum();
        List<ShiftRow> rows = shifts.overlapping(userId, WorkTime.startOf(from), WorkTime.startOf(to.plusDays(1)),
                false);
        Integer limit = state.rules().limitAt(RuleBook.TERM_WEEK, today).orElse(null);
        return new Statistics(from, to, by, buckets, byPlace(rows, from, to), new Totals(actual, planned,
                actual + planned), limit);
    }

    // ---------------------------------------------------------------- rules

    @Transactional(readOnly = true)
    public Rules rules(AppUserPrincipal me) {
        guard.member(me);
        RuleBook book = evaluator.ruleBook();
        return new Rules(WorkViews.rules(book, WorkTime.today(clock)), evaluator.warnMinutes(),
                WorkWarnings.DISCLAIMER);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Minutes of each place on the dates [from, to] (SPLIT), cancelled shifts left out: actual for COMPLETED, planned
     * otherwise; places with the most minutes first. {@code rows} = the shifts whose counted time overlaps the dates
     * ({@link WorkShiftRepository#overlapping}), so the part of a night shift that began the day before {@code from}
     * counts as it does in the calendar's per-date totals ({@code DayTotals}, same SPLIT allocation).
     */
    static List<PlaceMinutes> byPlace(Collection<ShiftRow> rows, LocalDate from, LocalDate to) {
        Map<Long, int[]> minutes = new LinkedHashMap<>();
        Map<Long, ShiftRow> first = new LinkedHashMap<>();
        for (ShiftRow row : rows) {
            if (row.cancelled()) {
                continue;
            }
            int inRange = 0;
            for (Map.Entry<LocalDate, Integer> part : ShiftMinutes.perDay(row.start(), row.end(),
                    row.countedBreak(), Allocation.SPLIT).entrySet()) {
                if (!part.getKey().isBefore(from) && !part.getKey().isAfter(to)) {
                    inRange += part.getValue();
                }
            }
            if (inRange == 0 && !(row.start().toLocalDate().compareTo(from) >= 0
                    && row.start().toLocalDate().compareTo(to) <= 0)) {
                continue;
            }
            int[] sums = minutes.computeIfAbsent(row.placeId(), id -> new int[2]);
            first.putIfAbsent(row.placeId(), row);
            sums[row.completed() ? 0 : 1] += inRange;
        }
        List<PlaceMinutes> out = new ArrayList<>();
        for (Map.Entry<Long, int[]> entry : minutes.entrySet()) {
            ShiftRow row = first.get(entry.getKey());
            out.add(new PlaceMinutes(entry.getKey(), row.placeName(), row.colorIndex(), entry.getValue()[0],
                    entry.getValue()[1]));
        }
        out.sort(Comparator.comparingInt((PlaceMinutes p) -> p.actualMinutes() + p.plannedMinutes()).reversed()
                .thenComparingLong(PlaceMinutes::workPlaceId));
        return out;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }
}
