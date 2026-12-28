package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.VacationDeleted;
import com.sep490.vsa.feature.work.WorkDtos.VacationLimits;
import com.sep490.vsa.feature.work.WorkDtos.VacationList;
import com.sep490.vsa.feature.work.WorkDtos.VacationSaved;
import com.sep490.vsa.feature.work.WorkDtos.VacationUpdated;
import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkVacationRepository.VacationRow;
import com.sep490.vsa.feature.work.calc.VacationCalendar;
import com.sep490.vsa.feature.work.calc.WorkFormat;
import com.sep490.vsa.feature.work.rules.Evaluation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Long vacations of the member's school (FR-08, BR-W05): the dates where the limit is 8 hours a date instead of 28
 * hours in 7 dates. Shorter than {@link #MAX_DAYS} days, never overlapping each other; adding, changing or removing one
 * changes which limit applies, so it goes through the same confirmation as a shift (BR-W07).
 */
@Service
public class WorkVacationService {

    static final int MAX_DAYS = 120;
    static final int NAME_MAX = 60;

    static final String NAME_MISSING = "Hãy nhập tên kỳ nghỉ.";
    static final String NAME_TOO_LONG = "Tên kỳ nghỉ tối đa 60 ký tự.";
    static final String BAD_DATE = "Ngày không hợp lệ.";
    static final String END_BEFORE_START = "Ngày kết thúc không được trước ngày bắt đầu.";
    static final String TOO_LONG = "Kỳ nghỉ dài tối đa 120 ngày.";
    static final String DATE_WINDOW = "Ngày của kỳ nghỉ phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.";

    private final MemberGuard guard;
    private final WorkVacationRepository vacations;
    private final WorkEvaluator evaluator;
    private final Clock clock;

    public WorkVacationService(MemberGuard guard, WorkVacationRepository vacations, WorkEvaluator evaluator,
                               Clock clock) {
        this.guard = guard;
        this.vacations = vacations;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public VacationList list(AppUserPrincipal me) {
        long userId = guard.member(me);
        return new VacationList(vacations.list(userId).stream().map(WorkViews::vacation).toList(),
                new VacationLimits(MAX_DAYS, NAME_MAX));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VacationSaved create(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        Fields f = fields(body);
        refuseOverlap(userId, f, 0);
        Instant now = clock.instant();
        List<DateRange> ranges = List.of(DateRange.affected(f.start(), f.end()));
        State before = load(userId, ranges, now);
        Evaluation after = evaluator.requireConfirmation(before,
                before.withVacation(new VacationCalendar.Period(0, f.name(), f.start(), f.end())), ranges,
                WorkInput.token(body, "confirmToken"));
        long id = vacations.insert(userId, f.name(), f.start(), f.end(), f.note(), now);
        return new VacationSaved(WorkViews.vacation(vacations.find(userId, id).orElseThrow()), after.warnings());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VacationUpdated update(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        VacationRow row = vacations.find(userId, id).orElseThrow(WorkException::vacationNotFound);
        Fields f = fields(body);
        if (row.name().equals(f.name()) && row.startDate().equals(f.start()) && row.endDate().equals(f.end())
                && Objects.equals(row.note(), f.note())) {
            return new VacationUpdated(WorkViews.vacation(row), false, List.of());
        }
        refuseOverlap(userId, f, id);
        Instant now = clock.instant();
        List<DateRange> ranges = List.of(DateRange.affected(row.startDate(), row.endDate()),
                DateRange.affected(f.start(), f.end()));
        State before = load(userId, ranges, now);
        Evaluation after = evaluator.requireConfirmation(before, before.withoutVacation(id)
                        .withVacation(new VacationCalendar.Period(id, f.name(), f.start(), f.end())), ranges,
                WorkInput.token(body, "confirmToken"));
        vacations.update(userId, id, f.name(), f.start(), f.end(), f.note(), now);
        return new VacationUpdated(WorkViews.vacation(vacations.find(userId, id).orElseThrow()), true,
                after.warnings());
    }

    /** Removing a vacation turns its dates back into term dates, which may put a 7-date window over its limit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VacationDeleted delete(AppUserPrincipal me, long id, String confirmToken) {
        long userId = guard.lockMember(me);
        VacationRow row = vacations.find(userId, id).orElseThrow(WorkException::vacationNotFound);
        Instant now = clock.instant();
        List<DateRange> ranges = List.of(DateRange.affected(row.startDate(), row.endDate()));
        State before = load(userId, ranges, now);
        Evaluation after = evaluator.requireConfirmation(before, before.withoutVacation(id), ranges,
                confirmToken == null ? "" : confirmToken.strip(), WorkException.ASK_TO_DELETE_VACATION);
        vacations.delete(userId, id);
        return new VacationDeleted(true, after.warnings());
    }

    // ---------------------------------------------------------------- helpers

    record Fields(String name, LocalDate start, LocalDate end, String note) {
    }

    private Fields fields(JsonNode body) {
        Problems problems = new Problems();
        String name = WorkInput.trimmed(WorkInput.text(body, "name", problems, NAME_MISSING));
        if (name == null) {
            problems.add("name", NAME_MISSING);
        } else if (WorkInput.length(name) > NAME_MAX) {
            problems.add("name", NAME_TOO_LONG);
        }
        LocalDate start = date(body, "startDate", problems);
        LocalDate end = date(body, "endDate", problems);
        if (start != null && end != null) {
            if (end.isBefore(start)) {
                problems.add("endDate", END_BEFORE_START);
            } else if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
                problems.add("endDate", TOO_LONG);
            }
            LocalDate today = WorkTime.today(clock);
            if (start.isBefore(today.minusYears(3)) || start.isAfter(today.plusYears(1))) {
                problems.limit("startDate", DATE_WINDOW);
            }
            if (end.isBefore(today.minusYears(3)) || end.isAfter(today.plusYears(1))) {
                problems.limit("endDate", DATE_WINDOW);
            }
        }
        String note = WorkInput.trimmed(WorkInput.text(body, "note", problems, WorkShiftChecks.BAD_NOTE));
        if (note != null && WorkInput.length(note) > WorkShiftChecks.NOTE_MAX) {
            problems.add("note", WorkShiftChecks.NOTE_TOO_LONG);
        }
        problems.throwIfAny();
        return new Fields(name, start, end, note);
    }

    private static LocalDate date(JsonNode body, String field, Problems problems) {
        String text = WorkInput.trimmed(WorkInput.text(body, field, problems, BAD_DATE));
        LocalDate day = WorkTime.parseDate(text);
        if (day == null) {
            problems.add(field, BAD_DATE);
        }
        return day;
    }

    /** WMSG-09: "Kỳ nghỉ này trùng với kỳ nghỉ “{name}” ({range})." */
    private void refuseOverlap(long userId, Fields f, long excludeId) {
        vacations.firstOverlap(userId, f.start(), f.end(), excludeId).ifPresent(other -> {
            throw WorkException.vacationOverlap("Kỳ nghỉ này trùng với kỳ nghỉ “" + other.name() + "” ("
                    + WorkFormat.range(other.startDate(), other.endDate()) + ").", other.id());
        });
    }

    private State load(long userId, List<DateRange> ranges, Instant now) {
        List<DateRange> all = new ArrayList<>(ranges);
        LocalDate first = all.stream().map(DateRange::from).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = all.stream().map(DateRange::to).max(Comparator.naturalOrder()).orElseThrow();
        return evaluator.load(userId, first, last, now);
    }
}
