# Rút gọn database: 87 bảng xuống 59 bảng

Đề xuất để nhóm thống nhất, **chưa sửa gì trong repo hay database chung**. Thư mục này gồm:

| File | Nội dung |
|---|---|
| `README.md` | Phân tích (vai BA), ý kiến về kế hoạch cũ, thiết kế 59 bảng, việc phải làm |
| `migrate-87-to-59.sql` | Script chuyển database hiện tại (V1–V26) sang 59 bảng, chia sẵn thành 8 khối V27–V34 |
| `schema-59.sql` | Cấu trúc 59 bảng + 1 view, nhóm theo nghiệp vụ, mỗi bảng một dòng mô tả và phân loại |
| `Ke-hoach-sua-database-v2.docx` | Bản Word cho nhóm (cùng nội dung, kèm SQL từng bước và hai phụ lục 87 / 59 bảng) |

Cả hai file SQL đã chạy thử trên MySQL 8.0.46 (xem mục 8).

## 1. Ý kiến về kế hoạch cũ (`Ke-hoach-sua-database.docx`, 79 → 60)

Hướng đi đúng và nên giữ: bỏ bảng không ai dùng, gộp các bảng cùng hình dạng theo kiểu "exclusive arc" (mỗi loại đối
tượng một cột, CHECK bắt đúng một cột có giá trị) nên vẫn giữ được khóa ngoại, xóa lan và chống trùng. Tôi đã chạy lại
toàn bộ SQL của kế hoạch: đúng cú pháp, chép dữ liệu không mất dòng. CHECK đi cùng `ON DELETE CASCADE` chạy được trên
MySQL 8 (chỉ `ON DELETE SET NULL` bị cấm, lỗi 3823), nên cách làm này an toàn.

Những điểm cần sửa:

1. **Số liệu đã cũ.** Kế hoạch tính trên V1–V24 = 79 bảng. Sau đó có thêm V25 (nhiệm vụ hằng ngày và xu: 6 bảng) và
   V26 (FAQ: 2 bảng), nay là **87 bảng**. Làm đúng kế hoạch cũ chỉ còn **68**, chưa đạt 58–60. Cần bớt thêm 9 bảng
   (mục 4, các dòng "mới").
2. **Danh sách "Code phải sửa" thiếu nhiều.** Ví dụ mục `likes` / `saved_items` / `topics` không kể
   `QuestInterestRepository`, `ModeratorTopicRepository`, `QaRepository`, `EventRepository`, `QuestRepository`,
   `PhraseOfDayService`, `dev/sample-data.sql`. Đếm lại: các bảng bị gộp/bỏ nằm trong **~50 file code** và **81 file
   test**. Danh sách đúng ở mục 4.
3. **Mục 3.5 (báo cáo địa điểm vào `report_cases`) rủi ro nhất**, vì đổi nghiệp vụ chứ không chỉ đổi bảng: hiện mỗi
   thành viên báo mỗi loại một lần (khóa place + user + kind); khi chuyển sang hồ sơ, sau khi hồ sơ đóng thì thành viên
   báo lại được, nên code phải tự chặn; trang "Báo cáo nội dung" phải loại hai loại đích mới; "Vẫn mở cửa" phải xóa
   đúng báo cáo. Kế hoạch cũ cũng chưa ghi `decision` và `handled_at` cho hồ sơ đã xử lý (script mới đã thêm). Nên làm
   khối này **sau cùng**; nếu không kịp thì giữ `place_closed_reports` và dừng ở 60 bảng.
4. **Mục 2.4 (`web_push_keys` sang biến môi trường):** đồng ý, nhưng phải chép đúng khóa cũ trước, và khi thiếu biến
   môi trường server phải dừng với thông báo rõ ràng, không tự sinh khóa mới (mọi trình duyệt đã đăng ký sẽ mất thông
   báo).
5. **Mục 3.8 (`topics`):** một bảng cho nhiều loại chủ đề thì khóa ngoại không chặn được việc trỏ nhầm loại (ví dụ
   "Chủ đề quan tâm" trỏ vào một chủ đề FAQ). Code và test phải kiểm `scope`.
