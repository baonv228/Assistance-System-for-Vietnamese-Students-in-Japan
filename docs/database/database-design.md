# ASVSJ – Thiết kế cơ sở dữ liệu (v1, theo prototype hiện tại)

- **Hệ quản trị:** MySQL 8.0 (từ 8.0.16 trở lên để ràng buộc CHECK có hiệu lực), bảng mã `utf8mb4`. File tạo bảng: Flyway migration [V1__init_schema.sql](../../src/main/resources/db/migration/V1__init_schema.sql). Mọi thay đổi sau này là một file `V2__...sql`, `V3__...sql` mới.
- **Quy ước:**
  - Tên bảng và cột dùng `snake_case` tiếng Anh. Khóa chính `id BIGINT` tự tăng.
  - Thời gian dùng `DATETIME`, lưu theo giờ UTC, ứng dụng Java tự đổi sang giờ Nhật.
  - Trạng thái dùng `VARCHAR` + `CHECK` (dễ đọc hơn số).
  - **Xóa mềm** bằng cột `deleted_at` hoặc trạng thái `REMOVED`. Riêng nội dung người dùng tự xóa thì xóa cứng (theo quyết định của nhóm) và ghi log.
- **Ký hiệu:** PK = khóa chính, FK = khóa ngoại, UQ = duy nhất, NN = bắt buộc.
- ⚠️ Nhóm 9 (Học tiếng Nhật) có thể bị thu gọn theo góp ý của hội đồng. Các bảng đánh dấu **(có thể bỏ)**.
- Chức năng mới (việc làm thêm, hỏi đáp chuyển tới senpai, đăng nhập Facebook…) **chưa** có trong bản này, chờ chốt với giảng viên.

## Tổng quan (72 bảng, 1 view)

| Nhóm | Bảng |
|---|---|
| 1. Tài khoản | `prefectures`, `areas`, `users`, `user_auth_providers`, `user_tokens`, `legal_documents`, `user_consents`, `user_daily_usage` |
| 2. Tag định danh | `tag_types`, `tag_proof_types`, `tag_requests`, `user_tags` |
| 3. Điểm và cấp bậc | `ranks`, `point_transactions` |
| 4. Media | `media` |
| 5. Địa điểm và bản đồ | `place_categories`, `category_google_types`, `category_osm_tags`, `places`, `place_history`, `place_closed_reports`, `saved_places`, `place_merges`, `duplicate_dismissals` |
| 6. Review | `reviews`, `review_media`, `review_likes` |
| 7. Sự kiện | `events` |
| 8. Blog | `blog_topics`, `blogs`, `blog_topic_links`, `blog_place_links`, `blog_media`, `blog_likes`, `saved_blogs`, `comments`, `comment_likes`, `featured_snapshots`, `user_interest_topics` (V21), `blog_ratings`, `comment_ratings` (V31) |
| 9. Học tiếng Nhật | `learning_topics`, `phrases`, `phrase_topic_links`, `user_phrase_marks`, `saved_phrases` (V22), `daily_phrases`, `user_daily_quests`, `user_quest_items`, `user_quest_days`, `phrase_answer_log`, `coin_transactions` (V25) (`practice_sentences` bỏ ở V18) |
| 10. Kiểm duyệt và báo cáo | `reason_options`, `banned_keywords`, `moderation_scans`, `report_cases`, `reports`, `appeals` |
| 11. Cẩm nang | `guide_stages`, `guide_items`, `user_guide_progress`, `saved_guides` (V20) |
| 12. Thông báo và hệ thống | `notifications`, `system_settings`, `activity_logs`, `api_usage` |
| 13. Tin nhắn (V14, V15) | `chat_conversations`, `chat_members`, `chat_messages`, `chat_blocks`, `chat_keys`, `chat_message_edits`, `chat_reactions`, `chat_files`, `chat_report_evidence`, `chat_notify_settings`, `push_subscriptions`, `web_push_keys` |
| 14. Trợ lý Senpai và Khẩn cấp (V30, V29) | `kb_documents`, `kb_chunks`, `assistant_conversations`, `assistant_messages`, `assistant_daily_usage`, `emergency_contacts` |
| 15. Sổ làm thêm (V32–V34) | `work_places`, `work_shifts`, `work_vacations`, `work_rule_versions`, `work_place_wages`, `work_shift_templates`, `work_pay_records`, `work_member_settings`, `work_alert_marks`, `work_min_wages`, `work_income_thresholds` (V33) |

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
| coins | INT | NN, mặc định 0, CHECK ≥ 0 | Số xu của nhiệm vụ hằng ngày (cache, tính từ `coin_transactions`; V25). Không tính vào cấp bậc |
| false_report_count | INT | NN, mặc định 0 | Số báo cáo sai |
| report_muted_until | DATETIME | | Bị khóa quyền báo cáo đến khi nào (7 ngày) |
| created_at | DATETIME | NN | Ngày tạo, dùng để tính "tài khoản mới < 7 ngày" |
| updated_at | DATETIME | NN | |
| last_login_at | DATETIME | | |
| deleted_at | DATETIME | | Người dùng tự xóa tài khoản |

