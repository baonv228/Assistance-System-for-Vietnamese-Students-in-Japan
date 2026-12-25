# ASVSJ – Thiết kế cơ sở dữ liệu (v1, theo prototype hiện tại)

- **Hệ quản trị:** MySQL 8.0 (từ 8.0.16 trở lên để ràng buộc CHECK có hiệu lực; từ V36 cần 8.0.17 trở lên vì `JSON_SCHEMA_VALID`), bảng mã `utf8mb4`. File tạo bảng: Flyway migration [V1__init_schema.sql](../../src/main/resources/db/migration/V1__init_schema.sql). Mọi thay đổi sau này là một file `V2__...sql`, `V3__...sql` mới.
- **Quy ước:**
  - Tên bảng và cột dùng `snake_case` tiếng Anh. Khóa chính `id BIGINT` tự tăng.
  - Thời gian dùng `DATETIME`, lưu theo giờ UTC, ứng dụng Java tự đổi sang giờ Nhật.
  - Trạng thái dùng `VARCHAR` + `CHECK` (dễ đọc hơn số).
  - **Xóa mềm** bằng cột `deleted_at` hoặc trạng thái `REMOVED`. Riêng nội dung người dùng tự xóa thì xóa cứng (theo quyết định của nhóm) và ghi log.
- **Ký hiệu:** PK = khóa chính, FK = khóa ngoại, UQ = duy nhất, NN = bắt buộc.
- ⚠️ Nhóm 9 (Học tiếng Nhật) có thể bị thu gọn theo góp ý của hội đồng. Các bảng đánh dấu **(có thể bỏ)**.
- Chức năng mới (việc làm thêm, hỏi đáp chuyển tới senpai, đăng nhập Facebook…) **chưa** có trong bản này, chờ chốt với giảng viên.
- **Rút gọn database (khối K1–K10, V35–V44, 18/12/2026):** tài liệu này mô tả bảng và cột mà code đọc sau V44. Bảng cũ đã được thay vẫn còn trong database cho tới bước thu gọn của khối (`docs/database/rut-gon-50-bang/contract/`); mục cũ của chúng chỉ còn một dòng ghi chỗ thay thế, danh sách đủ ở mục 17. V35–V44 nằm trên nhánh `ductq`, chưa áp lên database chung (vẫn ở V34). Kế hoạch: `docs/database/rut-gon-50-bang/README.md`.

## Tổng quan (bảng code dùng sau V44, 1 view)

| Nhóm | Bảng |
|---|---|
| 1. Tài khoản | `prefectures`, `areas`, `users`, `user_tokens`, `legal_documents` |
| 2. Tag định danh | `tag_types`, `tag_requests` |
| 3. Điểm và cấp bậc | `point_transactions` (3 hạng là hằng số `feature/user/Ranks` từ V36) |
| 4. Media | `media` |
| 5. Địa điểm và bản đồ | `place_categories`, `places`, `place_closed_reports` (lịch sử địa điểm nằm trong `activity_logs` từ V39) |
| 6. Review | `reviews` |
| 7. Sự kiện | `events` |
| 8. Blog | `blogs`, `comments` (chủ đề trong `catalog_items`, chủ đề và địa điểm của bài trong `content_links`, thích, lưu, đánh giá, "Chủ đề quan tâm" trong `interactions`) |
| 9. Học tiếng Nhật | `phrases`, `user_daily_quests`, `user_quest_days` (chủ đề học trong `catalog_items`, thẻ ghi nhớ và "Lưu" trong `interactions`; `practice_sentences` bỏ ở V18) |
| 10. Kiểm duyệt và báo cáo | `reason_options`, `banned_keywords`, `moderation_scans`, `report_cases`, `reports` |
| 11. Cẩm nang | `guide_items` (giai đoạn và chủ đề trong `catalog_items`; "Đánh dấu đã xong", việc đã tick và "Lưu" trong `interactions`) |
| 12. Thông báo và hệ thống | `notifications`, `system_settings`, `activity_logs`, `usage_counters` (V40) |
| 13. Tin nhắn (V14, V15, V44) | `chat_conversations`, `chat_messages`, `chat_keys`, `chat_files`, `push_subscriptions` |
| 14. Trợ lý Senpai và Khẩn cấp (V30, V29) | `kb_documents`, `kb_chunks`, `assistant_conversations`, `assistant_messages`, `emergency_contacts` |
| 15. Sổ làm thêm (V32–V34, V45) | `work_places`, `work_shifts`, `work_vacations`, `work_rule_versions`, `work_place_wages`, `work_shift_templates`, `work_pay_records`, `work_member_settings`, `work_alert_marks`, `work_min_wages`, `work_income_thresholds` (V33); V45 thêm 3 cột JSON, không thêm bảng |
| 16. Danh mục, liên kết và tương tác (V41, V42) | `catalog_items`, `content_links`, `interactions` |

Các bảng FAQ (`faq_entries`, `faq_sources`) và các bảng chi tiết của Cẩm nang chưa có mục riêng ở tài liệu này; cột K4 và K7 thêm cho chúng ghi ở mục 17. Bảng cũ đã được thay (còn trong database tới bước thu gọn): mục 17.

---

## 1. Tài khoản

### `prefectures` – Tỉnh (V10)
47 tỉnh của Nhật. Dữ liệu: Geolonia 住所データ (CC BY 4.0, từ アドレス・ベース・レジストリ của デジタル庁).

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| code | CHAR(2) | PK | Mã tỉnh ("13" = Tokyo) |
| name_ja | VARCHAR(10) | NN | 東京都 |
| name_kana | VARCHAR(20) | NN | トウキョウト |
| name_en | VARCHAR(20) | NN | Tokyo |
| lat, lng | DECIMAL(9,6) | NN | Điểm đại diện |

### `areas` – Khu vực sinh sống (thành phố / quận, V10)
Toàn Nhật Bản: mỗi 市区町村, 20 thành phố chỉ định (政令指定都市) chia tới quận (区); 1.892 dòng (không gồm 6 làng
vùng Lãnh thổ phương Bắc). Người dùng chỉ lưu `area_id`, không bao giờ lưu địa chỉ hay tọa độ. Không còn ga tàu.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| code | CHAR(6) | UQ, NULL được | Mã địa phương chuẩn 6 số ("131181" = Arakawa-ku) |
| prefecture_code | CHAR(2) | FK → prefectures, NULL được | |
| ward | VARCHAR(80) | NN | Tên romaji (Arakawa-ku) |
| station | VARCHAR(80) | NULL được | Không dùng nữa (khu vực mẫu cũ) |
| display_name | VARCHAR(160) | NN, UQ | "Arakawa-ku, Tokyo · 東京都荒川区" |
| name_ja | VARCHAR(40) | | 荒川区 / 大阪市北区 |
| name_kana | VARCHAR(80) | | アラカワク |
| name_en | VARCHAR(80) | | Arakawa-ku / Kita-ku, Osaka-shi |
| lat, lng | DECIMAL(9,6) | | Điểm đại diện: mở bản đồ ở đó, gợi ý khu vực từ một điểm |
| sort_order | INT | NN, mặc định 0 | Thứ tự chính thức |
| is_active | BOOLEAN | NN, mặc định true | |

### `users` – Người dùng (mọi vai trò)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| email | VARCHAR(255) | NN, UQ | Email đăng nhập (nhập khi đăng ký hoặc lấy từ Google) |
| password_hash | VARCHAR(255) | | Mật khẩu mã hóa bằng **BCrypt**, không lưu mật khẩu gốc. NULL nếu chỉ đăng nhập bằng Google/Facebook |
| google_id | VARCHAR(255) | UQ `uq_users_google`, NULL được | (V37) Mã `sub` của Google; mỗi tài khoản giữ một liên kết Google (liên kết đầu tiên). Thay `user_auth_providers` |
| facebook_id | VARCHAR(255) | UQ `uq_users_facebook`, NULL được | (V37) Mã người dùng Facebook, cùng quy tắc |
| email_verified_at | DATETIME | | Thời điểm xác thực email qua link |
| failed_login_count | TINYINT | NN, mặc định 0 | Số lần sai mật khẩu liên tiếp |
| locked_until | DATETIME | | Khóa đăng nhập đến lúc này (sai 5 lần → khóa 30 phút) |
| display_name | VARCHAR(60) | NN | Tên hiển thị |
| avatar_url | VARCHAR(500) | | |
| role | VARCHAR(20) | NN, CHECK | `USER`, `MODERATOR`, `ACADEMIC_MANAGER`, `ADMIN` (tối đa 3 Moderator, kiểm tra ở tầng ứng dụng) |
| status | VARCHAR(20) | NN, mặc định `ACTIVE` | `ACTIVE`, `LOCKED`, `DELETED` |
| is_adult_confirmed | BOOLEAN | NN | Đã xác nhận đủ 18 tuổi |
| area_id | BIGINT | FK → areas, NULL được | Khu vực tự khai (tùy chọn) |
| stage | VARCHAR(10) | CHECK, NULL được | Giai đoạn tự khai: `PRE`, `ARR`, `LEAVE`, `HOME` |
| event_window_days | SMALLINT | NN, mặc định 30 | Hiện sự kiện sắp diễn ra trong 15 hoặc 30 ngày |
| points | INT | NN, mặc định 0 | Tổng điểm (cache, tính từ `point_transactions`) |
| coins | INT | NN, mặc định 0, CHECK ≥ 0 | **Không còn dùng từ V36** (xu bị bỏ, nhiệm vụ thưởng thẳng điểm). Cột và `ck_users_coins` bỏ ở bước thu gọn K2 |
| false_report_count | INT | NN, mặc định 0 | Số báo cáo sai |
| report_muted_until | DATETIME | | Bị khóa quyền báo cáo đến khi nào (7 ngày) |
| chat_email_enabled | BOOLEAN | NN, mặc định true | (V37) "Thông báo qua e-mail" của Tin nhắn. Thay `chat_notify_settings` |
| chat_push_enabled | BOOLEAN | NN, mặc định true | (V37) "Thông báo trên trình duyệt" của Tin nhắn |
| consents | JSON | CHECK `ck_users_consents`, NULL được | (V37) Văn bản đã đồng ý khi đăng ký: `[{documentId, acceptedAt}]`, `acceptedAt` giờ UTC. Thay `user_consents` |
| created_at | DATETIME | NN | Ngày tạo, dùng để tính "tài khoản mới < 7 ngày" |
| updated_at | DATETIME | NN | |
| last_login_at | DATETIME | | |
| deleted_at | DATETIME | | Người dùng tự xóa tài khoản |

### `user_auth_providers` – Tài khoản đăng nhập liên kết
Thay bằng `users.google_id` / `facebook_id` (V37); không còn lưu ngày nối tài khoản. Bảng xóa ở bước thu gọn K3.

### `user_tokens` – Mã đăng ký, link xác thực email và đặt lại mật khẩu
Chỉ lưu bản băm SHA-256 của mã; mã gốc chỉ nằm trong email. Từ V37 bảng nhận cả mã đăng ký của
`email_verification_codes`: một dòng thuộc **hoặc** một tài khoản (`user_id`: link `VERIFY_EMAIL`, `RESET_PASSWORD`)
**hoặc** một email chưa có tài khoản (`email`: mã `REGISTER`), CHECK `ck_tokens_owner`.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NULL được | Chủ của link; NULL với mã đăng ký |
| email | VARCHAR(255) | NULL được | (V37) Email đang đăng ký (mã `REGISTER`) |
| purpose | VARCHAR(20) | NN, CHECK | `REGISTER` (V37), `VERIFY_EMAIL`, `RESET_PASSWORD` |
| token_hash | CHAR(64) | NN, INDEX `idx_tokens_hash` | SHA-256 của mã. Từ V37 không còn UQ: mã đăng ký (SHA-256 của email + ":" + 6 số) có thể lặp lại |
| attempts | TINYINT | NN, mặc định 0 | (V37) Số lần nhập sai mã đăng ký |
| expires_at | DATETIME | NN | Mã đăng ký `email_code_minutes`, 24 giờ (xác thực email), 30 phút (đặt lại mật khẩu) |
| verified_at | DATETIME | | (V37) Lúc mã đăng ký được xác minh |
| ticket_hash | CHAR(64) | UQ `uq_tokens_ticket` | (V37) SHA-256 của vé một lần trả về sau khi xác minh mã, dùng ở bước "complete" |
| ticket_expires_at | DATETIME | | (V37) Hạn của vé (`register_ticket_minutes`) |
| used_at | DATETIME | | Đã dùng thì không dùng lại được |
| created_at | DATETIME | NN | |

