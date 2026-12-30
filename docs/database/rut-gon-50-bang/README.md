# Rút gọn database: 106 bảng xuống 52 bảng (kế hoạch để duyệt)

> **Trạng thái triển khai (29/12/2026): xong cả 11 khối, database còn đúng 52 bảng.** Người dùng duyệt kế hoạch, gồm
> D-01…D-30 của Sổ làm thêm. K11 là V48 cùng code mới; các bước xóa bảng cũ của K1–K11 là V49–V59 (58 bảng cũ và 4 cột cũ).
> Đã thử V1 → V59 trên database trống, và trên bản sao của database chung và của database máy phát triển: dữ liệu ở các bảng
> còn lại không đổi. Đã áp V48–V59 lên database máy phát triển (`asvsj_v44`) ngày 29/12/2026: 108 xuống 52 bảng. **Chưa áp
> lên database chung**; cách áp và điều kiện: `contract/README.md`. File migration tiếp theo: V60.
>
> **Trạng thái ngày 18/12/2026 (cũ):** K1–K10 đã làm trên nhánh `ductq` (migration V35–V44 cùng code, test và tài
> liệu), **chưa commit, chưa áp lên database chung** (database chung vẫn ở V34; file migration mới tiếp theo là V45).
> Bước thu gọn (xóa bảng cũ) của từng khối nằm trong `contract/`, thứ tự và điều kiện ở `contract/README.md`; chưa khối
> nào chạy bước này. K11 (Sổ làm thêm, mục 4.15) chờ D-01…D-30 được duyệt. Kiểm thử cuối: toàn bộ `mvn test` và test
> Node đều qua; V1 → V44 trên database trống và V34 có dữ liệu → V44 cho cùng kết quả. Những gì đổi với app di động:
> `mobile-quest-changes.md`.
>
> **Trạng thái:** đã duyệt, chỉ còn chọn khối bắt đầu và người báo nhóm (mục 8.2). Lúc viết chưa sửa code hay database. Viết
> ngày 16/12/2026 trên nhánh `ductq` (migration mới nhất là V34). Bản này thay đề xuất 87 → 59 bảng ở
> `docs/database/rut-gon-59-bang/`. Đề xuất cũ viết ngày 07/12, trước khi có V29–V34. Phần SQL đã chạy thử ở bản cũ vẫn
> dùng lại được (mục 7). Bản Word cùng nội dung để gửi nhóm: `Ke-hoach-sua-database-v6.docx` (cùng thư mục).
>
> **Đã chốt ngày 16/12/2026:** làm theo phương án B (mục 6); bỏ bảng `ranks`, 3 hạng thành hằng số trong code; bỏ xu:
> Nhiệm vụ hằng ngày vẫn giữ nhưng thưởng thẳng điểm hạng, nên bỏ `coin_transactions` (mục 4.3). Kế hoạch còn 52 bảng
> trong 26 module.
>
> **Đã chốt ngày 17/12/2026:** dùng JSON cho các danh sách con; `interactions` gộp cả chặn và thẻ ghi nhớ; lịch sử địa
> điểm vào nhật ký hệ thống và giữ mãi; Sổ làm thêm làm cuối cùng; mức điểm thưởng nhiệm vụ như đề xuất; xu đang có bỏ
> luôn, không đổi sang điểm (mục 8.1).

## 1. Tóm tắt

| | Hiện tại | Sau khi rút gọn |
|---|---|---|
| Số bảng | 106 (V1–V34) | **52** |
| Số module | 25 | 26 (thêm "Thu nhập làm thêm", tách từ Sổ làm thêm) |
| Số bảng mỗi module | 1–15 | **1–3**: 7 module có 1 bảng, 12 module có 2 bảng, 7 module có 3 bảng |

54 bảng được bớt: 7 bảng bỏ hẳn, 47 bảng gộp vào bảng khác. Các cách làm, theo thứ tự ưu tiên:

1. **Bỏ bảng không ai dùng hoặc không cần nữa** (7 bảng), ví dụ `appeals`, `featured_snapshots`. `ranks` chỉ có 3 dòng
   cố định nên chuyển thành hằng số trong code. `coin_transactions` bỏ cùng với xu, vì nhiệm vụ hằng ngày thưởng thẳng
   điểm (mục 4.3).
2. **Gộp bảng cùng hình dạng** thành một bảng có cột loại. Ví dụ 3 bảng like, 4 bảng lưu, 2 bảng đánh giá và 2 bảng
   tiến độ Cẩm nang có cùng dạng "thành viên – đối tượng – thời điểm", nên gộp vào `interactions`.
3. **Chuyển bảng quan hệ 1–1 thành cột** của bảng cha. Ví dụ `user_auth_providers` thành `users.google_id` và
   `users.facebook_id`.
4. **Chuyển danh sách con luôn đọc và ghi cùng bảng cha thành cột JSON.** Ví dụ lịch sử sửa của một tin nhắn, hay các ca
   mẫu của một nơi làm.

**Phải đánh đổi gì:** khoảng **115 file code** (Java, JS, SQL mẫu) và **145 file test** phải sửa, kể cả phần bỏ xu và
`ranks`. Đề xuất 59 bảng chỉ cần sửa khoảng 50 file code và 81 file test. Một số ràng buộc hiện do database tự kiểm tra sẽ
chuyển sang code kiểm tra (mục 5). Một số bảng trở thành bảng "đa năng" có cột loại. Nghiệp vụ, API (của trang web và app
di động) và định dạng mã hóa tin nhắn không đổi, trừ phần xu: nhiệm vụ thưởng điểm thay xu, ví xu và "Đổi xu" bị bỏ, nên
app di động phải sửa màn hình Nhiệm vụ (mục 4.3). Có vài thay đổi nhỏ về dữ liệu được lưu, liệt kê ở mục 5.3.

## 2. Nguyên tắc thiết kế

