# Sổ làm thêm — Implementation contract (Phase 1)

> **Storage since V48 / V59 (29/12/2026, database slimming K11; the user approved D-01…D-30):** `work_member_settings`,
> `work_vacations` and `work_alert_marks` are columns of `work_books`; `work_shift_templates` is `work_places.templates`;
> `work_rule_versions`, `work_min_wages` and `work_income_thresholds` are `work_rules`. The API is unchanged. Where this
> file names an old table, read the new place (`docs/database/database-design.md`, section 15).

Companion of `docs/contribution/so-lam-them-thiet-ke.md` (the design, sections 1–20; read §5, §6, §8, §9, §10, §11, §12,
§13 at least). This file is binding for every agent: where the two differ, **this file wins**. The design's
recommended options D-01…D-16 are applied as written there. Phase 2/3 (wages, income, minimum wage, tax, templates,
notifications) are NOT built.

## 0. Ground rules (every agent)

1. Work **only inside your own workspace folder** (given in your task). Never write to the real repository
   `C:\Users\A\Desktop\Fall2026\SEP490\Assistance-System-for-Vietnamese-Students-in-Japan` (you may read it). Never run
   git commands that change anything there. In your workspace, `git status` / `git diff` against the baseline commit
   show your changes; do not commit.
2. Touch only the files you own (§2). If you need a change in a file you do not own, say so in your report; do not
   make it.
3. Never connect to the shared server database 103.140.249.78, never run the app against it, never read passwords out
   of `application*.properties` (the copied files are used by Spring as they are). Tests use local MySQL databases
   only (§1).
4. No new dependencies, no paid services, no internet calls from code or tests.
5. Follow `CLAUDE.md` conventions: feature package `com.sep490.vsa.feature.work`, `ApiResponse`, `ApiException`,
   `JdbcTemplate` plain SQL, `Clock` bean (never `Instant.now()` / `LocalDate.now()` without the clock in services),
   Vietnamese UI text, English code and identifiers. Read neighbouring features before writing (named in your task).
6. Never claim something passes without running it. Report the exact command, exit code and test counts.
7. Never log hours, notes or other sheet data; no `ActivityLogService.recordLog`, no notifications, no points or xu.

## 1. Workspaces and build

- Maven (offline): `C:\Users\A\.m2\wrapper\dists\apache-maven-3.9.16\0daed3be3ebd1c706f0e69e8b07c6b73f5cc4ea3dfce72a8d0ec2e849ca2ddb0\bin\mvn.cmd`
  with `-o`. From Git Bash: `MVN="/c/Users/A/.m2/wrapper/dists/apache-maven-3.9.16/0daed3be3ebd1c706f0e69e8b07c6b73f5cc4ea3dfce72a8d0ec2e849ca2ddb0/bin/mvn.cmd"`,
  then e.g. `"$MVN" -o -q test -Dtest='com.sep490.vsa.feature.work.**.*Test' -Dsurefire.failIfNoSpecifiedTests=false`.
  Run Maven from your workspace root only. Long runs: use `run_in_background`.
- Node ≥ 20: `node --test src/test/js/` (no npm packages).
- Test database of the module: `asvsj_work_test_20261215` on localhost (created by Flyway on first run through the
  test's `spring.datasource.url`, like `feature/quest/QuestTestSupport`:
  `jdbc:mysql://localhost:3306/asvsj_work_test_20261215?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`).
  Several agents may use it at once: every test creates its own users (`work-<uuid>@test.local`) and deletes them
  afterwards; never assume the database is empty, never truncate tables.
- `src/test/resources/config/application-local.properties` already turns Flyway on and blanks every outside key.
- MySQL `max_connections` is 151: run targeted test classes, not the whole suite, unless your task says so.

## 2. File ownership

| Owner | Files |
|---|---|
| Core agent | `src/main/java/com/sep490/vsa/feature/work/calc/**`, `src/main/java/com/sep490/vsa/feature/work/rules/**` (signatures in the stubs are fixed; add classes freely, e.g. the rule implementations), tests `src/test/java/com/sep490/vsa/feature/work/calc/**`, `src/test/java/com/sep490/vsa/feature/work/rules/**` |
| Backend agent | `src/main/resources/db/migration/V32__part_time_work.sql`, every other file under `src/main/java/com/sep490/vsa/feature/work/` (root package), small edits to `common/security/PageAccess.java`, `common/web/CleanUrls.java`, `feature/user/ProfileService.java`, `feature/admin/AdminConfigService.java`, tests `src/test/java/com/sep490/vsa/feature/work/*.java` (root package) and the `/work` rows of `src/test/java/com/sep490/vsa/feature/auth/PageAccessFlowTest.java` |
| Frontend agent | `src/main/resources/static/pages/work.html`, `static/assets/js/pages/work.js`, `static/assets/js/lib/work-view.js`, `static/assets/css/work.css`, the `work` row of `TABS` in `static/assets/js/components/site-header.js`, a `work…` block in `static/assets/js/api/client.js`, test `src/test/js/work-view.test.mjs` |
| QA agent | `src/test/java/com/sep490/vsa/feature/work/qa/**`, `src/test/js/work-qa.test.mjs` |

