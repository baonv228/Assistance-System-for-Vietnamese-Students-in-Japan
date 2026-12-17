-- "Sổ làm thêm" Phase 1b, 2 and 3 (feature/work; design docs/contribution/so-lam-them-thiet-ke.md, contract
-- docs/contribution/so-lam-them-hop-dong-phase-2-3.md): wages by effective date, night break minutes, estimated income,
-- minimum wages, shift templates, pay records (actual vs estimated), reference income thresholds, reminders through
-- the notification bell and a personal calendar link. Version 33: V32 is Phase 1 of the module.
-- Privacy as in V32: only the member who owns a row reads or changes it (every statement scoped by user_id); no staff
-- API, log or notification shows hours or money. "Xóa tài khoản" deletes the member's rows of every table below that
-- has a user_id (ProfileService.deleteAccount). work_min_wages, work_income_thresholds and work_rule_versions are
-- shared regulatory data that only Admins change (Phase 3 page /admin/work-rules), each row with its source, effective
-- date and the date someone checked it; the verified figures are seeded by V34.

-- Values of the Phase 2 rules: a percentage (NIGHT_PREMIUM, OVERTIME_PREMIUM) or an amount of yen (COMMUTE_NONTAX).
ALTER TABLE work_rule_versions
  ADD COLUMN rate_pct   SMALLINT NULL AFTER limit_minutes,
  ADD COLUMN amount_yen INT      NULL AFTER rate_pct,
  ADD CONSTRAINT ck_wrv_values CHECK ((rate_pct IS NULL OR rate_pct BETWEEN 0 AND 1000)
      AND (amount_yen IS NULL OR amount_yen >= 0) AND (limit_minutes IS NULL OR limit_minutes >= 0));

-- Checked on 2026-12-15/16 (e-Gov law text, 国税庁 タックスアンサー No.2582); rows start at 2000-01-01 like V32's.
-- Exactly the last four rows of feature/work/rules/RuleBook.defaults().
INSERT INTO work_rule_versions
  (rule_code, effective_from, effective_to, limit_minutes, rate_pct, amount_yen, source_url, verified_on, verification, note)
VALUES
  ('LABOR_WEEK', '2000-01-01', NULL, 2400, NULL, NULL,
   'https://laws.e-gov.go.jp/law/322AC0000000049', '2026-12-15', 'VERIFIED',
   '労働基準法 第32条, 第38条: 40 giờ một tuần, giờ ở mọi nơi làm được cộng lại. Sổ tính tuần từ thứ Hai đến Chủ nhật; nơi làm có thể tính tuần bắt đầu từ ngày khác.'),
  ('NIGHT_PREMIUM', '2000-01-01', NULL, NULL, 25, NULL,
   'https://laws.e-gov.go.jp/law/322AC0000000049', '2026-12-15', 'VERIFIED',
   '労働基準法 第37条第4項: làm từ 22:00 đến 5:00 được trả thêm ít nhất 25%.'),
  ('OVERTIME_PREMIUM', '2000-01-01', NULL, NULL, 25, NULL,
   'https://laws.e-gov.go.jp/law/322AC0000000049', '2026-12-15', 'VERIFIED',
   '労働基準法 第37条第1項: giờ làm vượt giờ chuẩn được trả thêm ít nhất 25% (quá 60 giờ một tháng: 50%, sổ không tính phần này).'),
  ('COMMUTE_NONTAX', '2000-01-01', NULL, NULL, NULL, 150000,
   'https://www.nta.go.jp/taxes/shiraberu/taxanswer/gensen/2582.htm', '2026-12-15', 'VERIFIED',
   'Tiền đi lại bằng phương tiện công cộng không tính vào thu nhập chịu thuế đến 150.000 yên một tháng (国税庁 タックスアンサー No.2582).');

-- Night break (BR-W10, D-10): break minutes inside 22:00–5:00, as the member said; NULL = not said (the estimate then
-- puts the break outside the night window and says so). template_id: the shift template it was made from (no foreign
-- key, like copied_from_id: deleting the template changes nothing here).
ALTER TABLE work_shifts
  ADD COLUMN planned_night_break_minutes SMALLINT NULL AFTER planned_break_minutes,
  ADD COLUMN actual_night_break_minutes  SMALLINT NULL AFTER actual_break_minutes,
  ADD COLUMN template_id                 BIGINT   NULL AFTER copied_from_id,
  ADD CONSTRAINT ck_ws_night CHECK (
      (planned_night_break_minutes IS NULL OR planned_night_break_minutes BETWEEN 0 AND planned_break_minutes)
      AND (actual_night_break_minutes IS NULL
           OR (actual_break_minutes IS NOT NULL AND actual_night_break_minutes BETWEEN 0 AND actual_break_minutes)));

