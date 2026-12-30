# Sổ làm thêm — Implementation contract: monthly payslip estimate after tax ("Bảng lương tháng")

> **Storage since V48 / V59 (29/12/2026, database slimming K11; the user approved D-01…D-30):** `work_member_settings`,
> `work_vacations` and `work_alert_marks` are columns of `work_books`; `work_shift_templates` is `work_places.templates`;
> `work_rule_versions`, `work_min_wages` and `work_income_thresholds` are `work_rules`. The API is unchanged. Where this
> file names an old table, read the new place (`docs/database/database-design.md`, section 15).

Companion of the Phase 1 analysis `docs/contribution/so-lam-them-luong-sau-thue-phase-1.md` (read §2 AS-IS, §4 tax
evidence, §5 TO-BE, §13 decisions) and of the two earlier contracts of the module
(`so-lam-them-hop-dong-trien-khai.md`, `so-lam-them-hop-dong-phase-2-3.md`: their ground rules still hold). This file is
binding for every agent of this work (22/12/2026): **where the documents differ, this file wins.** A question this file
does not answer goes to the lead; never guess a tax rule.

The user approved Phase 1 by its recommendations (Q-01 A … Q-16 A, Q-12 B). One refinement (§1): the employer side has
three insurances instead of one "social insurance" line, closer to FR-05.

---

## 0. Ground rules (every agent)

1. **No new table.** The user forbade new tables. The only schema change is `V45__work_payroll_settings.sql`: three
   `JSON NULL` columns on existing tables (§4). Never edit V1–V44.
2. **Never touch the shared database** (103.140.249.78) and never start an app against it. Tests run on your own local
   database only: `-Dwork.test.db=asvsj_work_<agent>_20261222` (created by Flyway). Never open or print
   `application*.properties` (they hold passwords); copying the git-ignored file into your workspace with `cp` is fine.
3. **Workspace:** your own clone `…/scratchpad/pay/wsp-<agent>` of the baseline commit. Work only there. Do not commit,
   branch, push or touch the user's checkout. The lead merges by file (§10 ownership): touch only the files you own; a
   change you need in a file you do not own → ask the lead (SendMessage is not available to you: write it in your
   report under "Requests to the lead", and keep going with a stub).
4. **FINAL signatures:** every public type and signature of `feature/work/payroll` in the baseline is FINAL (the core
   agent fills the bodies). Adding a private/package helper is free; changing a FINAL signature needs the lead.
5. **Money is `long` yen.** Never `double`/`float`/`BigDecimal` for money. 3.063 % = `base * 3063 / 100000` (floor).
6. **No tax number is invented.** Expected values in tests come from the official tables (§5 cites rows), never from
   running the code under test. Write the source row in a comment next to each expected value.
7. **Nothing from the Internet at run time or in tests.** No new Maven dependency, no npm package.
8. **Privacy:** never log hours, money, notes or settings values; every SQL statement is scoped by the member's
   `user_id`; another member's id answers 404 like a missing one.
9. **Wording (§7.5):** no message may contain `WorkWarnings.FORBIDDEN_PHRASES` nor "miễn thuế", "không phải nộp thuế",
   "không cần nộp thuế", "không bị đánh thuế"; "thực nhận" appears only inside `WorkWarnings.PAYROLL_ALLOWED_PHRASES`,
   which the server sends; **front-end files never contain the string "thực nhận"**.