The stubs in `calc/` and `rules/` compile and answer "nothing to warn about"; the core agent replaces their bodies.
`RuleBook`, `RuleVersion`, `Severity`, `WindowCheck`, `WorkWarning`, `Evaluation`, `WindowSummary`, `WorkContext`,
`WorkRule`, `VacationCalendar`, `ShiftSpan`, `Allocation` are final as given (core may add methods, never change or
remove one).

## 3. Time and units

- Every date the rules see is a Japan date (Asia/Tokyo, no daylight saving). The API takes and returns Japan local
  times as strings `"yyyy-MM-dd'T'HH:mm"` (e.g. `"2026-12-20T17:00"`) and dates `"yyyy-MM-dd"`. Seconds are refused.
- The database stores instants as UTC `DATETIME` (`Timestamp.from(instant)`), like the rest of the code.
- All durations are whole minutes (`int`). Never floating-point hours.
- "Now" = `clock.instant()`; today = `LocalDate.now(clock.withZone(JAPAN))`.

## 4. Database — `V32__part_time_work.sql` (backend agent)

Create exactly these (header comment in the style of V31 explaining the feature and decisions):

```sql
CREATE TABLE work_places (
  id               BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id          BIGINT       NOT NULL,
  name             VARCHAR(100) NOT NULL,
  prefecture_code  CHAR(2)      NULL,
  category         VARCHAR(30)  NOT NULL DEFAULT 'OTHER',
  color_index      TINYINT      NOT NULL DEFAULT 0,
  started_on       DATE         NULL,
  ended_on         DATE         NULL,
  archived_at      DATETIME     NULL,
  created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_wp_owner (id, user_id),
  KEY idx_wp_user (user_id, archived_at),
  CONSTRAINT ck_wp_dates    CHECK (ended_on IS NULL OR started_on IS NULL OR ended_on >= started_on),
  CONSTRAINT ck_wp_color    CHECK (color_index BETWEEN 0 AND 7),
  CONSTRAINT ck_wp_category CHECK (category IN ('KONBINI','RESTAURANT','RETAIL','FACTORY','WAREHOUSE','HOTEL',
      'CLEANING','DELIVERY','OFFICE','TEACHING','INTERPRETING','OTHER',
      'HOST_BAR','PACHINKO_MAHJONG','GAME_ARCADE','NIGHTCLUB','ADULT')),
  CONSTRAINT fk_wp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_wp_pref FOREIGN KEY (prefecture_code) REFERENCES prefectures(code)
) ENGINE=InnoDB;

CREATE TABLE work_shifts (
  id                     BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id                BIGINT       NOT NULL,
  work_place_id          BIGINT       NOT NULL,
  status                 VARCHAR(12)  NOT NULL DEFAULT 'PLANNED',
  planned_start_at       DATETIME     NOT NULL,
  planned_end_at         DATETIME     NOT NULL,
  planned_break_minutes  SMALLINT     NOT NULL DEFAULT 0,
  actual_start_at        DATETIME     NULL,
  actual_end_at          DATETIME     NULL,
  actual_break_minutes   SMALLINT     NULL,
  start_at DATETIME AS (IF(status = 'COMPLETED', actual_start_at, planned_start_at)) STORED,
  end_at   DATETIME AS (IF(status = 'COMPLETED', actual_end_at,   planned_end_at))   STORED,
  note                   VARCHAR(200) NULL,
  copied_from_id         BIGINT       NULL,
  confirmed_at           DATETIME     NULL,
  cancelled_at           DATETIME     NULL,
  created_at             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_ws_user_start (user_id, start_at),
  KEY idx_ws_place (work_place_id, user_id),
  CONSTRAINT ck_ws_status  CHECK (status IN ('PLANNED','COMPLETED','CANCELLED')),
  CONSTRAINT ck_ws_planned CHECK (planned_end_at > planned_start_at AND planned_break_minutes >= 0
      AND TIMESTAMPDIFF(MINUTE, planned_start_at, planned_end_at) <= 1440),
  CONSTRAINT ck_ws_actual  CHECK ((actual_start_at IS NULL AND actual_end_at IS NULL AND actual_break_minutes IS NULL)
      OR (actual_start_at IS NOT NULL AND actual_end_at IS NOT NULL AND actual_break_minutes IS NOT NULL
          AND actual_end_at > actual_start_at AND actual_break_minutes >= 0
          AND TIMESTAMPDIFF(MINUTE, actual_start_at, actual_end_at) <= 1440)),
  CONSTRAINT ck_ws_done    CHECK (status <> 'COMPLETED' OR actual_start_at IS NOT NULL),
  CONSTRAINT fk_ws_place FOREIGN KEY (work_place_id, user_id) REFERENCES work_places (id, user_id) ON DELETE CASCADE,
  CONSTRAINT fk_ws_user  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE work_vacations (
  id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT       NOT NULL,
  name        VARCHAR(60)  NOT NULL,
  start_date  DATE         NOT NULL,
  end_date    DATE         NOT NULL,
  note        VARCHAR(200) NULL,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_wv_user (user_id, start_date),
  CONSTRAINT ck_wv_dates CHECK (end_date >= start_date AND DATEDIFF(end_date, start_date) < 120),
  CONSTRAINT fk_wv_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE work_rule_versions (
  id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
  rule_code       VARCHAR(40)  NOT NULL,
  effective_from  DATE         NOT NULL,
  effective_to    DATE         NULL,          -- exclusive
  limit_minutes   INT          NULL,
  source_url      VARCHAR(500) NOT NULL,
  verified_on     DATE         NULL,
  verification    VARCHAR(12)  NOT NULL,
  note            VARCHAR(500) NULL,
  UNIQUE KEY uq_wrv (rule_code, effective_from),
  CONSTRAINT ck_wrv_status CHECK (verification IN ('VERIFIED','UNVERIFIED')),
  CONSTRAINT ck_wrv_range  CHECK (effective_to IS NULL OR effective_to > effective_from)
) ENGINE=InnoDB;
```