CHECK `ck_tokens_code_only`: các cột của mã đăng ký (`attempts`, `verified_at`, `ticket_*`) để trống trên link của tài
khoản. Giới hạn gửi mã và việc dọn mã cũ (`EmailCodeCleanup`) chỉ đọc các dòng có `email`.

### `legal_documents` – Điều khoản, Chính sách bảo mật, Quy tắc cộng đồng
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| doc_type | VARCHAR(20) | NN | `TOS`, `PRIVACY`, `COMMUNITY` |
| version | VARCHAR(20) | NN | "1.0" |
| content | MEDIUMTEXT | NN | |
| effective_at | DATETIME | NN | Ngày có hiệu lực |
| | | UQ(doc_type, version) | |

### `user_consents` – Lịch sử đồng ý điều khoản
Thay bằng `users.consents` JSON (V37). Bảng xóa ở bước thu gọn K3.

### `user_daily_usage` – Đếm lượt đăng trong ngày (giới hạn tài khoản mới)
Thay bằng `usage_counters` (V40, mục 12): bộ đếm `POSTS` (bài viết + review, tối đa 3), `PINS` (ghim mới, tối đa 2),
`VIDEOS` (tối đa 1) và dòng khóa của ngày `DAY`. Bảng xóa ở bước thu gọn K6.

---

## 2. Tag định danh

### `tag_types` – Danh mục tag (Moderator quản lý)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| name | VARCHAR(60) | NN, UQ | Kouhai, Mentor, Người Nhật… |
| description | VARCHAR(255) | NN | Ai được xin tag này |
| color | VARCHAR(20) | NN | Mã màu hiển thị |
| selfie_only | BOOLEAN | NN, mặc định false | Chỉ cần ảnh chân dung (Người Nhật) |
| proof_types | JSON | NN, mặc định `[]`, CHECK `ck_tag_proof_types` | (V38) Loại giấy tờ chấp nhận: `[{id, name}]` (`id` giữ như cũ và duy nhất trên mọi tag, `name` ≤ 120 ký tự). Thay `tag_proof_types` |
| is_active | BOOLEAN | NN, mặc định true | Ngừng cấp mới |
| created_by | BIGINT | FK → users | |
| created_at | DATETIME | NN | |

### `tag_proof_types` – Loại giấy tờ chấp nhận cho từng tag
Thay bằng `tag_types.proof_types` (V38). Cho tới bước thu gọn K4, thêm một loại minh chứng mới phải ghi vào cả hai (khóa
ngoại `fk_tagreq_proof` vẫn còn). Bảng xóa ở bước thu gọn K4.

### `tag_requests` – Yêu cầu cấp tag
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| tag_type_id | BIGINT | FK → tag_types, NN | |
| proof_type_id | BIGINT | NULL được | Id trong `tag_types.proof_types` (từ V38; khóa ngoại tới `tag_proof_types` bỏ ở bước thu gọn K4). NULL với tag được cấp trực tiếp trước V38 (chép từ `user_tags`) |
| proof_media_id | BIGINT | FK → media | Ảnh minh chứng (xóa sau khi duyệt hoặc sau 14 ngày) |
| status | VARCHAR(20) | NN, CHECK | `PENDING`, `APPROVED` (đang giữ tag), `REJECTED`, `EXPIRED`, `REVOKED` (V38: đã thu hồi) |
| reject_reason | VARCHAR(255) | | |
| submitted_at | DATETIME | NN | |
| expires_at | DATETIME | NN | submitted_at + 14 ngày |
| reviewed_by | BIGINT | FK → users | Moderator duyệt |
| reviewed_at | DATETIME | | |
| granted_by | BIGINT | FK → users | (V38) Người cấp tag |
| revoked_at | DATETIME | | (V38) Lúc thu hồi; CHECK `ck_tagreq_revoked`: có giá trị đúng khi `REVOKED` |
| active_flag | TINYINT | cột tự sinh | (V38) = 1 khi `APPROVED`, NULL khi khác; UQ `uq_tagreq_active`(user_id, tag_type_id, active_flag): mỗi người giữ một tag nhiều nhất một dòng |

Tag đang giữ = dòng `APPROVED` (`feature/tag/HeldTags`), thay `user_tags`. Duyệt yêu cầu ghi `granted_by` và chuyển dòng
`APPROVED` cũ của cùng tag thành `REVOKED`; cấp lại là một dòng mới. "Xóa tài khoản": `APPROVED` → `REVOKED`, `PENDING` →
`REJECTED`. CHECK `ck_tagreq_granted` (dòng `APPROVED` phải có `granted_by`) thêm ở bước thu gọn K4.

### `user_tags` – Tag người dùng đang có
Thay bằng các dòng `APPROVED` của `tag_requests` (V38). Bảng xóa ở bước thu gọn K4.

---

## 3. Điểm và cấp bậc

### `ranks` – Cấp bậc
Không còn dùng từ V36: ba hạng là hằng số `feature/user/Ranks`, cùng giá trị với dữ liệu V1 (Người mới 0 điểm, Người chỉ
đường 100 điểm và +5 khi xếp hạng Bài nổi bật, Senpai tin cậy 300 điểm và +10). Đổi mốc điểm hay tên hạng phải deploy.
Bảng xóa ở bước thu gọn K2.

### `point_transactions` – Lịch sử cộng/trừ điểm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| delta | INT | NN | +10, -20… |
| reason | VARCHAR(40) | NN | `REVIEW_CREATED`, `BLOG_CREATED`, `BEST_ANSWER`, `PIN_APPROVED`, `CONTENT_REMOVED`, `CONTENT_DELETED`, `QUEST_DONE`, `QUEST_DAY_DONE`, `QUEST_STREAK` (thưởng nhiệm vụ hằng ngày, V36: +1, +1, +3 mỗi 7 ngày liên tiếp; ba lý do cộng với `COIN_EXCHANGE` của tháng tối đa 10 điểm một tháng giờ Nhật), `COIN_EXCHANGE` (đổi xu trước V36, chỉ còn dòng cũ)… |
| ref_type | VARCHAR(20) | | `REVIEW`, `BLOG`, `COMMENT`, `PLACE`, `QUEST` (→ user_daily_quests), `QUEST_DAY` (→ user_quest_days), `COIN` (dòng đổi xu cũ; trỏ vào `coin_transactions`, bảng bỏ ở bước thu gọn K2) |
| ref_id | BIGINT | | |
| created_at | DATETIME | NN | |
| quest_reward_ref | BIGINT | cột ảo | (V36) = `ref_id` với ba lý do nhiệm vụ, NULL với lý do khác. UQ `uq_points_quest_reward`(user_id, reason, quest_reward_ref): mỗi phần thưởng nhiệm vụ chỉ trả một lần |

---

## 4. Media

### `media` – Ảnh và video (lưu trên dịch vụ lưu trữ, DB chỉ giữ đường dẫn)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| owner_id | BIGINT | FK → users, NN | Người tải lên |
| blog_id | BIGINT | FK → blogs (ON DELETE SET NULL), NULL được | (V43) Bài viết hoặc câu hỏi chứa file. Thay `blog_media` |
| review_id | BIGINT | FK → reviews (ON DELETE SET NULL), NULL được | (V43) Review chứa file. Thay `review_media` |
| sort_order | SMALLINT | NN, mặc định 0 | (V43) Thứ tự trong bài hoặc review |
| link_count | TINYINT | cột ảo | (V43) Số nội dung chứa file; CHECK `ck_media_link` (≤ 1) |
| media_type | VARCHAR(10) | NN | `IMAGE`, `VIDEO` |
| storage_key | VARCHAR(500) | NN, UQ | Khóa file trên kho lưu trữ |
| mime_type | VARCHAR(50) | NN | image/jpeg, image/png, image/heic, video/mp4 |
| size_bytes | BIGINT | NN | ≤ 20 MB với ảnh |
| duration_sec | SMALLINT | | Video ≤ 30 giây |
| width, height | INT | | |
| scan_status | VARCHAR(20) | NN | `PROCESSING`, `PASSED`, `REJECTED` |
| created_at | DATETIME | NN | |
| deleted_at | DATETIME | | |

Từ V43 mỗi file thuộc nhiều nhất một bài hoặc một review (chỉ mục `idx_media_blog`(blog_id, sort_order),
`idx_media_review`(review_id, sort_order)). Ảnh bìa sự kiện, ảnh Cẩm nang và ảnh minh chứng tag không thuộc bài nào. Xóa
bài hoặc review thì dòng `media` vẫn còn, không thuộc gì và đã có `deleted_at`. Gắn một file đã thuộc nội dung khác bị
code từ chối (`linkMedia`).

---

## 5. Địa điểm và bản đồ

### `place_categories` – Danh mục địa điểm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | VARCHAR(20) | PK | `konbini`, `food`, `station`… |
| name_vi | VARCHAR(80) | NN | "Cửa hàng tiện lợi" |
| icon | VARCHAR(50) | NN | Tên icon |
| sort_order | INT | NN | |
| osm_tags | JSON | CHECK `ck_pcat_osm_tags`, NULL được | (V39) Thẻ OpenStreetMap `key=value` của danh mục (`["shop=convenience", …]`, mỗi thẻ 3–80 ký tự). Thẻ không có ở danh mục nào → danh mục `other`. Đọc bằng `JSON_TABLE`; một thẻ ở hai danh mục thì danh mục có `sort_order`, `id` nhỏ hơn thắng. Thay `category_osm_tags` |

### `category_osm_tags` – Ánh xạ thẻ OpenStreetMap sang danh mục (V4)
Thay bằng `place_categories.osm_tags` (V39). Bảng xóa ở bước thu gọn K5.

### `category_google_types` – Ánh xạ loại của Google sang danh mục
Đã xóa ở V35 (không còn code nào đọc từ V4).

### `places` – Địa điểm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| google_place_id | VARCHAR(255) | UQ, NULL được | Chỉ lưu `place_id` (không lưu dữ liệu Google lâu dài) |
| osm_id | VARCHAR(30) | UQ, NULL được | Phần tử OpenStreetMap: `N`/`W`/`R` + số, ví dụ `N772389775` (V4). Dữ liệu OSM được lưu (ODbL, ghi nguồn © OpenStreetMap) |
| name_vi | VARCHAR(160) | NN | Tên hiển thị tiếng Việt |
| name_ja | VARCHAR(160) | | Tên tiếng Nhật |
| name_en | VARCHAR(160) | | Tên tiếng Anh |
| category_id | VARCHAR(20) | FK → place_categories, NN | |
| area_id | BIGINT | FK → areas | |
| address | VARCHAR(255) | | |
| lat, lng | DECIMAL(9,6) | | Tọa độ (ghim thủ công bắt buộc có) |
| source | VARCHAR(20) | NN | `GOOGLE`, `OSM`, `TEAM`, `USER`, `MODERATOR` |
| status | VARCHAR(20) | NN | `PENDING`, `ACTIVE`, `REJECTED`, `REMOVED`, `MERGED` |
| is_closed | BOOLEAN | NN, mặc định false | Moderator xác nhận đã đóng cửa |
| closed_at | DATETIME | | |
| reject_reason | VARCHAR(255) | | Lý do từ chối ghim |
| removed_reason | VARCHAR(255) | | Lý do gỡ khỏi bản đồ |
| merged_into_id | BIGINT | FK → places | Địa điểm đích khi bị gộp |
| created_by | BIGINT | FK → users, NN | |
| reviewed_by | BIGINT | FK → users | Moderator duyệt, từ chối hoặc gỡ |
| reviewed_at | DATETIME | | |
| created_at, updated_at | DATETIME | NN | |

### `place_history` – Lịch sử thay đổi địa điểm (tab "Lịch sử")
Thay bằng các dòng `activity_logs` có `target_type` = `PLACE` và `history_detail` (V39, mục 12); các dòng này giữ mãi.
Bảng xóa ở bước thu gọn K5.

### `place_closed_reports` – Báo cáo "đã đóng cửa"
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| place_id | BIGINT | PK, FK → places | |
| user_id | BIGINT | PK, FK → users | Mỗi người báo cáo một lần |
| created_at | DATETIME | NN | Đủ 5 báo cáo thì vào hàng chờ của Moderator |
| resolved_at | DATETIME | | Moderator đã xử lý |

