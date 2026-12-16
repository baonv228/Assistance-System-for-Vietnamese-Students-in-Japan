package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;
import com.sep490.vsa.feature.work.calc.ShiftSpan;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * LABOR_BREAK (D-13, INFO): Labour Standards Act art. 34, per shift (each employer gives the breaks of its own
 * shifts): worked &gt; 8 hours with a break under 60 minutes, or worked &gt; 6 hours with a break under 45. "Worked"
 * excludes the break. Every shift whose start date lies in [from, to] and has a LABOR_BREAK version on that date; the
 * check's dates are the start date. It does not depend on the allocation, so it runs once (never
 * allocation-sensitive). Spring-free.
 */
public final class BreakRule implements WorkRule {

    /** Worked minutes above which 45 minutes' break are needed. */
    public static final int SIX_HOURS = 360;
    /** Break needed above {@link #SIX_HOURS}. */
    public static final int BREAK_OVER_SIX_HOURS = 45;
    /** Worked minutes above which 60 minutes' break are needed. */
    public static final int EIGHT_HOURS = 480;
    /** Break needed above {@link #EIGHT_HOURS}. */
    public static final int BREAK_OVER_EIGHT_HOURS = 60;

    @Override
    public String code() {
        return RuleBook.LABOR_BREAK;
    }

    @Override
    public Set<Allocation> allocations() {
        return Set.of(Allocation.START_DAY);
    }

    /** True when the shift's break is shorter than art. 34 asks for its worked minutes. */
    public static boolean breakTooShort(int workedMinutes, int breakMinutes) {
        return (workedMinutes > EIGHT_HOURS && breakMinutes < BREAK_OVER_EIGHT_HOURS)
                || (workedMinutes > SIX_HOURS && breakMinutes < BREAK_OVER_SIX_HOURS);
    }

    @Override
    public List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from,
                                   LocalDate to) {
        List<ShiftSpan> shifts = new ArrayList<>(ctx.shifts());
        shifts.sort(Comparator.comparing(ShiftSpan::start).thenComparingLong(ShiftSpan::id));
        List<WindowCheck> out = new ArrayList<>();
        for (ShiftSpan shift : shifts) {
            LocalDate day = shift.start().toLocalDate();
            if (day.isBefore(from) || day.isAfter(to) || ctx.rules().at(RuleBook.LABOR_BREAK, day).isEmpty()) {
                continue;
            }
            int worked = shift.minutes();
            if (!breakTooShort(worked, shift.breakMinutes())) {
                continue;
            }
            boolean actual = shift.kind() == ShiftSpan.Kind.ACTUAL;
            out.add(new WindowCheck(RuleBook.LABOR_BREAK, day, day, shift.id(), actual ? worked : 0, worked, null,
                    Severity.INFO, actual ? Severity.INFO : Severity.NORMAL, shift.kind() == ShiftSpan.Kind.PENDING,
                    false));
        }
        return out;
    }
}