### `user_auth_providers` – Tài khoản đăng nhập liên kết
Tách riêng để sau này thêm đăng nhập Facebook mà không phải sửa bảng `users`.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| provider | VARCHAR(20) | NN | `GOOGLE` (sau này `FACEBOOK`) |
| provider_user_id | VARCHAR(255) | NN | Mã `sub` của Google |
| linked_at | DATETIME | NN | |
| | | UQ(provider, provider_user_id) | |

### `user_tokens` – Mã xác thực email và đặt lại mật khẩu
Chỉ lưu bản băm SHA-256 của mã; mã gốc chỉ nằm trong link gửi qua email.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| purpose | VARCHAR(20) | NN | `VERIFY_EMAIL`, `RESET_PASSWORD` |
| token_hash | CHAR(64) | NN, UQ | SHA-256 của mã trong link |
| expires_at | DATETIME | NN | 24 giờ (xác thực email), 30 phút (đặt lại mật khẩu) |
| used_at | DATETIME | | Đã dùng thì không dùng lại được |
| created_at | DATETIME | NN | |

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
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| document_id | BIGINT | FK → legal_documents, NN | Phiên bản đã đồng ý |
| accepted_at | DATETIME | NN | Thời điểm đồng ý |

### `user_daily_usage` – Đếm lượt đăng trong ngày (giới hạn tài khoản mới)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users | |
| usage_date | DATE | PK | Ngày (giờ Nhật) |
| posts | SMALLINT | NN, mặc định 0 | Bài viết + review (tối đa 3) |
| pins | SMALLINT | NN, mặc định 0 | Ghim mới (tối đa 2) |
| videos | SMALLINT | NN, mặc định 0 | Video (tối đa 1) |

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
| is_active | BOOLEAN | NN, mặc định true | Ngừng cấp mới |
| created_by | BIGINT | FK → users | |
| created_at | DATETIME | NN | |

### `tag_proof_types` – Loại giấy tờ chấp nhận cho từng tag
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| tag_type_id | BIGINT | FK → tag_types, NN | |
| name | VARCHAR(120) | NN | "Thẻ sinh viên (学生証)" |

### `tag_requests` – Yêu cầu cấp tag
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| tag_type_id | BIGINT | FK → tag_types, NN | |
| proof_type_id | BIGINT | FK → tag_proof_types, NN | |
| proof_media_id | BIGINT | FK → media | Ảnh minh chứng (xóa sau khi duyệt hoặc sau 14 ngày) |
| status | VARCHAR(20) | NN | `PENDING`, `APPROVED`, `REJECTED`, `EXPIRED` |
| reject_reason | VARCHAR(255) | | |
| submitted_at | DATETIME | NN | |
| expires_at | DATETIME | NN | submitted_at + 14 ngày |
| reviewed_by | BIGINT | FK → users | Moderator duyệt |
| reviewed_at | DATETIME | | |

