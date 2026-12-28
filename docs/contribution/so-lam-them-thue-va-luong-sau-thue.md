# Sổ làm thêm: thuế và "lương sau thuế" của du học sinh

Báo cáo nghiên cứu · 21/12/2026 · Trạng thái: chờ nhóm đọc và chốt các quyết định ở mục 9

Phạm vi: du học sinh Việt Nam (tư cách 留学) làm thêm ở Nhật, lương trả bằng yên. Mọi con số dẫn từ văn bản của cơ
quan nhà nước Nhật (国税庁, 総務省, 厚生労働省, 日本年金機構, chính quyền địa phương) và đề cương cải cách thuế của
đảng cầm quyền; mỗi điều ghi mức độ đã kiểm chứng (mục 2). Báo cáo không phải tư vấn thuế cho một người cụ thể.

## 1. Tóm tắt

- **Vì sao Sổ làm thêm chưa có lương sau thuế:** đây là lựa chọn có chủ đích của thiết kế Phase 1–3. Hợp đồng
  `so-lam-them-hop-dong-phase-2-3.md` ghi "Not built: income after tax or deductions (never computed), tax owed" và cấm
  dùng "thực nhận" cho một con số do máy tính ra. Hiện trang chỉ có thu nhập **trước thuế** (ước tính), so với mốc thu
  nhập năm (BR-W13), và số "Sau khấu trừ (差引支給額)" mà thành viên **tự gõ** từ phiếu lương.
- **Tiền làm thêm của du học sinh Việt Nam phải chịu thuế Nhật.** Hiệp định thuế Nhật–Việt (điều 20) chỉ miễn khoản tiền
  sinh hoạt, học phí gửi từ **nước ngoài**; tiền làm thêm trả ở Nhật thì 国税庁 viết rõ là không được miễn [1].
- **Lương du học sinh thường bị trừ hai thứ:** thuế thu nhập khấu trừ tại nguồn (源泉所得税, mỗi tháng) và thuế cư trú
  (住民税, từ tháng 6 của năm **sau** năm có thu nhập). Bảo hiểm y tế và hưu trí qua nơi làm thường không có, vì sinh viên
  bị loại khỏi diện người làm ngắn giờ [16]; bảo hiểm y tế quốc dân (国保) và hưu trí quốc dân (国民年金) do sinh viên
  tự đóng cho địa phương, không trừ vào lương.
- **Khoản trừ mỗi tháng phụ thuộc gần như hoàn toàn vào "cột 甲 hay 乙".** Cùng lương 150.000 yên một tháng năm 2026:
  nơi làm chính (đã nộp tờ khai 扶養控除等申告書, cột 甲) trừ 2.420 yên; nơi làm thứ hai (cột 乙) trừ 8.300 yên [5].
- **Năm 2026 mốc thuế thu nhập là 178万円** (74万 khấu trừ lương tối thiểu + 104万 khấu trừ cơ bản) [3][8], nhưng bảng
  khấu trừ hàng tháng của năm 2026 và cả bảng mới từ 01/2027 **không tính phần cộng thêm** của khấu trừ cơ bản [3][5][6].
  Vì vậy người lương thấp bị trừ hàng tháng nhiều hơn số thuế cả năm, và phần dư được trả lại khi điều chỉnh cuối năm
  (年末調整) hoặc khi tự khai thuế (確定申告).
- **Với du học sinh, thuế cư trú thường lớn hơn thuế thu nhập rất nhiều:** khấu trừ cơ bản của thuế cư trú vẫn chỉ 43万
  [12][13], mốc không phát sinh thuế khoảng 110万 lương năm 2025 và 119万 lương năm 2026 [13], thuế suất 10%. Ví dụ lương 180万 năm 2026:
  thuế thu nhập cả năm khoảng 1.000 yên, thuế cư trú năm sau khoảng 68.000 yên (mục 7).
- **Mốc thuế rất gần với giờ làm tối đa.** Làm đủ 28 giờ mỗi tuần quanh năm với lương tối thiểu Tokyo (1.226 yên từ
  03/10/2025) là khoảng 1.785.000 yên, đã qua mốc 178万; còn mốc 163万 của khấu trừ 勤労学生 và mốc 119万 của thuế cư
  trú thì qua sớm hơn nhiều.
- **Mốc còn đổi:** từ thu nhập năm 2028, theo luật hiện hành, phần cộng thêm hết hạn và mốc thuế thu nhập giảm còn khoảng
  168万 [3]. Đề cương cải cách thuế 令和9年度 của đảng cầm quyền (18/12/2026) không đổi điểm này và chỉ ghi "sẽ xem xét"
  mốc của thuế cư trú [19]; Bộ Tài chính chưa đăng đề cương của Chính phủ (kiểm tra ngày 21/12/2026).
- **Khuyến nghị:** làm được, và nên làm theo ba phần độc lập, đều là **ước tính có nguồn**: (1) thuế khấu trừ mỗi tháng
  theo đúng phương pháp tính bằng máy của 国税庁, đã thử khớp 3/3 ví dụ mẫu; (2) thuế thu nhập cả năm và số có thể được
  trả lại; (3) thuế cư trú năm sau. Phiếu lương thành viên nhập vẫn là số thật. Cần chốt 9 quyết định (mục 9) trước khi
  viết hợp đồng API.

## 2. Phương pháp và mức độ kiểm chứng

Nguồn đọc ngày 21/12/2026. Văn bản PDF được trích chữ bằng `pdftotext`; hai trang HTML mã Shift_JIS được đọc lại sau khi
chuyển mã. Nhãn dùng trong báo cáo:

| Nhãn | Nghĩa |
|---|---|
| VERIFIED | Đã đọc văn bản gốc của cơ quan nhà nước, số liệu chép trực tiếp |
| MỘT PHẦN | Chỉ đọc qua trích đoạn (kết quả tìm kiếm) hoặc tự cộng từ các thành phần đã VERIFIED |
| CHƯA KIỂM | Chưa tìm được hoặc chưa đọc được văn bản gốc; không dùng làm số liệu trong sản phẩm |

Các số trong ví dụ (mục 7) được tính lại bằng một đoạn script theo công thức của 国税庁. Script khớp đúng 3/3 ví dụ mẫu
trong tài liệu 令和9年分 [6] và 12/15 dòng của bảng tháng 令和8年分 [5]; 3 dòng còn lại lệch 10–90 yên ở sát ngưỡng, vì
bảng tính theo giá trị giữa mỗi khoảng lương, điều 国税庁 nói rõ và cho phép, chênh lệch được tính lại khi 年末調整 [6].

## 3. Sổ làm thêm hiện có gì

| Thành phần | Hiện trạng | Vị trí |
|---|---|---|
| Thu nhập ước tính | Trước thuế: lương cơ bản, phụ cấp đêm, làm ngoài giờ, tiền đi lại; theo tháng và nơi làm | `feature/work/income/IncomeCalculator`, `GET /api/me/work/income` |
| Mốc thu nhập năm | So thu nhập (trừ tiền đi lại ≤ 150.000/tháng) với `NO_TAX_SALARY` (2023–2026) và `STUDENT_DEDUCTION_SALARY` (2025–2026) | `ThresholdCheck`, bảng `work_income_thresholds` (V34) |
| Phiếu lương | Thành viên tự nhập tổng lương, tiền đi lại, "Sau khấu trừ (差引支給額)" | `WorkPayRecordService`, `work_pay_records` |
| Lời văn | "Thu nhập là ước tính trước thuế và các khoản khấu trừ…"; cấm "miễn thuế", "không phải nộp thuế", "thực nhận" như số tính ra | `WorkWarnings.INCOME_DISCLAIMER`, hợp đồng §0.8 |
| Chưa làm | Thuế, bảo hiểm, ngày chốt lương (締め日), ngày trả lương | hợp đồng phase 2–3, đầu tài liệu |

Hai điểm của dữ liệu hiện có cần lưu ý cho phần mới: tháng của thu nhập đang lấy theo **ngày bắt đầu ca**, trong khi
năm thuế tính theo **ngày được trả lương**; và bảng mốc chưa có dòng năm 2027 (178万, VERIFIED [3]).

## 4. Lương làm thêm bị trừ những gì

| Khoản | Ai thu, khi nào | Du học sinh làm thêm ≤ 28 giờ/tuần | Nguồn |
|---|---|---|---|
| Thuế thu nhập khấu trừ tại nguồn (源泉所得税) | Nơi làm trừ mỗi lần trả lương, theo bảng của năm trả lương | Có, nếu lương tháng vượt mức đầu bảng (cột 甲) hoặc từ đồng đầu tiên (cột 乙) | [5][6] VERIFIED |
| Thuế cư trú (住民税) | Địa phương nơi có địa chỉ ngày 1/1, tính trên thu nhập năm trước; nơi làm trừ vào lương tháng 6 đến tháng 5 năm sau (特別徴収) hoặc tự nộp 4 kỳ | Có, từ năm sau năm có thu nhập vượt mốc | [12][15] VERIFIED |
| Bảo hiểm y tế, hưu trí qua nơi làm (健康保険・厚生年金) | Nơi làm trừ hàng tháng | Thường không: người làm ngắn giờ phải "không phải là sinh viên"; ngoại lệ: nghỉ học tạm thời, học buổi tối, hàm thụ… | [16] VERIFIED |
| Bảo hiểm thất nghiệp (雇用保険) | Nơi làm trừ hàng tháng | Thường không: sinh viên học ban ngày (昼間学生) không thuộc diện, có ngoại lệ | [17] MỘT PHẦN |
| Bảo hiểm y tế quốc dân (国民健康保険) | Sinh viên tự đóng cho địa phương | Có, mức phí do địa phương định | CHƯA KIỂM |
| Hưu trí quốc dân (国民年金) | Sinh viên tự đóng, hoặc xin hoãn bằng 学生納付特例 | Từ 20 tuổi; có thể xin hoãn nếu thu nhập năm trước dưới mốc (128万 + …) | [18] VERIFIED (mức phí 17.920 yên/tháng năm 2026: MỘT PHẦN) |

Hệ quả cho sản phẩm: "lương sau thuế" của một tháng = tổng lương − thuế thu nhập khấu trừ tháng đó − thuế cư trú tháng
đó (nếu có) − các khoản riêng của nơi làm (tiền ở, tiền ăn… không có quy tắc chung, không tính). 国保 và 国民年金 không trừ
vào lương nhưng **được trừ khi tính thuế** nếu thành viên khai (khấu trừ phí bảo hiểm xã hội).

## 5. Thuế thu nhập (所得税)

### 5.1 Người cư trú và người không cư trú

- Người cư trú (居住者) là người có địa chỉ (住所) ở Nhật, hoặc đã có chỗ ở (居所) liên tục từ 1 năm trở lên; còn lại là
  người không cư trú [2] (VERIFIED). Người đến Nhật được **coi là** có địa chỉ ở Nhật khi có công việc thường cần ở Nhật
  liên tục từ 1 năm trở lên [2] (VERIFIED). Trang ví dụ của 国税庁 nói về thực tập sinh 1 năm, không nói riêng về du học
  sinh, nên cách xếp du học sinh là CHƯA KIỂM: khóa học từ 1 năm trở lên và có 住民票 thì thường được xử lý như người cư
  trú; người dự định ở dưới 1 năm có thể là người không cư trú.