- **Module** là một nhóm chức năng, khớp với package `feature/<tên>`. Mỗi module có tối đa 3 bảng, tốt nhất là 1 bảng.
- **Exclusive arc** dùng cho bảng gộp nhiều loại đối tượng. Mỗi loại đối tượng có một cột riêng (`blog_id`, `place_id`…),
  và CHECK bắt **đúng một** cột có giá trị. Nhờ vậy vẫn giữ được khóa ngoại, xóa lan (`ON DELETE CASCADE`) và chống trùng
  (mỗi cột đích có một UQ riêng). Đề xuất 59 bảng đã chạy thử cách này trên MySQL 8. Lưu ý: MySQL cấm `ON DELETE SET
  NULL` trên cột có CHECK (lỗi 3823), còn `CASCADE` thì được. Ngoại lệ đã làm ở K9: `media.blog_id` / `review_id` dùng
  `ON DELETE SET NULL` (xóa bài hoặc review vẫn giữ dòng file) và chỉ bắt "nhiều nhất một" cột có giá trị, bằng CHECK
  `ck_media_link` trên cột ảo `link_count`.
- **JSON chỉ dùng khi đủ ba điều kiện:**
  - danh sách con luôn được đọc và ghi cùng với dòng cha;
  - không có khóa ngoại nào trỏ vào phần tử của danh sách;
  - không cần tìm chữ trong danh sách bằng SQL.

  Kiểu dữ liệu và khoảng giá trị được kiểm bằng `CHECK (JSON_SCHEMA_VALID(...))`, cần MySQL từ 8.0.17 (máy dev là
  8.0.46; **phải kiểm tra phiên bản của máy chủ chung**). Cột JSON so sánh chữ theo nhị phân, không bỏ qua dấu và hoa
  thường như `utf8mb4_0900_ai_ci`. Vì vậy nội dung nào cần tìm kiếm vẫn ở bảng riêng: `guide_sections` (tìm Cẩm nang),
  `kb_chunks` (Trợ lý).
- **Không đổi:**
  - JSON mà API trả cho trang web và app di động, trừ phần xu của Nhiệm vụ hằng ngày (mục 4.3);
  - định dạng mã hóa đầu cuối: `chat_keys` giữ nguyên, AAD vẫn chứa id khóa;
  - các quy tắc nghiệp vụ trong CLAUDE.md;
  - tên các bảng còn giữ, để đỡ phải sửa. Ví dụ `place_closed_reports` và `guide_preparation_tasks` giữ tên cũ.

## 3. 52 bảng theo 26 module

### 3.1 Số bảng từng module

| # | Module | Trước | Sau | Bảng sau khi rút gọn | Rủi ro |
|---|---|---|---|---|---|
| 1 | Tài khoản | 7 | 3 | `users`, `user_tokens`, `legal_documents` | Vừa |
| 2 | Khu vực | 2 | 2 | `prefectures`, `areas` | – |
| 3 | Tag định danh | 4 | 2 | `tag_types`, `tag_requests` | Vừa |
| 4 | Điểm và hạng | 1 | 1 | `point_transactions` (hạng là hằng số trong code) | Thấp |
| 5 | Nhiệm vụ hằng ngày | 3 | 2 | `user_daily_quests`, `user_quest_days` | Vừa |
| 6 | Ảnh/video | 4 | 2 | `media`, `chat_files` | Vừa |
| 7 | Kiểm duyệt tự động | 2 | 2 | `banned_keywords`, `moderation_scans` | – |
| 8 | Báo cáo nội dung | 4 | 3 | `report_cases`, `reports`, `reason_options` | Thấp |
| 9 | Địa điểm và bản đồ | 4 | 3 | `places`, `place_categories`, `place_closed_reports` | Vừa |
| 10 | Review | 1 | 1 | `reviews` | – |
| 11 | Sự kiện | 1 | 1 | `events` | – |
| 12 | Blog và Hỏi-Đáp | 2 | 2 | `blogs`, `comments` | – |
| 13 | Danh mục và liên kết | 8 | 2 | `catalog_items`, `content_links` | **Cao** |
| 14 | Tương tác của thành viên | 15 | 1 | `interactions` | **Cao** |
| 15 | Nhật ngữ | 1 | 1 | `phrases` | – |
| 16 | Cẩm nang | 3 | 3 | `guide_items`, `guide_sections`, `guide_preparation_tasks` | – |
| 17 | Câu hỏi thường gặp (FAQ) | 5 | 2 | `faq_entries`, `faq_sources` | Thấp |
| 18 | Tin nhắn | 6 | 3 | `chat_conversations`, `chat_messages`, `chat_keys` | **Cao** |
| 19 | Thông báo | 2 | 2 | `notifications`, `push_subscriptions` | – |
| 20 | Kho tri thức Trợ lý | 2 | 2 | `kb_documents`, `kb_chunks` | – |
| 21 | Trợ lý Senpai | 2 | 2 | `assistant_conversations`, `assistant_messages` | – |
| 22 | Khẩn cấp | 1 | 1 | `emergency_contacts` | – |
| 23 | Sổ làm thêm | 6 | 3 | `work_books`, `work_places`, `work_shifts` | Vừa |
| 24 | Thu nhập làm thêm | 2 | 2 | `work_place_wages`, `work_pay_records` | – |
| 25 | Quy định làm thêm (Admin) | 3 | 1 | `work_rules` | Vừa |
| 26 | Hệ thống | 8 | 3 | `system_settings`, `activity_logs`, `usage_counters` | Vừa |
| | Bỏ hẳn (mục 4.14) | 7 | 0 | | Thấp |
| | **Tổng** | **106** | **52** | | |

Cột "Trước" đếm các bảng cũ **chuyển vào** module đó. Một bảng cũ có thể chuyển sang module khác: ví dụ `chat_blocks`
vào Tương tác, `chat_files` vào Ảnh/video. Dấu "–" nghĩa là các bảng của module giữ nguyên; chỉ những bảng phụ quanh nó
được chuyển đi.

### 3.2 Bảng cũ chuyển vào bảng nào (đủ 106 bảng)