Seed `work_rule_versions` with exactly the six rows of `RuleBook.defaults()` (same codes, dates, limits, URLs, notes),
and `INSERT INTO system_settings (setting_key, setting_value) VALUES ('work_warn_minutes', '1440')`. A test must
compare the seeded rows with `RuleBook.defaults()`. If MySQL refuses a part of this DDL, change the least possible,
say why in the report and keep the ownership guarantee (a shift can never point at another member's place).

## 5. Core behaviour (core agent) — beyond the Javadoc of the stubs

- **ShiftMinutes.perDay SPLIT**: parts by Japan date; break shared in proportion to part lengths with largest
  remainder (ties → earlier date). Example: 22:00–06:00, break 60: parts 120 / 360 → break 15 / 45 → 105 / 315.
  A shift 08:00–00:00 has one part (the 00:00 end does not touch the next date).
- **DayTotals.of**: ACTUAL → actual[], PLANNED and PENDING → planned[], PENDING also → pending[]; vacation[] from the
  calendar.
- **TERM_WEEK** (`TermWeekLimitRule`): for each window end e in [from, to] with a TERM_WEEK version on e: term minutes
  = sum over dates of [e − 6, e] that are **not** vacation dates; skip windows with no term date. Forecast f, actual a,
  limit L, warn W = ctx.warnMinutes. Level: f < W → none; W ≤ f < L → WARNING; f = L → LIMIT_REACHED; f > L →
  LIMIT_EXCEEDED. Same scale for actualSeverity with a. includesUnconfirmed = pending minutes on term dates in the
  window > 0. If W ≥ L, WARNING never fires.
- **VACATION_DAY**: for each vacation date d in [from, to]: f = forecast(d); f = L → LIMIT_REACHED; f > L →
  LIMIT_EXCEEDED; below L nothing (no WARNING level for dates).
- **MIXED_WINDOW** (INFO, UNVERIFIED): window [e − 6, e] holding at least one term date and one vacation date, where
  the forecast of **all** its dates > TERM_WEEK limit but the term minutes ≤ limit. Message: "7 ngày {range} có cả
  ngày học và ngày nghỉ dài, tổng cộng {x}. Quy định không nói rõ cách tính trường hợp này; hãy hỏi nhà trường."
- **LABOR_DAY** (INFO): computed with START_DAY only (labour practice); date d in [from, to] with forecast > 480
  (LABOR_DAY limit), except dates that already have a VACATION_DAY check. Message: "Ngày {dd/MM} bạn làm {x} ở tất
  cả nơi làm cộng lại, quá 8 giờ/ngày giờ chuẩn của Luật Lao động; phần vượt có thể được tính là làm thêm giờ."
- **LABOR_BREAK** (INFO, per shift whose start date is in [from, to]): worked > 480 and break < 60, or worked > 360
  and break < 45. Message: "Ca {dd/MM HH:mm} làm {x} nhưng chỉ nghỉ {n} phút; Luật Lao động yêu cầu nghỉ ít nhất 45
  phút khi làm quá 6 giờ, 60 phút khi quá 8 giờ." (Only reported once per shift whatever the allocation.)
- **Merging allocations**: run each rule with SPLIT totals and START_DAY totals; per key keep the higher severity
  (tie: higher forecast); allocationSensitive = the two severities differ (a key present in only one counts as the
  other being NORMAL).
- **Grouping into warnings**: TERM_WEEK, VACATION_DAY and MIXED_WINDOW checks with consecutive last dates (no gap of a
  date) and the same severity form one warning with the numbers and dates of its highest-forecast check,
  windowCount = group size, includesUnconfirmed / allocationSensitive = any in the group. LABOR_DAY and LABOR_BREAK
  are not grouped. Sort: severity desc, then from asc, then code.
- **Messages** (Vietnamese, use WorkFormat; "dự kiến" when severity comes from forecast and actualSeverity is lower,
  "đã ghi nhận" when the actual minutes alone reach the same level):
  - TERM_WEEK_WARNING: "Tổng giờ {dự kiến|đã ghi nhận} của 7 ngày {range} là {x}, sắp đạt giới hạn {L}."
  - TERM_WEEK_REACHED: "Tổng giờ {…} của 7 ngày {range} đạt đúng giới hạn {L}."
  - TERM_WEEK_EXCEEDED: "Tổng giờ {…} của 7 ngày {range} là {x}, vượt {e} so với giới hạn {L}."
  - VACATION_DAY_REACHED: "Ngày {dd/MM} (kỳ nghỉ dài): tổng giờ {…} đạt đúng giới hạn {L}/ngày."
  - VACATION_DAY_EXCEEDED: "Ngày {dd/MM} (kỳ nghỉ dài): tổng giờ {…} là {x}, vượt {e} so với giới hạn {L}/ngày."
  - With "đã ghi nhận" wording, {x} and {e} come from the actual minutes; the warning's number fields always carry
    the forecast (core decision, accepted).
  - Added in implementation (accepted): `WorkRule.allocations()` (LABOR_DAY and LABOR_BREAK run on START_DAY only);
    `worst()` also returns NORMAL windows (null only when no rule applies); `prohibitedWorkplace` never returns null;
    `WorkFormat.DASH`, `WorkFormat.time(LocalDateTime)`; simulated shifts use id 0.
  - windowCount > 1 adds " ({n} khoảng 7 ngày liên tiếp ở mức này.)" / " ({n} ngày liên tiếp ở mức này.)".
  - TERM_WEEK basisNote: "Cách tính thận trọng: xét mọi 7 ngày liên tiếp."; allocationSensitive adds
    " Kết quả phụ thuộc cách tính ca qua nửa đêm."
  - None may contain a phrase of `WorkWarnings.FORBIDDEN_PHRASES` (test it).
- **worst / termWindow / vacationDay / capacity**: see Javadoc. `termWindow`'s plannedMinutes = forecast − actual.
- Performance: one evaluation of 400 dates with 2,000 shifts under 50 ms on a laptop (test with a generous bound).

## 6. Backend behaviour (backend agent)

Services use `MemberGuard` (feature/quest) for every call: `member(me)` on reads, `lockMember(me)` first in every
write transaction (`@Transactional(isolation = READ_COMMITTED)`), so writes of one member run one at a time (BR-W22).
Reads `@Transactional(readOnly = true)`. Never read a user id from a request body. Every SQL on `work_*` has
`user_id = ?`. Another member's id answers exactly like a missing id (404).

Feature flag `app.work.enabled` (default true via `@Value("${app.work.enabled:true}")`): when false every endpoint
answers 404 "Sổ làm thêm đang tạm tắt." (code WMSG-00).

Context loading: for an evaluation of [from, to], load non-cancelled shifts with `start_at < (to + 9 days) 00:00 JST`
and `end_at > (from − 8 days) 00:00 JST`, vacations overlapping that range, rule versions (`work_rule_versions`, read
each request), `warnMinutes = SystemSettings.getInt("work_warn_minutes", 1440)`. ShiftSpan kind: COMPLETED → ACTUAL;
PLANNED with planned_end_at ≤ now → PENDING; else PLANNED.

**Places** (FR-01, BR-W14, BR-W18): `WorkCategory` enum with codes of §4, Vietnamese labels (below) and `prohibited`.
Limits: ≤ 10 places not archived (counting the new one), ≤ 30 in all; name trimmed, 1–100 characters; colorIndex 0–7;
prefectureCode null or one of `prefectures.code`; endedOn ≥ startedOn. Creating or changing to a prohibited category
needs confirmation: 409 WMSG-05 with `warnings: [prohibitedWorkplace]` and `confirmToken = sha256("PROHIBITED_WORKPLACE|"
+ category)` until the request carries that token. Archive / unarchive (unarchive respects the 10 limit). Delete: if
the place has shifts and `confirm` is not true → 409 WMSG-10 with `shiftCount`; else delete place (shifts go by FK
cascade), answer `deletedShifts`.

Category labels: KONBINI "Cửa hàng tiện lợi (konbini)", RESTAURANT "Nhà hàng, quán ăn", RETAIL "Siêu thị, cửa hàng
bán lẻ", FACTORY "Nhà máy, chế biến thực phẩm", WAREHOUSE "Kho, phân loại hàng", HOTEL "Khách sạn", CLEANING "Vệ
sinh, dọn dẹp", DELIVERY "Giao hàng", OFFICE "Văn phòng", TEACHING "Dạy học, gia sư", INTERPRETING "Phiên dịch, biên
dịch", OTHER "Khác"; prohibited group ("Có thể là cơ sở bị cấm"): HOST_BAR "Quán có tiếp viên, host/hostess, bar
tiếp khách", PACHINKO_MAHJONG "Pachinko, slot, mạt chược", GAME_ARCADE "Trung tâm trò chơi điện tử (game center)",
NIGHTCLUB "Câu lạc bộ đêm phục vụ rượu sau 0 giờ", ADULT "Dịch vụ người lớn (風俗)".

**Shifts** (FR-02/03/09, BR-W02/W07/W08/W09/W18):
- Validation (all problems at once, 400 with `fields`): `workPlaceId` required (the member's, else 404 WMSG-01; an
  archived place → field `workPlaceId` "Nơi làm này đã lưu trữ." for new shifts or a place change); `start`, `end`
  required, format `yyyy-MM-ddTHH:mm` ("Giờ không hợp lệ."), end > start ("Giờ ra phải sau giờ vào."), ≤ 1440 min
  ("Một ca dài tối đa 24 giờ."); `breakMinutes` integer 0 ≤ b < duration ("Thời gian nghỉ phải ngắn hơn ca."),
  default 0; note ≤ 200 after trim (empty → null); start date within [today − 3 years, today + 1 year] (WMSG-07 field
  `start`); ≤ 6 non-cancelled shifts starting on one Japan date (WMSG-07, message "Một ngày có tối đa 6 ca.").
- Overlap (BR-W08): another non-cancelled shift of the member with `start_at < newEnd AND end_at > newStart`
  (excluding itself) → 409 WMSG-04 "Ca này trùng giờ với ca ở {placeName} {dd/MM HH:mm–HH:mm}." data
  `{code, conflictShiftId}`. Checked under the users-row lock.
- Confirmation (BR-W07): evaluate before and after the change over [minDate, maxDate + 6] where min/max are the Japan
  dates touched (start date − 0 … end date) by the old and new versions; if
  `WorkRuleEngine.needsConfirmation(before, after)` and the request's `confirmToken` ≠
  `WorkRuleEngine.confirmToken(after)` → 409 WMSG-05, message = message of the first LIMIT_EXCEEDED warning + " Bạn vẫn
  muốn lưu?" (deleting a vacation: " Bạn vẫn muốn xóa kỳ nghỉ này?"), data `{code, warnings (after, ≥ WARNING, of the
  range), confirmToken}`; nothing written. Decreasing
  operations (cancel, delete, shorter) never need it.
- Create: `completed: true` makes a COMPLETED shift with actual = planned = given (end must be ≤ now + 5 min, else
  field `end` "Ca chưa kết thúc thì chưa thể ghi là đã làm."); otherwise PLANNED (shows as PENDING if already ended).
- Update: PLANNED → planned fields (+ place); COMPLETED → actual fields (+ place, note); CANCELLED → 409 WMSG-06.
  Unchanged → `changed: false`, nothing written.
- Confirm: only PLANNED (else 409 WMSG-06); body fields optional (missing = planned value, "Đúng như lịch"); actual end
  ≤ now + 5 min (field `end`); same validation, overlap and confirmation as an update; sets COMPLETED, actual_*,
  confirmed_at.
- Cancel: only PLANNED (else 409 WMSG-06); sets CANCELLED, cancelled_at. Delete: any status, hard delete.
- State: PLANNED + planned_end_at ≤ now → `PENDING_CONFIRMATION`; else the status.

**Vacations** (FR-08): name 1–60 (trim), start ≤ end, end − start < 120 days ("Kỳ nghỉ dài tối đa 120 ngày."),
dates within [today − 3 years, today + 1 year], note ≤ 200; overlapping another of the member's vacations → 409
WMSG-09 "Kỳ nghỉ này trùng với kỳ nghỉ “{name}” ({range})."; create/update/delete go through the same confirmation as
shifts over [min(old,new start), max(old,new end) + 6].

**Check** (FR-07, BR-W21): `POST /shifts/check` validates like a create (400 on bad fields, 404 on a foreign place),
read-only transaction, no lock, writes nothing anywhere. Overlap is reported in `blocking`, not as an error.

**Copy week** (FR-10, D-08): `weekStart` must be a Monday (else 400 field `weekStart` "Hãy chọn thứ Hai đầu tuần.").
Source = non-cancelled shifts whose counted start date is in [weekStart − 7, weekStart − 1]; each item copies counted
start/end/break + 7 days, same place. Item status: `EXISTS` (a non-cancelled shift with the same place, start and end
exists), else `OVERLAP` (with `conflictShiftId`), else `PLACE_INACTIVE` (archived, or endedOn before the new date),
else `LIMIT` (would exceed 6 a day or the date window), else `OK`. `previewToken` = sha256 over the sorted source
items (id|start|end|break|placeId|status) and the ids + start/end of the member's shifts in the target week.
APPLY: token mismatch → 409 WMSG-08; any selected id not OK now → 409 WMSG-08; selection empty → 400 field
`sourceShiftIds`; confirmation as above over every window ending weekStart … weekStart + 13 (a copy crossing
midnight can end on weekStart + 7; QA finding F1); creates all selected as PLANNED with `copied_from_id`, in one
transaction (all or nothing). Simulated copies carry shiftId −k (k-th preview item, from 1); after APPLY the warnings
name the saved ids. `weekStart` must touch [today − 3 years, today + 1 year] (else 400 `weekStart`).

**Date windows** (QA findings F2/F3): writes keep [today − 3 years, today + 1 year]; reads (`/shifts`, `/export`,
`/statistics`, overview `date`) accept 2000-01-01 … today + 1 year, so saved data stays readable as it ages; outside →
400, never 500. `/statistics` checks its 400-date limit again after widening to whole weeks or months. Dates are bound
as `LocalDate` (never `java.sql.Date`), so the JVM zone never moves them (F4).

**Overview, statistics, export**: see §7. Per-date minutes use SPLIT; warnings/summaries come from the engine.

**Shared edits**: PageAccess MEMBER_ONLY += "/work", "/pages/work.html"; MEMBER_API += "/api/me/work/**"; CleanUrls
PAGES += "/work" → "/pages/work.html"; ProfileService.deleteAccount deletes `work_shifts`, `work_vacations`,
`work_places` of the user (after the users row lock, before the status write, next to the other feature deletes);
AdminConfigService: `work_warn_minutes` applied, group "Sổ làm thêm", label "Mức nhắc sắp đạt giới hạn 7 ngày
(phút)", range 60–1679.

## 7. API (backend implements, frontend consumes)

All under `/api/me/work`, `ApiResponse {success, message, data, timestamp}`. Guests 401, staff 403 MSG18, CSRF via
`client.js`. Errors: 400 `data` = `{field: message}` (existing `ApiException.invalid`); 404 `data` null; 409 `data`
= `{code, …}` (a module exception + handler in the controller or a `@RestControllerAdvice(assignableTypes = …)`; do
not change `ApiExceptionHandler`). In the browser `client.js` exposes `data` as `error.fields`, status as
`error.status`.

Common objects:

```jsonc
// Place
{ "id": 12, "name": "Lawson Nippori", "prefectureCode": "13", "prefectureName": "Tokyo", "category": "KONBINI",
  "categoryLabel": "Cửa hàng tiện lợi (konbini)", "prohibited": false, "colorIndex": 2, "startedOn": "2026-04-01",
  "endedOn": null, "archived": false, "shiftCount": 34 }
