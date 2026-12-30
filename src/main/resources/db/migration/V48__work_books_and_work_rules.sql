-- V48: "Sổ làm thêm" from 11 tables to 6 (block K11 of docs/database/rut-gon-50-bang, README §4.15).
--
-- Copies seven tables into two new ones and one column; the last migration of the slimming drops the seven. Nothing is
-- changed in work_shifts, work_place_wages and work_pay_records.
--
-- 1. work_books: one row per member, made when first needed. It takes over
--      work_member_settings: alerts_enabled, last_alert_on, tax_settings (the calendar_* columns of the calendar link
--                            removed on 22/12/2026 are not carried over);
--      work_vacations    → vacations   [{"id", "name", "startDate", "endDate", "note"}]
--      work_alert_marks  → alert_marks [{"kind", "periodStart", "severity", "notifiedAt"}]
-- 2. work_places.templates takes over work_shift_templates:
--      [{"id", "name", "weekdays", "startTime", "endTime", "breakMinutes", "nightBreakMinutes", "active"}]
--    A template and a vacation keep their id, so the API and work_shifts.template_id do not change. last_item_id is the
--    highest id ever given to a vacation or a template of the member: a new one gets the next number, and the id of a
--    deleted one is never given again (an old shift keeps pointing at the template it was made from).
--    Every list is read and written whole, under the member's users row lock (MemberGuard.lockMember, WorkAlertJob).
--    The database checks types, formats and ranges (JSON_SCHEMA_VALID, MySQL 8.0.17+); Java checks what one value says
--    about another (end after start, no two vacations overlapping, night break within the break), as it did before.
--    NULL = none. created_at / updated_at of a vacation or a template are not kept: nothing read them.
--    A DELETED account keeps nothing here ("Xóa tài khoản" empties the tables, so it has no row to copy).
-- 3. work_rules: the three tables of figures with a source and a check date. Which kind a row is follows from its
--    columns (ck_wru_shape), and the application reads them so:
--      a minimum wage     rule_code MIN_WAGE, prefecture_code, amount_yen = yen an hour, year = fiscal year;
--      an income figure   applies_to and label, year = tax year, in force from 1 January to the next 1 January;
--      a rule             none of prefecture_code, applies_to, label, year.
--    The ids are new and start at 1001, above every id of the three old tables: an old line of the activity log never
--    points at another row by accident.

