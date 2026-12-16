package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.income.NightMinutes;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

/**
 * The checks of one shift shared by create, update, confirm and "Kiểm tra nhận thêm ca" (contract §6, BR-W02, BR-W08,
 * BR-W18): fields first (every problem at once, 400), then the overlap with another shift (409 WMSG-04, or a
 * {@code blocking} item of the simulation). Callers that write hold the users row lock.
 */
@Component
class WorkShiftChecks {

    static final int NOTE_MAX = 200;
    static final int SHIFTS_PER_DAY = 6;
    /** A completed shift may end a little after "now" (clocks of phones differ). */
    static final Duration CLOCK_SLACK = Duration.ofMinutes(5);

    static final String PLACE_MISSING = "Hãy chọn nơi làm.";
    static final String PLACE_ARCHIVED = "Nơi làm này đã lưu trữ.";
    static final String BAD_TIME = "Giờ không hợp lệ.";
    static final String END_BEFORE_START = "Giờ ra phải sau giờ vào.";
    static final String TOO_LONG = "Một ca dài tối đa 24 giờ.";
    static final String BAD_BREAK = "Thời gian nghỉ không hợp lệ.";
    static final String BREAK_TOO_LONG = "Thời gian nghỉ phải ngắn hơn ca.";
    static final String NOTE_TOO_LONG = "Ghi chú tối đa 200 ký tự.";
    static final String BAD_NOTE = "Ghi chú không hợp lệ.";
    static final String DATE_WINDOW = "Ngày của ca phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.";
    static final String DAY_FULL = "Một ngày có tối đa 6 ca.";
    static final String NOT_FINISHED = "Ca chưa kết thúc thì chưa thể ghi là đã làm.";
    /** Phase 2 (contract §6.2): the night break is above the break or above the shift's minutes in 22:00–5:00. */
    static final String NIGHT_BREAK_TOO_LONG = "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút"
            + " của ca trong khung đêm.";
    static final String NIGHT_BREAK_FIELD = "nightBreakMinutes";

    private final WorkPlaceRepository places;
    private final WorkShiftRepository shifts;
    private final Clock clock;

    WorkShiftChecks(WorkPlaceRepository places, WorkShiftRepository shifts, Clock clock) {
        this.places = places;
        this.shifts = shifts;
        this.clock = clock;
    }

    /**
     * A shift as the member typed it; times Japan local. {@code nightBreakMinutes}: the break minutes inside 22:00–5:00
     * (Phase 2), null = not said.
     */
    record Draft(Long placeId, LocalDateTime start, LocalDateTime end, int breakMinutes, String note,
                 Integer nightBreakMinutes) {

        boolean timesValid() {
            if (start == null || end == null) {
                return false;
            }
            int duration = ShiftMinutes.duration(start, end);
            return duration > 0 && duration <= ShiftMinutes.MAX_SHIFT_MINUTES && breakMinutes >= 0
                    && breakMinutes < duration;
        }

        int minutes() {
            return ShiftMinutes.worked(start, end, breakMinutes);
        }

        Instant startInstant() {
            return WorkTime.instant(start);
        }

        Instant endInstant() {
            return WorkTime.instant(end);
        }

        LocalDate firstDate() {
            return start.toLocalDate();
        }

        LocalDate lastDate() {
            return WorkTime.lastDate(start, end);
        }

        ShiftSpan span(long id, ShiftSpan.Kind kind) {
            return new ShiftSpan(id, placeId, start, end, breakMinutes, kind);
        }

        /** Same counted values as the row (unchanged edit). */
        boolean sameAs(ShiftRow row) {
            return Objects.equals(placeId, row.placeId()) && start.equals(row.start()) && end.equals(row.end())
                    && breakMinutes == row.countedBreak() && Objects.equals(note, row.note())
                    && Objects.equals(nightBreakMinutes, row.countedNightBreak());
        }
    }

    /**
     * Reads {@code workPlaceId, start, end, breakMinutes, nightBreakMinutes, note} of a create, update or check.
     * {@code fallback} (confirm) gives the value of each missing field; without it every field is read as sent (break 0,
     * night break and note none).
     */
    Draft read(JsonNode body, Problems problems, ShiftRow fallback, boolean readPlace) {
        Long placeId = fallback == null ? null : fallback.placeId();
        if (readPlace) {
            placeId = WorkInput.longValue(body, "workPlaceId", problems, PLACE_MISSING);
            if (placeId == null) {
                problems.add("workPlaceId", PLACE_MISSING);
            }
        }
        LocalDateTime start = time(body, "start", problems, fallback == null ? null : fallback.start());
        LocalDateTime end = time(body, "end", problems, fallback == null ? null : fallback.end());
        Integer breakMinutes = WorkInput.integer(body, "breakMinutes", problems, BAD_BREAK);
        if (breakMinutes == null) {
            breakMinutes = fallback != null && !problems.has("breakMinutes") ? fallback.countedBreak() : 0;
        }
        String note;
        if (fallback != null && !body.has("note")) {
            note = fallback.note();
        } else {
            note = WorkInput.trimmed(WorkInput.text(body, "note", problems, BAD_NOTE));
        }
        Integer nightBreak;
        if (fallback != null && !body.has(NIGHT_BREAK_FIELD)) {
            nightBreak = fallback.countedNightBreak();
        } else {
            nightBreak = WorkInput.integer(body, NIGHT_BREAK_FIELD, problems, BAD_BREAK);
        }
        return new Draft(placeId, start, end, breakMinutes, note, nightBreak);
    }

