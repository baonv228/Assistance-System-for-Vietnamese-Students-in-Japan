# Sổ làm thêm: tính lương sau thuế theo tháng — Phase 1 (phân tích và phương án)

> **Cập nhật 29/12/2026 (V48, V59, khối K11 của việc rút gọn database):** người dùng đã duyệt D-01…D-30. Bảy bảng của Sổ làm
> thêm được gộp: `work_member_settings`, `work_vacations`, `work_alert_marks` → `work_books`; `work_shift_templates` →
> `work_places.templates`; `work_rule_versions`, `work_min_wages`, `work_income_thresholds` → `work_rules`. API không đổi.
> Chỗ nào tài liệu này nhắc bảng cũ thì đọc theo `docs/database/database-design.md`, mục 15.

Báo cáo · 21/12/2026 · Trạng thái: **chờ phê duyệt**. Chưa sửa code, chưa tạo migration, không tạo bảng mới.

Dựa trên: yêu cầu "Refactor Monthly Net Salary Calculation" (FR-01…FR-07, BR-TAX-01…17, TC-01…30), code hiện tại của
`feature/work`, và báo cáo nghiên cứu cùng ngày `docs/contribution/so-lam-them-thue-va-luong-sau-thue.md` (gọi tắt
**[NC]**). Mọi con số thuế trong báo cáo này được chép từ văn bản chính thức (mục 4); không có số nào do máy tự suy ra.

Ràng buộc của người dùng: **không tạo thêm bảng trong cơ sở dữ liệu khi chưa được cho phép.** Phương án dưới đây không
tạo bảng nào; nó cần **thêm cột vào 3 bảng có sẵn** (migration V45), việc này cũng chờ phê duyệt (Q-01).

---

## 1. Tóm tắt

- **Hiện tại hệ thống không tính lương sau thuế, và đó là quyết định có chủ đích.** Hợp đồng Phase 2–3 ghi "Not built:
  income after tax or deductions (never computed)" và cấm cụm "thực nhận" cho số do máy tính; có test kiểm điều này.
  Thu nhập chỉ là ước tính **trước thuế**, theo **tháng bắt đầu ca** và **từng nơi làm**.
- **Thiếu dữ liệu đầu vào để tính thuế:** hệ thống không biết nơi làm nào là cột 甲 hay 乙, số người phụ thuộc, lương
  trả vào tháng nào, hai nơi làm có chung một bảng lương không, có thuế cư trú hay bảo hiểm trừ qua lương không. Vì vậy
  phải thêm chỗ lưu các thông tin này (đề xuất: 3 cột JSON trên 3 bảng có sẵn, không bảng mới).
- **Bảng thuế dùng dạng tệp dữ liệu có phiên bản** (`resources/work/tax/withholding-2026.json`, `-2027.json`), chép từ
  bảng 月額表 chính thức của 国税庁, kiểm bằng hai cách trích độc lập. Tra bảng (không nhân %), chọn bảng theo **năm
  trả lương**. Đã đối chiếu trực tiếp các dòng của bảng 令和8年分 (2026) và 令和9年分 (2027) hôm nay.
- **Hai điểm của yêu cầu cần BA quyết lại** vì đụng quy tắc hoặc pháp luật hiện có:
  1. Cụm "Lương thực nhận dự kiến" đang bị cấm bởi hợp đồng §0.8 và `IncomeWordingTest` (Q-02).
  2. Từ lương trả ngày 01/01/2027, thuế đi kèm thuế thu nhập là **復興特別所得税 1,1% + 防衛特別所得税 1%** (tổng vẫn
     2,1%); nhãn "Thuế thu nhập và thuế phục hưng" chỉ đúng cho năm 2026 (Q-03).
- **Phạm vi đề xuất:** người cư trú, trả lương theo tháng, năm trả lương 2026 và 2027, tối đa đến dòng 740.000 yên và
  các bậc trên đó in trong cùng bảng. Người không cư trú, trả theo ngày/tuần, thưởng (賞与), năm khác: hiện trạng thái
  "Chưa hỗ trợ", **không đưa ra con số** (BR-TAX-17).

---

## 2. Phân tích AS-IS

### 2.1 Luồng dữ liệu từ ca làm đến số tiền

```text
work_shifts (giờ dự kiến / thực tế, nghỉ, nghỉ đêm)
   │  WorkShiftRepository.startingIn → ShiftRow.income(now) → IncomeShift
   ▼
WorkIncomeService.reports(userId, from, to, WageTable, RuleBook, now)
   │  tải ca của cả các tuần Thứ Hai–Chủ nhật bao quanh (để tính tăng ca tuần)
   ▼
IncomeCalculator.compute(...)  — Spring-free, số nguyên
   │  mỗi ca: mức lương = phiên bản của nơi làm vào NGÀY BẮT ĐẦU ca (WageTable.on)
   │  base = lương giờ × phút; đêm = lương × phút đêm × % đêm; tăng ca = lương × phút tăng ca × 25%;
   │  đi lại = tiền/ngày × số ngày có ca (mỗi ngày một lần một nơi)
   │  gom theo (THÁNG của ngày bắt đầu ca, nơi làm), làm tròn một lần (Yen.roundHalfUp)
   ▼
IncomeReport → IncomeLine(month, placeId, …, baseYen, nightYen, overtimeYen, transportYen)
   │  grossYen() = base + night + overtime + transport
   ▼
GET /api/me/work/income?year=  → months[12] (actual = ca COMPLETED, forecast = mọi ca chưa hủy),
                                  byPlace, totals, thresholds (so với mốc năm), notices, rules, 2 dòng miễn trừ
GET/POST/PUT/DELETE /pay-records → số thành viên tự gõ từ phiếu lương: gross, transport, net (差引支給額)
```

### 2.2 Những gì đã đúng và tái sử dụng được (FR-01)

| Thành phần | Đánh giá | Bằng chứng |
|---|---|---|
| Lương cơ bản, phụ cấp đêm, tăng ca, đi lại tách riêng | Đúng, có test (Phase 2), số nguyên, làm tròn một lần | `IncomeCalculator.compute` (`income/IncomeCalculator.java:46`), `Yen.roundHalfUp` (`income/Yen.java:14`) |
| Mức lương theo phiên bản ngày hiệu lực | Đúng, lịch sử không bị đổi khi tăng lương | `WageTable.on` (`income/WageTable.java:31`) |
| Tiền đi lại không chịu thuế ≤ 150.000 yên/tháng | Có quy tắc `COMMUTE_NONTAX` có nguồn 国税庁 No.2582, nhưng **chỉ dùng khi so mốc năm** | `RuleBook.COMMUTE_NONTAX` (`rules/RuleBook.java:34`), `IncomeCalculator.comparable` (`IncomeCalculator.java:107–142`), V33 dòng 32 |
| Không dùng số thực | Đúng (BR-TAX-11 đã thỏa ở phần gross) | `Yen` ("Never floating point") |
| Cách ly dữ liệu theo người dùng | Mọi SQL có `user_id = ?` từ principal; `MemberGuard` | `WorkPayRecordService.read` (`WorkPayRecordService.java:131`), hợp đồng §0.7 |