// Shift
{ "id": 501, "workPlaceId": 12, "placeName": "Lawson Nippori", "colorIndex": 2, "prohibited": false,
  "status": "PLANNED", "state": "PENDING_CONFIRMATION",           // state: PLANNED|PENDING_CONFIRMATION|COMPLETED|CANCELLED
  "plannedStart": "2026-12-14T18:00", "plannedEnd": "2026-12-14T22:00", "plannedBreakMinutes": 0,
  "actualStart": null, "actualEnd": null, "actualBreakMinutes": null,
  "start": "2026-12-14T18:00", "end": "2026-12-14T22:00", "breakMinutes": 0,   // counted values
  "minutes": 240, "crossesMidnight": false, "note": null, "copiedFromId": null }
// Warning = rules/WorkWarning as JSON. WindowSummary = rules/WindowSummary as JSON.
// Rule
{ "code": "TERM_WEEK", "limitMinutes": 1680, "sourceUrl": "https://…", "verification": "VERIFIED",
  "verifiedOn": "2026-12-15", "note": "…" }
```

| Method, path | Request | `data` of 2xx |
|---|---|---|
| GET `/places?archived=false|true|all` (default all) | – | `{places, categories:[{code,label,prohibited}], colors: 8, limits:{activeMax:10,totalMax:30,nameMax:100}}` |
| POST `/places` → 201 | `{name, prefectureCode, category, colorIndex, startedOn, endedOn, confirmToken}` | `{place, warnings}` |
| PUT `/places/{id}` | same | `{place, changed, warnings}` |
| PUT `/places/{id}/archived` | `{archived}` | `{place}` |
| DELETE `/places/{id}?confirm=true` | – | `{deletedShifts}` |
| GET `/shifts?from=&to=` (≤ 93 dates; shifts overlapping [from 00:00, to+1 00:00) JST) | – | `{shifts}` (start order) |
| POST `/shifts` → 201 | `{workPlaceId, start, end, breakMinutes, note, completed, confirmToken}` | `{shift, warnings}` |
| PUT `/shifts/{id}` | `{workPlaceId, start, end, breakMinutes, note, confirmToken}` | `{shift, changed, warnings}` |
| POST `/shifts/{id}/confirm` | `{start?, end?, breakMinutes?, note?, confirmToken}` | `{shift, warnings}` |
| POST `/shifts/{id}/cancel` | – | `{shift}` |
| DELETE `/shifts/{id}` | – | `{deleted: true}` |
| POST `/shifts/check` | `{workPlaceId, start, end, breakMinutes, shiftId}` | see below |
| POST `/shifts/copy-week` | `{weekStart, mode: "PREVIEW"|"APPLY", sourceShiftIds, previewToken, confirmToken}` | PREVIEW: `{sourceWeekStart, weekStart, items:[{sourceShiftId, workPlaceId, placeName, colorIndex, start, end, breakMinutes, minutes, status, conflictShiftId}], warnings, needsConfirmation, previewToken}`; APPLY: `{created, shifts, warnings}` |
| GET `/vacations` | – | `{vacations:[{id,name,startDate,endDate,days,note}], limits:{maxDays:120,nameMax:60}}` |
| POST `/vacations` → 201, PUT `/vacations/{id}` | `{name, startDate, endDate, note, confirmToken}` | `{vacation, warnings}` (+`changed` on PUT) |
| DELETE `/vacations/{id}` | `?confirmToken=` | `{deleted:true, warnings}` |
| GET `/overview?date=` (default today) | – | see below |
| GET `/statistics?from=&to=&by=WEEK|MONTH` (default: 12 weeks ending this week, WEEK; ≤ 400 dates) | – | see below |
| GET `/export?from=&to=&include=COMPLETED|ALL&note=false` (≤ 400 dates; default last 3 months) | – | `text/csv` |
| GET `/rules` | – | `{rules, warnMinutes, disclaimer}` |

`/shifts/check` data:

```jsonc
{ "minutes": 300, "crossesMidnight": false,
  "blocking": [ { "code": "OVERLAP", "message": "Ca này trùng giờ với ca ở …", "shiftId": 640 } ],
  // QA report 16/12/2026 (BUG-W002 / BUG-W003), WorkRuleEngine.compare: after = the worst TERM_WEEK window holding a
  // term date of the shift or VACATION_DAY date of the shift, with it; before = that same window/date without it (an
  // edit: without its old version too), read under the allocation of after. Before that fix both were engine.worst
  // over [first, last + 6] chosen apart, so another date's warning (27/12) became the result of a shift on 25/12.
  "before": WindowSummary|null, "after": WindowSummary|null,
  "addedMinutes": 479,                                           // after − before = the shift's minutes there; null without a summary
  "allocation": "SPLIT",                                         // or "START_DAY" (night shift counted on its start date); null without a summary
  "warnings": [ … ],                                             // after, the windows/dates/shift the proposed shift counts in, sorted
  "otherWarnings": [ … ],                                        // after, the rest of the affected range: warnings the shift does not change
  "needsConfirmation": true,                                     // unchanged: before (with the old version) vs after over the whole range
  "maxAdditionalMinutes": 240, "maxAdditionalDate": "2026-12-20", // capacity of the start date WITHOUT the proposed
                                                                  // shift (and without shiftId's old version); null = no limit applies
  "disclaimer": "…" }