| Bảng mới | Nhận từ bảng cũ |
|---|---|
| `users` | `users`, `user_auth_providers`, `user_consents`, `chat_notify_settings` |
| `user_tokens` | `user_tokens`, `email_verification_codes` |
| `legal_documents` | `legal_documents` |
| `prefectures`, `areas` | giữ nguyên |
| `tag_types` | `tag_types`, `tag_proof_types` |
| `tag_requests` | `tag_requests`, `user_tags` |
| `point_transactions` | giữ nguyên |
| `user_daily_quests` | `user_daily_quests`, `user_quest_items` |
| `user_quest_days` | giữ nguyên |
| `media` | `media`, `blog_media`, `review_media` |
| `chat_files` | giữ nguyên |
| `banned_keywords`, `moderation_scans` | giữ nguyên |
| `report_cases`, `reason_options` | giữ nguyên |
| `reports` | `reports`, `chat_report_evidence` |
| `places` | giữ nguyên |
| `place_categories` | `place_categories`, `category_osm_tags` |
| `place_closed_reports` | giữ nguyên (nhận cả hai loại báo cáo như hiện nay) |
| `reviews`, `events`, `blogs`, `comments`, `phrases` | giữ nguyên |
| `catalog_items` | `blog_topics`, `learning_topics`, `faq_topics`, `guide_topics`, `guide_stages` |
| `content_links` | `blog_topic_links`, `blog_place_links`, `phrase_topic_links` |
| `interactions` | `blog_likes`, `comment_likes`, `review_likes`, `saved_blogs`, `saved_places`, `saved_guides`, `saved_phrases`, `blog_ratings`, `comment_ratings`, `user_guide_progress`, `guide_preparation_progress`, `user_phrase_marks`, `phrase_answer_log`, `user_interest_topics`, `chat_blocks` |
| `guide_items`, `guide_sections`, `guide_preparation_tasks` | giữ nguyên |
| `faq_entries` | `faq_entries`, `faq_resources` |
| `faq_sources` | `faq_sources`, `faq_answers`, `faq_skipped_suggestions` |
| `chat_conversations` | `chat_conversations`, `chat_members` |
| `chat_messages` | `chat_messages`, `chat_message_edits`, `chat_reactions` |
| `chat_keys`, `notifications`, `push_subscriptions` | giữ nguyên |
| `kb_documents`, `kb_chunks`, `assistant_conversations`, `assistant_messages`, `emergency_contacts` | giữ nguyên |
| `work_books` (mới) | `work_member_settings`, `work_vacations`, `work_alert_marks` |
| `work_places` | `work_places`, `work_shift_templates` |
| `work_shifts`, `work_place_wages`, `work_pay_records` | giữ nguyên |
| `work_rules` (mới) | `work_rule_versions`, `work_min_wages`, `work_income_thresholds` |
| `system_settings` | giữ nguyên |
| `activity_logs` | `activity_logs`, `place_history`, `place_merges`, `duplicate_dismissals` |
| `usage_counters` (mới) | `api_usage`, `user_daily_usage`, `assistant_daily_usage` |
| (bỏ) | `appeals`, `category_google_types`, `featured_snapshots`, `daily_phrases`, `web_push_keys`, `ranks`, `coin_transactions` |

## 4. Thay đổi từng module

Số file trong ngoặc đếm các file có nhắc tên bảng cũ của khối (main / test). Đây chỉ là ước lượng bằng grep.

### 4.1 Tài khoản (7 → 3), rủi ro vừa (≈ 9 / 9 file)

- `users` thêm cột:
  - `google_id`, `facebook_id` (UQ), thay `user_auth_providers`. Mỗi tài khoản chỉ có tối đa một tài khoản Google và một
    tài khoản Facebook, nên đây là thuộc tính của người dùng. Mất ngày nối tài khoản (`linked_at`).
  - `chat_email_enabled`, `chat_push_enabled` (mặc định bật), thay `chat_notify_settings`.
  - `consents` JSON `[{documentId, acceptedAt}]`, thay `user_consents`. Chỉ ghi một lần khi đăng ký và không ai truy vấn
    theo từng phần tử.
- `user_tokens` nhận thêm `email_verification_codes` (cùng là mã dùng một lần, lưu dạng hash):
  - `purpose` gồm `REGISTER`, `VERIFY_EMAIL`, `RESET_PASSWORD`;
  - CHECK bắt có đúng một trong hai cột `user_id` (mã của tài khoản đã có) hoặc `email` (mã đăng ký, khi chưa có tài
    khoản);
  - các cột riêng của mã đăng ký (`attempts`, `verified_at`, `ticket_hash` UQ, `ticket_expires_at`) để trống với các loại
    khác.

  Việc khóa dòng mã (`FOR UPDATE`) khi nhập mã, giới hạn gửi lại và việc dọn mã cũ lúc 03:30 giữ nguyên.

### 4.2 Tag định danh (4 → 2), rủi ro vừa (≈ 13 / 14 file)

- `tag_types.proof_types` JSON `[{id, name}]` thay `tag_proof_types`. Mỗi tag chỉ có vài loại minh chứng và chỉ Moderator
  sửa. `tag_requests.proof_type_id` thành id trong JSON, không còn khóa ngoại.
- `tag_requests` nhận vai trò của `user_tags`:
  - thêm trạng thái `REVOKED` và hai cột `granted_by`, `revoked_at`;
  - "tag đang có" là dòng `APPROVED`;
  - mỗi người có tối đa một dòng `APPROVED` cho mỗi tag, dùng cột sinh `active_flag` + UQ(user_id, tag_type_id,
    active_flag), giống cách `report_cases.open_flag` đang làm;
  - cấp lại tag sau khi thu hồi là thêm một dòng mới.
- Mọi chỗ hiện tag cạnh tên người dùng (feed, bình luận, hồ sơ…) đổi câu JOIN.

### 4.3 Nhiệm vụ hằng ngày: bỏ xu, thưởng thẳng điểm (3 → 2), rủi ro vừa (≈ 19 / 29 file)

Nhiệm vụ hằng ngày giữ nguyên (mỗi ngày ôn 10 thẻ ghi nhớ và nghe 3 câu tiếng Nhật). Chỉ phần thưởng đổi: làm xong được
**cộng thẳng điểm hạng**, không còn xu.

- **Bỏ:**
  - bảng `coin_transactions`, cột `users.coins` và CHECK `ck_users_coins`;
  - ví xu `/api/me/coins`, "Đổi" `/api/me/coins/exchange` và API thử nghiệm `/api/dev/coins` của nhóm app;
  - package `feature/coin` (6 file code, 4 file test).
- **Gộp:** `user_daily_quests.counted_phrase_ids` JSON thay `user_quest_items`. Quy tắc "mỗi mục chỉ được đếm một lần"
  vẫn đúng, vì mọi lần đếm đã khóa dòng `users` trước (`MemberGuard`). Cột `user_daily_quests.coins` đổi thành `points`
  (điểm thực nhận). `user_quest_days` (chuỗi ngày học) giữ nguyên.