6. **Index:** `saved_items` cần index `(user_id, created_at)` cho danh sách "Đã lưu" mới nhất trước; đã thêm. Các khóa
   ngoại của bảng mới được đặt tên riêng, vì tên ràng buộc trong MySQL là duy nhất trong cả database (`fk_gprog_user`
   của bảng cũ đã làm script chạy lỗi một lần).

## 2. Phân tích thực thể (vai BA)

Hệ thống có **20 thực thể chính**: đối tượng nghiệp vụ có định danh và vòng đời riêng, được người dùng tạo, xem, sửa,
duyệt. Mọi bảng còn lại chỉ phục vụ các thực thể này.

| # | Thực thể chính | Bảng | Ghi chú |
|---|---|---|---|
| 1 | Người dùng | `users` | 4 vai trò; giữ cả liên kết Google/Facebook, cài đặt thông báo tin nhắn |
| 2 | Văn bản pháp lý | `legal_documents` | Điều khoản, quyền riêng tư, quy tắc cộng đồng theo phiên bản |
| 3 | Khu vực | `areas` | Thành phố / quận, nơi sống và vị trí địa điểm |
| 4 | Tag định danh | `tag_types` | Kouhai, Mentor, Giáo viên… |
| 5 | Yêu cầu cấp tag | `tag_requests` | Có ảnh minh chứng, Moderator duyệt |
| 6 | Ảnh/video | `media` | File đã quét, gắn vào bài, review, sự kiện, cẩm nang |
| 7 | Hồ sơ báo cáo | `report_cases` | Một hồ sơ cho một đối tượng bị báo |
| 8 | Báo cáo | `reports` | Từng lượt báo của thành viên |
| 9 | Địa điểm | `places` | OSM, nhóm, Moderator, ghim của thành viên |
| 10 | Review | `reviews` | Của địa điểm hoặc sự kiện |
| 11 | Sự kiện | `events` | Lễ hội do Moderator đăng |
| 12 | Bài viết / câu hỏi | `blogs` | Blog (POST) và Hỏi-Đáp (QA) |
| 13 | Bình luận / câu trả lời | `comments` | Lồng nhau, câu trả lời hay nhất |
| 14 | Mẫu câu / từ vựng | `phrases` | Nhật ngữ |
| 15 | Nhiệm vụ hằng ngày | `user_daily_quests` | Nhiệm vụ của một thành viên trong một ngày |
| 16 | Cẩm nang | `guide_items` | Theo giai đoạn và chủ đề |
| 17 | Câu hỏi thường gặp | `faq_entries` | Moderator viết |
| 18 | Cuộc trò chuyện | `chat_conversations` | Một-một |
| 19 | Tin nhắn | `chat_messages` | Rõ hoặc mã hóa đầu cuối |
| 20 | Thông báo | `notifications` | Trong ứng dụng |

39 bảng còn lại của thiết kế mới là bảng phụ, chia 4 loại:

| Loại | Số bảng | Bảng |
|---|---|---|
| Danh mục (dữ liệu tham chiếu) | 7 | `prefectures`, `ranks`, `place_categories`, `reason_options`, `banned_keywords`, `topics`, `system_settings` |
| Thực thể phụ thuộc (chỉ tồn tại trong thực thể cha) | 10 | `verification_tokens`, `tag_proof_types`, `place_history`, `guide_sections`, `guide_preparation_tasks`, `faq_resources`, `chat_keys`, `chat_message_edits`, `chat_files`, `push_subscriptions` |
| Liên kết (quan hệ N-N, hành động của thành viên lên đối tượng) | 15 | `user_consents`, `user_tags`, `content_media`, `topic_links`, `blog_place_links`, `likes`, `saved_items`, `user_interest_topics`, `user_phrase_marks`, `user_quest_items`, `guide_progress`, `faq_sources`, `chat_members`, `chat_reactions`, `chat_blocks` |
| Nhật ký, sổ cái, bộ đếm | 7 | `user_daily_usage`, `point_transactions`, `coin_transactions`, `moderation_scans`, `user_quest_days`, `activity_logs`, `api_usage` |

