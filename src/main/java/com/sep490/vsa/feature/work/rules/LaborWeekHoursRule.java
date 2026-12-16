package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * LABOR_WEEK (Phase 2, INFO, D-13): Labour Standards Act art. 32/38, 40 hours a week with every employer added up.
 * Weeks are Monday–Sunday (the employer may start its week on another day, REG-LAB-06: said in basisNote); minutes by
 * START_DAY only, like LABOR_DAY. Spring-free.
 * <p>
 * CONTRACT (core agent implements and unit tests): for every Monday–Sunday week that meets [from, to] and has a
 * LABOR_WEEK version on its Monday, forecast of its 7 dates &gt; limit (2,400) → one check (from = Monday, to = Sunday,
 * severity INFO, actualSeverity INFO when the actual minutes alone are over, else NORMAL). Warning code
 * LABOR_WEEK_INFO, basis "PER_WEEK", basisNote "Tuần tính từ thứ Hai đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ
 * ngày khác.", message "Tuần {range} bạn làm {x} ở tất cả nơi làm cộng lại, quá 40 giờ/tuần giờ chuẩn của Luật Lao
 * động; phần vượt có thể được tính là làm thêm giờ." The engine makes the day totals cover those whole weeks (widen
 * its range if needed) and never groups these warnings.
 * <p>
 * Implementation notes (core agent): {x} is the week's forecast and "40 giờ" the version's limit through
 * {@code WorkFormat.minutes} (as LABOR_DAY); includesUnconfirmed = PENDING minutes in the week. The rule says
 * {@link #wholeWeeks()}, so the engine keeps a check whose week meets [from, to] even when its Sunday lies after
 * {@code to} (or its Monday before {@code from}), takes the source of the warning from the version on the Monday, and
 * never puts it in the confirmation of BR-W07 (INFO never counts for the status either).
 */
public final class LaborWeekHoursRule implements WorkRule {

    /** Dates of a Monday–Sunday week. */
    static final int WEEK_DAYS = 7;

    @Override
    public String code() {
        return RuleBook.LABOR_WEEK;
    }

    @Override
    public Set<Allocation> allocations() {
        return Set.of(Allocation.START_DAY);
    }

    @Override
    public boolean wholeWeeks() {
        return true;
    }

    /** The Monday on or before the date. */
    static LocalDate mondayOf(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** The Sunday on or after the date. */
    static LocalDate sundayOf(LocalDate day) {
        return day.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
    }

    @Override
    public List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from,
                                   LocalDate to) {
        List<WindowCheck> out = new ArrayList<>();
        if (allocation != Allocation.START_DAY || to.isBefore(from)) {
            return out;
        }
        LocalDate firstMonday = mondayOf(from);
        Levels.requireCovered(totals, firstMonday, sundayOf(to));
        for (LocalDate monday = firstMonday; !monday.isAfter(to); monday = monday.plusDays(WEEK_DAYS)) {
            Optional<Integer> limit = Levels.limit(ctx.rules(), RuleBook.LABOR_WEEK, monday);
            if (limit.isEmpty()) {
                continue;
            }
            int forecast = 0;
            int actual = 0;
            int pending = 0;
            for (int k = 0; k < WEEK_DAYS; k++) {
                LocalDate day = monday.plusDays(k);
                forecast += totals.forecast(day);
                actual += totals.actual(day);
                pending += totals.pending(day);
            }
            if (forecast <= limit.get()) {
                continue;
            }
            out.add(new WindowCheck(RuleBook.LABOR_WEEK, monday, monday.plusDays(WEEK_DAYS - 1), null, actual,
                    forecast, limit.get(), Severity.INFO, actual > limit.get() ? Severity.INFO : Severity.NORMAL,
                    pending > 0, false));
        }
        return out;
    }
}