- **Ghi điểm:** thưởng nhiệm vụ ghi vào `point_transactions` qua `PointService.add` như mọi điểm khác, với lý do mới
  `QUEST_DONE` (trỏ tới nhiệm vụ), `QUEST_DAY_DONE` (xong cả ngày) và `QUEST_STREAK` (hai lý do sau trỏ tới ngày học).
  Hiện nay UQ của `coin_transactions` bảo đảm mỗi nhiệm vụ chỉ được trả một lần. Sau khi bỏ bảng, code kiểm dòng điểm đã
  có, sau khi đã khóa dòng `users`; V36 thêm UQ `uq_points_quest_reward` (`user_id`, `reason`, cột ảo
  `quest_reward_ref`) của `point_transactions` làm lưới an toàn cho ba lý do này.
- **Mức điểm (đã chốt 17/12/2026):** điểm hạng cho quyền thật: điểm cộng khi xét bài nổi bật, và ghim được duyệt tự
  động từ 100 điểm. Hiện nay nhiệm vụ chỉ đổi ra tối đa 10 điểm mỗi tháng (50 xu = 1 điểm, `app.coins.month-cap`). Nếu
  đổi nguyên số xu cũ thành điểm (10 mỗi nhiệm vụ, 20 khi xong cả ngày, 50 mỗi 7 ngày liên tiếp), một người chỉ ôn thẻ 3
  ngày đã đủ 100 điểm. Vì vậy chốt:
  - +1 điểm mỗi nhiệm vụ, +1 khi xong cả ngày, +3 mỗi 7 ngày liên tiếp;
  - tổng tối đa 10 điểm một tháng Nhật, để hạng không lên nhanh hơn hiện nay;
  - các số này để trong `app.quests.*`.
- **Xu đang có (đã chốt 17/12/2026): bỏ luôn**, không đổi sang điểm. Migration xóa `coin_transactions` và cột
  `users.coins`. Các dòng "Đổi … xu" cũ trong "Lịch sử điểm" vẫn giữ, vì điểm đã đổi vẫn còn; chỉ không còn link tới
  `/quests`. Nên báo trước cho thành viên rằng xu sẽ không còn.
- **Code sửa:**
  - `QuestService`, `QuestRepository`, `QuestDtos`: xu thành điểm;
  - câu "Xong nhiệm vụ “…” · +10 xu." thành "+N điểm"; thông báo `QUEST_STREAK` nói điểm thay xu;
  - Trang chủ và Tôi bỏ trường `coins`; "Lịch sử điểm" thêm nhãn cho các lý do mới;
  - `PageAccess` bỏ `/api/me/coins`; "Xóa tài khoản" bỏ phần xu.
- **App di động:** hợp đồng `WEB_DAILY_QUESTS_PROMPT.md` phải đổi: các trường xu thành điểm, bỏ ví xu và "Đổi". Nhóm app
  sửa màn hình Nhiệm vụ cùng lúc với web. Trong thời gian chuyển, web giữ thêm các trường cũ để app bản cũ không báo lỗi.
- `phrase_answer_log` (luật 1,5 giây giữa hai lần trả lời thẻ) chuyển vào `interactions` (mục 4.9). `daily_phrases` vẫn
  bỏ (mục 4.14), vì hai nhiệm vụ hiện nay đã tự chọn câu trong `params.phraseIds`, không dùng câu của ngày.

### 4.4 Ảnh/video (4 → 2), rủi ro vừa (≈ 11 / 17 file)

- `media` thêm `blog_id`, `review_id`, `sort_order`, thay `blog_media` và `review_media`. Mỗi file thuộc nhiều nhất một
  bài hoặc một review (ảnh bìa sự kiện, ảnh Cẩm nang, ảnh minh chứng tag không thuộc bài nào). Đúng với cách tải lên
  hiện nay: file được tải cho một nội dung; khi gộp địa điểm, review chuyển đi và file đi theo. Đã kiểm tra ở K9: không
  chỗ nào gắn một file vào hai nội dung (`linkMedia` từ chối file đã thuộc nội dung khác; CHECK `ck_media_link`).
- `chat_files` giữ nguyên (phương án B). Tệp tin nhắn đã mã hóa, không bao giờ được quét và không bao giờ đi qua
  `/media/...`. Giữ bảng riêng thì không phải đụng quy tắc riêng tư này.
- `MediaAccess` (quyết định ai được xem file nào) phải viết lại theo các cột mới, rồi chạy lại toàn bộ test về quyền xem
  file.

### 4.5 Báo cáo nội dung (4 → 3), rủi ro thấp (≈ 3 / 2 file)

- `reports` thêm `evidence_message_id`, `evidence_plaintext`, thay `chat_report_evidence` (mỗi báo cáo có tối đa một
  chứng cứ). Khi tin nhắn bị xóa hẳn, code xóa luôn `evidence_plaintext`.
- `reason_options` giữ nguyên (phương án B). `appeals` bỏ (mục 4.14).

### 4.6 Địa điểm và bản đồ (4 → 3), rủi ro vừa (≈ 5 / 1 file, chưa tính phần nhật ký)

- `place_categories.osm_tags` JSON thay `category_osm_tags`. Đây là khoảng 50 dòng ánh xạ, không có màn hình sửa.
  `PlaceRepository` đọc chúng bằng `JSON_TABLE`.
- `place_closed_reports` giữ nguyên, kể cả quy tắc mỗi người mỗi loại báo cáo một lần. Bản này **không** chuyển báo cáo địa
  điểm vào `report_cases` như đề xuất 59 bảng, vì đó là chỗ rủi ro nhất của đề xuất cũ.
- `place_history`, `place_merges`, `duplicate_dismissals` chuyển vào `activity_logs` (mục 4.13).

### 4.7 Blog và Hỏi-Đáp (giữ 2 bảng chính)

`blogs` và `comments` không đổi. Các bảng phụ quanh chúng được chuyển đi:

- like, lưu, đánh giá → `interactions`;
- ảnh/video → `media`;
- chủ đề, địa điểm liên quan → `content_links`;
- chủ đề quan tâm → `interactions`.

Bảng `featured_snapshots` bỏ hẳn (mục 4.14).

### 4.8 Danh mục và liên kết (8 → 2), **rủi ro cao, đụng nhiều người nhất** (≈ 26 / 38 file)