### `user_tags` – Tag người dùng đang có
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users | |
| tag_type_id | BIGINT | PK, FK → tag_types | |
| request_id | BIGINT | FK → tag_requests, NULL được | NULL khi Moderator cấp trực tiếp |
| granted_by | BIGINT | FK → users, NN | |
| granted_at | DATETIME | NN | |
| revoked_at | DATETIME | | Thu hồi |

---

## 3. Điểm và cấp bậc

### `ranks` – Cấp bậc
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| name | VARCHAR(60) | NN, UQ | Người mới, Người chỉ đường, Senpai tin cậy |
| min_points | INT | NN, UQ | Điểm tối thiểu |
| featured_bonus | INT | NN, mặc định 0 | Điểm ưu tiên khi xếp hạng Bài nổi bật (+5, +10) |

### `point_transactions` – Lịch sử cộng/trừ điểm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| delta | INT | NN | +10, -20… |
| reason | VARCHAR(40) | NN | `REVIEW_CREATED`, `BLOG_CREATED`, `BEST_ANSWER`, `PIN_APPROVED`, `CONTENT_REMOVED`, `CONTENT_DELETED`, `COIN_EXCHANGE` (đổi xu nhiệm vụ, V25)… |
| ref_type | VARCHAR(20) | | `REVIEW`, `BLOG`, `COMMENT`, `PLACE`, `COIN` (ref_id = dòng `EXCHANGE` của `coin_transactions`) |
| ref_id | BIGINT | | |
| created_at | DATETIME | NN | |

---

## 4. Media

### `media` – Ảnh và video (lưu trên dịch vụ lưu trữ, DB chỉ giữ đường dẫn)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| owner_id | BIGINT | FK → users, NN | Người tải lên |
| media_type | VARCHAR(10) | NN | `IMAGE`, `VIDEO` |
| storage_key | VARCHAR(500) | NN, UQ | Khóa file trên kho lưu trữ |
| mime_type | VARCHAR(50) | NN | image/jpeg, image/png, image/heic, video/mp4 |
| size_bytes | BIGINT | NN | ≤ 20 MB với ảnh |
| duration_sec | SMALLINT | | Video ≤ 30 giây |
| width, height | INT | | |
| scan_status | VARCHAR(20) | NN | `PROCESSING`, `PASSED`, `REJECTED` |
| created_at | DATETIME | NN | |
| deleted_at | DATETIME | | |

---

## 5. Địa điểm và bản đồ

### `place_categories` – Danh mục địa điểm
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | VARCHAR(20) | PK | `konbini`, `food`, `station`… |
| name_vi | VARCHAR(80) | NN | "Cửa hàng tiện lợi" |
| icon | VARCHAR(50) | NN | Tên icon |
| sort_order | INT | NN | |

### `category_osm_tags` – Ánh xạ thẻ OpenStreetMap sang danh mục (V4)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| osm_tag | VARCHAR(80) | PK | `key=value`: `shop=convenience`, `railway=station`… Thẻ không có trong bảng → danh mục `other` |
| category_id | VARCHAR(20) | FK → place_categories, NN | |

### `category_google_types` – Ánh xạ loại của Google sang danh mục
Từ V4 tìm địa điểm dùng OpenStreetMap (`category_osm_tags`); bảng này không còn được đọc, giữ lại cho lịch sử.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| google_type | VARCHAR(50) | PK | `convenience_store`, `restaurant`… |
| category_id | VARCHAR(20) | FK → place_categories, NN | |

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
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| place_id | BIGINT | FK → places, NN | |
| action | VARCHAR(30) | NN | `CREATED`, `APPROVED`, `REJECTED`, `EDITED`, `CLOSED`, `REOPENED`, `REMOVED`, `RESTORED`, `MERGED` |
| actor_id | BIGINT | FK → users, NN | |
| detail | JSON | | Giá trị cũ và mới, lý do |
| created_at | DATETIME | NN | |

### `place_closed_reports` – Báo cáo "đã đóng cửa"
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| place_id | BIGINT | PK, FK → places | |
| user_id | BIGINT | PK, FK → users | Mỗi người báo cáo một lần |
| created_at | DATETIME | NN | Đủ 5 báo cáo thì vào hàng chờ của Moderator |
| resolved_at | DATETIME | | Moderator đã xử lý |