- Lương của người không cư trú bị khấu trừ 20,42% và thường kết thúc ở đó (không 年末調整, không có các khoản khấu trừ)
  (MỘT PHẦN, tài liệu 国税庁 về người không cư trú). Phần cộng thêm của khấu trừ cơ bản chỉ áp dụng cho người cư trú [4]
  (VERIFIED).
- Đề xuất: Sổ làm thêm chỉ tính cho người cư trú và hỏi một câu khi bật phần thuế (mục 9, D-40).

### 5.2 Hiệp định thuế Nhật–Việt

国税庁 trả lời câu hỏi về sinh viên nước ngoài làm thêm: với sinh viên Trung Quốc, tiền làm thêm vừa đủ sinh hoạt và học
phí được miễn (日中租税協定 第21条); với sinh viên Việt Nam (và Ấn Độ, Malaysia), tiền làm thêm ở Nhật 「国外から支払われる
ものではありませんので、免税とされません」 (日越租税協定 第20条) [1] (VERIFIED, 令和8年8月1日現在). Vì vậy Sổ làm thêm không
bao giờ được gợi ý nộp "租税条約に関する届出書" cho thành viên người Việt.

### 5.3 Thuế cả năm (người cư trú, chỉ có lương)

Cách tính: thu nhập từ lương (給与所得) = tổng lương − khấu trừ lương (給与所得控除); thu nhập chịu thuế = 給与所得 −
khấu trừ cơ bản − khấu trừ 勤労学生 (nếu đủ điều kiện) − phí bảo hiểm tự đóng − …; thuế = biểu thuế lũy tiến × 102,1%.

**Khấu trừ lương (給与所得控除)** [3][7] (VERIFIED, 令和8年4月1日現在):

| Tổng lương năm | Năm 2025 | Năm 2026 và 2027 | Từ năm 2028 (luật hiện hành) |
|---|---|---|---|
| Đến 190万 | 65万 | 74万 | 69万 |
| Trên 190万 đến 220万 | 30% + 8万 | 74万 (đến 219,1万; sát 220万 có bảng riêng) | 30% + 8万, không dưới 69万 |
| Trên 220万 đến 360万 | 30% + 8万 | 30% + 8万 | 30% + 8万 |

**Khấu trừ cơ bản (基礎控除)** theo tổng thu nhập (合計所得金額) [3] (VERIFIED):

| Tổng thu nhập | Năm 2026 và 2027 | Từ năm 2028 (luật hiện hành) | Năm 2025 |
|---|---|---|---|
| Đến 132万 | 104万 | 99万 | 95万 |
| Trên 132万 đến 489万 | 104万 | 62万 | 88万 (đến 336万), 68万 (trên 336万) |
| Trên 489万 đến 655万 | 67万 | 62万 | 63万 |
| Trên 655万 đến 2.350万 | 62万 | 62万 | 58万 |

Khấu trừ cơ bản gốc theo luật thuế là 62万 (trước: 58万); phần cộng thêm (42万, 5万, 37万) nằm ở luật đặc biệt
(租税特別措置法 第41条の16の2), có thời hạn, và **chỉ cho người cư trú** [3][4].

**Mốc lương không phát sinh thuế thu nhập** (chỉ có lương, không có thu nhập khác) [8] (VERIFIED) và mốc của
khấu trừ 勤労学生 [3][9] (VERIFIED):

| Năm thu nhập | Mốc thuế thu nhập | Mốc lương để được 勤労学生控除 | Nguồn |
|---|---|---|---|
| 2020–2024 | 103万 (55万 + 48万) | 130万 (tổng thu nhập ≤ 75万) | [8][9] |
| 2025 | 160万 (65万 + 95万) | 150万 (≤ 85万) | [8][3] |
| 2026 | 178万 (74万 + 104万) | 163万 (≤ 89万) | [8][3] |
| 2027 | 178万 | 163万 | [3] |
| Từ 2028 (luật hiện hành) | khoảng 168万 (69万 + 99万) | khoảng 158万 (69万 + 89万) | MỘT PHẦN: tự cộng từ [3] |

**勤労学生控除** [9] (VERIFIED, 令和8年4月1日現在): khấu trừ 27万 khi tính thuế thu nhập. Điều kiện: có thu nhập từ làm
việc; tổng thu nhập ≤ 89万 (năm 2026; năm 2025 là 85万), trong đó thu nhập không phải lương ≤ 10万; và là học sinh, sinh
viên của trường theo 学校教育法, hoặc của 専修学校・各種学校 có khóa học đạt điều kiện (khóa từ 1 năm, ≥ 800 giờ học
mỗi năm…). Trang của 国税庁 không nói về trường tiếng Nhật; trường hợp không chắc thì hỏi trường. Sinh viên trường 専修学校
hoặc 各種学校 cần giấy chứng nhận của trường.

**Biểu thuế** [10] (VERIFIED): thu nhập chịu thuế đến 1.949.000 yên: 5%; 1.950.000–3.299.000: 10% − 97.500; 3.300.000–
6.949.000: 20% − 427.500; tiếp theo 23%, 33%, 40%, 45%. Thuế bổ sung: đến hết năm 2026 là 復興特別所得税 2,1%; từ thu
nhập năm 2027 là 防衛特別所得税 1% + 復興特別所得税 1,1% (kéo dài đến năm 2047), tổng vẫn 2,1%, nên hệ số 102,1% và
cách tính khấu trừ không đổi [3] (VERIFIED).

