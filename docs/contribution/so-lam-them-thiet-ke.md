# Sổ làm thêm (Arubaito Tracker) — Stage 1: Khảo sát repository và phân tích khoảng trống · Stage 2: Thiết kế nghiệp vụ và kỹ thuật

> **Cập nhật 29/12/2026 (V48, V59, khối K11 của việc rút gọn database):** người dùng đã duyệt D-01…D-30. Bảy bảng của Sổ làm
> thêm được gộp: `work_member_settings`, `work_vacations`, `work_alert_marks` → `work_books`; `work_shift_templates` →
> `work_places.templates`; `work_rule_versions`, `work_min_wages`, `work_income_thresholds` → `work_rules`. API không đổi.
> Chỗ nào tài liệu này nhắc bảng cũ thì đọc theo `docs/database/database-design.md`, mục 15.

Senpai ơi (ASVSJ) · SEP490-G130 · 15/12/2026 · **Trạng thái: Phase 1 đã triển khai theo các khuyến nghị D-01…D-16 (16/12/2026), các quyết định
vẫn chờ duyệt từng mục**. Code: `feature/work`, migration `V32__part_time_work.sql` (chưa chạy trên database
dùng chung); hợp đồng API: `docs/contribution/so-lam-them-hop-dong-trien-khai.md`. Bản khảo sát và thiết kế dưới đây
giữ nguyên như lúc trình duyệt (15/12/2026). Tài liệu đầu vào: [1] `docs/contribution/Danh-gia-quan-ly-viec-lam-them.docx` (đánh giá đề xuất,
15/12/2026); [2] `Bao_cao_danh_gia_So_lam_them.docx` (báo cáo đánh giá ý tưởng, 15/12/2026, nằm ở thư mục Downloads,
chưa có trong repo); [3] yêu cầu kỹ thuật "Arubaito Tracker Module".

Nhãn dùng trong tài liệu:

| Nhãn | Nghĩa |
|---|---|
| VERIFIED | Đã kiểm tra bằng bằng chứng (file:dòng trong repo, hoặc văn bản chính thức đọc được ngày 15/12/2026) |
| PROPOSED | Phương án đề xuất, chưa được BA duyệt |
| UNVERIFIED | Chưa xác minh được từ nguồn chính thức |
| BLOCKED | Không thể tiếp tục khi thiếu điều kiện |
| APPROVED | BA đã duyệt (chưa có mục nào) |

---

## 1. Executive Summary

- **Nên làm Phase 1, với ba điều chỉnh so với tài liệu [1][2][3].** Repo đã có đủ hạ tầng để làm module mới mà không phá kiến
  trúc: phân quyền theo vai trò (`PageAccess`, `SecurityConfig`), khóa dòng `users` để tuần tự hóa ghi (`MemberGuard`),
  mẫu Strategy (`QuestRule`), cấu hình Admin (`SystemSettings`, `AdminConfigService.SETTING_METADATA`), luồng
  "Xóa tài khoản" (`ProfileService.deleteAccount`) và hạ tầng test theo cơ sở dữ liệu riêng. Không có bảng hay API nào về
  việc làm thêm: module là **NEW** hoàn toàn, chỉ sửa 5–6 file dùng chung (mục 14).
- **Quy định (mục 5):** đã đọc được văn bản gốc. VERIFIED: 28 giờ/tuần, 8 giờ/ngày trong kỳ nghỉ dài do học quy của
  trường quy định, danh sách cơ sở bị cấm, giấy phép chỉ áp dụng khi còn đang theo học (施行規則 第19条; trang 入管);
  thông báo 2026 của 入管 buộc trường kiểm tra **3 tháng/lần** "giờ làm từng ngày" và **mọi** nơi làm; Luật Lao động
  32/34/37/38条; hiệp định thuế Nhật–Việt không miễn thuế tiền làm thêm. UNVERIFIED: câu "tính từ ngày nào trong tuần
  cũng ≤ 28 giờ" (không thấy trên trang chính thức nào mở được), cách tính ca qua nửa đêm, cửa sổ lẫn ngày học và ngày
  nghỉ. Thiết kế xử lý ba điểm này bằng **cách tính thận trọng** (không bao giờ báo "chưa vượt" khi một cách đọc hợp lý
  khác báo vượt) và gắn nhãn "chưa có quy định chính thức" trên cảnh báo liên quan.
- **Ba điều chỉnh đề xuất:**
  1. Phase 1 **không thu lương giờ, phụ cấp, tiền tàu** (giảm thiểu dữ liệu: chưa có chức năng dùng tới). Các trường này
     vào Phase 2 cùng bảng lương theo ngày hiệu lực (Option B, mục 9.6). Khác FR-01 của [3].
  2. Phase 1 **không gửi thông báo** (cảnh báo hiện ngay trên trang và trong hộp xác nhận lưu, nơi người dùng đang thao
     tác). Thiết kế chống trùng (BR-W23) sẵn sàng cho Phase 1b nếu BA muốn.
  3. Ngưỡng luật lưu trong một **bảng quy tắc có ngày hiệu lực, nguồn, ngày kiểm tra** (`work_rule_versions`, seed bằng
     migration), không viết cứng trong code; ngưỡng sản phẩm (nhắc vàng 24 giờ) là một dòng `system_settings` Admin sửa
     được.
- **Điểm khác biệt kỹ thuật:** cửa sổ 7 ngày lăn bằng prefix sum O(n); mô phỏng nhận thêm ca không ghi gì vào database;
  "còn nhận thêm được bao nhiêu phút ở ngày d" = giới hạn − cửa sổ nặng nhất trong 7 cửa sổ chứa d; chống trùng ca và đua
  request bằng khóa dòng `users` + khóa ngoại kép `(work_place_id, user_id)`.
- **Công sức Phase 1:** ≈ 15,5 ngày công lập trình + 2,5 ngày tài liệu (≈ 3,5 tuần một người), lớn hơn ước lượng 13,5
  ngày của [1] vì có vòng đời ca, mô phỏng, xem trước khi chép tuần và CSV.
- **Cần BA chốt trước khi code:** 16 quyết định ở mục 18, quan trọng nhất D-01 (cửa sổ lăn), D-02 (cửa sổ lẫn), D-03 (ca
  qua nửa đêm), D-05 (khi nào bắt xác nhận), D-06 (giữ dữ liệu), D-08 (chép tuần), D-09 (lương).

---

## 2. Repository Audit Findings

Trạng thái repo lúc khảo sát (VERIFIED, `git status`): nhánh `ductq`; đang có thay đổi chưa commit của phiên khác
(`CLAUDE.md`, `README.md`, `blog-detail.*`, `post-menu.js`, `comment-order.js`…). Tài liệu này là file mới, không đụng các
thay đổi đó. Migration mới nhất trong repo: `V31__post_and_comment_ratings.sql`; cơ sở dữ liệu dùng chung đang ở V31
(theo ghi chú vận hành), Flyway tắt trên đó và `out-of-order=true` (CLAUDE.md, "Working notes").

| # | Phát hiện | Bằng chứng | Ý nghĩa cho module |
|---|---|---|---|
| A1 | Mỗi chức năng là một gói `feature/<tên>` (Controller, Service, Repository, Dtos); `common/` chỉ cho phần dùng chung | `src/main/java/com/sep490/vsa/feature/*`, `README.md` mục 1 | Tạo `feature/work/` |
| A2 | Định dạng trả về thống nhất `ApiResponse{success, message, data, timestamp}` | `common/dto/ApiResponse.java:5-17` | Mọi API của module dùng lại |
| A3 | Lỗi nghiệp vụ là `ApiException(status, message, fields)`; handler trả `ApiResponse.fail(message, fields)` | `common/exception/ApiException.java:11-58`, `ApiExceptionHandler.java:22-25` | Lỗi từng trường của form ca/nơi làm đi qua `fields` |
| A4 | Thời gian lấy từ bean `Clock` (UTC); "ngày Nhật" tính bằng hằng `ZoneId.of("Asia/Tokyo")` khai báo riêng ở từng service | `common/config/ClockConfig.java:13-15`; `AdminOverviewService.java:40`, `BlogWriteService.java:76`, `AssistantService.java:98`, `ChatKeyService.java:54` | Dùng `Clock` để test được; khai báo `WorkTime.JAPAN` riêng (không có tiện ích chung, không refactor các nơi khác) |
| A5 | DATETIME lưu instant UTC (`Timestamp.from(clock.instant())`), JDBC `forceConnectionTimeZoneToSession=true` | `NotificationService.java:58-61`; CLAUDE.md "Working notes" | Lưu giờ ca là instant UTC; quy đổi ngày Nhật trong Java. Nhật không có giờ mùa hè, nên quy đổi ±9 giờ cố định |
| A6 | Trang và API của Thành viên: `MEMBER_ONLY` (trang), `MEMBER_API` (API, role USER, nhân viên nhận 403 MSG18), `/api/me/**` cần đăng nhập | `common/security/PageAccess.java:52-68`; `SecurityConfig.java:121-122, 134` | Thêm `/work` và `/api/me/work/**` vào hai danh sách |
| A7 | Khách vào trang thành viên → `/login?next=…` (GET) | `SecurityConfig.java:65-70` (`loginThenBack`) | `/work` tự có hành vi này khi vào `MEMBER_ONLY` |
| A8 | Mỗi request đọc lại `users.role`, `users.status`; LOCKED/DELETED mất phiên ngay | `SecurityConfig.java:112` (`SessionUserRefreshFilter`) | Tài khoản bị khóa không gọi được API của module |
| A9 | Địa chỉ sạch đăng ký trong `CleanUrls.PAGES` | `common/web/CleanUrls.java:29-50` | Thêm `PAGES.put("/work", "/pages/work.html")` |
| A10 | `MemberGuard`: kiểm tra role USER + ACTIVE, khóa dòng `users` FOR UPDATE (`lockMember`, transaction MANDATORY) | `feature/quest/MemberGuard.java:31-45, 55-75` | Dùng lại để tuần tự hóa mọi thao tác ghi sổ của một người (chống trùng ca khi gửi đồng thời) |
| A11 | Mẫu Strategy: `interface QuestRule`, các lớp lồng trong `QuestRules`, tra theo `byCode` | `feature/quest/QuestRule.java:23`; `QuestRules.java:38, 54` | Cùng kiểu cho `WorkRule` |
| A12 | Cấu hình hệ thống: `SystemSettings.getInt(key, fallback)` đọc mỗi lần; Admin chỉ sửa được khóa có trong `SETTING_METADATA` (nhãn, nhóm, khoảng) | `common/settings/SystemSettings.java:57-70`; `feature/admin/AdminConfigService.java:57-122` | Ngưỡng sản phẩm `work_warn_minutes` thêm một dòng metadata |
| A13 | Bảng `system_settings(setting_key, setting_value VARCHAR(255))`: không có ngày hiệu lực, nguồn | `V1__init_schema.sql:728-734` | Không đủ cho quy tắc luật (cần nguồn, ngày kiểm tra, ngày hiệu lực) → bảng riêng |
| A14 | Thông báo: `NotificationService.send(userId, type, content, refType, refId)` chỉ INSERT, **không chống trùng**; bảng `notifications` không có khóa duy nhất | `NotificationService.java:57-63`; `V1__init_schema.sql:714-725` | Nếu gửi cảnh báo, module phải tự chống trùng (BR-W23) |
| A15 | Đường dẫn của thông báo tính trong SQL theo `ref_type` | `NotificationRepository.java:21-36` | Thông báo của module cần thêm nhánh `WORK → /work` (chỉ khi làm Phase 1b) |
| A16 | "Xóa tài khoản": một transaction READ COMMITTED, khóa dòng users rồi xóa dữ liệu của từng tính năng; dòng users không bao giờ bị xóa nên `ON DELETE CASCADE` không chạy | `feature/user/ProfileService.java:183-239` (các câu `DELETE` ở 196-229) | Thêm 3 câu DELETE cho dữ liệu sổ làm thêm |
| A17 | Live events: `LiveEvents.publish(userId, type, data)` sau commit, chỉ mang id/kind | `common/live/LiveEvents.java:86-91` | Tùy chọn: báo các tab khác của chính người dùng vẽ lại |
| A18 | Nhật ký hoạt động `ActivityLogService.recordLog(...)` dùng cho thao tác của nhân viên | `feature/admin/ActivityLogService.java:80` | **Không** ghi thao tác sổ làm thêm vào nhật ký (dữ liệu nhạy cảm) |
| A19 | `prefectures(code CHAR(2) PK, name_ja, name_kana, name_en, lat, lng)`, 47 tỉnh | `V10__…sql:16-23` | FK tỉnh của nơi làm (Phase 2 dùng cho lương tối thiểu) |
| A20 | `users` có `is_adult_confirmed`, `stage` (PRE/ARR/LEAVE/HOME), `role`, `status` CHECK | `V1__init_schema.sql:18-47` | Không cần thêm cột vào `users` |
| A21 | Thanh điều hướng: mảng `TABS` (khóa, nhãn, icon, href, trên tab điện thoại?, độ ưu tiên desktop) | `static/assets/js/components/site-header.js:14-22` (7 dòng, độ ưu tiên 1–9) | Thêm một dòng ưu tiên thấp (vào "Thêm") |
| A22 | Tiện ích giao diện: `esc`, `ic`, `showPressed`, `loginUrl`; mọi API gọi qua `apiClient` (CSRF) | `assets/js/lib/ui.js:6, 9, 17, 49`; `assets/js/api/client.js:79` | Dùng lại; không thêm thư viện |
| A23 | Biểu đồ của trang Admin là **cột CSS**, không phải SVG | `assets/js/pages/adminOverview.js:187-193` (`admin-chart-bars`) | Sửa nhận định của [1] mục 4.6/8.4; thống kê Phase 1 dùng cột CSS cùng kiểu |
| A24 | Chưa có chức năng xuất CSV nào | `grep text/csv` không có kết quả trong `src/main` | CSV là NEW, phải tự chống CSV injection |
| A25 | Test: flow test MockMvc trên database riêng mỗi nhóm (`asvsj_quest_test`, `asvsj_rating_test_20261209`…), `src/test/resources/config/application-local.properties` bật Flyway cho DB test, tắt mọi dịch vụ ngoài; `PageAccessFlowTest` kiểm tra mọi vai trò × mọi trang; Node test `src/test/js/*.test.mjs` | `src/test/java/.../feature/auth/PageAccessFlowTest.java`, `QuestTestSupport.java`, `usecase/UseCaseTestBase.java` | Database test mới `asvsj_work_test_<ngày>`; thêm `/work` vào `PageAccessFlowTest` |
| A26 | Nội dung liên quan đã có: Cẩm nang id 39 "Điều kiện làm thêm của du học sinh", 40 "Hiểu thuế và các khoản khấu trừ lương", 47 "Hoàn tất thuế và hồ sơ tiền lương trước khi về nước" | `src/test/resources/assistant/live-kb-snapshot.json` (bản chụp senpaioi.com 07/12/2026) | Trang `/work` dẫn sang Cẩm nang 39; Trợ lý Senpai không đọc dữ liệu sổ |
| A27 | Chính sách quyền riêng tư có phiên bản, người dùng chấp nhận theo phiên bản | `feature/legal/LegalDocument.java:12, 29`, `UserConsent.java` | Thêm loại dữ liệu mới → cần cập nhật chính sách (câu hỏi mở Q-06) |
| A28 | Chưa có bảng, API, trang hay chuỗi nào về việc làm thêm (`work_places`, `/api/me/work`, `/work`) | `grep` trên `src`, `docs` không có kết quả | Module hoàn toàn mới |