```

`/overview` data:

```jsonc
{ "today": "2026-12-15", "date": "2026-12-15", "weekStart": "2026-12-14", "weekEnd": "2026-12-20",
  "hasPlaces": true,
  "status": "WARNING",                                  // engine status over the warnings range below
  "current": WindowSummary|null,                        // termWindow(today), or vacationDay(today) when today is a vacation date
  "currentVacation": { "id": 3, "name": "Nghỉ đông", "startDate": "…", "endDate": "…" } | null,
  // added 16/12/2026 (D-31): the status card shows this calendar week, whichever week `date` shows
  "thisWeek": WindowSummary|null,                       // termWindow(Sunday of today's week) = Monday–Sunday; null: no term date / no version
  "thisWeekWorst": WindowSummary|null,                  // worst TERM_WEEK window ending Monday … the next Saturday or VACATION_DAY
                                                        // date Monday … Sunday, only when its level is higher than thisWeek's
  "days": [ { "date": "2026-12-14", "vacation": false, "vacationName": null, "actualMinutes": 240,
              "plannedMinutes": 0, "forecastMinutes": 240, "pendingMinutes": 0,
              "capacityMinutes": 960,                   // null when no limit applies (Integer.MAX_VALUE)
              "shifts": [Shift…] } ],                   // 7 dates Mon–Sun of `date`'s week; a shift is listed on its start date
  "weekTotals": { "actualMinutes": 0, "plannedMinutes": 0, "forecastMinutes": 0 },
  "monthTotals": { "month": "2026-12", "actualMinutes": 0, "plannedMinutes": 0, "forecastMinutes": 0 },
  "byPlace": [ { "workPlaceId": 12, "name": "…", "colorIndex": 2, "actualMinutes": 0, "plannedMinutes": 0 } ], // the week:
                                                        // SPLIT minutes on its dates of every shift overlapping it (a night shift from the
                                                        // Sunday before counts its Monday part, BUG-W001), so the sum equals weekTotals
  "pending": [Shift…], "pendingCount": 3,               // oldest first, at most 20 listed
  "warnings": [ … ],                                    // evaluate(min(weekStart, today), max(weekStart + 12, today + 41))
  "rules": [Rule…], "warnMinutes": 1440, "disclaimer": "…" }
