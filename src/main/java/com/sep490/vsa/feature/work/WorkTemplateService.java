package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.ApplyItem;
import com.sep490.vsa.feature.work.WorkDtos.ApplyPreview;
import com.sep490.vsa.feature.work.WorkDtos.CopyApplied;
import com.sep490.vsa.feature.work.WorkDtos.Deleted;
import com.sep490.vsa.feature.work.WorkDtos.Shift;
import com.sep490.vsa.feature.work.WorkDtos.Template;
import com.sep490.vsa.feature.work.WorkDtos.TemplateLimits;
import com.sep490.vsa.feature.work.WorkDtos.TemplateList;
import com.sep490.vsa.feature.work.WorkDtos.TemplateSaved;
import com.sep490.vsa.feature.work.WorkDtos.TemplateUpdated;
import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.WorkTemplateRepository.TemplateFields;
import com.sep490.vsa.feature.work.WorkTemplateRepository.TemplateRow;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftTemplate;
import com.sep490.vsa.feature.work.calc.TemplateExpander;
import com.sep490.vsa.feature.work.calc.TemplateOccurrence;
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
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * "Ca mẫu định kỳ" (contract §6.4, D-23): templates of shifts repeating on some weekdays, and "Áp dụng ca mẫu", which
 * makes ordinary PLANNED shifts (with {@code template_id}) for a date range after a preview, with the statuses and the
 * limit confirmation of "Chép tuần trước" ({@link WorkBatch}, ids −k for the simulated items). Writes lock the users row
 * first (READ COMMITTED). No log, notification, point or xu.
 */
@Service
public class WorkTemplateService {

    static final int MAX = 20;
    static final int NAME_MAX = 60;
    static final int APPLY_MAX_DAYS = 62;
    static final int APPLY_PAST_DAYS = 31;

    static final String TOO_MANY = "Bạn có tối đa 20 ca mẫu.";
    static final String NAME_TOO_LONG = "Tên ca mẫu tối đa 60 ký tự.";
    static final String BAD_NAME = "Tên ca mẫu không hợp lệ.";
    static final String NO_WEEKDAY = "Hãy chọn ít nhất một thứ.";
    static final String APPLY_WINDOW = "Ngày phải trong khoảng 31 ngày trước đến 1 năm sau hôm nay.";
    static final String NOTHING_SELECTED = "Hãy chọn ít nhất một ca để tạo.";

    static final TemplateLimits LIMITS = new TemplateLimits(MAX, NAME_MAX, APPLY_MAX_DAYS);

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    /** A date only to read a template's first occurrence (night minutes do not depend on the date). */
    private static final LocalDate SAMPLE_DATE = LocalDate.of(2026, 1, 5);

    private final MemberGuard guard;
    private final WorkTemplateRepository templates;
    private final WorkPlaceRepository places;
    private final WorkShiftRepository shifts;
    private final WorkEvaluator evaluator;
    private final Clock clock;