### `saved_places` – Địa điểm đã lưu
Thay bằng `interactions` kind `SAVE` + `place_id` (V42, mục 16). Bảng xóa ở bước thu gọn K8.

### `place_merges` – Lịch sử gộp địa điểm trùng (không hoàn tác)
Thay bằng hai dòng `PLACE_MERGED` của `activity_logs`, một dòng cho mỗi địa điểm (V39). Bảng xóa ở bước thu gọn K5.

### `duplicate_dismissals` – Cặp "không phải trùng lặp"
Thay bằng hai dòng `PLACE_DUPLICATE_DISMISSED` của `activity_logs`, mỗi dòng có `otherPlaceId` trong `history_detail`
(V39). Đánh dấu lần hai cùng một cặp → 409 "Cặp này đã được đánh dấu không trùng.". Bảng xóa ở bước thu gọn K5.

---

## 6. Review

### `reviews` – Review địa điểm hoặc sự kiện
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| author_id | BIGINT | FK → users, NN | |
| place_id | BIGINT | FK → places | Một trong hai: place_id hoặc event_id |
| event_id | BIGINT | FK → events | |
| event_year | SMALLINT | | Năm tổ chức (review sự kiện) |
| rating | SMALLINT | NN, CHECK 1–5 | Số sao |
| content | VARCHAR(2000) | NN | |
| status | VARCHAR(20) | NN | `PROCESSING`, `PUBLISHED`, `REJECTED`, `HIDDEN`, `REMOVED` |
| is_edited | BOOLEAN | NN, mặc định false | Hiện "đã sửa" |
| removed_reason | VARCHAR(255) | | |
| like_count | INT | NN, mặc định 0 | > 10 → "Hữu ích" |
| created_at, updated_at | DATETIME | NN | |
| | | CHECK (place_id hoặc event_id, đúng một) | |
| removed_at, purge_at | DATETIME | | Thời điểm gỡ; purge_at = removed_at + 30 ngày, giữ để khiếu nại rồi xóa hẳn (áp dụng cả cho `blogs`, `comments`) |
| | | UQ(author_id, place_id), UQ(author_id, event_id, event_year) | Mỗi người một review cho một địa điểm, một review cho mỗi năm của sự kiện |

### `review_media` – Ảnh và video của review (tối đa 5 ảnh, 1 video)
Thay bằng `media.review_id` / `media.sort_order` (V43). Bảng xóa ở bước thu gọn K9.

### `review_likes` – Lượt thích review
Thay bằng `interactions` kind `LIKE` + `review_id` (V42); `reviews.like_count` vẫn là số đếm. Bảng xóa ở bước thu gọn K8.

---

## 7. Sự kiện

### `events` – Lễ hội, sự kiện (Moderator đăng)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| title | VARCHAR(160) | NN | |
| cover_media_id | BIGINT | FK → media | Ảnh bìa |
| start_date | DATE | NN | |
| end_date | DATE | NN, CHECK ≥ start_date | |
| location_name | VARCHAR(160) | NN | "Công viên Yanaka" |
| lat, lng | DECIMAL(9,6) | | NULL = chỉ hiện trong danh sách, không có ghim |
| cost_note | VARCHAR(120) | | "Miễn phí" |
| tip | VARCHAR(500) | | Mẹo từ Moderator |
| created_by | BIGINT | FK → users, NN | |
| created_at, updated_at | DATETIME | NN | |
| deleted_at | DATETIME | | Xóa sự kiện (review đi kèm cũng bị gỡ) |

> Album sự kiện = ảnh của các review sự kiện (`reviews.event_id` + `media.review_id`), không cần bảng riêng.

---

## 8. Blog

### `blog_topics` – Chủ đề bài viết (Moderator quản lý)
Thay bằng `catalog_items` scope `BLOG_TOPIC` (V41, giữ nguyên id; mục 16). Bảng xóa ở bước thu gọn K7.

### `blogs` – Bài viết và câu hỏi
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| author_id | BIGINT | FK → users, NN | |
| blog_type | VARCHAR(10) | NN | `POST`, `QA` |
| title | VARCHAR(200) | NN | |
| content | MEDIUMTEXT | NN | |
| status | VARCHAR(20) | NN | `PROCESSING`, `PUBLISHED`, `REJECTED`, `HIDDEN`, `REMOVED` |
| is_pinned | BOOLEAN | NN, mặc định false | Moderator ghim lên đầu |
| best_comment_id | BIGINT | FK → comments | Câu trả lời hay nhất (Q&A, +5 điểm) |
| is_edited | BOOLEAN | NN, mặc định false | |
| removed_reason | VARCHAR(255) | | |
| like_count | INT | NN, mặc định 0 | Cache |
| comment_count | INT | NN, mặc định 0 | Cache |
| created_at, updated_at | DATETIME | NN | |

### `blog_topic_links` – Bài viết ↔ chủ đề (1–3 chủ đề)
Thay bằng `content_links` (`blog_id` + `topic_id`, V41, mục 16). Bảng xóa ở bước thu gọn K7.

### `blog_place_links` – Bài viết ↔ địa điểm (tối đa 5)
Thay bằng `content_links` (`blog_id` + `place_id`, V41). Bảng xóa ở bước thu gọn K7.

### `blog_media` – Ảnh và video của bài viết
Thay bằng `media.blog_id` / `media.sort_order` (V43). Bảng xóa ở bước thu gọn K9.

### `blog_likes`, `saved_blogs` – Thích và lưu bài viết
Thay bằng `interactions` kind `LIKE` / `SAVE` + `blog_id` (V42); `blogs.like_count` vẫn là số đếm. Bảng xóa ở bước thu gọn
K8.

### `user_interest_topics` – Chủ đề quan tâm do thành viên tự chọn (V21)
Thay bằng `interactions` kind `INTEREST` + `topic_id` (→ `catalog_items`, V42; quy tắc ở mục 16). V42 không chép lựa chọn
trên chủ đề blog chưa có trong `catalog_items` (thành viên chọn lại). Bảng xóa ở bước thu gọn K8.

### `comments` – Bình luận, câu trả lời và trả lời bình luận
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| blog_id | BIGINT | FK → blogs, NN | |
| author_id | BIGINT | FK → users, NN | |
| parent_id | BIGINT | FK → comments | Khác NULL = trả lời một bình luận |
| content | VARCHAR(2000) | NN | |
| status | VARCHAR(20) | NN | `PROCESSING`, `PUBLISHED`, `REJECTED`, `HIDDEN`, `REMOVED` |
| is_edited | BOOLEAN | NN, mặc định false | |
| like_count | INT | NN, mặc định 0 | |
| created_at, updated_at | DATETIME | NN | |

### `comment_likes` – Thích bình luận
Thay bằng `interactions` kind `LIKE` + `comment_id` (V42). Bảng xóa ở bước thu gọn K8.

### `blog_ratings`, `comment_ratings` – "Đánh giá từ cộng đồng" (V31)
**Từ V42 thay bằng `interactions` kind `RATING`** (`value` = số sao 1–5, `updated_at` đổi khi chấm lại; mục 16); quy tắc
bên dưới giữ nguyên. Bảng xóa ở bước thu gọn K8.

Thành viên chấm 1–5 sao cho bài viết (`blog_ratings`) và cho bình luận, câu trả lời, phản hồi (`comment_ratings`) của người
khác; mỗi người một lượt cho mỗi nội dung, chấm lại là sửa dòng, "Bỏ đánh giá" là xóa dòng. **Câu hỏi không được chấm**
(quyết định 10/12/2026). Điểm trung bình không lưu: tính khi đọc, chỉ đếm người chấm đang ACTIVE (tài khoản bị khóa: dòng
giữ nguyên nhưng không tính). "Xóa tài khoản" xóa các dòng của tài khoản; xóa bài hoặc bình luận thì xóa theo (CASCADE).
Ứng dụng còn chặn tài khoản cùng hộp thư với tác giả, và chỉ cho một tài khoản của mỗi hộp thư chấm một nội dung.
Chú thích trong file V31 còn ghi "Đánh giá độ tin cậy", việc chấm câu hỏi và khoảng 1–20: đó là bản 09/12. File đã áp lên
database chung nên **giữ nguyên**, quy tắc hiện hành ở `docs/contribution/danh-gia-bai-viet-va-binh-luan.md` mục 5.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| blog_id / comment_id | BIGINT | PK, FK → blogs / comments (xóa theo) | Nội dung được chấm |
| user_id | BIGINT | PK, FK → users (xóa theo), có index | Người chấm |
| stars | TINYINT | NN, CHECK 1–5 | |
| created_at, updated_at | DATETIME | NN, mặc định lúc ghi | `updated_at` đổi khi chấm lại |

### `featured_snapshots` – Kết quả xếp hạng Bài nổi bật (hệ thống tự tính)
Không còn dùng từ V35: "Bài nổi bật" được tính khi đọc (`FeaturedPostService`; tuần = 7 ngày qua, không có thì tháng = 30
ngày qua; điểm = lượt thích + 2 × bình luận của người khác + điểm ưu tiên theo hạng, tối thiểu `featured_min_score`, mỗi
tác giả một bài, top `featured_top_n`). Bảng xóa ở bước thu gọn K1.

---

## 9. Học tiếng Nhật (có thể bỏ hoặc thu gọn)

### `learning_topics` – Chủ đề học
Thay bằng `catalog_items` scope `LEARNING_TOPIC` (`code` = id cũ như `pay`, `order`, `train`; V41). Bảng xóa ở bước thu
gọn K7.

### `phrases` – Mẫu câu và từ vựng (gắn với danh mục địa điểm)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| category_id | VARCHAR(20) | FK → place_categories, NN | |
| kind | VARCHAR(10) | NN | `PHRASE`, `VOCAB` |
| japanese | VARCHAR(200) | NN | 袋はいりません。 |
| romaji | VARCHAR(200) | NN | |
| meaning_vi | VARCHAR(300) | NN | |
| created_by | BIGINT | FK → users, NN | Biên tập viên nội dung tiếng Nhật |
| created_at, updated_at | DATETIME | NN | |
| deleted_at | DATETIME | | |

### `phrase_topic_links` – Mẫu câu ↔ chủ đề học
Thay bằng `content_links` (`phrase_id` + `topic_id`, V41). Bảng xóa ở bước thu gọn K7.

### `user_phrase_marks` – Kết quả lật thẻ của người dùng
Thay bằng `interactions` kind `CARD` + `phrase_id` (V42): `value` 1 = "Đã thuộc", 0 = "Chưa thuộc", NULL = chưa đánh dấu
(sau "Bỏ đánh dấu"), `answered_at` = lần trả lời gần nhất. Bảng xóa ở bước thu gọn K8.

### Nhiệm vụ hằng ngày (V25, V36)
Mỗi ngày (0:00 giờ Nhật) thành viên có nhiệm vụ học nhỏ (từ 30/11/2026: "Ôn 10 thẻ ghi nhớ" và "Nghe 3 câu tiếng Nhật").
Từ V36 (khối K2) xong nhiệm vụ được cộng thẳng **điểm hạng** qua `point_transactions`: +1 mỗi nhiệm vụ (`QUEST_DONE`), +1
khi xong cả ngày (`QUEST_DAY_DONE`), +3 mỗi ngày thứ 7, 14… liên tiếp (`QUEST_STREAK`); cả ba cộng với điểm đổi xu của tháng
(`COIN_EXCHANGE` cũ) tối đa 10 điểm một tháng giờ Nhật. Các con số nằm trong cấu hình `app.quests.*`. Xu (V25) bị bỏ,
không đổi sang điểm; `/api/me/coins` trả 404.

#### `daily_phrases` – Câu tiếng Nhật của từng ngày
Không còn dùng từ V35: "Câu tiếng Nhật hôm nay" được tính khi đọc (`PhraseOfDayService`) từ các mẫu câu PHRASE đã có lúc
0:00 giờ Nhật, theo thứ tự id. Bảng xóa ở bước thu gọn K1.