- `catalog_items` là bảng danh mục dùng chung:
  - `scope` gồm `BLOG_TOPIC`, `LEARNING_TOPIC`, `FAQ_TOPIC`, `GUIDE_TOPIC`, `GUIDE_STAGE`;
  - `code` giữ mã chữ cũ (`pay`, `LIVING`, `PRE`…), để địa chỉ trang (`?topic=pay`) và tham số nhiệm vụ cũ vẫn đúng;
  - các cột khác: `name`, `icon`, `sort_order`, `is_active`, `is_other`;
  - id chủ đề Blog giữ nguyên, để link `/blog?topics=` cũ vẫn đúng.
- `faq_entries.topic_id` và `guide_items.topic_id` thay `topic_code`. `guide_items.stage_code` vẫn giữ mã
  `PRE`/`ARR`/`LEAVE`/`HOME`, kiểm bằng CHECK như `users.stage`.
- `content_links`: mỗi dòng gắn một bài viết hoặc mẫu câu với một chủ đề hoặc địa điểm. Có hai CHECK ("đúng một nguồn",
  "đúng một đích") và một UQ cho từng cặp (bài viết–chủ đề, bài viết–địa điểm, mẫu câu–chủ đề).
- **Phải đánh đổi:** khóa ngoại không chặn được việc trỏ nhầm loại. Ví dụ một bài viết Blog có thể bị gắn nhầm vào một
  chủ đề FAQ. Code và test phải kiểm `scope`. Có thể để database tự chặn bằng khóa ngoại kép (scope, id), nhưng bảng trỏ
  tới phải có thêm cột `scope`.
- Thứ tự khóa của "Chủ đề blog" giữ nguyên: Moderator khóa `FOR UPDATE`, lưu bài khóa `FOR SHARE`. Nhưng chỉ khóa các dòng
  thuộc scope `BLOG_TOPIC`, không khóa cả bảng.

### 4.9 Tương tác của thành viên (15 → 1), **rủi ro cao** (≈ 24 / 50 file)

`interactions`: mỗi dòng là một thành viên làm một việc với một đối tượng.

| `kind` | Đối tượng | `value` | Thay bảng |
|---|---|---|---|
| `LIKE` | bài viết / câu hỏi, bình luận, review | – | `blog_likes`, `comment_likes`, `review_likes` |
| `SAVE` | bài viết / câu hỏi, địa điểm, cẩm nang, mẫu câu | – | 4 bảng `saved_*` |
| `RATING` | bài viết, bình luận | 1–5 sao | `blog_ratings`, `comment_ratings` |
| `DONE` | cẩm nang, việc trong checklist | – | `user_guide_progress`, `guide_preparation_progress` |
| `CARD` | mẫu câu | 0 = chưa thuộc, 1 = đã thuộc; thêm `answered_at` (đến mili giây) | `user_phrase_marks`, `phrase_answer_log` |
| `INTEREST` | chủ đề Blog | – | `user_interest_topics` |
| `BLOCK` | thành viên | – | `chat_blocks` |

- **Cột đích:** `blog_id`, `comment_id`, `review_id`, `place_id`, `guide_id`, `guide_task_id`, `phrase_id`, `topic_id`,
  `member_id`.
- **Ràng buộc:**
  - CHECK bắt đúng một cột đích có giá trị, và cặp `kind`–đích phải hợp lệ;
  - mỗi cột đích có khóa ngoại `CASCADE`;
  - mỗi cột đích có UQ(cột đích, `kind`, `user_id`), thay cho khóa chính của các bảng cũ.
- **Index:** (user_id, kind, created_at) cho trang "Đã lưu"; (user_id, kind, answered_at) cho luật 1,5 giây của thẻ ghi
  nhớ.
- Thứ tự khóa giữ nguyên: khóa bài viết, rồi bình luận, rồi mới ghi; chạy ở mức READ COMMITTED.
- Thay đổi nhỏ: không còn lưu mọi lần lật thẻ, chỉ còn lần gần nhất của mỗi thẻ. Như vậy vẫn đủ, vì luật 1,5 giây chỉ cần
  lần trả lời trước của thành viên, tức `MAX(answered_at)`.

### 4.10 Cẩm nang và Nhật ngữ (giữ bảng chính)

Ba bảng Cẩm nang giữ nguyên:

- `guide_sections` được tìm kiếm, có ảnh và `MediaAccess` đọc nó;
- `guide_preparation_tasks` có tiến độ trỏ vào.

Các bảng chuyển đi:

- tiến độ, lưu → `interactions`;
- giai đoạn, chủ đề → `catalog_items`.

Nhật ngữ chỉ còn `phrases`:

- đánh dấu thẻ, lưu → `interactions`;
- liên kết chủ đề → `content_links`;
- câu của ngày → tính khi đọc.

### 4.11 FAQ (5 → 2), rủi ro thấp (≈ 7 / 2 file)

- `faq_entries.resources` JSON thay `faq_resources`. Mỗi mục chỉ có vài liên kết và luôn được đọc cùng mục.
- `faq_sources` gộp `faq_answers` và `faq_skipped_suggestions`:
  - khóa là (question_id, answer_id);
  - `status` là `USED` hoặc `SKIPPED`;
  - `faq_id` và `content` bắt buộc có khi `USED`;
  - lưu người xử lý và thời điểm xử lý.

  Dùng lại một gợi ý đã bỏ qua là đổi `SKIPPED` thành `USED`. Xóa một mục FAQ thì xóa luôn các dòng `USED` của nó, giống
  `faq_answers` hiện nay.

### 4.12 Tin nhắn (6 → 3), **rủi ro cao** (≈ 3 / 6 file, chưa tính các bảng chuyển sang module khác)

- `chat_conversations` nhận `chat_members`. Mỗi cuộc trò chuyện có đúng hai người (`user_low_id` < `user_high_id`), nên
  phía của từng người thành cặp cột `low_*` / `high_*`: `state`, `last_read_id`, `cleared_id`, `notified_up_to_id`,
  `emailed_at`, `pushed_at`, `updated_at`. Truy vấn "các cuộc trò chuyện của tôi" chọn phía bằng `UNION ALL` hai nhánh
  (`feature/chat/ChatSides`; đã làm ở K10 thay cho `CASE`, để mỗi nhánh dùng chỉ mục `idx_chat_low_state` /
  `idx_chat_high_state`), nên `ChatRepository` phải viết lại nhiều.