### `saved_places` – Địa điểm đã lưu
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users | |
| place_id | BIGINT | PK, FK → places | |
| saved_at | DATETIME | NN | |

### `place_merges` – Lịch sử gộp địa điểm trùng (không hoàn tác)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| kept_place_id | BIGINT | FK → places, NN | Địa điểm giữ lại |
| merged_place_id | BIGINT | FK → places, NN, UQ | Địa điểm bị gộp |
| field_choices | JSON | NN | Trường nào lấy từ bên nào |
| moved_reviews | INT | NN | Số review đã chuyển |
| merged_by | BIGINT | FK → users, NN | |
| merged_at | DATETIME | NN | |

### `duplicate_dismissals` – Cặp "không phải trùng lặp"
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| place_a_id | BIGINT | PK, FK → places | place_a_id < place_b_id |
| place_b_id | BIGINT | PK, FK → places | |
| dismissed_by | BIGINT | FK → users, NN | |
| dismissed_at | DATETIME | NN | |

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
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| review_id | BIGINT | PK, FK → reviews | |
| media_id | BIGINT | PK, FK → media | |
| sort_order | SMALLINT | NN | |

### `review_likes` – Lượt thích review
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| review_id | BIGINT | PK, FK → reviews | |
| user_id | BIGINT | PK, FK → users | |
| created_at | DATETIME | NN | |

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

> Album sự kiện = ảnh của các review sự kiện (`reviews.event_id` + `review_media`), không cần bảng riêng.

---

## 8. Blog

### `blog_topics` – Chủ đề bài viết (Moderator quản lý)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| name | VARCHAR(60) | NN, UQ | Kinh nghiệm, Cảnh báo lừa đảo… |
| is_other | BOOLEAN | NN, mặc định false | "Khác", luôn đứng cuối |
| sort_order | INT | NN | |
| is_active | BOOLEAN | NN, mặc định true | |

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
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| blog_id | BIGINT | PK, FK → blogs |
| topic_id | BIGINT | PK, FK → blog_topics |

### `blog_place_links` – Bài viết ↔ địa điểm (tối đa 5)
Bài "Cảnh báo lừa đảo" gắn địa điểm thì ghim đó hiện dấu "!".

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| blog_id | BIGINT | PK, FK → blogs |
| place_id | BIGINT | PK, FK → places |

### `blog_media` – Ảnh và video của bài viết
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| blog_id | BIGINT | PK, FK → blogs |
| media_id | BIGINT | PK, FK → media |
| sort_order | SMALLINT | NN |

### `blog_likes`, `saved_blogs` – Thích và lưu bài viết
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| blog_id | BIGINT | PK, FK → blogs |
| user_id | BIGINT | PK, FK → users |
| created_at | DATETIME | NN |

### `user_interest_topics` – Chủ đề quan tâm do thành viên tự chọn (V21)
Thành viên chọn ở trang Tôi hoặc ở nút "Điều chỉnh" của "Dành cho bạn", tối đa 5 chủ đề (ứng dụng kiểm tra). Bài thuộc chủ đề đã chọn được xếp ngay sau bài gần khu vực của thành viên, trước chủ đề hợp giai đoạn và chủ đề rút ra từ hoạt động. Chủ đề "Khác" và chủ đề đang tắt không được chọn, không được đọc; dòng của chủ đề bị tắt sau này bị xóa ở lần lưu kế tiếp. Xóa tài khoản thì xóa các dòng này.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| user_id | BIGINT | PK, FK → users (xóa theo) |
| topic_id | BIGINT | PK, FK → blog_topics (xóa theo) |
| created_at | DATETIME | NN, mặc định lúc chọn |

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
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| comment_id | BIGINT | PK, FK → comments |
| user_id | BIGINT | PK, FK → users |
| created_at | DATETIME | NN |

### `blog_ratings`, `comment_ratings` – "Đánh giá từ cộng đồng" (V31)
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
Điểm = lượt thích + 2 × bình luận + điểm ưu tiên theo cấp bậc. Tối thiểu 10, mỗi tác giả một bài, lấy top 3.

| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| period | VARCHAR(10) | NN | `WEEK`, `MONTH` |
| computed_at | DATETIME | NN | Lần tính |
| blog_id | BIGINT | FK → blogs, NN | |
| rank_no | SMALLINT | NN, CHECK 1–3 | |
| score | INT | NN | |

---

## 9. Học tiếng Nhật (có thể bỏ hoặc thu gọn)

### `learning_topics` – Chủ đề học
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | VARCHAR(20) | PK | `pay`, `order`, `train`… |
| name | VARCHAR(60) | NN | Thanh toán, Gọi món… |
| icon | VARCHAR(50) | NN | |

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
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| phrase_id | BIGINT | PK, FK → phrases |
| topic_id | VARCHAR(20) | PK, FK → learning_topics |

### `user_phrase_marks` – Kết quả lật thẻ của người dùng
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users | |
| phrase_id | BIGINT | PK, FK → phrases | |
| is_learned | BOOLEAN | NN, mặc định false | Lật thẻ, chọn "Đã thuộc" |
| is_learning | BOOLEAN | NN, mặc định false | Lật thẻ, chọn "Chưa thuộc" (V17); không bao giờ cùng true với is_learned (`ck_mark_card`) |
| updated_at | DATETIME | NN | |

### Nhiệm vụ hằng ngày và xu (V25)
Mỗi ngày (0:00 giờ Nhật) thành viên có 3 nhiệm vụ học nhỏ (1 cố định "Ôn thẻ ghi nhớ" + 2 xoay vòng). Xong nhiệm vụ được
**xu**, một đơn vị riêng **không tính vào cấp bậc**. Chỉ khi thành viên tự bấm "Đổi" thì xu mới thành điểm cấp bậc
(50 xu = 1 điểm, tối đa 10 điểm mỗi tháng giờ Nhật; dòng `COIN_EXCHANGE` trong `point_transactions`). Các con số nằm
trong cấu hình `app.quests.*` / `app.coins.*`.

#### `daily_phrases` – Câu tiếng Nhật của từng ngày
Chọn một lần khi ngày đó cần tới rồi giữ nguyên, để Trang chủ và nhiệm vụ "Nghe câu tiếng Nhật hôm nay" dùng cùng một
câu suốt ngày, kể cả khi Biên tập viên thêm hoặc xóa mẫu câu.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| phrase_date | DATE | PK (ngày giờ Nhật) |
| phrase_id | BIGINT | NN, FK → phrases |
| created_at | DATETIME | NN |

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
| coins | INT | NN, mặc định 0 | Xu thực nhận (có thể 0 vì trần ngày) |
| completed_at | DATETIME | | |
| created_at | DATETIME | NN | |

Khóa duy nhất `(user_id, quest_date, code)`: sinh một lần trong ngày, không đổi.

#### `user_quest_items` – Mục đã được đếm cho một nhiệm vụ
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| user_daily_quest_id | BIGINT | PK, FK → user_daily_quests |
| phrase_id | BIGINT | PK, FK → phrases |
| counted_at | DATETIME | NN |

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
Mỗi lần trả lời thẻ ghi nhớ thành công là một dòng (đến mili giây). Hai câu trả lời cách nhau dưới 1,5 giây thì câu sau
vẫn lưu dấu nhưng không được đếm cho nhiệm vụ.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| id | BIGINT | PK |
| user_id | BIGINT | NN, FK → users |
| phrase_id | BIGINT | NN, FK → phrases |
| learned | BOOLEAN | NN |
| answered_at | DATETIME(3) | NN |

#### `coin_transactions` – Lịch sử cộng/trừ xu
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NN, FK → users | |
| delta | INT | NN | +10, +20, +50, −150… |
| reason | VARCHAR(30) | NN | `DAILY_QUEST`, `DAILY_QUEST_ALL`, `QUEST_STREAK`, `EXCHANGE`, `DEV_ADJUST` |
| title | VARCHAR(160) | NN | Lưu sẵn: "Ôn 10 thẻ ghi nhớ", "Nhiệm vụ ngày 18/11", "Học 7 ngày liên tiếp", "Đổi lấy 3 điểm" |
| ref_type | VARCHAR(20) | | `QUEST` (→ user_daily_quests), `QUEST_DAY` (→ user_quest_days) |
| ref_id | BIGINT | | |
| quest_date | DATE | | Ngày giờ Nhật của dòng nhiệm vụ (để tính trần ngày) |
| created_at | DATETIME | NN | |