    public WorkTemplateService(MemberGuard guard, WorkTemplateRepository templates, WorkPlaceRepository places,
                               WorkShiftRepository shifts, WorkEvaluator evaluator, Clock clock) {
        this.guard = guard;
        this.templates = templates;
        this.places = places;
        this.shifts = shifts;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- CRUD

    @Transactional(readOnly = true)
    public TemplateList list(AppUserPrincipal me) {
        long userId = guard.member(me);
        return new TemplateList(templates.list(userId).stream().map(WorkTemplateService::view).toList(), LIMITS);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TemplateSaved create(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        Problems problems = new Problems();
        TemplateFields fields = read(userId, body, problems, null);
        if (templates.count(userId) + 1 > MAX) {
            problems.limit("name", TOO_MANY);
        }
        problems.throwIfAny();
        long id = templates.insert(userId, fields, clock.instant());
        return new TemplateSaved(view(templates.find(userId, id).orElseThrow(WorkException::templateNotFound)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TemplateUpdated update(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        TemplateRow row = templates.find(userId, id).orElseThrow(WorkException::templateNotFound);
        Problems problems = new Problems();
        TemplateFields fields = read(userId, body, problems, row);
        problems.throwIfAny();
        boolean changed = fields.placeId() != row.placeId() || !Objects.equals(fields.name(), row.name())
                || fields.weekdays() != row.weekdays() || !fields.start().equals(row.start())
                || !fields.end().equals(row.end()) || fields.breakMinutes() != row.breakMinutes()
                || !Objects.equals(fields.nightBreakMinutes(), row.nightBreakMinutes())
                || fields.active() != row.active();
        if (changed) {
            templates.update(userId, id, fields, clock.instant());
            row = templates.find(userId, id).orElseThrow(WorkException::templateNotFound);
        }
        return new TemplateUpdated(view(row), changed);
    }

    /** The shifts made from it stay, with their {@code template_id}. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(AppUserPrincipal me, long id) {
        long userId = guard.lockMember(me);
        templates.find(userId, id).orElseThrow(WorkException::templateNotFound);
        templates.delete(userId, id, clock.instant());
        return new Deleted(true);
    }

    // ---------------------------------------------------------------- "Áp dụng ca mẫu"

    /** PREVIEW: the shifts the templates would make in [from, to] and what adding the OK ones would do; nothing written. */
    @Transactional(readOnly = true)
    public ApplyPreview preview(AppUserPrincipal me, JsonNode body) {
        long userId = guard.member(me);
        Request request = request(userId, body);
        Instant now = clock.instant();
        Plan plan = plan(userId, request, now);
        List<DateRange> ranges = ranges(request);
        State before = WorkBatch.load(evaluator, userId, ranges, now);
        State after = WorkBatch.with(before, plan.batch(), i -> OK.equals(plan.items().get(i).status()), now);
        WorkBatch.Outlook outlook = WorkBatch.outlook(evaluator, before, after, ranges);
        return new ApplyPreview(request.from(), request.to(),
                plan.items().stream().map(Candidate::item).toList(),
                WorkEvaluator.atLeastWarning(outlook.warnings()), outlook.needsConfirmation(), outlook.confirmToken(),
                plan.token());
    }

    /**
     * APPLY: the selected items, all or none, as PLANNED shifts with {@code template_id}. 409 WMSG-08 when the schedule
     * changed since the preview or a selected item is no longer OK; 409 WMSG-05 when a limit goes over and the
     * {@code confirmToken} is not the one of this change.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CopyApplied apply(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        Request request = request(userId, body);
        Set<String> selected = selection(body);
        Instant now = clock.instant();
        Plan plan = plan(userId, request, now);
        if (!plan.token().equals(WorkInput.token(body, "previewToken"))) {
            throw WorkException.scheduleChanged();
        }
        Map<String, Candidate> byKey = new HashMap<>();
        for (Candidate c : plan.items()) {
            byKey.put(c.occurrence().key(), c);
        }
        Set<Candidate> chosen = new LinkedHashSet<>();
        for (String key : selected) {
            Candidate candidate = byKey.get(key);
            if (candidate == null || !OK.equals(candidate.status())) {
                throw WorkException.scheduleChanged();
            }
            chosen.add(candidate);
        }
        List<DateRange> ranges = ranges(request);
        State before = WorkBatch.load(evaluator, userId, ranges, now);
        evaluator.requireConfirmation(before,
                WorkBatch.with(before, plan.batch(), i -> chosen.contains(plan.items().get(i)), now), ranges,
                WorkInput.token(body, "confirmToken"));
        List<Candidate> ordered = new ArrayList<>(chosen);
        ordered.sort(Comparator.comparing((Candidate c) -> c.occurrence().start())
                .thenComparingLong(c -> c.occurrence().templateId()));
        List<Shift> created = new ArrayList<>();
        for (Candidate c : ordered) {
            TemplateOccurrence o = c.occurrence();
            long id = shifts.insert(userId, o.placeId(), WorkTime.instant(o.start()), WorkTime.instant(o.end()),
                    o.breakMinutes(), o.nightBreakMinutes(), null, false, null, o.templateId(), now);
            created.add(WorkViews.shift(shifts.find(userId, id).orElseThrow(WorkException::shiftNotFound), now));
        }
        // Evaluated again with the saved rows: the items were simulated as −k, the warnings name their saved ids
        Evaluation saved = evaluator.evaluate(WorkBatch.load(evaluator, userId, ranges, now).context(), ranges);
        return new CopyApplied(created.size(), created, WorkEvaluator.atLeastWarning(saved.warnings()));
    }

    // ---------------------------------------------------------------- plan

    static final String EXISTS = WorkShiftService.EXISTS;
    static final String OVERLAP = WorkShiftService.OVERLAP;
    static final String PLACE_INACTIVE = WorkShiftService.PLACE_INACTIVE;
    static final String LIMIT = WorkShiftService.LIMIT;
    static final String OK = WorkShiftService.OK;

    /** The dates and templates asked for. */
    record Request(LocalDate from, LocalDate to, List<TemplateRow> templates) {
    }

    /** One occurrence and what making it would do. */
    record Candidate(TemplateOccurrence occurrence, TemplateRow template, String status, Long conflictShiftId,
                     String conflictKey) {

        ApplyItem item() {
            TemplateOccurrence o = occurrence;
            return new ApplyItem(o.key(), o.templateId(), template.name(), o.placeId(), template.placeName(),
                    template.colorIndex(), o.date(), WorkTime.format(o.start()), WorkTime.format(o.end()),
                    o.breakMinutes(), o.nightBreakMinutes(), ShiftMinutes.worked(o.start(), o.end(), o.breakMinutes()),
                    status, conflictShiftId, conflictKey);
        }
    }

    record Plan(List<Candidate> items, List<WorkBatch.Item> batch, String token) {
    }

    /**
     * The occurrences of the templates in [from, to] (TemplateExpander), each with its status, decided in this order:
     * PLACE_INACTIVE (archived, or the date is before the place's start or after its end), EXISTS (a non-cancelled shift
     * of the same place with the same start and end), OVERLAP (with a non-cancelled shift, or with an earlier OK item),
     * LIMIT (more than 6 shifts that date counting the earlier OK items, or a date outside the write window), else OK.
     */
    private Plan plan(long userId, Request request, Instant now) {
        Map<Long, TemplateRow> byId = new HashMap<>();
        List<ShiftTemplate> shapes = new ArrayList<>();
        for (TemplateRow row : request.templates()) {
            byId.put(row.id(), row);
            shapes.add(row.template());
        }
        Map<Long, PlaceRow> placeById = new HashMap<>();
        for (PlaceRow place : places.list(userId, null)) {
            placeById.put(place.id(), place);
        }
        List<ShiftRow> existing = shifts.overlapping(userId, WorkTime.startOf(request.from().minusDays(1)),
                WorkTime.startOf(request.to().plusDays(2)), false);
        Map<LocalDate, Integer> perDay = new HashMap<>();
        for (ShiftRow row : existing) {
            perDay.merge(row.start().toLocalDate(), 1, Integer::sum);
        }
        LocalDate today = WorkTime.today(clock);
        List<Candidate> items = new ArrayList<>();
        List<Candidate> accepted = new ArrayList<>();
        for (TemplateOccurrence o : TemplateExpander.expand(shapes, request.from(), request.to())) {
            TemplateRow template = byId.get(o.templateId());
            PlaceRow place = placeById.get(o.placeId());
            LocalDate day = o.date();
            String status = OK;
            Long conflictShift = null;
            String conflictKey = null;
            if (place == null || place.archived() || place.startedOn() != null && day.isBefore(place.startedOn())
                    || place.endedOn() != null && day.isAfter(place.endedOn())) {
                status = PLACE_INACTIVE;
            } else if (existing.stream().anyMatch(s -> s.placeId() == o.placeId() && s.start().equals(o.start())
                    && s.end().equals(o.end()))) {
                status = EXISTS;
            } else {
                ShiftRow other = existing.stream().filter(s -> s.start().isBefore(o.end()) && s.end().isAfter(o.start()))
                        .findFirst().orElse(null);
                Candidate earlier = accepted.stream().filter(c -> c.occurrence().start().isBefore(o.end())
                        && c.occurrence().end().isAfter(o.start())).findFirst().orElse(null);
                if (other != null) {
                    status = OVERLAP;
                    conflictShift = other.id();
                } else if (earlier != null) {
                    status = OVERLAP;
                    conflictKey = earlier.occurrence().key();
                } else if (!WorkRange.inWindow(day, today)
                        || perDay.getOrDefault(day, 0) + 1 > WorkShiftChecks.SHIFTS_PER_DAY) {
                    status = LIMIT;
                }
            }
            Candidate candidate = new Candidate(o, template, status, conflictShift, conflictKey);
            items.add(candidate);
            if (OK.equals(status)) {
                accepted.add(candidate);
                perDay.merge(day, 1, Integer::sum);
            }
        }
        List<WorkBatch.Item> batch = items.stream().map(c -> new WorkBatch.Item(c.occurrence().placeId(),
                c.occurrence().start(), c.occurrence().end(), c.occurrence().breakMinutes())).toList();
        return new Plan(items, batch, token(items, existing, request));
    }

    /**
     * sha256 over the items (key, times, break, night break, status) and the member's non-cancelled shifts meeting
     * [from − 1, to + 1] (id, times), like the token of "Chép tuần trước".
     */
    private static String token(List<Candidate> items, List<ShiftRow> existing, Request request) {
        List<String> lines = new ArrayList<>();
        for (Candidate c : items) {
            TemplateOccurrence o = c.occurrence();
            lines.add("I|" + o.key() + "|" + WorkTime.format(o.start()) + "|" + WorkTime.format(o.end()) + "|"
                    + o.breakMinutes() + "|" + o.nightBreakMinutes() + "|" + c.status());
        }
        LocalDateTime first = request.from().minusDays(1).atStartOfDay();
        LocalDateTime last = request.to().plusDays(2).atStartOfDay();
        for (ShiftRow s : existing) {
            if (s.start().isBefore(last) && s.end().isAfter(first)) {
                lines.add("T|" + s.id() + "|" + WorkTime.format(s.start()) + "|" + WorkTime.format(s.end()));
            }
        }
        lines.sort(Comparator.naturalOrder());
        return WorkWarnings.sha256(String.join("\n", lines));
    }

    /**
     * BR-W07 for "Áp dụng ca mẫu": an item starts in [from, to] and, across midnight, may end on to + 1, so the windows
     * ending in [from, to + 7] change (the rule of "Chép tuần trước", {@link DateRange#affected}).
     */
    private static List<DateRange> ranges(Request request) {
        return List.of(DateRange.affected(request.from(), request.to().plusDays(1)));
    }

    // ---------------------------------------------------------------- input

    /**
     * {@code from}, {@code to} (≤ 62 dates, within [today − 31, today + 1 year]) and {@code templateIds} (null or
     * empty = every active template; an id that is not the member's → 404 WMSG-14).
     */
    private Request request(long userId, JsonNode body) {
        Problems problems = new Problems();
        LocalDate today = WorkTime.today(clock);
        LocalDate from = applyDate(body, "from", problems, today);
        LocalDate to = applyDate(body, "to", problems, today);
        if (from != null && to != null && !problems.any()) {
            if (to.isBefore(from)) {
                problems.add("to", WorkRange.TO_BEFORE_FROM);
            } else if (ChronoUnit.DAYS.between(from, to) + 1 > APPLY_MAX_DAYS) {
                problems.limit("to", WorkRange.tooLong(APPLY_MAX_DAYS));
            }
        }
        List<Long> ids = new ArrayList<>();
        JsonNode node = body.get("templateIds");
        if (node != null && !node.isNull()) {
            if (!node.isArray()) {
                problems.add("templateIds", WorkInput.INVALID);
            } else {
                for (JsonNode id : node) {
                    if (id.isIntegralNumber() && id.canConvertToLong()) {
                        ids.add(id.asLong());
                    } else {
                        problems.add("templateIds", WorkInput.INVALID);
                    }
                }
            }
        }
        problems.throwIfAny();
        List<TemplateRow> chosen;
        if (ids.isEmpty()) {
            chosen = templates.list(userId).stream().filter(TemplateRow::active).toList();
        } else {
            Map<Long, TemplateRow> mine = new HashMap<>();
            for (TemplateRow row : templates.list(userId)) {
                mine.put(row.id(), row);
            }
            chosen = new ArrayList<>();
            for (long id : new LinkedHashSet<>(ids)) {
                TemplateRow row = mine.get(id);
                if (row == null) {
                    throw WorkException.templateNotFound();
                }
                chosen.add(row);
            }
        }
        return new Request(from, to, chosen);
    }

    private static LocalDate applyDate(JsonNode body, String field, Problems problems, LocalDate today) {
        String text = WorkInput.trimmed(WorkInput.text(body, field, problems, WorkRange.BAD_DATE));
        LocalDate day = WorkTime.parseDate(text);
        if (day == null) {
            problems.add(field, WorkRange.BAD_DATE);
        } else if (day.isBefore(today.minusDays(APPLY_PAST_DAYS)) || day.isAfter(today.plusYears(1))) {
            problems.limit(field, APPLY_WINDOW);
        }
        return day;
    }

    private static Set<String> selection(JsonNode body) {
        JsonNode keys = body.get("selected");
        Set<String> selected = new LinkedHashSet<>();
        boolean valid = keys != null && keys.isArray();
        if (valid) {
            for (JsonNode key : keys) {
                if (key.isTextual() && !key.asText().isBlank()) {
                    selected.add(key.asText().strip());
                } else {
                    valid = false;
                }
            }
        }
        if (!valid || selected.isEmpty()) {
            throw ApiException.invalid(WorkInput.INVALID, Map.of("selected", NOTHING_SELECTED));
        }
        return selected;
    }

    /**
     * The template's fields, every problem at once. The place must be the member's (404 WMSG-01) and, for a new
     * template or a change of place, not archived.
     */
    private TemplateFields read(long userId, JsonNode body, Problems problems, TemplateRow existing) {
        Long placeId = WorkInput.longValue(body, "workPlaceId", problems, WorkShiftChecks.PLACE_MISSING);
        if (placeId == null) {
            problems.add("workPlaceId", WorkShiftChecks.PLACE_MISSING);
        } else {
            PlaceRow place = places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
            boolean placeChanged = existing == null || existing.placeId() != place.id();
            if (place.archived() && placeChanged) {
                problems.add("workPlaceId", WorkShiftChecks.PLACE_ARCHIVED);
            }
        }
        String name = WorkInput.trimmed(WorkInput.text(body, "name", problems, BAD_NAME));
        if (name != null && WorkInput.length(name) > NAME_MAX) {
            problems.add("name", NAME_TOO_LONG);
        }
        int mask = weekdays(body, problems);
        LocalTime start = time(body, "start", problems);
        LocalTime end = time(body, "end", problems);
        Integer breakMinutes = WorkInput.integer(body, "breakMinutes", problems, WorkShiftChecks.BAD_BREAK);
        int breakValue = breakMinutes == null ? 0 : breakMinutes;
        if (breakValue < 0) {
            problems.add("breakMinutes", WorkShiftChecks.BAD_BREAK);
        }
        Integer night = WorkInput.integer(body, WorkShiftChecks.NIGHT_BREAK_FIELD, problems,
                WorkShiftChecks.BAD_BREAK);
        if (start != null && end != null) {
            LocalDateTime first = SAMPLE_DATE.atTime(start);
            LocalDateTime last = first.plusMinutes(duration(start, end));
            if (breakValue >= duration(start, end)) {
                problems.add("breakMinutes", WorkShiftChecks.BREAK_TOO_LONG);
            }
            if (!WorkShiftChecks.nightBreakFits(night, breakValue, first, last)) {
                problems.add(WorkShiftChecks.NIGHT_BREAK_FIELD, WorkShiftChecks.NIGHT_BREAK_TOO_LONG);
            }
        } else if (!WorkShiftChecks.nightBreakFits(night, breakValue, null, null)) {
            problems.add(WorkShiftChecks.NIGHT_BREAK_FIELD, WorkShiftChecks.NIGHT_BREAK_TOO_LONG);
        }
        boolean active = !WorkInput.has(body, "active") || WorkInput.flag(body, "active");
        return new TemplateFields(placeId == null ? 0 : placeId, name, mask, start, end, breakValue, night, active);
    }

    /** {@code weekdays}: a non-empty array of 1–7 (ISO, Monday = 1), repeats counted once → the mask (bit 0 = Monday). */
    private static int weekdays(JsonNode body, Problems problems) {
        JsonNode node = body.get("weekdays");
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        boolean valid = node != null && node.isArray();
        if (valid) {
            for (JsonNode day : node) {
                if (day.isIntegralNumber() && day.asLong() >= 1 && day.asLong() <= 7) {
                    days.add(DayOfWeek.of(day.asInt()));
                } else {
                    valid = false;
                }
            }
        }
        if (!valid || days.isEmpty()) {
            problems.add("weekdays", NO_WEEKDAY);
            return 0;
        }
        return ShiftTemplate.mask(days);
    }

    /** "HH:mm" (00:00–23:59); else "Giờ không hợp lệ.". */
    private static LocalTime time(JsonNode body, String field, Problems problems) {
        String text = WorkInput.trimmed(WorkInput.text(body, field, problems, WorkShiftChecks.BAD_TIME));
        LocalTime time = null;
        if (text != null && text.matches("\\d{2}:\\d{2}")) {
            try {
                time = LocalTime.parse(text, CLOCK);
            } catch (DateTimeParseException e) {
                time = null;
            }
        }
        if (time == null) {
            problems.add(field, WorkShiftChecks.BAD_TIME);
        }
        return time;
    }

    /** Minutes from start to end, the next date when end ≤ start (as {@link ShiftTemplate#durationMinutes()}). */
    private static int duration(LocalTime start, LocalTime end) {
        return new ShiftTemplate(0, 0, 1, start, end, 0, null, true).durationMinutes();
    }

    // ---------------------------------------------------------------- view

    static Template view(TemplateRow row) {
        List<Integer> weekdays = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((row.weekdays() & (1 << (day.getValue() - 1))) != 0) {
                weekdays.add(day.getValue());
            }
        }
        int duration = duration(row.start(), row.end());
        LocalDateTime first = SAMPLE_DATE.atTime(row.start());
        return new Template(row.id(), row.placeId(), row.placeName(), row.colorIndex(), row.placeArchived(), row.name(),
                weekdays, row.start().format(CLOCK), row.end().format(CLOCK),
                ShiftMinutes.crossesMidnight(first, first.plusMinutes(duration)), row.breakMinutes(),
                row.nightBreakMinutes(), Math.max(0, duration - row.breakMinutes()), row.active());
    }
}