**20 + 7 + 10 + 15 + 7 = 59.** Không thực thể chính nào bị bỏ: cả 28 bảng bớt đi đều là bảng phụ, thuộc một trong ba
trường hợp:

- **Không dùng hoặc không cần lưu** (6: `appeals`, `category_google_types`, `place_merges`, `featured_snapshots`,
  `daily_phrases`, `web_push_keys`): không ai đọc, tính lại được, hoặc là cấu hình của server.
- **Cùng hình dạng, khác loại đối tượng** (23 bảng thành 8, bớt 15): likes, lưu, ảnh đính kèm, mã xác thực, chủ đề,
  liên kết chủ đề, gợi ý FAQ, tiến độ Cẩm nang; các bảng giống hệt nhau, chỉ khác cột đích.
- **Thực chất là cột hoặc dòng của bảng khác** (7: `user_auth_providers`, `chat_notify_settings`,
  `chat_report_evidence`, `phrase_answer_log`, `category_osm_tags`, `place_closed_reports`, `duplicate_dismissals`):
  quan hệ 1–1, tối đa một dòng, hoặc một thao tác ghi được vào bảng sẵn có.

6 + 15 + 7 = 28.

## 3. Thiết kế 59 bảng

Đầy đủ cột, khóa, ràng buộc trong `schema-59.sql`. **Đậm** = bảng mới hoặc bảng có cột mới.

| Nhóm | Bảng |
|---|---|
| 1. Tài khoản (5) | **`users`**, **`verification_tokens`**, `legal_documents`, `user_consents`, `user_daily_usage` |
| 2. Khu vực (2) | `prefectures`, `areas` |
| 3. Tag, hạng, điểm, xu (7) | `tag_types`, `tag_proof_types`, `tag_requests`, `user_tags`, `ranks`, `point_transactions`, `coin_transactions` |
| 4. Ảnh/video, kiểm duyệt, báo cáo (7) | `media`, **`content_media`**, `moderation_scans`, `banned_keywords`, `reason_options`, `report_cases`, **`reports`** |
| 5. Bản đồ, review, sự kiện (5) | **`place_categories`**, `places`, `place_history`, `reviews`, `events` |
| 6. Cộng đồng (8) | **`topics`**, **`topic_links`**, `blogs`, `comments`, `blog_place_links`, **`likes`**, **`saved_items`**, `user_interest_topics` |
| 7. Nhật ngữ, nhiệm vụ (5) | `phrases`, **`user_phrase_marks`**, `user_daily_quests`, `user_quest_items`, `user_quest_days` |
| 8. Cẩm nang (4) | **`guide_items`**, `guide_sections`, `guide_preparation_tasks`, **`guide_progress`** |
| 9. FAQ (3) | **`faq_entries`**, `faq_resources`, **`faq_sources`** |
| 10. Tin nhắn (8) | `chat_keys`, `chat_conversations`, `chat_members`, `chat_messages`, `chat_message_edits`, `chat_reactions`, `chat_files`, `chat_blocks` |
| 11. Thông báo, hệ thống (5) | `notifications`, `push_subscriptions`, `system_settings`, `activity_logs`, `api_usage` |

Cột mới: `users.google_id`, `facebook_id`, `chat_email_enabled`, `chat_push_enabled`; `reports.evidence_message_id`,
`evidence_plaintext`; `place_categories.osm_tags` (JSON); `user_phrase_marks.answered_at`; `faq_entries.topic_id` và
`guide_items.topic_id` thay cho `topic_code`. `guide_items.stage_code` giữ mã PRE/ARR/LEAVE/HOME (như `users.stage`),
kiểm bằng CHECK.

## 4. 28 bảng bớt đi

"KH cũ" = đã có trong kế hoạch cũ; "mới" = đề xuất thêm để đạt 58–60.

