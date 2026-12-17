package com.sep490.vsa.feature.work.rules;

import com.sep490.vsa.feature.work.calc.DayTotals;

import java.time.LocalDate;
import java.util.Optional;

/** Level scales of the limit rules (BR-W06) and small checks shared by the rules and the engine. Spring-free. */
final class Levels {

    private Levels() {
    }

    /**
     * TERM_WEEK scale: minutes &gt; limit → LIMIT_EXCEEDED, = limit → LIMIT_REACHED, warn ≤ minutes &lt; limit → WARNING,
     * else NORMAL. A warn threshold at or above the limit never gives WARNING; a threshold below 1 counts as 1, so a
     * window without any minute is never a WARNING.
     */
    static Severity term(int minutes, int warnMinutes, int limitMinutes) {
        if (minutes > limitMinutes) {
            return Severity.LIMIT_EXCEEDED;
        }
        if (minutes == limitMinutes) {
            return Severity.LIMIT_REACHED;
        }
        if (warnMinutes < limitMinutes && minutes >= Math.max(1, warnMinutes)) {
            return Severity.WARNING;
        }
        return Severity.NORMAL;
    }

    /** Per-date scale (VACATION_DAY, D-12): &gt; limit → LIMIT_EXCEEDED, = limit → LIMIT_REACHED, else NORMAL. */
    static Severity day(int minutes, int limitMinutes) {
        if (minutes > limitMinutes) {
            return Severity.LIMIT_EXCEEDED;
        }
        if (minutes == limitMinutes) {
            return Severity.LIMIT_REACHED;
        }
        return Severity.NORMAL;
    }

    /** The limit of the rule's version on the date, when a version applies and has a limit. */
    static Optional<Integer> limit(RuleBook rules, String ruleCode, LocalDate day) {
        return rules.at(ruleCode, day).map(RuleVersion::limitMinutes);
    }

    /** IllegalArgumentException unless the totals hold every date of [first, last]. */
    static void requireCovered(DayTotals totals, LocalDate first, LocalDate last) {
        if (!first.isAfter(last) && (!totals.contains(first) || !totals.contains(last))) {
            throw new IllegalArgumentException("The totals " + totals.from() + ".." + totals.to()
                    + " do not cover " + first + ".." + last);
        }
    }
}
