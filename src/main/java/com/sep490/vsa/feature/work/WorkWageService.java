package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.quest.MemberGuard;
import com.sep490.vsa.feature.work.WorkDtos.Deleted;
import com.sep490.vsa.feature.work.WorkDtos.MinWageNow;
import com.sep490.vsa.feature.work.WorkDtos.Wage;
import com.sep490.vsa.feature.work.WorkDtos.WageLimits;
import com.sep490.vsa.feature.work.WorkDtos.WageList;
import com.sep490.vsa.feature.work.WorkDtos.WageSaved;
import com.sep490.vsa.feature.work.WorkDtos.WageUpdated;
import com.sep490.vsa.feature.work.WorkInput.Problems;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkWageRepository.WageFields;
import com.sep490.vsa.feature.work.income.IncomeNotice;
import com.sep490.vsa.feature.work.income.IncomeNotices;
import com.sep490.vsa.feature.work.income.MinWage;
import com.sep490.vsa.feature.work.income.MinWageTable;
import com.sep490.vsa.feature.work.income.WageVersion;
import com.sep490.vsa.feature.work.rules.RuleBook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Wage versions of a place ("Lương theo giờ", contract §6.1, BR-W19, BR-W12, D-09 option B, D-29). A version applies
 * from its date until the next version of the place; "từ đầu" is stored as 2000-01-01. The place may be archived (the
 * history stays editable). Notices about the minimum wage and the night premium never block a save. Every write locks
 * the member's users row first (READ COMMITTED). No log line holds a wage.
 */
@Service
public class WorkWageService {

    static final int WAGE_MIN = 1;
    static final int WAGE_MAX = 20_000;
    static final int NIGHT_PCT_MIN = 0;
    static final int NIGHT_PCT_MAX = 100;
    static final int NIGHT_PCT_DEFAULT = 25;
    static final int TRANSPORT_MAX = 10_000;
    static final int VERSIONS_MAX = 50;

    static final String BAD_WAGE = "Lương giờ từ 1 đến 20.000 yên.";
    static final String BAD_NIGHT_PCT = "Phụ cấp đêm từ 0 đến 100%.";
    static final String BAD_TRANSPORT = "Tiền đi lại từ 0 đến 10.000 yên một ngày.";
    static final String DATE_WINDOW = "Ngày áp dụng phải trong khoảng 3 năm trước đến 1 năm sau.";
    static final String VERSIONS_LIMIT = "Mỗi nơi làm có tối đa 50 mức lương.";
    static final String BAD_DATE = "Ngày không hợp lệ.";

    static final WageLimits LIMITS = new WageLimits(WAGE_MIN, WAGE_MAX, NIGHT_PCT_MIN, NIGHT_PCT_MAX, TRANSPORT_MAX,
            VERSIONS_MAX);

    private final MemberGuard guard;
    private final WorkWageRepository wages;
    private final WorkPlaceRepository places;
    private final WorkShiftRepository shifts;
    private final WorkEvaluator evaluator;
    private final Clock clock;