#### `user_daily_quests` – Nhiệm vụ của một thành viên trong một ngày
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users | |
| quest_date | DATE | NN | Ngày giờ Nhật |
| code | VARCHAR(30) | NN | `FLASH_REVIEW`, `LISTEN_PHRASES` (ngày mới từ 30/11/2026); `LEARN_NEW`, `REVIEW_LEARNING`, `TOPIC`, `PHRASE_OF_DAY` (ngày cũ, API thử) |
| sort_order | TINYINT | NN | Nhiệm vụ cố định trước |
| params | JSON | | Mã chủ đề, `phraseId`, `phraseIds` (bộ thẻ / câu nghe chọn khi sinh ngày), `reason`… |
| title | VARCHAR(160) | NN | Tiêu đề hiện trong ngày |
| target | INT | NN, CHECK ≥ 1 | |
| progress | INT | NN, CHECK 0 ≤ progress ≤ target | |
| points | INT | NN, mặc định 0, CHECK `ck_udq_points` ≥ 0 | (V36) Điểm hạng thực nhận (có thể 0 khi tháng đã đủ 10 điểm) |
| counted_phrase_ids | JSON | CHECK `ck_udq_counted_ids`, NULL được | (V36) Các mục đã được đếm cho nhiệm vụ, mỗi mục một lần: mảng id mẫu câu khác nhau, ≥ 1; NULL = chưa đếm mục nào. Thay `user_quest_items` |
| coins | INT | NN, mặc định 0 | Không còn dùng từ V36; bỏ ở bước thu gọn K2 |
| completed_at | DATETIME | | |
| created_at | DATETIME | NN | |

Khóa duy nhất `(user_id, quest_date, code)`: sinh một lần trong ngày, không đổi. Mục được thêm vào `counted_phrase_ids`
sau khi đã khóa dòng `users` của thành viên.

#### `user_quest_items` – Mục đã được đếm cho một nhiệm vụ
Thay bằng `user_daily_quests.counted_phrase_ids` (V36). Bảng xóa ở bước thu gọn K2.

#### `user_quest_days` – Ngày đã xong mọi nhiệm vụ
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users | |
| quest_date | DATE | NN, UQ cùng user_id | |
| all_done_at | DATETIME | | |
| streak | INT | | Số ngày xong liên tiếp tính đến ngày này (chuỗi dài nhất = MAX) |
| created_at | DATETIME | NN | |

#### `phrase_answer_log` – Nhật ký lật thẻ
Thay bằng `interactions.answered_at` (kind `CARD`, V42): chỉ giữ lần trả lời gần nhất của mỗi thẻ. Hai câu trả lời cách
nhau dưới 1,5 giây thì câu sau không được đếm cho nhiệm vụ. Bảng xóa ở bước thu gọn K8.

#### `coin_transactions` – Lịch sử cộng/trừ xu
Không còn dùng từ V36 (xu bị bỏ, không đổi sang điểm). Bảng xóa ở bước thu gọn K2.

Mỗi phần thưởng nhiệm vụ chỉ được trả một lần: code kiểm dòng điểm đã có sau khi khóa dòng `users`, và UQ
`uq_points_quest_reward` của `point_transactions` chặn dòng thứ hai. "Xóa tài khoản" đặt `users.points` về 0, xóa nhiệm
vụ và ngày xong, xóa giờ trả lời thẻ (`interactions.answered_at`; thẻ chưa đánh dấu thì xóa cả dòng `CARD`); lịch sử
điểm giữ lại.

---

## 10. Kiểm duyệt và báo cáo

### `reason_options` – Danh sách lý do có sẵn
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| scope | VARCHAR(20) | NN | `REPORT` (Lừa đảo, Sai sự thật…), `ACADEMIC_REPORT` (Sai tiếng Nhật…), `PIN_REJECT`, `PLACE_REMOVE` |
| label | VARCHAR(120) | NN | |
| sort_order | INT | NN | |
| is_active | BOOLEAN | NN, mặc định true | |

### `banned_keywords` – Từ khóa cấm (Admin cấu hình)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| keyword | VARCHAR(100) | NN, UQ | "visa nhanh", "việc nhẹ lương cao" |
| created_by | BIGINT | FK → users | NULL với từ khóa có sẵn khi khởi tạo |
| created_at | DATETIME | NN | |

V5 thêm sẵn khoảng 90 cụm từ mời chào mại dâm và cờ bạc ("kèo nhà cái", "game bài đổi thưởng", "fb88", "nhận bao nuôi",
"sugar daddy", "パパ活", "オンラインカジノ"…). V6 thêm các từ chung chung ("mại dâm", "cờ bạc", "cá cược", "nhà cái",
"casino", "pachinko", 賭博, 風俗…): bài, câu hỏi, bình luận và tên hiển thị có các từ này đều không đăng được. Admin xóa
hoặc thêm như từ khóa khác.

### `moderation_scans` – Kết quả kiểm duyệt tự động
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| target_type | VARCHAR(20) | NN | `REVIEW`, `BLOG`, `COMMENT`, `MEDIA` |
| target_id | BIGINT | NN | |
| engine | VARCHAR(20) | NN | `KEYWORD`, `OPENAI` |
| result | VARCHAR(10) | NN | `PASS`, `FLAG`, `ERROR` |
| detail | JSON | | Từ khóa trúng, nhãn vi phạm, điểm |
| created_at | DATETIME | NN | |

### `report_cases` – Hồ sơ báo cáo (một nội dung = một hồ sơ, gom nhiều lượt báo cáo)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| target_type | VARCHAR(20) | NN | `REVIEW`, `BLOG`, `COMMENT`, `PHRASE`, `MESSAGE` (tin nhắn riêng, từ V14; tin mã hóa kèm `reports.evidence_*`, V38) |
| target_id | BIGINT | NN | |
| handler_role | VARCHAR(20) | NN | `MODERATOR` hoặc `ACADEMIC_MANAGER` |
| report_count | INT | NN, mặc định 0 | |
| priority | VARCHAR(10) | NN | `NORMAL` (1–5), `URGENT` (> 5, nội dung tự ẩn) |
| status | VARCHAR(20) | NN | `OPEN`, `RESOLVED` |
| decision | VARCHAR(20) | | `KEEP`, `REMOVE`, `CORRECTED` |
| decision_note | VARCHAR(500) | | |
| handled_by | BIGINT | FK → users | |
| handled_at | DATETIME | | |
| created_at | DATETIME | NN | |
| open_flag | TINYINT | cột tự sinh | = 1 khi `OPEN`, NULL khi đã xử lý. MySQL không có partial index nên dùng UQ(target_type, target_id, open_flag) để mỗi nội dung chỉ có một hồ sơ đang mở |

### `reports` – Từng lượt báo cáo
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| case_id | BIGINT | FK → report_cases, NN | |
| reporter_id | BIGINT | FK → users, NN | |
| reason_id | BIGINT | FK → reason_options, NN | |
| note | VARCHAR(500) | | |
| is_false | BOOLEAN | | Moderator kết luận báo cáo sai → tăng `false_report_count` |
| evidence_message_id | BIGINT | FK → chat_messages (ON DELETE SET NULL) | (V38) Tin nhắn mã hóa bị báo cáo. Thay `chat_report_evidence` |
| evidence_plaintext | MEDIUMTEXT | | (V38) Nội dung đã giải mã người báo cáo gửi (server kiểm với `franking_tag` trước khi lưu), cho Moderator xem |
| created_at | DATETIME | NN | |
| | | UQ(case_id, reporter_id) | |

Nếu sau này có việc xóa cứng tin nhắn, phải chạy thêm `UPDATE reports SET evidence_plaintext = NULL WHERE
evidence_message_id IS NULL AND evidence_plaintext IS NOT NULL`, để không còn nội dung của tin đã xóa.

### `appeals` – Khiếu nại nội dung bị gỡ
Đã xóa ở V35 (không dùng: không có khiếu nại, quyết định của nhóm).

---

## 11. Cẩm nang

### `guide_stages` – Giai đoạn
Thay bằng `catalog_items` scope `GUIDE_STAGE` (`code` `PRE`, `ARR`, `LEAVE`, `HOME`; V41). Bảng xóa ở bước thu gọn K7.

### `guide_items` – Mục trong cẩm nang
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| stage_code | VARCHAR(10) | NN, CHECK `ck_gitem_stage` | `PRE`, `ARR`, `LEAVE`, `HOME` (V41; khóa ngoại tới `guide_stages` bỏ ở bước thu gọn K7) |
| topic_id | BIGINT | FK → catalog_items (`GUIDE_TOPIC`) | (V41) Chủ đề Cẩm nang, thay cột `topic_code` (cột cũ còn tới bước thu gọn K7, code chép theo qua `OldTopicCodeMirror`) |
| title | VARCHAR(255) | NN | |
| due_note | VARCHAR(80) | | "Trong 14 ngày" |
| place_id | BIGINT | FK → places | Địa điểm liên quan |
| blog_id | BIGINT | FK → blogs | Bài viết liên quan |
| sort_order | INT | NN | |
| created_by, updated_by | BIGINT | FK → users | |
| created_at, updated_at | DATETIME | NN | |

### `user_guide_progress` – Người dùng đánh dấu đã làm
Thay bằng `interactions` kind `DONE` + `guide_id` (V42); việc đã tick của danh sách chuẩn bị (`guide_preparation_progress`)
là `DONE` + `guide_task_id`. Quy tắc giữ nguyên: cẩm nang có danh sách chuẩn bị chỉ xong khi mọi việc đã tick. Bảng xóa ở
bước thu gọn K8.

### `saved_guides` – Cẩm nang đã lưu (V20)
Thay bằng `interactions` kind `SAVE` + `guide_id` (V42; chỉ hiện cẩm nang đang công khai và chưa xóa, như trước). Bảng xóa
ở bước thu gọn K8.

### `saved_phrases` – Mẫu câu, từ vựng đã lưu (V22)
Thay bằng `interactions` kind `SAVE` + `phrase_id` (V42; chỉ hiện mục chưa bị xóa mềm, như trước). Bảng xóa ở bước thu
gọn K8.

---

## 12. Thông báo và hệ thống

### `notifications` – Thông báo trong app
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | Người nhận |
| type | VARCHAR(30) | NN | `CONTENT_REMOVED`, `TAG_APPROVED`, `PIN_REJECTED`, `NEW_COMMENT`, `BEST_ANSWER`, `APPEAL_RESULT`… |
| content | VARCHAR(500) | NN | |
| ref_type | VARCHAR(20) | | |
| ref_id | BIGINT | | Bấm vào để mở / khiếu nại |
| is_read | BOOLEAN | NN, mặc định false | |
| created_at | DATETIME | NN | |

### `system_settings` – Cấu hình hệ thống (Admin chỉnh)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| setting_key | VARCHAR(50) | PK | `report_hide_threshold`=5, `false_report_max`=5, `mute_days`=7, `proof_keep_days`=14, `new_account_days`=7, `posts_per_day`=3, `pins_per_day`=2, `videos_per_day`=1, `closed_report_threshold`=5, `removed_keep_days`=30, `log_keep_days`=90, `max_moderators`=3, `password_min_length`=8, `lock_attempts`=5, `lock_minutes`=30, `verify_token_hours`=24, `reset_token_minutes`=30, `featured_top_n`=3, `featured_min_score`=10, `duplicate_warn_radius_m`=200, `merge_suggest_radius_m`=50, `rating_min_count`=3 (V31; số lượt đánh giá tối thiểu để hiện điểm trung bình, Admin đổi trong 3–20), `work_warn_minutes`=1440 (V32; Sổ làm thêm nhắc "sắp đạt giới hạn" khi tổng giờ của 7 ngày đạt từ số phút này, Admin đổi trong 60–1.679) |
| setting_value | VARCHAR(255) | NN | (`key` và `value` là từ khóa của MySQL nên phải đổi tên) |
| updated_by | BIGINT | FK → users | |
| updated_at | DATETIME | NN | |

### `activity_logs` – Nhật ký hệ thống
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| actor_id | BIGINT | FK → users | NULL = hệ thống tự làm |
| action | VARCHAR(50) | NN | `REVIEW_REMOVED`, `PIN_APPROVED`, `PLACE_MERGED`, `ROLE_CHANGED`… |
| target_type | VARCHAR(20) | | |
| target_id | BIGINT | | |
| old_value, new_value | JSON | | Trạng thái trước và sau khi thay đổi |
| history_detail | JSON | CHECK `ck_log_history` | (V39) Chi tiết của tab "Lịch sử" địa điểm; chỉ có ở dòng `target_type` = `PLACE` có `target_id` |
| description | VARCHAR(1000) | | Mô tả dễ đọc |
| created_at | DATETIME | NN | |
| | | INDEX `idx_logs_action`(action, created_at) | (V39) |

