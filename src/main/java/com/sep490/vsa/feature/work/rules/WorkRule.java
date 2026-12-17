package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.Allocation;
import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * One regulatory rule (Strategy, like feature/quest QuestRule). A new rule = one more implementation added to
 * {@link WorkRuleEngine#defaultRules()}. Spring-free.
 */
public interface WorkRule {

    /** {@link RuleBook} code of the rule. */
    String code();

    /**
     * Checks under one allocation for the windows / dates / shifts whose last date lies in [from, to]; only levels INFO
     * and higher (no NORMAL rows). {@code totals} covers at least [from − 7, to + 7]. Rules leave
     * {@link WindowCheck#allocationSensitive()} false; the engine sets it when it merges the allocations.
     */
    List<WindowCheck> check(WorkContext ctx, DayTotals totals, Allocation allocation, LocalDate from, LocalDate to);

    /**
     * The allocations the engine runs this rule under (added by the core agent, additive). Both by default, and the
     * engine marks a window allocation-sensitive when the two disagree. A rule that uses one allocation on purpose
     * (LABOR_DAY: START_DAY, labour practice) or does not depend on it (LABOR_BREAK, per shift) names one: it then
     * runs once and its checks are never allocation-sensitive.
     */
    default Set<Allocation> allocations() {
        return Set.of(Allocation.SPLIT, Allocation.START_DAY);
    }

    /**
     * True for a rule over Monday–Sunday weeks (LABOR_WEEK, added by the core agent in Phase 2, additive): its checks
     * span a whole week that meets [from, to] instead of ending in it, so the engine builds the totals over whole weeks
     * and keeps every such check (not only the ones whose last date lies in [from, to]). False by default.
     */
    default boolean wholeWeeks() {
        return false;
    }
}
