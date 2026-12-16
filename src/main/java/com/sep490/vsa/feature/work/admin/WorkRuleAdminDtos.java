package com.sep490.vsa.feature.work.admin;

import java.util.List;

/**
 * JSON of the Admin's "Quy định làm thêm" (contract §9, D-28). Dates are "yyyy-MM-dd"; {@code effectiveTo} of a rule
 * version is exclusive (the first date it no longer applies), {@code endDate} of a minimum wage is the last date it
 * applies (the day before the next row of the prefecture). No member data anywhere.
 */
public final class WorkRuleAdminDtos {

    private WorkRuleAdminDtos() {
    }

    /** A rule code the application knows ({@code RuleBook.CODES}) and the kind of its value. */
    public record RuleCode(String code, String valueKind, String label) {
    }

    public record RuleVersionView(long id, String ruleCode, String effectiveFrom, String effectiveTo,
                                  Integer limitMinutes, Integer ratePct, Integer amountYen, String sourceUrl,
                                  String verifiedOn, String verification, String note, boolean current) {
    }

    /** {@code GET /api/admin/work/rule-versions}. */
    public record RuleVersions(List<RuleCode> codes, List<RuleVersionView> versions) {
    }

    public record Prefecture(String code, String name) {
    }

    public record MinWageView(long id, String prefectureCode, String prefectureName, String effectiveFrom,
                              String endDate, int hourlyYen, Integer fiscalYear, String sourceUrl, String verifiedOn,
                              String verification, String note, boolean current) {
    }

    /** {@code GET /api/admin/work/min-wages?prefecture=}. */
    public record MinWages(List<Prefecture> prefectures, List<MinWageView> rows) {
    }

    public record ThresholdView(long id, String code, int taxYear, long amountYen, String appliesTo, String label,
                                String sourceUrl, String verifiedOn, String verification, String note,
                                boolean current) {
    }

    /** {@code GET /api/admin/work/income-thresholds}. */
    public record Thresholds(List<ThresholdView> rows) {
    }

    /** Answer of a PUT: {@code changed:false} when the row already held these values (nothing written, no log). */
    public record Saved<T>(boolean changed, T row) {
    }
}