**Kết luận FR-01:** giữ nguyên `IncomeCalculator` làm "GrossSalaryCalculator". Không sửa nghiệp vụ gross đã được xác nhận.

### 2.3 Vấn đề phát hiện

| # | Vấn đề | Loại | Bằng chứng (file:dòng) | Ảnh hưởng tới yêu cầu |
|---|---|---|---|---|
| P-01 | Không có phần tính khấu trừ hay lương sau thuế; đây là phạm vi đã chốt trước | Nghiệp vụ | hợp đồng `so-lam-them-hop-dong-phase-2-3.md:27` ("Not built: income after tax or deductions (never computed)") | FR-02…FR-06 là chức năng mới, không phải sửa lỗi |
| P-02 | Cấm cụm "thực nhận"; test quét mọi thông báo của gói `income` | Lời văn / test | hợp đồng `:51`; `IncomeWordingTest.java:29`; `WorkWarnings.INCOME_DISCLAIMER` (`rules/WorkWarnings.java:23`) | Nhãn "Lương thực nhận dự kiến" và dòng miễn trừ của yêu cầu vi phạm quy tắc hiện có (Q-02) |
| P-03 | Tháng = tháng của **ngày bắt đầu ca**; không có ngày chốt (締め日), không có tháng trả lương | Dữ liệu | `IncomeLine` javadoc "payroll closing dates (締め日) are not modelled" (`income/IncomeLine.java:8–9`); `IncomeCalculator.java:65` | Năm thuế phải theo **ngày trả lương**: lương tháng 12/2026 trả tháng 1/2027 dùng bảng 2027 (TC-28) |
| P-04 | Nơi làm không có thông tin thuế: cột 甲/乙, số người phụ thuộc, nguồn trả lương chung | Dữ liệu | `work_places` (V32 dòng 16–34); `PlaceFields` (`WorkPlaceRepository.java:44`) | Không thể tra bảng (FR-02), không gộp được hai việc cùng một bảng lương (TC-12) |
| P-05 | Phiếu lương chỉ có gross, đi lại, net; không có thuế, thuế cư trú, bảo hiểm, khoản khác | Dữ liệu | V33 dòng 93–108 (`work_pay_records`, "net_yen … never computed by the application"); `WorkPayRecordService.read` (`:131–164`) | Không đối chiếu được thuế ước tính với thuế thật; FR-04/FR-05 cần số tiền thật từ phiếu lương |
| P-06 | Thu nhập không chịu thuế chỉ được trừ khi so mốc năm, không theo (tháng, nơi trả) | Tính toán | `IncomeCalculator.comparable` trừ theo **tổng cả tháng mọi nơi** (`:134–139`) | FR-01 "phân biệt gross và phần chịu thuế" phải làm theo từng nguồn trả lương |
| P-07 | Mốc năm "chưa phát sinh thuế" 1.780.000 (2026) có thể bị hiểu là "tháng nào cũng không bị trừ thuế" | Hiểu nhầm | V34 dòng 218; [NC] §5.4: bảng tháng 2026 và 2027 vẫn tính theo khấu trừ gốc (65万 + 58万 / 69万 + 62万) | Phải giải thích: bị trừ hằng tháng dù cả năm dưới mốc, phần dư trả lại khi 年末調整 / 確定申告 (BR-TAX-15) |
| P-08 | Không có phụ cấp ngày lễ (35%), không có 50% khi tăng ca quá 60 giờ/tháng | Phạm vi cũ | hợp đồng `:27`; V33 dòng (OVERTIME_PREMIUM note) | FR-01 nhắc Holiday Allowance: không tự tính được (thiếu dữ liệu ngày nghỉ luật định) — chỉ nhập qua phiếu lương (Q-14) |
| P-09 | `GET /income` cho phép năm 2000 … năm sau; bảng thuế mới có cho 2026, 2027 | Phạm vi năm | `WorkIncomeService.year` (`WorkIncomeService.java:206–219`) | Năm không có bảng → "Chưa hỗ trợ", không lấy bảng năm khác (BR-TAX-14) |
| P-10 | Cài đặt của thành viên chỉ có nhắc việc và lịch; `PUT /settings` bắt buộc `alertsEnabled` | API | `WorkSettingsService.update` (`WorkSettingsService.java:42–54`) | Thông tin thuế chung nên có endpoint riêng để không đổi hợp đồng cũ |

---

## 3. Bằng chứng từ mã nguồn (tóm tắt theo lớp)

| Lớp / tệp | Vai trò hiện tại | Dùng lại thế nào |
|---|---|---|
| `feature/work/income/IncomeCalculator`, `IncomeLine`, `IncomeReport`, `Yen`, `NightMinutes`, `OvertimeMinutes`, `WageTable` | Gross ước tính theo (tháng ca, nơi làm) | Giữ nguyên; là đầu vào của phần lương tháng |
| `WorkIncomeService.reports` | Tải ca + chạy calculator (actual / forecast) | Gọi lại từ service mới, không nhân bản |
| `WorkPayRecordService`, `WorkPayRecordRepository`, `work_pay_records` | Phiếu lương nhập tay | Thêm phần "khấu trừ thực tế" (tùy chọn, tương thích ngược) |
| `WorkPlaceService`, `WorkPlaceRepository`, `work_places` | Nơi làm | Thêm "thông tin thuế của nơi làm" |
| `WorkSettingsService`, `work_member_settings` | Cài đặt module | Thêm "thông tin thuế chung" qua endpoint riêng |
| `RuleBook` + `work_rule_versions` | Quy tắc giờ làm, % đêm/tăng ca, trần đi lại theo ngày hiệu lực | Dùng `COMMUTE_NONTAX` để tách phần không chịu thuế |
| `WorkWarnings` | Dòng miễn trừ, cụm cấm | Thêm dòng miễn trừ thuế; sửa danh sách cấm nếu Q-02 đồng ý |
| `WorkSqlErrors` | 503 WMSG-11 khi DB chưa có V32–V34 | Mở rộng cho cột của V45 |
| `static/pages/work.html` (`#dlg-income`, `#income-pay`, `#pay-net` dòng 517), `pages/work-income.js`, `lib/work-money.js` | Hộp thoại "Thu nhập ước tính" và "Bảng lương đã nhận" | Thêm mục "Bảng lương tháng"; trình duyệt không tự tính tiền (giữ nguyên tắc hiện có) |
| Test: `WorkIncomeFlowTest`, `WorkPayRecordFlowTest`, `WorkSecurityFlowTest`, `income/IncomeWordingTest`, `qa2/*`, `src/test/js/work-*.test.mjs` | Hồi quy | Chạy lại toàn bộ; sửa `IncomeWordingTest` chỉ khi Q-02 đồng ý |