| Bảng cũ | Thành | Bớt | Nguồn | Lý do | Code phải sửa |
|---|---|---|---|---|---|
| `appeals`, `category_google_types` | bỏ | 2 | KH cũ | Đã bỏ khiếu nại; Google Maps đã thay bằng OSM. Không code nào đọc/ghi | không |
| `place_merges` | bỏ, lựa chọn từng trường chép vào `place_history` (dòng MERGED) | 1 | KH cũ | Chỉ ghi, không ai đọc | PlaceModerationRepository, PlaceMergeService, PinModerationService |
| `featured_snapshots` | bỏ, tính khi đọc | 1 | KH cũ | Trang chủ đã tính trực tiếp | FeaturedSnapshotService, BlogFeedRepository, BlogFeedService, HomeService, AuthorStatusSync |
| `web_push_keys` | biến môi trường | 1 | KH cũ | Một dòng duy nhất, là bí mật | WebPushKeyStore |
| `user_auth_providers` | `users.google_id`, `facebook_id` | 1 | **mới** | Mỗi tài khoản có tối đa một Google, một Facebook: là thuộc tính | UserAuthProvider(+Repository), SocialLoginService, ProfileService |
| `chat_notify_settings` | 2 cột của `users` | 1 | KH cũ | 1–1 | NotifyRepository, ChatPushNotifier |
| `email_verification_codes`, `user_tokens` | `verification_tokens` | 1 | KH cũ | Cùng là mã một lần lưu dạng hash | EmailVerificationCode(+Repository), RegistrationService, EmailCodeCleanup, PasswordService |
| `place_closed_reports` | `report_cases` (PLACE_CLOSED, PLACE_INFO) + `reports` | 1 | KH cũ | Một hệ thống báo cáo | MapRepository, MapService, PlaceModerationRepository, PinModerationService, PlaceAdminService, PlaceMergeRepository, PlaceMergeService, ReportCaseRepository |
| `chat_report_evidence` | 2 cột của `reports` | 1 | KH cũ | Mỗi báo cáo tối đa một chứng cứ | ChatRepository, ChatService, ReportCaseRepository, ReportCaseService |
| `blog_likes`, `comment_likes`, `review_likes` | `likes` | 2 | KH cũ | Cùng hình dạng | BlogDetailRepository, BlogFeedRepository, HomeService, InterestService, QuestInterestRepository, EventRepository, MapRepository |
| `saved_places`, `saved_blogs`, `saved_guides`, `saved_phrases` | `saved_items` | 3 | KH cũ | Cùng hình dạng | SavedRepository, MapRepository, PlaceMergeRepository, PlaceModerationRepository, BlogDetailRepository, BlogFeedRepository, HomeService, InterestService, QuestInterestRepository, GuideMemberService, PhraseRepository, ProfileService |
| `blog_media`, `review_media` | `content_media` | 1 | KH cũ | Cùng hình dạng | **MediaAccess** (quyết định ai xem được file, kiểm thử kỹ), BlogDetailRepository, BlogFeedRepository, BlogWriteRepository, ReviewRepository, EventRepository, MapRepository, HomeReviewService, ReportCaseRepository, PlaceMergeRepository, PlaceModerationRepository |
| `blog_topics`, `learning_topics`, `faq_topics`, `guide_topics` | `topics` | 3 | KH cũ | Cùng là danh mục chủ đề | BlogFeedRepository, BlogWriteRepository, QaRepository, ModeratorTopicRepository/Service, PublicProfileService, HomeService, InterestService, MapRepository, AcademicRepository, PhraseRepository, QuestRepository, QuestGroup, QuestSettings, QuestInterestRepository, FaqService, GuideService, MyGuidesService, SavedRepository, PhraseOfDayService, DevDataSeeder, `dev/sample-data.sql` |
| `guide_stages` | `topics` (scope STAGE) | 1 | **mới** | 4 dòng cố định, cùng hình dạng danh mục (mã, tên, icon, thứ tự) | GuideService, HomeService, MyGuidesService, SavedRepository |
| `blog_topic_links`, `phrase_topic_links` | `topic_links` | 1 | KH cũ | Cùng hình dạng | (như dòng `topics`) |
| `faq_sources`, `faq_answers`, `faq_skipped_suggestions` | `faq_sources` (status USED / SKIPPED, content) | 2 | **mới** | Ba bảng cùng khóa (câu hỏi, câu trả lời), cùng một quyết định của Moderator | FaqService |
| `user_guide_progress`, `guide_preparation_progress` | `guide_progress` | 1 | **mới** | Cùng là tiến độ Cẩm nang của thành viên | GuideProgressService, GuideMemberService, GuidePreparationService, QuestInterestRepository, `dev/sample-data.sql` |
| `phrase_answer_log` | `user_phrase_marks.answered_at` | 1 | **mới** | Chỉ dùng để lấy lần trả lời trước (chống bấm nhanh) | QuestRepository, QuestService, PhraseRepository, ProfileService |
| `daily_phrases` | tính, không lưu | 1 | **mới** | Chọn được cố định cả ngày (mục 6) | PhraseOfDayService, HomeController |
| `category_osm_tags` | `place_categories.osm_tags` (JSON) | 1 | **mới** | Bảng ánh xạ kỹ thuật ~50 dòng, không có màn hình sửa | PlaceRepository |
| `duplicate_dismissals` | `place_history` (NOT_DUPLICATE, ở cả hai địa điểm) | 1 | **mới** | "Không trùng" là một thao tác của Moderator lên địa điểm | PlaceMergeRepository |
| | | **28** | | 19 của KH cũ + 9 mới | ~50 file code, 81 file test |