- `chat_messages.edits` JSON (các bản cũ kèm giờ sửa) thay `chat_message_edits`.
- `chat_messages.reactions` JSON `{userId: emoji}` thay `chat_reactions` (mỗi người một cảm xúc). Khi thả cảm xúc phải khóa
  dòng tin nhắn trước khi sửa JSON, để hai người bấm cùng lúc không làm mất lượt của nhau.
- `chat_keys` giữ nguyên. Định dạng mã hóa đầu cuối (AAD có id khóa) không đổi, nên tin cũ vẫn giải mã được.
- Các bảng chuyển đi:
  - tệp: `chat_files` giữ nguyên, xếp vào module Ảnh/video (4.4);
  - chặn → `interactions` (4.9);
  - chứng cứ báo cáo → `reports` (4.5);
  - cài đặt thông báo → `users` (4.1);
  - `push_subscriptions` → module Thông báo;
  - `web_push_keys` → biến môi trường (4.14).

### 4.13 Hệ thống (8 → 3), rủi ro vừa (≈ 32 / 23 file)

- `activity_logs` nhận thêm ba bảng:
  - `place_history`: tab "Lịch sử" của một địa điểm sẽ đọc các dòng nhật ký có target PLACE của địa điểm đó. Hiện nay mỗi
    thao tác của Moderator trên địa điểm đang được ghi ở **cả hai** nơi.
  - `place_merges`: thành dòng `PLACE_MERGED`, kèm lựa chọn lấy từng trường từ bên nào.
  - `duplicate_dismissals`: thành dòng `PLACE_NOT_DUPLICATE`, ghi ở cả hai địa điểm.

  Việc thành viên cắm ghim cũng được ghi vào nhật ký này. **Phải đổi:**
  - `purgeOldLogs` không được xóa dòng có target PLACE, vì lịch sử địa điểm phải giữ mãi;
  - trang Nhật ký của Admin lọc theo vai trò người làm, nếu không muốn thấy việc của thành viên.
- `usage_counters` thay `api_usage`, `user_daily_usage` và `assistant_daily_usage`:
  - cột: `usage_date` (ngày giờ Nhật), `user_id` (NULL = toàn server, như `api_usage` hiện nay), `counter` (`POSTS`,
    `PINS`, `VIDEOS`, `ASSISTANT_QUESTIONS`, `GEMINI_GENERATE`…), `amount`;
  - chống trùng bằng cột sinh `owner_key = IFNULL(user_id, 0)` và UQ(usage_date, owner_key, counter).

  **Phải giữ thứ tự khóa:** hiện nay bài viết, review, ghim, bình luận, tin nhắn và tạo khóa chat đều khóa **một dòng**
  `user_daily_usage` của thành viên trong ngày, làm "khóa riêng của thành viên trong ngày". Sau khi gộp, mọi luồng khóa
  trước một dòng chung `counter = 'DAY'` của thành viên trong ngày, rồi mới sửa bộ đếm của mình. Cách này giữ đúng cách khóa
  hiện nay. Trợ lý vẫn khóa theo thứ tự `users` → dòng ngày → cuộc trò chuyện.

### 4.14 Bỏ hẳn (7 bảng)

| Bảng | Vì sao bỏ được | Code phải sửa |
|---|---|---|
| `appeals` | Đã bỏ chức năng khiếu nại | không |
| `category_google_types` | Đã chuyển sang OpenStreetMap, không còn code nào đọc bảng này | không |
| `featured_snapshots` | "Bài nổi bật" tính lúc đọc, giống Trang chủ đang làm | `FeaturedSnapshotService`, `BlogFeedRepository`, `HomeService`, `AuthorStatusSync` |
| `daily_phrases` | "Câu tiếng Nhật hôm nay" tính theo quy tắc cố định (mục 6 của đề xuất 59 bảng). Hai nhiệm vụ hiện nay không dùng câu của ngày | `PhraseOfDayService`, `HomeController` |
| `web_push_keys` | Một dòng duy nhất và là bí mật, nên chuyển sang biến môi trường `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` | `WebPushKeyStore` |
| `ranks` | Chỉ có 3 dòng cố định và không có màn hình sửa: Người mới (0 điểm), Người chỉ đường (100), Senpai tin cậy (300), kèm điểm cộng bài nổi bật 0 / 5 / 10. Chuyển thành hằng số `Ranks` trong code | 9 file đọc bảng: `ProfileService`, `PublicProfileService`, `HomeService`, `BlogFeedRepository`, `BlogDetailRepository`, `EventRepository`, `MapRepository`, `PinSettingsService`, `AdminAccountDetailService` |
| `coin_transactions` | Bỏ xu, nhiệm vụ thưởng thẳng điểm (mục 4.3) | `feature/coin`, `QuestService`… (mục 4.3) |

**Lưu ý về `web_push_keys`:**

- phải chép **đúng cặp khóa đang dùng** sang môi trường của máy chủ trước khi xóa bảng;
- thiếu biến môi trường thì server dừng và báo rõ lỗi, không tự sinh khóa mới, vì khóa mới làm mọi trình duyệt đã đăng ký
  mất thông báo đẩy.

**Lưu ý về `ranks`:**

- điểm bài nổi bật đang lấy điểm cộng bằng truy vấn con vào `ranks`; sau khi bỏ, câu SQL dùng `CASE` sinh từ hằng số;
- **phải đánh đổi:** muốn đổi tên hạng, mốc điểm hay điểm cộng thì phải sửa code và deploy. Hiện nay cũng chưa có màn hình
  nào sửa được, phải chạy SQL tay.

### 4.15 Sổ làm thêm (6 → 3), Thu nhập làm thêm (giữ 2) và Quy định làm thêm (3 → 1), rủi ro vừa (≈ 17 / 26 file)

- `work_books`: mỗi thành viên một dòng, tạo khi cần. Gồm:
  - cài đặt nhắc, lấy từ `work_member_settings` (các cột `calendar_*` không còn dùng từ 22/12/2026, không cần chuyển);
  - `vacations` JSON, thay `work_vacations`;
  - `alert_marks` JSON, thay `work_alert_marks`.

  Quy tắc kỳ nghỉ không chồng nhau đã được kiểm trong Java sau khi khóa dòng `users`, nên không mất gì.