---

## 3. AS-IS Architecture

```
Trình duyệt (static HTML/JS, site-header.js, client.js + CSRF)
        │  /work (chưa có)            /api/me/** (JSON, ApiResponse)
        ▼
Spring Security ── SessionUserRefreshFilter (đọc lại role/status) ── PageAccess (MEMBER_ONLY / MEMBER_API)
        ▼
feature/<x>/Controller ─► Service (@Transactional, READ COMMITTED khi khóa) ─► Repository (JdbcTemplate SQL / JPA)
        │                      │ MemberGuard.lockMember (users FOR UPDATE)            │
        │                      │ SystemSettings, NotificationService, LiveEvents      ▼
        │                      ▼                                                  MySQL 8 (Flyway V1…V31)
        └──────────────► ApiExceptionHandler → ApiResponse.fail(message, fields)
```

Phân loại thành phần:

| Loại | Thành phần |
|---|---|
| REUSE | `ApiResponse`, `ApiException`, `ApiExceptionHandler`, `Clock`, `MemberGuard`, `SystemSettings`, `PageAccess`/`SecurityConfig` (cơ chế), `LiveEvents` (tùy chọn), `prefectures`, `client.js`, `ui.js`, `site-header.js` (khung trang), `<dialog>`/`.seg`/`showSiteNotice`, cột CSS `admin-chart-bars` (kiểu), hạ tầng test |
| MODIFY | `PageAccess` (2 danh sách), `CleanUrls.PAGES`, `ProfileService.deleteAccount`, `AdminConfigService.SETTING_METADATA`, `site-header.js` `TABS`, `PageAccessFlowTest`; Phase 1b: `NotificationRepository` (link `WORK`) |
| NEW | `feature/work/**`, migration `V<n>__part_time_work.sql`, `pages/work.html`, `assets/js/pages/work.js`, `assets/js/lib/work-view.js`, `assets/css/work.css`, test Java + Node |
| RISK | Thay đổi `deleteAccount` (thứ tự khóa), `TABS` (bố cục header 861–1320 px), chính sách quyền riêng tư có phiên bản, migration trên database dùng chung |

---

## 4. Requirement Gap Analysis

### 4.1 Đối chiếu ba tài liệu với nhau và với code

| # | Chỗ chưa khớp | [1] | [2] | [3] | Đề xuất |
|---|---|---|---|---|---|
| G1 | Ca đã qua chưa xác nhận | Coi như đã làm (BR-W09) | Không tự coi là đã làm | PENDING_CONFIRMATION, không vào giờ thực tế | Theo [3]: trạng thái **suy ra** (PLANNED + đã hết giờ), tính vào dự báo, không vào thực tế; không cần job (D-04) |
| G2 | Dữ liệu ca | `work_date, start_time, end_time, status PLANNED/DONE` | Snapshot lương | Giờ dự kiến + thực tế riêng | Thiết kế mục 9: giờ dự kiến và thực tế riêng, cột "giờ đang tính" sinh tự động |
| G3 | Lương giờ ở Phase 1 | F1 có lương | Snapshot | FR-01 có lương, phụ cấp, tiền tàu | **Không thu ở Phase 1** (chưa dùng → không thu; mục 4.2-a) |
| G4 | Ngưỡng luật | 3 dòng `system_settings` | Ngày hiệu lực | Mỗi quy tắc có nguồn, ngày hiệu lực, ngày kiểm tra, trạng thái | Bảng `work_rule_versions` (A13 cho thấy `system_settings` không chứa được nguồn và ngày) |
| G5 | Biểu đồ | "SVG như trang Admin" | — | — | Trang Admin dùng cột CSS (A23); dùng cùng kiểu, không thêm thư viện |
| G6 | CSV | Phase 2 | Phase 1 | Phase 1 | Phase 1: thông báo 2026 của 入管 buộc trường hỏi giờ làm từng ngày 3 tháng/lần (mục 5) |
| G7 | Thông báo | "thông báo trong ứng dụng" | Chống trùng | Có, chống trùng | Phase 1 không gửi; thiết kế sẵn cho Phase 1b (mục 4.2-b) |
| G8 | Ca mẫu định kỳ | Phase 2 | Phase 2 | Phase 2 | Giữ Phase 2; "Chép tuần trước" ở Phase 1 |
| G9 | Ngày làm việc của ca qua nửa đêm | Ngày bắt đầu (cần chốt) | Chưa xác minh | Theo quy định đã xác minh | Không có quy định của 入管; tính cả hai cách, cảnh báo theo cách nặng hơn (D-03) |
| G10 | "40 giờ/tuần trong kỳ nghỉ" (đề xuất gốc) | Sai, là giờ chuẩn của Luật Lao động | — | — | Đồng ý [1]: kỳ nghỉ dài chỉ có 8 giờ/ngày của 入管 (VERIFIED); 40 giờ chỉ là lời nhắc Luật Lao động (Phase 2) |
| G11 | Số liệu "còn lại" | "còn được làm X giờ đến ngày …" | "Còn lại trong cửa sổ" | Không hiện số chung chung | Luôn gắn với một khoảng ngày cụ thể; theo ngày: "còn nhận thêm được tối đa X ở ngày d" |
| G12 | Mã thông báo lỗi | — | — | Không trùng catalog | Không đặt mã MSGxx mới; đề xuất tiền tố `WMSG-xx` cho BA đưa vào catalog (mục 10.4) |
| G13 | Chỗ đặt tài liệu [2] | — | Ở Downloads | — | Chép vào `docs/contribution/` nếu nhóm muốn giữ (chưa làm) |

### 4.2 Phản biện và phương án thay thế

**(a) Thu lương ở Phase 1.**
Vấn đề: FR-01 yêu cầu lương giờ, % phụ cấp đêm, tiền tàu ngay Phase 1, nhưng Phase 1 không có màn hình nào dùng chúng.
Thu dữ liệu nhạy cảm (thu nhập) khi chưa dùng trái nguyên tắc tối thiểu hóa dữ liệu của chính yêu cầu (mục 12) và làm form
nơi làm dài hơn. Phương án thay thế: Phase 1 chỉ thu tên, tỉnh, loại hình, màu, ngày bắt đầu/kết thúc; Phase 2 thêm bảng
`work_place_wages` có ngày hiệu lực. Ưu: form ngắn, ít dữ liệu nhạy cảm, không phải di chuyển dữ liệu lương sang bảng
lịch sử sau này. Nhược: người dùng nhập lương muộn hơn. Kỹ thuật: bớt 3 cột; Phase 2 thêm 1 bảng. Nghiệp vụ: Phase 1 tập
trung vào giờ. Công sức: giảm ~0,5 ngày ở Phase 1. **Khuyến nghị: áp dụng (D-09).**

**(b) Thông báo trong Phase 1.**
Vấn đề: cảnh báo vượt giờ sinh ra từ chính thao tác của người dùng trên trang `/work`, nơi đã có hộp xác nhận. Gửi thêm
vào chuông là trùng lặp; còn nhắc "có ca chờ xác nhận" cần một job hằng ngày. Phương án: Phase 1 không gửi; Phase 1b (nếu
BA cần) một job 09:00 giờ Nhật gửi tối đa 1 thông báo/ngày/người khi có ca chờ xác nhận hoặc khi mức cảnh báo của các
cửa sổ sắp tới **tăng** so với lần đã báo (bảng `work_alert_marks`, khóa duy nhất). Ưu: không làm phiền, ít code. Nhược:
người không mở trang sẽ không được nhắc. Công sức Phase 1b: ~1,5 ngày. **Khuyến nghị: không gửi ở Phase 1 (D-11).**

**(c) Ca qua nửa đêm.**
Vấn đề: 入管 không nói giờ của ca 22:00–06:00 thuộc ngày nào; Luật Lao động coi cả ca thuộc ngày bắt đầu (thông tư 昭和63年
基発1号, UNVERIFIED hôm nay). Chọn một cách có thể bỏ sót. Phương án: tính hai cách — chia theo giờ đồng hồ tại 00:00
(SPLIT) và cả ca vào ngày bắt đầu (START_DAY) — rồi lấy mức cảnh báo nặng hơn; nếu hai cách cho mức khác nhau, cảnh báo ghi
"kết quả phụ thuộc cách tính ca qua nửa đêm". Ưu: không báo thiếu. Nhược: thêm một lượt tính (rẻ: mảng theo ngày). Công sức:
+0,5 ngày. **Khuyến nghị: áp dụng (D-03).**

**(d) Lưu giờ "đang tính" của ca.**
Vấn đề: overlap, tổng giờ và chỉ mục đều cần "giờ thực tế nếu đã xác nhận, không thì giờ dự kiến". Lưu trùng hai bộ cột
dễ lệch. Phương án: hai cột sinh tự động `start_at`, `end_at` (STORED generated column của MySQL 8) từ `status` và các cột
gốc; có chỉ mục. Ưu: database bảo đảm nhất quán. Nhược: không ghi trực tiếp được hai cột đó (code dùng JdbcTemplate nên
không vướng Hibernate). **Khuyến nghị: áp dụng.**

---

## 5. Regulatory Verification Status

Kiểm tra ngày 15/12/2026. Trang của 入管 chặn công cụ tải trang (HTTP 403) nhưng mở được bằng trình duyệt; văn bản dưới đây
đọc từ bản tiếng Nhật gốc của trang (không qua bản dịch máy). Luật đọc qua API của e-Gov. Trích dẫn chỉ là cụm ngắn.