10. **Files keep their line endings** (the repository's working files are CRLF): edit with the Edit tool, never `sed -i`
    on an existing file. New files may be LF.
11. **Tools:** Maven = `/c/Users/A/.m2/wrapper/dists/apache-maven-3.9.16/0daed3be3ebd1c706f0e69e8b07c6b73f5cc4ea3dfce72a8d0ec2e849ca2ddb0/bin/mvn.cmd`
    with `-o` (offline). Node ≥ 20 for `node --test`. Add `-Dwork.test.pool=4` (several agents share one MySQL).
12. **Report honestly:** every test claim in your final report quotes the exact command, its exit code and the
    "Tests run: N, Failures: F, Errors: E, Skipped: S" line (or Node's `# pass`/`# fail`). A test you did not run is
    reported as not run.
13. Vietnamese for every UI text; English for code, identifiers, comments.

---

## 1. Decisions applied

| Q | Applied |
|---|---|
| Q-01 | A: V45 adds `work_places.payroll_settings`, `work_member_settings.tax_settings`, `work_pay_records.deductions` (JSON NULL, `CHECK (JSON_VALID(…))`). Applying V45 to the shared database is **not** part of this work. The application keeps working without V45: only the payroll features answer 503 WMSG-11 (§6.6). |
| Q-02 | A: the card shows `WorkWarnings.NET_ESTIMATE_LABEL` "Lương thực nhận dự kiến" and the disclaimer `PAYROLL_DISCLAIMER`, both sent by the server. |
| Q-03 | A: the tax line's label comes from the table of the year (`labelVi`): 2026 "Thuế thu nhập và thuế phục hưng", 2027 "Thuế thu nhập, thuế phục hưng và thuế quốc phòng". |
| Q-04 | A: column not declared → INCOMPLETE, no number. |
| Q-05 | A: pay month = work month + `payMonthOffset` (0, 1, 2); not declared → 0 + warning PAY_MONTH_ASSUMED. No 締め日. |
| Q-06 | A: NON_RESIDENT → UNSUPPORTED. |
| Q-07 | A: tables for payments in 2026 and 2027 only; other years → UNSUPPORTED (NO_TABLE). |
| Q-08 | A: one setting for every month; months with a pay record show the real numbers next to the estimate. |
| Q-09 | A: MONTHLY only; OTHER → UNSUPPORTED. |
| Q-10 | A, refined: the place declares **three** insurances it may withhold (健康保険 HEALTH_INSURANCE, 厚生年金 PENSION_INSURANCE, 雇用保険 EMPLOYMENT_INSURANCE) plus resident tax and "other"; the member declares 国民健康保険 and 国民年金, which are never withheld. |
| Q-11 | A: monthly resident-tax amount declared on the place; a pay record's amount overrides it. |
| Q-12 | **B**: base ≥ 740,001 yen → UNSUPPORTED (ABOVE_TABLE). The row "exactly 740,000" is in the table. |
| Q-13 | 乙 below the first row = floor(base × 3.063 %) — to be confirmed by the tax-data agent (V-01); if the official text says otherwise, the lead changes this line. |
| Q-14 | A: no holiday premium; such pay comes in through the pay record's gross / `nontaxableOtherYen`. |
| Q-15 | A: no annual tax, refund or next year's resident tax; notes only (§7.3). |
| Q-16 | A: tables are versioned JSON files in the code (§5), not editable on the Admin page. |

---

## 2. Calculation (FR-01 … FR-07)

### 2.1 Inputs

- **Lines:** `WorkIncomeService.reports(userId, from, to, …).forecast().lines()` for the work months
  `(year−1)-11 … year-12` (forecast = every non-cancelled shift; the existing gross calculation is not changed). One
  `IncomeLine` = (work month, place).
- **Records:** the member's pay records (`work_pay_records`) of the same work months. A record is keyed by
  (`work_month`, place): the pay for the shifts worked in that month at that place.
- **Settings:** `PlacePayroll` of every place (`payroll_settings`, EMPTY when NULL), `MemberTax`
  (`tax_settings`, EMPTY when NULL or no settings row).

### 2.2 Grouping into slips

1. Every (work month W, place P) that has an estimate line or a pay record is a **part**.
2. **Source** of P: `S = P.paySourcePlaceId` when it is set and names another place of the member that has no source of
   its own; otherwise `S = P`. The calculation uses **S's** settings for everything (offset, period, column, deductions).
3. **Pay month** of the part = W + `S.payMonthOffset` months (null → 0, `payMonthAssumed = true`).
4. A **slip** = all parts with the same (pay month, source). Only pay months of the requested year are returned.
5. For each part: a pay record exists → its `grossYen` and `transportYen` (null → 0) replace the estimate's; otherwise
   the estimate line's `grossYen()` and `transportYen`. `basis` = ESTIMATE (no part has a record), RECORDED (every part
   has one), MIXED.

### 2.3 One slip

```text
gross        = Σ parts' gross
transport    = Σ parts' transport
cap          = RuleBook COMMUTE_NONTAX amount at payMonth-01 (absent → 0)
nonTaxable   = min(gross, min(transport, cap) + Σ records' nontaxableOtherYen)
taxable      = gross − nonTaxable                                    ("Thu nhập chịu thuế")
items        = RESIDENT_TAX, HEALTH_INSURANCE, PENSION_INSURANCE, EMPLOYMENT_INSURANCE, OTHER, each resolved by §2.5
socialIns    = health + pension + employment (NOT_APPLICABLE = 0); null if one is UNKNOWN
base         = max(0, taxable − socialIns); null if socialIns is null         (BASE_CLAMPED warning when it was < 0)
withholding  = §2.4 lookup
total        = Σ of the 6 lines (NOT_APPLICABLE = 0) when every line is AMOUNT, NONE or NOT_APPLICABLE, else null
net          = gross − total, only when status = COMPLETE (NEGATIVE_NET warning when < 0); NO_INCOME → 0; else null
```

Taxes are per slip: two sources are never added before the lookup (FR-07, BR-TAX-09); two places with the same source
are (TC-12). Separately paid items never enter a slip (§2.7).

### 2.4 Withholding lookup and status

Checks, all collected (a slip lists every reason, not only the first):

| Condition | Reason code (§7.1) | Kind |
|---|---|---|
| member residency null | RESIDENCY_UNKNOWN | INCOMPLETE |
| member residency NON_RESIDENT | NON_RESIDENT | UNSUPPORTED |
| S.payPeriod null | PAY_PERIOD_UNKNOWN | INCOMPLETE |
| S.payPeriod OTHER | PAY_PERIOD_OTHER | UNSUPPORTED |
| no table for the pay month's year | NO_TABLE | UNSUPPORTED |
| S.withholdingColumn null | COLUMN_UNKNOWN | INCOMPLETE |
| KOU and S.dependents null | DEPENDENTS_UNKNOWN | INCOMPLETE |
| KOU and S.workingStudent null | WORKING_STUDENT_UNKNOWN | INCOMPLETE |
| a line resolved UNKNOWN (§2.5) | RESIDENT_TAX_UNKNOWN, HEALTH_INSURANCE_UNKNOWN, PENSION_INSURANCE_UNKNOWN, EMPLOYMENT_INSURANCE_UNKNOWN, OTHER_DEDUCTION_UNKNOWN | INCOMPLETE |
| lookup ABOVE_TABLE | ABOVE_TABLE | UNSUPPORTED |
| lookup TOO_MANY_DEPENDENTS (count > 7) | TOO_MANY_DEPENDENTS | UNSUPPORTED |

The lookup runs when residency is RESIDENT, period MONTHLY, a table exists, the column is known (and for 甲 dependents
and workingStudent), and `base` is known. `count` = dependents + (workingStudent ? 1 : 0). Result:
- ROW / BELOW_FIRST_ROW → `withholding.state` AMOUNT (yen > 0) or NONE (0), `source` TABLE, `rule` set, row bounds set
  for ROW.
- not run → `state` UNSUPPORTED when an UNSUPPORTED reason concerns it (NON_RESIDENT, PAY_PERIOD_OTHER, NO_TABLE,
  ABOVE_TABLE, TOO_MANY_DEPENDENTS), else UNKNOWN; `yen` null.

**Slip status:** `gross == 0` → NO_INCOME (reasons empty, every line NONE with yen 0 except NOT_APPLICABLE ones, total 0,
net 0); else any UNSUPPORTED reason → UNSUPPORTED; else any INCOMPLETE reason → INCOMPLETE; else COMPLETE.

Lookup rule (`WithholdingTaxCalculator`): `base < firstLower` → BELOW_FIRST_ROW (甲: `belowFirstRow.kou[count]` = 0;
乙: `floor(base × otsuPer100000 / 100000)`); `lower ≤ base < upper` of a row → that row (甲 column `count`, or 乙);
`base ≥ supportedBelow` (740,001) → ABOVE_TABLE; 甲 with count > 7 → TOO_MANY_DEPENDENTS (checked first). The tables
already include the surtax: **never multiply by 1.021** (TC-19).

### 2.5 Resolving a deduction line

For item X of a slip, first match wins:
1. **Recorded:** some pay record of the slip has `deductions.X` non-null → `yen` = Σ of those values, `state` AMOUNT
   (> 0) or NONE (0), `source` RECORDED.
2. **Place setting** of S: `DEDUCTED` → `yen` = monthlyYen, AMOUNT/NONE, `source` SETTINGS (monthlyYen null cannot be
   stored; read defensively as UNKNOWN). `NOT_APPLICABLE` → state NOT_APPLICABLE, `yen` null, `source` SETTINGS.
3. **Resident tax only, from the member:** member residentTax NOT_YET → NONE, yen 0, `source` MEMBER; SEPARATE →
   NOT_APPLICABLE, `source` MEMBER (it is listed under "Đóng riêng").
4. Otherwise UNKNOWN (`yen` null, `source` null) and the matching *_UNKNOWN reason.

Mapping of X to the pay record field: RESIDENT_TAX `residentTaxYen`, HEALTH_INSURANCE `healthInsuranceYen`,
PENSION_INSURANCE `pensionYen`, EMPLOYMENT_INSURANCE `employmentInsuranceYen`, OTHER `otherYen`. The recorded
`incomeTaxYen` is **never** used in the estimate; it is shown in `recorded`.

The WITHHOLDING_TAX line = the lookup (`label` = table's `labelVi`, or "Thuế thu nhập khấu trừ tại nguồn" when there is
no table), `source` TABLE when it has a number.

### 2.6 Month summary

`status` = worst slip status by UNSUPPORTED > INCOMPLETE > COMPLETE > NO_INCOME (no slip → NO_INCOME).
`grossYen` = Σ gross. `withholdingYen`, `deductionsYen`: Σ when every slip has it, else null. `netEstimateYen`: Σ when
every slip is COMPLETE or NO_INCOME, else null (no slip → 0). `recordedNetYen`: Σ of slips' `recorded.netYen` that are
non-null, null when none. `slipCount`.

### 2.7 Separately paid ("Đóng riêng", never in a slip)

| code | from | state |
|---|---|---|
| RESIDENT_TAX | member residentTax | SEPARATE (yen = residentTaxSeparateYen or null, per INSTALLMENT), PAYROLL (yen null, per null), NONE (NOT_YET), UNKNOWN (null) |
| NATIONAL_HEALTH_INSURANCE | member nationalHealthInsurance | SEPARATE (yen = monthlyYen or null, per MONTH), DEFERRED (EXEMPTED_OR_DEFERRED), NOT_APPLICABLE, UNKNOWN |
| NATIONAL_PENSION | member nationalPension | same as above |

Never set EXEMPTED_OR_DEFERRED automatically because the member is a student (FR-05).

### 2.8 Warnings (non-blocking, on the slip)

PAY_MONTH_ASSUMED (offset null), MULTIPLE_KOU (the member has ≥ 2 sources whose column is KOU — places without their own
source; on each KOU slip), NO_WAGE (a part's estimate line has `minutesWithoutWage > 0`), BASE_CLAMPED, NEGATIVE_NET.

### 2.9 Ordering

Slips of a month by `sourceName` (`String.CASE_INSENSITIVE_ORDER`) then `sourcePlaceId`; `places` of a slip: the source
first, then by name then id; `workMonths` oldest first. Months January … December.

---

## 3. Core API (package `com.sep490.vsa.feature.work.payroll`, Spring-free)

The baseline holds every public type with javadoc; read them, they are part of this contract.

- 3.1 Enums: `WithholdingColumn`, `TaxResidency`, `PayPeriod`, `DeductionMode`, `ResidentTaxStatus`, `SeparateStatus`.
- 3.2 Settings records: `Deduction`, `PlacePayroll`, `SeparateCost`, `MemberTax`, `RecordedDeductions`, `RecordedPay`.
- 3.3 Tables: `WithholdingTable` (+ `Row`), `WithholdingTables` (`fromClasspath`, `parse`, `of`, `forYear`, `all`),
  `WithholdingResult`, `WithholdingTaxCalculator.compute(table, column, count, baseYen)`.
- 3.4 `PayrollRequest`, `PayrollCalculator.compute(request)`.
- 3.5 `Payroll` (results, JSON-ready).
- The core agent adds `PayrollTexts` (package-private or public final class) holding every text of §7.1–7.4; the backend
  and the tests use its constants rather than copies.

---

## 4. Storage: V45 (`V45__work_payroll_settings.sql`)

```sql
ALTER TABLE work_places         ADD COLUMN payroll_settings JSON NULL, ADD CONSTRAINT ck_wp_payroll_json CHECK (payroll_settings IS NULL OR JSON_VALID(payroll_settings));
ALTER TABLE work_member_settings ADD COLUMN tax_settings     JSON NULL, ADD CONSTRAINT ck_wms_tax_json    CHECK (tax_settings IS NULL OR JSON_VALID(tax_settings));
ALTER TABLE work_pay_records    ADD COLUMN deductions       JSON NULL, ADD CONSTRAINT ck_wpr_deductions_json CHECK (deductions IS NULL OR JSON_VALID(deductions));
```
(comments in the file explain why: no new table, Q-01; constraint names must not clash with existing ones: `ck_wp_*`,
`ck_wpr_values` exist.) Every detail rule is checked in Java (§6). Values are written by the application with
Jackson in the shapes below; unknown keys in stored JSON are ignored on read.

### 4.1 `payroll_settings` (= `PlacePayroll`)

```json
{"paySourcePlaceId": 14, "payPeriod": "MONTHLY", "payMonthOffset": 1, "withholdingColumn": "KOU", "dependents": 0,
 "workingStudent": false,
 "residentTax": {"mode": "DEDUCTED", "monthlyYen": 5700}, "healthInsurance": {"mode": "NOT_APPLICABLE"},
 "pensionInsurance": {"mode": null}, "employmentInsurance": {"mode": "NOT_APPLICABLE"}, "otherDeduction": {"mode": null}}
```
Every key optional (absent = null = "Chưa xác định"). `monthlyYen` only kept with DEDUCTED.

### 4.2 `tax_settings` (= `MemberTax`)

```json
{"residency": "RESIDENT",
 "residentTax": {"status": "SEPARATE", "separateYen": 9000},
 "nationalHealthInsurance": {"status": "PAID_SEPARATELY", "monthlyYen": 2000},
 "nationalPension": {"status": "EXEMPTED_OR_DEFERRED"}}
```
A member with no `work_member_settings` row reads EMPTY; saving creates the row (alerts default on, as today).

### 4.3 `deductions` (= `RecordedDeductions`)

```json
{"incomeTaxYen": 2420, "residentTaxYen": 5700, "healthInsuranceYen": null, "pensionYen": null,
 "employmentInsuranceYen": 0, "otherYen": null, "nontaxableOtherYen": null}
```
Stored NULL when every field is null.

---

## 5. Tax data files

### 5.1 Files

`src/main/resources/work/tax/index.json` = `{"files": ["withholding-2026.json", "withholding-2027.json"]}`, and one file
per year:

```json
{
  "format": 1, "taxYear": 2026, "version": "2026.1",
  "titleJa": "令和8年分 源泉徴収税額表 月額表", "labelVi": "Thuế thu nhập và thuế phục hưng",
  "surtax": ["RECONSTRUCTION"], "paymentsFrom": "2026-01-01", "paymentsTo": "2026-12-31",
  "sourceUrl": "https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf",
  "sheetUrl": "<the official spreadsheet actually used>",
  "legalBasis": "平成24年3月31日財務省告示第115号別表第一（令和7年4月30日財務省告示第122号改正）", "verifiedOn": "2026-12-22",
  "belowFirstRow": {"kou": [0,0,0,0,0,0,0,0], "otsuPer100000": 3063, "otsuRounding": "FLOOR"},
  "rows": [[105000,107000,170,0,0,0,0,0,0,0,3800], …, [740000,740001,71680,65210,58750,52290,45810,39350,32890,26410,259200]]
}
```
Row = `[lower, upper, 甲0, 甲1, 甲2, 甲3, 甲4, 甲5, 甲6, 甲7, 乙]`, one row per line in the file. 2027: `labelVi` "Thuế thu
nhập, thuế phục hưng và thuế quốc phòng", `surtax` `["RECONSTRUCTION","DEFENSE"]`, first row 111,000.

The baseline holds **provisional** files (`version` "…-provisional", raw `pdftotext` order, not cross-checked; about 6
rows per year between 340,000 and 410,000 are doubtful). They exist only so the other agents can run; the tax-data agent
replaces them. No test may take an expected value from them.

### 5.2 Generation (tax-data agent, once a year)

`tools/tax/` holds a Node script (no npm package) that reads the official spreadsheet (xlsx = zip; extract with `tar`)
and the PDF text (`pdftotext -raw` and `-layout`, Xpdf 4 is installed), and writes the JSON only when **every cell agrees
between the spreadsheet and at least one PDF extraction, and every disagreement between the two PDF extractions is
settled by the spreadsheet** (list them in the report). Plus a README: sources, commands, how to add next year.

### 5.3 Checks at load (`WithholdingTables.parse`; failure = IllegalStateException naming file and rule)

format == 1; taxYear = year of paymentsFrom = year of paymentsTo; paymentsFrom = taxYear-01-01, paymentsTo =
taxYear-12-31; non-blank version, titleJa, labelVi, sourceUrl, sheetUrl, legalBasis; verifiedOn an ISO date; surtax
non-empty, values in {RECONSTRUCTION, DEFENSE}; belowFirstRow.kou = 8 zeros; otsuPer100000 in 1…100000; otsuRounding ==
"FLOOR"; rows ≥ 2, each exactly 11 non-negative integers; lower < upper; rows contiguous (upper of one = lower of next);
the last row is [740000, 740001]; every column non-decreasing from row to row; within a row 甲0 ≥ 甲1 ≥ … ≥ 甲7; index
lists ≥ 1 file; no two files of one taxYear. Any other key is ignored.

---

## 6. API (under `/api/me/work`, Members only: `MemberGuard`, staff 403 MSG18, guests 401, `app.work.enabled`)

All answers `ApiResponse`; validation errors 400 `WorkInput.INVALID` with every problem in `fields` (keys below).
Numbers must be JSON integers (`4.5`, `"4"`, `true` → the field's message).

### 6.1 `GET /payroll?year=`

`year` as `/income` (`WorkIncomeService.year`: 4 digits, 2000 … next Japan year, blank = this year, else 400
`fields.year` "Năm không hợp lệ."). Answer (`WorkDtos.PayrollView`):

```json
{"year": 2026, "today": "2026-12-22",
 "months": [Payroll.Month × 12],
 "separatelyPaid": [Payroll.SeparateItem × 3],
 "notes": [Payroll.Message …],
 "datasets": [Payroll.Dataset of every known table, oldest first],
 "memberSettingsSaved": false,
 "labels": {"netEstimate": "Lương thực nhận dự kiến",
            "states": {"NONE": "Không phát sinh", "NOT_APPLICABLE": "Không áp dụng", "UNKNOWN": "Chưa xác định", "UNSUPPORTED": "Chưa hỗ trợ"},
            "statuses": {"COMPLETE": "Đủ thông tin", "INCOMPLETE": "Chưa đủ thông tin", "UNSUPPORTED": "Chưa hỗ trợ", "NO_INCOME": "Không có thu nhập"},
            "separateStates": {"SEPARATE": "Đóng riêng", "PAYROLL": "Trừ qua lương", "NONE": "Không phát sinh", "DEFERRED": "Được miễn hoặc hoãn", "NOT_APPLICABLE": "Không áp dụng", "UNKNOWN": "Chưa xác định"}},
 "disclaimer": "<WorkWarnings.DISCLAIMER>", "payrollDisclaimer": "<WorkWarnings.PAYROLL_DISCLAIMER>"}
```
`Payroll.*` serialise as their record components (see `Payroll.java`). Read-only, one transaction.

### 6.2 `GET /places/{id}/payroll`, `PUT /places/{id}/payroll`

GET → `{placeId, placeName, archived, settings: <§4.1 with every key present, null when unknown>, sharedBy: [{id,
name}], sourceOptions: [{id, name}], otherKouSources: [{id, name}]}`. `sharedBy` = places whose paySourcePlaceId is this
place; `sourceOptions` = the member's other places (archived too) that have no paySourcePlaceId themselves;
`otherKouSources` = other sources (places without a source) whose column is KOU (for the V-03 hint). Unknown / other
member's place → 404 WMSG-01. Archived places allowed.

PUT body = the whole §4.1 object (absent key = null). Answer = the GET shape + `"changed": true|false` (false and no
write when the stored JSON equals the new one). Validation (`fields` keys and messages):

| key | rule | message |
|---|---|---|
| `payPeriod` | null, MONTHLY, OTHER | "Hãy chọn cách trả lương." |
| `payMonthOffset` | null, 0, 1, 2 | "Tháng trả lương phải là 0, 1 hoặc 2 tháng sau tháng làm." |
| `withholdingColumn` | null, KOU, OTSU | "Cột thuế phải là 甲 hoặc 乙." |
| `dependents` | null, 0 … 7 | "Số người phụ thuộc phải từ 0 đến 7." |
| `workingStudent` | null, true, false | "Giá trị không hợp lệ." |
| `<item>.mode` (`residentTax`, `healthInsurance`, `pensionInsurance`, `employmentInsurance`, `otherDeduction`) | null, DEDUCTED, NOT_APPLICABLE | "Hãy chọn “Trừ qua lương” hoặc “Không áp dụng”." |
| `<item>.monthlyYen` | DEDUCTED → required integer 0 … 1,000,000; other modes → dropped | missing: "Hãy nhập số tiền trừ mỗi tháng."; else "Số tiền mỗi tháng phải là số nguyên từ 0 đến 1.000.000 yên." |
| `<item>` | an object or null | "Giá trị không hợp lệ." |
| `paySourcePlaceId` | null, or a place of the member | not the member's / unknown: "Nơi làm này không có trong sổ của bạn."; itself: "Không thể chọn chính nơi làm này."; the chosen place has its own source: "Nơi làm được chọn cũng đang trả chung với nơi khác; hãy chọn nơi trả lương chính."; this place is the source of others (`sharedBy` non-empty): "Nơi làm này đang là nguồn trả lương chung của nơi khác." |
| body | a JSON object | `fields.body` "Dữ liệu gửi lên không hợp lệ." |

Write under the member's users row lock (`MemberGuard.lockMember`, READ COMMITTED) like other place writes. Deleting a
place (`DELETE /places/{id}`) also sets `paySourcePlaceId` to null in every other place of the member that pointed to it,
in the same transaction.

### 6.3 `GET /tax-settings`, `PUT /tax-settings`

GET → `{settings: <§4.2 with every key present>, saved: true|false}`. PUT body = whole §4.2 object → same shape +
`changed`. Validation:

| key | rule | message |
|---|---|---|
| `residency` | null, RESIDENT, NON_RESIDENT | "Hãy chọn tình trạng cư trú." |
| `residentTax.status` | null, NOT_YET, PAYROLL, SEPARATE | "Hãy chọn tình trạng thuế cư trú." |
| `residentTax.separateYen` | SEPARATE → optional integer 0 … 1,000,000; others → dropped | "Số tiền mỗi kỳ phải là số nguyên từ 0 đến 1.000.000 yên." |
| `nationalHealthInsurance.status`, `nationalPension.status` | null, PAID_SEPARATELY, EXEMPTED_OR_DEFERRED, NOT_APPLICABLE | "Hãy chọn tình trạng đóng bảo hiểm." |
| `…monthlyYen` | PAID_SEPARATELY → optional integer 0 … 200,000; others → dropped | "Số tiền mỗi tháng phải là số nguyên từ 0 đến 200.000 yên." |
| `residentTax`, `nationalHealthInsurance`, `nationalPension` | object or null | "Giá trị không hợp lệ." |
| body | object | `fields.body` "Dữ liệu gửi lên không hợp lệ." |

`PUT /settings` (alerts) is unchanged and keeps `tax_settings`.

### 6.4 Pay records (additive)

`POST /pay-records` and `PUT /pay-records/{id}` accept an optional `deductions` object (§4.3). `PUT` without the key
keeps the stored deductions; `"deductions": null` or an object with every field null clears them. Every answer's
`PayRecord` gains `deductions` (object, or null). Validation:

| key | rule | message |
|---|---|---|
| `deductions.<field>` | null or integer 0 … 2,000,000 | "Số tiền phải là số nguyên từ 0 đến 2.000.000 yên." |
| `deductions` | Σ (incomeTax, residentTax, health, pension, employment, other) ≤ gross | "Tổng các khoản khấu trừ lớn hơn tổng lương." |
| `deductions.nontaxableOtherYen` | transport (0 when null) + nontaxableOther ≤ gross | "Tiền đi lại và khoản không chịu thuế lớn hơn tổng lương." |
| `deductions` | object or null | "Giá trị không hợp lệ." |

### 6.5 Unchanged

`GET /income`, `/overview`, `/summary`, `/export` (CSV), `/settings`, calendar, templates: byte-for-byte the same answers
as before for the same data (the existing tests must pass untouched, except where §9 says).

### 6.6 Database without V45

*Superseded on 29/12/2026: V48 needs V45, so `WorkPayrollSchema` and `WorkPayrollBeforeV45FlowTest` are gone; a database without
V45 or V48 answers 503 WMSG-11 (`WorkSqlErrors`, `WorkBeforeV48FlowTest`).*

`WorkPayrollSchema` (Spring bean) checks `information_schema.COLUMNS` of the current schema for the three columns;
cached, re-checked at most once a minute while missing. Missing → `/payroll`, `/places/{id}/payroll`, `/tax-settings`
answer 503 WMSG-11 (`WorkException.notMigrated()`); pay-record reads answer `deductions: null` and never select the
column; a pay-record write whose body holds a non-null `deductions` answers 503 WMSG-11 (without it, it works as
today); deleting a place skips the reference clean-up. `WorkSqlErrors` also recognises the three column names
(fallback). Test: on a database migrated to V44 only (`spring.flyway.target=44`).

---

## 7. Texts (exact; `PayrollTexts`)

### 7.1 Reasons (`Payroll.Message`, fix = where to fill)

| code | message | fix |
|---|---|---|
| RESIDENCY_UNKNOWN | Chưa khai bạn có phải là người cư trú (ở Nhật từ 1 năm trở lên) hay không. | MEMBER_SETTINGS |
| PAY_PERIOD_UNKNOWN | Chưa khai nơi làm trả lương theo tháng hay theo cách khác. | PLACE_PAYROLL |
| COLUMN_UNKNOWN | Chưa khai nơi làm khấu trừ thuế theo cột 甲 hay cột 乙. | PLACE_PAYROLL |
| DEPENDENTS_UNKNOWN | Chưa khai số người phụ thuộc ghi trên tờ khai 扶養控除等申告書. | PLACE_PAYROLL |
| WORKING_STUDENT_UNKNOWN | Chưa khai bạn có đăng ký 勤労学生 trên tờ khai 扶養控除等申告書 hay không. | PLACE_PAYROLL |
| RESIDENT_TAX_UNKNOWN | Chưa khai thuế cư trú (住民税) có bị trừ qua lương ở nơi làm này hay không. | PLACE_PAYROLL |
| HEALTH_INSURANCE_UNKNOWN | Chưa khai bảo hiểm y tế (健康保険) có bị trừ qua lương hay không. | PLACE_PAYROLL |
| PENSION_INSURANCE_UNKNOWN | Chưa khai bảo hiểm hưu trí (厚生年金) có bị trừ qua lương hay không. | PLACE_PAYROLL |
| EMPLOYMENT_INSURANCE_UNKNOWN | Chưa khai bảo hiểm thất nghiệp (雇用保険) có bị trừ qua lương hay không. | PLACE_PAYROLL |
| OTHER_DEDUCTION_UNKNOWN | Chưa khai các khoản khấu trừ khác (tiền nhà, tiền ăn…) ở nơi làm này. | PLACE_PAYROLL |
| NON_RESIDENT | Chưa hỗ trợ ước tính thuế cho người không cư trú (ở Nhật dưới 1 năm). | MEMBER_SETTINGS |
| PAY_PERIOD_OTHER | Chưa hỗ trợ lương nhận theo ngày hoặc theo tuần. Nếu bạn nhận lương mỗi tháng một lần (kể cả lương tính theo giờ), hãy đổi lại thành “Mỗi tháng một lần”. | PLACE_PAYROLL |
| NO_TABLE | Chưa có bảng thuế cho lương trả trong năm {yyyy}, nên chưa ước tính được thuế của tháng này. | null |
| ABOVE_TABLE | Lương sau bảo hiểm từ 740.001 yên trở lên trong một tháng: chưa hỗ trợ. | null |
| TOO_MANY_DEPENDENTS | Số người phụ thuộc (tính cả 勤労学生) lớn hơn 7: chưa hỗ trợ. | PLACE_PAYROLL |

### 7.2 Warnings

| code | message | fix |
|---|---|---|
| PAY_MONTH_ASSUMED | Chưa khai tháng trả lương; đang tạm coi lương được trả ngay trong tháng làm. | PLACE_PAYROLL |
| MULTIPLE_KOU | Bạn chọn cột 甲 ở nhiều nơi trả lương. Tờ khai 扶養控除等申告書 chỉ nộp cho một nơi; các nơi còn lại dùng cột 乙. | PLACE_PAYROLL |
| NO_WAGE | Có ca chưa có mức lương nên chưa được tính vào tổng lương. | null |
| BASE_CLAMPED | Bảo hiểm trừ qua lương lớn hơn thu nhập chịu thuế; số dùng để tra bảng thuế được tính là 0 yên. | null |
| NEGATIVE_NET | Các khoản khấu trừ lớn hơn tổng lương của tháng này. | PAY_RECORD |

### 7.3 Notes (`Payroll.Year.notes`, always these four, in this order, fix null)

| code | message |
|---|---|
| OVER_WITHHOLDING | Thuế bị trừ hằng tháng có thể cao hơn thuế của cả năm; phần trừ dư được trả lại khi điều chỉnh cuối năm (年末調整) hoặc khi tự khai thuế (確定申告). |
| PAY_DATE | Năm của bảng thuế theo ngày trả lương: lương làm tháng 12 nhưng trả tháng 1 năm sau dùng bảng thuế của năm sau. |
| TREATY | Điều 20 của hiệp định thuế Nhật – Việt chỉ áp dụng cho khoản tiền gửi từ nước ngoài để sinh sống và học tập; tiền làm thêm do nơi làm ở Nhật trả vẫn bị khấu trừ thuế. |
| NOT_INCLUDED | Bảng này không tính thuế cả năm, số tiền có thể được hoàn lại, hay thuế cư trú của năm sau. |

### 7.4 Labels

Lines: WITHHOLDING_TAX = table `labelVi` (no table: "Thuế thu nhập khấu trừ tại nguồn"); RESIDENT_TAX "Thuế cư trú
(住民税)"; HEALTH_INSURANCE "Bảo hiểm y tế (健康保険)"; PENSION_INSURANCE "Bảo hiểm hưu trí (厚生年金)";
EMPLOYMENT_INSURANCE "Bảo hiểm thất nghiệp (雇用保険)"; OTHER "Các khoản khấu trừ khác". Separately paid: RESIDENT_TAX
"Thuế cư trú tự nộp (住民税・普通徴収)"; NATIONAL_HEALTH_INSURANCE "Bảo hiểm y tế quốc dân (国民健康保険)";
NATIONAL_PENSION "Lương hưu quốc dân (国民年金)".

### 7.5 Wording check

A test of the core agent builds every message of §7.1–7.4 (all codes, years 2025–2028) and checks: not blank; after
removing every `PAYROLL_ALLOWED_PHRASES` occurrence, no `FORBIDDEN_PHRASES` and none of "miễn thuế", "không phải nộp
thuế", "không cần nộp thuế", "không bị đánh thuế", "thực nhận" (case-insensitive). The front agent's Node test scans the
new front files for the same list (including "thực nhận") with nothing allowed.

---

## 8. UI (`/work`, front agent)

Reuse the page's design system (`wk-dlg`, `wk-input`, `.seg`, `.note`, `<date-field>`, existing dialog patterns,
`esc()` for every API text). **The browser never computes money**: it shows the server's numbers (`lib/work-money.js`
formatting). Mobile first; check 320, 375, 768, 1024, 1440 px: no sideways scroll of the page.

1. **"Bảng lương tháng (ước tính)"** — a section of the "Thu nhập ước tính" dialog (`#dlg-income`), placed before
   "Bảng lương đã nhận". It loads `GET /payroll?year=<the dialog's year>`; a month picker (‹ month ›, default: this
   month when in the year, else January; months with slips marked); one card per slip, in this order (as the
   requirement's layout): heading = source name (+ the other places paid on it), pay month, the table's year and
   dataset ("Bảng thuế năm 2026 · 令和8年分 源泉徴収税額表 月額表" with a link to `sourceUrl`), status chip
   (`labels.statuses`), then:
   - "Tổng lương trước thuế" (gross; `basis` RECORDED/MIXED says "theo bảng lương đã nhập" for those parts)
   - "Thu nhập chịu thuế" (taxable; when nonTaxable > 0 a small line "đã trừ tiền đi lại / khoản không chịu thuế: N yên")
   - "CÁC KHOẢN KHẤU TRỪ": the tax line (label from the line), "Thuế cư trú", "Bảo hiểm" (the three insurance lines
     under one heading, each with its own state), "Các khoản khấu trừ khác"; each line shows the yen, or the state word
     from `labels.states` ("Không phát sinh" / "Không áp dụng" / "Chưa xác định" / "Chưa hỗ trợ").
     The tax line shows the row used ("tra dòng 149.000–151.000 yên, cột 甲 0 người") when present.
   - "Tổng khấu trừ", then `labels.netEstimate` with `netEstimateYen` — or, when null, "—" with the reasons as a list,
     each with a button opening the right form (`fix`: MEMBER_SETTINGS → tax settings; PLACE_PAYROLL → that source
     place's payroll form; PAY_RECORD → the pay record form of that month).
   - `recorded` (when present): "Theo bảng lương bạn nhập: tổng N yên, sau khấu trừ (差引支給額) M yên, thuế đã trừ T yên".
   - warnings as `.note` lines.
   Then a month total card (Σ of the summary: gross, deductions, net estimate or "—") when there are ≥ 2 slips, the
   "Đóng riêng (không trừ vào lương)" list (`separatelyPaid`, with `labels.separateStates`), the four notes, and the two
   disclaimers (the notes and disclaimers are no longer drawn since 22/12/2026, user decision; the API still sends them). Empty month: "Tháng này chưa có lương nào được trả." 503 WMSG-11 → the server's message in the section,
   the rest of the dialog unaffected.
2. **"Thuế và khấu trừ" of a place** — a button on each place (where the place is edited) opening a dialog
   (`GET|PUT /places/{id}/payroll`): "Trả chung bảng lương với…" (select: "Không, nơi này trả riêng" + `sourceOptions`;
   when set, the rest of the form is hidden with a line "Dùng thông tin thuế của …"); "Cách trả lương" (Theo tháng /
   Khác / Chưa biết); "Tháng trả lương" (Trong tháng làm / Tháng sau / 2 tháng sau / Chưa biết); "Cột thuế" 甲 / 乙 /
   Chưa biết with a "?" button opening the explanation: "甲 (kō): bạn đã nộp tờ khai 扶養控除等申告書 cho nơi làm này.
   Mỗi người chỉ nộp tờ khai cho một nơi. 乙 (otsu): các nơi làm còn lại; thuế bị trừ nhiều hơn, phần trừ dư có thể được
   trả lại khi tự khai thuế (確定申告)."; for 甲: "Số người phụ thuộc trên tờ khai" (0–7) and "Có đăng ký 勤労学生 trên tờ
   khai" (Có / Không / Chưa biết); five deduction items, each "Trừ qua lương" (+ "Số tiền mỗi tháng") / "Không áp
   dụng" / "Chưa biết" (maps to null). A never-saved form starts on "Chưa biết" everywhere (no guessing). Shows
   `otherKouSources` as a hint when 甲 is picked; field errors from `fields` under each field.
   **Changed 22/12/2026 (user request, "nhập thuận tiện nhất"; the API and what is stored are the same):** plain
   questions instead of tax terms. "Bạn nhận lương bao lâu một lần?" (Mỗi tháng một lần = MONTHLY / Theo ngày hoặc theo
   tuần = OTHER / Chưa biết) with the note that hourly pay received once a month is monthly, and under OTHER a line that
   it cannot be estimated; "Lương được trả vào tháng nào?"; "Bạn đã nộp tờ khai 扶養控除等申告書 cho nơi này chưa?" (Đã
   nộp (cột 甲) = KOU / Chưa, hoặc đã nộp cho nơi khác (cột 乙) = OTSU / Chưa biết); one question "Ngoài thuế thu nhập,
   bảng lương có trừ khoản nào nữa không?" (Không trừ gì thêm = the five items NOT_APPLICABLE / Có = shows the five
   items, those without an answer set to "Không trừ" / Chưa biết = all null). A never-saved place opens on "Mỗi tháng một
   lần" and picking 甲 sets an empty number of dependents to 0, both visible before saving; everything else still starts
   on "Chưa biết". "Trả chung bảng lương với…" only shows when there is another place; "Còn chưa khai: …" above the
   buttons names what is missing.
   **One place holds the 扶養控除等申告書 (user request 22/12/2026):** GET adds `activeKouSources` (`otherKouSources`
   without archived places; empty for an archived place). While it names a place and this one is not 甲, the question is
   folded into "Bạn đã nộp tờ khai ở X, nên nơi này tính theo cột 乙." with "Đổi: tờ khai nộp ở nơi này". Saving 甲 sends
   `soleKou: true`: the other active places move from 甲 to 乙 in the same transaction (the rest of their settings and
   archived places stay; `changed` is true when one moved). Without the key a PUT behaves as before. The MULTIPLE_KOU
   button reads "Tờ khai nộp ở {nơi}".
3. **"Thông tin thuế chung"** — in the "Cài đặt" dialog (`work-settings.js`), a group saved by its own button
   (`GET|PUT /tax-settings`): residency (Ở Nhật từ 1 năm trở lên / Dưới 1 năm / Chưa biết), resident tax (Chưa phát
   sinh / Trừ qua lương / Tự nộp riêng (+ số tiền mỗi kỳ) / Chưa biết), 国民健康保険 and 国民年金 (Đóng riêng (+ số
   tiền mỗi tháng) / Được miễn hoặc hoãn / Không áp dụng / Chưa biết), with one line each explaining (e.g. "国民年金:
   chỉ chọn “Được miễn hoặc hoãn” khi bạn đã được duyệt 学生納付特例.").
4. **Pay record form** (`#pay-…`): a folded part "Các khoản khấu trừ trên bảng lương (không bắt buộc)" with the 7
   fields of §4.3 (labels: Thuế thu nhập đã trừ (所得税), Thuế cư trú (住民税), Bảo hiểm y tế (健康保険), Bảo hiểm hưu
   trí (厚生年金), Bảo hiểm thất nghiệp (雇用保険), Khoản khấu trừ khác, Khoản không chịu thuế khác (ngoài tiền đi lại));
   sent as `deductions`; editing an old record without touching the part sends no `deductions` key.
5. New pure logic (formatting, ordering, state words, which form a `fix` opens) goes to `assets/js/lib/work-payroll.js`
   with Node tests; DOM code to `assets/js/pages/work-payroll.js` (+ small edits of `work.js`, `work-income.js`,
   `work-settings.js`, `work.html`, `work.css`). Add the new files to the file lists of `src/test/js/work-view.test.mjs`
   (WORK_FILES) so the wording scans cover them.

---

## 9. Tests

Expected tax values (official rows; ¥; "2026" = 令和8年分 table, "2027" = 令和9年分):

| amount (base) | 2026 甲0 | 2026 甲1 | 2026 甲2 | 2026 乙 | 2027 甲0 | 2027 甲1 | 2027 乙 | row |
|---|---|---|---|---|---|---|---|---|
| 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | below first row |
| 50,000 | 0 | 0 | 0 | 1,531 (floor of 1,531.5, pending V-01) | 0 | 0 | 1,531 | below first row |
| 100,000 | 0 | 0 | 0 | 3,063 | 0 | 0 | 3,063 | below first row |
| 104,999 | 0 | | | 3,216 (floor 3,216.11…) | 0 | | | below first row |
| 105,000 / 105,001 | 170 | 0 | 0 | 3,800 | 0 (below 111,000) | | | 2026 105,000–107,000 |
| 111,000 | (2026 row 111,000–113,000: read it) | | | | 140 | 0 | 4,000 | 2027 111,000–113,000 |
| 150,000 / 150,999 | 2,420 | 810 | 0 | 8,300 | 2,080 | 470 | 8,100 | 149,000–151,000 |
| 151,000 / 151,001 | 2,520 | 910 | 0 | 8,600 | | | | 2026 151,000–153,000 |
| 200,000 | 4,340 | 2,730 | 1,100 | 19,700 | 4,170 | 2,550 | 19,200 | 199,000–201,000 |
| 300,000 | 7,930 | 6,320 | 4,700 | 53,600 | 7,760 | 6,150 | 53,200 | 299,000–302,000 |
| 740,000 | 71,680 | 65,210 | 58,750 | 259,200 | 71,000 | 64,540 | 259,000 | exactly 740,000 |
| 740,001 | ABOVE_TABLE | | | ABOVE_TABLE | ABOVE_TABLE | | ABOVE_TABLE | — |

(Cells left blank or marked "?" are not given here: read them from the verified file's source row, and cite it.)
TC numbers are those of the Phase 1 report §11; TC-11 = 1,531 once V-01 confirms FLOOR.

| Owner | Tests |
|---|---|
| tax-data | `payroll/WithholdingTableDataTest`: the real files load through `fromClasspath()`; version is not provisional; row counts; ≥ 25 hand-checked cells per year chosen across the whole table (both ends, the 340,000–410,000 band, every 甲 column and 乙), each with its source row in a comment; `forYear(2025)` empty. |
| core | `payroll/WithholdingTablesTest` (each §5.3 rule refused with its own fixture, fixtures under `src/test/resources/work/tax-fixtures/`), `WithholdingTaxCalculatorTest` (TC-02…TC-10, TC-19, TC-22 boundaries, above table, too many dependents), `PayrollCalculatorTest` (TC-01, 11–18, 22, 23, 25–28 + grouping, offsets, sharing, recorded override, statuses, summary sums, ordering, warnings), `PayrollWordingTest` (§7.5). Tables built from fixtures with the official rows of §9 (no provisional file). |
| backend | `WorkPayrollFlowTest` (TC-14, TC-20, TC-21, TC-23, TC-28 end to end), `WorkPayrollSettingsFlowTest` (TC-24, every §6.2/6.3 rule, sharing rules, delete clears references, `changed`), `WorkPayRecordDeductionsFlowTest` (§6.4 incl. PUT without the key keeps, null clears), `WorkPayrollSecurityFlowTest` (TC-29: guest 401, staff 403 MSG18, other member 404, own data only, feature off 404 WMSG-00), `WorkPayrollBeforeV45FlowTest` (§6.6, own DB `asvsj_work_v44_test_20261222`, Flyway target 44). Existing work tests stay green. |
| front | `src/test/js/work-payroll.test.mjs` (lib), wording scan of the new files, existing `work-*.test.mjs` green. |
| qa | Independent black-box tests from this contract only: `src/test/java/com/sep490/vsa/feature/work/qa3/*` (core API with official values, API flows) and `src/test/js/work-qa3.test.mjs`. Own DB `asvsj_work_qa3_20261222`. |

Run (examples): `"$MVN" -o -q test -Dtest='com.sep490.vsa.feature.work.payroll.**.*Test' -Dwork.test.db=asvsj_work_core_20261222 -Dwork.test.pool=4 -Dsurefire.failIfNoSpecifiedTests=false`
and `node --test src/test/js/work-payroll.test.mjs`. Whole module (final): `-Dtest='com.sep490.vsa.feature.work.**.*Test'`.

---

## 10. Agents, file ownership, deliverables

| Agent | Owns (may create/edit) |
|---|---|
| tax-data | `src/main/resources/work/tax/**`, `tools/tax/**`, `src/test/java/com/sep490/vsa/feature/work/payroll/WithholdingTableDataTest.java` |
| core | `src/main/java/com/sep490/vsa/feature/work/payroll/**` (bodies; FINAL signatures kept), `src/test/java/com/sep490/vsa/feature/work/payroll/**` except the data test, `src/test/resources/work/tax-fixtures/**` |
| backend | `src/main/resources/db/migration/V45__work_payroll_settings.sql`, `src/main/java/com/sep490/vsa/feature/work/*.java` (not `payroll/`, `income/`, `rules/`, `calc/`), `src/test/java/com/sep490/vsa/feature/work/*.java` (new files + necessary edits of existing ones, each listed in the report) |
| front | `src/main/resources/static/pages/work.html`, `static/assets/js/pages/work*.js`, `static/assets/js/lib/work-payroll.js`, `static/assets/css/work.css`, `src/test/js/work-payroll.test.mjs`, `src/test/js/work-view.test.mjs` (file list only) |
| qa | `src/test/java/com/sep490/vsa/feature/work/qa3/**`, `src/test/js/work-qa3.test.mjs` |
| lead | this contract, `WorkWarnings`, CLAUDE.md, the other docs, integration |

Final report of every agent (≤ 60 lines): files created/changed; decisions you took that the contract did not settle;
deviations from the contract (should be none); requests to the lead; tests with exact commands, exit codes and counts;
what you could not verify.

---

## 11. Clarifications (added during training, binding)

1. **NO_INCOME slip** (gross 0): reasons empty; `withholding` = {state NONE, yen 0, rowLower/rowUpper/rule null};
   the WITHHOLDING_TAX line NONE, yen 0, source null; every other line keeps NOT_APPLICABLE (with its source) when it
   resolved so, else NONE, yen 0, source null; `socialInsuranceYen` 0, `withholdingBaseYen` 0, total 0, net 0.
   Warnings PAY_MONTH_ASSUMED, MULTIPLE_KOU, NO_WAGE are kept; BASE_CLAMPED / NEGATIVE_NET cannot occur.
2. A place "of the member" = a key of `PayrollRequest.placeNames`. A source id that is unknown, itself, or a
   place that has its own source → S = P (no chain). Missing name → "#<id>".
3. `Slip.places` lists the source first even when the source has no part in that slip.
4. MULTIPLE_KOU counts every place of the member (archived included, with or without slips) that is its own source and
   whose column is KOU — the same set as `otherKouSources` of §6.2 plus the place itself.
5. For a part whose pay record replaced the estimate: NO_WAGE is raised only when the estimate line is used.
6. Order of `reasons`: the row order of the §2.4 table; `warnings`: the row order of §7.2.
7. A month without slips: summary NO_INCOME, gross 0, withholdingYen 0, deductionsYen 0, netEstimateYen 0,
   recordedNetYen null, slipCount 0.
8. Separately paid `per`: INSTALLMENT (resident tax) / MONTH (insurances) whenever the state is SEPARATE, even with yen
   null; null for every other state; `yen` null except SEPARATE with an amount.
9. Member SEPARATE resident tax while a place has it DEDUCTED: the slip follows the place (§2.5 order); the separately paid
   list follows the member. No extra warning.
10. Stored values out of range (offset ∉ {0,1,2}, dependents ∉ 0…7, unknown enum names) are read as not declared.
11. COMMUTE_NONTAX cap is taken on the first day of the **pay** month (deliberate: the cap is per payment).
12. The `labels` texts of §6.1 (states, statuses, separateStates) are constants of `PayrollTexts` (core); the backend
    serialises them from there.
13. `WithholdingTaxCalculator.compute` with a null table/column, a negative count or a negative base →
    IllegalArgumentException.
14. `PUT /places/{id}/payroll`: an item sent as `null`, absent, or `{"mode": null}` is the same thing (stored without
    the item); `changed` compares the normalised values. While "Trả chung bảng lương với…" is set the page sends the
    other groups as they were (unchanged).
15. Front: `assets/js/api/client.js` gains `workPayroll(year)`, `workPlacePayroll(id)`, `workSavePlacePayroll(id, body)`,
    `workTaxSettings()`, `workSaveTaxSettings(body)` (front agent owns these additions and the matching edits of
    `src/test/js/work-view.test.mjs`: WORK_FILES, the client method list, the esc() scan list).
16. UI wording settled: MIXED basis "một phần theo bảng lương đã nhập"; below the first row "dưới dòng đầu của bảng
    thuế"; fix buttons "Khai thông tin thuế của {nơi}", "Mở Thông tin thuế chung", "Sửa bảng lương tháng {MM/yyyy}"; a
    PAY_RECORD fix opens the record of (source place, last work month) when it exists, else a new form preset to them;
    `memberSettingsSaved` false → a prompt line with "Mở Thông tin thuế chung" above the cards; `datasets` not shown;
    if `labels.netEstimate` were missing the card falls back to "Sau khấu trừ (ước tính)". The "Thuế và khấu trừ" button
    sits on each place row and in the place edit form. Σ checks of §6.4 are the server's (the browser never adds money).
17. `legalBasis` = the exact basis printed on that year's official sheet/PDF (2026: "平成24年3月31日財務省告示第115号
    別表第一（令和7年4月30日財務省告示第122号改正）"; 2027: "令和8年4月30日財務省告示第127号別表第一"), not
    "所得税法 別表第二".
18. The 2026 spreadsheet is `01-07.xls` (BIFF8), the 2027 one `01-07.xlsx`. **The official PDF is the document of
    record**; the spreadsheet is a second channel (the 2027 one comes from a "before proofreading" folder). Every cell
    must equal the spreadsheet AND at least one PDF extraction; every layout ≠ raw disagreement is settled only when
    the spreadsheet agrees with one of them and the tax-data agent has also looked at that PDF page (listed in the
    report with page numbers). A cell the spreadsheet gives differently from both extractions → the generator refuses
    and the agent reports it. The .xls may be read by a small BIFF8 reader in Node or converted once with Excel (COM,
    installed on this PC) to .xlsx in a scratch folder; the README says which.
19. Not modelled (named as limitations at handoff): the 乙 reduction for 従たる給与についての扶養控除等申告書
    (−1,610 yen per person) and 甲 above 7 persons (UNSUPPORTED, §2.4).
20. SHA-256 of the official files: in `tools/tax/README.md` only; the official files are not committed.
21. The new endpoints live in a new `WorkPayrollController` on `/api/me/work` (own `app.work.enabled` check), so
    `WorkController`'s constructor and `WorkMissingTableTest` stay untouched.
22. Strict JSON integers apply to the new fields only (§6.2–6.4); existing pay-record fields keep `WorkInput.longValue`.
23. A pay-record PUT without `deductions` re-checks the kept deductions against the new gross/transport (same §6.4
    messages under `deductions` / `deductions.nontaxableOtherYen`).
24. On a database without V45 only a `deductions` object with at least one non-null field answers 503; `null`, `{}` or
    an all-null object behave as "no deductions". 503 is checked before validation.
25. `changed` compares the stored JSON with the normalised new value; a stored NULL never equals a sent object, so the
    first save always writes (and `saved` / `memberSettingsSaved` become true).
26. A non-integer `paySourcePlaceId` gets the "Nơi làm này không có trong sổ của bạn." message; `monthlyYen` under a mode
    other than DEDUCTED is dropped without validation.
27. Only the backend agent runs the tests with fixed database names (`WorkBeforeMigrationFlowTest`,
    `WorkV32OnlyFlowTest`, `WorkPayrollBeforeV45FlowTest`); no agent runs the whole module — the lead does after the
    merge.
28. TOO_MANY_DEPENDENTS is a settings problem: it is added whenever the column is KOU, dependents and workingStudent
    are known and count > 7, even when the lookup does not run (e.g. with an unknown insurance: UNSUPPORTED with
    TOO_MANY_DEPENDENTS and HEALTH_INSURANCE_UNKNOWN). ABOVE_TABLE only comes from a lookup that ran; with count > 7 the
    lookup is not run, so the two never appear together.
29. Validation `fields` keys are flat dotted paths: `residentTax.mode`, `residentTax.monthlyYen`,
    `nationalPension.monthlyYen`, `deductions.residentTaxYen`; the Σ rule of §6.4 is `deductions`, the transport rule
    `deductions.nontaxableOtherYen`. One message per key; for `paySourcePlaceId` the first rule of the §6.2 table that
    applies wins.
30. GET of place payroll / tax settings returns every key, items as objects with every key
    (`{"mode": null, "monthlyYen": null}`), never an item as null. A PUT stores the normalised object (SQL NULL only
    before the first save). With `paySourcePlaceId` set the other fields are still validated and stored as sent; the
    calculation ignores them while the source is set.
31. Recorded sums: each field of a slip's `recorded` (transportYen, netYen, incomeTaxYen, residentTaxYen,
    healthInsuranceYen, pensionYen, employmentInsuranceYen, otherYen, nontaxableOtherYen) is the Σ over the slip's
    records only when **every** record of the slip has it non-null, else null; `count` and `grossYen` always. The
    month's `recordedNetYen` is the Σ of the slips' `recorded.netYen` only when every slip of the month has a non-null
    one, else null (replaces the §2.6 sentence on it).
32. `saved` (GET /tax-settings) and `memberSettingsSaved` (GET /payroll) = `tax_settings IS NOT NULL`.
33. `otherKouSources` = the member's other places (archived included, with or without pay) that have no source of their
    own and whose column is KOU.
34. `Slip.places`: the source first, then by name (`String.CASE_INSENSITIVE_ORDER`) then id.
35. QA tests are black-box: they copy the §7 texts from this contract and never import `PayrollTexts` or production
    DTOs. The QA agent may use its own V44-only database `asvsj_work_qa3_v44_20261222` for §6.6.