- `work_places.templates` JSON thay `work_shift_templates`. Mỗi ca mẫu giữ `id` riêng, để API (id ca mẫu) không đổi.
  `work_shifts.template_id` trỏ vào id trong JSON như hiện nay (hiện cũng không có khóa ngoại).

  **Phải đánh đổi:** mất CHECK `ck_wst_values` (ngày trong tuần, phút nghỉ) ở database. Java đã kiểm sẵn; database chỉ
  còn kiểm kiểu và khoảng bằng `JSON_SCHEMA_VALID`.
- `work_place_wages` và `work_pay_records` giữ nguyên, thành module "Thu nhập làm thêm" (phương án B). Phần tính thu nhập
  (`feature/work/income`) vẫn có UQ(work_place_id, effective_from), UQ(work_place_id, work_month) và các CHECK khoảng
  tiền ở database.
- `work_shifts` giữ nguyên, vì cần chỉ mục, cột sinh và kiểm tra trùng giờ.
- `work_rules` gộp ba bảng con số quy định. Cả ba cùng là "con số theo thời gian, có nguồn và ngày kiểm tra". Các cột:
  - `rule_code`: `TERM_WEEK`…, `MIN_WAGE`, `NO_TAX_SALARY`…;
  - `prefecture_code`: chỉ dùng cho `MIN_WAGE`;
  - `effective_from`, `effective_to`, `year` (năm tài khóa hoặc năm thuế);
  - `limit_minutes`, `rate_pct`, `amount_yen`, `applies_to`, `label`;
  - `source_url`, `verified_on`, `verification`, `note`;
  - UQ(rule_code, prefecture_code, effective_from).
- V32–V34 vừa được áp lên database chung ngày 16/12/2026, và các quyết định D-01…D-30 chưa được duyệt từng mục. Vì vậy
  **đã chốt làm khối này cuối cùng**, chỉ sau khi D-01…D-30 được duyệt.

## 5. Phải đánh đổi gì

### 5.1 Ràng buộc chuyển từ database sang code

| Chỗ | Database không còn tự kiểm | Bù bằng |
|---|---|---|
| `catalog_items` | Bảng trỏ tới đúng `scope` | Code + test kiểm `scope` (tùy chọn: khóa ngoại kép) |
| Các cột JSON (`proof_types`, `counted_phrase_ids`, `osm_tags`, `resources`, `edits`, `reactions`, `vacations`, `alert_marks`, `templates`, `consents`) | Khóa ngoại và UQ bên trong danh sách | Khóa dòng cha trước khi sửa (hầu hết đã làm) + `JSON_SCHEMA_VALID` |
| `tag_requests.proof_type_id`, `work_shifts.template_id` | Khóa ngoại | Code kiểm id có trong JSON |
| Thưởng nhiệm vụ trong `point_transactions` | UQ "mỗi nhiệm vụ trả một lần" của `coin_transactions` | Khóa dòng `users` trước (đã làm) + kiểm dòng điểm đã có |
| Hạng (`ranks`) | Hạng nằm trong database | Hằng số `Ranks` trong code, có test |

### 5.2 Khối lượng và người bị ảnh hưởng

- Khoảng 115 file code (trên 434 file Java, cộng JS và SQL mẫu) và 145 file test (trên 375), kể cả phần bỏ xu và
  `ranks`.
- Các khối Danh mục, Tương tác và Ảnh/video đụng vào phần của nhiều người: Bản đồ (Tiến), Cẩm nang, Nhật ngữ, Blog. Phải
  báo nhóm trước, và các nhánh đang làm phải cập nhật sau mỗi khối.
- Nhóm app di động phải sửa màn hình Nhiệm vụ (xu thành điểm, bỏ ví xu và "Đổi") và các test dùng `/api/dev/coins`.
- Báo cáo đồ án: ERD gọn hơn, nhưng có 4 bảng "đa năng" (`interactions`, `catalog_items`, `media`, `activity_logs`). Báo
  cáo cần giải thích các bảng này bằng cột loại và CHECK.

### 5.3 Dữ liệu hoặc hành vi thay đổi (nhỏ)

- Không còn lưu ngày nối tài khoản Google/Facebook.
- Lịch sử lật thẻ chỉ còn lần gần nhất của mỗi thẻ.
- Không còn xu: nhiệm vụ thưởng thẳng điểm; xu thành viên đang có bị bỏ, không đổi sang điểm (mục 4.3).
- Hạng nằm trong code: đổi mốc điểm hay tên hạng phải deploy.
- "Câu tiếng Nhật hôm nay" tính theo quy tắc cố định. Chỉ lệch trong một trường hợp: Biên tập viên đổi loại PHRASE ↔ VOCAB
  của một mục bất kỳ đã có lúc 0:00 (số mục hoặc thứ tự đổi nên câu hôm nay có thể đổi). Câu của nhiệm vụ PHRASE_OF_DAY
  đã tạo trong ngày vẫn giữ nguyên.
- Mỗi tài khoản chỉ giữ một liên kết Google và một liên kết Facebook (liên kết đầu tiên).
- "Bài nổi bật" tính lúc đọc. Kết quả như cũ, chỉ không còn bản chụp mỗi giờ.
- Lịch sử địa điểm nằm trong nhật ký hệ thống. Nhật ký Admin có thêm dòng của thành viên (cắm ghim), có bộ lọc theo vai
  trò.

## 6. Phương án B (đã chọn): giữ 4 bảng ở ba chỗ rủi ro nhất

Phương án B giữ riêng 4 bảng thay vì gộp, nên có **52 bảng**. Nếu gộp cả 4 bảng (phương án A) thì còn 48 bảng. Dù giữ, vẫn
không module nào quá 3 bảng:

| Giữ lại | Đặt ở module | Phương án A sẽ làm | Lý do giữ |
|---|---|---|---|
| `chat_files` | Ảnh/video (`media`, `chat_files`) | gộp vào `media` | Không đụng quy tắc riêng tư của `/media` |
| `reason_options` | Báo cáo (`report_cases`, `reports`, `reason_options`) | gộp vào `catalog_items` | `catalog_items` chỉ còn chủ đề và giai đoạn |
| `work_place_wages`, `work_pay_records` | Thu nhập làm thêm (module mới, 2 bảng) | thành JSON trong `work_places` | Phần tính thu nhập giữ khóa duy nhất và CHECK ở database |

Sau này, khi các khối khác đã ổn, vẫn có thể gộp thêm 4 bảng này để thành phương án A.