CREATE TABLE work_books (
  user_id         BIGINT    PRIMARY KEY,
  alerts_enabled  BOOLEAN   NOT NULL DEFAULT TRUE,
  last_alert_on   DATE      NULL,
  tax_settings    JSON      NULL,
  vacations       JSON      NULL,
  alert_marks     JSON      NULL,
  last_item_id    BIGINT    NOT NULL DEFAULT 0,
  updated_at      DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  CONSTRAINT ck_wb_vacations CHECK (vacations IS NULL OR JSON_SCHEMA_VALID('{
      "type": "array",
      "items": {
        "type": "object",
        "required": ["id", "name", "startDate", "endDate", "note"],
        "additionalProperties": false,
        "properties": {
          "id":        {"type": "integer", "minimum": 1},
          "name":      {"type": "string", "minLength": 1, "maxLength": 60},
          "startDate": {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
          "endDate":   {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
          "note":      {"type": ["string", "null"], "maxLength": 200}
        }
      }
    }', vacations)),
  CONSTRAINT ck_wb_alert_marks CHECK (alert_marks IS NULL OR JSON_SCHEMA_VALID('{
      "type": "array",
      "items": {
        "type": "object",
        "required": ["kind", "periodStart", "severity", "notifiedAt"],
        "additionalProperties": false,
        "properties": {
          "kind":        {"type": "string", "enum": ["LIMIT", "PENDING"]},
          "periodStart": {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
          "severity":    {"type": "string", "minLength": 1, "maxLength": 16},
          "notifiedAt":  {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$"}
        }
      }
    }', alert_marks)),
  CONSTRAINT fk_wb_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

ALTER TABLE work_places
  ADD COLUMN templates JSON NULL AFTER payroll_settings,
  ADD CONSTRAINT ck_wp_templates CHECK (templates IS NULL OR JSON_SCHEMA_VALID('{
      "type": "array",
      "items": {
        "type": "object",
        "required": ["id", "name", "weekdays", "startTime", "endTime", "breakMinutes", "nightBreakMinutes", "active"],
        "additionalProperties": false,
        "properties": {
          "id":                {"type": "integer", "minimum": 1},
          "name":              {"type": ["string", "null"], "maxLength": 60},
          "weekdays":          {"type": "integer", "minimum": 1, "maximum": 127},
          "startTime":         {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"},
          "endTime":           {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"},
          "breakMinutes":      {"type": "integer", "minimum": 0, "maximum": 1440},
          "nightBreakMinutes": {"type": ["integer", "null"], "minimum": 0, "maximum": 1440},
          "active":            {"type": "boolean"}
        }
      }
    }', templates));

CREATE TABLE work_rules (
  id               BIGINT        AUTO_INCREMENT PRIMARY KEY,
  rule_code        VARCHAR(40)   NOT NULL,
  prefecture_code  CHAR(2)       NULL,
  effective_from   DATE          NOT NULL,
  effective_to     DATE          NULL,          -- exclusive
  year             SMALLINT      NULL,
  limit_minutes    INT           NULL,
  rate_pct         SMALLINT      NULL,
  amount_yen       INT           NULL,
  applies_to       VARCHAR(12)   NULL,
  label            VARCHAR(200)  NULL,
  source_url       VARCHAR(500)  NOT NULL,
  verified_on      DATE          NULL,
  verification     VARCHAR(12)   NOT NULL,
  note             VARCHAR(500)  NULL,
  created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  -- One row per code, prefecture and start date. COALESCE: in a unique key MySQL takes two NULLs as different, so the
  -- rows without a prefecture would never clash.
  UNIQUE KEY uq_wru (rule_code, (COALESCE(prefecture_code, '')), effective_from),
  KEY idx_wru_pref (prefecture_code, effective_from),
  CONSTRAINT ck_wru_status CHECK (verification IN ('VERIFIED', 'UNVERIFIED')
      AND (verification = 'UNVERIFIED' OR verified_on IS NOT NULL)),
  CONSTRAINT ck_wru_range  CHECK (effective_to IS NULL OR effective_to > effective_from),
  CONSTRAINT ck_wru_values CHECK ((rate_pct IS NULL OR rate_pct BETWEEN 0 AND 1000)
      AND (amount_yen IS NULL OR amount_yen >= 0) AND (limit_minutes IS NULL OR limit_minutes >= 0)
      AND (year IS NULL OR year BETWEEN 2000 AND 2100)),
  CONSTRAINT ck_wru_shape  CHECK (CASE
      WHEN rule_code = 'MIN_WAGE' THEN prefecture_code IS NOT NULL AND amount_yen IS NOT NULL
          AND amount_yen BETWEEN 1 AND 10000 AND effective_to IS NULL AND limit_minutes IS NULL AND rate_pct IS NULL
          AND applies_to IS NULL AND label IS NULL
      WHEN applies_to IS NOT NULL THEN applies_to IN ('ALL', 'STUDENT') AND prefecture_code IS NULL
          AND label IS NOT NULL AND year IS NOT NULL AND amount_yen IS NOT NULL AND limit_minutes IS NULL
          AND rate_pct IS NULL AND effective_from = MAKEDATE(year, 1) AND effective_to IS NOT NULL
          AND effective_to = MAKEDATE(year + 1, 1)
      ELSE prefecture_code IS NULL AND label IS NULL AND year IS NULL END = 1),
  CONSTRAINT fk_wru_pref FOREIGN KEY (prefecture_code) REFERENCES prefectures(code)
) ENGINE=InnoDB AUTO_INCREMENT=1001;

-- ---------------------------------------------------------------- 1. the member's book

-- The lists are built with GROUP_CONCAT … ORDER BY (JSON_ARRAYAGG has no ORDER BY). Should the limit ever cut a list,
-- CAST(… AS JSON) fails and the migration stops: nothing is lost silently.
SET SESSION group_concat_max_len = 1073741824;

-- notified_at is UTC like every DATETIME the application writes.
INSERT INTO work_books (user_id, alerts_enabled, last_alert_on, tax_settings, vacations, alert_marks, last_item_id,
                        updated_at)
SELECT u.id, COALESCE(s.alerts_enabled, TRUE), s.last_alert_on, s.tax_settings, v.items, m.items,
       GREATEST(COALESCE(v.last_id, 0), COALESCE(t.last_id, 0), COALESCE(sh.last_id, 0)),
       COALESCE(s.updated_at, CURRENT_TIMESTAMP)
FROM users u
LEFT JOIN work_member_settings s ON s.user_id = u.id
LEFT JOIN (
    SELECT user_id, MAX(id) AS last_id,
           CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT(
                   'id', id,
                   'name', name,
                   'startDate', DATE_FORMAT(start_date, '%Y-%m-%d'),
                   'endDate', DATE_FORMAT(end_date, '%Y-%m-%d'),
                   'note', note)
               ORDER BY start_date, id SEPARATOR ','), ']') AS JSON) AS items
    FROM work_vacations GROUP BY user_id
) v ON v.user_id = u.id
LEFT JOIN (
    SELECT user_id,
           CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT(
                   'kind', kind,
                   'periodStart', DATE_FORMAT(period_start, '%Y-%m-%d'),
                   'severity', severity,
                   'notifiedAt', DATE_FORMAT(notified_at, '%Y-%m-%dT%H:%i:%sZ'))
               ORDER BY period_start, kind SEPARATOR ','), ']') AS JSON) AS items
    FROM work_alert_marks GROUP BY user_id
) m ON m.user_id = u.id
LEFT JOIN (SELECT user_id, MAX(id) AS last_id FROM work_shift_templates GROUP BY user_id) t ON t.user_id = u.id
LEFT JOIN (SELECT user_id, MAX(template_id) AS last_id FROM work_shifts WHERE template_id IS NOT NULL
           GROUP BY user_id) sh ON sh.user_id = u.id
WHERE u.status <> 'DELETED'
  AND (s.user_id IS NOT NULL OR v.user_id IS NOT NULL OR m.user_id IS NOT NULL OR t.user_id IS NOT NULL
       OR sh.user_id IS NOT NULL);

-- ---------------------------------------------------------------- 2. the templates of a place

UPDATE work_places p
JOIN (
    SELECT work_place_id,
           CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT(
                   'id', id,
                   'name', name,
                   'weekdays', weekdays,
                   'startTime', TIME_FORMAT(start_time, '%H:%i'),
                   'endTime', TIME_FORMAT(end_time, '%H:%i'),
                   'breakMinutes', break_minutes,
                   'nightBreakMinutes', night_break_minutes,
                   'active', IF(active, CAST('true' AS JSON), CAST('false' AS JSON)))
               ORDER BY id SEPARATOR ','), ']') AS JSON) AS items
    FROM work_shift_templates GROUP BY work_place_id
) x ON x.work_place_id = p.id
SET p.templates = x.items, p.updated_at = p.updated_at;

SET SESSION group_concat_max_len = DEFAULT;

-- ---------------------------------------------------------------- 3. the figures

INSERT INTO work_rules (rule_code, effective_from, effective_to, limit_minutes, rate_pct, amount_yen, source_url,
                        verified_on, verification, note)
SELECT rule_code, effective_from, effective_to, limit_minutes, rate_pct, amount_yen, source_url, verified_on,
       verification, note
FROM work_rule_versions ORDER BY id;

INSERT INTO work_rules (rule_code, prefecture_code, effective_from, year, amount_yen, source_url, verified_on,
                        verification, note, created_at, updated_at)
SELECT 'MIN_WAGE', prefecture_code, effective_from, fiscal_year, hourly_yen, source_url, verified_on, verification,
       note, created_at, updated_at
FROM work_min_wages ORDER BY id;

INSERT INTO work_rules (rule_code, effective_from, effective_to, year, amount_yen, applies_to, label, source_url,
                        verified_on, verification, note, created_at, updated_at)
SELECT code, MAKEDATE(tax_year, 1), MAKEDATE(tax_year + 1, 1), tax_year, amount_yen, applies_to, label, source_url,
       verified_on, verification, note, created_at, updated_at
FROM work_income_thresholds ORDER BY id;