Thời điểm áp dụng cải cách năm 2026: luật có hiệu lực ngày 01/12/2026 cho cả năm 2026; khấu trừ hàng tháng đến hết tháng
11/2026 không đổi; 年末調整 tháng 12/2026 tính cả năm theo mức mới và trả lại phần đã trừ dư; từ lương trả ngày
01/01/2027 dùng bảng 令和9年分 [3][4] (VERIFIED).

### 5.4 Khấu trừ hằng tháng: cột 甲 và cột 乙

- Cột 甲: cho người đã nộp tờ khai 「給与所得者の扶養控除等申告書」 cho nơi trả lương đó; cột 乙: mọi trường hợp khác [5]
  (VERIFIED). Tờ khai này chỉ nộp cho một nơi trả lương chính (所得税法 第194条; CHƯA KIỂM trong lần này), nên nơi làm thứ
  hai luôn là cột 乙.
- Người tự khai là 勤労学生 trên tờ khai được tính thêm 1 người vào "số người phụ thuộc" của bảng [5][6] (VERIFIED): mỗi
  tháng được trừ thêm 31.667 yên (bằng 38万 một năm, cao hơn khấu trừ 27万 thật), phần chênh được tính lại cuối năm.
- Số đem tra bảng là lương tháng sau khi trừ phí bảo hiểm xã hội trừ qua lương [5].

**Phương pháp tính bằng máy cho cột 甲** (財務省告示; bảng 令和8年分 [5] và 令和9年分 [6], VERIFIED): A = lương tháng sau
bảo hiểm; B = A − khấu trừ lương tháng − 31.667 × số người − khấu trừ cơ bản tháng; thuế = công thức theo B, làm tròn
đến 10 yên.

| Thành phần (mỗi tháng) | Bảng 令和8年分 (lương trả trong năm 2026) | Bảng 令和9年分 (từ 01/01/2027) |
|---|---|---|
| Khấu trừ lương, A thấp | 54.167 (A ≤ 158.333) | 57.500 (A ≤ 169.444) |
| Khấu trừ lương, các bậc tiếp | A × 30% + 6.667 (đến 299.999); A × 20% + 36.667 (đến 549.999); A × 10% + 91.667 (đến 708.330); 162.500 | giống bên trái |
| Khấu trừ cơ bản | 48.334 (A ≤ 2.120.833), sau đó 40.000 / 26.667 / 13.334 / 0 | 51.667 (A ≤ 2.120.833), sau đó giống bên trái |
| Tương ứng một năm | 65万 + 58万 | 69万 + 62万 |
| Thuế theo B | B × 5,105% (B ≤ 162.500); B × 10,210% − 8.296 (đến 275.000); B × 20,420% − 36.374 (đến 579.166); … | giống bên trái |

Hai bảng đều dùng khấu trừ **gốc** (65万/69万 và 58万/62万), không có phần cộng thêm lên 74万 và 104万 của năm 2026–2027
[3][5][6]. Đây là lý do người lương thấp luôn bị trừ dư trong năm.

**Cột 乙** [5][6] (VERIFIED): lương tháng dưới 105.000 yên (bảng 2026) hoặc 111.000 yên (bảng 2027) bị trừ 3,063%; từ đó
đến 740.000 yên tính theo công thức của 国税庁 (tính thuế của lương chính + phụ và lương chính rồi lấy hiệu, nhân
102,1%). Không có mức lương nào ở cột 乙 được trừ 0 yên.

| Lương tháng (2026) | 甲, 0 người | 甲, khai 勤労学生 | 乙 |
|---|---|---|---|
| 100.000 | 0 | 0 | 3.063 |
| 135.000–137.000 | 1.710 | 0 | 6.100 |
| 149.000–151.000 | 2.420 | 810 | 8.300 |
| 167.000–169.000 | 3.200 | 1.580 | 11.000 |

Nguồn: bảng tháng 令和8年分 [5]; dòng 100.000 tính theo quy tắc 3,063% của cùng bảng. Bảng 2027 ở cùng mức 150.000: 甲
2.080, 甲 + 勤労学生 470, 乙 8.100 (tính bằng công thức [6]).

### 5.5 Điều chỉnh cuối năm và tự khai thuế

- 年末調整: nơi trả lương cột 甲 tính lại thuế cả năm trên lương **của nơi đó** và trả lại hoặc thu thêm vào lương tháng 12
  [3]. Phí 国保, 国民年金 tự đóng được trừ nếu thành viên khai với nơi làm (tờ khai khấu trừ bảo hiểm; CHƯA KIỂM chi tiết thủ
  tục trong lần này).
- Phải tự khai thuế (確定申告) khi, ngoài các trường hợp khác, nhận lương từ hai nơi trở lên và lương chưa được điều chỉnh
  cộng thu nhập khác vượt 20万 yên; không cần khai nếu tổng lương trừ các khoản khấu trừ (trừ khấu trừ cơ bản và vài khoản)
  ≤ 150万 và thu nhập khác ≤ 20万 [11] (VERIFIED, 令和8年4月1日現在).
- Khai để xin trả lại thuế (還付申告) được trong 5 năm kể từ ngày 1/1 năm sau năm thu nhập [11] (VERIFIED). Ví dụ thu nhập
  năm 2026: từ 01/01/2027 đến hết năm 2031.
- Người rời Nhật giữa năm: nơi làm điều chỉnh khi nghỉ việc, hoặc tự khai trước khi đi, hoặc qua người đại diện thuế
  (納税管理人) [4] (MỘT PHẦN). Cẩm nang 47 "Hoàn tất thuế và hồ sơ tiền lương trước khi về nước" đã nói việc này.

