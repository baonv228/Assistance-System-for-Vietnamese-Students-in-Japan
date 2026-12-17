package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;
import java.util.List;

/**
 * Result of {@link WorkRuleEngine#evaluate}: the grouped warnings (severity highest first, then earliest), the merged
 * checks they come from (for {@link WorkRuleEngine#needsConfirmation}) and the status (worst level that counts for the
 * status, NORMAL when none).
 *
 * @param from first window end / date evaluated
 * @param to   last window end / date evaluated
 */
public record Evaluation(LocalDate from, LocalDate to, List<WorkWarning> warnings, List<WindowCheck> checks,
                         Severity status) {

    public Evaluation {
        warnings = List.copyOf(warnings);
        checks = List.copyOf(checks);
    }

    public static Evaluation empty(LocalDate from, LocalDate to) {
        return new Evaluation(from, to, List.of(), List.of(), Severity.NORMAL);
    }
}