    public WorkWageService(MemberGuard guard, WorkWageRepository wages, WorkPlaceRepository places,
                           WorkShiftRepository shifts, WorkEvaluator evaluator, Clock clock) {
        this.guard = guard;
        this.wages = wages;
        this.places = places;
        this.shifts = shifts;
        this.evaluator = evaluator;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- API

    @Transactional(readOnly = true)
    public WageList list(AppUserPrincipal me, long placeId) {
        long userId = guard.member(me);
        PlaceRow place = places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
        LocalDate today = WorkTime.today(clock);
        WorkWageBook book = bookOf(userId, placeId);
        RuleBook rules = evaluator.ruleBook();
        MinWageTable minWages = minWages(List.of(place));
        MinWageNow minWage = minWages.on(place.prefectureCode(), today).map(row -> minWageNow(place, row))
                .orElse(null);
        return new WageList(book.views(placeId, today), LIMITS, rules.rateAt(RuleBook.NIGHT_PREMIUM, today).orElse(null),
                minWage, notices(place, book.of(placeId), minWages, rules, today));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WageSaved create(AppUserPrincipal me, long placeId, JsonNode body) {
        long userId = guard.lockMember(me);
        PlaceRow place = places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
        LocalDate today = WorkTime.today(clock);
        Problems problems = new Problems();
        WageFields fields = read(body, problems, true, today);
        if (wages.countAt(userId, placeId) + 1 > VERSIONS_MAX) {
            problems.limit("effectiveFrom", VERSIONS_LIMIT);
        }
        problems.throwIfAny();
        refuseSameDate(userId, placeId, fields.effectiveFrom(), 0);
        long id = wages.insert(userId, placeId, fields, clock.instant());
        return new WageSaved(viewOf(userId, placeId, id, today), placeNotices(userId, place, today));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WageUpdated update(AppUserPrincipal me, long placeId, long wageId, JsonNode body) {
        long userId = guard.lockMember(me);
        PlaceRow place = places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
        WageVersion row = wages.find(userId, placeId, wageId).orElseThrow(WorkException::wageNotFound);
        LocalDate today = WorkTime.today(clock);
        Problems problems = new Problems();
        WageFields fields = read(body, problems, true, today);
        problems.throwIfAny();
        boolean changed = !fields.effectiveFrom().equals(row.effectiveFrom())
                || fields.hourlyWageYen() != row.hourlyWageYen() || fields.nightPremiumPct() != row.nightPremiumPct()
                || fields.transportYenPerDay() != row.transportYenPerDay();
        if (changed) {
            refuseSameDate(userId, placeId, fields.effectiveFrom(), wageId);
            wages.update(userId, wageId, fields, clock.instant());
        }
        return new WageUpdated(viewOf(userId, placeId, wageId, today), changed, placeNotices(userId, place, today));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(AppUserPrincipal me, long placeId, long wageId) {
        long userId = guard.lockMember(me);
        places.find(userId, placeId).orElseThrow(WorkException::placeNotFound);
        wages.find(userId, placeId, wageId).orElseThrow(WorkException::wageNotFound);
        wages.delete(userId, wageId);
        return new Deleted(true);
    }

    // ---------------------------------------------------------------- shared with places and income

    /** Every wage version of the member with the shifts each covers. */
    WorkWageBook book(long userId) {
        return new WorkWageBook(wages.list(userId), shifts.starts(userId, null));
    }

    /** The versions of one place with the shifts each covers. */
    WorkWageBook bookOf(long userId, long placeId) {
        return new WorkWageBook(wages.listAt(userId, placeId), shifts.starts(userId, placeId));
    }

    /** The minimum-wage rows of the places' prefectures. */
    MinWageTable minWages(List<PlaceRow> placeRows) {
        return new MinWageTable(wages.minWages(placeRows.stream().map(PlaceRow::prefectureCode).toList()));
    }

    /**
     * The notices of a place over the dates a wage can be set ([today − 3 years, today + 1 year]): the minimum wage
     * of its prefecture (or "chọn tỉnh") and a night premium below the law's.
     */
    List<IncomeNotice> notices(PlaceRow place, List<WageVersion> placeWages, MinWageTable minWages, RuleBook rules,
                               LocalDate today) {
        return notices(place, placeWages, minWages, rules, today, today.minusYears(3), today.plusYears(1));
    }

    /** As above over [from, to] (the income page: its year within that window). */
    static List<IncomeNotice> notices(PlaceRow place, List<WageVersion> placeWages, MinWageTable minWages,
                                      RuleBook rules, LocalDate today, LocalDate from, LocalDate to) {
        List<IncomeNotice> out = new ArrayList<>();
        if (!from.isAfter(to)) {
            out.addAll(IncomeNotices.minimumWage(place.id(), place.name(), place.prefectureCode(),
                    place.prefectureName(), placeWages, minWages, from, to));
        }
        out.addAll(IncomeNotices.nightPremium(place.id(), place.name(), placeWages, rules, today));
        return out;
    }

    /** The notices of the place as saved now (answers of the place and wage saves). */
    List<IncomeNotice> placeNotices(long userId, PlaceRow place, LocalDate today) {
        return notices(place, wages.listAt(userId, place.id()), minWages(List.of(place)), evaluator.ruleBook(), today);
    }

    /**
     * The optional {@code wage} of a new place (D-29): its first version, "từ đầu". Problems go under
     * "wage.{field}". Null when the body has no wage.
     */
    WageFields readFirst(JsonNode body, Problems problems) {
        if (!WorkInput.has(body, "wage")) {
            return null;
        }
        JsonNode node = body.get("wage");
        Problems inner = new Problems();
        WageFields fields;
        if (node.isObject()) {
            fields = read(node, inner, false, WorkTime.today(clock));
        } else {
            inner.add("hourlyWageYen", BAD_WAGE);
            fields = null;
        }
        problems.addAll("wage", inner);
        return fields;
    }

    /** Inserts the first version of a new place (the caller holds the users row lock). */
    void insertFirst(long userId, long placeId, WageFields fields) {
        wages.insert(userId, placeId, fields, clock.instant());
    }

    // ---------------------------------------------------------------- helpers

    /**
     * {@code effectiveFrom} (when {@code withDate}; missing or null = "từ đầu"), {@code hourlyWageYen} (required),
     * {@code nightPremiumPct} (default 25), {@code transportYenPerDay} (default 0); every problem collected.
     */
    private WageFields read(JsonNode body, Problems problems, boolean withDate, LocalDate today) {
        LocalDate from = WageVersion.FROM_START;
        if (withDate) {
            String text = WorkInput.trimmed(WorkInput.text(body, "effectiveFrom", problems, BAD_DATE));
            if (text != null) {
                LocalDate day = WorkTime.parseDate(text);
                if (day == null) {
                    problems.add("effectiveFrom", BAD_DATE);
                } else if (day.isBefore(today.minusYears(3)) || day.isAfter(today.plusYears(1))) {
                    problems.add("effectiveFrom", DATE_WINDOW);
                } else {
                    from = day;
                }
            }
        }
        Integer wage = WorkInput.integer(body, "hourlyWageYen", problems, BAD_WAGE);
        if (wage == null || wage < WAGE_MIN || wage > WAGE_MAX) {
            problems.add("hourlyWageYen", BAD_WAGE);
        }
        Integer night = WorkInput.integer(body, "nightPremiumPct", problems, BAD_NIGHT_PCT);
        if (night != null && (night < NIGHT_PCT_MIN || night > NIGHT_PCT_MAX)) {
            problems.add("nightPremiumPct", BAD_NIGHT_PCT);
        }
        Integer transport = WorkInput.integer(body, "transportYenPerDay", problems, BAD_TRANSPORT);
        if (transport != null && (transport < 0 || transport > TRANSPORT_MAX)) {
            problems.add("transportYenPerDay", BAD_TRANSPORT);
        }
        return new WageFields(from, wage == null ? 0 : wage, night == null ? NIGHT_PCT_DEFAULT : night,
                transport == null ? 0 : transport);
    }

    /** WMSG-13 when another version of the place starts on the same date. */
    private void refuseSameDate(long userId, long placeId, LocalDate from, long exceptId) {
        wages.findFrom(userId, placeId, from).filter(other -> other.id() != exceptId).ifPresent(other -> {
            throw WorkException.wageExists(other.fromStart() ? null : other.effectiveFrom(), other.id());
        });
    }

    private Wage viewOf(long userId, long placeId, long wageId, LocalDate today) {
        WorkWageBook book = bookOf(userId, placeId);
        WageVersion version = book.of(placeId).stream().filter(v -> v.id() == wageId).findFirst()
                .orElseThrow(WorkException::wageNotFound);
        return book.view(version, today);
    }

    private static MinWageNow minWageNow(PlaceRow place, MinWage row) {
        return new MinWageNow(row.prefectureCode(), place.prefectureName(), row.hourlyYen(), row.effectiveFrom(),
                row.sourceUrl(), row.verification(), row.verifiedOn());
    }
}