Khóa duy nhất `(user_id, reason, ref_type, ref_id)`: mỗi nhiệm vụ, mỗi phần thưởng cả ngày và mỗi mốc chuỗi chỉ được trả
một lần. "Xóa tài khoản" đặt `users.coins` về 0, xóa nhiệm vụ, ngày xong và nhật ký lật thẻ, giữ lại lịch sử xu.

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
| target_type | VARCHAR(20) | NN | `REVIEW`, `BLOG`, `COMMENT`, `PHRASE`, `MESSAGE` (tin nhắn riêng, từ V14; tin mã hóa kèm `chat_report_evidence`) |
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
| created_at | DATETIME | NN | |
| | | UQ(case_id, reporter_id) | |

### `appeals` – Khiếu nại nội dung bị gỡ
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → users, NN | |
| target_type | VARCHAR(20) | NN | `REVIEW`, `BLOG`, `COMMENT` |
| target_id | BIGINT | NN | |
| content | VARCHAR(1000) | NN | Lý do khiếu nại |
| status | VARCHAR(20) | NN | `PENDING`, `ACCEPTED`, `REJECTED` |
| decided_by | BIGINT | FK → users | |
| decided_at | DATETIME | | |
| decision_note | VARCHAR(500) | | |
| created_at | DATETIME | NN | |
| | | UQ(target_type, target_id) | Mỗi nội dung bị gỡ chỉ được khiếu nại một lần |

---

## 11. Cẩm nang

### `guide_stages` – Giai đoạn
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| code | VARCHAR(10) | PK | `PRE`, `ARR`, `LEAVE`, `HOME` |
| title | VARCHAR(120) | NN | "Khi mới đến (tuần đầu đến 3 tháng)" |
| icon | VARCHAR(50) | NN | |
| sort_order | INT | NN | |

### `guide_items` – Mục trong cẩm nang
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| id | BIGINT | PK | |
| stage_code | VARCHAR(10) | FK → guide_stages, NN | |
| title | VARCHAR(255) | NN | |
| due_note | VARCHAR(80) | | "Trong 14 ngày" |
| place_id | BIGINT | FK → places | Địa điểm liên quan |
| blog_id | BIGINT | FK → blogs | Bài viết liên quan |
| sort_order | INT | NN | |
| created_by, updated_by | BIGINT | FK → users | |
| created_at, updated_at | DATETIME | NN | |

### `user_guide_progress` – Người dùng đánh dấu đã làm
Lưu nút "Đánh dấu đã xong" của cẩm nang **không có** danh sách chuẩn bị. Cẩm nang có danh sách chuẩn bị được tính là đã xong khi mọi việc đã được tick (`guide_preparation_progress`), dòng ở bảng này không tính cho nó.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| user_id | BIGINT | PK, FK → users |
| item_id | BIGINT | PK, FK → guide_items |
| done_at | DATETIME | NN |

### `saved_guides` – Cẩm nang đã lưu (V20)
Nút "Lưu" trên trang cẩm nang; danh sách hiện trong "Đã lưu". Chỉ hiện cẩm nang đang công khai và chưa xóa; dòng của cẩm nang bị ẩn hoặc xóa mềm vẫn giữ, cẩm nang công khai lại thì hiện lại.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| user_id | BIGINT | PK, FK → users |
| guide_id | BIGINT | PK, FK → guide_items |
| created_at | DATETIME | NN |

### `saved_phrases` – Mẫu câu, từ vựng đã lưu (V22)
Nút "Lưu" trên mỗi thẻ ở trang Nhật ngữ; danh sách hiện trong "Đã lưu" và trong `/phrases?view=saved`. Chỉ hiện mục chưa bị xóa mềm (`phrases.deleted_at`); dòng của mục bị xóa vẫn giữ, mục được khôi phục thì hiện lại.