```

`/statistics` data: `{ from, to, by, buckets: [{ start, end, label ("15–21/12" or "12/2026"), actualMinutes,
plannedMinutes, forecastMinutes, vacationDays }], byPlace: [{workPlaceId, name, colorIndex, actualMinutes,
plannedMinutes}], totals: {actualMinutes, plannedMinutes, forecastMinutes}, limitMinutes: 1680 }`. WEEK buckets are
Monday–Sunday weeks covering [from, to] (from moved back to its Monday).

**CSV** (`WorkCsv`, FR-12): UTF-8 with BOM, CRLF line ends, every cell quoted with `"` doubled; a cell whose first
character is `=`, `+`, `-`, `@`, TAB or CR gets a leading `'` (inside the quotes) — CSV injection. Line 1: the
disclaimer; line 2: "Khoảng: {from} – {to} · Xuất lúc: {yyyy-MM-dd HH:mm} (giờ Nhật)"; line 3 empty; line 4 header:
`Ngày (日付)`, `Thứ (曜日)`, `Nơi làm (勤務先)`, `Giờ vào (開始)`, `Giờ ra (終了)`, `Nghỉ (phút) (休憩)`, `Giờ làm (勤務時間)`,
`Phút làm (分)`, `Trạng thái (状態)`, `Kỳ nghỉ dài (長期休業)` [, `Ghi chú (備考)` when note=true]. One row per shift (start
date order): date `yyyy-MM-dd`, weekday "T2"…"CN", place name, `HH:mm`, end `HH:mm` (+ " (+1)" across midnight),
break, `h:mm`, minutes, status label ("Đã làm" / "Đã lên lịch" / "Chờ xác nhận"), "Có"/"" . include=COMPLETED (default)
lists COMPLETED only; ALL adds PLANNED (never CANCELLED). Last row: "Tổng", …, total `h:mm`, total minutes.
Headers: `Content-Type: text/csv; charset=UTF-8`, `Content-Disposition: attachment; filename="so-lam-them_{from}_{to}.csv"`,
`Cache-Control: no-store, private`. No user name or email in the file.