Từ V39 lịch sử địa điểm nằm ở đây, thay `place_history`, `place_merges`, `duplicate_dismissals` (ghi qua
`ActivityLogService.recordPlaceEvent`). Mã hành động và chữ hiện ở tab "Lịch sử": `PIN_CREATED`, `PLACE_CREATED` →
CREATED; `PIN_APPROVED` → APPROVED (`history_detail.via` = `AUTO` hoặc `TOP_RANK` khi ghim được duyệt tự động);
`PIN_REJECTED` → REJECTED; `PIN_MERGED`, `PLACE_MERGED` → MERGED (gộp ghi hai dòng, một cho mỗi địa điểm);
`PLACE_UPDATED` → EDITED; `PLACE_REMOVED` → REMOVED; `PLACE_RESTORED` → RESTORED; `PLACE_CLOSED` → CLOSED;
`PLACE_REOPENED` → REOPENED; `PLACE_REPORTS_RESOLVED`, `PLACE_REPORTS_DISMISSED` → REPORTS_HANDLED;
`PLACE_DUPLICATE_DISMISSED` → NOT_DUPLICATE (hai dòng, mỗi dòng có `otherPlaceId`). Địa điểm OpenStreetMap một bài viết
thêm vào: `PLACE_CREATED` với `{source: OSM, via: BLOG}`. Ghim của thành viên làm các dòng có người làm vai trò USER; trang
nhật ký Admin lọc theo vai trò (`role` = STAFF, ADMIN, MODERATOR, ACADEMIC_MANAGER, USER). Việc dọn nhật ký cũ
(`log_keep_days`) **giữ mãi** các dòng target `PLACE`.

### `api_usage` – Lượt dùng dịch vụ ngoài (hạn mức trên dashboard Admin)
Thay bằng các dòng của máy chủ trong `usage_counters` (V40, ngay dưới). Bảng xóa ở bước thu gọn K6.

### `usage_counters` – Bộ đếm trong ngày (giờ Nhật, V40)
Một dòng = một bộ đếm của một chủ trong một ngày giờ Nhật. Thay `user_daily_usage`, `assistant_daily_usage` và `api_usage`
(xóa ở bước thu gọn K6). Code đọc và ghi qua `common/usage/UsageCounters`.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| usage_date | DATE | PK | Ngày giờ Nhật |
| owner_key | BIGINT | PK, CHECK `ck_ucnt_owner` | = IFNULL(user_id, 0); 0 = cả máy chủ |
| user_id | BIGINT | FK → users (xóa theo), NULL được | NULL = bộ đếm của cả máy chủ |
| counter | VARCHAR(40) | PK | Tên bộ đếm (bên dưới) |
| amount | INT | NN, mặc định 0, CHECK `ck_ucnt_amount` ≥ 0 | |
| | | INDEX `idx_ucnt_user`(user_id, counter, usage_date) | |

- Bộ đếm của thành viên (CHECK `ck_ucnt_member_counter`: phải có `user_id`, bộ đếm khác thì không): `DAY` (dòng khóa của
  ngày, `amount` luôn 0), `POSTS` (bài viết + review của tài khoản mới), `PINS`, `VIDEOS`, `ASSISTANT_QUESTIONS`,
  `ASSISTANT_DOCUMENTS`.
- Bộ đếm của máy chủ (`user_id` NULL): tên dịch vụ ngoài, ví dụ `GEMINI_GENERATE`, `GEMINI_FILE_UPLOAD`, `GEMINI_EMBED`,
  `OSM_PHOTON_SEARCH`, `OSM_NOMINATIM_LOOKUP`, `GSI_REVERSE_GEOCODE` (hạn mức trên dashboard Admin).
- Mọi luồng có giới hạn trong ngày (bài viết, review, ghim, bình luận, tin nhắn, tệp và khóa chat) khóa dòng `DAY` của
  thành viên trước, rồi mới đọc hoặc đổi bộ đếm của mình. Trợ lý không bao giờ khóa `DAY`: thứ tự khóa là users → bộ đếm
  `ASSISTANT_*` của mình → cuộc trò chuyện.
- Bộ đếm Trợ lý bị xóa sau 60 ngày, các bộ đếm khác giữ lại. "Xóa tài khoản" chỉ xóa bộ đếm Trợ lý.

---

## 13. Tin nhắn (V14, V15, V44)

Nhắn tin riêng một-một giữa các thành viên (vai trò USER, đang hoạt động). Người lạ nhắn trước thì tin đến dưới dạng
**lời mời**: người được hỏi chấp nhận, trả lời (cũng là chấp nhận), từ chối hoặc chặn; trước đó người nhắn chỉ gửi được
3 tin. Lời mời không mã hóa, chỉ gửi chữ và qua cùng bộ lọc với bình luận (từ khóa cấm, BR-22 về link và số điện thoại).
Khi cả hai đã chấp nhận và cả hai đã bật mã hóa (V15), cuộc trò chuyện **mã hóa đầu cuối**: server chỉ lưu bản mã hóa
(`ciphertext`), không đọc và không lọc được nội dung; ảnh, video, ghi âm chỉ gửi được khi đó. Tin nhắn của tài khoản bị
khóa hoặc đã xóa bị ẩn với người kia (không xóa), mở khóa thì hiện lại.

### `chat_conversations` – Cuộc trò chuyện (mỗi cặp thành viên một cuộc)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_low_id | BIGINT | FK → users, NN | Người có id nhỏ hơn trong cặp |
| user_high_id | BIGINT | FK → users, NN | Người có id lớn hơn; CHECK user_low_id < user_high_id |
| started_by | BIGINT | FK → users, NN | Người nhắn trước (đếm giới hạn cuộc trò chuyện mới mỗi ngày) |
| created_at | DATETIME | NN | |
| low_state, high_state | VARCHAR(10) | NN, CHECK `ck_chat_low_state` / `ck_chat_high_state` | (V44) Phía của `user_low_id` / `user_high_id`: `REQUEST` (người kia nhắn trước, chưa trả lời), `ACCEPTED`, `DECLINED` (đã từ chối: không còn trong danh sách, người kia không gửi thêm được cho tới khi người này nhắn lại). Mặc định: người bắt đầu `ACCEPTED`, người kia `REQUEST` |
| low_last_read_id, high_last_read_id | BIGINT | NN, mặc định 0 | (V44) Tin mới nhất đã đọc ("Đã xem" chỉ hiện cho người kia khi phía đó `ACCEPTED`) |
| low_cleared_id, high_cleared_id | BIGINT | NN, mặc định 0 | (V44) "Xóa cuộc trò chuyện": tin có id ≤ giá trị này không còn hiện với người này (người kia vẫn giữ) |
| low_notified_up_to_id, high_notified_up_to_id | BIGINT | NN, mặc định 0 | (V44) Tin mới nhất đã báo qua email |
| low_emailed_at, high_emailed_at | DATETIME | | (V44) Lần cuối gửi email về cuộc trò chuyện này (cách nhau ít nhất 6 giờ) |
| low_pushed_at, high_pushed_at | DATETIME(3) | | (V44) Lần cuối gửi thông báo đẩy (cách nhau ít nhất 30 giây) |
| low_updated_at, high_updated_at | DATETIME | NN, mặc định lúc ghi | (V44) Lần cuối phía đó đổi |
| | | UQ(user_low_id, user_high_id) | Hai người nhắn trước cùng lúc vẫn chỉ có một cuộc |
| | | INDEX `idx_chat_low_state`(user_low_id, low_state), `idx_chat_high_state`(user_high_id, high_state) | (V44) |

Mỗi cuộc trò chuyện có đúng hai người, nên phía của từng người là một cặp cột `low_*` / `high_*` (V44, thay
`chat_members`). Code đọc "phía của tôi" bằng `UNION ALL` hai nhánh, mỗi nhánh dùng chỉ mục của phía đó
(`feature/chat/ChatSides`). Đánh dấu đã đọc và giãn cách e-mail/push ghi vào dòng cuộc trò chuyện.

### `chat_members` – Phía của từng người trong cuộc trò chuyện
Thay bằng các cột `low_*` / `high_*` của `chat_conversations` (V44). Bảng xóa ở bước thu gọn K10.

### `chat_messages` – Tin nhắn
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| conversation_id | BIGINT | FK → chat_conversations, NN | |
| sender_id | BIGINT | FK → users, NN | |
| content | VARCHAR(2000) | | Tin chưa mã hóa, đã bỏ khoảng trắng đầu/cuối; NULL khi mã hóa hoặc đã thu hồi quá 30 ngày |
| ciphertext | MEDIUMTEXT | | (V15) Bản mã hóa AES-GCM (base64) của tin mã hóa đầu cuối |
| iv | VARCHAR(32) | | (V15) |
| sender_key_id, recipient_key_id | BIGINT | FK → chat_keys | (V15) Hai khóa đã dùng để mã hóa |
| franking_tag | CHAR(64) | | (V15) HMAC để người nhận chứng minh nội dung khi báo cáo |
| reply_to_id | BIGINT | FK → chat_messages | (V15) Tin được trả lời trích dẫn |
| edited_at, recalled_at | DATETIME | | (V15) Sửa (trong 15 phút), thu hồi |
| changed_at | DATETIME(3) | | (V15) Lần sửa, thu hồi, thả cảm xúc gần nhất (trang hỏi các thay đổi này) |
| edits | JSON | CHECK `ck_chat_message_edits` | (V44) Các bản trước của tin đã sửa, cũ trước: mỗi phần tử có đủ năm khóa `content` (≤ 2000), `ciphertext`, `iv` (≤ 32), `frankingTag` (≤ 64) (bốn khóa này NULL được: tin thường có `content`, tin mã hóa có ba khóa sau) và `replacedAt` ("yyyy-mm-ddThh:mm:ssZ", UTC). Thay `chat_message_edits` |
| reactions | JSON | CHECK `ck_chat_message_reactions` | (V44) Cảm xúc `{"<id thành viên>": "<emoji>"}` (👍 ❤️ 😂 😮 😢 🙏, mỗi người một). Thay `chat_reactions` |
| created_at | DATETIME | NN | Đếm giới hạn 30 tin/phút |
| | | INDEX(conversation_id, id), INDEX(sender_id, created_at), CHECK content hoặc ciphertext hoặc recalled_at | |

### `chat_keys` – Khóa mã hóa của thành viên (V15)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | Khóa hiện tại = dòng mới nhất chưa `revoked_at` |
| public_key | VARCHAR(120) | NN | Khóa công khai ECDH P-256 (base64, 65 byte) |
| wrapped_private_key, wrap_salt, wrap_iv, wrap_iterations | | NN | Khóa riêng đã được mã hóa bằng "mật khẩu khôi phục" (PBKDF2), server không mở được |
| created_at, revoked_at | DATETIME | | Khóa mới thu hồi khóa cũ; xóa tài khoản cũng thu hồi |

### `chat_message_edits`, `chat_reactions`, `chat_files`, `chat_report_evidence` (V15)
- `chat_message_edits`: thay bằng `chat_messages.edits` (V44; vẫn giữ cho báo cáo, xóa cùng nội dung 30 ngày sau khi thu
  hồi). Bảng xóa ở bước thu gọn K10.
- `chat_reactions`: thay bằng `chat_messages.reactions` (V44; tin đã thu hồi không giữ cảm xúc). Bảng xóa ở bước thu gọn
  K10.
- `chat_files`: ảnh, video, ghi âm đã mã hóa trên trình duyệt; `kind` IMAGE/VIDEO/AUDIO, `storage_key` dạng
  `chat/yyyy/MM/uuid.bin`, `message_id` gắn khi gửi tin (tệp không gắn sau 24 giờ bị xóa), `deleted_at` khi thu hồi.
  Không nằm trong `media`, không quét, không công khai.
- `chat_report_evidence`: thay bằng `reports.evidence_message_id` / `evidence_plaintext` (V38, mục 10). Bảng xóa ở bước thu
  gọn K4.

### `chat_notify_settings`, `push_subscriptions`, `web_push_keys` (V15)
- `chat_notify_settings`: thay bằng `users.chat_email_enabled` / `chat_push_enabled` (V37, mặc định bật). Bảng xóa ở bước
  thu gọn K3.
- `push_subscriptions`: mỗi trình duyệt bật thông báo đẩy một dòng (`endpoint`, `endpoint_hash` UQ, `p256dh`, `auth`,
  `failure_count`); chỉ nhận địa chỉ của các dịch vụ push đã biết. "Xóa tài khoản" xóa các dòng của tài khoản.