| Cột | Kiểu | Ràng buộc |
|---|---|---|
| user_id | BIGINT | PK, FK → users |
| phrase_id | BIGINT | PK, FK → phrases |
| created_at | DATETIME | NN |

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
| description | VARCHAR(1000) | | Mô tả dễ đọc |
| created_at | DATETIME | NN | |

### `api_usage` – Lượt dùng dịch vụ ngoài (hạn mức trên dashboard Admin)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| service | VARCHAR(40) | PK | `GOOGLE_MAPS_LOAD`, `GOOGLE_PLACE_DETAILS`, `OPENAI_MODERATION`, `STORAGE_GB` |
| usage_date | DATE | PK | |
| amount | DECIMAL(12,2) | NN | |

---

## 13. Tin nhắn (V14, V15)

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
| | | UQ(user_low_id, user_high_id) | Hai người nhắn trước cùng lúc vẫn chỉ có một cuộc |

### `chat_members` – Phía của từng người trong cuộc trò chuyện
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| conversation_id | BIGINT | PK, FK → chat_conversations | |
| user_id | BIGINT | PK, FK → users | |
| state | VARCHAR(10) | NN | `REQUEST` (người kia nhắn trước, chưa trả lời), `ACCEPTED`, `DECLINED` (đã từ chối: không còn trong danh sách, người kia không gửi thêm được cho tới khi người này nhắn lại) |
| last_read_id | BIGINT | NN, mặc định 0 | Tin mới nhất đã đọc ("Đã xem" chỉ hiện cho người kia khi state = ACCEPTED) |
| cleared_id | BIGINT | NN, mặc định 0 | "Xóa cuộc trò chuyện": tin có id ≤ giá trị này không còn hiện với người này (người kia vẫn giữ) |
| updated_at | DATETIME | NN | |
| notified_up_to_id | BIGINT | NN, mặc định 0 | (V15) Tin mới nhất đã báo qua email |
| emailed_at | DATETIME | | (V15) Lần cuối gửi email về cuộc trò chuyện này (cách nhau ít nhất 6 giờ) |
| pushed_at | DATETIME(3) | | (V15) Lần cuối gửi thông báo đẩy (cách nhau ít nhất 30 giây) |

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
- `chat_message_edits`: các bản cũ của tin đã sửa (giữ cho báo cáo; xóa cùng nội dung 30 ngày sau khi thu hồi).
- `chat_reactions`: PK(message_id, user_id), `emoji` (👍 ❤️ 😂 😮 😢 🙏); mỗi người một cảm xúc mỗi tin.
- `chat_files`: ảnh, video, ghi âm đã mã hóa trên trình duyệt; `kind` IMAGE/VIDEO/AUDIO, `storage_key` dạng
  `chat/yyyy/MM/uuid.bin`, `message_id` gắn khi gửi tin (tệp không gắn sau 24 giờ bị xóa), `deleted_at` khi thu hồi.
  Không nằm trong `media`, không quét, không công khai.
- `chat_report_evidence`: nội dung đã giải mã của tin mã hóa bị báo cáo (server kiểm tra với `franking_tag` trước khi
  lưu), `report_id` → `reports`, cho Moderator xem.

### `chat_notify_settings`, `push_subscriptions`, `web_push_keys` (V15)
- `chat_notify_settings`: `email_enabled`, `push_enabled` của thành viên (không có dòng = cả hai bật).
- `push_subscriptions`: mỗi trình duyệt bật thông báo đẩy một dòng (`endpoint`, `endpoint_hash` UQ, `p256dh`, `auth`,
  `failure_count`); chỉ nhận địa chỉ của các dịch vụ push đã biết.
- `web_push_keys`: một dòng (id = 1), cặp khóa VAPID của server, tạo lần đầu dùng; không được đổi.

### `chat_blocks` – Chặn
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| blocker_id | BIGINT | PK, FK → users | Người chặn (bỏ chặn được) |
| blocked_id | BIGINT | PK, FK → users | Người bị chặn; khi còn dòng này, hai người không nhắn được cho nhau |
| created_at | DATETIME | NN | |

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
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id, usage_date | BIGINT, DATE | PK | |
| questions | INT | NN | ≤ `assistant_questions_per_day` (30) |
| documents | INT | NN | ≤ `assistant_documents_per_day` (5; 0 = tắt đọc giấy tờ) |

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