## 6. Thuế cư trú (住民税)

- Ai nộp, tính trên gì: người có địa chỉ ở địa phương ngày 1/1, tính trên thu nhập năm trước (1/1–31/12) [12] (VERIFIED).
  Du học sinh năm đầu chưa có thuế cư trú; thu nhập năm 2026 tạo ra thuế cư trú 令和9年度, trừ vào lương từ tháng 6/2027
  đến tháng 5/2028 [15] (VERIFIED).
- Thuế suất: 所得割 10% (tỉnh 4%, thành phố 6%); 均等割 4.000 yên (tỉnh 1.000, thành phố 3.000); cộng 森林環境税 1.000 yên
  từ năm 2024 [12][15] (VERIFIED).
- Khấu trừ: khấu trừ cơ bản **43万** (không đổi trong cải cách năm 2026) [12][13] (VERIFIED); khấu trừ lương tối thiểu 65万,
  thành **74万 từ 令和9年度** (tức thu nhập năm 2026; 5万 trong 9万 tăng thêm chỉ áp dụng 2 năm) [13] (VERIFIED); 勤労学生控除
  26万 với điều kiện tổng thu nhập ≤ 85万 (令和8年度) [14] (MỘT PHẦN, trang của Yokohama, Fukuoka, Osaka; điều kiện cho 令和9年度
  có thể đổi theo thuế thu nhập, CHƯA KIỂM).
- Mốc không phát sinh thuế cư trú (非課税限度額) cho người độc thân: tổng thu nhập ≤ 45万, tương ứng lương **110万** (thu nhập năm 2025) và **119万**
  (thu nhập năm 2026) [13] (VERIFIED). Mốc của 均等割 ở một số địa phương thấp hơn một chút (CHƯA KIỂM, xem trang địa phương).
- 調整控除 (giảm vài nghìn yên cho người thu nhập thấp) chưa được kiểm trong lần này: ví dụ ở mục 7 chưa trừ khoản này.
- Đề cương 令和9年度 (18/12/2026): mốc không phát sinh thuế và khấu trừ cơ bản của thuế cư trú "sẽ xem xét" [19]; chưa có con số mới.
- Rời Nhật: thuế cư trú của năm đã tính vẫn phải nộp; nộp hết trước khi đi hoặc cử người đại diện (CHƯA KIỂM từ trang
  thuế; Cẩm nang 47 nói theo sổ tay của 出入国在留管理庁).

## 7. Ví dụ minh họa

Giả định chung: người cư trú, độc thân, chỉ có lương, không có bảo hiểm trừ qua lương, lương 12 tháng đều được trả trong
năm 2026. Số làm tròn như 国税庁; các số "khoảng" là ước tính.

**Ví dụ A: một nơi làm, cột 甲, 150.000 yên mỗi tháng (tổng 1.800.000 yên)**

| Mục | Không khai 勤労学生 | Có khai 勤労学生 trên tờ khai |
|---|---|---|
| Bị trừ mỗi tháng năm 2026 | 2.420 | 810 |
| Bị trừ cả năm | 29.040 | 9.720 |
| Thuế cả năm 2026 | 1.000 (給与所得 1.060.000 − 104万 = 20.000 × 5% × 102,1%) | 1.000 (tổng thu nhập 106万 > 89万 nên không đủ điều kiện 勤労学生) |
| Trả lại khi 年末調整 12/2026 | khoảng 28.000 | khoảng 8.700 |
| Nếu tự đóng 国保/国民年金 ≥ 20.000 yên và khai | thuế năm 0, trả lại toàn bộ | như bên trái |
| Thuế cư trú 令和9年度 | khoảng 68.000 yên/năm (10% × (106万 − 43万) + 5.000), khoảng 5.700 yên/tháng từ 6/2027 | như bên trái |

Một tháng năm 2027 với cùng lương: 150.000 − 2.080 (khấu trừ tháng, bảng 2027) − khoảng 5.700 (thuế cư trú) ≈ **142.200
yên trước các khoản riêng của nơi làm**. Đây là con số mà thành viên đang hỏi; nó chỉ đúng khi cả ba giả định (cột 甲, có
địa chỉ ở Nhật ngày 1/1/2027, thu nhập 2026 như trên) đúng.

**Ví dụ B: hai nơi làm, cùng tổng 1.800.000 yên năm 2026**

| Mục | Nơi chính (cột 甲), 100.000/tháng | Nơi phụ (cột 乙), 50.000/tháng |
|---|---|---|
| Bị trừ mỗi tháng | 0 (dưới đầu bảng 105.000) | 1.531 (3,063%) |
| Bị trừ cả năm | 0 | 18.372 |
| 年末調整 | Chỉ tính lương nơi này, không đổi | Không có |

Thuế cả năm vẫn khoảng 1.000 yên. Lương chưa điều chỉnh 60万 > 20万 và tổng lương 180万 > 150万 nên phải tự khai thuế
[11]; khi khai được trả lại khoảng 17.000 yên. Không khai thì mất số tiền này. Đây là lời nhắc có ích nhất mà Sổ làm thêm có
thể đưa ra, vì sổ đã biết thành viên có mấy nơi làm.

**Ví dụ C: làm tối đa ở Tokyo năm 2026**

