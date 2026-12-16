package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.WorkEvaluator.DateRange;
import com.sep490.vsa.feature.work.WorkEvaluator.State;
import com.sep490.vsa.feature.work.calc.ShiftSpan;
import com.sep490.vsa.feature.work.rules.Evaluation;
import com.sep490.vsa.feature.work.rules.WorkRuleEngine;
import com.sep490.vsa.feature.work.rules.WorkWarning;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Several unsaved shifts at once, shared by "Chép tuần trước" and "Áp dụng ca mẫu" (contract §6.4: "limit confirmation
 * as copy-week"): the items of a plan are simulated on a {@link State} with ids −1, −2, … (the k-th item of the plan,
 * 1-based, in the order of the preview, which the preview token keeps for APPLY), so a warning naming −k (LABOR_BREAK)
 * is about that item and two items starting on one date keep apart.
 */
final class WorkBatch {

    private WorkBatch() {
    }

    /** One shift a batch would add (Japan local times). */
    record Item(long placeId, LocalDateTime start, LocalDateTime end, int breakMinutes) {
    }

    /** What the page is told before APPLY: the warnings after adding the items, and whether a limit goes over. */
    record Outlook(Evaluation before, Evaluation after, boolean needsConfirmation, String confirmToken) {

        List<WorkWarning> warnings() {
            return after.warnings();
        }
    }

    /** Simulated id of the item at {@code index} (0-based) of a plan: −1, −2, … */
    static long simulatedId(int index) {
        return -(index + 1L);
    }

    /** {@code before} with the items whose index {@code included} accepts, each as PLANNED (PENDING once ended). */
    static State with(State before, List<Item> items, IntPredicate included, Instant now) {
        State after = before;
        for (int i = 0; i < items.size(); i++) {
            if (!included.test(i)) {
                continue;
            }
            Item item = items.get(i);
            ShiftSpan.Kind kind = WorkTime.instant(item.end()).isAfter(now) ? ShiftSpan.Kind.PLANNED
                    : ShiftSpan.Kind.PENDING;
            after = after.withShift(new ShiftSpan(simulatedId(i), item.placeId(), item.start(), item.end(),
                    item.breakMinutes(), kind));
        }
        return after;
    }

    /** The member's state over the windows ending in the ranges (shifts, vacations, rules, warn threshold). */
    static State load(WorkEvaluator evaluator, long userId, List<DateRange> ranges, Instant now) {
        LocalDate first = ranges.stream().map(DateRange::from).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = ranges.stream().map(DateRange::to).max(Comparator.naturalOrder()).orElseThrow();
        return evaluator.load(userId, first, last, now);
    }

    /** PREVIEW: evaluations before and after, BR-W07's need of a confirmation and the token APPLY must send back. */
    static Outlook outlook(WorkEvaluator evaluator, State before, State after, List<DateRange> ranges) {
        Evaluation old = evaluator.evaluate(before.context(), ranges);
        Evaluation next = evaluator.evaluate(after.context(), ranges);
        boolean needs = WorkRuleEngine.needsConfirmation(old, next);
        return new Outlook(old, next, needs, needs ? WorkRuleEngine.confirmToken(next) : "");
    }
}