## 5. Chọn 58, 59 hay 60

- **59 (đề xuất):** như trên.
- **60 (ít rủi ro hơn):** giữ `place_closed_reports` (bỏ nửa đầu khối V29). Lý do ở mục 1.3.
- **58:** thêm gộp `point_transactions` + `coin_transactions` thành một sổ cái có cột `currency` (POINT / COIN). Không
  khuyên: điểm hạng và xu được tách có chủ ý (điểm cho quyền thật), khóa chống trả trùng của xu không áp được cho
  điểm, và mọi truy vấn của hai tính năng phải thêm điều kiện loại tiền.

Không nên bớt thêm: các bảng còn lại hoặc là thực thể chính, hoặc mang ràng buộc nghiệp vụ mà gộp sẽ mất (ví dụ
`user_daily_usage` bị khóa dòng khi đăng bài; gộp `user_quest_days` vào đó sẽ tạo thứ tự khóa ngược với nhiệm vụ và
gây deadlock).

## 6. Hành vi code phải đổi theo

- **Đăng nhập Google/Facebook:** `SocialLoginService.findOrLink` ghi `users.google_id` / `facebook_id`; trang Tôi đọc
  hai cột này để hiện cách đăng nhập. Ngày nối tài khoản (`linked_at`) không còn được lưu.
- **"Câu tiếng Nhật hôm nay":** chọn trong các mẫu câu đã có lúc 0:00 giờ Nhật của ngày (`created_at` trước đầu ngày,
  `deleted_at` rỗng hoặc từ đầu ngày trở đi), theo id, vị trí = số ngày chia lấy dư cho số mẫu câu. Mẫu câu thêm/xóa
  trong ngày không đổi lựa chọn của ngày. `HomeController` không còn phải ghi trước khi vào giao dịch chỉ-đọc.
  Trường hợp lệch duy nhất: BTV đổi loại PHRASE ↔ VOCAB của đúng câu đó trong ngày.
- **Thẻ ghi nhớ:** mỗi câu trả lời ghi `user_phrase_marks.answered_at`; lần trước của thành viên = `MAX(answered_at)`
  (index `(user_id, answered_at)`). "Xóa tài khoản" không còn xóa bảng log.
- **Báo cáo địa điểm:** xem mục 1.3.
- **Chứng cứ tin nhắn:** khi tin nhắn bị xóa hẳn, code tự xóa `evidence_plaintext` (khóa ngoại chỉ đặt NULL cho id).
- **"Gộp trùng lặp":** hàng đợi lấy các cặp đã "Không trùng" từ `place_history` (action NOT_DUPLICATE,
  `detail.otherPlaceId`); lịch sử của cả hai địa điểm hiện thêm dòng này.
- **Danh mục từ thẻ OSM:** `PlaceRepository.categoriesOfTags` đọc `place_categories.osm_tags` bằng `JSON_TABLE`. Một
  thẻ không còn bị khóa chính chặn thuộc hai danh mục; code lấy danh mục đầu tiên.