| Mã | Quy tắc | Nguồn chính thức | Hiệu lực | Kiểm tra | Trạng thái | Điều kiện áp dụng / ghi chú |
|---|---|---|---|---|---|---|
| REG-IMM-01 | Kỳ học: tối đa 28 giờ trong "1 tuần" (「一週について二十八時間以内」) | 施行規則 第19条第5項第1号 (e-Gov API, bản sửa 2026-11-16, cập nhật 2026-12-02); trang 入管 [S1] | Đang hiệu lực ở ngày kiểm tra; ngày ban hành chưa xác minh | 15/12/2026 | VERIFIED | Tư cách "留学", có 資格外活動許可 (包括許可) |
| REG-IMM-02 | "1 tuần" tính từ **bất kỳ ngày nào** (cửa sổ 7 ngày lăn) | Không thấy trên [S1], [S2], [S3], 施行規則. Chỉ thấy ở nguồn không chính thức (sổ tay du học sinh ĐH Shinshu theo [1]) | — | 15/12/2026 | **UNVERIFIED** | Xem lập luận "thận trọng" dưới bảng |
| REG-IMM-03 | Kỳ nghỉ dài: tối đa 8 giờ/ngày (「一日について八時間以内」) trong 「学則で定める長期休業期間」 | 施行規則 第19条第5項第1号; [S1] | Như trên | 15/12/2026 | VERIFIED | Kỳ nghỉ do học quy (学則) của trường quy định; người dùng tự khai |
| REG-IMM-04 | Kỳ nghỉ dài **không** có trần tuần của 入管 (40 giờ không có trong văn bản) | 施行規則 第19条; [S1] | — | 15/12/2026 | VERIFIED (văn bản không có) | "40 giờ/tuần" chỉ là giờ chuẩn Luật Lao động (REG-LAB-01) |
| REG-IMM-05 | Cửa sổ 7 ngày lẫn ngày học và ngày nghỉ dài | Không có quy định | — | 15/12/2026 | **UNVERIFIED** | D-02 |
| REG-IMM-06 | Ca qua nửa đêm thuộc ngày nào (với giới hạn của 入管) | Không có quy định | — | 15/12/2026 | **UNVERIFIED** | D-03 |
| REG-IMM-07 | Giờ ở nhiều nơi được cộng lại | Giới hạn gắn với hoạt động của **người** (施行規則 第19条); thông báo 2026 [S3] yêu cầu trường hỏi **mọi** nơi làm (「資格外活動先が複数の場合はその全て」) và **giờ từng ngày** (「毎日の資格外活動時間」) | — | 15/12/2026 | VERIFIED (diễn giải văn bản; không có chữ "cộng dồn") | Cộng mọi nơi làm của một người dùng |
| REG-IMM-08 | Cấm làm ở cơ sở 風俗営業, 店舗型性風俗特殊営業, 特定遊興飲食店営業 và các loại hình 無店舗型… | [S2] (要件 (4)イ); 施行規則 第19条第5項; 風営法 第2条 (e-Gov): khoản 1 số 1–5 gồm quán có tiếp viên (接待), quán tối ≤ 10 lux, ghế ngăn ≤ 5 m², まあじやん屋, ぱちんこ屋, **cơ sở máy trò chơi/slot** (số 5), khoản 11 (nightclub bán rượu sau 0 giờ) | — | 15/12/2026 | VERIFIED | Cấm cả việc phụ như rửa bát, dọn dẹp **tại cơ sở đó** (diễn giải "営業所において行う活動") |
| REG-IMM-09 | Cần 資格外活動許可; 包括許可 cho ≤ 28 giờ/tuần; ghi trên thẻ cư trú / dấu trên hộ chiếu; chỉ khi **đang theo học** (「教育機関に在籍している間に行うものに限る」) | 施行規則 第19条第4項, 第5項; [S1], [S2] | — | 15/12/2026 | VERIFIED | Sau tốt nghiệp/thôi học: giấy phép theo tư cách 留学 không còn áp dụng |
| REG-IMM-10 | Từ 2026: trường kiểm tra 3 tháng/lần, cách nào cũng được (「任意の方法」), có hay không giấy phép, tên mọi nơi làm, nội dung việc, giờ từng ngày; lưu hồ sơ; báo 入管 khi bị ép quá 28 giờ | [S3] (căn cứ quyết định 令和8年1月23日); Q&A PDF "令和８年５月１９日現在" (chưa đọc) | Thông báo 2026 | 15/12/2026 | VERIFIED (trang HTML) | Lý do đưa CSV lên Phase 1 |
| REG-LAB-01 | Giờ chuẩn 8 giờ/ngày, 40 giờ/tuần (không tính giờ nghỉ) | 労働基準法 第32条 (e-Gov) | — | 15/12/2026 | VERIFIED | Ràng buộc chủ; vượt = làm ngoài giờ |
| REG-LAB-02 | Giờ ở nhiều chủ được cộng cho giờ chuẩn (第38条第1項); **giờ nghỉ, ngày nghỉ, phép năm không cộng** | 第38条 (e-Gov); MHLW 副業・兼業ガイドライン (sửa 令和4年7月) tr. 9–10 | — | 15/12/2026 | VERIFIED | Quy tắc nghỉ (34条) xét theo từng nơi làm |
| REG-LAB-03 | Nghỉ ≥ 45 phút khi giờ làm > 6 giờ; ≥ 60 phút khi > 8 giờ | 第34条 (e-Gov) | — | 15/12/2026 | VERIFIED | "giờ làm" ở đây không gồm giờ nghỉ |
| REG-LAB-04 | Làm ngoài giờ +25% trở lên (vượt 60 giờ/tháng: 50%); làm đêm 22:00–5:00 +25% trở lên | 第37条第1項, 第4項 (e-Gov) | — | 15/12/2026 | VERIFIED | Phase 2. Mức "ngoài giờ + đêm = 50%" là cộng hai khoản, chưa đối chiếu 労基則 第20条 → UNVERIFIED |
| REG-LAB-05 | Ca liên tục qua 0 giờ là **một** ca thuộc ngày bắt đầu | Thông tư 昭和63年1月1日 基発第1号 | — | 15/12/2026 | **UNVERIFIED** (không tìm thấy trên trang chính thức) | Dùng làm cách tính START_DAY trong D-03 |
| REG-LAB-06 | Ngày bắt đầu tuần của Luật Lao động do từng nơi làm quy định | Guideline tr. 11 (c) | — | 15/12/2026 | VERIFIED | Lời nhắc 40 giờ (Phase 2) không thể tính chính xác cho mọi chủ |
| REG-LAB-07 | Hướng dẫn khuyến khích người lao động tự ghi giờ bắt đầu, kết thúc, giờ nghỉ bằng công cụ | Guideline tr. 18 mục 4(3) | — | 15/12/2026 | VERIFIED | Căn cứ giá trị sản phẩm |
| REG-MW-01 | Lương tối thiểu theo tỉnh 令和8年度 | MHLW trang 地域別最低賃金; bảng ở PDF `001753404.pdf` | 令和8年度 | 15/12/2026 | UNVERIFIED (chưa đọc số liệu) | Phase 2; Admin nhập từ PDF |
| REG-TAX-01 | Năm 2025: khấu trừ cơ bản 95万 (tổng thu nhập ≤ 132万), khấu trừ lương tối thiểu 65万 | NTA `users/gensen/2025kiso` | 令和7年分 | 15/12/2026 | VERIFIED thành phần (160万 là phép cộng) | Phase 3 |
| REG-TAX-02 | Năm 2026: "課税最低限" 178万 | MOF 令和8年度税制改正大綱 概要 (閣議決定 令和7年12月26日); luật thông qua 令和8年3月31日 (danh sách dự luật MOF) | 令和8年分 | 15/12/2026 | Một phần (chưa đọc văn bản luật) | Phase 3 |
| REG-TAX-03 | Hiệp định Nhật–Việt điều 20: tiền làm thêm trả ở Nhật **không** được miễn thuế | NTA 質疑応答 `law/shitsugi/gensen/06/62.htm` ("令和8年8月1日現在") | — | 15/12/2026 | VERIFIED | Không bao giờ ghi "miễn thuế" |
| REG-TAX-04 | Tiền tàu không chịu thuế tới 15万円/tháng | NTA タックスアンサー No.2582 ("令和8年4月1日現在") | — | 15/12/2026 | VERIFIED | Phase 2/3 |
| REG-TAX-05 | Mốc thuế cư trú | Theo từng địa phương | — | — | UNVERIFIED | Ngoài phạm vi |

**Vì sao vẫn dùng cửa sổ lăn dù REG-IMM-02 chưa xác minh:** nếu mọi cửa sổ 7 ngày liên tiếp ≤ 28 giờ thì mọi "tuần" cố
định (bắt đầu từ bất kỳ thứ nào) cũng ≤ 28 giờ. Cửa sổ lăn là cách đọc **chặt nhất**: nó không bao giờ nói "chưa vượt"
khi một cách đọc theo tuần cố định nói "vượt". Cái giá là có thể cảnh báo ở chỗ một cách đọc lỏng hơn không cảnh báo. Với
một công cụ tự theo dõi, báo thừa an toàn hơn báo thiếu. Vì vậy cảnh báo 28 giờ mang `verification: VERIFIED` cho con số
28 giờ và `basis: ROLLING_7_DAYS` với ghi chú "cách tính thận trọng", và câu chữ không bao giờ khẳng định tuân thủ.

**BLOCKED:** không. Các điểm UNVERIFIED không chặn thiết kế vì đã có cách tính thận trọng; chúng chặn việc **khẳng định**
với người dùng. Đề nghị một thành viên hỏi phòng du học sinh của trường hoặc 外国人在留総合インフォメーションセンター
(0570-013904) về REG-IMM-02/05/06 và ghi lại câu trả lời.

Nguồn: [S1] moj.go.jp/isa/applications/procedures/nyuukokukanri07_00003.html · [S2] …/procedures/16-8.html và
…/procedures/nyuukokukanri07_00045.html · [S3] moj.go.jp/isa/10_00258.html · e-Gov API `356M50000010054` (施行規則),
`322AC0000000049` (労基法), `323AC0000000122` (風営法) · MHLW `content/11200000/000962665.pdf` (guideline) · NTA, MOF
như trong bảng.

---

## 6. Proposed TO-BE Architecture (PROPOSED)

### 6.1 Gói `feature/work`

```
feature/work/
├── WorkController            /api/me/work/**: nhận request, lấy người dùng từ @AuthenticationPrincipal, trả ApiResponse
├── WorkPlaceService          FR-01: nơi làm (tạo, sửa, lưu trữ, xóa)
├── WorkShiftService          FR-02/03/09/10: ghi, sửa, xác nhận, hủy, xóa, chép tuần; xác nhận cảnh báo khi lưu
├── WorkVacationService       FR-08: kỳ nghỉ dài
├── WorkInsightService        FR-04/05/06/07/11: tổng quan, mô phỏng (read-only), thống kê
├── WorkExportService         FR-12: CSV (WorkCsv bên trong)
├── WorkRepository            SQL bằng JdbcTemplate (như feature/quest, feature/home); mọi câu có "AND user_id = ?"
├── WorkDtos                  record request/response
├── WorkTime                  JAPAN = Asia/Tokyo; quy đổi instant ↔ ngày Nhật
├── calc/                     thuần Java, không Spring
│   ├── ShiftMinutes          phút làm của một ca; chia theo ngày (SPLIT, START_DAY)
│   ├── DayTotals             mảng phút theo ngày (thực tế / dự báo; ngày học / ngày nghỉ)
│   └── RollingWindows        prefix sum, tổng cửa sổ, cửa sổ nặng nhất, sức chứa theo ngày
└── rules/                    thuần Java, Strategy như QuestRule
    ├── WorkRule              interface: code(), evaluate(WorkContext) → List<WorkWarning>
    ├── WorkContext           ngày, tổng theo ngày, kỳ nghỉ, phiên bản quy tắc, ngưỡng sản phẩm
    ├── WorkWarning           record cảnh báo (mục 10.3)
    ├── WorkRuleEngine        chạy mọi WorkRule, gom cửa sổ liền nhau, lấy mức nặng hơn giữa SPLIT và START_DAY
    ├── TermWeekLimitRule     REG-IMM-01/02
    ├── VacationDayLimitRule  REG-IMM-03
    ├── MixedWindowRule       REG-IMM-05 (chỉ thông tin, UNVERIFIED)
    ├── LaborDayHoursRule     REG-LAB-01/02 (thông tin)
    ├── BreakRule             REG-LAB-03 (thông tin, từng ca)
    └── ProhibitedWorkplaceRule REG-IMM-08 (khi tạo/sửa nơi làm)
```

Không làm "rule engine" tổng quát: mỗi quy tắc là một lớp nhỏ, thêm quy tắc = thêm một lớp (Phase 2: `MinimumWageRule`,
`IncomeThresholdRule`). Validator chặn (overlap, chuyển trạng thái sai, giờ sai) là các phương thức của service, không tách
thành bean riêng: đủ đơn giản, tránh over-engineering mà [3] cũng cảnh báo.

### 6.2 Luồng lưu một ca (sequence, PROPOSED)

```mermaid
sequenceDiagram
    participant UI as work.js
    participant C as WorkController
    participant S as WorkShiftService
    participant G as MemberGuard
    participant R as WorkRepository
    participant E as WorkRuleEngine
    UI->>C: POST /api/me/work/shifts {placeId,start,end,break,confirm}
    C->>S: create(me, request)
    S->>S: kiểm tra trường (BR-W02, BR-W03, BR-W18)
    S->>G: lockMember(me)  [users FOR UPDATE, READ COMMITTED]
    S->>R: findPlace(placeId, userId) → 404 nếu không phải của mình/đã lưu trữ
    S->>R: overlapping(userId, start, end, excludeId) → 409 WMSG-04
    S->>R: shifts + vacations quanh các ngày bị ảnh hưởng
    S->>E: evaluate(trước, sau)
    alt có LIMIT_EXCEEDED mới và confirm < mức đó
        S-->>C: 409 WMSG-05 {warnings}  (không ghi gì)
    else
        S->>R: insert shift
        S-->>C: 201 {shift, warnings}
    end
    C-->>UI: ApiResponse
```

### 6.3 Chuyển trạng thái của ca

```mermaid
stateDiagram-v2
    [*] --> PLANNED : tạo ca tương lai
    [*] --> COMPLETED : ghi ca đã làm (giờ đã qua)
    PLANNED --> PENDING_CONFIRMATION : hết giờ kết thúc (suy ra, không ghi DB)
    PLANNED --> COMPLETED : xác nhận (giờ ra thực tế ≤ bây giờ)
    PLANNED --> CANCELLED : hủy
    PENDING_CONFIRMATION --> COMPLETED : xác nhận
    PENDING_CONFIRMATION --> CANCELLED : hủy ("không đi làm")
    COMPLETED --> COMPLETED : sửa giờ thực tế
    PLANNED --> [*] : xóa
    COMPLETED --> [*] : xóa
    CANCELLED --> [*] : xóa
```

Trong database chỉ có `PLANNED`, `COMPLETED`, `CANCELLED`. `PENDING_CONFIRMATION` = `status = 'PLANNED' AND planned_end_at
≤ now` (tính khi đọc, theo `Clock`). Không cần scheduled job (đúng ý [3]), không có dòng nào phải cập nhật theo giờ, và
test chỉ cần chỉnh `Clock`. COMPLETED → CANCELLED không cho (ghi sai thì xóa); CANCELLED không khôi phục (tạo ca mới).

---

## 7. Functional Scope

### 7.1 Phase 1 (PROPOSED, chờ duyệt)