## 8. Messages (codes for the SRS catalog; message text is what the page shows)

WMSG-00 404 "Sổ làm thêm đang tạm tắt." · WMSG-01 404 "Không tìm thấy nơi làm này." · WMSG-02 404 "Không tìm thấy ca
làm này." · WMSG-03 400 "Thông tin chưa hợp lệ." (+ fields) · WMSG-04 409 overlap · WMSG-05 409 confirmation ·
WMSG-06 409 "Ca này không thể {sửa|xác nhận|hủy} ở trạng thái hiện tại." · WMSG-07 400 input limits (field
messages: "Bạn chỉ có thể có tối đa 10 nơi làm đang hoạt động.", "Bạn chỉ có thể lưu tối đa 30 nơi làm.", "Một ngày có
tối đa 6 ca.", "Ngày của ca phải trong khoảng 3 năm trước đến 1 năm sau hôm nay.", "Khoảng ngày tối đa {n} ngày.") ·
WMSG-08 409 "Lịch vừa thay đổi, hãy xem lại." · WMSG-09 409 vacation overlap · WMSG-10 409 "Nơi làm này còn {n} ca. Xóa
nơi làm sẽ xóa cả các ca đó." · WMSG-11 503 "Sổ làm thêm chưa sẵn sàng vì cơ sở dữ liệu của máy chủ chưa được cập
nhật. Hãy thử lại sau." (`data = {code}`; added 16/12/2026 after the page showed "Có lỗi xảy ra" on the shared
database: a `work_…` table is missing because V32 has not run there; MySQL error 1146 only, any other SQL error stays a
500; the log names the migration once per start. "Xóa tài khoản" empties only the work tables that exist.)

