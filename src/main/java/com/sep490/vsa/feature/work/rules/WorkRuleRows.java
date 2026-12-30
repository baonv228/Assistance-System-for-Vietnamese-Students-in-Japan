package com.sep490.vsa.feature.work.rules;

/**
 * The three kinds of rows of {@code work_rules} (V48, ck_wru_shape) as SQL conditions: every query on the table names
 * the kind it reads. A minimum wage has a prefecture, an income figure has {@code applies_to}, a rule has neither.
 */
public final class WorkRuleRows {

    /** {@code rule_code} of every minimum wage; no rule and no income figure may use it. */
    public static final String MIN_WAGE_CODE = "MIN_WAGE";

    /** A version of a rule ({@link RuleVersion}). */
    public static final String RULE = "(prefecture_code IS NULL AND applies_to IS NULL)";
    /** The minimum wage of a prefecture from a date on; {@code year} = fiscal year. */
    public static final String MIN_WAGE = "(rule_code = '" + MIN_WAGE_CODE + "')";
    /** A yearly income figure to compare with; {@code year} = tax year. */
    public static final String THRESHOLD = "(applies_to IS NOT NULL)";

    private WorkRuleRows() {
    }
}