| Mã | Chức năng | Ghi chú thay đổi so với [3] |
|---|---|---|
| FR-01 | Nơi làm: tên, tỉnh, loại hình, màu (bảng màu cố định 8 màu), ngày bắt đầu/kết thúc; lưu trữ; xóa | Bỏ lương, phụ cấp, tiền tàu (sang Phase 2, D-09) |
| FR-02 | Ca: nơi làm, giờ bắt đầu/kết thúc dự kiến, phút nghỉ dự kiến, ghi chú; giờ thực tế khi xác nhận; ca qua nửa đêm | Ghi thẳng ca đã làm (COMPLETED) cho ngày đã qua |
| FR-03 | Vòng đời PLANNED / PENDING_CONFIRMATION (suy ra) / COMPLETED / CANCELLED | Không có job |
| FR-04 | Tổng giờ theo ngày, tuần lịch (T2–CN, chỉ để xem), 7 ngày lăn, tháng, theo nơi làm; thực tế / dự kiến / dự báo | Phút nguyên |
| FR-05 | Cửa sổ 7 ngày lăn, kiểm tra mọi cửa sổ bị ảnh hưởng | Hai cách tính ca qua nửa đêm (D-03) |
| FR-06 | Cảnh báo: NORMAL, WARNING, LIMIT_REACHED, LIMIT_EXCEEDED; thông tin UNVERIFIED; lời nhắc Luật Lao động (8 giờ/ngày cộng mọi nơi, giờ nghỉ) | |
| FR-07 | Mô phỏng nhận thêm ca (không ghi gì) + sức chứa theo ngày | |
| FR-08 | Kỳ nghỉ dài | Không cho hai kỳ trùng nhau |
| FR-09 | Chống trùng ca (khoảng nửa mở) + chống đua request | |
| FR-10 | Chép lịch tuần trước: xem trước → chọn → áp dụng | Áp dụng nguyên khối các ca đã chọn (D-08) |
| FR-11 | Bảng giờ (dashboard) | |
| FR-12 | Xuất CSV | |
| FR-13 | Quyền riêng tư: chỉ chủ tài khoản; xóa cùng "Xóa tài khoản" | |
| FR-14 | Cảnh báo loại hình bị cấm khi thêm nơi làm (BR-W14) | [3] để BR-W14 không gắn phase; đưa vào Phase 1 vì rẻ và quan trọng |

### 7.2 Phase 2, Phase 3, ngoài phạm vi

Giữ như [3]. Phase 2 thêm: `work_place_wages` (lương theo ngày hiệu lực), `night_break_minutes`, ước tính thu nhập, lương
tối thiểu (bảng `min_wages`), ca mẫu định kỳ, lời nhắc 40 giờ/tuần, thẻ "Giờ làm tuần này" trên Trang chủ thành viên, nút
"Theo dõi giờ làm" trong Cẩm nang 39. Phase 3: mốc thuế (`income_thresholds`), thu nhập thực nhận, lịch cá nhân, Admin sửa
quy tắc có ngày hiệu lực. Ngoài phạm vi: tuyển dụng, tài khoản/đánh giá nhà tuyển dụng, tính thuế, nối bảng lương, gửi dữ
liệu cho trường hay 入管, điểm/xu/huy hiệu cho việc ghi ca.

### 7.3 Use case (đặt mã đề xuất theo cách đánh số 1.x của nhóm)

| Mã | Tên | Tác nhân |
|---|---|---|
| UC-W01 (1.25) | Quản lý nơi làm thêm | Thành viên |
| UC-W02 (1.26) | Ghi ca làm | Thành viên |
| UC-W03 (1.27) | Xác nhận hoặc hủy ca | Thành viên |
| UC-W04 (1.28) | Kiểm tra khả năng nhận thêm ca | Thành viên |
| UC-W05 (1.29) | Chép lịch tuần trước | Thành viên |
| UC-W06 (1.30) | Khai kỳ nghỉ dài | Thành viên |
| UC-W07 (1.31) | Xem bảng giờ, cảnh báo và thống kê | Thành viên |
| UC-W08 (1.32) | Xuất bảng giờ làm | Thành viên |

Đặc tả rút gọn của ba use case chính (bản đầy đủ viết vào SRS ở Stage 6):

**UC-W02 Ghi ca làm.** Tiền điều kiện: Thành viên ACTIVE, có ≥ 1 nơi làm chưa lưu trữ. Luồng chính: (1) bấm "Thêm ca";
(2) chọn nơi làm (mặc định nơi dùng gần nhất), ngày, giờ vào, giờ ra, phút nghỉ, ghi chú; (3) hệ thống gọi kiểm tra sau
400 ms mỗi lần đổi giờ và hiện "Ca này 7 giờ 15 phút · 7 ngày 15–21/12 sẽ là 26 giờ"; (4) bấm "Lưu"; (5) hệ thống kiểm tra
lại trên server, lưu, vẽ lại lịch và cảnh báo. Luồng thay thế: A1 giờ ra ≤ giờ vào → hiểu là qua nửa đêm, form ghi "+1
ngày"; A2 ngày đã qua → hỏi "Ca này đã làm xong?" → lưu COMPLETED với giờ thực tế = giờ nhập; A3 có cửa sổ vượt giới hạn →
hộp xác nhận nêu khoảng ngày và số giờ → "Vẫn lưu" (gửi lại với `confirmWarnings`) hoặc "Sửa lại". Ngoại lệ: E1 trùng giờ
với ca khác → không lưu, nêu ca bị trùng; E2 giờ không hợp lệ (bằng nhau, > 24 giờ, nghỉ ≥ thời lượng) → lỗi dưới trường;
E3 nơi làm đã lưu trữ hoặc không phải của mình → 404; E4 quá giới hạn nhập (BR-W18) → 400; E5 dữ liệu đổi giữa lúc kiểm
tra và lúc lưu → server trả cảnh báo mới, hỏi xác nhận lại. Hậu điều kiện: ca có trạng thái PLANNED hoặc COMPLETED; không
có thông báo, nhật ký hay điểm nào được tạo.

**UC-W04 Kiểm tra khả năng nhận thêm ca.** Luồng chính: (1) bấm "Kiểm tra nhận thêm ca"; (2) nhập nơi làm, giờ, nghỉ;
(3) hệ thống trả: phút của ca, cửa sổ nặng nhất trước/sau, còn lại hoặc vượt, danh sách cảnh báo, "tối đa có thể nhận thêm ở
ngày này"; (4) tùy chọn "Lưu thành ca" chuyển sang UC-W02 với dữ liệu đã nhập. Thay thế: A1 kiểm tra việc sửa một ca có sẵn
(`shiftId`) → tính như đã bỏ ca cũ. Ngoại lệ: E1 trùng ca → kết quả có mục chặn `OVERLAP` (không phải lỗi 4xx, để giao diện
hiển thị). Hậu điều kiện: database không đổi.

**UC-W05 Chép lịch tuần trước.** Luồng chính: (1) đang xem tuần T, bấm "Chép tuần trước"; (2) hệ thống liệt kê các ca
không hủy của tuần T−1, mỗi ca dời +7 ngày, kèm trạng thái OK / TRÙNG / NƠI LÀM NGỪNG / ĐÃ CÓ và cảnh báo của tuần T sau khi
chép; (3) người dùng bỏ chọn ca không muốn; (4) "Chép N ca" → hệ thống kiểm tra lại toàn bộ dưới khóa và tạo tất cả hoặc
không tạo ca nào. Thay thế: A1 tuần trước trống → thông báo, không có nút chép. Ngoại lệ: E1 lịch đổi từ lúc xem trước →
409, mở lại bản xem trước; E2 có vượt giới hạn → hỏi xác nhận như UC-W02.

---

## 8. Business Rule Specification (PROPOSED)

Mỗi quy tắc: mô tả · tiền điều kiện · đầu vào · xử lý · kết quả · ngoại lệ · UC · API · test. Quy tắc liên quan pháp luật có
trạng thái xác minh (mục 5). "Thành viên" = role USER, status ACTIVE.

**BR-W01 Quyền truy cập.** Chỉ Thành viên dùng module; khách nhận 401 (API) hoặc được đưa tới `/login?next=/work` (trang);
nhân viên (Admin, Moderator, Biên tập viên) nhận 403 MSG18 và không có API nào đọc được sổ của người khác. Người dùng lấy
từ `@AuthenticationPrincipal`, không bao giờ từ body. Mọi truy vấn có `user_id = :me`; id của người khác trả 404 như id
không tồn tại. UC: tất cả. API: `/api/me/work/**`. Test: TC-W-SEC-01…08.

**BR-W02 Thời lượng ca.** Đầu vào: `start`, `end` (ngày giờ Nhật, không múi giờ, phút tròn), `breakMinutes`. Xử lý: phút làm
= (end − start) − break. Điều kiện: end > start; end − start ≤ 1.440 phút; 0 ≤ break < end − start; giây bị cắt (chỉ nhận
`HH:mm`). Ngoại lệ: vi phạm → 400 với `fields`. Đơn vị tính toán: số nguyên phút, không dùng số thực giờ. UC-W02/03/04.
Test: TC-W-CALC-01…06.

**BR-W03 Múi giờ và ca qua nửa đêm.** Mọi ngày làm việc tính theo Asia/Tokyo, không theo múi giờ của server. Database lưu
instant UTC. Mỗi ca có hai cách chia theo ngày: SPLIT (cắt tại 00:00, phút nghỉ chia theo tỷ lệ thời gian, phần dư làm
tròn theo phần dư lớn nhất để tổng đúng) và START_DAY (toàn bộ vào ngày bắt đầu). Cảnh báo lấy mức nặng hơn. Trạng thái:
REG-IMM-06, REG-LAB-05 UNVERIFIED. Test: TC-W-CALC-07…12.

**BR-W04 Giới hạn kỳ học.** Với mỗi ngày d, cửa sổ W(d) = d−6…d. Phút kỳ học của W(d) = tổng phút (mọi nơi làm) của các ngày
trong W(d) không thuộc kỳ nghỉ dài. Giới hạn = `TERM_WEEK.limit_minutes` hiệu lực tại d (1.680). Áp dụng cho mọi cửa sổ, kể
cả cửa sổ vắt qua hai tuần lịch, hai tháng, hai năm. Trạng thái: 28 giờ VERIFIED, cửa sổ lăn UNVERIFIED (cách tính thận
trọng). Test: TC-W-RULE-01…08 (gồm ví dụ 40 giờ của [2]).

**BR-W05 Giới hạn kỳ nghỉ dài.** Mỗi ngày thuộc kỳ nghỉ dài: phút của ngày ≤ `VACATION_DAY.limit_minutes` (480), cộng mọi
nơi làm. Cửa sổ lẫn ngày học và ngày nghỉ: áp BR-W04 cho phần ngày học, BR-W05 cho từng ngày nghỉ (D-02, phương án A); nếu
tổng cả cửa sổ > 1.680 mà phần ngày học không vượt, thêm cảnh báo thông tin `MIXED_WINDOW` (UNVERIFIED) "Quy định không nói
rõ cách tính khoảng 7 ngày có cả ngày học và ngày nghỉ dài; hãy hỏi trường". Test: TC-W-RULE-09…14.

**BR-W06 Mức cảnh báo.** Với tổng dự báo m của một cửa sổ kỳ học: m < `work_warn_minutes` (mặc định 1.440, sản phẩm) →
NORMAL; 1.440 ≤ m < giới hạn → WARNING; m = giới hạn → LIMIT_REACHED; m > giới hạn → LIMIT_EXCEEDED. Ngày nghỉ dài: m = 480 →
LIMIT_REACHED, m > 480 → LIMIT_EXCEEDED (không có mức WARNING riêng, D-12). Mỗi cảnh báo mang cả mức theo giờ thực tế và
theo dự báo. Lời nhắc Luật Lao động và `MIXED_WINDOW` là INFO, không tính vào mức. Cửa sổ có ca chờ xác nhận: cờ
`includesUnconfirmed`. Test: TC-W-RULE-15…20 (1.439/1.440/1.679/1.680/1.681).

**BR-W07 Xác nhận trước khi lưu.** Khi một thao tác ghi (tạo, sửa, xác nhận ca, chép tuần, sửa/xóa kỳ nghỉ) làm xuất hiện
hoặc nặng thêm một cảnh báo LIMIT_EXCEEDED so với trước thao tác, server chỉ ghi khi request có `confirmWarnings` ≥ mức
cao nhất hiện tại; nếu không, trả 409 `WMSG-05` kèm danh sách cảnh báo và không ghi gì. Vẫn cho lưu sau khi xác nhận (sổ phải
đúng thực tế). Thao tác làm giảm giờ (hủy, xóa, rút ngắn) không bao giờ phải xác nhận. Test: TC-W-FLOW-10…13.

**BR-W08 Không trùng ca.** Hai ca không hủy của cùng người không được giao nhau: `existing.start_at < new.end AND
existing.end_at > new.start` (khoảng nửa mở [start, end), nên 08:00–12:00 và 12:00–16:00 không trùng). Khi sửa, bỏ qua chính
ca đó. So trên giờ "đang tính" (thực tế nếu COMPLETED, dự kiến nếu không). Chặn cứng (409 `WMSG-04`), khác cảnh báo. Đua
request: kiểm tra và ghi chạy sau `MemberGuard.lockMember` (users FOR UPDATE) nên hai request của một người chạy lần lượt.
Test: TC-W-OVL-01…06, TC-W-CONC-01/02.

**BR-W09 Vòng đời ca.** Như mục 6.3. Xác nhận: giờ thực tế qua BR-W02, `actualEnd ≤ now + 5 phút` (sai lệch đồng hồ),
không trùng ca khác. PLANNED tương lai không thể xác nhận. Hủy: PLANNED (kể cả đang chờ xác nhận). Sửa COMPLETED: chỉ giờ
thực tế, nghỉ, ghi chú. Chuyển sai → 409 `WMSG-06`. Test: TC-W-STATE-01…09.

**BR-W10 Phút làm đêm (Phase 2).** Phút trong 22:00–5:00 giờ Nhật trừ `night_break_minutes` (người dùng khai khi ca chạm
khung đêm; không khai → coi nghỉ ngoài khung đêm và ghi "ước tính"). REG-LAB-04 VERIFIED.

