# Sổ làm thêm — Implementation contract (Phase 1b, 2 and 3)

Companion of `docs/contribution/so-lam-them-thiet-ke.md` (the design; read §7 income, §8 BR-W10…W13, BR-W19, BR-W23,
BR-W24, §9 regulatory table, §16–§20) and of the Phase 1 contract `docs/contribution/so-lam-them-hop-dong-trien-khai.md`
(everything in it still holds unless this file says otherwise: ground rules, time and units, Phase 1 API). This file is
binding for every agent: where the documents differ, **this file wins**. Built on 16/12/2026 after the user asked for
every remaining phase; decisions D-17…D-29 (§12) are applied as written and still wait for the user's approval one by
one, like D-01…D-16.

What is built:

| Phase | Feature (requirement) | Where |
|---|---|---|
| 1b | Reminders on the bell (BR-W23): limit passed in the next 14 days, shifts waiting for confirmation | §8 |
| 2 | Hourly wage by effective date (historical wages, D-09 option B) | §6.1 |
| 2 | Night premium with night break minutes (BR-W10) | §5, §6.2 |
| 2 | Estimated overtime premium, no double count (BR-W11) | §5 |
| 2 | Estimated monthly and yearly income, by component and place (income statistics) | §6.3 |
| 2 | Minimum wage warning (BR-W12) | §5, §6.1 |
| 2 | Recurring shift templates ("Ca mẫu định kỳ") | §6.4 |
| 2 | 40 h/week reminder LABOR_WEEK, Home card "Giờ làm tuần này", "Theo dõi giờ làm" on Cẩm nang 39 | §5, §6.6, §10 |
| 3 | Reference income thresholds (BR-W13) | §5, §6.3 |
| 3 | Actual pay ("bảng lương") vs estimate | §6.5 |
| 3 | Personal calendar (.ics download, private subscription link) | §8 |
| 3 | Regulatory configuration by effective date (Admin page) | §9 |

Not built: income after tax or deductions (never computed), tax owed, 締め日 (payroll closing dates), the 50 % rate
past 60 overtime hours a month, holiday-work premium (35 %), reminders by e-mail or Web Push, writing to a calendar.

## 0. Ground rules (every agent)

1. Work **only inside your own workspace folder** (given in your task). Never write to the real repository
   `C:\Users\A\Desktop\Fall2026\SEP490\Assistance-System-for-Vietnamese-Students-in-Japan` (read it if you need). Never
   run git commands that change anything anywhere except `git diff` / `git status` / `git log` in your workspace. Do
   not commit.
2. Touch only the files you own (§2). A change you need in a file you do not own: write it in your report; do not make
   it. The migrations V33 and V34 are **frozen** (test databases already ran them): never edit them; a schema change
   you need goes in your report.
3. Never connect to the shared server database 103.140.249.78, never run the app against it, never read passwords out
   of `application*.properties` (Spring uses the copied files as they are). Tests use local databases only (§1).
4. No new dependencies, no paid services, no internet calls from code or tests.
5. Follow `CLAUDE.md`: package `com.sep490.vsa.feature.work`, `ApiResponse`, `ApiException`, `JdbcTemplate` plain SQL,
   the `Clock` bean (never `Instant.now()` / `LocalDate.now()` without it), Vietnamese UI text, English code.
   Read the Phase 1 code of the module before writing; reuse it (no duplicates of `WorkTime`, `WorkFormat`, `WorkRange`,
   `MemberGuard`, `WorkException`, `WorkWarnings`, `ui.js`, `client.js` helpers).
6. Never claim something passes without running it. Report the exact command, exit code and test counts.
7. Privacy (requirement, verbatim rules apply): never log hours, money, notes or names of places; the only log lines
   allowed are counts and ids. No staff API reads members' work data. Notifications carry no hours or money. Every SQL
   on a member table has `user_id = ?` bound from the signed-in principal (never from the request).
8. Wording (BR-W15): no message may contain a phrase of `WorkWarnings.FORBIDDEN_PHRASES` ("hợp pháp", "an toàn",
   "được phép làm", "không vi phạm", "tuân thủ", "chắc chắn") nor "miễn thuế", "không phải nộp thuế", "thực nhận" as a
   computed figure. Money is "ước tính" (estimate) everywhere it is computed.

## 1. Workspaces and build

- Maven (offline): `MVN="/c/Users/A/.m2/wrapper/dists/apache-maven-3.9.16/0daed3be3ebd1c706f0e69e8b07c6b73f5cc4ea3dfce72a8d0ec2e849ca2ddb0/bin/mvn.cmd"`,
  always `-o`, run from your workspace root only, long runs with `run_in_background`.
- **Your own test database**: every Maven run of a flow test adds `-Dwork.test.db=<your database> -Dwork.test.pool=4`
  (database names in your task; `WorkTestSupport` reads them; Flyway creates the database on the first run). Example:
  `"$MVN" -o -q test -Dtest='com.sep490.vsa.feature.work.**.*Test' -Dwork.test.db=asvsj_work_core_20261216 -Dwork.test.pool=4 -Dsurefire.failIfNoSpecifiedTests=false`.
  Other test classes of the project (outside `feature/work`) use their own databases; run only the ones your task names.
  MySQL allows 151 connections for all agents together: run test classes one Maven at a time.
- Surefire reports: `target/surefire-reports/*.txt`. Node ≥ 20: `node --test src/test/js/` (no npm packages).
- The default clock of the flow tests is Japan Wednesday 2026-12-16 12:00 (`WorkTestSupport.TODAY`, `MONDAY` =
  2026-12-14); `MovableClock` moves it.
