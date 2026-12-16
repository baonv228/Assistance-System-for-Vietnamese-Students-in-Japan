package com.sep490.vsa.feature.work.rules;

import java.time.LocalDate;

/**
 * One row of {@code work_rule_versions} (BR-W24): a regulatory rule with its value, where it comes from, since when it
 * applies and when the team last checked it. {@code effectiveTo} is exclusive (the first date it no longer applies),
 * null = still applies.
 * <p>
 * A rule has one kind of value: minutes ({@code limitMinutes}: TERM_WEEK, VACATION_DAY, LABOR_DAY, LABOR_WEEK), a
 * percentage ({@code ratePct}: NIGHT_PREMIUM, OVERTIME_PREMIUM), an amount of yen ({@code amountYen}: COMMUTE_NONTAX)
 * or none (MIXED_WINDOW, LABOR_BREAK, PROHIBITED_WORKPLACE). Phase 2 (V33) added {@code ratePct} and {@code amountYen};
 * the 8-argument constructor of Phase 1 still works and leaves them null.
 *
 * @param verification "VERIFIED" or "UNVERIFIED"
 */
public record RuleVersion(String ruleCode, LocalDate effectiveFrom, LocalDate effectiveTo, Integer limitMinutes,
                          String sourceUrl, LocalDate verifiedOn, String verification, String note, Integer ratePct,
                          Integer amountYen) {

    /** Phase 1 shape: a rule whose value is minutes (or none). */
    public RuleVersion(String ruleCode, LocalDate effectiveFrom, LocalDate effectiveTo, Integer limitMinutes,
                       String sourceUrl, LocalDate verifiedOn, String verification, String note) {
        this(ruleCode, effectiveFrom, effectiveTo, limitMinutes, sourceUrl, verifiedOn, verification, note, null, null);
    }

    public boolean appliesOn(LocalDate day) {
        return !day.isBefore(effectiveFrom) && (effectiveTo == null || day.isBefore(effectiveTo));
    }

    public boolean verified() {
        return "VERIFIED".equals(verification);
    }
}
