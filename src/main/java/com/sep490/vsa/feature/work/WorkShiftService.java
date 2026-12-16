package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.CopyApplied;
import com.sep490.vsa.feature.work.WorkDtos.CopyItem;
import com.sep490.vsa.feature.work.WorkDtos.CopyPreview;
import com.sep490.vsa.feature.work.WorkDtos.Deleted;
import com.sep490.vsa.feature.work.WorkDtos.Shift;
import com.sep490.vsa.feature.work.WorkDtos.ShiftList;
import com.sep490.vsa.feature.work.WorkDtos.ShiftOnly;
import com.sep490.vsa.feature.work.WorkDtos.ShiftSaved;
import com.sep490.vsa.feature.work.WorkDtos.ShiftUpdated;
import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkShiftChecks.Draft;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Shifts (FR-02, FR-03, FR-09, FR-10; BR-W02, BR-W07, BR-W08, BR-W09, BR-W18). Every write: users row locked first
 * (MemberGuard, READ COMMITTED), then the checks of {@link WorkShiftChecks}, the overlap (409 WMSG-04), the member's
 * confirmation when a limit goes over (409 WMSG-05, {@link WorkEvaluator#requireConfirmation}), then the write. No
 * notification, log, point or xu (contract §0.7, BR-W17).
 */
@Service
public class WorkShiftService {

    static final int LIST_MAX_DAYS = 93;
    static final String NOT_MONDAY = "Hãy chọn thứ Hai đầu tuần.";
    static final String NOTHING_SELECTED = "Hãy chọn ít nhất một ca để chép.";

    /** Item statuses of "Chép tuần trước", in the order they are decided. */
    static final String EXISTS = "EXISTS";
    static final String OVERLAP = "OVERLAP";
    static final String PLACE_INACTIVE = "PLACE_INACTIVE";
    static final String LIMIT = "LIMIT";
    static final String OK = "OK";

    private final MemberGuard guard;
    private final WorkShiftRepository shifts;
    private final WorkPlaceRepository places;
    private final WorkShiftChecks checks;
    private final WorkEvaluator evaluator;
    private final Clock clock;

    public WorkShiftService(MemberGuard guard, WorkShiftRepository shifts, WorkPlaceRepository places,
                            WorkShiftChecks checks, WorkEvaluator evaluator, Clock clock) {
        this.guard = guard;
        this.shifts = shifts;
        this.places = places;
        this.checks = checks;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- read

    /** Shifts (every status) whose counted time meets [from 00:00, to + 1 00:00) Japan time, start order. */
    @Transactional(readOnly = true)
    public ShiftList list(AppUserPrincipal me, String fromText, String toText) {
        long userId = guard.member(me);
        LocalDate today = WorkTime.today(clock);
        LocalDate monday = WorkTime.monday(today);
        WorkRange range = WorkRange.parse(fromText, toText, monday, monday.plusDays(6), LIST_MAX_DAYS, today);
        Instant now = clock.instant();
        List<ShiftRow> rows = shifts.overlapping(userId, WorkTime.startOf(range.from()),
                WorkTime.startOf(range.to().plusDays(1)), true);
        return new ShiftList(WorkViews.shifts(rows, now));
    }

    // ---------------------------------------------------------------- write

    /** A new shift: PLANNED, or COMPLETED with actual = planned when {@code completed} is true and it has ended. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShiftSaved create(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        boolean completed = WorkInput.flag(body, "completed");
        Problems problems = new Problems();
        Draft draft = checks.read(body, problems, null, true);
        checks.validate(userId, draft, null, completed, problems);
        problems.throwIfAny();
        refuseOverlap(userId, draft, 0);
        Instant now = clock.instant();
        Evaluation after = confirmChange(userId, null, draft, checks.kind(draft, completed), body, now);
        long id = shifts.insert(userId, draft.placeId(), draft.startInstant(), draft.endInstant(),
                draft.breakMinutes(), draft.nightBreakMinutes(), draft.note(), completed, null, null, now);
        return new ShiftSaved(view(userId, id), WorkEvaluator.savedAs(after.warnings(), id));
    }

    /** PLANNED: the schedule (+ place, note); COMPLETED: the worked times (+ place, note); CANCELLED: WMSG-06. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShiftUpdated update(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        ShiftRow row = shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound);
        if (row.cancelled()) {
            throw WorkException.wrongState("sửa");
        }
        Problems problems = new Problems();
        Draft draft = checks.read(body, problems, null, true);
        if (!problems.any() && draft.sameAs(row)) {
            return new ShiftUpdated(WorkViews.shift(row, clock.instant()), false, List.of());
        }
        checks.validate(userId, draft, row, false, problems);
        if (row.completed() && draft.end() != null
                && draft.endInstant().isAfter(clock.instant().plus(WorkShiftChecks.CLOCK_SLACK))) {
            problems.add("end", WorkShiftChecks.NOT_FINISHED);
        }
        problems.throwIfAny();
        refuseOverlap(userId, draft, id);
        Instant now = clock.instant();
        Evaluation after = confirmChange(userId, row, draft, checks.kind(draft, row.completed()), body, now);
        if (row.completed()) {
            shifts.updateActual(userId, id, draft.placeId(), draft.startInstant(), draft.endInstant(),
                    draft.breakMinutes(), draft.nightBreakMinutes(), draft.note(), now);
        } else {
            shifts.updatePlanned(userId, id, draft.placeId(), draft.startInstant(), draft.endInstant(),
                    draft.breakMinutes(), draft.nightBreakMinutes(), draft.note(), now);
        }
        return new ShiftUpdated(view(userId, id), true, after.warnings());
    }

    /**
     * PLANNED → COMPLETED with the worked times; a missing field keeps the planned value ("Đúng như lịch"). The worked
     * end may not be later than now + 5 minutes.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShiftSaved confirm(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        ShiftRow row = shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound);
        if (!row.planned()) {
            throw WorkException.wrongState("xác nhận");
        }
        Problems problems = new Problems();
        Draft draft = checks.read(body, problems, row, false);
        checks.validate(userId, draft, row, true, problems);
        problems.throwIfAny();
        refuseOverlap(userId, draft, id);
        Instant now = clock.instant();
        Evaluation after = confirmChange(userId, row, draft, ShiftSpan.Kind.ACTUAL, body, now);
        shifts.confirm(userId, id, draft.startInstant(), draft.endInstant(), draft.breakMinutes(),
                draft.nightBreakMinutes(), draft.note(), now);
        return new ShiftSaved(view(userId, id), after.warnings());
    }

    /** PLANNED (also "Chờ xác nhận") → CANCELLED. Fewer hours: never asks for a confirmation. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShiftOnly cancel(AppUserPrincipal me, long id) {
        long userId = guard.lockMember(me);
        ShiftRow row = shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound);
        if (!row.planned()) {
            throw WorkException.wrongState("hủy");
        }
        shifts.cancel(userId, id, clock.instant());
        return new ShiftOnly(view(userId, id));
    }

    /** Any status, deleted for good. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(AppUserPrincipal me, long id) {
        long userId = guard.lockMember(me);
        shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound);
        shifts.delete(userId, id);
        return new Deleted(true);
    }

    // ---------------------------------------------------------------- "Chép tuần trước"

    /** PREVIEW: what copying the week before {@code weekStart} would do; nothing is written, nothing locked. */
    @Transactional(readOnly = true)
    public CopyPreview copyPreview(AppUserPrincipal me, JsonNode body) {
        long userId = guard.member(me);
        LocalDate weekStart = weekStart(body);
        Instant now = clock.instant();
        CopyPlan plan = plan(userId, weekStart, now);
        List<DateRange> ranges = copyRanges(weekStart);
        State before = load(userId, ranges, now);
        State after = withCopies(before, plan.items(), c -> OK.equals(c.status()), now);
        WorkBatch.Outlook outlook = WorkBatch.outlook(evaluator, before, after, ranges);
        return new CopyPreview(weekStart.minusDays(7), weekStart,
                plan.items().stream().map(WorkShiftService::item).toList(), outlook.warnings(),
                outlook.needsConfirmation(), plan.token());
    }

    /**
     * APPLY: the selected copies, all or none, as PLANNED shifts with {@code copied_from_id}. 409 WMSG-08 when the
     * schedule changed since the preview ({@code previewToken}) or a selected copy is no longer OK.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CopyApplied copyApply(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        LocalDate weekStart = weekStart(body);
        Set<Long> selected = selection(body);
        Instant now = clock.instant();
        CopyPlan plan = plan(userId, weekStart, now);
        if (!plan.token().equals(WorkInput.token(body, "previewToken"))) {
            throw WorkException.scheduleChanged();
        }
        Map<Long, Candidate> bySource = plan.items().stream()
                .collect(Collectors.toMap(c -> c.source().id(), Function.identity()));
        List<Candidate> chosen = new ArrayList<>();
        for (long sourceId : selected) {
            Candidate candidate = bySource.get(sourceId);
            if (candidate == null || !OK.equals(candidate.status())) {
                throw WorkException.scheduleChanged();
            }
            chosen.add(candidate);
        }
        chosen.sort(Comparator.comparing(Candidate::start));
        List<DateRange> ranges = copyRanges(weekStart);
        State before = load(userId, ranges, now);
        evaluator.requireConfirmation(before, withCopies(before, plan.items(), chosen::contains, now), ranges,
                WorkInput.token(body, "confirmToken"));
        List<Shift> created = new ArrayList<>();
        for (Candidate c : chosen) {
            long id = shifts.insert(userId, c.source().placeId(), WorkTime.instant(c.start()),
                    WorkTime.instant(c.end()), c.breakMinutes(), c.nightBreakMinutes(), null, false, c.source().id(),
                    null, now);
            created.add(view(userId, id));
        }
        // Evaluated again with the saved rows: the copies were simulated as −k, the warnings name their saved ids
        Evaluation saved = evaluator.evaluate(load(userId, ranges, now).context(), ranges);
        return new CopyApplied(created.size(), created, saved.warnings());
    }

    /**
     * BR-W07 for "Chép tuần trước": a copy starts in [weekStart, weekStart + 6] and, across midnight, may end on
     * weekStart + 7, so the windows ending in [weekStart, weekStart + 13] change (the affected-range rule of a single
     * shift, {@link DateRange#affected}, over every date a copy can touch).
     */
    static List<DateRange> copyRanges(LocalDate weekStart) {
        return List.of(DateRange.affected(weekStart, weekStart.plusDays(7)));
    }

    private State load(long userId, List<DateRange> ranges, Instant now) {
        return WorkBatch.load(evaluator, userId, ranges, now);
    }

    /** One shift of the week before, moved 7 days (break and night break with it), and what copying it would do. */
    record Candidate(ShiftRow source, LocalDateTime start, LocalDateTime end, int breakMinutes,
                     Integer nightBreakMinutes, String status, Long conflictShiftId) {
    }

    record CopyPlan(List<Candidate> items, String token) {
    }

    /**
     * The copies of the non-cancelled shifts whose counted start lies in the week before {@code weekStart}, each with
     * its status (EXISTS, OVERLAP, PLACE_INACTIVE, LIMIT, OK in that order), and the token of the state they were
     * read from: the source shifts and the member's shifts around the target week.
     */
    private CopyPlan plan(long userId, LocalDate weekStart, Instant now) {
        List<ShiftRow> sources = shifts.startingIn(userId, WorkTime.startOf(weekStart.minusDays(7)),
                WorkTime.startOf(weekStart), true, false);
        List<ShiftRow> targets = shifts.overlapping(userId, WorkTime.startOf(weekStart),
                WorkTime.startOf(weekStart.plusDays(8)), false);
        Map<Long, PlaceRow> placeById = new HashMap<>();
        for (PlaceRow place : places.list(userId, null)) {
            placeById.put(place.id(), place);
        }
        LocalDate today = WorkTime.today(clock);
        Map<LocalDate, Integer> perDay = new HashMap<>();
        for (ShiftRow target : targets) {
            perDay.merge(target.start().toLocalDate(), 1, Integer::sum);
        }
        List<Candidate> items = new ArrayList<>();
        for (ShiftRow source : sources) {
            LocalDateTime start = source.start().plusDays(7);
            LocalDateTime end = source.end().plusDays(7);
            String status = OK;
            Long conflict = null;
            if (targets.stream().anyMatch(t -> t.placeId() == source.placeId() && t.start().equals(start)
                    && t.end().equals(end))) {
                status = EXISTS;
            } else {
                ShiftRow other = targets.stream()
                        .filter(t -> t.start().isBefore(end) && t.end().isAfter(start)).findFirst().orElse(null);
                PlaceRow place = placeById.get(source.placeId());
                LocalDate day = start.toLocalDate();
                if (other != null) {
                    status = OVERLAP;
                    conflict = other.id();
                } else if (place == null || place.archived()
                        || place.endedOn() != null && day.isAfter(place.endedOn())) {
                    status = PLACE_INACTIVE;
                } else if (day.isBefore(today.minusYears(3)) || day.isAfter(today.plusYears(1))
                        || perDay.getOrDefault(day, 0) + 1 > WorkShiftChecks.SHIFTS_PER_DAY) {
                    status = LIMIT;
                } else {
                    perDay.merge(day, 1, Integer::sum);
                }
            }
            items.add(new Candidate(source, start, end, source.countedBreak(), source.countedNightBreak(), status,
                    conflict));
        }
        return new CopyPlan(items, token(sources, targets));
    }

    private static String token(List<ShiftRow> sources, List<ShiftRow> targets) {
        List<String> lines = new ArrayList<>();
        for (ShiftRow s : sources) {
            lines.add("S|" + s.id() + "|" + WorkTime.format(s.start()) + "|" + WorkTime.format(s.end()) + "|"
                    + s.countedBreak() + "|" + s.countedNightBreak() + "|" + s.placeId() + "|" + s.status());
        }
        for (ShiftRow t : targets) {
            lines.add("T|" + t.id() + "|" + WorkTime.format(t.start()) + "|" + WorkTime.format(t.end()) + "|"
                    + t.status());
        }
        lines.sort(Comparator.naturalOrder());
        return WorkWarnings.sha256(String.join("\n", lines));
    }

    /**
     * {@code before} with the copies of {@code items} that {@code included} keeps, simulated by {@link WorkBatch#with}:
     * the k-th item of the plan (1-based, the order of the preview's {@code items}, which the preview token keeps for
     * APPLY) is −k.
     */
    private State withCopies(State before, List<Candidate> items, Predicate<Candidate> included, Instant now) {
        List<WorkBatch.Item> batch = items.stream()
                .map(c -> new WorkBatch.Item(c.source().placeId(), c.start(), c.end(), c.breakMinutes())).toList();
        return WorkBatch.with(before, batch, i -> included.test(items.get(i)), now);
    }

    /** Simulated id of the copy at {@code index} (0-based) of the plan's items: −1, −2, … */
    static long copyId(int index) {
        return WorkBatch.simulatedId(index);
    }

    private static CopyItem item(Candidate c) {
        ShiftRow s = c.source();
        return new CopyItem(s.id(), s.placeId(), s.placeName(), s.colorIndex(), WorkTime.format(c.start()),
                WorkTime.format(c.end()), c.breakMinutes(), ShiftMinutes.worked(c.start(), c.end(), c.breakMinutes()),
                c.status(), c.conflictShiftId(), c.nightBreakMinutes());
    }

    /**
     * The Monday of the target week; 400 on {@code weekStart} when it is not a Monday or the week has no date in
     * {@link WorkRange#inWindow}, the window of the dates written (copies on dates outside it are LIMIT).
     */
    private LocalDate weekStart(JsonNode body) {
        Problems problems = new Problems();
        String text = WorkInput.trimmed(WorkInput.text(body, "weekStart", problems, NOT_MONDAY));
        LocalDate day = WorkTime.parseDate(text);
        if (day == null || day.getDayOfWeek() != DayOfWeek.MONDAY) {
            problems.add("weekStart", NOT_MONDAY);
        } else {
            LocalDate today = WorkTime.today(clock);
            if (!WorkRange.inWindow(day, today) && !WorkRange.inWindow(day.plusDays(6), today)) {
                problems.limit("weekStart", WorkRange.DATE_WINDOW);
            }
        }
        problems.throwIfAny();
        return day;
    }

    private static Set<Long> selection(JsonNode body) {
        JsonNode ids = body.get("sourceShiftIds");
        Set<Long> selected = new LinkedHashSet<>();
        boolean valid = ids != null && ids.isArray();
        if (valid) {
            for (JsonNode id : ids) {
                if (id.isIntegralNumber() && id.canConvertToLong()) {
                    selected.add(id.asLong());
                } else {
                    valid = false;
                }
            }
        }
        if (!valid || selected.isEmpty()) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("sourceShiftIds", NOTHING_SELECTED));
        }
        return selected;
    }

    // ---------------------------------------------------------------- helpers

    private void refuseOverlap(long userId, Draft draft, long excludeId) {
        checks.overlap(userId, draft, excludeId).ifPresent(other -> {
            throw WorkException.overlap(WorkShiftChecks.overlapMessage(other), other.id());
        });
    }

    /**
     * BR-W07 for one shift: the windows ending from the first date the old or new version touches to the last + 6,
     * before (as stored) and after the change.
     */
    private Evaluation confirmChange(long userId, ShiftRow old, Draft draft, ShiftSpan.Kind kind, JsonNode body,
                                     Instant now) {
        List<DateRange> ranges = new ArrayList<>();
        ranges.add(DateRange.affected(draft.firstDate(), draft.lastDate()));
        if (old != null) {
            ranges.add(DateRange.affected(old.start().toLocalDate(), WorkTime.lastDate(old.start(), old.end())));
        }
        State before = load(userId, ranges, now);
        State after = (old == null ? before : before.withoutShift(old.id()))
                .withShift(draft.span(old == null ? WorkEvaluator.SIMULATED_ID : old.id(), kind));
        return evaluator.requireConfirmation(before, after, ranges, WorkInput.token(body, "confirmToken"));
    }

    private Shift view(long userId, long id) {
        return WorkViews.shift(shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound), clock.instant());
    }
}
