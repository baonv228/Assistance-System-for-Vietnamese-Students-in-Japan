-- V59: database slimming, last step of block K11 (V48): "Sổ làm thêm" keeps its settings, vacations and reminder marks in
-- work_books, the shift templates in work_places.templates and every figure with a source in work_rules. Drops the seven
-- tables V48 copied. The database then has 52 tables (flyway_schema_history not counted).
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Section 1 stops the script with error 3141 (invalid JSON) before dropping anything when the code before V48 wrote into
-- one of the old tables after V48 started (V48 copied them once and nothing copies again), or when V48 has no row in
-- flyway_schema_history. V48 and this script belong in one maintenance window. Not visible to it: a row older code
-- deleted, and a rule version older code added (work_rule_versions keeps no time; the activity log has it, target
-- WORK_RULE).

SET time_zone = '+00:00';
SET @v48 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '48' AND script LIKE 'V48\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
-- Stops the script (error 3141) when V48 has no history row: restore the row of V48 first.
DO JSON_EXTRACT(IF(@v48 IS NULL, 'no V48 history row', '[]'), '$');

-- ------------------------------------------------------------------- 1. pre-check
-- A minimum wage or an income figure counts only when work_rules does not hold it: on a new database V34 seeds them
-- seconds before V48.

DO JSON_EXTRACT(IF(
       (SELECT COUNT(*) FROM work_vacations WHERE updated_at > @v48)
     + (SELECT COUNT(*) FROM work_member_settings WHERE updated_at > @v48)
     + (SELECT COUNT(*) FROM work_alert_marks WHERE notified_at > @v48)
     + (SELECT COUNT(*) FROM work_shift_templates WHERE updated_at > @v48)
     + (SELECT COUNT(*) FROM work_min_wages m WHERE m.updated_at > @v48
          AND NOT EXISTS (SELECT 1 FROM work_rules r WHERE r.rule_code = 'MIN_WAGE' AND r.prefecture_code = m.prefecture_code
                            AND r.effective_from = m.effective_from AND r.amount_yen = m.hourly_yen))
     + (SELECT COUNT(*) FROM work_income_thresholds t WHERE t.updated_at > @v48
          AND NOT EXISTS (SELECT 1 FROM work_rules r WHERE r.rule_code = t.code AND r.applies_to = t.applies_to
                            AND r.year = t.tax_year AND r.amount_yen = t.amount_yen)) > 0,
       'older code wrote the old work tables after V48', '[]'), '$');

-- ------------------------------------------------------------------- 2. drops
-- No table that stays holds a foreign key to them (work_shifts.template_id never had one).

DROP TABLE work_vacations, work_alert_marks, work_member_settings, work_shift_templates, work_rule_versions,
  work_min_wages, work_income_thresholds;
