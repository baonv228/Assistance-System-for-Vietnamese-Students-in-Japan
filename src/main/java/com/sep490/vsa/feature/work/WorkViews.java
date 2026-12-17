package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.WorkDtos.Place;
import com.sep490.vsa.feature.work.WorkDtos.Rule;
import com.sep490.vsa.feature.work.WorkDtos.Shift;
import com.sep490.vsa.feature.work.WorkDtos.Vacation;
import com.sep490.vsa.feature.work.WorkPlaceRepository.PlaceRow;
import com.sep490.vsa.feature.work.WorkShiftRepository.ShiftRow;
import com.sep490.vsa.feature.work.WorkVacationRepository.VacationRow;
import com.sep490.vsa.feature.work.WorkWageBook.PlaceWages;
import com.sep490.vsa.feature.work.calc.ShiftMinutes;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.income.IncomeShift;
import com.sep490.vsa.feature.work.income.NightMinutes;
import com.sep490.vsa.feature.work.rules.RuleBook;
import com.sep490.vsa.feature.work.rules.RuleVersion;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Rows → JSON of contract §7. */
final class WorkViews {

    /** Order of the rules on the page. */
    static final List<String> RULE_ORDER = List.of(RuleBook.TERM_WEEK, RuleBook.VACATION_DAY, RuleBook.MIXED_WINDOW,
            RuleBook.LABOR_DAY, RuleBook.LABOR_BREAK, RuleBook.PROHIBITED_WORKPLACE);

    private WorkViews() {
    }

    static Place place(PlaceRow row, PlaceWages wages) {
        WorkCategory category = row.workCategory();
        PlaceWages w = wages == null ? PlaceWages.NONE : wages;
        return new Place(row.id(), row.name(), row.prefectureCode(), row.prefectureName(), category.code(),
                category.label(), category.prohibited(), row.colorIndex(), row.startedOn(), row.endedOn(),
                row.archived(), row.shiftCount(), w.current(), w.count(), w.next());
    }

    static Shift shift(ShiftRow row, Instant now) {
        LocalDateTime start = row.start();
        LocalDateTime end = row.end();
        // A cancelled shift is read as PLANNED only to show its night minutes (it counts nowhere)
        IncomeShift income = row.income(row.span(now).map(ShiftSpan::kind).orElse(ShiftSpan.Kind.PLANNED));
        return new Shift(row.id(), row.placeId(), row.placeName(), row.colorIndex(), row.prohibited(), row.status(),
                row.state(now), WorkTime.format(WorkTime.japan(row.plannedStart())),
                WorkTime.format(WorkTime.japan(row.plannedEnd())), row.plannedBreak(),
                row.actualStart() == null ? null : WorkTime.format(WorkTime.japan(row.actualStart())),
                row.actualEnd() == null ? null : WorkTime.format(WorkTime.japan(row.actualEnd())),
                row.actualBreak(), WorkTime.format(start), WorkTime.format(end), row.countedBreak(),
                ShiftMinutes.worked(start, end, row.countedBreak()), ShiftMinutes.crossesMidnight(start, end),
                row.note(), row.copiedFromId(), row.plannedNightBreak(), row.actualNightBreak(),
                row.countedNightBreak(), NightMinutes.worked(income), NightMinutes.estimated(income), row.templateId());
    }

    static List<Shift> shifts(List<ShiftRow> rows, Instant now) {
        List<Shift> out = new ArrayList<>(rows.size());
        for (ShiftRow row : rows) {
            out.add(shift(row, now));
        }
        return out;
    }

    static Vacation vacation(VacationRow row) {
        return new Vacation(row.id(), row.name(), row.startDate(), row.endDate(),
                (int) ChronoUnit.DAYS.between(row.startDate(), row.endDate()) + 1, row.note());
    }

    /**
     * The rules of the income page (Phase 2, contract §6.3 {@code rules.sources}): the labour-law hour limits behind the
     * overtime estimate, the premiums and the untaxed commuting amount.
     */
    static final List<String> INCOME_RULES = List.of(RuleBook.LABOR_DAY, RuleBook.LABOR_WEEK, RuleBook.NIGHT_PREMIUM,
            RuleBook.OVERTIME_PREMIUM, RuleBook.COMMUTE_NONTAX);

    /**
     * The version of each rule that applies on the date: the hour rules in {@link #RULE_ORDER}, then the rules V33 added
     * (LABOR_WEEK, the premiums, the untaxed commuting amount) in {@link #INCOME_RULES} order, then any other code a
     * later migration adds.
     */
    static List<Rule> rules(RuleBook book, LocalDate day) {
        List<Rule> out = new ArrayList<>();
        List<String> listed = new ArrayList<>(RULE_ORDER);
        for (String code : INCOME_RULES) {
            if (!listed.contains(code)) {
                listed.add(code);
            }
        }
        for (String code : listed) {
            book.at(code, day).ifPresent(v -> out.add(rule(v)));
        }
        for (RuleVersion v : book.versions()) {
            if (!listed.contains(v.ruleCode()) && v.appliesOn(day)) {
                out.add(rule(v));
            }
        }
        return out;
    }

    /** The version of each rule of {@link #INCOME_RULES} that applies on the date, in that order. */
    static List<Rule> incomeRules(RuleBook book, LocalDate day) {
        List<Rule> out = new ArrayList<>();
        for (String code : INCOME_RULES) {
            book.at(code, day).ifPresent(v -> out.add(rule(v)));
        }
        return out;
    }

    static Rule rule(RuleVersion v) {
        return new Rule(v.ruleCode(), v.limitMinutes(), v.sourceUrl(), v.verification(), v.verifiedOn(), v.note(),
                v.ratePct(), v.amountYen());
    }
}