## 15. Sổ làm thêm (V32–V34)

Thành viên tự ghi nơi làm thêm, ca làm và kỳ nghỉ dài của trường; trang `/work` cộng giờ mọi nơi làm và nhắc trước khi
vượt giới hạn của Cục Quản lý Xuất nhập cảnh (28 giờ trong mọi 7 ngày liên tiếp khi đang học, 8 giờ một ngày trong kỳ
nghỉ dài theo 学則). Thiết kế: `docs/contribution/so-lam-them-thiet-ke.md`; hợp đồng triển khai:
`docs/contribution/so-lam-them-hop-dong-trien-khai.md` (giai đoạn 1) và `docs/contribution/so-lam-them-hop-dong-phase-2-3.md`
(giai đoạn 1b–3, V33/V34). Chỉ chính chủ đọc và sửa các bảng của thành viên (mọi câu lệnh lọc theo `user_id`); không trang
nhân viên, nhật ký hay thông báo nào đọc giờ làm, tiền hay ghi chú trong đó (lời nhắc WORK_ALERT không ghi giờ hay tiền).
"Xóa tài khoản" xóa 8 bảng của thành viên. `work_rule_versions`, `work_min_wages`, `work_income_thresholds` là số liệu
chung do Admin quản lý ở `/admin/work-rules`.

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
| note | VARCHAR(200) | | |
| created_at, updated_at | DATETIME | NN | |

### `work_member_settings` – Cài đặt của thành viên (V33)
| Cột | Kiểu | Ràng buộc | Mô tả |
|---|---|---|---|
| user_id | BIGINT | PK, FK → users (cascade) | Không có dòng = mặc định |
| alerts_enabled | BOOLEAN | NN, mặc định TRUE | Lời nhắc 9:00 |
| last_alert_on | DATE | | Ngày Nhật đã nhắc (tối đa một lần một ngày) |
| calendar_token_hash | CHAR(64) | UQ | SHA-256 của liên kết lịch riêng; không lưu liên kết |
| calendar_created_at, calendar_used_at | DATETIME | | |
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
- **Cột có CHECK thì không được có `ON DELETE CASCADE`** (quy định của MySQL). Vì vậy `duplicate_dismissals` không tự xóa theo địa điểm. Địa điểm chỉ gỡ mềm nên không ảnh hưởng.
- **`key`, `value` là từ khóa** của MySQL nên bảng `system_settings` dùng `setting_key`, `setting_value`.

## View

### `v_place_rating` – Điểm trung bình của từng địa điểm
Tính từ các review `PUBLISHED`: `place_id`, `review_count`, `avg_rating` (làm tròn 1 chữ số).

## Đăng nhập bằng email và mật khẩu
- **Mã hóa mật khẩu:** dùng `BCryptPasswordEncoder` của Spring Security. BCrypt tự thêm salt và chậm có chủ đích, nên dù lộ database cũng không đọc ngược ra mật khẩu. Không bao giờ lưu, ghi log hay gửi email mật khẩu gốc.
- **Đăng ký bằng email:** tạo `users` với `password_hash`, gửi link xác thực (`user_tokens`, `VERIFY_EMAIL`). Chưa xác thực thì chưa được đăng bài.
- **Đăng nhập bằng Google:** tạo `users` với `password_hash = NULL`, `email_verified_at` = lúc đăng ký, và một dòng `user_auth_providers`. Nếu email trùng một tài khoản đã có thì liên kết vào tài khoản đó.
- **Quên mật khẩu:** tạo token `RESET_PASSWORD` hạn 30 phút; đặt mật khẩu mới xong thì đánh dấu `used_at` và xóa các token còn lại.
- **Sai mật khẩu:** tăng `failed_login_count`; đủ 5 lần thì đặt `locked_until` = bây giờ + 30 phút. Đăng nhập đúng thì về 0.