- `web_push_keys`: không còn là nguồn chính từ V35. Cặp khóa VAPID lấy từ biến môi trường `VAPID_PUBLIC_KEY` /
  `VAPID_PRIVATE_KEY` (`WebPushKeyStore`, không bao giờ tự tạo); trong lúc chuyển, khi hai biến trống, app còn đọc dòng cũ
  (chỉ đọc). Không được đổi cặp khóa. Bảng xóa ở bước thu gọn K1.

### `chat_blocks` – Chặn
Thay bằng `interactions` kind `BLOCK` (`user_id` = người chặn, `member_id` = người bị chặn; V42). Bảng xóa ở bước thu gọn
K8.

## 14. Trợ lý Senpai và Khẩn cấp (V30, V29)

Trợ lý chỉ trả lời từ kho tri thức đã kiểm duyệt (Cẩm nang, FAQ, tài liệu Moderator viết từ nguồn chính thức), không
bao giờ từ bài viết cộng đồng. Thiết kế đầy đủ: `docs/assistant/assistant-design.md`. Chỉ mục tìm kiếm (Lucene) nằm
trong bộ nhớ của server và được dựng lại từ `kb_chunks`.

### `kb_documents` – Tài liệu của kho tri thức
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| source_type | VARCHAR(10) | NN, CHECK | `GUIDE` (chép từ Cẩm nang), `FAQ` (chép từ FAQ), `MANUAL` (Moderator viết) |
| source_id | BIGINT | CHECK | `guide_items.id` / `faq_entries.id`; NULL đúng khi MANUAL. UQ(source_type, source_id) |
| title | VARCHAR(300) | NN | |
| link | VARCHAR(500) | | Trang trong Senpai ơi (`/guides/{id}`, `/qa?tab=faq&id=`) |
| source_url | VARCHAR(2000) | | Nguồn chính thức (bắt buộc với MANUAL) |
| body | MEDIUMTEXT | | Nội dung của MANUAL (GUIDE/FAQ đọc từ bảng gốc) |
| status | VARCHAR(10) | NN | `ACTIVE`, `HIDDEN` (không dùng để trả lời) |
| content_hash | CHAR(64) | NN | SHA-256 nội dung, để biết khi nào cần cắt đoạn lại |
| created_by, updated_by | BIGINT | FK → users | Moderator (MANUAL) |
| created_at, updated_at | DATETIME | NN | |

GUIDE/FAQ được đồng bộ tự động (lúc khởi động, 10 phút một lần, sau mỗi thay đổi của Moderator): nguồn bị xóa hoặc
thôi xuất bản thì dòng bị xóa.

### `kb_chunks` – Đoạn văn để tìm kiếm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| document_id | BIGINT | NN, FK → kb_documents (cascade) | UQ(document_id, chunk_no) |
| chunk_no | INT | NN | Thứ tự trong tài liệu |
| heading | VARCHAR(300) | | Tiêu đề mục (Cẩm nang), câu hỏi (FAQ) |
| content | TEXT | NN | ≤ khoảng 1.200 ký tự |
| content_hash | CHAR(64) | NN | Đoạn trùng nội dung chỉ được đưa vào chỉ mục một lần |
| embedding | MEDIUMBLOB | | Vector float32 little-endian (Gemini `gemini-embedding-001`, 768 chiều); NULL khi chưa tính hoặc máy không có khóa |
| embedding_model, embedding_dims | VARCHAR(100), INT | | Đổi mô hình → tính lại vector |

### `assistant_conversations` – Cuộc trò chuyện với Trợ lý
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (cascade) | Chỉ chủ cuộc trò chuyện xem được |
| title | VARCHAR(200) | NN | Câu hỏi đầu tiên, cắt 80 ký tự |
| created_at, updated_at | DATETIME | NN | Không cập nhật quá `assistant_keep_days` (30) ngày → xóa lúc 03:55 giờ Nhật |

### `assistant_messages` – Câu hỏi và câu trả lời
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| conversation_id | BIGINT | NN, FK (cascade) | ≤ 100 tin một cuộc |
| role | VARCHAR(10) | NN | `USER`, `ASSISTANT` |
| kind | VARCHAR(10) | NN | `TEXT` (câu hỏi), `DOCUMENT` (đọc ảnh giấy tờ; ảnh không bao giờ được lưu) |
| question_id | BIGINT | | Dòng USER mà dòng ASSISTANT trả lời |
| content | MEDIUMTEXT | NN | Câu hỏi / câu trả lời (DOCUMENT: JSON kết quả đọc, số cá nhân đã che "[số]") |
| answer_type | VARCHAR(10) | | `ANSWERED`, `NOT_FOUND`, `REFUSED`, `BUSY`, `ERROR` |
| emergency | BOOLEAN | NN | Câu hỏi nói về tình huống khẩn cấp (trang hiện thẻ số khẩn cấp) |
| citations | JSON | | Nguồn đã trích: số [n], đoạn, tài liệu, tiêu đề, link, nguồn chính thức |
| retrieval | JSON | | Mọi đoạn tìm được với điểm và thứ hạng (để đánh giá độ chính xác) |
| model, latency_ms | VARCHAR(100), INT | | Mô hình đã dùng ("none" khi không có khóa AI), thời gian trả lời |
| feedback, feedback_at | TINYINT, DATETIME | | 1 (hữu ích) / -1 (chưa đúng) / NULL |
| reviewed_at, reviewed_by | DATETIME, BIGINT | FK → users | Moderator đã xem câu chưa trả lời được |
| created_at | DATETIME | NN | |

### `assistant_daily_usage` – Lượt dùng Trợ lý trong ngày (giờ Nhật)
Thay bằng bộ đếm `ASSISTANT_QUESTIONS` (≤ `assistant_questions_per_day`, 30) và `ASSISTANT_DOCUMENTS` (≤
`assistant_documents_per_day`, 5; 0 = tắt đọc giấy tờ) của `usage_counters` (V40, mục 12). Bảng xóa ở bước thu gọn K6.

### `emergency_contacts` – Số khẩn cấp (Admin quản lý, V29)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| category | VARCHAR(10) | NN, CHECK | `URGENT`, `MEDICAL`, `EMBASSY`, `SUPPORT`, `DISASTER` (thứ tự hiển thị) |
| name | VARCHAR(120) | NN | |
| phone | VARCHAR(40) | NN | Số hiển thị |
| dial | VARCHAR(20) | NN, CHECK `^[0-9#*+]{2,20}$` | Số máy gọi (`tel:`) |
| description, languages, hours, region_note | VARCHAR | | Khi nào gọi, ngôn ngữ, giờ, vùng áp dụng |
| source_url | VARCHAR(2000) | NN | Trang chính thức đã đọc |
| verified_on | DATE | NN | Ngày kiểm tra |
| sort_order, active | INT, BOOLEAN | NN | Thứ tự trong nhóm; ẩn mà không xóa |
| updated_by | BIGINT | FK → users (SET NULL) | |
| created_at, updated_at | DATETIME | NN | |

---

## 15. Sổ làm thêm (V32–V34, V45)

Thành viên tự ghi nơi làm thêm, ca làm và kỳ nghỉ dài của trường; trang `/work` cộng giờ mọi nơi làm và nhắc trước khi
vượt giới hạn của Cục Quản lý Xuất nhập cảnh (28 giờ trong mọi 7 ngày liên tiếp khi đang học, 8 giờ một ngày trong kỳ
nghỉ dài theo 学則). Thiết kế: `docs/contribution/so-lam-them-thiet-ke.md`; hợp đồng triển khai:
`docs/contribution/so-lam-them-hop-dong-trien-khai.md` (giai đoạn 1) và `docs/contribution/so-lam-them-hop-dong-phase-2-3.md`
(giai đoạn 1b–3, V33/V34). Chỉ chính chủ đọc và sửa các bảng của thành viên (mọi câu lệnh lọc theo `user_id`); không trang
nhân viên, nhật ký hay thông báo nào đọc giờ làm, tiền hay ghi chú trong đó (lời nhắc WORK_ALERT không ghi giờ hay tiền).
"Xóa tài khoản" xóa 8 bảng của thành viên. `work_rule_versions`, `work_min_wages`, `work_income_thresholds` là số liệu
chung do Admin quản lý ở `/admin/work-rules`.

V45 (`work_payroll_settings`, 22/12/2026, "Bảng lương tháng (ước tính)", hợp đồng
`docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md` §4) chỉ thêm ba cột JSON, không thêm bảng (người dùng chưa
cho phép tạo bảng mới): mỗi giá trị thuộc đúng một dòng có sẵn, ứng dụng đọc và ghi cả cột, không lọc theo trường bên
trong. CHECK chỉ giữ JSON hợp lệ; mọi quy tắc chi tiết (tên giá trị, khoảng số, nơi trả lương chung) kiểm ở Java
(`WorkPayrollJson`). Bảng thuế khấu trừ tại nguồn không nằm trong cơ sở dữ liệu: là tệp JSON có phiên bản trong
`src/main/resources/work/tax/`. Máy chủ chưa có V45 vẫn chạy: chỉ phần bảng lương trả 503 WMSG-11.

### `work_places` – Nơi làm thêm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | UQ(id, user_id) để ca làm trỏ được tới (nơi làm, chủ) |
| user_id | BIGINT | NN, FK → users (cascade) | Chủ sổ |
| name | VARCHAR(100) | NN | Tên cửa hàng hoặc công ty |
| prefecture_code | CHAR(2) | FK → prefectures | Không bắt buộc |
| category | VARCHAR(30) | NN, CHECK | 12 loại thường (`KONBINI`, `RESTAURANT`… `OTHER`) và 5 loại "có thể là cơ sở bị cấm" (`HOST_BAR`, `PACHINKO_MAHJONG`, `GAME_ARCADE`, `NIGHTCLUB`, `ADULT`; 風営法 第2条) |
| color_index | TINYINT | NN, CHECK 0–7 | Màu trên lịch |
| started_on, ended_on | DATE | CHECK ended ≥ started | Không bắt buộc |
| archived_at | DATETIME | | Đã nghỉ làm ở đây: ẩn khỏi ca mới, ca cũ giữ nguyên |
| payroll_settings | JSON | CHECK `ck_wp_payroll_json` (JSON hợp lệ) | V45. Cách nơi này trả lương và khấu trừ: `paySourcePlaceId` (trả chung một bảng lương với nơi làm khác, không nối chuỗi), `payPeriod` (MONTHLY / OTHER), `payMonthOffset` (0–2), `withholdingColumn` (KOU 甲 / OTSU 乙), `dependents` (0–7), `workingStudent`, và `residentTax`, `healthInsurance`, `pensionInsurance`, `employmentInsurance`, `otherDeduction` = `{mode: DEDUCTED / NOT_APPLICABLE, monthlyYen}` (`monthlyYen` chỉ giữ khi DEDUCTED); khóa vắng hoặc NULL = chưa khai. Xóa nơi làm thì xóa `paySourcePlaceId` của nơi khác trỏ tới nó |
| created_at, updated_at | DATETIME | NN | |

### `work_shifts` – Ca làm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (cascade) | |
| work_place_id | BIGINT | NN, FK (work_place_id, user_id) → work_places (id, user_id) (cascade) | Một ca không thể dùng nơi làm của người khác; xóa nơi làm xóa các ca của nó |
| status | VARCHAR(12) | NN, CHECK | `PLANNED` (đã lên lịch), `COMPLETED` (đã làm), `CANCELLED`. "Chờ xác nhận" không lưu: PLANNED đã qua giờ ra |
| planned_start_at, planned_end_at | DATETIME | NN, CHECK end > start, ≤ 1.440 phút | Giờ theo lịch (UTC; quy tắc đọc theo ngày giờ Nhật) |
| planned_break_minutes | SMALLINT | NN, ≥ 0 | |
| actual_start_at, actual_end_at, actual_break_minutes | DATETIME, SMALLINT | CHECK cả ba cùng có hoặc cùng trống | Giờ làm thật, ghi khi xác nhận |
| start_at, end_at | DATETIME | STORED GENERATED | Giờ được tính (thật khi COMPLETED, lịch khi khác); dùng cho kiểm tra trùng giờ và chỉ mục |
| note | VARCHAR(200) | | |
| copied_from_id | BIGINT | | Ca của tuần trước được chép ("Chép tuần trước"), không có khóa ngoại |
| confirmed_at, cancelled_at | DATETIME | | |
| created_at, updated_at | DATETIME | NN | |

Hai ca không hủy của một người không được trùng giờ (dịch vụ kiểm tra sau khi khóa dòng `users`).