---

## 4. Bằng chứng từ tài liệu thuế chính thức

Đọc ngày 21/12/2026. "Đọc hôm nay" = đã mở văn bản gốc trong lần phân tích này; "[NC]" = đã đọc trong báo cáo nghiên cứu
cùng ngày (nhãn VERIFIED / MỘT PHẦN như ở đó).

### 4.1 Bảng 月額表 năm 2026 (令和8年分) — đọc hôm nay

Nguồn: https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf (trang 1–7). Số được trích bằng
`pdftotext`; tệp này không trích được chữ Nhật (phông không có bảng mã), nên **tên cột** (社会保険料等控除後の給与等の金額
以上/未満, 甲 theo 扶養親族等の数 0–7, 乙) lấy từ bản `all.pdf` đã đọc trong [NC] [5]. Cột: cận dưới (以上), cận trên
(未満), 甲 0…7 người, 乙.

| Khoảng (以上 – 未満) | 甲 0 | 甲 1 | 甲 2 | 乙 |
|---|---|---|---|---|
| dưới 105.000 | 0 | 0 | 0 | 3,063% của số tiền |
| 105.000 – 107.000 | 170 | 0 | 0 | 3.800 |
| 107.000 – 109.000 | 280 | 0 | 0 | 3.800 |
| 149.000 – 151.000 | 2.420 | 810 | 0 | 8.300 |
| 151.000 – 153.000 | 2.520 | 910 | 0 | 8.600 |
| 199.000 – 201.000 | 4.340 | 2.730 | 1.100 | 19.700 |
| 201.000 – 203.000 | 4.410 | 2.800 | 1.170 | 20.400 |
| 299.000 – 302.000 | 7.930 | 6.320 | 4.700 | 53.600 |
| 737.000 – 740.000 | 71.380 | 64.900 | 58.440 | 257.700 |
| đúng 740.000 | 71.680 | 65.210 | 58.750 | 259.200 |
| trên 740.000 | các bậc 20,42% / 23,483% / 33,693% / 40,84% / 45,945% với mốc 740.000, 790.000, 960.000, 1.710.000, 2.130.000 … 3.500.000 (số trích được; chữ chú thích không trích được) | | | 乙: 259.200 + phần vượt × 40,84% … |

### 4.2 Bảng 月額表 năm 2027 (令和9年分) — đọc hôm nay

Nguồn: https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.pdf (cũng có bản Excel `01-07.xlsx`).
Trang chủ của bảng: https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/01.htm.

| Khoảng (以上 – 未満) | 甲 0 | 甲 1 | 乙 |
|---|---|---|---|
| dưới 111.000 | 0 | 0 | 3,063% |
| 111.000 – 113.000 | 140 | 0 | 4.000 |
| 149.000 – 151.000 | 2.080 | 470 | 8.100 |
| 199.000 – 201.000 | 4.170 | 2.550 | 19.200 |
| 299.000 – 302.000 | 7.760 | 6.150 | 53.200 |
| đúng 740.000 | 71.000 | 64.540 | 259.000 |

Bảng 2027 áp dụng cho lương **trả từ 01/01/2027**; bảng 2026 cho lương trả trong năm 2026 ([NC] [3][4], VERIFIED).

### 4.3 Thuế đặc biệt đi kèm

- Năm 2026: 復興特別所得税 2,1% của thuế thu nhập cơ sở, **đã nằm trong bảng** khấu trừ (bảng chính thức tính theo hệ số
  102,1%) ([NC] §5.3–5.4, VERIFIED). → Tra bảng, không cộng thêm 2,1% (BR-TAX-04, TC-19).
- 国税庁 タックスアンサー No.2260 (現在 令和8年4月1日, đọc hôm nay): biểu thuế 5% đến 1.949.000 … 45% trên 40.000.000; ※3:
  theo cải cách 令和8年度, 防衛特別所得税 được tạo ra, thuế suất 復興特別所得税 giảm và kéo dài, **áp dụng từ 令和9年 (2027)**;
  tổng hệ số không đổi. https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/2260.htm
- Hệ quả: nhãn trên giao diện phải đi theo bộ dữ liệu của năm (Q-03).

### 4.4 Cột 甲 / 乙, số người, người không cư trú ([NC], VERIFIED trừ chỗ ghi)

- 甲: người đã nộp 「給与所得者の扶養控除等申告書」 cho **nơi trả lương đó**; 乙: mọi trường hợp khác. Tờ khai chỉ nộp cho
  một nơi (所得税法 第194条: [NC] ghi CHƯA KIỂM điều luật, sẽ kiểm trước Phase 2).
- Người khai 勤労学生 trên tờ khai được tính thêm 1 vào "số người" khi tra bảng.
- Số tra bảng = lương tháng sau khi trừ bảo hiểm xã hội **trừ qua lương** (社会保険料等控除後). Bảo hiểm tự đóng cho địa
  phương (国保, 国民年金) không làm giảm số tra bảng hằng tháng.
- Người không cư trú: khấu trừ 20,42% và thường kết thúc ở đó ([NC] MỘT PHẦN) → không dùng bảng 甲/乙 (FR-02).

### 4.5 Hiệp định thuế Nhật–Việt, điều 20 — đọc hôm nay

Nguồn: https://www.mof.go.jp/tax_policy/summary/international/tax_convention/SynthesizedTextforJapan_VietNam_EN.pdf.
Điều 20 chỉ miễn khoản tiền sinh viên nhận để sinh sống, học tập "provided that such payments are made to him from
outside" nước đó. Tiền làm thêm do nơi làm ở Nhật trả **không thuộc diện miễn**; 国税庁 nói rõ điều này cho sinh viên Việt
Nam ([NC] [1], VERIFIED). → BR-TAX-08: không bao giờ tự miễn thuế.

### 4.6 Thuế cư trú và bảo hiểm

- Thuế cư trú: tính trên thu nhập **năm trước**, theo địa phương nơi có địa chỉ ngày 1/1; trừ qua lương từ tháng 6 đến
  tháng 5 năm sau hoặc tự nộp ([NC] §6, VERIFIED). → Không tự tính, không mặc định trừ (FR-04, BR-TAX-06).
- Bảo hiểm qua nơi làm (健康保険・厚生年金): người làm ngắn giờ là sinh viên thường bị loại khỏi diện tham gia; bảo hiểm thất
  nghiệp: sinh viên học ban ngày thường không thuộc diện ([NC] §4, VERIFIED / MỘT PHẦN).