28 giờ × 52 tuần × 1.226 yên = 1.785.056 yên (lương tối thiểu Tokyo từ 03/10/2025, bảng `work_min_wages` V34); cộng thêm các
tuần nghỉ dài được làm đến 8 giờ/ngày thì cao hơn. Người này qua mốc 178万 của thuế thu nhập (thuế năm vài trăm đến vài
nghìn yên), không còn được 勤労学生控除 (163万), và sẽ có thuế cư trú năm sau vì lương trên mốc 119万.

## 8. Đề xuất cho Sổ làm thêm

### 8.1 Nguyên tắc giữ nguyên

- Mọi số tiền thuế là "ước tính", có nguồn và ngày kiểm tra; không bao giờ kết luận về nghĩa vụ thuế của thành viên; không
  "miễn thuế", "không phải nộp thuế" (BR-W13, BR-W15). Phiếu lương thành viên nhập luôn được ưu tiên hơn số ước tính.
- Con số thay đổi theo năm nằm trong bảng dữ liệu có phiên bản (D-28), không nằm trong code. Không gọi Internet, không dịch
  vụ trả phí.
- Quyền riêng tư như phần thu nhập: không ghi log số tiền, không API nào cho nhân viên đọc.

### 8.2 Ba phần, làm theo thứ tự

| Phần | Nội dung | Rủi ro sai | Đề xuất |
|---|---|---|---|
| T1. Thuế bị trừ mỗi tháng | Mỗi nơi làm, mỗi tháng trả lương: thuế khấu trừ theo cột 甲/乙 và bảng của năm trả; "Còn lại sau thuế khấu trừ (ước tính)" | Thấp khi thành viên khai đúng cột; công thức đã kiểm với ví dụ của 国税庁 | Làm trước |
| T2. Thuế cả năm và tiền có thể được trả lại | Thuế năm, tổng đã bị trừ, chênh lệch; nhắc "kiểm tra 年末調整" hoặc "có thể phải tự khai thuế" (2 nơi, mục 5.5) | Trung bình: phụ thuộc 勤労学生, bảo hiểm tự đóng, thu nhập khác | Làm sau T1 |
| T3. Thuế cư trú năm sau | Ước tính 所得割 + 均等割, "nơi làm có thể bắt đầu trừ từ tháng 6/<năm sau>", nhắc khi sắp về nước | Trung bình: khác nhau theo địa phương, 調整控除 chưa kiểm | Làm sau khi kiểm 調整控除 và mốc 均等割 |
| Không làm | Phí 国保 (mỗi địa phương một công thức), bảo hiểm trừ qua lương (sinh viên thường không có), thuế Việt Nam, người không cư trú | — | Chỉ có dòng giải thích |

### 8.3 Dữ liệu (migration tiếp theo: V45)

- `work_tax_rule_sets` (mới): `scope` (`WITHHOLDING_KO`, `WITHHOLDING_OTSU`, `INCOME_TAX_YEAR`, `RESIDENT_TAX`), `tax_year`,
  `payload` JSON (các bậc và số của mục 5–6), `source_url`, `legal_basis` (ví dụ "令和8年4月30日財務省告示第128号"),
  `verified_on`, `verification`. Mỗi năm một dòng mới bằng migration khi 国税庁 đăng bảng (bảng 令和9年分 đăng khoảng cuối
  tháng 8/2026 [4]). Admin chỉ xem, không sửa JSON trên trang (quá dễ sai).
- `work_places`: `withholding_column` (`KO` | `OTSU` | `UNKNOWN`, mặc định `UNKNOWN`), `pay_month_offset` (0 = trả trong tháng
  làm, 1 = tháng sau…).
- `work_member_settings`: `resident_for_tax` (có / không / chưa trả lời), `working_student_claim` (thành viên tự xác nhận
  trường thuộc diện 勤労学生控除), `self_paid_insurance_yen` theo năm (国保 + 国民年金 tự đóng, không bắt buộc).
- `work_income_thresholds`: thêm `NO_TAX_SALARY` 2027 = 1.780.000 và `STUDENT_DEDUCTION_SALARY` 2027 = 1.630.000 (VERIFIED [3]);
  thêm mốc thuế cư trú `RESIDENT_TAX_SALARY` (2025: 1.100.000, 2026: 1.190.000, VERIFIED [13]). Dòng năm 2028 chỉ thêm khi luật
  hoặc đề cương của Chính phủ đã rõ.

### 8.4 Cách tính (tóm tắt để viết hợp đồng)

1. Gom thu nhập ước tính theo **tháng trả lương** = tháng của ca + `pay_month_offset` của nơi làm; năm thuế = năm trả lương.
2. T1: với mỗi (nơi làm, tháng trả): A = thu nhập chịu thuế của tháng (tiền đi lại ≤ 150.000/tháng không tính [REG-TAX-04]);
   cột `KO` → công thức 甲 với số người = 1 nếu `working_student_claim`, ngược lại 0; cột `OTSU` → công thức 乙; `UNKNOWN` →
   hiện cả hai thành một khoảng ("2.420–8.300 yên"). Bảng chọn theo năm trả lương.
3. T2: tổng lương năm → 給与所得 theo bảng năm (gồm bảng riêng 69,1万–220万 của năm 2026–2027) → trừ khấu trừ cơ bản, 勤労学生
   (chỉ khi tổng thu nhập ≤ mốc của năm), bảo hiểm tự đóng → làm tròn 1.000 → biểu thuế × 102,1% → làm tròn 100. So với tổng đã
   trừ ở T1; nhắc tự khai khi có ≥ 2 nơi làm và lương các nơi cột 乙 > 20万.
4. T3: 給与所得 theo bảng thuế cư trú của năm → nếu tổng thu nhập ≤ 45万: 0; ngược lại (給与所得 − 43万 − 26万 nếu đủ điều
   kiện − bảo hiểm) × 10% + 5.000.