- A test that needs minimum-wage or threshold rows uses the seeded ones (V34, §11) or inserts rows with a prefecture
  and dates no seeded row has (e.g. effective_from 2031-…) and deletes them in `@AfterEach`. Never change seeded rows
  of `work_rule_versions`, `work_min_wages`, `work_income_thresholds` (other agents' tests read them), except the
  regulation agent's tests on its own database.

## 2. File ownership

| Owner | Files |
|---|---|
| Core | `src/main/java/com/sep490/vsa/feature/work/calc/**`, `…/work/rules/**`, `…/work/income/**` (stub signatures and the FINAL records are fixed; add classes and methods freely), tests `src/test/java/com/sep490/vsa/feature/work/calc/**`, `…/rules/**`, `…/income/**` |
| Backend (member) | every file of the root package `…/feature/work/*.java` **except** files whose names start with `WorkAlert`, `WorkCalendar`, `WorkSettings`; `feature/user/ProfileService.java` (small edit); tests in the root test package `src/test/java/com/sep490/vsa/feature/work/*.java` except `WorkAlert*`, `WorkCalendar*`, `WorkSettings*` |
| Regulation | new root-package files `…/feature/work/WorkAlert*.java`, `WorkCalendar*.java`, `WorkSettings*.java`; package `…/feature/work/admin/**`; one line in `feature/notification/NotificationRepository.java` (link of ref_type WORK); `static/pages/admin/work-rules.html`, `static/assets/js/pages/adminWorkRules.js`; one row in `static/assets/js/components/admin-layout.js` (menu); labels in `static/assets/js/pages/adminLogs.js`; the `/admin/work-rules` row of `common/web/CleanUrls.java`; tests `src/test/java/com/sep490/vsa/feature/work/WorkAlert*Test.java`, `WorkCalendar*Test.java`, `WorkSettings*Test.java`, `…/work/admin/**` |
| Frontend | `static/pages/work.html`, `static/assets/js/pages/work.js`, new `static/assets/js/pages/work-income.js`, `work-templates.js`, `work-settings.js`, `static/assets/js/lib/work-view.js`, new `static/assets/js/lib/work-money.js`, `static/assets/css/work.css`, the `work…` block of `static/assets/js/api/client.js`, the work card in `static/assets/js/pages/home.js` (+ its styles in `static/assets/css/home.css`), the guide-39 link in `static/assets/js/pages/guide-browse.js`, the `WORK_ALERT` row of the badge map in `static/assets/js/lib/notif-view.js`, tests `src/test/js/work-view.test.mjs`, new `src/test/js/work-money.test.mjs` |
| QA | `src/test/java/com/sep490/vsa/feature/work/qa2/**`, `src/test/js/work-qa2.test.mjs` |
| Lead (me) | V33, V34, this contract, `WorkTestSupport` (`work.test.db`, `work.test.pool`), `WorkSqlErrors`, `WorkWarnings.INCOME_DISCLAIMER`; documentation; integration |

Files every agent may **read**: everything. The Phase 1 contract's owners no longer apply.

## 3. Database (V33, V34 — frozen, read them)

`src/main/resources/db/migration/V33__part_time_work_income.sql` and `V34__part_time_work_figures.sql`:

- `work_rule_versions` + `rate_pct`, `amount_yen`; new rows LABOR_WEEK (2400 min), NIGHT_PREMIUM (25 %),
  OVERTIME_PREMIUM (25 %), COMMUTE_NONTAX (150,000 yen) = `RuleBook.defaults()` (WorkMigrationFlowTest compares).
- `work_shifts` + `planned_night_break_minutes`, `actual_night_break_minutes` (NULL = not said), `template_id`.
- `work_place_wages` (UNIQUE place + effective_from; 2000-01-01 = "từ đầu"), `work_shift_templates`, `work_pay_records`
  (UNIQUE place + month, `work_month` = first date of the month), `work_member_settings` (no row = defaults: reminders
  on, no calendar link), `work_alert_marks`, `work_min_wages` (188 VERIFIED rows: 47 prefectures × FY2023–FY2026),
  `work_income_thresholds` (NO_TAX_SALARY 2023–2026, STUDENT_DEDUCTION_SALARY 2025–2026).
- Every member table has `user_id` and a cascade from `users`; wages, templates and pay records cascade from their
  place through `(work_place_id, user_id)`.

`WorkSqlErrors.notMigrated(Throwable)` (root package, lead): true for MySQL 1146 on a `work_…` table or 1054 on a column
V33 added; WorkController and every new controller of the module answer 503 WMSG-11 for it (one WARN per start naming
"V32–V34"), like Phase 1.

## 4. Units and money

- Durations are whole minutes. Money is whole yen in `long` (Java) / `Number` (JS, safe below 2^53); never floating
  point for amounts. Rounding (D-19): a component of one (month, place) is summed as an exact numerator and divided
  once, half up (`Yen.roundHalfUp`). Year = Σ months; totals = Σ places. The page shows "88.000 yên" (`Yen.format`,
  `formatYen` in `lib/work-money.js`).
- Dates and times as in Phase 1 (Japan local strings). A month is `"yyyy-MM"`. A shift belongs to the month and date
  it starts on (START_DAY), also for overtime and transport days.
- "Từ đầu" wage: API `effectiveFrom: null`, stored 2000-01-01 (`WageVersion.FROM_START`).

## 5. Core behaviour (core agent) — beyond the Javadoc of the stubs

Implement every STUB of `income/` and `calc/TemplateExpander`, `calc/IcsWriter`, `rules/LaborWeekHoursRule`, with unit
tests for each example of the Javadoc plus your own edge cases. Extra rules:

- **NightMinutes**: shifts are at most 24 h, so check the night windows of `start.toLocalDate() − 1` … `+ 1`. Property
  test: for random shifts, `0 ≤ worked ≤ min(span, minutes)` and `assumedNightBreak ≤ break`.
- **OvertimeMinutes** examples to test: (a) 09:00–17:00 + 18:00–21:00 same date, no break: second shift 180; (b) Mon–Fri
  8 h + Sat 4 h: Sat weekly 240, daily 0; (c) one 10 h day in a week of 5 × 8 h: daily 120 on it, weekly 0 (the regular
  minutes are 40 h); (d) a shift 22:00–07:00 Sun→Mon belongs to Sunday's week; (e) no LABOR_DAY/LABOR_WEEK version →
  0; (f) actual-only set vs forecast set differ.
- **IncomeCalculator.compute**: requirement examples (88,000 / 96,000; night 900) as tests; a raise effective the
  15th splits a month between two wages; a shift whose start date has no wage → minutesWithoutWage; transport counted
  once per (date, place); a month line exists when it has any reported shift (also when all are without wage).
  `overtimeYen` uses OVERTIME_PREMIUM's rate on the shift's start date, `nightYen` the wage version's
  `nightPremiumPct` (the contract's rate, not the law's: the law's minimum only feeds `IncomeNotices.nightPremium`).
  Night and overtime premiums are additive (a night overtime minute gets both: 労働基準法施行規則 第20条, 50 %).
- **comparable**: as in its Javadoc; test recorded-replaces-estimate, transport capped per month at 150,000, a month
  only recorded, a month only estimated, negative clamp.
- **IncomeNotices** / **ThresholdCheck**: messages exactly as in the Javadoc (NO_WAGE "Có {x} làm việc chưa có mức lương nên chưa được tính vào thu nhập. Hãy thêm lương theo giờ cho nơi làm.", OVERTIME_ESTIMATED "Có {x} làm việc có thể được tính là làm thêm giờ (quá 8 giờ/ngày hoặc 40 giờ/tuần, cộng mọi nơi làm). Nơi nào trả phần phụ cấp này còn tùy hợp đồng.", changed 16/12 after the core agent's report); scan them for forbidden phrases.
- **LaborWeekHoursRule** (as in its Javadoc): register it (done in `WorkRuleEngine.defaultRules()`); make sure the engine
  computes day totals over whole Monday–Sunday weeks for it and never groups its checks; it never affects
  `needsConfirmation` (INFO). `RuleBook.defaults()` and V33 already hold its version.
- **TemplateExpander**: test the mask (Mon=bit 0), a night template (22:00–06:00), an inactive one, from > to.
- **IcsWriter**: test escaping, folding at 75 octets with Vietnamese and Japanese text (never split a UTF-8 sequence),
  CRLF everywhere, UTC times, CANCELLED status.
- Keep `WorkFormat`, `WorkWarnings` and every Phase 1 test green.

## 6. Backend behaviour (backend agent, member side)

Same rules as Phase 1 §6: `MemberGuard` (`member(me)` on reads, `lockMember(me)` first in every write,
`READ_COMMITTED`), `app.work.enabled` (WMSG-00), another member's id = missing id (404), all field errors at once (400
`fields`), `WorkSqlErrors` → 503 WMSG-11.

### 6.1 Wages (BR-W19, BR-W12, D-09 option B, D-29)

- `GET /places/{id}/wages` → `{wages:[Wage] (oldest first), limits:{wageMin:1, wageMax:20000, nightPctMin:0,
  nightPctMax:100, transportMax:10000, versionsMax:50}, lawNightPremiumPct (NIGHT_PREMIUM today, null when none),
  minWage: MinWageNow|null, notices:[IncomeNotice] (IncomeNotices.minimumWage over [today − 3 years, today + 1 year] +
  nightPremium)}`.
- Wage JSON: `{id, workPlaceId, effectiveFrom ("yyyy-MM-dd" | null = từ đầu), endDate (last date it applies, inclusive,
  null = still), hourlyWageYen, nightPremiumPct, transportYenPerDay, shiftCount (non-cancelled shifts whose start date it
  covers), current (applies today)}`. MinWageNow: `{prefectureCode, prefectureName, hourlyYen, effectiveFrom, sourceUrl,
  verification, verifiedOn}` (the row on today, VERIFIED or not; null without prefecture or row).
- `POST /places/{id}/wages` → 201 `{wage, notices}`; body `{effectiveFrom|null, hourlyWageYen, nightPremiumPct (default
  25), transportYenPerDay (default 0)}`. Fields: hourlyWageYen integer 1–20,000 ("Lương giờ từ 1 đến 20.000 yên."),
  nightPremiumPct integer 0–100 ("Phụ cấp đêm từ 0 đến 100%."), transportYenPerDay integer 0–10,000 ("Tiền đi lại từ 0
  đến 10.000 yên một ngày."), effectiveFrom within [today − 3 years, today + 1 year] ("Ngày áp dụng phải trong khoảng 3
  năm trước đến 1 năm sau."), ≤ 50 versions per place (field `effectiveFrom` "Mỗi nơi làm có tối đa 50 mức lương.").
  Same effectiveFrom as another version of the place → 409 WMSG-13. The place may be archived (history stays editable).
- `PUT /places/{id}/wages/{wageId}` same body → `{wage, changed, notices}` (moving the date is allowed, same checks);
  `DELETE /places/{id}/wages/{wageId}` → `{deleted:true}`. Unknown wage or wage of another place → 404 WMSG-12.
- `POST /places` accepts an optional `wage: {hourlyWageYen, nightPremiumPct, transportYenPerDay}`: first version "từ
  đầu", same transaction, field errors under `wage.hourlyWageYen` etc. `PUT /places/{id}` ignores `wage`.
- Place JSON (everywhere) adds `wage` (the version on today, Wage JSON, or null), `wageCount`, `nextWage` (the earliest
  future version or null). Place save answers also carry `notices` (minimum wage of the new prefecture, etc.).
- Notices never block a save (no confirmation for money).

### 6.2 Night break on shifts (BR-W10, D-18)

- `POST /shifts`, `PUT /shifts/{id}`, `POST /shifts/{id}/confirm`, `/shifts/check` accept `nightBreakMinutes`
  (integer or null; missing = null on create and update, the planned value on confirm, like the other confirm fields). Validation: 0 ≤ n ≤ breakMinutes and n ≤ `NightMinutes.span(start, end)` → else field
  `nightBreakMinutes` "Phút nghỉ trong 22:00–5:00 không được lớn hơn thời gian nghỉ hay số phút của ca trong khung
  đêm.". Stored in `planned_night_break_minutes` / `actual_night_break_minutes` like the break.
- Copy week and templates copy it. Shift JSON adds `plannedNightBreakMinutes`, `actualNightBreakMinutes`,
  `nightBreakMinutes` (counted), `nightMinutes` (`NightMinutes.worked`), `nightEstimated`, `templateId`.
- `unchanged` detection includes it.

### 6.3 Income (`GET /income?year=`) (§7 of the requirement, BR-W13, D-19…D-21, D-26, D-27)

- `year` integer 2000 … today's year + 1, default today's Japan year (else 400 field `year` "Năm không hợp lệ.").
- Load every non-cancelled shift (with night breaks) whose start date is in [Monday on/before Jan 1, Sunday on/after
  Dec 31] (whole weeks), the member's wages, places, pay records of the year, `RuleBook`, `MinWageTable`, the year's
  thresholds. Compute `IncomeCalculator.compute` twice: actual set (COMPLETED), forecast set (all), for [Jan 1, Dec 31].
- Response:

```jsonc
{ "year": 2026, "today": "2026-12-16",
  "months": [ { "month": "2026-01", "actual": Money, "forecast": Money,
                "recorded": { "grossYen": 0, "transportYen": 0, "netYen": null, "places": 1 } | null } ],   // 12 items
  "byPlace": [ { "workPlaceId": 12, "name": "…", "colorIndex": 2, "archived": false, "prefectureCode": "13",
                 "prefectureName": "Tokyo", "wage": Wage|null, "actual": Money, "forecast": Money } ],     // places with a line in the year, then the rest with a wage
  "totals": { "actual": Money, "forecast": Money },
  "thresholds": { "comparableYen": 1234567, "basis": "Thu nhập để so mốc = …", "statuses": [ThresholdStatus] },
  "notices": [IncomeNotice],        // minimumWage of every place over the year ∩ [today − 3 y, today + 1 y], nightPremium of every place,
                                    // noWage(forecast minutesWithoutWage), nightEstimated() when any forecast line has it,
                                    // overtimeEstimated(forecast overtimeMinutes)
  "rules": { "nightPremiumPct": 25, "overtimePremiumPct": 25, "commuteNontaxYen": 150000, "nightWindow": "22:00–5:00",
             "sources": [Rule] },
  "disclaimer": WorkWarnings.DISCLAIMER, "incomeDisclaimer": WorkWarnings.INCOME_DISCLAIMER }
// Money = IncomeLine summed (IncomeReport.sum) without month/placeId:
// { shifts, minutes, nightMinutes, overtimeMinutes, workDays, minutesWithoutWage, nightEstimated,
//   baseYen, nightYen, overtimeYen, transportYen, grossYen }
// ThresholdStatus = { code, taxYear, amountYen, appliesTo, label, sourceUrl, verification, verifiedOn, note, level, remainingYen, message }
```

- `comparableYen` = `IncomeCalculator.comparable(forecast lines, recorded gross, recorded transport, rules)`; `basis`
  text: "Thu nhập để so mốc = lương ước tính cả năm (tháng nào bạn đã nhập bảng lương thì lấy số trên bảng lương), trừ
  tiền đi lại tối đa 150.000 yên mỗi tháng. Chỉ là số tham khảo, không phải kết luận về thuế của bạn.".
- Statuses only for thresholds of `tax_year = year` (VERIFIED or not; ThresholdCheck marks UNVERIFIED), sorted by
  amount. No row for the year → `statuses: []` (the page says "Chưa có mốc tham khảo cho năm {year}.").
- Overview (`GET /overview`) adds `income: {month: "2026-12", actualGrossYen, forecastGrossYen, minutesWithoutWage,
  hasWages}` for today's month (whole weeks around it loaded for overtime). `hasWages` = the member has any wage.
- Statistics and CSV: unchanged.

### 6.4 Shift templates ("Ca mẫu định kỳ")

- `GET /templates` → `{templates:[Template], limits:{max:20, nameMax:60, applyMaxDays:62}}`; Template JSON `{id,
  workPlaceId, placeName, colorIndex, placeArchived, name, weekdays:[1..7] (ISO, Monday = 1, ascending), start:"HH:mm",
  end:"HH:mm", crossesMidnight, breakMinutes, nightBreakMinutes, minutes, active}` (newest first).
- `POST /templates` → 201 `{template}`, `PUT /templates/{id}` → `{template, changed}`, `DELETE /templates/{id}` →
  `{deleted:true}`; body `{workPlaceId, name, weekdays, start, end, breakMinutes, nightBreakMinutes, active}`. Fields:
  place the member's (404 WMSG-01) and not archived for a new template or a place change ("Nơi làm này đã lưu trữ."),
  name trimmed ≤ 60 (empty → null), weekdays non-empty set of 1–7 ("Hãy chọn ít nhất một thứ."), start/end "HH:mm"
  ("Giờ không hợp lệ."), duration via `ShiftTemplate.durationMinutes` (end == start = 24 h allowed), break as for shifts,
  night break as §6.2 (span of the template's first occurrence), ≤ 20 templates (field `name` "Bạn có tối đa 20 ca
  mẫu."). Unknown → 404 WMSG-14. Shifts made earlier keep `template_id` after a delete.
- `POST /templates/apply` `{from, to, templateIds (null/empty = all active), mode: PREVIEW|APPLY, previewToken,
  confirmToken, selected:[key]}`: from ≤ to, ≤ 62 dates, within [today − 31, today + 1 year] (fields `from` / `to`).
  Items = `TemplateExpander.expand`; status per item, in order: `PLACE_INACTIVE` (archived, or startedOn after / endedOn
  before the date), `EXISTS` (a non-cancelled shift of the same place with the same start and end), `OVERLAP` (with a
  non-cancelled shift → `conflictShiftId`, or with an earlier OK item → `conflictKey`), `LIMIT` (> 6 shifts that date
  counting earlier OK items, or outside the write window), else `OK`. PREVIEW → `{from, to, items:[{key, templateId,
  templateName, workPlaceId, placeName, colorIndex, date, start, end, breakMinutes, nightBreakMinutes, minutes, status,
  conflictShiftId, conflictKey}], warnings (after adding every OK item, ≥ WARNING, over [from, to + 6]),
  needsConfirmation, confirmToken, previewToken}` (previewToken = sha256 over the items' key|start|end|break|night|status
  and the ids + start/end of the member's shifts in [from − 1, to + 1], like copy-week). APPLY: token mismatch or a
  selected key not OK now → 409 WMSG-08; empty selection → 400 field `selected`; limit confirmation as copy-week (409
  WMSG-05 with `confirmToken`); creates the selected items as PLANNED with `template_id`, all or nothing → `{created,
  shifts, warnings}`. Simulated shifts carry ids −k.

### 6.5 Pay records ("Bảng lương", Phase 3, D-27)

- `GET /pay-records?year=` (default this year) → `{year, records:[PayRecord] (month desc, then place name), limits:
  {grossMax:2000000, noteMax:200}}`; PayRecord `{id, workPlaceId, placeName, colorIndex, month:"2026-11", grossYen,
  transportYen, netYen, note, estimate: {grossYen, transportYen, minutesWithoutWage, shifts} (actual set: COMPLETED
  shifts of that month and place), differenceYen (grossYen − estimate.grossYen)}`.
- `POST /pay-records` → 201 `{record}`; `PUT /pay-records/{id}` → `{record, changed}`; `DELETE /pay-records/{id}`. Body
  `{workPlaceId, month, grossYen, transportYen?, netYen?, note?}`: month "yyyy-MM" within [month of today − 3 years,
  month of today + 1 month] ("Tháng không hợp lệ."), grossYen integer 0–2,000,000 ("Tổng lương từ 0 đến 2.000.000
  yên."), transportYen / netYen null or 0…grossYen ("Không được lớn hơn tổng lương."), note ≤ 200. Duplicate place +
  month → 409 WMSG-16. Unknown → 404 WMSG-15. Archived places allowed.

### 6.6 Home summary (`GET /summary`)

Light, read-only, for the member Home: `{hasPlaces, today, status (engine status of today's window or vacation date),
current: WindowSummary|null, thisWeek, thisWeekWorst (as on /overview, D-31 of 16/12/2026: the card shows the
week Monday–Sunday and a worse window across two weeks), pendingCount, nextShift: {start, end, placeName, colorIndex}|null (first non-cancelled
shift starting after now), disclaimer}`. Never money. Without places: `{hasPlaces:false}` and nothing else computed.

### 6.7 Shared edits

- `ProfileService.deleteAccount`: extend `WORK_TABLES` (information_schema check kept) with the V33 member tables in FK
  order: `work_shifts`, `work_shift_templates`, `work_pay_records`, `work_place_wages`, `work_alert_marks`,
  `work_member_settings`, `work_vacations`, `work_places`.
- `WorkController` uses `WorkSqlErrors`.

## 7. API summary (member)

All under `/api/me/work` (Phase 1 endpoints unchanged except the additive fields above). New: `GET|POST
/places/{id}/wages`, `PUT|DELETE /places/{id}/wages/{wageId}`, `GET /income`, `GET|POST /templates`, `PUT|DELETE
/templates/{id}`, `POST /templates/apply`, `GET|POST /pay-records`, `PUT|DELETE /pay-records/{id}`, `GET /summary` (backend
member) and `GET|PUT /settings`, `POST|DELETE /calendar-feed`, `GET /calendar.ics` (regulation, §8). Public: `GET
/api/work-calendar/{token}.ics`. Admin: §9.

## 8. Reminders, settings and calendar (regulation agent)

Controllers in the root package (`WorkSettingsController`, `WorkCalendarController`) so they reach package-private
helpers; they apply `app.work.enabled`, `MemberGuard`, `WorkException` and `WorkSqlErrors` like `WorkController` (their
own `@ExceptionHandler`s). Only use accessor methods of `WorkShiftRepository.ShiftRow` (the backend agent adds fields).

- **Settings**: `GET /api/me/work/settings` → `{alertsEnabled, calendar: {enabled, createdAt, lastUsedAt}}`; `PUT`
  `{alertsEnabled: boolean}` → same (upsert `work_member_settings`, lock order users → settings).
- **Reminders** (BR-W23, D-24): `WorkAlertJob` `@Scheduled(cron = "0 0 9 * * *", zone = "Asia/Tokyo")`, only when
  `app.work.alerts.enabled` (default true). Tests call `runFor(LocalDate today)` / `runForMember(userId, today)`
  directly; the cron never fires within a test. Members = role USER, ACTIVE, with ≥ 1
  place not archived, reminders on (no row = on), `last_alert_on` ≠ today. Per member, own transaction READ COMMITTED,
  users row `FOR UPDATE` re-checked (role, status), then:
  - LIMIT: evaluate (WorkEvaluator) [today, today + 13]; every warning with **forecast** severity LIMIT_EXCEEDED and
    rule TERM_WEEK or VACATION_DAY whose window meets [today, today + 13]; key = Monday of the warning's `to`. New when
    no mark (LIMIT, key) exists, or the stored severity is lower.
  - PENDING: shifts waiting for confirmation (PLANNED, planned end ≤ now); new when count ≥ 1, the oldest ended ≥ 24 h
    ago, and no PENDING mark with `period_start` > today − 7 (at most one a week).
  - Nothing new → nothing. Else one notification `NotificationService.send(userId, "WORK_ALERT", content, "WORK",
    null)`, content (no hours, no money): LIMIT part "Sổ làm thêm: lịch dự kiến {range} vượt giới hạn giờ làm, hãy xem
    lại." ({range} = `WorkFormat.range` of the first new window; more than one: "… {range} và {n} khoảng khác …"),
    PENDING part "Sổ làm thêm: bạn có {n} ca đã qua chưa xác nhận giờ làm thực tế."; both = LIMIT part + " " + PENDING
    part without its "Sổ làm thêm: " prefix and with a capital "Bạn" ("… hãy xem lại. Bạn có 1 ca …"; changed 16/12). Upsert marks and `last_alert_on = today`.
  - Delete marks older than 60 days in the same run. Log one INFO line with counts only.
  - `NotificationRepository` link: `WHEN n.ref_type = 'WORK' THEN '/work'`. Badge (frontend): `WORK_ALERT:
    ["schedule", "warn"]` (check the map's value format in `notif-view.js`).
- **Calendar** (Phase 3, D-25):
  - `GET /api/me/work/calendar.ics?from=&to=` (default today − 30 … today + 90; ≤ 400 dates; read window of Phase 1) →
    `text/calendar; charset=UTF-8`, `Content-Disposition: attachment; filename="so-lam-them.ics"`, `Cache-Control:
    no-store, private`.
  - `POST /api/me/work/calendar-feed` → 201 `{url, webcalUrl, createdAt}`: a new token (32 random bytes, base64url, 43
    characters), SHA-256 hex stored, any older link stops working; the URL is shown only in this answer. `url` =
    `app.public-url` + `/api/work-calendar/{token}.ics` when that is a real address (as `SocialRedirectUri`), else built
    from the request. `DELETE /api/me/work/calendar-feed` → `{enabled:false}`.
  - Public `GET /api/work-calendar/{file}` (`{token}.ics`): token form checked first (else 404); hash lookup; account
    role USER and ACTIVE, module on; else 404 `text/plain` "Liên kết lịch không còn dùng được.". Range today − 60 …
    today + 180. 30 requests a minute per token in memory → 429. Updates `calendar_used_at` at most once an hour. Headers:
    `Cache-Control: no-store, private`, `X-Robots-Tag: noindex, nofollow`, `Referrer-Policy: no-referrer`. Log never the
    token.
  - Events: one per non-cancelled shift (`IcsWriter`), UID `work-shift-{id}@senpaioi`, SUMMARY "Làm thêm · {place
    name}", DESCRIPTION "Nghỉ {n} phút" + "\nChờ xác nhận" / "\nĐã làm" when it applies, + "\nTừ Sổ làm thêm, Senpai
    ơi"; never the note, wages or warnings. X-WR-CALNAME "Sổ làm thêm". SEQUENCE = seconds of updated_at / 60.
  - `ProfileService` deletes the settings row (token gone with the account).

## 9. Regulatory configuration (regulation agent, Admin, Phase 3, D-28)

Package `feature/work/admin`: `WorkRuleAdminController` (`/api/admin/work/**`, ADMIN only by the existing
`/api/admin/**` rule), service, repository. Writes `READ_COMMITTED`, lock the rows of the code / prefecture / threshold
code (`FOR UPDATE`) first; every change → `ActivityLogService.recordLog(adminId, action, targetType, id, old, new,
description)` (targetType `WORK_RULE`, `WORK_MIN_WAGE`, `WORK_THRESHOLD`; actions `…_CREATED|UPDATED|DELETED`);
unchanged → `changed:false`, no log. Admins never see member data.

- `GET /api/admin/work/rule-versions` → `{codes:[{code, valueKind: MINUTES|PERCENT|YEN|NONE, label}], versions:[{id,
  ruleCode, effectiveFrom, effectiveTo, limitMinutes, ratePct, amountYen, sourceUrl, verifiedOn, verification, note,
  current}]}`. `POST` `{ruleCode, effectiveFrom, value, sourceUrl, verifiedOn, verification, note}` → 201: only a code of
  `RuleBook.CODES`; effectiveFrom after every existing version of the code (else 409 WMSG-19 "Phiên bản mới phải bắt
  đầu sau phiên bản mới nhất ({dd/MM/yyyy})."); the open version gets `effective_to = effectiveFrom`; value by kind
  (MINUTES 1–10,080, PERCENT 0–1,000, YEN 0–10,000,000, NONE must be null). `PUT /{id}` changes value, source, check
  date, verification, note (never dates). `DELETE /{id}`: only the latest version of a code that has an earlier one
  (which gets `effective_to = NULL` again) → else 409 WMSG-20 "Không thể xóa phiên bản duy nhất hoặc không phải mới
  nhất của quy định này.".
- `GET /api/admin/work/min-wages?prefecture=` → `{prefectures:[{code, name}], rows:[{id, prefectureCode,
  prefectureName, effectiveFrom, endDate, hourlyYen, fiscalYear, sourceUrl, verifiedOn, verification, note, current}]}`;
  POST / PUT `/{id}` / DELETE `/{id}`; hourlyYen 1–10,000; duplicate prefecture + date → 409 WMSG-21 "Tỉnh này đã có mức
  lương tối thiểu từ {dd/MM/yyyy}.".
- `GET /api/admin/work/income-thresholds` → `{rows:[…]}`; POST / PUT / DELETE; code `[A-Z_]{3,40}`, taxYear 2000–2100,
  amountYen 0–100,000,000, appliesTo ALL|STUDENT, label 1–200 (checked for forbidden phrases and "miễn thuế"), duplicate
  code + year → 409 WMSG-22 "Mốc này đã có cho năm {year}.".
- Common fields: sourceUrl required, `https://` or `http://`, ≤ 500 ("Hãy nhập đường dẫn nguồn chính thức."),
  verification VERIFIED|UNVERIFIED, VERIFIED needs verifiedOn ≤ today ("Số liệu đã xác minh cần ngày kiểm tra."), note
  ≤ 500. Unknown id → 404 WMSG-18 "Không tìm thấy dòng quy định này.".
- Page `/admin/work-rules` (`pages/admin/work-rules.html` + `adminWorkRules.js`, the pattern of `/admin/emergency`):
  menu row "Quy định làm thêm" (icon `gavel`) in `admin-layout.js`, `CleanUrls.PAGES` row, three tabs "Quy định giờ
  làm và phụ cấp" / "Lương tối thiểu" / "Mốc thu nhập", list + form dialog, "Đã xác minh"/"Chưa xác minh" badges,
  source links (`rel="noopener noreferrer"`, new tab), every API text through `esc()`, labels for the new actions and
  target types in `adminLogs.js`. Usable at 320–1440 px.

## 10. Frontend (frontend agent)

Keep the Phase 1 page working and its tests green. New modules imported by `work.js`; pure helpers in
`lib/work-money.js` (Node-tested): `formatYen(n)` ("88.000 yên", like `Yen.format`), `nightSpanMinutes(startIso,
endIso)` (as `NightMinutes.span`), `incomeComponents(money)` → `[{key, label, yen}]` for base "Lương theo giờ", night
"Phụ cấp làm đêm", overtime "Phụ cấp làm thêm giờ (ước tính)", transport "Tiền đi lại", and `thresholdLevelLabel(level)`.

- **Places dialog**: the create form gets a "Lương theo giờ (không bắt buộc)" group: hourly wage (yên/giờ), night
  premium % (default 25, hint "Luật Lao động: tối thiểu 25% cho giờ làm 22:00–5:00"), transport per day. A place's
  view lists its wage versions ("Từ đầu" / "Từ dd/MM/yyyy", until, wage, %, transport, shift count) with add / edit /
  delete (ask dialog), and the notices (minimum wage with its source link and check date).
- **Shift dialog**: "Phút nghỉ trong khung 22:00–5:00" field, shown only when the shift meets the night window and the
  break > 0; empty = "chưa rõ" with the note "Để trống: sổ coi giờ nghỉ nằm ngoài khung đêm, phụ cấp đêm chỉ là ước
  tính.". The week view marks night minutes ("đêm 3 giờ").
- **Status card**: one line "Tháng 12: ước tính {forecast} · đã làm {actual}" + link "Thu nhập" when `hasWages`; when
  not, "Thêm lương theo giờ để xem thu nhập ước tính." with a link opening the places dialog.
- **Links row**: + "Thu nhập" (`#income`), "Ca mẫu" (`#templates`), "Cài đặt" (`#settings`); the address hash opens
  the dialog (like `#stats`).
- **Income dialog** (wide, `work-income.js`): year switch; totals of the year (forecast and actual) with the four
  components and gross ("Tổng trước thuế (ước tính)"); a 12-month list or CSS bars (stacked components) with each
  month's actual / forecast and the recorded pay; by place; notices (minimum wage first); thresholds (level badge,
  message, source link, the `basis` text); the pay records section of the year (list with estimate and difference,
  add/edit/delete form); `incomeDisclaimer` and `disclaimer`. Hours shown with `WorkFormat`-like helpers of
  work-view.js.
- **Templates dialog** (`work-templates.js`): list (weekday chips, time, place colour, active switch), form, "Áp dụng
  ca mẫu" (date range, templates checkboxes, PREVIEW list with statuses and checkboxes for OK items, warnings, the
  WMSG-05 confirm dialog, APPLY) — reuse the copy-week dialog's pieces.
- **Settings dialog** (`work-settings.js`): "Nhắc trên chuông thông báo" switch (explains what is sent: no hours);
  calendar: "Tải file lịch (.ics)" (download link with from/to), "Tạo đường dẫn đăng ký lịch" → shows the URL once
  with "Sao chép", "Mở bằng ứng dụng lịch" (webcal), Google Calendar link
  (`https://calendar.google.com/calendar/r?cid=` + encoded webcal URL), the warning "Ai có đường dẫn này cũng xem được
  giờ làm và tên nơi làm của bạn." and "Tắt đường dẫn" (DELETE, ask dialog).
- **Home card** (`home.js`): side card "Giờ làm tuần này" for Members: after the Home draws, call
  `GET /api/me/work/summary` (client.js `workSummary()`), show only when `hasPlaces`: this week Monday–Sunday (forecast of 28 h,
  status colour), pending count ("{n} ca chờ xác nhận"), next shift, link "Mở Sổ làm thêm" → `/work`; any error →
  card stays hidden. Drawn through the Home's `safely` pattern.
- **Guide 39** (`guide-browse.js`): on the guide page with id 39 (constant `WORK_GUIDE_ID`), Members get a button
  "Theo dõi giờ làm" → `/work` next to the member actions; guests and staff nothing.
- Every API text through `esc()`; 320, 375, 768, 1024, 1440 px without sideways scroll; dialogs keyboard-usable (focus
  trap of `<dialog>`, Escape); `aria-live` for results.

## 11. Regulatory figures (verified 16/12/2026, seeded by V34)

- 地域別最低賃金 FY2023–FY2026, 47 prefectures: MHLW revision history `https://www.mhlw.go.jp/content/11200000/001756130.xlsx`
  (FY2023–FY2025, cross-checked with `https://saiteichingin.mhlw.go.jp/table/page_list_past.html`), FY2026 list
  `https://www.mhlw.go.jp/content/11200000/001753404.pdf` (cross-checked with the Excel and
  `https://saiteichingin.mhlw.go.jp/table/page_list_nationallist.php`); 0 differences by script. Tokyo 1,113 (2023-10-01),
  1,163 (2024-10-01), 1,226 (2025-10-03), 1,280 (2026-10-01).
- 労働基準法 第37条 (e-Gov, version in force 2026-07-17): overtime ≥ 25 % (政令 平成6年第5号), night 22:00–5:00 ≥ 25 %;
  施行規則 第20条: night + overtime ≥ 50 %. Beyond 60 overtime hours a month ≥ 50 % (not modelled).
- 国税庁 タックスアンサー No.1800: salary-only resident, no income tax up to 178万円 (令和8年分), 160万円 (令和7年分), 103万円
  (令和2–6年分). 年末調整Q&A 問5: 勤労学生控除 needs salary ≤ 163万円 (2026), ≤ 150万円 (2025).
- No.2582: commuting allowance by public transport untaxed up to 150,000 yen a month.
- 日越租税協定 does not exempt students' part-time pay (NTA 質疑応答事例 源泉所得税 06/62): no "miễn thuế" anywhere.

## 12. Decisions applied (to add to the design's decision log, "chờ duyệt")

D-17 overtime estimate (daily first, then weekly Mon–Sun on the rest, later shifts carry it, 25 %, no 60 h rule) ·
D-18 undeclared night break = outside the night window as far as it fits, flagged "ước tính" · D-19 exact numerators,
half up once per (month, place, component), month = start date · D-20 transport per working day per place · D-21 night
and overtime premiums add up · D-22 minimum wage by the place's prefecture, VERIFIED rows only, never blocks · D-23
templates make ordinary PLANNED shifts with preview and confirmation · D-24 reminders at 9:00 JST on the bell only, on
by default, no hours in the text, LIMIT_EXCEEDED of the next 14 days, pending shifts at most weekly · D-25 calendar by
download and a revocable private link (hash stored, no notes or money) · D-26 thresholds compared with forecast (or
recorded pay) minus transport ≤ 150,000 a month; BELOW / NEAR (≥ 90 %) / OVER; never "miễn thuế" · D-27 pay records
typed by the member replace the estimate for the threshold comparison · D-28 regulation rows are append-only versions,
only the latest deletable · D-29 the wage given when a place is created applies "từ đầu".
Added by the lead at integration (16/12): D-30 deleting a place that still has shifts, pay records or shift templates
needs the second "yes" (WMSG-10 data `{code, shiftCount, payRecordCount, templateCount}`; with pay records or
templates: "Nơi làm này còn {1 ca, 1 bảng lương và 1 ca mẫu}. Xóa nơi làm sẽ xóa cả các mục đó."), so typed payslip
figures never go unasked; with shifts only the Phase 1 text stays.

## 13. Messages

WMSG-12 404 "Không tìm thấy mức lương này." · WMSG-13 409 "Nơi làm này đã có mức lương áp dụng từ {dd/MM/yyyy|đầu}."
(data `{code, wageId}`) · WMSG-14 404 "Không tìm thấy ca mẫu này." · WMSG-15 404 "Không tìm thấy bảng lương này." ·
WMSG-16 409 "Tháng {MM/yyyy} của “{place}” đã có bảng lương." (data `{code, recordId}`) · WMSG-17 404 (public calendar)
"Liên kết lịch không còn dùng được." · WMSG-18 404 · WMSG-19 409 · WMSG-20 409 · WMSG-21 409 · WMSG-22 409 (Admin, §9).
Phase 1 codes keep their meaning (WMSG-05 confirmation, WMSG-08 schedule changed, WMSG-11 not migrated).

## 14. Tests required

- Core: unit tests of every class of `income/`, `TemplateExpander`, `IcsWriter`, `LaborWeekHoursRule` (+ engine
  integration), a property test of overtime (Σ overtime ≤ Σ worked; daily part per date = max(0, date total − 480);
  no minute counted twice), the forbidden-phrase scan of every new message.
- Backend (member): flow tests (MockMvc, `WorkTestSupport`) of every new endpoint: happy path, every 400 field, 404 of
  another member's place / wage / template / record (IDOR), 409s, guest 401, staff 403, module off 404, history of wages
  (October unchanged after a November raise, end to end through `/income`), night break validation, templates
  preview/apply/confirm/token mismatch, pay records vs estimate, overview income, summary, account deletion of every new
  table, `WorkSqlErrors` on a database without V33 columns (a scratch database stopped at V32, like
  `WorkBeforeMigrationFlowTest` stops at V31).
- Regulation: alert job (each kind, once only, weekly pending, reminders off, locked/staff accounts skipped, no hours in
  content, marks cleaned), notification link `/work`, settings, calendar download and feed (token form, revoked token,
  locked account, rate limit, headers, no note), Admin API (each table: list, create, conflicts, value kinds, delete
  rules, activity log rows, member 403, guest 401), Admin page route (`PageAccessFlowTest` style check).
- Frontend: Node tests of `work-money.js` and the new parts of `work-view.js`; a manual check list in the report.
- QA: black-box flow tests per feature against this contract (§6–§9) and `work-qa2.test.mjs`; privacy checks (no
  money/hours in logs or notifications, IDOR on every id, calendar feed of another member).

## 15. Report (every agent, at the end)

1. Files changed (paths) and what each does, in a few lines.
2. Commands run, exit codes, test counts (per class for flow tests), with the database name used.
3. Deviations from this contract and why; changes you need in files you do not own.
4. Open questions and known limits.