- JASSO, trang "Bảo hiểm" (đọc hôm nay, https://www.studyinjapan.go.jp/vi/life/insurance/): người nước ngoài ở Nhật từ 3
  tháng phải tham gia bảo hiểm y tế quốc dân, phí tính theo thu nhập năm trước; trang không nói về hưu trí quốc dân.
- 国民年金 và 学生納付特例 (hoãn đóng khi là sinh viên, phải xin, có điều kiện thu nhập): 日本年金機構 ([NC] [18], VERIFIED).
  → Không tự áp dụng hoãn chỉ vì là du học sinh (FR-05).

### 4.7 Những điểm chưa kiểm, phải kiểm trước khi viết test Phase 2

| Mã | Điểm | Vì sao cần |
|---|---|---|
| V-01 | Quy tắc làm tròn của 乙 3,063% (dự kiến: bỏ phần dưới 1 yên) | Kết quả TC-02/TC-11 phụ thuộc (50.000 × 3,063% = 1.531,5) |
| V-02 | Chữ chú thích các bậc trên 740.000 (tệp 01-07.pdf không trích được chữ) | Chỉ cần nếu Q-12 chọn hỗ trợ |
| V-03 | 所得税法 第194条: tờ khai chỉ nộp cho một nơi | Cảnh báo khi hai nơi cùng chọn 甲 |
| V-04 | Tài liệu 国税庁 cho người không cư trú (20,42%) | Chỉ cần nếu Q-06 chọn tính |

---

## 5. Luồng nghiệp vụ TO-BE

```text
1. Ca làm  ──IncomeCalculator (giữ nguyên)──▶  dòng (tháng làm, nơi làm): base, đêm, tăng ca, đi lại
2. Gán kỳ trả lương (mới)
     tháng trả = tháng làm + "trả lương sau N tháng" của nơi làm (0, 1, 2; chưa khai → coi như 0 + cảnh báo PAY_MONTH_UNKNOWN)
     nguồn trả = nơi làm, hoặc nơi làm được chọn ở "trả chung bảng lương với…" (TC-12)
     năm thuế = năm của tháng trả
3. Mỗi (tháng trả, nguồn trả):
     gross        = Σ dòng ước tính; tháng làm nào có phiếu lương thì lấy số trên phiếu lương (như D-27 hiện nay)
     không chịu thuế = min(tiền đi lại, trần COMMUTE_NONTAX) + khoản không chịu thuế khác nhập trên phiếu lương
     chịu thuế    = gross − không chịu thuế
     bảo hiểm trừ qua lương = tổng các loại có trạng thái "Trừ qua lương" (số trên phiếu lương, nếu không thì số khai ở nơi làm)
     cơ sở tra bảng = chịu thuế − bảo hiểm trừ qua lương
4. Thuế khấu trừ (WithholdingTaxCalculator)
     người cư trú?   không → CHƯA HỖ TRỢ (không có số)       chưa khai → CHƯA ĐỦ THÔNG TIN
     có bảng của năm? không → CHƯA HỖ TRỢ NĂM NÀY (không lấy bảng năm khác: BR-TAX-14)
     trả theo tháng? không → CHƯA HỖ TRỢ
     cột             甲 → tra cột "số người" = người phụ thuộc + 1 nếu khai 勤労学生 (tối đa cột 7)
                     乙 → cột 乙
                     chưa khai → CHƯA ĐỦ THÔNG TIN (Q-04)
     → số trong bảng, đã gồm thuế đặc biệt; không cộng 2,1%
5. Khấu trừ khác
     thuế cư trú: chỉ khi "Trừ qua lương" ở nguồn này (số trên phiếu lương, nếu không thì số tháng đã khai)
     khoản khác: chỉ từ phiếu lương (tiền ở, tiền ăn… không có quy tắc chung)
6. Tổng khấu trừ = thuế khấu trừ + thuế cư trú trừ qua lương + bảo hiểm trừ qua lương + khoản khác
   Lương còn lại ước tính = gross − tổng khấu trừ        (chỉ tính khi trạng thái ĐỦ; không thì để trống)
7. Tổng tháng = Σ theo nguồn (gross, thuế, còn lại). Không cộng lương các nguồn rồi mới tra bảng (FR-07, BR-TAX-09).
8. Đóng riêng (không trừ vào lương, liệt kê tách): thuế cư trú tự nộp, 国保, 国民年金.
9. Số thật: "Sau khấu trừ (差引支給額)" thành viên gõ từ phiếu lương, đứng cạnh số ước tính.
```

Trạng thái mỗi phiếu ước tính (`calculationStatus`):

| Mã | Khi nào | Có số "còn lại" không |
|---|---|---|
| `COMPLETE` | Đủ mọi thông tin bắt buộc | Có |
| `INCOMPLETE` | Thiếu cột 甲/乙, cư trú, hoặc trạng thái thuế cư trú / bảo hiểm còn "Chưa xác định" | Không; hiện việc cần khai thêm |
| `UNSUPPORTED` | Người không cư trú, trả theo ngày/tuần, năm không có bảng | Không; hiện lý do |
| `NO_INCOME` | Gross = 0 (TC-01) | Có (0) |

"Chưa xác định" không bao giờ được coi là 0 (BR-TAX-16). Trạng thái từng dòng khấu trừ hiển thị một trong ba chữ: **"Không
phát sinh"** (đủ thông tin và số là 0, ví dụ 甲 dưới 105.000), **"Không áp dụng"** (thành viên chọn không có), **"Chưa xác
định"** (chưa khai).

---

## 6. Kiến trúc đề xuất

Theo nếp của module: lõi tính toán **không phụ thuộc Spring** (như `income/`, `rules/`), service điều phối đọc DB bằng
`JdbcTemplate`, controller chỉ nhận/trả.

```text
feature/work/
├── WorkPayrollService            (Spring; = SalaryCalculationService) đọc ca, lương, phiếu lương, cài đặt; gọi lõi
├── WorkController                (+ 3 endpoint, mục 8)
└── payroll/                      (mới, Spring-free, test đơn vị)
    ├── WithholdingTables         (= TaxRuleProvider) nạp và kiểm tệp JSON của từng năm khi khởi động
    ├── WithholdingTable          (= TaxTableLookup) một năm: các dòng, quy tắc dưới dòng đầu, các bậc trên 740.000
    ├── WithholdingTaxCalculator  (cư trú + cột + số người + cơ sở → kết quả, trạng thái)
    ├── TaxResidency              (= TaxResidencyResolver)
    ├── PayrollPeriods            (dòng thu nhập → (tháng trả, nguồn trả), năm thuế)
    ├── PayrollDeductions         (= PayrollDeductionCalculator) thuế cư trú, bảo hiểm, khoản khác, khoản đóng riêng
    ├── PayrollCalculator         (gộp các bước; net = gross − tổng khấu trừ, = NetSalaryCalculator)
    └── PayrollSlip, PayrollStatus, PayrollWarning  (bản ghi kết quả)
```

- `GrossSalaryCalculator` = `IncomeCalculator` hiện có (không đổi).
- Tiền là `long` yên; phần trăm 3,063% tính bằng số nguyên (`amount × 3063 / 100000`, làm tròn theo V-01). Không `double`.
- Tệp dữ liệu `src/main/resources/work/tax/withholding-<năm>.json`:
  `{taxYear, version, paymentsFrom, paymentsTo, surtax: ["RECONSTRUCTION"] | ["RECONSTRUCTION","DEFENSE"], label,
  sourceUrl, legalBasis, verifiedOn, belowFirst: {kou: 0, otsuRatePpm: 30630}, rows: [[lower, upper, k0…k7, otsu]],
  above: [...]}`. Khi khởi động: kiểm các khoảng liền nhau, không chồng, mỗi cột không giảm, đủ 8 cột 甲; tệp lỗi → ứng
  dụng không khởi động (như `WebPushKeyStore`).
- Cách tạo tệp (một lần mỗi năm, khi 国税庁 đăng bảng): script trong `tools/tax/` đọc bản Excel chính thức (`01-07.xls` /
  `01-07.xlsx`) và **đối chiếu từng dòng** với số trích từ PDF bằng `pdftotext`; hai nguồn khác nhau ở bất kỳ ô nào → dừng.
  Không gọi Internet lúc chạy (yêu cầu §5), không thêm thư viện.
- Không có đường đi nào dùng bảng năm hiện tại cho năm khác.

---

## 7. Tác động cơ sở dữ liệu

### 7.1 Không tạo bảng mới

Đã xét và **bác bỏ** các phương án cần bảng mới: bảng bộ thuế `work_tax_rule_sets` ([NC] §8.3 đề xuất) → thay bằng tệp
JSON có phiên bản; bảng "phiên bản cài đặt thuế" → không làm (Q-08); bảng ảnh chụp phiếu lương đã chốt → không cần (7.3).

### 7.2 Phương án A (khuyến nghị): V45 thêm 3 cột JSON vào 3 bảng có sẵn

| Bảng | Cột mới | Nội dung | Mặc định |
|---|---|---|---|
| `work_places` | `payroll_settings JSON NULL` | `{payPeriod: MONTHLY|OTHER, payMonthOffset: 0..2, paySourcePlaceId, withholdingColumn: KOU|OTSU, dependents: 0..7, workingStudentClaim: true|false, residentTax: {mode: PAYROLL|NONE, monthlyYen}, socialInsurance: {mode: DEDUCTED|NOT_APPLICABLE, monthlyYen}, employmentInsurance: {mode, monthlyYen}}` — trường vắng = "Chưa xác định" | NULL |
| `work_member_settings` | `tax_settings JSON NULL` | `{residency: RESIDENT|NON_RESIDENT, residentTax: {mode: NOT_YET|PAYROLL|SEPARATE, separateYenPerInstallment}, nationalHealthInsurance: {mode: SEPARATE|NOT_APPLICABLE, monthlyYen}, nationalPension: {mode: PAYING|STUDENT_DEFERRAL|EXEMPT|NOT_APPLICABLE, monthlyYen}}` | NULL |
| `work_pay_records` | `deductions JSON NULL` | Số thật trên phiếu lương: `{incomeTaxYen, residentTaxYen, healthInsuranceYen, pensionYen, employmentInsuranceYen, otherYen, nontaxableOtherYen}` | NULL |

- Ràng buộc: `CHECK (JSON_VALID(...))` mức DB (an toàn cho MySQL 8.0.16+); kiểm chi tiết (giá trị, khoảng, tổng ≤ gross) trong
  Java, mọi lỗi một lần qua `fields` như hiện nay.
- `paySourcePlaceId` không có khóa ngoại (giống `template_id`, vì khóa ngoại kép `(id, user_id)` với SET NULL không dùng được
  khi `user_id NOT NULL`); khi xóa nơi làm, service xóa tham chiếu trong cùng giao dịch.
- "Xóa tài khoản": không cần đổi `ProfileService.WORK_TABLES` (không bảng mới; cột nằm trong bảng đã bị xóa dòng).
- DB chưa có V45 → 503 WMSG-11 như V32–V34 (`WorkSqlErrors` nhận lỗi 1054 trên 3 cột mới).
- Áp V45 lên DB dùng chung: bằng Flyway, sau sao lưu và chạy thử trên bản dump (quy trình đã dùng cho V32–V44), **chỉ khi
  được đồng ý**.

### 7.3 Phương án B: cột có kiểu (khoảng 20 cột)

Như A nhưng mỗi trường một cột `VARCHAR`/`INT` với `CHECK`. Ưu: ràng buộc chặt ở DB, giống phong cách V33. Nhược: migration
lớn, mỗi lần thêm loại bảo hiểm phải thêm cột. Không có truy vấn SQL nào lọc theo các trường này nên lợi ích của cột có kiểu
nhỏ.

### 7.4 Trường nào lưu, trường nào tính

| Trường (mô hình logic của yêu cầu) | Cách xử lý |
|---|---|
| `withholdingCategory`, `dependentCount`, `taxResidencyStatus`, `salaryPaymentPeriod`, trạng thái thuế cư trú / bảo hiểm, số tháng khai | **Lưu** (cài đặt, mục 7.2) |
| Số thật trên phiếu lương (`residentTaxWithheld`, `socialInsuranceWithheld`, `otherPayrollDeductions`, thuế đã trừ, net thật) | **Lưu** (phiếu lương) |
| `taxYear`, `taxRuleVersion`, `grossSalary`, `taxableGrossSalary`, `nonTaxableAllowance`, `withholdingTaxBase`, `withholdingIncomeTax`, `totalPayrollDeductions`, `estimatedNetSalary`, `separatelyPaidExpenses`, `calculationStatus`, `calculationWarnings` | **Tính khi đọc** (BR-TAX-12, BR-TAX-13: sửa/xóa ca → số mới ngay) |
| Ảnh chụp phiếu lương "đã chốt" | **Không lưu.** Bộ dữ liệu thuế của mỗi năm không bao giờ sửa sau khi phát hành, nên tính lại cho kết quả như cũ; tháng đã có phiếu lương thì số thật là số chốt. Ngoại lệ: thành viên đổi cài đặt (ví dụ 甲 → 乙) thì các tháng chưa có phiếu lương được tính lại theo cài đặt mới (Q-08). |

---

## 8. Tác động API

Mọi đường dẫn dưới `/api/me/work` (Members, `MemberGuard`, SQL theo `user_id` của principal; người khác → 404 như hiện nay).
Trả về `ApiResponse`; lỗi nhập liệu 400 với `fields`. **Không đổi** `GET /income`, `/overview`, `/summary`, CSV.

| Endpoint | Mới / đổi | Nội dung |
|---|---|---|
| `GET /payroll?year=` | Mới | `{year, months: [{payMonth, sources: [PayrollSlip], summary: {grossYen, withholdingYen, deductionsYen, netEstimateYen (null khi có nguồn chưa đủ), statuses}}], separatelyPaid: [...], datasets: [{taxYear, version, label, sourceUrl, verifiedOn}], disclaimer, taxDisclaimer}` |
| `GET|PUT /places/{id}/payroll` | Mới | Thông tin thuế của nơi làm (mục 7.2); kiểm: cột 甲 ở ≥ 2 nguồn → cảnh báo (không chặn), `paySourcePlaceId` phải là nơi làm của chính thành viên, không trỏ vòng |
| `GET|PUT /tax-settings` | Mới | Thông tin thuế chung (cư trú, thuế cư trú, 国保, 国民年金); tách khỏi `/settings` để không đổi hợp đồng cũ (P-10) |
| `POST|PUT /pay-records`, `GET /pay-records` | Đổi, **thêm** | Thêm khóa tùy chọn `deductions` ở body và kết quả; client cũ không gửi thì không đổi gì |

`PayrollSlip`: `{sourcePlaceId, sourceName, places: [ids], workMonths, taxYear, datasetVersion, residency,
withholdingColumn, dependents, payPeriod, grossYen, nonTaxableYen, taxableYen, socialInsuranceWithheldYen,
withholdingBaseYen, withholdingYen, withholdingRow: {lower, upper}, residentTaxWithheldYen, otherDeductionsYen,
totalDeductionsYen, netEstimateYen, recorded: {grossYen, netYen, deductions} | null, lines: [{code, yen, state:
NONE|NOT_APPLICABLE|UNKNOWN|AMOUNT}], status, warnings: [{code, message}]}`. Tên trường theo yêu cầu mục 6, đổi sang
camelCase như các DTO hiện có.

---

## 9. Tác động UI/UX

Tái dùng design system của `/work` (`wk-dlg`, `wk-input`, `date-field`, `.seg`, `.note`, `alert`), mọi chữ từ API qua
`esc()`, trình duyệt không tự tính tiền.

- **Hộp thoại "Thu nhập ước tính"** (`#dlg-income`): thêm mục **"Bảng lương tháng (ước tính)"** trước "Bảng lương đã
  nhận": chọn tháng trả lương; mỗi nguồn trả một thẻ theo bố cục của yêu cầu (Tổng lương trước thuế · Thu nhập chịu thuế ·
  Các khoản khấu trừ · Tổng khấu trừ · số còn lại); dưới cùng thẻ tổng của mọi nguồn và danh sách "Đóng riêng (không trừ
  vào lương)". Mỗi thẻ ghi "Bảng thuế năm 2026 · 国税庁 (令和8年分 源泉徴収税額表)" với liên kết nguồn. Thẻ `INCOMPLETE`
  hiện danh sách việc cần khai với nút mở đúng form; thẻ `UNSUPPORTED` nói lý do.