## 9. Frontend (frontend agent)

Page `/work` as design §11: status card (this week Monday–Sunday, `thisWeek`, plus a worse window across two weeks
from `thisWeekWorst`; today on a vacation date; D-31 of 16/12/2026: forecast / limit, level as icon + text +
colour, "Đã làm … · Đã lên lịch … · n ca chờ xác nhận", disclaimer), quick actions ("Thêm ca", "Kiểm tra nhận thêm
ca", "Xác nhận ca (n)", "Chép tuần trước", "Xuất bảng giờ"; links "Nơi làm", "Kỳ nghỉ dài", "Thống kê"), pending list
("Đúng như lịch" = confirm with no body fields; "Sửa giờ"), week grid Mon–Sun with ‹ › (desktop 7 columns, phones a
list of dates), per date shifts (place colour + state text; cancelled struck through), totals and "còn nhận được tối
đa X", vacation label "Kỳ nghỉ dài · tối đa 8 giờ"; warnings cards (level text + icon, range, numbers, "Nguồn" link,
"Chưa có quy định chính thức" for UNVERIFIED, basisNote); hours by place.
Dialogs (`<dialog>`): shift form (place select defaulting to the last used, date, start, end with "+1 ngày" when end ≤
start, break chips 0/15/30/45/60 + number, note folded; live preview via `/shifts/check` 400 ms after a change, in an
`aria-live="polite"` region); a past date asks "Ca này đã làm xong?" → `completed: true`; the 409 WMSG-05 dialog lists
the warnings, buttons "Sửa lại" (default focus) / "Vẫn lưu" (resends with `confirmToken`), "Giữ lại" / "Vẫn xóa" when a
vacation is deleted; "Kiểm tra nhận thêm ca"
(same form, result + "Lưu thành ca"); copy-week preview with checkboxes and reasons; places (list, form with category
select grouped, prohibited group shows the red warning + link to `/guides/39`, archive/unarchive, delete with the
WMSG-10 dialog); vacations (list + form, the 学則 hint from the design); statistics (CSS bars like
`admin-chart-bars` of adminOverview.js, a 28-hour marker line, and a table for screen readers); export (range presets
"3 tháng gần nhất" default, "Chỉ ca đã xác nhận" on, "Kèm ghi chú" off) → download through a link to `/api/me/work/export?…`.
Empty state (no place): 3 steps + "Thêm nơi làm đầu tiên". Errors through `showSiteNotice` / field messages.
`lib/work-view.js`: pure functions (formatting minutes/dates exactly as `WorkFormat`, level labels, state labels,
grid model building, end "+1 ngày" logic, CSV link builder…) tested by Node. The UI text must never contain a phrase of
`WorkWarnings.FORBIDDEN_PHRASES`. Check 320, 375, 768, 1024, 1440 px: no sideways scroll of the page.
`site-header.js`: `["work", "Sổ làm thêm", "schedule", "/work", false, 0]` (lowest priority, goes into "Thêm"); make
sure the phone "Thêm" sheet lists it if the sheet is built from TABS.

## 10. Report (every agent, at the end)

1. Files created / changed (paths), 2. what was implemented vs this contract (deviations and why), 3. commands run with
exit codes and test counts (copy the summary lines), 4. known gaps / risks / questions, 5. anything another owner must
change.