Các chỗ khác **không** nên giữ lại theo cách này, vì sẽ làm một module vượt 3 bảng:

- giữ `chat_members` làm Tin nhắn thành 4 bảng;
- giữ `user_daily_usage` làm Tài khoản thành 4 bảng;
- giữ `place_history` làm Địa điểm thành 4 bảng.

## 7. Cách triển khai

1. **Chia thành 11 khối.** Mỗi khối là một pull request gồm: file `V<n>__<mô tả>.sql` (số tiếp theo lúc làm; K1–K10 đã
   dùng V35–V44, số tiếp theo là V45; báo nhóm trước để không trùng số), code, test và tài liệu. Thứ tự đi từ ít rủi ro
   đến nhiều rủi ro:

   | Khối | Nội dung | Rủi ro |
   |---|---|---|
   | K1 | Bỏ 5 bảng không dùng (mục 4.14) | Thấp |
   | K2 | Nhiệm vụ: bỏ xu, thưởng thẳng điểm, gộp `user_quest_items`; bỏ `ranks` (4.3, 4.14) | Vừa (app di động sửa cùng lúc) |
   | K3 | Tài khoản (4.1) | Vừa |
   | K4 | Báo cáo, FAQ, Tag (4.2, 4.5, 4.11) | Thấp–Vừa |
   | K5 | Địa điểm + nhật ký (4.6, phần `activity_logs` của 4.13) | Vừa |
   | K6 | Bộ đếm `usage_counters` (phần còn lại của 4.13) | Vừa |
   | K7 | Danh mục và liên kết (4.8) | Cao |
   | K8 | Tương tác (4.9) | Cao |
   | K9 | Ảnh/video (4.4) | Vừa |
   | K10 | Tin nhắn (4.12) | Cao |
   | K11 | Sổ làm thêm (4.15); D-01…D-30 duyệt ngày 29/12/2026 (V48) | Vừa |

2. **Mỗi khối làm theo ba bước "mở rộng → chuyển → thu gọn".** Lý do: senpaioi.com và nhánh của các bạn khác cùng đọc
   database chung, nên không được xóa bảng cũ khi còn code đang chạy đọc nó.
   1. Migration tạo bảng hoặc cột mới, chép dữ liệu, **chưa xóa bảng cũ**. Code mới đọc và ghi chỗ mới.
   2. Deploy code mới lên senpaioi.com cùng lúc áp migration (trong một khoảng bảo trì ngắn). Báo các nhánh khác cập nhật.
   3. Một migration sau xóa bảng cũ.
3. **Kiểm thử.**
   - Chạy SQL trên một MySQL tạm riêng (không phải database của nhóm): áp V1 → V34, nạp dữ liệu mẫu cho mọi bảng bị gộp,
     chạy migration, rồi đối chiếu số dòng từng phần, như mục 8 của đề xuất 59 bảng.
   - Chạy toàn bộ `mvn test` và test Node.
   - Kiểm tra trên trình duyệt các trang bị đụng. Riêng quyền xem file (`MediaAccess`) và tin nhắn mã hóa phải kiểm kỹ.
4. **Database chung (103.140.249.78).**
   - Sao lưu trước khi áp.
   - Chỉ áp bằng Flyway, không chạy SQL tay, và chỉ áp sau khi được đồng ý.
   - Kiểm tra phiên bản MySQL (cần ≥ 8.0.17 cho `JSON_SCHEMA_VALID`).
   - Chép khóa VAPID sang môi trường máy chủ trước K1.
   - Trước khi triển khai code K2: kiểm ba dòng của `ranks` đúng hằng số `feature/user/Ranks` (câu SELECT ở dòng K2 của
     `contract/README.md`).
   - Trước khi áp V42 (K8): chạy câu đếm chỉ đọc ở đầu `contract/K8.sql`.
   - Thứ tự, điều kiện và các câu kiểm tra của từng bước thu gọn: `contract/README.md` (bảng và mục "Ghi chú triển khai").
5. **Dùng lại từ đề xuất 59 bảng.** SQL đã chạy thử cho likes, saved_items, topics, topic_links, verification_tokens,
   faq_sources, thẻ OSM, bài nổi bật, câu của ngày và khóa VAPID được sửa theo tên bảng mới ở đây.
6. **Tài liệu.** Cập nhật `docs/database/database-design.md`, CLAUDE.md, bảng mô tả database và ERD của báo cáo.

## 8. Đã chốt và còn lại

### 8.1 Đã chốt

Mục 1–3 chốt ngày 16/12/2026, mục 4–9 chốt ngày 17/12/2026.

1. Làm theo phương án B: 52 bảng (mục 6).
2. Bỏ bảng `ranks`; 3 hạng thành hằng số trong code (mục 4.14).
3. Bỏ xu và `coin_transactions`; Nhiệm vụ hằng ngày giữ lại và thưởng thẳng điểm (mục 4.3).
4. **JSON:** dùng JSON cho các danh sách con ở mục 5.1. Database không còn tự kiểm khóa ngoại và UQ bên trong các danh
   sách đó; code khóa dòng cha trước khi sửa, database kiểm kiểu bằng `JSON_SCHEMA_VALID`.
5. **`interactions`:** gộp cả chặn (`BLOCK`) và thẻ ghi nhớ (`CARD`) (mục 4.9). Nhật ngữ còn 1 bảng, Tin nhắn còn 3 bảng.
6. **Lịch sử địa điểm:** chuyển vào nhật ký hệ thống, các dòng target PLACE được giữ mãi (mục 4.13).
7. **Sổ làm thêm:** rút gọn theo kế hoạch này, nhưng khối K11 làm cuối cùng, chỉ sau khi D-01…D-30 được duyệt (mục 4.15).
8. **Điểm thưởng nhiệm vụ:** +1 mỗi nhiệm vụ, +1 khi xong cả ngày, +3 mỗi 7 ngày liên tiếp, tối đa 10 điểm một tháng
   (mục 4.3).
9. **Xu đang có:** bỏ luôn, không đổi sang điểm (mục 4.3).

### 8.2 Còn lại

1. **Kế hoạch làm:** bắt đầu từ khối nào (đề xuất: K1, bỏ 5 bảng không dùng, rủi ro thấp nhất)? Ai báo nhóm, và ai báo
   nhóm app di động về thay đổi của màn hình Nhiệm vụ (xu thành điểm, bỏ ví xu và "Đổi")?