**BR-W11 Làm ngoài giờ ước tính (Phase 2).** Phút vượt 8 giờ/ngày (cộng mọi nơi, ngày theo START_DAY) **hoặc** vượt 40
giờ/tuần T2–CN, mỗi phút chỉ tính một lần (lấy hợp, không cộng hai lần); ghi "tùy hợp đồng và nơi trả".

**BR-W12 Lương tối thiểu (Phase 2).** Lương giờ hiệu lực ở ngày làm < lương tối thiểu của tỉnh nơi làm hiệu lực ở ngày đó →
WARNING. Bảng `min_wages(prefecture_code, effective_from, hourly_yen, source_url, verified_on)`.

**BR-W13 Mốc thu nhập năm (Phase 3).** Chỉ so tổng ước tính với mốc tham khảo theo năm, có nguồn; không nói số thuế phải
nộp; không bao giờ ghi "miễn thuế" (REG-TAX-03).

**BR-W14 Loại hình bị cấm.** Danh mục loại hình có nhóm "Có thể là cơ sở bị cấm" (quán có tiếp viên, bar/karaoke có tiếp
khách, pachinko, mạt chược, trung tâm máy trò chơi/slot, nightclub mở sau 0 giờ, dịch vụ tình dục). Chọn nhóm này → cảnh báo
LIMIT_EXCEEDED-tương đương (`PROHIBITED_WORKPLACE`, DANGER) với nguồn [S2]; vẫn lưu được (sổ đúng thực tế) sau xác nhận.
Mọi ca ở nơi đó mang cờ đỏ. VERIFIED (REG-IMM-08). Test: TC-W-RULE-21.

**BR-W15 Lời miễn trừ.** Mọi màn hình có số liệu và file CSV có dòng: "Số liệu do bạn tự nhập, để bạn tự theo dõi; không
phải xác nhận của 出入国在留管理庁, nhà trường hay cơ quan thuế." Cấm các câu "hợp pháp", "an toàn", "chắc chắn không vi
phạm", "bạn được phép làm X giờ". Câu được dùng: "Tổng giờ đã ghi nhận chưa vượt ngưỡng", "Tổng giờ dự kiến sắp đạt giới
hạn", "Tổng giờ dự kiến vượt giới hạn", "Hãy kiểm tra thêm với nhà trường". Test: Node `work-view.test.mjs` quét chuỗi cấm.

**BR-W16 Xóa tài khoản.** `ProfileService.deleteAccount` xóa `work_shifts`, `work_vacations`, `work_places` của người dùng
trong cùng transaction, sau khi dòng users bị khóa (cùng thứ tự khóa với mọi thao tác ghi của module: users → bảng work).
Không ghi nhật ký hoạt động chứa giờ làm. Test: TC-W-FLOW-20.

**BR-W17 Không thưởng.** Ghi ca không cộng điểm, xu, nhiệm vụ, huy hiệu; không có bảng xếp hạng. Test: kiểm tra
`point_transactions`, `coin_transactions` không đổi (TC-W-FLOW-21).

**BR-W18 Giới hạn nhập và giữ dữ liệu.** Đề xuất (cần chốt, D-06, D-15): ≤ 10 nơi làm chưa lưu trữ, ≤ 30 nơi tổng; ≤ 6 ca
bắt đầu trong một ngày; ngày ca trong [hôm nay − 3 năm, hôm nay + 1 năm]; tên nơi làm ≤ 100 ký tự, ghi chú ≤ 200, tên kỳ nghỉ
≤ 60; kỳ nghỉ ≤ 120 ngày; truy vấn ≤ 93 ngày (lịch), ≤ 400 ngày (thống kê, CSV). Giữ dữ liệu đến khi người dùng xóa (không
tự xóa), D-06.

**BR-W19 Giữ nguyên thu nhập quá khứ (Phase 2).** Thu nhập của ca dùng mức lương hiệu lực tại ngày ca (`work_place_wages`),
không dùng mức hiện tại. Đổi lương từ tháng 11 = thêm dòng hiệu lực 01/11; tháng 10 không đổi. Sửa một dòng (gõ nhầm) thì
mọi ca trong hiệu lực của dòng đó tính lại (đúng ý muốn).

**BR-W20 Tách thực tế và dự báo.** Thực tế = ca COMPLETED (giờ thực tế). Dự kiến = ca PLANNED (gồm chờ xác nhận). Dự báo =
thực tế + dự kiến. CANCELLED không vào đâu. Giao diện luôn ghi rõ loại số.

**BR-W21 Mô phỏng không có tác dụng phụ.** `POST /shifts/check` chạy trong transaction read-only, không khóa, không ghi bảng
nào (kể cả nhật ký, thông báo, live event, bộ đếm). Kết quả không thay việc kiểm tra lúc lưu. Test: TC-W-FLOW-05 (đếm dòng
mọi bảng liên quan trước/sau).

**BR-W22 Nhất quán khi đồng thời.** Mọi thao tác ghi: transaction READ COMMITTED, `MemberGuard.lockMember` trước khi đọc dữ
liệu dùng để kiểm tra; khóa ngoại kép `(work_place_id, user_id)`; xóa nơi làm khi có ca đang được thêm: ca chờ khóa rồi thấy
nơi làm không còn (404). Test: TC-W-CONC-01…04.

**BR-W23 Chống trùng thông báo (Phase 1b, nếu duyệt).** Một job 09:00 giờ Nhật; khóa duy nhất `(user_id, kind, period_start,
severity)` trong `work_alert_marks`; chỉ gửi khi mức tăng so với dấu đã có; tối đa 1 thông báo/người/ngày; nội dung không có
số giờ ("Sổ làm thêm có cảnh báo mới cho tuần 15–21/12"); không gửi từ mô phỏng.

**BR-W24 Quy tắc có ngày hiệu lực.** Mỗi quy tắc luật là một dòng `work_rule_versions(rule_code, effective_from,
effective_to, limit_minutes, source_url, verified_on, verification)`. Cửa sổ kết thúc ở ngày d dùng phiên bản hiệu lực ở d.
Phase 1 chỉ đọc (sửa bằng migration mới); Phase 3 có trang Admin.

**BR-W25 Tính lại sau thay đổi.** Không lưu tổng hay cảnh báo nào: mọi con số tính lại từ ca và kỳ nghỉ mỗi lần đọc, nên tạo,
sửa (cả ngày cũ và ngày mới), hủy, xóa ca, sửa kỳ nghỉ đều tự phản ánh. Khi ghi, phạm vi kiểm tra = các cửa sổ kết thúc trong
[ngày nhỏ nhất bị ảnh hưởng, ngày lớn nhất + 6] theo cả hai cách chia (BR-W03).

---

## 9. Proposed Database Design (PROPOSED)

### 9.1 ERD

```mermaid
erDiagram
    users ||--o{ work_places : "sở hữu"
    users ||--o{ work_shifts : "sở hữu"
    users ||--o{ work_vacations : "khai"
    prefectures ||--o{ work_places : "tỉnh"
    work_places ||--o{ work_shifts : "(id, user_id)"
    work_rule_versions }o--|| work_rule_versions : "rule_code + effective_from"
```

`work_rule_versions` không có khóa ngoại tới người dùng (dữ liệu chung, chỉ đọc). Phase 2 thêm `work_place_wages`
(FK `(work_place_id, user_id)`) và `min_wages` (FK `prefecture_code`); Phase 1b `work_alert_marks`.

### 9.2 Định nghĩa bảng (bản nháp DDL, chưa phải file migration)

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
  INDEX idx_wp_user (user_id, archived_at),
  CONSTRAINT ck_wp_dates    CHECK (ended_on IS NULL OR started_on IS NULL OR ended_on >= started_on),
  CONSTRAINT ck_wp_color    CHECK (color_index BETWEEN 0 AND 7),
  CONSTRAINT ck_wp_category CHECK (category IN ('KONBINI','RESTAURANT','RETAIL','FACTORY','WAREHOUSE','HOTEL',
                                               'CLEANING','DELIVERY','OFFICE','TEACHING','INTERPRETING','OTHER',
                                               'HOST_BAR','PACHINKO_MAHJONG','GAME_ARCADE','NIGHTCLUB','ADULT')),
  CONSTRAINT fk_wp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_wp_pref FOREIGN KEY (prefecture_code) REFERENCES prefectures(code)
) ENGINE=InnoDB;