### `work_vacations` – Kỳ nghỉ dài của trường
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (cascade) | |
| name | VARCHAR(60) | NN | Ví dụ "Nghỉ đông" |
| start_date, end_date | DATE | NN, CHECK end ≥ start, < 120 ngày | Ngày Nhật, tính cả hai đầu; hai kỳ nghỉ của một người không chồng nhau |
| note | VARCHAR(200) | | |
| created_at, updated_at | DATETIME | NN | |

### `work_rule_versions` – Quy định áp dụng (chỉ đọc)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| rule_code | VARCHAR(40) | NN, UQ(rule_code, effective_from) | `TERM_WEEK` (1.680 phút), `VACATION_DAY` (480), `MIXED_WINDOW` (chưa có quy định), `LABOR_DAY` (480, 労働基準法 第32条), `LABOR_BREAK` (第34条), `PROHIBITED_WORKPLACE`; V33 thêm `LABOR_WEEK` (2.400 phút, 第32条), `NIGHT_PREMIUM` (25 %, 第37条), `OVERTIME_PREMIUM` (25 %), `COMMUTE_NONTAX` (150.000 yên/tháng) |
| effective_from, effective_to | DATE | CHECK to > from | `effective_to` không tính, NULL = còn áp dụng |
| limit_minutes | INT | | |
| rate_pct | SMALLINT | CHECK 0–1.000 | V33: tỷ lệ phụ cấp (%) |
| amount_yen | INT | CHECK ≥ 0 | V33: số tiền (yên) |
| source_url | VARCHAR(500) | NN | Trang chính thức |
| verified_on | DATE | | Ngày nhóm đọc lại văn bản (2026-12-15) |
| verification | VARCHAR(12) | NN, CHECK | `VERIFIED`, `UNVERIFIED` |
| note | VARCHAR(500) | | |

Luật đổi thì thêm dòng mới bằng migration mới, không sửa dòng cũ. Mức nhắc vàng là cài đặt sản phẩm
`work_warn_minutes` (1.440 phút, Admin đổi trong 60–1.679), không phải quy định.

### Cột thêm ở `work_shifts` (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| planned_night_break_minutes | SMALLINT | CHECK 0 … planned_break_minutes | Phút nghỉ nằm trong khung 22:00–5:00; NULL = chưa khai, phụ cấp đêm là ước tính |
| actual_night_break_minutes | SMALLINT | CHECK 0 … actual_break_minutes, chỉ khi có giờ thật | Như trên, cho giờ làm thật |
| template_id | BIGINT | | Ca mẫu đã tạo ra ca này, không có khóa ngoại |

### `work_place_wages` – Mức lương theo ngày áp dụng (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (cascade) | |
| work_place_id | BIGINT | NN, FK (work_place_id, user_id) → work_places (id, user_id) (cascade), UQ(work_place_id, effective_from) | |
| effective_from | DATE | NN | Ca tính theo mức có hiệu lực vào ngày bắt đầu ca; mức đầu tiên dùng 2000-01-01 = "từ đầu" |
| hourly_wage_yen | INT | NN, CHECK 1–100.000 | Lương theo giờ |
| night_premium_pct | SMALLINT | NN, mặc định 25, CHECK 0–100 | Dưới 25 % chỉ hiện lưu ý NIGHT_PREMIUM_LOW |
| transport_yen_per_day | INT | NN, mặc định 0 | Tiền đi lại một ngày, tính một lần mỗi ngày mỗi nơi |
| created_at, updated_at | DATETIME | NN | |

### `work_shift_templates` – Ca mẫu (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | Tối đa 20 mỗi người |
| user_id | BIGINT | NN, FK → users (cascade) | |
| work_place_id | BIGINT | NN, FK (work_place_id, user_id) → work_places (id, user_id) (cascade) | |
| name | VARCHAR(60) | | |
| weekdays | TINYINT | NN, CHECK 1–127 | Bit T2 = 1 … CN = 64 |
| start_time, end_time | TIME | NN | end ≤ start = qua nửa đêm |
| break_minutes, night_break_minutes | SMALLINT | NN / NULL | |
| active | BOOLEAN | NN | |
| created_at, updated_at | DATETIME | NN | |

### `work_pay_records` – Bảng lương đã nhận (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (cascade) | |
| work_place_id | BIGINT | NN, FK (work_place_id, user_id) → work_places (id, user_id) (cascade), UQ(work_place_id, work_month) | |
| work_month | DATE | NN, CHECK ngày 1 | Tháng làm |
| gross_yen | INT | NN, CHECK 0–10.000.000 | Tổng trước khấu trừ ghi trên bảng lương |
| transport_yen, net_yen | INT | | Tiền đi lại; "Sau khấu trừ (差引支給額)" do thành viên tự nhập, hệ thống không tự tính |
| deductions | JSON | CHECK `ck_wpr_deductions_json` (JSON hợp lệ) | V45. Các khoản khấu trừ chép từ bảng lương thật (`incomeTaxYen`, `residentTaxYen`, `healthInsuranceYen`, `pensionYen`, `employmentInsuranceYen`, `otherYen`, `nontaxableOtherYen`; mỗi khoản số nguyên yên hoặc null, tất cả null thì lưu NULL). Thay số ước tính của tháng đó; thuế thu nhập ghi trên bảng lương chỉ hiển thị, không dùng để tính. NULL = chưa nhập |
| note | VARCHAR(200) | | |
| created_at, updated_at | DATETIME | NN | |

### `work_member_settings` – Cài đặt của thành viên (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users (cascade) | Không có dòng = mặc định |
| alerts_enabled | BOOLEAN | NN, mặc định TRUE | Lời nhắc 9:00 |
| last_alert_on | DATE | | Ngày Nhật đã nhắc (tối đa một lần một ngày) |
| calendar_token_hash | CHAR(64) | UQ | Không còn dùng từ 22/12/2026 (đã bỏ đường dẫn đăng ký lịch); trước đây là SHA-256 của liên kết |
| calendar_created_at, calendar_used_at | DATETIME | | Không còn dùng từ 22/12/2026 |
| tax_settings | JSON | CHECK `ck_wms_tax_json` (JSON hợp lệ) | V45. Thông tin thuế chung: `residency` (RESIDENT / NON_RESIDENT), `residentTax`, `nationalHealthInsurance`, `nationalPension` = `{status, …Yen}` (các khoản đóng riêng, liệt kê ở "Đóng riêng", không trừ vào lương). NULL = chưa lưu |
| updated_at | DATETIME | NN | |

### `work_alert_marks` – Đã nhắc gì (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK (cùng kind, period_start), FK → users (cascade) | |
| kind | VARCHAR(12) | CHECK `LIMIT`, `PENDING` | |
| period_start | DATE | | Ngày đầu của khung 7 ngày (LIMIT) hoặc tuần (PENDING) |
| severity | VARCHAR(16) | NN | Mức đã nhắc; chỉ nhắc lại khi mức cao hơn |
| notified_at | DATETIME | NN | |

### `work_min_wages` – Lương tối thiểu theo tỉnh (V33, số liệu V34)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| prefecture_code | CHAR(2) | NN, FK → prefectures, UQ(prefecture_code, effective_from) | |
| effective_from | DATE | NN | Ngày áp dụng ghi trên trang nguồn |
| hourly_yen | INT | NN, CHECK 1–10.000 | 地域別最低賃金 |
| fiscal_year | SMALLINT | | Năm tài khóa |
| source_url | VARCHAR(500) | NN | Trang MHLW |
| verified_on | DATE | | V34: 2026-12-16 |
| verification | VARCHAR(12) | NN, CHECK | Chỉ dòng `VERIFIED` mới sinh lưu ý MIN_WAGE_BELOW |
| note | VARCHAR(500) | | |
| created_at, updated_at | DATETIME | NN | |

V34 nạp 188 dòng: 47 tỉnh × năm tài khóa 2023–2026.

### `work_income_thresholds` – Mốc thu nhập năm để tham khảo (V33, số liệu V34)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| code | VARCHAR(40) | NN, UQ(code, tax_year) | `NO_TAX_SALARY`, `STUDENT_DEDUCTION_SALARY` |
| tax_year | SMALLINT | NN, CHECK 2000–2100 | |
| amount_yen | INT | NN, ≥ 0 | V34: NO_TAX_SALARY 1.030.000 (2023, 2024), 1.600.000 (2025), 1.780.000 (2026); STUDENT_DEDUCTION_SALARY 1.500.000 (2025), 1.630.000 (2026) |
| applies_to | VARCHAR(12) | NN, CHECK `ALL`, `STUDENT` | STUDENT = chỉ khi có 勤労学生控除 |
| label | VARCHAR(200) | NN | |
| source_url | VARCHAR(500) | NN | Trang 国税庁 |
| verified_on, verification, note | | | Như `work_min_wages` |
| created_at, updated_at | DATETIME | NN | |

Chỉ là mốc tham khảo: trang không bao giờ kết luận thành viên "miễn thuế" hay phải nộp bao nhiêu. Số liệu đổi thì thêm dòng
(trang Admin hoặc migration mới), không ghi cứng trong code.

---

## 16. Danh mục, liên kết và tương tác (V41, V42)

### `catalog_items` – Danh mục nhỏ (V41)
Năm danh sách nhỏ trong một bảng, phân biệt bằng `scope`; mọi truy vấn đều ghi rõ scope. Thay `blog_topics`,
`learning_topics`, `faq_topics`, `guide_topics`, `guide_stages` (xóa ở bước thu gọn K7).

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | Chủ đề blog giữ nguyên id cũ; các scope khác bắt đầu sau một khoảng chừa (id chủ đề blog lớn nhất + 1000) |
| scope | VARCHAR(20) | NN, CHECK | `BLOG_TOPIC` (chủ đề blog, Moderator quản lý), `LEARNING_TOPIC` (chủ đề học của Nhật ngữ), `FAQ_TOPIC`, `GUIDE_TOPIC` (chủ đề FAQ và Cẩm nang), `GUIDE_STAGE` (giai đoạn) |
| code | VARCHAR(30) | UQ `uq_catalog_scope_code`(scope, code), CHECK | Chủ đề học = id cũ (`pay`, ≤ 20 ký tự); mã chủ đề FAQ/Cẩm nang (API trả chữ hoa); giai đoạn `PRE`, `ARR`, `LEAVE`, `HOME`; NULL với chủ đề blog |
| name | VARCHAR(120) | NN, CHECK độ dài | Chủ đề blog và chủ đề học ≤ 60, chủ đề FAQ/Cẩm nang ≤ 100, giai đoạn ≤ 120 |
| icon | VARCHAR(50) | CHECK | Bắt buộc với chủ đề học và giai đoạn (≤ 50) |
| sort_order | INT | NN, mặc định 0 | |
| is_active | BOOLEAN | NN, mặc định true | Chủ đề blog đang ẩn = false |
| is_other | BOOLEAN | NN, mặc định false | "Khác" (chỉ chủ đề blog), luôn đứng cuối |
| blog_topic_name | VARCHAR(120) | cột tự sinh, UQ `uq_catalog_blog_topic_name` | = `name` khi `BLOG_TOPIC`: hai chủ đề blog không trùng tên (không phân biệt dấu và hoa thường) |

`faq_entries.topic_id` và `guide_items.topic_id` (V41) trỏ vào đây; cột cũ `topic_code` còn tới bước thu gọn K7 và được code
chép theo (`common/db/OldTopicCodeMirror`). Xóa một chủ đề blog thì bài của nó chuyển sang "Khác" và code xóa các lựa
chọn "Chủ đề quan tâm" của nó. Mọi thay đổi chủ đề blog khóa các dòng `BLOG_TOPIC` (theo `uq_catalog_scope_code`).

### `content_links` – Bài viết, câu hỏi, mẫu câu ↔ chủ đề, địa điểm (V41)
Thay `blog_topic_links`, `blog_place_links`, `phrase_topic_links` (xóa ở bước thu gọn K7).

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| blog_id | BIGINT | FK → blogs (xóa theo) | Bài viết hoặc câu hỏi (1–3 chủ đề, tối đa 5 địa điểm) |
| phrase_id | BIGINT | FK → phrases (xóa theo) | Mẫu câu (chỉ gắn chủ đề học) |
| topic_id | BIGINT | FK → catalog_items, INDEX | Chủ đề blog hoặc chủ đề học |
| place_id | BIGINT | FK → places, INDEX | Địa điểm liên quan |