5. Phiếu lương thành viên nhập thay số ước tính của tháng đó ở mọi phép cộng (như D-27).

### 8.5 Lời văn

- Được dùng: "Thuế thu nhập có thể bị trừ (ước tính)", "Còn lại sau thuế khấu trừ (ước tính)", "Có thể được trả lại khi điều
  chỉnh cuối năm (ước tính)", "Thuế cư trú năm sau (ước tính), nơi làm có thể trừ từ tháng 6".
- Không dùng: "thực nhận", "lương thật", "miễn thuế", "không phải nộp thuế", "chắc chắn". Số "còn lại sau thuế" luôn đứng cạnh
  tổng lương, không đứng một mình (D-32).
- Dòng miễn trừ mới (đề xuất): "Thuế là ước tính theo bảng của 国税庁 và quy định chung của thuế cư trú, dựa trên giờ làm và
  thông tin bạn nhập; số bị trừ thật do nơi làm và địa phương tính."

### 8.6 Kiểm thử

- Đơn vị: 3 ví dụ của 国税庁 cho cột 甲 2027 (177.000 → 110; 446.000 → 770; 775.200 → 58.790) [6]; các dòng bảng tháng 2026
  ở mục 5.4 (cột 乙 và các dòng 甲 khớp đúng; dòng sát ngưỡng chấp nhận lệch ≤ 100 yên, có ghi chú); mốc 178万/163万/119万.
- Lời văn: thêm các cụm ở 8.5 vào danh sách cấm hiện có (`WorkWarnings.FORBIDDEN_PHRASES`, test Java và Node).
- Không test nào gọi Internet (giữ quy tắc của module).

### 8.7 Rủi ro

| Rủi ro | Giảm thiểu |
|---|---|
| Thành viên khai sai cột 甲/乙 hoặc tự nhận 勤労学生 khi trường không thuộc diện | Giải thích ngắn có nguồn; `UNKNOWN` hiện khoảng; 勤労学生 chỉ là tự khai, có link [9] |
| Năm trả lương khác tháng làm (lương tháng 12 trả tháng 1) | `pay_month_offset` theo nơi làm |
| Luật đổi (năm 2028, đề cương cuối tháng 12/2026) | Dữ liệu theo năm; dòng năm chưa rõ không có số, trang nói "chưa có quy định cho năm này" |
| Thuế cư trú khác theo địa phương | T3 làm sau, ghi "theo quy định chung", liên kết trang địa phương |
| Thành viên hiểu nhầm là con số chắc chắn | Lời văn 8.5, luôn cạnh phiếu lương nhập tay |

## 9. Quyết định cần chốt

| Mã | Câu hỏi | Lựa chọn | Khuyến nghị |
|---|---|---|---|
| D-32 | Có hiện số "còn lại sau thuế" không, gọi là gì | A "Còn lại sau thuế khấu trừ (ước tính)", luôn cạnh tổng lương · B chỉ hiện số thuế, không hiện số còn lại | A; nới quy tắc cấm "thực nhận" thành cấm từ đó, cho phép cụm của A |
| D-33 | Khoản nào được tính | A thuế khấu trừ + thuế cư trú · B thêm bảo hiểm trừ qua lương | A; bảo hiểm qua lương chỉ ghi chú (sinh viên thường không thuộc diện) |
| D-34 | Cột 甲/乙 khi thành viên chưa khai | A hiện khoảng 甲–乙 · B coi là 甲 | A |
| D-35 | Tháng trả lương | A hỏi khi thêm nơi làm ("trả trong tháng / tháng sau"), không có mặc định ngầm · B giữ tháng làm | A |
| D-36 | 勤労学生 | A thành viên tự xác nhận trường thuộc diện; máy chỉ kiểm mốc thu nhập · B không hỗ trợ | A |
| D-37 | Nơi lưu bảng thuế | A migration mỗi năm, Admin chỉ xem · B Admin sửa JSON | A |
| D-38 | Năm chưa có quy định rõ (2028 trở đi) | A không có số, chỉ thông báo · B dùng luật hiện hành (168万) có nhãn | A cho đến khi có đề cương của Chính phủ hoặc luật |
| D-39 | Thuế cư trú (T3) | A làm sau khi kiểm 調整控除 và mốc 均等割 · B làm cùng T1 với nhãn "khoảng" | A |
| D-40 | Người không cư trú | A hỏi "Bạn dự định ở Nhật từ 1 năm trở lên?"; "không" thì chỉ hiện giải thích 20,42% · B không hỏi | A |

## 10. Mốc thời gian cần theo dõi

| Ngày | Việc | Nguồn |
|---|---|---|
| 01/12/2026 | Luật cải cách 2026 có hiệu lực; khấu trừ năm 2026 theo mức mới | [3][4] |
| 12/2026 | 年末調整 theo mức mới; trả lại phần trừ dư | [3] |
| 18/12/2026 | Đề cương 令和9年度 của 自由民主党・日本維新の会: không đổi khấu trừ cơ bản, khấu trừ lương; thuế cư trú "xem xét" | [19] |
| Cuối 12/2026 | Đề cương của Chính phủ (閣議決定), chưa có trên trang Bộ Tài chính ngày 21/12/2026 | [19] |
| 01/01/2027 | Bảng khấu trừ 令和9年分; 防衛特別所得税 1% + 復興特別所得税 1,1% | [3][6] |
| 06/2027 | Thuế cư trú 令和9年度 (thu nhập 2026) bắt đầu trừ vào lương | [13][15] |
| 10/2027 | Bảo hiểm qua nơi làm mở rộng xuống doanh nghiệp 36–50 người; sinh viên vẫn bị loại | [16] |
| Năm 2028 | Phần cộng thêm của khấu trừ cơ bản hết hạn theo luật hiện hành (mốc khoảng 168万) | [3] |