CREATE TABLE work_shifts (
  id                     BIGINT      AUTO_INCREMENT PRIMARY KEY,
  user_id                BIGINT      NOT NULL,
  work_place_id          BIGINT      NOT NULL,
  status                 VARCHAR(12) NOT NULL DEFAULT 'PLANNED',
  planned_start_at       DATETIME    NOT NULL,
  planned_end_at         DATETIME    NOT NULL,
  planned_break_minutes  SMALLINT    NOT NULL DEFAULT 0,
  actual_start_at        DATETIME    NULL,
  actual_end_at          DATETIME    NULL,
  actual_break_minutes   SMALLINT    NULL,
  -- giờ "đang tính": thực tế khi COMPLETED, dự kiến khi không (BR-W08, BR-W20)
  start_at  DATETIME AS (IF(status = 'COMPLETED', actual_start_at, planned_start_at)) STORED,
  end_at    DATETIME AS (IF(status = 'COMPLETED', actual_end_at,   planned_end_at))   STORED,
  note                   VARCHAR(200) NULL,
  copied_from_id         BIGINT      NULL,
  confirmed_at           DATETIME    NULL,
  cancelled_at           DATETIME    NULL,
  created_at             DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at             DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_ws_user_start (user_id, start_at),
  INDEX idx_ws_place (work_place_id, user_id),
  CONSTRAINT ck_ws_status  CHECK (status IN ('PLANNED','COMPLETED','CANCELLED')),
  CONSTRAINT ck_ws_planned CHECK (planned_end_at > planned_start_at AND planned_break_minutes >= 0
                                  AND TIMESTAMPDIFF(MINUTE, planned_start_at, planned_end_at) <= 1440),
  CONSTRAINT ck_ws_actual  CHECK ((actual_start_at IS NULL AND actual_end_at IS NULL AND actual_break_minutes IS NULL)
                               OR (actual_start_at IS NOT NULL AND actual_end_at IS NOT NULL
                                   AND actual_break_minutes IS NOT NULL AND actual_end_at > actual_start_at
                                   AND actual_break_minutes >= 0
                                   AND TIMESTAMPDIFF(MINUTE, actual_start_at, actual_end_at) <= 1440)),
  CONSTRAINT ck_ws_done    CHECK (status <> 'COMPLETED' OR actual_start_at IS NOT NULL),
  -- chủ của ca = chủ của nơi làm: database không cho ca của A trỏ tới nơi làm của B
  CONSTRAINT fk_ws_place FOREIGN KEY (work_place_id, user_id) REFERENCES work_places(id, user_id) ON DELETE CASCADE,
  CONSTRAINT fk_ws_user  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE work_vacations (
  id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT       NOT NULL,
  name        VARCHAR(60)  NOT NULL,
  start_date  DATE         NOT NULL,   -- ngày Nhật, tính cả hai đầu
  end_date    DATE         NOT NULL,
  note        VARCHAR(200) NULL,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_wv_user (user_id, start_date),
  CONSTRAINT ck_wv_dates CHECK (end_date >= start_date AND DATEDIFF(end_date, start_date) < 120),
  CONSTRAINT fk_wv_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE work_rule_versions (
  id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
  rule_code       VARCHAR(40)  NOT NULL,
  effective_from  DATE         NOT NULL,
  effective_to    DATE         NULL,
  limit_minutes   INT          NULL,
  source_url      VARCHAR(500) NOT NULL,
  verified_on     DATE         NULL,
  verification    VARCHAR(12)  NOT NULL,
  note            VARCHAR(500) NULL,
  UNIQUE KEY uq_wrv (rule_code, effective_from),
  CONSTRAINT ck_wrv_status CHECK (verification IN ('VERIFIED','UNVERIFIED')),
  CONSTRAINT ck_wrv_range  CHECK (effective_to IS NULL OR effective_to > effective_from)
) ENGINE=InnoDB;
-- Seed: TERM_WEEK 1680, VACATION_DAY 480, LABOR_DAY 480, LABOR_BREAK (NULL), MIXED_WINDOW (NULL, UNVERIFIED),
-- PROHIBITED_WORKPLACE (NULL); effective_from = ngày sớm nhất ứng dụng nhận ca (đề xuất 2023-01-01), note ghi
-- "đang hiệu lực ở ngày kiểm tra 2026-12-15; ngày ban hành chưa xác minh".
-- system_settings: ('work_warn_minutes', '1440') + dòng trong AdminConfigService.SETTING_METADATA, nhóm "Sổ làm thêm".
```

Ghi chú kỹ thuật (cần chạy thử trên MySQL 8.0.16+ trước khi chốt, ví dụ mysqld riêng trong scratchpad): CHECK dùng
`TIMESTAMPDIFF`/`DATEDIFF` (hàm xác định, được phép); cột sinh STORED tham chiếu `status` và cột giờ, không tham chiếu cột
khóa ngoại nên khóa ngoại `ON DELETE CASCADE` hợp lệ; khóa ngoại kép cần chỉ mục `uq_wp_owner (id, user_id)` ở bảng cha.

### 9.3 Data Dictionary (rút gọn)

| Bảng.cột | Kiểu | Null | Ý nghĩa / ràng buộc |
|---|---|---|---|
| work_places.category | VARCHAR(30) | không | Mã loại hình; 5 mã cuối = nhóm "có thể bị cấm" (BR-W14) |
| work_places.color_index | TINYINT | không | 0–7, bảng màu cố định đủ tương phản (không để người dùng chọn mã màu tự do) |
| work_places.archived_at | DATETIME | có | Ngừng làm: ẩn khỏi form ca mới, ca cũ giữ nguyên |
| work_shifts.planned_* | DATETIME/SMALLINT | không | Lịch dự kiến, instant UTC |
| work_shifts.actual_* | DATETIME/SMALLINT | có | Có khi COMPLETED (cả ba cùng có hoặc cùng không) |
| work_shifts.start_at/end_at | DATETIME sinh | — | Giờ đang tính, có chỉ mục; chỉ đọc |
| work_shifts.copied_from_id | BIGINT | có | Ca gốc khi chép tuần (không FK, để xóa ca gốc không ảnh hưởng) |
| work_vacations.start_date/end_date | DATE | không | Ngày Nhật, tính cả hai đầu; không trùng kỳ khác của cùng người (kiểm ở service, dưới khóa) |
| work_rule_versions.* | — | — | Quy tắc luật, nguồn, ngày hiệu lực, ngày kiểm tra, trạng thái |

### 9.4 Chỉ mục

`idx_ws_user_start (user_id, start_at)` phục vụ cả truy vấn theo khoảng ngày và kiểm tra trùng (`start_at < :end AND end_at
> :start` với `start_at ≥ :start − 24h`, vì ca ≤ 24 giờ, nên quét theo chỉ mục một đoạn ngắn). `idx_wp_user`,
`idx_wv_user` cho danh sách. Quy mô 100–200 người, mỗi người vài trăm ca/năm: không cần phân vùng hay bảng tổng hợp.

### 9.5 Ràng buộc và sở hữu

Sở hữu bảo đảm ở ba lớp: (1) service luôn lọc `user_id = :me`; (2) khóa ngoại kép `(work_place_id, user_id)` làm database
từ chối ca của A trỏ tới nơi làm của B, kể cả khi service có lỗi; (3) API trả 404 cho id của người khác. Không dùng
trigger.

### 9.6 Lịch sử lương (Phase 2, D-09)

| | Option A: snapshot trong từng ca | Option B: `work_place_wages` theo ngày hiệu lực |
|---|---|---|
| Độ phức tạp DB | 3 cột/ca | 1 bảng nhỏ |
| Nhất quán | Ca lên lịch trước rồi lương đổi: snapshot cũ sai; sửa lương gõ nhầm phải cập nhật hàng loạt ca | Thu nhập của ca = lương hiệu lực ở ngày ca; sửa một dòng là đủ |
| Chép tuần | Phải chép cả snapshot (sai nếu lương vừa đổi) | Không cần |
| Bảo trì | Hai nguồn sự thật | Một nguồn |
| **Khuyến nghị** | | **B** |

### 9.7 Migration và phục hồi

1. Một file `V<n>__part_time_work.sql`, n = số kế tiếp **tại lúc gộp** (hôm nay là 32; phải xem lại thư mục migration và
   `flyway_schema_history` của database dùng chung vì nhiều nhánh cùng viết migration). Không sửa migration đã đẩy.
2. Chỉ `CREATE TABLE` + `INSERT` seed vào bảng mới + một dòng `system_settings`: không thay đổi bảng có sẵn, không phá dữ
   liệu.
3. Chạy trên database test riêng trước (Flyway trong test); database dùng chung chỉ chạy bằng Flyway sau khi nhóm đồng ý
   (không chạy SQL tay; không chạy trên production trong phạm vi việc này).
4. Phục hồi: Flyway bản cộng đồng không có undo. Tắt module bằng cờ `app.work.enabled=false` (ẩn trang và API, không đụng
   dữ liệu). Nếu bỏ hẳn tính năng: migration mới `DROP TABLE` (phá dữ liệu → cần duyệt riêng).

---

## 10. Proposed API Design (PROPOSED)

### 10.1 Danh sách

Tất cả dưới `/api/me/work`, cần đăng nhập, role USER (MEMBER_API) và ACTIVE (`MemberGuard`); nhân viên 403 MSG18; khách
401; CSRF qua `client.js`. Trả `ApiResponse`.

| Method | Endpoint | Mục đích | Trạng thái HTTP chính |
|---|---|---|---|
| GET | `/places?archived=false` | Danh sách nơi làm + số ca | 200 |
| POST | `/places` | Tạo nơi làm | 201, 400, 409 (giới hạn số nơi) |
| PUT | `/places/{id}` | Sửa (answer `changed`) | 200, 400, 404 |
| PUT | `/places/{id}/archived` `{archived}` | Lưu trữ / bỏ lưu trữ | 200, 404 |
| DELETE | `/places/{id}?confirm=true` | Xóa cùng mọi ca của nơi đó | 200; 409 kèm `shiftCount` khi thiếu `confirm` và có ca |
| GET | `/shifts?from=&to=` | Ca trong khoảng (≤ 93 ngày), có `state` suy ra | 200, 400 |
| POST | `/shifts` | Tạo ca (PLANNED, hoặc COMPLETED nếu `completed:true` và giờ đã qua) | 201, 400, 404, 409 |
| PUT | `/shifts/{id}` | Sửa ca | 200, 400, 404, 409 |
| POST | `/shifts/{id}/confirm` | Xác nhận với giờ thực tế | 200, 400, 404, 409 |
| POST | `/shifts/{id}/cancel` | Hủy | 200, 404, 409 |
| DELETE | `/shifts/{id}` | Xóa | 200, 404 |
| POST | `/shifts/check` | Mô phỏng, không ghi | 200, 400, 404 |
| POST | `/shifts/copy-week` | `mode: PREVIEW` hoặc `APPLY` | 200, 400, 409 |
| GET/POST/PUT/DELETE | `/vacations[/{id}]` | Kỳ nghỉ dài | 200/201, 400, 404, 409 |
| GET | `/overview?date=` | Bảng giờ | 200 |
| GET | `/statistics?from=&to=&by=WEEK\|MONTH` | Thống kê (≤ 400 ngày) | 200, 400 |
| GET | `/export?from=&to=&include=COMPLETED\|ALL&note=false` | CSV | 200 (text/csv), 400 |
| GET | `/rules` | Quy tắc đang áp dụng, nguồn, trạng thái xác minh | 200 |

Phase 2: `GET /income?year=`; Admin `/api/admin/work/min-wages` (Phase 2), `/api/admin/work/rules` (Phase 3).

### 10.2 Ví dụ

`POST /api/me/work/shifts/check`

```json
{ "workPlaceId": 12, "start": "2026-12-20T17:00", "end": "2026-12-20T22:00", "breakMinutes": 0, "shiftId": null }
```

```json
{
  "success": true, "message": "OK",
  "data": {
    "proposedMinutes": 300,
    "blocking": [],
    "worstWindow": {
      "from": "2026-12-15", "to": "2026-12-21", "rule": "TERM_WEEK", "limitMinutes": 1680,
      "actualMinutesBefore": 1080, "forecastMinutesBefore": 1440, "forecastMinutesAfter": 1740,
      "remainingMinutes": 0, "exceededMinutes": 60, "severity": "LIMIT_EXCEEDED",
      "includesUnconfirmed": false, "allocationSensitive": false
    },
    "warnings": [ { "code": "TERM_WEEK_EXCEEDED", "severity": "LIMIT_EXCEEDED", "...": "xem 10.3" } ],
    "maxAdditionalMinutes": 240,
    "maxAdditionalNote": "Tối đa 4 giờ vào ngày 20/12 nếu không đổi lịch khác.",
    "disclaimer": "Số liệu do bạn tự nhập, để bạn tự theo dõi; ..."
  },
  "timestamp": "2026-12-15T13:00:00Z"
}
```

(Đúng ví dụ của [2]: đã làm 18 giờ + đã lên lịch 6 giờ + ca mới 5 giờ = 29 giờ, vượt 1 giờ, tối đa 4 giờ.)

`POST /api/me/work/shifts` không kèm xác nhận khi vượt → `409`:

```json
{ "success": false, "message": "Ca này làm 7 ngày 15–21/12 thành 29 giờ, vượt giới hạn 28 giờ. Bạn vẫn muốn lưu?",
  "data": { "code": "WMSG-05", "requiredConfirmation": "LIMIT_EXCEEDED", "warnings": [ "…" ] } }
```

(Khác `ApiException` hiện tại, vốn chỉ mang `Map<String,String> fields`: lỗi 409 này cần `data` có cấu trúc. Đề xuất một
ngoại lệ riêng của module, ví dụ `WorkConfirmationRequired`, xử lý trong `@ExceptionHandler` của `WorkController`, để không
sửa `ApiExceptionHandler` dùng chung. RISK thấp.)

`POST /api/me/work/shifts/copy-week` `{ "weekStart": "2026-12-21", "mode": "PREVIEW" }` →
`{ "items": [ { "sourceShiftId": 501, "start": "2026-12-21T18:00", "end": "2026-12-21T22:00", "placeName": "Lawson",
"status": "OK" }, { "sourceShiftId": 502, "status": "OVERLAP", "conflictShiftId": 640 },
{ "sourceShiftId": 503, "status": "PLACE_INACTIVE" } ], "warnings": [ … ], "previewToken": "sha256 của trạng thái" }`.
`APPLY` gửi `sourceShiftIds` đã chọn + `previewToken`; token khác trạng thái hiện tại → 409 `WMSG-08` "Lịch vừa thay đổi,
hãy xem lại."

### 10.3 Cấu trúc cảnh báo

```json
{
  "code": "TERM_WEEK_EXCEEDED", "severity": "LIMIT_EXCEEDED", "ruleCode": "TERM_WEEK",
  "message": "Tổng giờ dự kiến của 7 ngày 15–21/12 vượt giới hạn 28 giờ.",
  "from": "2026-12-15", "to": "2026-12-21",
  "actualMinutes": 1080, "forecastMinutes": 1740, "limitMinutes": 1680,
  "remainingMinutes": 0, "exceededMinutes": 60,
  "sourceUrl": "https://www.moj.go.jp/isa/applications/procedures/nyuukokukanri07_00003.html",
  "verification": "VERIFIED", "basis": "ROLLING_7_DAYS", "basisNote": "Cách tính thận trọng: mọi 7 ngày liên tiếp.",
  "includesUnconfirmed": true, "allocationSensitive": false
}
```

Các cửa sổ liền nhau cùng mức gộp thành một cảnh báo (khoảng ngày của cửa sổ nặng nhất, kèm `windowCount`), để một ca nặng
không sinh 7 cảnh báo.

### 10.4 Thông báo lỗi

Không tạo mã MSGxx mới (tránh trùng catalog). Dùng lại MSG18 (không có quyền). Đề xuất tiền tố `WMSG-` cho BA đưa vào
catalog: WMSG-01 "Không tìm thấy nơi làm này." (404) · WMSG-02 "Không tìm thấy ca làm này." (404) · WMSG-03 lỗi trường (400:
"Giờ ra phải sau giờ vào.", "Một ca dài tối đa 24 giờ.", "Thời gian nghỉ phải ngắn hơn ca.") · WMSG-04 "Ca này trùng giờ với
ca ở {nơi} {giờ}." (409) · WMSG-05 cần xác nhận cảnh báo (409) · WMSG-06 "Ca này không thể {thao tác} ở trạng thái hiện tại."
(409) · WMSG-07 giới hạn nhập (400) · WMSG-08 lịch đã đổi so với bản xem trước (409) · WMSG-09 "Kỳ nghỉ này trùng với kỳ
nghỉ {tên}." (409) · WMSG-10 xóa nơi làm còn ca cần `confirm` (409).

---

## 11. UI/UX Proposal (PROPOSED)

- **Trang** `/work` (`pages/work.html`, `assets/js/pages/work.js`, `assets/js/lib/work-view.js` phần thuần để Node test,
  `assets/css/work.css`), tên menu **"Sổ làm thêm"**, icon `schedule`. Dòng `TABS` ưu tiên thấp (vào "Thêm" trên desktop,
  trong sheet "Thêm" trên điện thoại); khách bấm vào → đăng nhập với `next=/work` (D-14).
- **Thứ tự trên trang (điện thoại trước):**
  1. Thẻ trạng thái: "Tuần 14–20/12: **26 / 28 giờ** (dự kiến) · Sắp đạt giới hạn" — biểu tượng + chữ + màu; dòng nhỏ
     "Đã làm 18 giờ · Đã lên lịch 8 giờ · 1 ca chờ xác nhận"; dòng miễn trừ (BR-W15). Thẻ là **tuần lịch T2–CN chứa hôm
     nay**, cùng tuần với "Tuần này" của lịch bên dưới (D-31); khi một cửa sổ 7 ngày vắt qua hai tuần nặng hơn, thẻ ghi
     thêm một dòng "7 ngày 18–24/12 (vắt qua hai tuần): …" với "Xem cảnh báo". Ngày nghỉ dài: "Hôm nay dd/mm" theo ngày.
  2. Nút nhanh: "Thêm ca", "Kiểm tra nhận thêm ca", "Xác nhận ca (n)", "Chép tuần trước", "Xuất bảng giờ"; liên kết "Nơi
     làm", "Kỳ nghỉ dài", "Thống kê".
  3. "Ca chờ xác nhận": mỗi ca một dòng, nút "Đúng như lịch" (một chạm) và "Sửa giờ".
  4. Lịch tuần T2–CN (‹ › đổi tuần): desktop 7 cột, điện thoại danh sách ngày; mỗi ngày: các ca (màu nơi làm + chữ trạng
     thái: "Đã làm", "Đã lên lịch", "Chờ xác nhận", "Đã hủy" gạch ngang), tổng phút, "còn nhận được tối đa X" (sức chứa
     theo ngày); ngày thuộc kỳ nghỉ dài có nhãn "Kỳ nghỉ dài · tối đa 8 giờ".
  5. Cảnh báo: mỗi cảnh báo một thẻ (mức bằng chữ + icon, khoảng ngày, số phút đã làm / dự báo / giới hạn, "Nguồn", nhãn
     "Chưa có quy định chính thức" khi UNVERIFIED).
  6. Theo nơi làm: tổng tuần này từng nơi.
- **Form ca** (`<dialog>`): nơi làm (mặc định nơi dùng gần nhất), ngày, giờ vào, giờ ra ("+1 ngày" khi qua nửa đêm), nghỉ
  (chip 0/15/30/45/60 + ô số), ghi chú gập lại. Xem trước trực tiếp (gọi `/check` sau 400 ms, `aria-live="polite"`). Hộp xác
  nhận khi vượt: nêu khoảng ngày và số giờ, nút "Sửa lại" (mặc định) và "Vẫn lưu".
- **Kiểm tra nhận thêm ca**: cùng form, nút "Kiểm tra", kết quả + "Lưu thành ca".
- **Chép tuần trước**: danh sách xem trước có ô chọn, lý do không chép được, cảnh báo của tuần sau khi chép.
- **Kỳ nghỉ dài**: danh sách + form; chú thích "Chỉ khai kỳ nghỉ dài ghi trong học quy (学則) của trường, như nghỉ hè, nghỉ
  đông, nghỉ xuân. Cuối tuần, ngày lễ, ngày không có lớp không phải kỳ nghỉ dài." (câu thứ hai là diễn giải chữ 「学則で定め
  る」, ghi rõ trên trang là "hãy hỏi trường nếu chưa chắc").
- **Nơi làm**: thẻ, nhóm loại hình "Có thể là cơ sở bị cấm" có cảnh báo đỏ + liên kết Cẩm nang 39.
- **Thống kê**: cột CSS theo tuần (8–12 tuần) như `admin-chart-bars`, đường mốc 28 giờ bằng một vạch; bảng số liệu thay thế
  cho trình đọc màn hình.
- **Xuất**: chọn khoảng ("3 tháng gần nhất" mặc định, khớp chu kỳ trường kiểm tra), "Chỉ ca đã xác nhận" (mặc định bật),
  "Kèm ghi chú" (mặc định tắt).
- **Trạng thái rỗng / tải / lỗi**: chưa có nơi làm → hướng dẫn 3 bước + "Thêm nơi làm đầu tiên"; đang tải → khung xám;
  lỗi → thông báo của server qua `showSiteNotice`.
- **Khả năng tiếp cận**: nhãn cho mọi trường, Tab/Enter/Esc trong dialog, không dùng màu làm dấu hiệu duy nhất; kiểm tra ở
  320, 375, 768, 1024, 1440 px (không cuộn ngang trang).
- Không thêm thư viện; không dữ liệu giả trên giao diện thật.

---

## 12. Security & Privacy Design

| Mối đe dọa | Biện pháp |
|---|---|
| Khách hoặc nhân viên xem sổ | `MEMBER_API` + `MEMBER_ONLY` (A6), `MemberGuard` ACTIVE; không có API nhân viên nào đọc bảng `work_*` |
| IDOR/BOLA (đổi id trong URL) | Mọi SQL có `user_id = :me`; 404 cho id của người khác; khóa ngoại kép chặn ca trỏ sang nơi làm của người khác |
| Tin `user_id` từ client | Không có trường `userId` trong request DTO |
| CSRF | `client.js` gửi `X-XSRF-TOKEN`; CSV là GET chỉ đọc |
| CSV injection | Ô bắt đầu bằng `=`, `+`, `-`, `@`, Tab, CR được thêm `'` phía trước; mọi ô đặt trong dấu `"`, `"` nhân đôi; BOM UTF-8 cho Excel; tên file không chứa tên người |
| Lộ qua log | Không log body request; không `recordLog` cho thao tác sổ; thông báo lỗi không chứa ghi chú |
| Lộ qua cache | API đã `no-store` (cấu hình hiện có); CSV đặt `Cache-Control: no-store, private` |
| Lộ qua tính năng khác | Trợ lý Senpai, tìm kiếm, trang công khai, thống kê Admin không đọc `work_*`; thông báo (nếu có) không chứa số giờ |
| Đua request | Khóa dòng users (BR-W22) |
| Xóa dữ liệu | Xóa từng ca, từng nơi làm (kèm ca), toàn bộ qua "Xóa tài khoản" |
| Quyền ở tầng hạ tầng | Phân quyền ứng dụng **không** ngăn người quản trị database, người có bản sao lưu: ghi rõ trong chính sách quyền riêng tư; giới hạn người có mật khẩu database dùng chung |

---

## 13. Testing Strategy

Database test riêng `asvsj_work_test_20261215` (Flyway tạo), `Clock` cố định/di chuyển được như `QuestTestSupport`. Không
test nào gọi Internet. Chỉ báo PASS khi đã chạy (Stage 3–5), kèm lệnh, mã thoát, số test.

| Nhóm | Lớp test (đề xuất) | Nội dung chính |
|---|---|---|
| Unit tính toán | `ShiftMinutesTest`, `DayTotalsTest`, `RollingWindowsTest` | Thời lượng, nghỉ, qua nửa đêm, chia SPLIT/START_DAY, phần dư, tháng/năm, 29/02/2028, ví dụ 40 giờ, sức chứa |
| Unit quy tắc | `WorkRuleEngineTest` + một test mỗi rule | 1.439/1.440/1.679/1.680/1.681 phút; 479/480/481 trong kỳ nghỉ; cửa sổ lẫn; kỳ nghỉ bắt đầu/kết thúc giữa cửa sổ; nhiều nơi cùng ngày; mức nặng hơn giữa hai cách chia; gộp cửa sổ |
| Unit trạng thái | `ShiftStateTest` | Mọi chuyển hợp lệ/không hợp lệ; PENDING suy ra theo `Clock` |
| Unit CSV | `WorkCsvTest` | `=SUM(…)`, `+`, `-`, `@`, Tab; dấu `"`; BOM; tiếng Việt, tiếng Nhật |
| Flow API | `WorkFlowTest` (MockMvc) | CRUD; trùng ca 409; liền kề OK; hủy không chặn trùng; xác nhận cảnh báo; chép tuần (xem trước, áp dụng, token cũ 409); xuất CSV; mô phỏng không đổi số dòng bảng nào; xóa tài khoản xóa dữ liệu; không điểm/xu |
| Bảo mật | `WorkSecurityFlowTest` | Khách 401; Admin/Moderator/Biên tập viên 403 MSG18; A đọc/sửa/xóa ca, nơi làm của B → 404; A dùng `workPlaceId` của B → 404; INSERT trực tiếp vi phạm khóa ngoại kép bị database từ chối; CSV của người khác không thể lấy |
| Đồng thời | `WorkConcurrencyFlowTest` | 2 luồng tạo hai ca trùng → đúng 1 thành công; sửa và xóa cùng lúc; xóa nơi làm khi đang thêm ca |
| Trang | `PageAccessFlowTest` (thêm `/work`, `/pages/work.html`) | Mọi vai trò × trang |
| Node | `src/test/js/work-view.test.mjs` | Định dạng giờ, nhãn trạng thái, quét chuỗi cấm ("hợp pháp", "an toàn"…) |
| Hồi quy | Profile, Home, Notification, AdminConfig, Auth flow tests | Sau khi sửa file dùng chung |
| Thủ công | Kiểm tra trang ở 5 độ rộng, bàn phím, trình đọc màn hình | Stage 5 |

**Requirement Traceability Matrix**

| Requirement ID | Business Rule | Use Case | API | Component | Test Case |
|---|---|---|---|---|---|
| FR-01 | BR-W01, BR-W14, BR-W18 | UC-W01 | `/places*` | WorkPlaceService | TC-W-FLOW-01, TC-W-RULE-21, TC-W-SEC-03 |
| FR-02 | BR-W02, BR-W03, BR-W08 | UC-W02 | `POST/PUT /shifts` | WorkShiftService, ShiftMinutes | TC-W-CALC-01…12, TC-W-OVL-01…06 |
| FR-03 | BR-W09, BR-W20 | UC-W03 | `/shifts/{id}/confirm`, `/cancel` | WorkShiftService | TC-W-STATE-01…09 |
| FR-04 | BR-W20, BR-W25 | UC-W07 | `/overview`, `/statistics` | DayTotals, WorkInsightService | TC-W-CALC-13…16 |
| FR-05 | BR-W04, BR-W25 | UC-W02, W04 | `/shifts/check`, `/overview` | RollingWindows | TC-W-RULE-01…08 |
| FR-06 | BR-W06, BR-W07, BR-W15 | UC-W02, W07 | `/shifts`, `/overview` | WorkRuleEngine, rules/* | TC-W-RULE-15…20, TC-W-FLOW-10…13 |
| FR-07 | BR-W21 | UC-W04 | `/shifts/check` | WorkInsightService | TC-W-FLOW-05, TC-W-CONC-03 |
| FR-08 | BR-W05 | UC-W06 | `/vacations*` | WorkVacationService, VacationDayLimitRule | TC-W-RULE-09…14 |
| FR-09 | BR-W08, BR-W22 | UC-W02, W05 | `/shifts`, `/copy-week` | WorkShiftService, MemberGuard | TC-W-OVL-*, TC-W-CONC-01/02 |
| FR-10 | BR-W07, BR-W08 | UC-W05 | `/shifts/copy-week` | WorkShiftService | TC-W-FLOW-14…17 |
| FR-11 | BR-W06, BR-W15, BR-W20 | UC-W07 | `/overview` | WorkInsightService, work.js | TC-W-FLOW-06, Node |
| FR-12 | BR-W15, BR-W18 | UC-W08 | `/export` | WorkExportService, WorkCsv | TC-W-CSV-01…06, TC-W-SEC-07 |
| FR-13 | BR-W01, BR-W16, BR-W17 | — | tất cả | PageAccess, ProfileService | TC-W-SEC-*, TC-W-FLOW-20/21 |
| FR-14 | BR-W14 | UC-W01 | `/places` | ProhibitedWorkplaceRule | TC-W-RULE-21 |

---

## 14. Impact Analysis

| File path | Existing responsibility | Proposed change | Reason | Risk | Related tests |
|---|---|---|---|---|---|
| `src/main/java/com/sep490/vsa/common/security/PageAccess.java` | Danh sách trang/API theo vai trò | Thêm `/work`, `/pages/work.html` vào `MEMBER_ONLY`; `/api/me/work/**` vào `MEMBER_API` | BR-W01 | Thấp | `PageAccessFlowTest`, `WorkSecurityFlowTest` |
| `src/main/java/com/sep490/vsa/common/web/CleanUrls.java` | Địa chỉ sạch → file | `PAGES.put("/work", "/pages/work.html")` | Địa chỉ không ".html" | Thấp | `PageAccessFlowTest` |
| `src/main/java/com/sep490/vsa/feature/user/ProfileService.java` | "Xóa tài khoản" | 3 câu DELETE sau khóa users | BR-W16 | Trung bình (thứ tự khóa) | Test xóa tài khoản hiện có + `WorkFlowTest` |
| `src/main/java/com/sep490/vsa/feature/admin/AdminConfigService.java` | Metadata cấu hình | Dòng `work_warn_minutes` (nhóm "Sổ làm thêm", 60–1.680) | BR-W06 | Thấp | Test AdminConfig hiện có |
| `src/main/resources/static/assets/js/components/site-header.js` | Thanh điều hướng | Một dòng `TABS` | Lối vào | Trung bình (bố cục 861–1320 px, `fitNav`) | Kiểm tra trực quan 5 độ rộng |
| `src/test/java/com/sep490/vsa/feature/auth/PageAccessFlowTest.java` | Ma trận vai trò × trang | Thêm `/work` | Phủ test | Thấp | chính nó |
| `src/main/resources/db/migration/V<n>__part_time_work.sql` | — | NEW: 4 bảng + seed + 1 setting | Dữ liệu | Trung bình (đánh số khi nhiều nhánh) | Mọi test của module |
| `src/main/java/com/sep490/vsa/feature/work/**` | — | NEW | Module | Thấp với phần còn lại | Unit + flow |
| `src/main/resources/static/pages/work.html`, `assets/js/pages/work.js`, `assets/js/lib/work-view.js`, `assets/css/work.css` | — | NEW | Giao diện | Thấp | Node + thủ công |
| `feature/notification/NotificationRepository.java` | Link của thông báo | Nhánh `WORK → /work` (chỉ Phase 1b) | BR-W23 | Thấp | `ScanNotificationFlowTest` |
| Chính sách quyền riêng tư (dữ liệu `legal_documents`) | Văn bản có phiên bản | Thêm mục dữ liệu giờ làm | Minh bạch | Trung bình (phiên bản mới, có thể phải chấp nhận lại) | — |
| `CLAUDE.md`, `README.md`, `docs/database/database-design.md` | Tài liệu | Mục mới | Quy ước của dự án | Thấp | — |

---

## 15. Risk Assessment

| Rủi ro | Mức | Giảm thiểu |
|---|---|---|
| Hiểu sai luật, người dùng tin nhầm | Rất cao | Bảng quy tắc có nguồn và ngày kiểm tra; cách tính thận trọng; nhãn UNVERIFIED; BR-W15; hỏi 入管/trường về 3 điểm UNVERIFIED |
| Lộ giờ làm (bằng chứng làm quá giờ) | Rất cao | Mục 12; không log; không API nhân viên; xóa được |
| Trễ tiến độ đồ án (12/2026) | Rất cao | Chỉ Phase 1; cắt FR-10/FR-12 nếu < 3 tuần (mục 16) |
| Đánh số migration trùng nhánh khác | Trung bình | Đặt số khi gộp; out-of-order |
| Người dùng không nhập đều | Cao | Chép tuần, "Đúng như lịch" một chạm, ghi thẳng ca đã làm |
| Thông báo quá nhiều | Trung bình | Không gửi ở Phase 1 |
| Khai kỳ nghỉ dài sai để "được" 8 giờ/ngày | Trung bình | Chú thích 学則; kỳ nghỉ hiện trong CSV |
| Sửa `deleteAccount` gây deadlock | Trung bình | Cùng thứ tự khóa users → work; chạy test xóa tài khoản |
| Header vỡ bố cục khi thêm TABS | Thấp | Ưu tiên thấp → vào "Thêm"; kiểm 5 độ rộng |
| Chính sách quyền riêng tư đổi phiên bản | Trung bình | Q-06 |

---

## 16. Implementation Roadmap

| Bước | Nội dung | Kết thúc khi |
|---|---|---|
| 0 | BA duyệt mục 18; hỏi 入管/trường 3 điểm UNVERIFIED (song song, không chặn) | Có danh sách APPROVED |
| 3a | Migration + `WorkRepository` + `WorkTime` | Flyway tạo bảng trên DB test, CHECK/FK chạy đúng |
| 3b | `calc/*`, `rules/*` + unit test | Mọi ca biên mục 13 PASS |
| 3c | Services, controller, PageAccess, CleanUrls, deleteAccount, setting + flow/bảo mật/đồng thời | Test flow PASS |
| 4 | `/work` + Node test | Trang chạy được trên máy, 5 độ rộng |
| 5 | Kiểm thử tích hợp, hồi quy, sửa lỗi | Báo cáo test có lệnh, mã thoát, số test |
| 6 | SRS (UC-W01…08), SDS (lớp, sequence theo code thật, ERD, trạng thái), test report, RTM | Nộp |

Nếu còn < 3 tuần: giữ FR-01…09, FR-11, FR-13, FR-14; dời FR-10 (chép tuần) và FR-12 (CSV) sang sau, ghi vào "Hướng phát
triển".

---

## 17. Effort Estimation (một lập trình viên quen dự án)

| Việc | Ngày công |
|---|---|
| Migration, repository, `WorkTime` | 1 |
| Tính toán + quy tắc + unit test | 3 |
| Services (nơi làm, ca + vòng đời, kỳ nghỉ, chép tuần, tổng quan, mô phỏng, CSV) | 3,5 |
| Flow, bảo mật, đồng thời | 2 |
| Giao diện `/work` + Node test | 4,5 |
| Tích hợp, kiểm 5 độ rộng, sửa lỗi | 1,5 |
| **Cộng Phase 1 (code)** | **15,5** |
| Tài liệu (SRS, SDS, test report) | 2,5 |
| Phase 1b thông báo (nếu duyệt) | 1,5 |
| Phase 2 (lương theo ngày hiệu lực, phụ cấp đêm, thu nhập, lương tối thiểu 47 tỉnh, ca mẫu, thẻ Trang chủ) | 7–9 |

---

## 18. Decision Log

| Decision ID | Issue | Options | Recommendation | Trade-off | Approval Status |
|---|---|---|---|---|---|
| D-01 | "1 tuần" của 28 giờ | A cửa sổ 7 ngày lăn · B tuần T2–CN · C tuần do người dùng chọn | A | Có thể báo thừa so với B/C, không bao giờ báo thiếu | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-02 | Cửa sổ lẫn ngày học + ngày nghỉ dài | A 28 giờ cho phần ngày học + 8 giờ/ngày nghỉ + INFO UNVERIFIED · B 28 giờ cho cả cửa sổ · C bỏ qua kiểm tra tuần | A | B báo đỏ gần như mọi cửa sổ giáp kỳ nghỉ; C có thể bỏ sót | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-03 | Ca qua nửa đêm | A SPLIT · B START_DAY (Luật Lao động) · C tính cả hai, lấy mức nặng hơn | C | +1 lượt tính; câu chữ thêm ghi chú khi hai cách khác nhau | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-04 | PENDING_CONFIRMATION | A suy ra khi đọc · B cột + job | A | Không job, không dòng phải cập nhật; truy vấn phải nhớ suy ra | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-05 | Khi nào bắt xác nhận trước khi lưu | A chỉ LIMIT_EXCEEDED mới/nặng hơn · B cả LIMIT_REACHED · C mọi cảnh báo | A | Đạt đúng 28 giờ vẫn "以内", không cần chặn | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-06 | Giữ dữ liệu | A tới khi người dùng xóa · B tự xóa sau 3 năm (job) | A (+ nút xóa dữ liệu cũ) | B đỡ dữ liệu tồn, nhưng có thể xóa thứ sinh viên cần khi gia hạn visa | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-07 | Xóa nơi làm | A lưu trữ mặc định, xóa (kèm ca) cần xác nhận · B chỉ lưu trữ · C xóa chặn khi có ca | A | Người dùng làm chủ dữ liệu; hộp xác nhận nêu số ca | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-08 | Chép tuần | A nguyên khối mọi ca · B thành công từng phần · C xem trước, chọn, áp dụng nguyên khối phần đã chọn | C | Thêm bước xem trước; không có kết quả "nửa vời" | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-09 | Lương | A snapshot mỗi ca · B bảng theo ngày hiệu lực; và: thu lương ở Phase 1 hay Phase 2 | B, thu ở Phase 2 | Khác FR-01 của [3] | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-10 | Phút nghỉ trong khung đêm (Phase 2) | A khoảng nghỉ có giờ · B tổng nghỉ + phút nghỉ trong 22–5 | B | Ít trường hơn; vẫn đủ chính xác | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-11 | Thông báo | A không gửi ở Phase 1 · B gửi khi ghi · C job hằng ngày chống trùng (Phase 1b) | A, rồi C nếu cần | Người không mở trang không được nhắc | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-12 | Ngưỡng | 28 giờ, 8 giờ từ bảng quy tắc; vàng 24 giờ (`work_warn_minutes`); không có mức vàng theo ngày | Như bên trái | Ngày nghỉ chỉ có Đạt/Vượt | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-13 | Lời nhắc Luật Lao động ở Phase 1 | A 8 giờ/ngày (cộng mọi nơi) + giờ nghỉ · B thêm 40 giờ/tuần | A; 40 giờ sang Phase 2 | Ngày bắt đầu tuần khác nhau theo nơi làm (REG-LAB-06) | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-14 | Lối vào | A dòng `TABS` ưu tiên thấp · B chỉ trong "Tôi" và Trang chủ | A | Thêm một mục cho khách (dẫn tới đăng nhập) | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-15 | Giới hạn nhập | 10 nơi đang làm, 6 ca/ngày, ±3 năm/+1 năm, kỳ nghỉ < 120 ngày | Như bên trái | Số dự đoán, cần BA | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-16 | Lưu quy tắc luật | A bảng `work_rule_versions` · B hằng số Java · C `system_settings` | A | +1 bảng; đáp ứng nguồn/ngày hiệu lực/trạng thái | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-17 | Ước tính làm thêm giờ | A theo ngày (> 8 giờ) trước, rồi theo tuần T2–CN (> 40 giờ) trên phần còn lại · B chỉ theo tuần · C không tính | A, 25 %, không tính mức 50 % khi quá 60 giờ/tháng | Không bao giờ tính hai lần; ngày bắt đầu tuần thật do nơi làm quy định (REG-LAB-06), nên luôn ghi "ước tính" | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-18 | Ca qua 22:00 chưa khai phút nghỉ trong khung đêm | A coi giờ nghỉ nằm ngoài khung đêm hết mức có thể, đánh dấu "ước tính" · B coi nằm trong khung · C không tính phụ cấp đêm | A | Có thể tính dư phụ cấp đêm một chút; luôn hiện lưu ý NIGHT_ESTIMATED | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-19 | Làm tròn | A cộng tử số chính xác, làm tròn nửa lên một lần mỗi (tháng, nơi làm, khoản) · B làm tròn từng ca | A; tháng = ngày bắt đầu ca | Lệch vài yên so với nơi làm tròn từng ca | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-20 | Tiền đi lại | A một lần mỗi ngày đi làm mỗi nơi · B mỗi ca | A | Hai ca một ngày ở một nơi chỉ tính một lần | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-21 | Đêm + làm thêm giờ | A cộng hai khoản (25 % + 25 %) · B lấy khoản lớn | A | Đúng 施行規則 第20条 (≥ 50 %) | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-22 | Lương tối thiểu | A theo tỉnh của nơi làm, chỉ dòng VERIFIED, không chặn lưu · B chặn lưu | A | Nơi làm chưa có tỉnh thì chỉ nhắc chọn tỉnh | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-23 | Ca mẫu | A tạo ca PLANNED thường, có xem trước và xác nhận · B ca lặp ảo không lưu | A | Ca tạo ra sửa/xóa như mọi ca; dùng chung kiểm tra với "Chép tuần trước" | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-24 | Lời nhắc | A chuông thông báo 9:00 giờ Nhật, bật sẵn, không ghi giờ hay tiền, tối đa 1 lần/ngày · B e-mail · C không nhắc | A | Người tắt chuông thì không được nhắc | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-25 | Lịch | A tải `.ics` và liên kết riêng thu hồi được (chỉ lưu mã băm, không ghi chú hay tiền) · B đồng bộ Google Calendar | A | Ai có liên kết thì xem được giờ và nơi làm, nên có nút tạo liên kết mới để thu hồi | Người dùng quyết định 22/12: bỏ liên kết riêng (cả trang và máy chủ) và nút tải `.ics` trên trang; API tải `.ics` còn giữ |
| D-26 | Mốc thu nhập | A so thu nhập dự kiến (hoặc bảng lương) trừ tiền đi lại ≤ 150.000/tháng; BELOW / NEAR (≥ 90 %) / OVER · B không hiện mốc | A; không bao giờ nói "miễn thuế" | Chỉ tham khảo; trang luôn nói không phải kết luận về thuế | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-27 | Bảng lương thật | A tháng có bảng lương dùng số trên bảng lương khi so mốc · B luôn dùng ước tính | A | Thành viên tự nhập, hệ thống không đối chiếu | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-28 | Sửa quy định | A phiên bản nối tiếp, chỉ xóa được bản mới nhất · B sửa thẳng dòng cũ | A | Giữ được lịch sử để giải thích cảnh báo cũ | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-29 | Lương nhập khi tạo nơi làm | A áp dụng "từ đầu" · B từ ngày tạo | A | Ca cũ nhập sau vẫn có lương | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-30 | Xóa nơi làm còn bảng lương hoặc ca mẫu | A hỏi lần hai, nêu số ca, bảng lương, ca mẫu · B chỉ hỏi khi còn ca | A | Thêm một hộp xác nhận; số liệu tự nhập từ bảng lương không mất khi chưa hỏi | Đã làm theo khuyến nghị (16/12), chờ duyệt |
| D-31 | Thẻ trạng thái (trang /work, thẻ Trang chủ) hiện khoảng nào | A 7 ngày lăn tính đến hôm nay (Phase 1) · B tuần lịch T2–CN chứa hôm nay, cộng dòng cửa sổ 7 ngày vắt qua hai tuần khi nặng hơn | B (người dùng hỏi 16/12: thẻ "7 ngày 10–16/12" nằm trên "Tuần 14–20/12 · Tuần này" trông như hai tuần khác nhau) | Kiểm tra 28 giờ không đổi (vẫn trên mọi 7 ngày liên tiếp, D-01); `current` giữ nghĩa cũ, thêm `thisWeek`, `thisWeekWorst` | Đã làm theo yêu cầu (16/12) |

D-17…D-30: hợp đồng `docs/contribution/so-lam-them-hop-dong-phase-2-3.md` (mục 12), làm ngày 16/12/2026.

---

## 19. Open Questions

1. Q-01: Làm tính năng trước hạn chốt code không, còn bao nhiêu tuần? (quyết định cắt FR-10/FR-12)
2. Q-02: Ai trong nhóm hỏi trường / 外国人在留総合インフォメーションセンター về REG-IMM-02, 05, 06, và ghi câu trả lời ở đâu?
3. Q-03: Người dùng có tư cách khác "留学" (家族滞在 cũng 28 giờ nhưng không có quy tắc kỳ nghỉ; sau tốt nghiệp) có được dùng
   không? Đề xuất: dùng được, trang ghi rõ quy tắc áp dụng cho tư cách "Du học" đang theo học.
4. Q-04: Có hỏi "Bạn đã có giấy phép làm thêm chưa?" không? Đề xuất: chỉ hiện lời nhắc kèm Cẩm nang 39, **không lưu** câu
   trả lời (dữ liệu nhạy cảm, không cần để tính).
5. Q-05: Cột CSV có cần khớp mẫu Excel 「資格外活動の把握・指導状況一覧表」 mà 入管 đưa cho trường (chưa đọc nội dung mẫu)?
6. Q-06: Cập nhật Chính sách quyền riêng tư thành phiên bản mới có buộc người dùng chấp nhận lại không?
7. Q-07: Ứng dụng di động có dùng API này ở học kỳ này không (ảnh hưởng việc chốt tên trường JSON sớm)?
8. Q-08: Mã thông báo `WMSG-xx` có được đưa vào catalog của SRS không, hay nhóm có quy ước khác?

---

## 20. Final Recommendation

Phê duyệt Phase 1 với các khuyến nghị D-01…D-16, rồi bắt đầu Stage 3 theo thứ tự mục 16. Ba điều không đổi dù chọn phương
án nào: (1) không bao giờ khẳng định người dùng tuân thủ luật; (2) dữ liệu giờ làm chỉ chủ tài khoản thấy và xóa được; (3)
mọi ngưỡng luật có nguồn và ngày kiểm tra, sửa bằng dữ liệu, không sửa code. Phase 2 chỉ bắt đầu khi Phase 1 đã qua kiểm
thử và BA duyệt riêng.