-- What a place pays from a date on (BR-W19, D-09 option B): a shift is paid at the version in force on its start date,
-- so a raise from November leaves October as it was; fixing a typo in a version changes the shifts of that version only.
-- effective_from 2000-01-01 = "từ đầu" (before any shift). night_premium_pct: what the contract pays for 22:00–5:00.
CREATE TABLE work_place_wages (
  id                     BIGINT    AUTO_INCREMENT PRIMARY KEY,
  user_id                BIGINT    NOT NULL,
  work_place_id          BIGINT    NOT NULL,
  effective_from         DATE      NOT NULL,
  hourly_wage_yen        INT       NOT NULL,
  night_premium_pct      SMALLINT  NOT NULL DEFAULT 25,
  transport_yen_per_day  INT       NOT NULL DEFAULT 0,
  created_at             DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at             DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wpw_place_from (work_place_id, effective_from),
  KEY idx_wpw_user (user_id, work_place_id),
  CONSTRAINT ck_wpw_values CHECK (hourly_wage_yen BETWEEN 1 AND 100000 AND night_premium_pct BETWEEN 0 AND 100
      AND transport_yen_per_day BETWEEN 0 AND 100000),
  CONSTRAINT fk_wpw_place FOREIGN KEY (work_place_id, user_id) REFERENCES work_places (id, user_id) ON DELETE CASCADE,
  CONSTRAINT fk_wpw_user  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- "Ca mẫu định kỳ": a shift repeating on some weekdays (bit 0 = Monday … bit 6 = Sunday); end_time ≤ start_time = the
-- next date. Applying templates to a date range makes ordinary PLANNED shifts (work_shifts.template_id).
CREATE TABLE work_shift_templates (
  id                   BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id              BIGINT       NOT NULL,
  work_place_id        BIGINT       NOT NULL,
  name                 VARCHAR(60)  NULL,
  weekdays             TINYINT      NOT NULL,
  start_time           TIME         NOT NULL,
  end_time             TIME         NOT NULL,
  break_minutes        SMALLINT     NOT NULL DEFAULT 0,
  night_break_minutes  SMALLINT     NULL,
  active               BOOLEAN      NOT NULL DEFAULT TRUE,
  created_at           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_wst_user (user_id, work_place_id),
  CONSTRAINT ck_wst_values CHECK (weekdays BETWEEN 1 AND 127 AND break_minutes >= 0
      AND (night_break_minutes IS NULL OR night_break_minutes BETWEEN 0 AND break_minutes)),
  CONSTRAINT fk_wst_place FOREIGN KEY (work_place_id, user_id) REFERENCES work_places (id, user_id) ON DELETE CASCADE,
  CONSTRAINT fk_wst_user  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- What a place actually paid for a month of work, typed by the member from the pay slip (Phase 3, D-27):
-- work_month = first date of the month the pay covers; gross_yen = 総支給額 (before deductions); transport_yen = the
-- commuting allowance inside it (optional); net_yen = 差引支給額 (optional, never computed by the application).
CREATE TABLE work_pay_records (
  id             BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id        BIGINT       NOT NULL,
  work_place_id  BIGINT       NOT NULL,
  work_month     DATE         NOT NULL,
  gross_yen      INT          NOT NULL,
  transport_yen  INT          NULL,
  net_yen        INT          NULL,
  note           VARCHAR(200) NULL,
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wpr_place_month (work_place_id, work_month),
  KEY idx_wpr_user (user_id, work_month),
  CONSTRAINT ck_wpr_values CHECK (DAY(work_month) = 1 AND gross_yen BETWEEN 0 AND 10000000
      AND (transport_yen IS NULL OR transport_yen BETWEEN 0 AND gross_yen)
      AND (net_yen IS NULL OR net_yen BETWEEN 0 AND gross_yen)),
  CONSTRAINT fk_wpr_place FOREIGN KEY (work_place_id, user_id) REFERENCES work_places (id, user_id) ON DELETE CASCADE,
  CONSTRAINT fk_wpr_user  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- The member's settings of the module (no row = defaults): reminders on the bell (Phase 1b, D-24, on by default) and
-- the private calendar link (Phase 3, D-25: SHA-256 of the token, never the token; NULL = no link).
CREATE TABLE work_member_settings (
  user_id              BIGINT    PRIMARY KEY,
  alerts_enabled       BOOLEAN   NOT NULL DEFAULT TRUE,
  last_alert_on        DATE      NULL,
  calendar_token_hash  CHAR(64)  NULL,
  calendar_created_at  DATETIME  NULL,
  calendar_used_at     DATETIME  NULL,
  updated_at           DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wms_calendar (calendar_token_hash),
  CONSTRAINT fk_wms_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- What the daily reminder already told a member (BR-W23): LIMIT = a Monday–Sunday week holding the end of a 7-date
-- window whose forecast passes a limit (period_start = that Monday); PENDING = the start date of the newest shift
-- waiting for confirmation. One row is never told twice; rows older than 60 days are deleted by the job.
CREATE TABLE work_alert_marks (
  user_id       BIGINT       NOT NULL,
  kind          VARCHAR(12)  NOT NULL,
  period_start  DATE         NOT NULL,
  severity      VARCHAR(16)  NOT NULL,
  notified_at   DATETIME     NOT NULL,
  PRIMARY KEY (user_id, kind, period_start),
  CONSTRAINT ck_wam_kind CHECK (kind IN ('LIMIT', 'PENDING')),
  CONSTRAINT fk_wam_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- Regional minimum wages (地域別最低賃金, REG-MW-01, BR-W12): a row applies from effective_from until the next row of
-- the prefecture. Only VERIFIED rows make a warning. Seeded by V34; Admins add later revisions.
CREATE TABLE work_min_wages (
  id               BIGINT        AUTO_INCREMENT PRIMARY KEY,
  prefecture_code  CHAR(2)       NOT NULL,
  effective_from   DATE          NOT NULL,
  hourly_yen       INT           NOT NULL,
  fiscal_year      SMALLINT      NULL,
  source_url       VARCHAR(500)  NOT NULL,
  verified_on      DATE          NULL,
  verification     VARCHAR(12)   NOT NULL,
  note             VARCHAR(500)  NULL,
  created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wmw (prefecture_code, effective_from),
  CONSTRAINT ck_wmw_values CHECK (hourly_yen BETWEEN 1 AND 10000 AND verification IN ('VERIFIED', 'UNVERIFIED')
      AND (verification = 'UNVERIFIED' OR verified_on IS NOT NULL)),
  CONSTRAINT fk_wmw_pref FOREIGN KEY (prefecture_code) REFERENCES prefectures(code)
) ENGINE=InnoDB;

-- Reference yearly income figures (Phase 3, BR-W13, D-26), e.g. the salary up to which no income tax arises for a
-- salary-only resident. A reference for the member to compare with, never a statement about their own tax; never
-- "miễn thuế" (REG-TAX-03). applies_to STUDENT = only with 勤労学生控除. Seeded by V34; Admins add later years.
CREATE TABLE work_income_thresholds (
  id            BIGINT        AUTO_INCREMENT PRIMARY KEY,
  code          VARCHAR(40)   NOT NULL,
  tax_year      SMALLINT      NOT NULL,
  amount_yen    INT           NOT NULL,
  applies_to    VARCHAR(12)   NOT NULL DEFAULT 'ALL',
  label         VARCHAR(200)  NOT NULL,
  source_url    VARCHAR(500)  NOT NULL,
  verified_on   DATE          NULL,
  verification  VARCHAR(12)   NOT NULL,
  note          VARCHAR(500)  NULL,
  created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wit (code, tax_year),
  CONSTRAINT ck_wit_values CHECK (amount_yen >= 0 AND tax_year BETWEEN 2000 AND 2100
      AND applies_to IN ('ALL', 'STUDENT') AND verification IN ('VERIFIED', 'UNVERIFIED')
      AND (verification = 'UNVERIFIED' OR verified_on IS NOT NULL))
) ENGINE=InnoDB;