CHECK: đúng một trong `blog_id` / `phrase_id` (`ck_clink_source`), đúng một trong `topic_id` / `place_id`
(`ck_clink_target`), mẫu câu chỉ gắn chủ đề (`ck_clink_phrase_topic`). UQ (blog_id, topic_id), (blog_id, place_id),
(phrase_id, topic_id). Bài "Cảnh báo lừa đảo" gắn địa điểm thì ghim đó hiện dấu "!".

### `interactions` – Tương tác của thành viên (V42)
Mọi tương tác của thành viên với một đối tượng, thay 15 bảng (xóa ở bước thu gọn K8): `blog_likes`, `comment_likes`,
`review_likes`, `saved_blogs`, `saved_places`, `saved_guides`, `saved_phrases`, `blog_ratings`, `comment_ratings`,
`user_guide_progress`, `guide_preparation_progress`, `user_phrase_marks`, `phrase_answer_log`, `user_interest_topics`,
`chat_blocks`. Mỗi loại đối tượng có một cột riêng và đúng một cột có giá trị (CHECK `ck_inter_one_target`).

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users (xóa theo) | Thành viên làm (người chặn với `BLOCK`) |
| kind | VARCHAR(10) | NN, CHECK `ck_inter_kind` | `LIKE`, `SAVE`, `RATING`, `DONE`, `CARD`, `INTEREST`, `BLOCK` |
| blog_id, comment_id, review_id, place_id, guide_id, guide_task_id, phrase_id, topic_id, member_id | BIGINT | FK (xóa theo) | Bài viết/câu hỏi, bình luận, review, địa điểm, Cẩm nang, việc của danh sách chuẩn bị (`guide_preparation_tasks`), mẫu câu, chủ đề (`catalog_items`), thành viên bị chặn |
| value | TINYINT | CHECK `ck_inter_value` | `RATING`: số sao 1–5 (bắt buộc); `CARD`: 1 "Đã thuộc", 0 "Chưa thuộc", NULL chưa đánh dấu; loại khác NULL |
| answered_at | DATETIME(3) | CHECK `ck_inter_answered` (chỉ `CARD`) | Lần trả lời thẻ gần nhất (luật 1,5 giây của nhiệm vụ) |
| created_at | DATETIME | NN, mặc định lúc ghi | |
| updated_at | DATETIME | | `RATING` và `CARD`: lúc `value` đổi |

| Loại | Đối tượng được phép (CHECK `ck_inter_kind_target`) |
|---|---|
| `LIKE` | bài viết/câu hỏi, bình luận, review |
| `SAVE` | bài viết/câu hỏi, địa điểm, Cẩm nang, mẫu câu |
| `RATING` | bài viết, bình luận/câu trả lời (câu hỏi không được chấm: code kiểm) |
| `DONE` | Cẩm nang ("Đánh dấu đã xong"), việc đã tick của danh sách chuẩn bị |
| `CARD` | mẫu câu |
| `INTEREST` | chủ đề blog (tối đa 5, không "Khác", không chủ đề đang ẩn) |
| `BLOCK` | thành viên (CHECK `ck_inter_block_self`: không tự chặn mình) |

- 9 UQ (đối tượng, kind, user_id): mỗi người một dòng mỗi loại cho một đối tượng. Chỉ mục `idx_inter_user_kind_created`
  và `idx_inter_user_kind_answered`.
- `blogs.like_count`, `comments.like_count`, `reviews.like_count` vẫn là số đếm. Điểm sao trung bình tính khi đọc từ các
  dòng `RATING` của người chấm ACTIVE (`Ratings.blogStarsSql()`).
- "Xóa tài khoản": xóa `INTEREST`, `RATING` và dòng `CARD` chưa đánh dấu, xóa `answered_at`; giữ `LIKE`, `SAVE`, `DONE`,
  `BLOCK` và dấu của `CARD`.

---

## 17. Rút gọn database K1–K10: bảng cũ → chỗ thay thế

Kế hoạch: `docs/database/rut-gon-50-bang/README.md`. Bảng cũ còn trong database (code không đọc nữa) cho tới bước thu gọn
của khối; điều kiện chạy từng file: `docs/database/rut-gon-50-bang/contract/README.md`.

| Khối | Migration | Bảng / cột cũ | Thay bằng | Xóa ở |
|---|---|---|---|---|
| K1 | V35 | `appeals`, `category_google_types` | không dùng | V35 |
| K1 | V35 | `featured_snapshots`, `daily_phrases` | tính khi đọc (`FeaturedPostService`, `PhraseOfDayService`) | `contract/K1.sql` |
| K1 | V35 | `web_push_keys` | biến môi trường `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` | `contract/K1.sql` |
| K2 | V36 | `user_quest_items` | `user_daily_quests.counted_phrase_ids` | `contract/K2.sql` |
| K2 | V36 | `coin_transactions`, `users.coins`, `user_daily_quests.coins` | bỏ xu: điểm hạng (`point_transactions`, `user_daily_quests.points`) | `contract/K2.sql` |
| K2 | V36 | `ranks` | hằng số `feature/user/Ranks` | `contract/K2.sql` |
| K3 | V37 | `user_auth_providers`, `user_consents`, `chat_notify_settings` | cột của `users`: `google_id`, `facebook_id`, `consents`, `chat_email_enabled`, `chat_push_enabled` | `contract/K3.sql` |
| K3 | V37 | `email_verification_codes` | `user_tokens` (purpose `REGISTER`, cột `email`) | `contract/K3.sql` |
| K4 | V38 | `chat_report_evidence` | `reports.evidence_message_id`, `evidence_plaintext` | `contract/K4.sql` |
| K4 | V38 | `faq_resources` | `faq_entries.resources` (JSON `[{kind, targetId, url, label}]`, `kind` GUIDE / BLOG / QUESTION / EXTERNAL) | `contract/K4.sql` |
| K4 | V38 | `faq_answers`, `faq_skipped_suggestions` | `faq_sources` (thêm `id`, `status` `USED` / `SKIPPED`, `content`; `faq_id` NULL được và xóa theo FAQ; không còn khóa ngoại tới bài, bình luận) | `contract/K4.sql` |
| K4 | V38 | `tag_proof_types`, `user_tags` | `tag_types.proof_types`, dòng `APPROVED` của `tag_requests` | `contract/K4.sql` |
| K5 | V39 | `category_osm_tags` | `place_categories.osm_tags` | `contract/K5.sql` |
| K5 | V39 | `place_history`, `place_merges`, `duplicate_dismissals` | dòng `activity_logs` target `PLACE` có `history_detail` | `contract/K5.sql` |
| K6 | V40 | `user_daily_usage`, `assistant_daily_usage`, `api_usage` | `usage_counters` | `contract/K6.sql` |
| K7 | V41 | `blog_topics`, `learning_topics`, `faq_topics`, `guide_topics`, `guide_stages` | `catalog_items` | `contract/K7.sql` |
| K7 | V41 | `blog_topic_links`, `blog_place_links`, `phrase_topic_links` | `content_links` | `contract/K7.sql` |
| K7 | V41 | `faq_entries.topic_code`, `guide_items.topic_code` | `faq_entries.topic_id`, `guide_items.topic_id` | `contract/K7.sql` |
| K8 | V42 | 15 bảng thích, lưu, đánh giá, tiến độ Cẩm nang, thẻ ghi nhớ, "Chủ đề quan tâm", chặn (mục 16) | `interactions` | `contract/K8.sql` |
| K9 | V43 | `blog_media`, `review_media` | `media.blog_id`, `review_id`, `sort_order` | `contract/K9.sql` |
| K10 | V44 | `chat_members` | cột `low_*` / `high_*` của `chat_conversations` | `contract/K10.sql` |
| K10 | V44 | `chat_message_edits`, `chat_reactions` | `chat_messages.edits`, `chat_messages.reactions` | `contract/K10.sql` |

K11 (Sổ làm thêm) chưa làm: chờ D-01…D-30 được duyệt.

---

## Phần mềm đề xuất (MySQL)

| Việc | Công cụ | Ghi chú |
|---|---|---|
| Hệ quản trị CSDL | **MySQL 8.0** (Community, miễn phí) | Tạo database với `utf8mb4` để lưu tiếng Nhật, tiếng Việt và emoji. Bảng mã `utf8mb4_0900_ai_ci` không phân biệt dấu khi tìm kiếm, nên gõ "pho" cũng tìm thấy "Phở". Tính khoảng cách (cảnh báo ghim trùng trong 200 m, gợi ý gộp trong 50 m) bằng `ST_Distance_Sphere(POINT(lng, lat), POINT(lng2, lat2))`. |
| Quản lý DB (giao diện) | **MySQL Workbench** | Miễn phí, của chính MySQL. Có Reverse Engineer để vẽ ERD từ DB, xuất ảnh ERD cho báo cáo. Thay thế: **DBeaver Community** (giao diện gọn hơn, dùng được cho nhiều loại DB). |
| Vẽ ERD cho báo cáo | MySQL Workbench, **dbdiagram.io** hoặc Visual Paradigm (nhóm đang dùng) | dbdiagram.io nhập thẳng được file SQL này. |
| Quản lý phiên bản schema | **Flyway** | Tích hợp sẵn với Spring Boot. Mỗi lần đổi bảng là một file `V2__...sql`, cả nhóm luôn có cùng một DB. |
| Truy cập DB từ Java | **Spring Boot + Spring Data JPA (Hibernate)** + driver `mysql-connector-j` | |
| Chạy DB ở máy cá nhân | **Docker** (image `mysql:8.0`) hoặc MySQL Installer | Docker giúp cả nhóm dùng chung một cấu hình. |

### Lưu ý riêng khi dùng MySQL
- **Khóa ngoại phải viết ở cuối bảng** (`CONSTRAINT ... FOREIGN KEY ... REFERENCES ...`). MySQL 8.0 bỏ qua `REFERENCES` viết ngay sau cột mà không báo lỗi. File SQL đã viết theo cách đúng.
- **CHECK chỉ có hiệu lực từ MySQL 8.0.16.** Bản cũ hơn bỏ qua CHECK, nên phải kiểm tra lại ở tầng Java.
- **Cột dùng trong CHECK không được có `ON DELETE SET NULL`** (lỗi 3823); `ON DELETE CASCADE` thì được (`interactions`, `content_links` dùng cách này). Vì vậy `media.blog_id` / `review_id` (SET NULL) đặt CHECK "nhiều nhất một" trên cột ảo `link_count`.
- **CHECK kiểu JSON (`JSON_SCHEMA_VALID`) cần MySQL 8.0.17** (từ V36). Cột JSON so sánh chữ theo nhị phân, không bỏ qua dấu và hoa thường.
- **`key`, `value` là từ khóa** của MySQL nên bảng `system_settings` dùng `setting_key`, `setting_value`.

## View

### `v_place_rating` – Điểm trung bình của từng địa điểm
Tính từ các review `PUBLISHED`: `place_id`, `review_count`, `avg_rating` (làm tròn 1 chữ số).

## Đăng nhập bằng email và mật khẩu
- **Mã hóa mật khẩu:** dùng `BCryptPasswordEncoder` của Spring Security. BCrypt tự thêm salt và chậm có chủ đích, nên dù lộ database cũng không đọc ngược ra mật khẩu. Không bao giờ lưu, ghi log hay gửi email mật khẩu gốc.
- **Đăng ký bằng email:** gửi mã 6 số (dòng `user_tokens` purpose `REGISTER` có `email`, V37) → xác minh mã (trả vé một lần, `ticket_hash`) → tạo `users` với `password_hash`, `email_verified_at` và `consents`.
- **Đăng nhập bằng Google/Facebook:** tạo `users` với `password_hash = NULL`, `email_verified_at` = lúc đăng ký, và `users.google_id` / `facebook_id` (V37). Nếu email trùng một tài khoản đã có thì liên kết vào tài khoản đó (mỗi tài khoản giữ liên kết đầu tiên của mỗi nhà cung cấp; một mã khác của cùng nhà cung cấp vẫn đăng nhập theo email nhưng không được lưu).
- **Quên mật khẩu:** tạo token `RESET_PASSWORD` hạn 30 phút; đặt mật khẩu mới xong thì đánh dấu `used_at` và xóa các token còn lại.
- **Sai mật khẩu:** tăng `failed_login_count`; đủ 5 lần thì đặt `locked_until` = bây giờ + 30 phút. Đăng nhập đúng thì về 0.
