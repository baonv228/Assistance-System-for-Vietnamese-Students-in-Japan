package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.Category;
import com.sep490.vsa.feature.work.WorkDtos.PlaceDeleted;
import com.sep490.vsa.feature.work.WorkDtos.PlaceLimits;
import com.sep490.vsa.feature.work.WorkDtos.PlaceList;
import com.sep490.vsa.feature.work.WorkDtos.PlaceOnly;
import com.sep490.vsa.feature.work.WorkDtos.PlaceSaved;
import com.sep490.vsa.feature.work.WorkDtos.PlaceUpdated;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceFields;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkDtos.Place;
import com.sep490.vsa.feature.work.WorkWageRepository.WageFields;
import com.sep490.vsa.feature.work.income.IncomeNotice;
import com.sep490.vsa.feature.work.payroll.PlacePayroll;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.WorkWarning;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import com.sep490.vsa.common.exception.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Work places (FR-01, BR-W14, BR-W18): at most {@link #ACTIVE_MAX} not archived and {@link #TOTAL_MAX} in all; a place
 * of the "Có thể là cơ sở bị cấm" group is saved only after the member confirmed the warning; archive keeps the
 * shifts, delete takes them with it after a second "yes". Every write locks the member's users row first (BR-W22).
 * Phase 2: a new place may carry its first wage ("từ đầu", D-29); place JSON carries its wages and the save answers
 * the notices about money ({@link WorkWageService}).
 */
@Service
public class WorkPlaceService {

    static final int ACTIVE_MAX = 10;
    static final int TOTAL_MAX = 30;
    static final int NAME_MAX = 100;
    static final int COLORS = 8;

    static final String ACTIVE_LIMIT = "Bạn chỉ có thể có tối đa 10 nơi làm đang hoạt động.";
    static final String TOTAL_LIMIT = "Bạn chỉ có thể lưu tối đa 30 nơi làm.";
    static final String NAME_MISSING = "Hãy nhập tên nơi làm.";
    static final String NAME_TOO_LONG = "Tên nơi làm tối đa 100 ký tự.";
    static final String BAD_PREFECTURE = "Tỉnh không hợp lệ.";
    static final String BAD_CATEGORY = "Loại hình không hợp lệ.";
    static final String BAD_COLOR = "Màu không hợp lệ.";
    static final String BAD_DATE = "Ngày không hợp lệ.";
    static final String ENDED_BEFORE_START = "Ngày nghỉ làm không được trước ngày bắt đầu.";
    /** Field key of the place limits (no form field holds them). */
    static final String LIMIT_FIELD = "places";

    private final MemberGuard guard;
    private final WorkPlaceRepository places;
    private final WorkShiftRepository shifts;
    private final WorkEvaluator evaluator;
    private final WorkWageService wages;
    private final WorkPayrollSchema payrollSchema;
    private final Clock clock;

    public WorkPlaceService(MemberGuard guard, WorkPlaceRepository places, WorkShiftRepository shifts,
                            WorkEvaluator evaluator, WorkWageService wages, WorkPayrollSchema payrollSchema,
                            Clock clock) {
        this.guard = guard;
        this.places = places;
        this.shifts = shifts;
        this.evaluator = evaluator;
        this.wages = wages;
        this.payrollSchema = payrollSchema;
        this.clock = clock;
    }

    /** {@code archived}: "false" active only, "true" archived only, anything else every place. */
    @Transactional(readOnly = true)
    public PlaceList list(AppUserPrincipal me, String archived) {
        long userId = guard.member(me);
        Boolean filter = "true".equalsIgnoreCase(archived) ? Boolean.TRUE
                : "false".equalsIgnoreCase(archived) ? Boolean.FALSE : null;
        WorkWageBook book = wages.book(userId);
        LocalDate today = WorkTime.today(clock);
        return new PlaceList(places.list(userId, filter).stream()
                .map(row -> WorkViews.place(row, book.place(row.id(), today))).toList(), categories(),
                COLORS, new PlaceLimits(ACTIVE_MAX, TOTAL_MAX, NAME_MAX));
    }

    static List<Category> categories() {
        return Arrays.stream(WorkCategory.values()).map(c -> new Category(c.code(), c.label(), c.prohibited()))
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlaceSaved create(AppUserPrincipal me, JsonNode body) {
        long userId = guard.lockMember(me);
        Problems problems = new Problems();
        PlaceFields fields = fields(body, problems);
        WageFields wage = wages.readFirst(body, problems);
        problems.throwIfAny();
        if (places.countActive(userId) + 1 > ACTIVE_MAX) {
            throw ApiException.invalid(ACTIVE_LIMIT, Map.of(LIMIT_FIELD, ACTIVE_LIMIT));
        }
        if (places.countAll(userId) + 1 > TOTAL_MAX) {
            throw ApiException.invalid(TOTAL_LIMIT, Map.of(LIMIT_FIELD, TOTAL_LIMIT));
        }
        List<WorkWarning> warnings = prohibited(fields, null, WorkInput.token(body, "confirmToken"));
        Instant now = clock.instant();
        long id = places.insert(userId, fields, now);
        if (wage != null) {
            wages.insertFirst(userId, id, wage);
        }
        PlaceRow saved = places.find(userId, id).orElseThrow();
        return new PlaceSaved(view(userId, saved), warnings, notices(userId, saved));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlaceUpdated update(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        PlaceRow row = places.find(userId, id).orElseThrow(WorkException::placeNotFound);
        Problems problems = new Problems();
        PlaceFields fields = fields(body, problems);
        problems.throwIfAny();
        if (same(row, fields)) {
            return new PlaceUpdated(view(userId, row), false, List.of(), notices(userId, row));
        }
        List<WorkWarning> warnings = prohibited(fields, row.category(), WorkInput.token(body, "confirmToken"));
        places.update(userId, id, fields, clock.instant());
        PlaceRow saved = places.find(userId, id).orElseThrow();
        return new PlaceUpdated(view(userId, saved), true, warnings, notices(userId, saved));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlaceOnly archive(AppUserPrincipal me, long id, JsonNode body) {
        long userId = guard.lockMember(me);
        PlaceRow row = places.find(userId, id).orElseThrow(WorkException::placeNotFound);
        boolean archived = WorkInput.flag(body, "archived");
        Instant now = clock.instant();
        if (archived && !row.archived()) {
            places.setArchived(userId, id, now, now);
        } else if (!archived && row.archived()) {
            if (places.countActive(userId) + 1 > ACTIVE_MAX) {
                throw ApiException.invalid(ACTIVE_LIMIT, Map.of(LIMIT_FIELD, ACTIVE_LIMIT));
            }
            places.setArchived(userId, id, null, now);
        }
        return new PlaceOnly(view(userId, places.find(userId, id).orElseThrow()));
    }

    /**
     * The shifts, wages, pay records and templates of the place go with it (FK cascade); with shifts, pay records or
     * templates, only when {@code confirm} is true (WMSG-10), so a member's own payslip figures never go unasked.
     * The member's other places that were paid on its payslip become paid on their own (after-tax contract §6.2:
     * {@code paySourcePlaceId} set to null, same transaction; skipped on a database without V45).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlaceDeleted delete(AppUserPrincipal me, long id, boolean confirm) {
        long userId = guard.lockMember(me);
        places.find(userId, id).orElseThrow(WorkException::placeNotFound);
        int count = shifts.countAtPlace(userId, id);
        int[] records = places.countRecords(userId, id);
        if ((count > 0 || records[0] > 0 || records[1] > 0) && !confirm) {
            throw WorkException.placeHasShifts(count, records[0], records[1]);
        }
        if (payrollSchema.ready()) {
            forgetPaySource(userId, id);
        }
        places.delete(userId, id);
        return new PlaceDeleted(count);
    }

    /** Every other place of the member whose payslip source is {@code placeId} gets no source (the rest is kept). */
    private void forgetPaySource(long userId, long placeId) {
        Instant now = clock.instant();
        places.payrollSettings(userId).forEach((otherId, json) -> {
            PlacePayroll settings = WorkPayrollJson.place(json);
            if (otherId != placeId && settings.paySourcePlaceId() != null && settings.paySourcePlaceId() == placeId) {
                places.savePayrollSettings(userId, otherId, WorkPayrollJson.placeJson(withoutSource(settings)), now);
            }
        });
    }

    static PlacePayroll withoutSource(PlacePayroll p) {
        return new PlacePayroll(null, p.payPeriod(), p.payMonthOffset(), p.withholdingColumn(), p.dependents(),
                p.workingStudent(), p.residentTax(), p.healthInsurance(), p.pensionInsurance(),
                p.employmentInsurance(), p.otherDeduction());
    }

    // ---------------------------------------------------------------- helpers

    /** The place's JSON with its wages (Phase 2). */
    private Place view(long userId, PlaceRow row) {
        return WorkViews.place(row, wages.bookOf(userId, row.id()).place(row.id(), WorkTime.today(clock)));
    }

    private List<IncomeNotice> notices(long userId, PlaceRow row) {
        return wages.placeNotices(userId, row, WorkTime.today(clock));
    }

    private PlaceFields fields(JsonNode body, Problems problems) {
        String name = WorkInput.trimmed(WorkInput.text(body, "name", problems, NAME_MISSING));
        if (name == null) {
            problems.add("name", NAME_MISSING);
        } else if (WorkInput.length(name) > NAME_MAX) {
            problems.add("name", NAME_TOO_LONG);
        }
        String prefecture = WorkInput.trimmed(WorkInput.text(body, "prefectureCode", problems, BAD_PREFECTURE));
        if (prefecture != null && !places.prefectureExists(prefecture)) {
            problems.add("prefectureCode", BAD_PREFECTURE);
        }
        String categoryText = WorkInput.trimmed(WorkInput.text(body, "category", problems, BAD_CATEGORY));
        WorkCategory category = WorkCategory.OTHER;
        if (categoryText != null) {
            category = WorkCategory.of(categoryText).orElse(null);
            if (category == null) {
                problems.add("category", BAD_CATEGORY);
                category = WorkCategory.OTHER;
            }
        }
        Integer color = WorkInput.integer(body, "colorIndex", problems, BAD_COLOR);
        if (color != null && (color < 0 || color >= COLORS)) {
            problems.add("colorIndex", BAD_COLOR);
        }
        LocalDate startedOn = date(body, "startedOn", problems);
        LocalDate endedOn = date(body, "endedOn", problems);
        if (startedOn != null && endedOn != null && endedOn.isBefore(startedOn)) {
            problems.add("endedOn", ENDED_BEFORE_START);
        }
        return new PlaceFields(name, prefecture, category.code(), color == null ? 0 : color, startedOn, endedOn);
    }

    private static LocalDate date(JsonNode body, String field, Problems problems) {
        String text = WorkInput.trimmed(WorkInput.text(body, field, problems, BAD_DATE));
        if (text == null) {
            return null;
        }
        LocalDate day = WorkTime.parseDate(text);
        if (day == null) {
            problems.add(field, BAD_DATE);
        }
        return day;
    }

    private static boolean same(PlaceRow row, PlaceFields f) {
        return row.name().equals(f.name()) && Objects.equals(row.prefectureCode(), f.prefectureCode())
                && row.category().equals(f.category()) && row.colorIndex() == f.colorIndex()
                && Objects.equals(row.startedOn(), f.startedOn()) && Objects.equals(row.endedOn(), f.endedOn());
    }

    /**
     * BR-W14: a place of the prohibited group, newly chosen (create, or a change from another category), is saved
     * only with {@code confirmToken = sha256("PROHIBITED_WORKPLACE|" + category)}; else 409 WMSG-05 with the warning.
     * Answers the warnings of the saved place (the prohibited warning whenever its category is in the group).
     */
    private List<WorkWarning> prohibited(PlaceFields fields, String oldCategory, String confirmToken) {
        WorkCategory category = WorkCategory.stored(fields.category());
        if (!category.prohibited()) {
            return List.of();
        }
        WorkWarning warning = WorkWarnings.prohibitedWorkplace(fields.name(), category.label(), evaluator.ruleBook(),
                WorkTime.today(clock));
        List<WorkWarning> warnings = List.of(warning);
        boolean newlyChosen = !category.code().equals(oldCategory);
        String expected = confirmToken(category);
        if (newlyChosen && !expected.equals(confirmToken)) {
            throw WorkException.confirmation(warning.message() + WorkException.ASK_TO_SAVE, warnings, expected);
        }
        return warnings;
    }

    static String confirmToken(WorkCategory category) {
        return WorkWarnings.sha256(RuleBook.PROHIBITED_WORKPLACE + "|" + category.code());
    }
}