- **FAQ:** "Dùng câu trả lời này" ghi một dòng USED (kèm nội dung); "Bỏ qua" ghi SKIPPED; dùng lại một gợi ý đã bỏ
  qua = đổi SKIPPED thành USED.
- **Tiến độ Cẩm nang:** `GuideProgressService.states` đọc một bảng (`guide_id` cho cẩm nang thường, `task_id` cho
  checklist).
- **Chủ đề:** mọi chỗ đọc chủ đề lọc theo `scope`; mã chữ cũ của Nhật ngữ (`?topic=pay`, tham số nhiệm vụ
  `topic:<id>`) nằm ở `topics.code` nên địa chỉ trang và nhiệm vụ cũ vẫn đúng.

## 7. Cách làm

1. Nhóm chốt 58 / 59 / 60 và các mục "mới".
2. Mỗi khối V27–V34 trong `migrate-87-to-59.sql` thành một file `V<n>__<mô tả>.sql` (số tiếp theo sau migration mới
   nhất lúc đó; báo nhóm trước để không trùng số với nhánh khác), sửa code và test của khối đó trong cùng một pull
   request, chạy lại toàn bộ test.
3. Thứ tự đề xuất: V27 (bỏ bảng) → V28 → V33 → V34 → V32 → V30 → V31 (đụng nhiều người nhất) → V29 (rủi ro nhất).
4. Database chung (103.140.249.78): sao lưu trước, chỉ áp bằng Flyway, chép khóa VAPID sang môi trường server trước
   V27.
5. Cập nhật `docs/database/database-design.md`, CLAUDE.md, bảng mô tả database (EN/VI) và ERD trong repo prototype.

## 8. Kết quả chạy thử

Trên một MySQL 8.0.46 tạm (riêng, không phải database của nhóm):

1. Áp V1 → V26 vào database trống: **87 bảng**. Thêm tài khoản mẫu, `dev/sample-data.sql`, và dữ liệu thử cho
   **mọi** bảng bị gộp/bỏ (like, lưu, ảnh, mã, báo cáo địa điểm, chứng cứ tin nhắn, FAQ, nhiệm vụ, tiến độ…).
2. Chạy `migrate-87-to-59.sql`: không lỗi, còn **59 bảng**. Đối chiếu số dòng từng phần: khớp hết.

   | Phần | Trước | Sau |
   |---|---|---|
   | likes | 8 | 8 |
   | saved_items | 9 | 9 |
   | content_media | 3 | 3 |
   | verification_tokens | 4 | 4 |
   | báo cáo địa điểm → reports (hồ sơ mở) | 4 (2) | 4 (2) |
   | chứng cứ tin nhắn | 1 | 1 |
   | cài đặt thông báo tắt | 2 | 2 |
   | liên kết Google/Facebook | 3 | 3 |
   | topics (5 danh mục) / id chủ đề Blog giữ nguyên | 40 / 14 | 40 / 14 |
   | topic_links | 72 | 72 |
   | chủ đề quan tâm, chủ đề của FAQ, của cẩm nang | 3, 10, 5 | 3, 10, 5 |
   | faq_sources (3 bảng) / nội dung câu trả lời | 2 / 1 | 2 / 1 |
   | guide_progress | 5 | 5 |
   | lần trả lời gần nhất của mỗi thành viên | 2 | 2 |
   | thẻ OSM | 48 | 48 |
   | cặp "không trùng" (ghi ở cả hai địa điểm) | 2 × 2 | 4 |
   | lựa chọn khi gộp địa điểm | 1 | 1 |

3. Ràng buộc mới chặn đúng: like có hai đích, like trùng, lưu không có đích, mã vừa có email vừa có user, FAQ USED
   thiếu mục, giai đoạn sai mã. Xóa một bài viết xóa lan like, lưu, ảnh đính kèm và liên kết chủ đề của nó.
4. Áp `schema-59.sql` vào database trống rồi so với kết quả bước 2: giống hệt (487 cột, 287 index, 54 CHECK,
   113 khóa ngoại).

SQL chỉ chứng minh cấu trúc và dữ liệu chuyển được, **chưa chứng minh code chạy đúng**: code hiện tại vẫn đọc 87 bảng.