    private static LocalDateTime time(JsonNode body, String field, Problems problems, LocalDateTime fallback) {
        if (fallback != null && !WorkInput.has(body, field)) {
            return fallback;
        }
        String text = WorkInput.text(body, field, problems, BAD_TIME);
        LocalDateTime time = WorkTime.parseMinute(text == null ? null : text.strip());
        if (time == null) {
            problems.add(field, BAD_TIME);
        }
        return time;
    }

    /**
     * Checks a draft for the member. {@code existing}: the shift being changed (left out of the daily count, may keep
     * its archived place), null for a new shift. {@code completed}: the shift is saved as worked, so it must have
     * ended. A place of another member is 404 WMSG-01 at once; every other problem is collected.
     */
    Optional<PlaceRow> validate(long userId, Draft draft, ShiftRow existing, boolean completed, Problems problems) {
        PlaceRow place = null;
        if (draft.placeId() != null) {
            place = places.find(userId, draft.placeId()).orElseThrow(WorkException::placeNotFound);
            boolean placeChanged = existing == null || existing.placeId() != place.id();
            if (place.archived() && placeChanged) {
                problems.add("workPlaceId", PLACE_ARCHIVED);
            }
        }
        if (draft.start() != null && draft.end() != null) {
            int duration = ShiftMinutes.duration(draft.start(), draft.end());
            if (duration <= 0) {
                problems.add("end", END_BEFORE_START);
            } else if (duration > ShiftMinutes.MAX_SHIFT_MINUTES) {
                problems.add("end", TOO_LONG);
            } else if (draft.breakMinutes() >= duration) {
                problems.add("breakMinutes", BREAK_TOO_LONG);
            }
        }
        if (draft.breakMinutes() < 0) {
            problems.add("breakMinutes", BAD_BREAK);
        }
        if (!nightBreakFits(draft.nightBreakMinutes(), draft.breakMinutes(), draft.start(), draft.end())) {
            problems.add(NIGHT_BREAK_FIELD, NIGHT_BREAK_TOO_LONG);
        }
        if (draft.note() != null && WorkInput.length(draft.note()) > NOTE_MAX) {
            problems.add("note", NOTE_TOO_LONG);
        }
        Instant now = clock.instant();
        if (completed && draft.end() != null && draft.endInstant().isAfter(now.plus(CLOCK_SLACK))) {
            problems.add("end", NOT_FINISHED);
        }
        if (draft.start() != null) {
            LocalDate today = WorkTime.today(clock);
            LocalDate day = draft.firstDate();
            if (day.isBefore(today.minusYears(3)) || day.isAfter(today.plusYears(1))) {
                problems.limit("start", DATE_WINDOW);
            } else {
                long exclude = existing == null ? 0 : existing.id();
                int others = shifts.countStarting(userId, WorkTime.startOf(day), WorkTime.startOf(day.plusDays(1)),
                        exclude);
                if (others + 1 > SHIFTS_PER_DAY) {
                    problems.limit("start", DAY_FULL);
                }
            }
        }
        return Optional.ofNullable(place);
    }

    /**
     * Contract §6.2: a night break (when said) is 0 ≤ n ≤ break and n ≤ the minutes of [start, end) inside 22:00–5:00
     * ({@link NightMinutes#span}); the span is checked only when both times are there.
     */
    static boolean nightBreakFits(Integer nightBreak, int breakMinutes, LocalDateTime start, LocalDateTime end) {
        if (nightBreak == null) {
            return true;
        }
        if (nightBreak < 0 || nightBreak > breakMinutes) {
            return false;
        }
        return start == null || end == null || !end.isAfter(start) || nightBreak <= NightMinutes.span(start, end);
    }

    /** The first other non-cancelled shift meeting the draft's time, if any (BR-W08: [start, end) half open). */
    Optional<ShiftRow> overlap(long userId, Draft draft, long excludeId) {
        return shifts.firstOverlap(userId, draft.startInstant(), draft.endInstant(), excludeId);
    }

    /** WMSG-04: "Ca này trùng giờ với ca ở {placeName} {dd/MM HH:mm–HH:mm}." */
    static String overlapMessage(ShiftRow other) {
        LocalDateTime start = other.start();
        LocalDateTime end = other.end();
        return "Ca này trùng giờ với ca ở " + other.placeName() + " " + WorkTime.dayMonth(start.toLocalDate()) + " "
                + WorkTime.clock(start) + "–" + WorkTime.clock(end) + ".";
    }

    /** ACTUAL when saved as worked, else PLANNED, or PENDING when it has already ended. */
    ShiftSpan.Kind kind(Draft draft, boolean completed) {
        if (completed) {
            return ShiftSpan.Kind.ACTUAL;
        }
        return draft.endInstant().isAfter(clock.instant()) ? ShiftSpan.Kind.PLANNED : ShiftSpan.Kind.PENDING;
    }
}