- **Form nơi làm** (`#place-form`): nhóm "Thuế và khấu trừ ở nơi làm này": 甲 / 乙 / Chưa biết (nút "?" mở chú thích tiếng
  Việt: "甲: bạn đã nộp tờ khai 扶養控除等申告書 cho nơi này. Mỗi người chỉ nộp cho một nơi. 乙: nơi làm còn lại, bị trừ nhiều
  hơn, phần dư có thể được trả lại khi tự khai thuế."), số người phụ thuộc trên tờ khai, có khai 勤労学生 không, trả lương
  theo tháng/khác, trả trong tháng / tháng sau / 2 tháng sau / chưa biết, "Trả chung bảng lương với…", thuế cư trú và bảo
  hiểm trừ qua lương ở nơi này (Không áp dụng / Trừ qua lương: số tiền mỗi tháng / Chưa biết).
- **Cài đặt** (`work-settings.js`): nhóm "Thông tin thuế chung": ở Nhật từ 1 năm trở lên (cư trú) / dưới 1 năm / chưa
  biết; thuế cư trú; 国保; 国民年金 (đang đóng / hoãn theo 学生納付特例 / được miễn / chưa đến 20 tuổi / chưa biết).
- **Form phiếu lương**: thêm phần gấp "Các khoản khấu trừ trên phiếu lương (không bắt buộc)".
- Lời văn: mọi số là "ước tính"; dòng miễn trừ của yêu cầu (sau khi Q-02 chốt); giải thích P-07 ("Thuế bị trừ hằng tháng
  có thể cao hơn thuế cả năm; phần trừ dư được trả lại khi điều chỉnh cuối năm hoặc khi tự khai thuế.").
- Kiểm ở 320, 375, 768, 1024, 1440 px như quy định của dự án; thẻ một cột trên điện thoại.

---

## 10. Danh sách tệp dự kiến thay đổi

**Mới**

| Tệp | Mục đích |
|---|---|
| `src/main/java/com/sep490/vsa/feature/work/payroll/*.java` (khoảng 10 tệp, mục 6) | Lõi tính |
| `src/main/java/com/sep490/vsa/feature/work/WorkPayrollService.java` | Điều phối |
| `src/main/resources/work/tax/withholding-2026.json`, `withholding-2027.json` | Bảng thuế có phiên bản |
| `src/main/resources/db/migration/V45__work_payroll_settings.sql` | 3 cột JSON (chỉ khi Q-01 đồng ý) |
| `tools/tax/` (script tạo và đối chiếu tệp JSON từ Excel + PDF của 国税庁) | Tái tạo dữ liệu mỗi năm |
| `src/main/resources/static/assets/js/pages/work-payroll.js`, `assets/js/lib/work-payroll.js` | Giao diện bảng lương tháng (lib thuần, có test Node) |
| Test: `payroll/WithholdingTableDataTest`, `payroll/WithholdingTaxCalculatorTest`, `payroll/PayrollPeriodsTest`, `payroll/PayrollCalculatorTest`, `WorkPayrollFlowTest`, `WorkPayrollSettingsFlowTest`, `src/test/js/work-payroll.test.mjs` | Mục 11 |

**Sửa**

| Tệp | Thay đổi |
|---|---|
| `WorkController.java` | 3 endpoint mới |
| `WorkDtos.java` | Bản ghi mới; `PayRecord` thêm `deductions` |
| `WorkPayRecordService.java`, `WorkPayRecordRepository.java` | Đọc/ghi `deductions`, kiểm tổng ≤ gross |
| `WorkPlaceService.java`, `WorkPlaceRepository.java` | Đọc/ghi `payroll_settings`; xóa nơi làm thì gỡ `paySourcePlaceId` trỏ tới nó |
| `WorkSettingsRepository.java`, `WorkSettingsService.java`, `WorkSettingsController.java` | `tax_settings` |
| `rules/WorkWarnings.java` | `TAX_DISCLAIMER`; danh sách cụm cấm theo Q-02 |
| `WorkSqlErrors.java` | Nhận lỗi thiếu cột V45 |
| `static/pages/work.html`, `pages/work-income.js`, `pages/work.js` (form nơi làm), `pages/work-settings.js`, `lib/work-money.js`, `css/work.css` | UI mục 9 |
| `income/IncomeWordingTest.java`, `WorkPayRecordFlowTest.java`, `WorkSecurityFlowTest.java`, `WorkMigrationFlowTest.java` / `WorkBeforeMigrationFlowTest.java`, `src/test/js/work-money.test.mjs` | Cập nhật theo thay đổi |
| `CLAUDE.md`, `docs/contribution/so-lam-them-hop-dong-phase-2-3.md` (§0.8, "Not built"), `docs/database/database-design.md` | Tài liệu |

---

## 11. Kế hoạch kiểm thử

Nguyên tắc: kết quả mong đợi của mọi test thuế **chép từ bảng 国税庁** (mục 4.1, 4.2), ghi rõ dòng nguồn trong test; không
lấy số từ chính code đang test. Không test nào gọi Internet. Test luồng chạy trên DB riêng (`-Dwork.test.db=…`) như các test
của module.

| TC | Kịch bản | Mức | Dữ liệu → kết quả mong đợi (nguồn) |
|---|---|---|---|
| TC-01 | Không có thu nhập | Đơn vị + luồng | gross 0 → thuế 0, trạng thái `NO_INCOME`, còn lại 0 |
| TC-02 | Khoảng không phát sinh thuế | Đơn vị | 2026 甲0: 100.000 → 0 ("dưới 105.000"); 乙: 100.000 → 3.063 (3,063%) |
| TC-03 | 100.000, 甲 | Đơn vị | 2026 → 0; 2027 → 0 (dưới 111.000) |
| TC-04 | 150.000, 甲 | Đơn vị | 2026 甲0 → 2.420; 甲1 → 810 (dòng 149.000–151.000) |
| TC-05 | 200.000, 甲 | Đơn vị | 2026 甲0 → 4.340 (199.000–201.000) |
| TC-06 | 200.000, 乙 | Đơn vị | 2026 → 19.700 |
| TC-07 | 300.000 | Đơn vị | 2026 甲0 → 7.930, 乙 → 53.600 (299.000–302.000) |
| TC-08 | Ngay dưới ngưỡng | Đơn vị | 104.999 → 0; 150.999 → 2.420 |
| TC-09 | Đúng ngưỡng | Đơn vị | 105.000 → 170; 151.000 → 2.520 (cận dưới tính vào dòng: 以上) |
| TC-10 | Ngay trên ngưỡng | Đơn vị | 105.001 → 170; 151.001 → 2.520 |
| TC-11 | Hai doanh nghiệp | Đơn vị + luồng | A 甲 100.000 → 0; B 乙 50.000 → 3,063% (1.531 hoặc 1.532 theo V-01); không cộng 150.000 rồi tra |
| TC-12 | Hai việc cùng một nguồn trả | Đơn vị + luồng | 100.000 + 50.000 gộp, 甲0 → 2.420 (một lần tra) |
| TC-13 | Không phát sinh thuế cư trú | Đơn vị | dòng thuế cư trú "Không phát sinh", 0 trong tổng khấu trừ |
| TC-14 | Thuế cư trú trừ qua lương | Đơn vị + luồng | 150.000, 甲0, thuế cư trú 5.700 → khấu trừ 2.420 + 5.700 = 8.120; còn lại 141.880 |
| TC-15 | Thuế cư trú đóng riêng | Đơn vị | không vào tổng khấu trừ; nằm ở "Đóng riêng" |
| TC-16 | Bảo hiểm trừ qua lương | Đơn vị | gross 165.000, bảo hiểm 15.000 → cơ sở 150.000 → 2.420 (2026 甲0); tổng khấu trừ 17.420 |
| TC-17 | Bảo hiểm đóng riêng | Đơn vị | 国保 tự đóng không làm giảm cơ sở tra bảng; nằm ở "Đóng riêng" |
| TC-18 | Hưu trí được hoãn | Đơn vị | 国民年金 `STUDENT_DEFERRAL` → "Không phát sinh" trong "Đóng riêng", không tự đặt khi chưa khai |
| TC-19 | Không tính trùng thuế phục hưng | Đơn vị | 150.000 甲0 2026 → đúng 2.420 (không phải 2.470 = 2.420 × 1,021) |
| TC-20 | Sửa / xóa ca | Luồng | thêm ca → gross và thuế đổi theo dòng bảng mới; xóa ca → về số cũ |
| TC-21 | Đổi 甲/乙 | Luồng | cùng 150.000: 甲0 2.420 → 乙 8.300 |
| TC-22 | Đổi năm thuế | Đơn vị | 150.000 甲0 trả 12/2026 → 2.420; trả 01/2027 → 2.080; 乙 8.300 → 8.100 |
| TC-23 | Tháng lịch sử | Đơn vị + luồng | trả năm 2025 → `UNSUPPORTED` (không có bảng 2025), không có số; tháng có phiếu lương vẫn hiện số thật |
| TC-24 | Số âm / không hợp lệ | Luồng | phiếu lương: khoản âm, tổng khấu trừ > gross, chữ thay số → 400 với `fields`; cài đặt: số người 8, cột lạ → 400 |
| TC-25 | Người không cư trú | Đơn vị + luồng | `UNSUPPORTED`, không có số (hoặc theo Q-06) |
| TC-26 | Phụ cấp không chịu thuế | Đơn vị | gross 160.000 gồm đi lại 10.000 → chịu thuế 150.000 → 2.420 |
| TC-27 | Thiếu thông tin nhóm thuế | Đơn vị + luồng | cột chưa khai → `INCOMPLETE`, không có số còn lại, có việc cần khai |
| TC-28 | Tháng làm khác tháng trả | Đơn vị + luồng | làm 12/2026, trả tháng sau, 150.000 甲0 → năm thuế 2027 → 2.080 |
| TC-29 | Truy cập của người khác | Luồng (`WorkSecurityFlowTest`) | `GET /places/{id-người-khác}/payroll` → 404; `/payroll` chỉ thấy của mình; khách 401; nhân viên 403 MSG18 |
| TC-30 | Hồi quy | Toàn module | `mvn -o test -Dtest='com.sep490.vsa.feature.work.**.*Test'` + `node --test src/test/js/` (các tệp work-*) |

Thêm:
- `WithholdingTableDataTest`: tệp JSON đúng khuôn, khoảng liền nhau, số dòng; **15–20 ô kiểm tay** chép từ PDF (mục 4.1/4.2).
- Kiểm lời văn: mọi thông báo của gói `payroll` qua danh sách cụm cấm (sau Q-02).
- End-to-End: dự án **không có** khung E2E tự động. Đề xuất kiểm bằng trình duyệt trên một bản chạy cục bộ với DB thử (không
  dùng DB chung): tạo 2 nơi làm (甲 và 乙), ca, phiếu lương; chụp màn hình ở 375 px và 1440 px. Sẽ báo đúng là kiểm tay.

---

## 12. Phân tích rủi ro

| Rủi ro | Mức | Giảm thiểu |
|---|---|---|
| Chép sai một ô của bảng thuế | Cao | Hai nguồn chính thức độc lập (Excel và PDF) phải trùng từng ô; test ô kiểm tay; khoảng liền nhau và đơn điệu kiểm khi khởi động |
| Thành viên khai sai 甲/乙 hoặc tự nhận 勤労学生 | Trung bình | Chú thích có nguồn; "Chưa biết" → `INCOMPLETE` thay vì đoán; cảnh báo khi 2 nơi cùng 甲 |
| Hiểu số ước tính là số chắc chắn | Trung bình | Luôn ghi "ước tính", đặt cạnh số thật của phiếu lương, dòng miễn trừ, giải thích P-07 |
| Năm thuế sai do không biết ngày trả lương | Trung bình | Hỏi "trả lương sau N tháng"; chưa khai → cảnh báo trên thẻ; tháng 12/1 hiện rõ năm bảng thuế |
| Luật đổi (bảng 2028, đề cương 令和9年度 cuối 12/2026) | Trung bình | Bộ dữ liệu theo năm; năm chưa có tệp → `UNSUPPORTED`, không lấy năm khác |
| Nhãn thuế đặc biệt sai từ 2027 | Thấp | Nhãn nằm trong tệp dữ liệu của từng năm (Q-03) |
| Áp V45 lên DB dùng chung làm hỏng senpaioi.com | Thấp | Chỉ thêm cột NULL; trình tự sao lưu → dump thử → Flyway; code đọc cột mới chịu được DB chưa có V45 (503 WMSG-11) |
| Chậm khi đọc cả năm | Thấp | Dùng lại một lần `WorkIncomeService.reports` cho năm; bảng thuế nạp một lần vào bộ nhớ |
| Thay đổi phạm vi đã chốt ("Not built") làm lệch tài liệu | Thấp | Cập nhật hợp đồng §0.8 và CLAUDE.md cùng lúc với code |

---

## 13. Quyết định cần BA / người dùng xác nhận

| Mã | Câu hỏi | Lựa chọn | Khuyến nghị |
|---|---|---|---|
| **Q-01** | Lưu cài đặt thuế ở đâu | A: V45 thêm 3 cột JSON vào `work_places`, `work_member_settings`, `work_pay_records` · B: ~20 cột có kiểu · (không có cách nào không đổi DB mà vẫn để backend là nguồn đúng duy nhất) | A. Không tạo bảng mới. Cần đồng ý cả việc áp V45 lên DB dùng chung bằng Flyway |
| **Q-02** | Cụm "Lương thực nhận dự kiến" và dòng miễn trừ có chữ "thực nhận" đang bị cấm (§0.8, `IncomeWordingTest`) | A: cho phép riêng cụm "thực nhận dự kiến" trên thẻ bảng lương, luôn kèm "ước tính" và tổng lương · B: dùng "Lương còn lại sau khấu trừ (ước tính)" | A nếu nhóm muốn đúng chữ của yêu cầu; sửa test cho đúng một cụm được phép |
| **Q-03** | Nhãn thuế đi kèm | A: theo năm: 2026 "Thuế thu nhập và thuế phục hưng", 2027 "Thuế thu nhập, thuế phục hưng và thuế quốc phòng" · B: một nhãn chung "Thuế thu nhập khấu trừ tại nguồn (gồm thuế đặc biệt)" | A (đúng luật từng năm) |
| **Q-04** | Chưa khai 甲/乙 | A: `INCOMPLETE`, không có số, gợi ý khoảng 甲–乙 · B: coi là 乙 (thận trọng) · C: coi là 甲 | A |
| **Q-05** | Tháng trả lương chưa khai; có làm 締め日 không | A: coi như trả trong tháng làm + cảnh báo; chỉ hỗ trợ chốt cuối tháng · B: bắt buộc khai trước khi tính · C: thêm 締め日 ngay | A, 締め日 làm sau |
| **Q-06** | Người không cư trú | A: `UNSUPPORTED`, chỉ giải thích · B: tính 20,42% sau khi kiểm V-04 | A |
| **Q-07** | Năm hỗ trợ | A: 2026 và 2027 (bảng đã đọc) · B: thêm 2025 (bảng 令和7年分) cho lịch sử | A |
| **Q-08** | Đổi cài đặt thuế giữa năm | A: một cài đặt cho mọi tháng; tháng có phiếu lương giữ số thật · B: cài đặt theo tháng hiệu lực (lưu lịch sử trong JSON) | A |
| **Q-09** | Kỳ trả lương | A: chỉ theo tháng (月額表); ngày/tuần → `UNSUPPORTED` · B: thêm 日額表 | A |
| **Q-10** | Loại bảo hiểm | A: ở nơi làm: "bảo hiểm xã hội" (健康保険 + 厚生年金) và bảo hiểm thất nghiệp; ở cài đặt chung: 国保, 国民年金 (luôn đóng riêng) · B: 5 loại × 5 trạng thái ở mỗi nơi làm như yêu cầu | A (国保, 国民年金 không bao giờ trừ qua lương) |
| **Q-11** | Số thuế cư trú để dự báo tháng chưa có phiếu lương | A: số mỗi tháng khai ở nơi làm, phiếu lương ghi đè · B: chỉ lấy từ phiếu lương | A |
| **Q-12** | Lương tháng trên 740.000 | A: tính theo các bậc in trong bảng (sau V-02) · B: `UNSUPPORTED` | B (du học sinh gần như không tới mức này; ít rủi ro) |
| **Q-13** | Làm tròn 乙 3,063% | Theo văn bản chính thức sau khi kiểm V-01 | — |
| **Q-14** | Phụ cấp ngày lễ, phụ cấp khác | A: không tự tính; nhập qua phiếu lương (gross và khoản không chịu thuế) · B: thêm quy tắc ngày lễ (cần dữ liệu ngày nghỉ luật định của từng nơi) | A |
| **Q-15** | Thuế cả năm, số có thể được hoàn, thuế cư trú năm sau ([NC] T2, T3) | A: ngoài phạm vi lần này, chỉ có câu giải thích · B: làm cùng | A |
| **Q-16** | Nơi giữ bảng thuế | A: tệp JSON trong mã nguồn, mỗi năm một tệp qua PR có người duyệt · B: Admin sửa trên trang (như D-28) | A (bảng ~400 dòng × 9 cột, sửa tay trên trang dễ sai) |

---

## 14. Việc tiếp theo sau khi được duyệt

1. Kiểm V-01…V-04 (chỉ những điểm thuộc lựa chọn được duyệt).
2. Tạo `withholding-2026.json`, `withholding-2027.json` bằng script đối chiếu Excel + PDF; viết `WithholdingTableDataTest`.
3. Lõi `payroll/` + test đơn vị (TC-01…TC-19, TC-22, TC-23, TC-25…TC-28).
4. V45 (nếu Q-01 duyệt), service, API, test luồng (TC-20, TC-21, TC-24, TC-29).
5. UI + test Node; kiểm giao diện ở các độ rộng quy định.
6. Hồi quy toàn module (TC-30); báo cáo lệnh, mã thoát, số test thật sự đã chạy.