## 11. Nguồn

1. 国税庁, 質疑応答事例 (源泉所得税), câu hỏi về sinh viên nước ngoài làm thêm và hiệp định thuế, 令和8年8月1日現在 —
   https://www.nta.go.jp/law/shitsugi/gensen/06/62.htm (VERIFIED)
2. 国税庁, タックスアンサー No.2875 「居住者と非居住者の区分」 và 別紙 「住所の推定」, 令和8年4月1日現在 —
   https://www.nta.go.jp/taxes/shiraberu/taxanswer/gensen/2875.htm ; https://www.nta.go.jp/taxes/shiraberu/taxanswer/gensen/2875-1.htm (VERIFIED)
3. 国税庁, 「源泉所得税の改正のあらまし」, 令和8年4月 (theo luật ngày 01/04/2026) —
   https://www.nta.go.jp/publication/pamph/gensen/2026kaisei.pdf (VERIFIED)
4. 国税庁, 「令和８年度税制改正（所得税の基礎控除の引上げ等関係）Ｑ＆Ａ」, 令和8年5月, và trang tổng hợp —
   https://www.nta.go.jp/users/gensen/2026kiso/index.htm (VERIFIED)
5. 国税庁, 「令和８年分 源泉徴収税額表」 (月額表, 使い方, 電算機計算の特例) —
   https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/all.pdf (VERIFIED)
6. 国税庁, 「令和９年分 源泉徴収税額表」, 甲欄 電算機計算の特例 (令和8年4月30日財務省告示第128号) và 乙欄 —
   https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/01.htm ; …/data/denshi_01.pdf ; …/data/denshi_02.pdf (VERIFIED)
7. 国税庁, タックスアンサー No.1410 「給与所得控除」, 令和8年4月1日現在 —
   https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1410.htm (VERIFIED)
8. 国税庁, タックスアンサー No.1800, 令和8年4月1日現在 —
   https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1800.htm (VERIFIED)
9. 国税庁, タックスアンサー No.1175 「勤労学生控除」, 令和8年4月1日現在 —
   https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1175.htm (VERIFIED)
10. 国税庁, タックスアンサー No.2260 「所得税の税率」, 令和8年4月1日現在 —
    https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/2260.htm (VERIFIED)
11. 国税庁, タックスアンサー No.1900 (người có lương phải tự khai thuế) và No.2030 (還付申告), 令和8年4月1日現在 —
    https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/1900.htm ; https://www.nta.go.jp/taxes/shiraberu/taxanswer/shotoku/2030.htm (VERIFIED)
12. 総務省, 「個人住民税」 —
    https://www.soumu.go.jp/main_sosiki/jichi_zeisei/czaisei/czaisei_seido/150790_06.html (VERIFIED)
13. 総務省, 「令和８年度地方税制改正(案)について」, 令和7年12月, và 「地方税法等の一部を改正する法律の概要」 —
    https://www.soumu.go.jp/main_content/001047636.pdf ; https://www.soumu.go.jp/main_content/001066239.pdf (VERIFIED)
14. Trang khấu trừ thuế cư trú của các thành phố: 横浜市 (令和8年度課税以降), 福岡市, 大阪市 —
    https://www.city.yokohama.lg.jp/kurashi/koseki-zei-hoken/zeikin/y-shizei/kojin-shiminzei-kenminzei/kojin-shiminzei-shosai/shotokukoujoR8.html ;
    https://www.city.fukuoka.lg.jp/zaisei/zeisei/life/kojinshiminkenminzei/002.html ; https://www.city.osaka.lg.jp/zaisei/page/0000370588.html (MỘT PHẦN)
15. 東京都主税局, 「個人住民税」 — https://www.tax.metro.tokyo.lg.jp/kazei/kojin_ju.html (VERIFIED)
16. 厚生労働省, 社会保険適用拡大特設サイト Q&A — https://www.mhlw.go.jp/tekiyoukakudai/qa/ (VERIFIED)
17. 厚生労働省, 雇用保険 「被保険者の範囲」 — https://www.mhlw.go.jp/content/11600000/000637955.pdf (MỘT PHẦN: PDF không trích
    được chữ, nội dung đọc qua trích đoạn tìm kiếm)
18. 日本年金機構, 「国民年金保険料の学生納付特例制度」 (更新 05/11/2026) —
    https://www.nenkin.go.jp/service/kokunen/menjo/20150514.html (VERIFIED; mức phí năm 2026 MỘT PHẦN)
19. 自由民主党・日本維新の会, 「令和９年度税制改正大綱」, 18/12/2026 — https://storage2.jimin.jp/pdf/news/policy/214884_1.pdf ;
    trang tin https://www.jimin.jp/news/policy/214884.html ; danh sách của 財務省 https://www.mof.go.jp/tax_policy/tax_reform/outline/index.html
    (VERIFIED: đã đọc toàn văn đề cương; tìm "基礎控除", "給与所得控除", "勤労学生", "個人住民税")

Tài liệu trong repo liên quan: `docs/contribution/so-lam-them-thiet-ke.md` (REG-TAX-01…05, BR-W13, BR-W15),
`docs/contribution/so-lam-them-hop-dong-phase-2-3.md` (§0.8, §6.3, §11, D-26…D-28), migration
`V34__part_time_work_figures.sql` (mốc thu nhập, lương tối thiểu).
