# Phase 1 – Khảo sát repository và ánh xạ Use Case

Tài liệu phục vụ bộ UML Sequence Diagram cho Report 4 (SDS) của SEP490-G130 (ASVSJ – "Senpai ơi").
Phạm vi: 21 Use Case Member 1.1–1.21, "Xem thông báo" (1.23) và "Tin nhắn" (1.25–1.33).

## 0. Phạm vi đã phân tích

| Mục | Giá trị |
|---|---|
| Repository | `Assistance-System-for-Vietnamese-Students-in-Japan` |
| Branch | `ductq` |
| Commit | `6f7a74cb768474cd76fec955867e06ba0f1ab5ff` (Merge PR #61, 11/12/2026) |
| Thay đổi chưa commit | Chỉ ở frontend trang chi tiết bài viết / câu hỏi: `assets/js/pages/blog-detail.js`, `assets/js/lib/post-menu.js`, mới `assets/js/lib/comment-order.js` (nút "Phù hợp nhất / Mới nhất"), CSS. Backend không có thay đổi chưa commit. Chỗ nào dựa vào phần này được ghi "(chưa commit)". |
| Tài liệu nghiệp vụ | Ngoài repo (thư mục Downloads): `Report-3_SRS_sua_UC1.1-1.10_IV_V_tieng-Viet.docx` (24/11, UC 1.1–1.10 bản sửa); `Report-3_SRS_bo-sung_UC1.11-1.13_1.22-1.33.docx` (26/11); `Report-3_Software Requirement Specification.docx` (24/11, chứa Hỏi-Đáp); `Report-4_Software Design Specification.docx` (27/11, khung mục II) |
| Mức xác minh ở Phase 1 | Đã đọc: mọi endpoint (annotation + thân method controller), chữ ký và annotation transaction của service, các collaborator mà service gọi, hàm frontend gọi API. Chưa truy vết đến từng câu SQL và từng nhánh lỗi: việc đó làm ở Phase 3 cho UC được chọn. |

## 1. Kiến trúc và technology stack

| Tầng | Công nghệ / thành phần | Vị trí |
|---|---|---|
| Frontend | HTML tĩnh + ES modules thuần (không framework SPA), mỗi trang một script; Leaflet/MapLibre cho bản đồ | `src/main/resources/static/pages/`, `static/assets/js/pages/`, `components/`, `lib/` |
| API client | `apiClient` (mọi lời gọi REST), hàm `request()` gắn header CSRF, gửi lại một lần khi 403 là của CSRF | `static/assets/js/api/client.js` L26–L79 |
| Web / routing | Spring Boot 3.3.5, Spring MVC `@RestController`; địa chỉ trang sạch (`CleanUrls`) | `common/web/` |
| Security | Spring Security, session cookie `JSESSIONID`, CSRF cookie `XSRF-TOKEN`, OAuth2 Google/Facebook | `common/security/` |
| Nghiệp vụ | `@Service` theo feature package | `feature/<tên>/` |
| Truy cập dữ liệu | Chủ yếu `JdbcTemplate` + SQL viết tay; JPA chỉ cho vài bảng (xem dưới) | `feature/*/…Repository.java` |
| CSDL | MySQL 8 (utf8mb4), Flyway migrations | `src/main/resources/db/migration/` |
| Bất đồng bộ | `@Async`, `@Scheduled`, `@TransactionalEventListener`, Server-Sent Events | `common/config/AsyncConfig`, `SchedulingConfig`, `common/live/` |

Package gốc `com.sep490.vsa` (rút gọn trong tài liệu này: `feature/…` = `src/main/java/com/sep490/vsa/feature/…`).

### 1.1. Tầng dữ liệu không thuần Controller–Service–Repository (JPA)

Điều này quyết định lifeline nào được vẽ:

- **Repository là class `@Repository` dùng `JdbcTemplate`**, không phải interface JPA: `BlogFeedRepository`,
  `BlogDetailRepository`, `BlogWriteRepository`, `QaRepository`, `SavedRepository`, `NotificationRepository`,
  `ChatRepository`, `NotifyRepository`, `PushSubscriptionRepository`.
- **Service gọi thẳng `JdbcTemplate`, không qua repository**: `HomeService` (cả `NamedParameterJdbcTemplate`),
  `ContentReportService`, một phần `ProfileService` (khóa dòng `users`, kiểm tra `areas`) và `NotificationService`.
  Trong biểu đồ, những chỗ này vẽ từ Service sang lifeline `JdbcTemplate`/`MySQL`, không tạo Repository giả.
- **JPA (`JpaRepository`) chỉ dùng cho**: `User`, `UserAuthProvider`, `ActivityLog`, `BannedKeyword`, `SystemSetting`,
  `EmailVerificationCode`, `LegalDocument`, `UserConsent`. Trong phạm vi các UC trên, JPA chỉ xuất hiện ở
  `ProfileService` (`UserRepository`).

### 1.2. Chuỗi xử lý chung của một request API

Mọi biểu đồ đều đi qua chuỗi này. Nên vẽ thành một biểu đồ riêng rồi dùng `ref` ở các biểu đồ UC.

| # | Thành phần | Việc làm | Nguồn |
|---|---|---|---|
| 1 | `apiClient.<method>()` → `request()` | Gắn `X-XSRF-TOKEN` (lấy từ `GET /api/auth/csrf`), gửi `fetch`; 403 không có `success` (CSRF) → lấy token mới, gửi lại một lần; lỗi mạng → `ApiError` status 0 | `api/client.js` L26–L70 |
| 2 | `ProxiedHttpsRedirect` | Filter servlet ưu tiên cao: request qua proxy với `X-Forwarded-Proto: http` → 301 sang https | `common/web/ProxiedHttpsRedirect.java` L29–L48 |
| 3 | `CsrfFilter` (Spring) | Kiểm tra token với request không phải GET | `SecurityConfig` L107–L109 |
| 4 | `SessionUserRefreshFilter` | Đọc lại `users.role`, `users.status`; LOCKED/DELETED → hủy session, đi tiếp như khách | `common/security/SessionUserRefreshFilter.java` L56–L86 |
| 5 | `AuthorizationFilter` (luật URL) | `MEMBER_API` cần role USER; `/api/me/**` cần đăng nhập; `GET /api/**` công khai; các `/api/**` khác cần đăng nhập | `SecurityConfig` L113–L127, `PageAccess` L64–L68 |
| 6 | Entry point / access denied | Chưa đăng nhập → 401 (`HttpStatusEntryPoint`); sai role → 403 `ApiResponse.fail(MSG18)` | `SecurityConfig` L136–L160 |
| 7 | `@RestController` | Lấy người dùng bằng `@AuthenticationPrincipal AppUserPrincipal me`, gọi service, bọc kết quả `ApiResponse.ok(message, data)` | `feature/*/…Controller.java` |
| 8 | Xử lý lỗi | Service ném `ApiException(status, message, fields)` → `ApiExceptionHandler` trả `ApiResponse.fail`; còn bắt `IllegalArgumentException` (400), `EntityNotFoundException` (404), lỗi multipart (400/413), JSON hỏng (400), `@Valid` (400) | `common/exception/ApiExceptionHandler.java` |

Định dạng trả về: `ApiResponse<T>{success, message, data, timestamp}` (`common/dto/ApiResponse.java`).

### 1.3. Ranh giới transaction và xử lý bất đồng bộ

| Kiểu | Nơi dùng |
|---|---|
| `@Transactional(readOnly = true)` cấp class | `HomeService`, `BlogFeedService`, `BlogDetailService`, `QaService`; cấp method: `SavedService.list`, `NotificationService.list/summary`, các method đọc của `ChatService` |
| `@Transactional(isolation = READ_COMMITTED)` cấp class | `BlogActionService` (like, save, report, delete, comment, best answer): khóa dòng bài trước rồi đến dòng bình luận |
| `@Transactional(READ_COMMITTED)` cấp method | `ProfileService.updateFeedPreferences` (khóa dòng `users` FOR UPDATE trước) |
| `TransactionTemplate` (lập trình) | `BlogWriteService.create/update`: kiểm tra trường, đọc file, tra địa điểm **ngoài** transaction, rồi `tx.execute(...)` để ghi; `BlogPublishService.process` |
| Sau commit | `TransactionSynchronization.afterCommit` → `BlogPublishService.scanSoon()` (`@Async`); `LiveEvents.publish()` chỉ gửi sau commit |
| Sự kiện | `ChatPushNotifier.onMessageSent` = `@Async` + `@TransactionalEventListener(AFTER_COMMIT)` |
| Định kỳ | `BlogPublishService.retryPending` (`@Scheduled`, mặc định 2 phút); `ChatEmailNotifier.run` (`@Scheduled`, 5 phút); `FeaturedSnapshotService` (mỗi giờ) |

### 1.4. Hệ thống bên ngoài liên quan

| Hệ thống | Dùng ở UC | Thành phần gọi |
|---|---|---|
| OpenAI Moderation (`omni-moderation-latest`) | 1.5, 1.6, 1.14, 1.15 (khi có ảnh) | `MediaScanService` → `OpenAiImageModerator` |
| Google Gemini (`generateContent`, Files API) | 1.5, 1.6, 1.14, 1.15 (ảnh, video) | `MediaScanService` → `GeminiMediaReader` |
| OpenStreetMap Photon / Nominatim | 1.5, 1.6, 1.14, 1.15 ("Địa điểm liên quan") | `PlaceService.resolve/save` → `OsmPlaces` |
| Lưu file: thư mục local hoặc Cloudflare R2 | 1.5, 1.6, 1.14, 1.15, 1.32 | `MediaService` / `ChatService.upload` → `MediaStorage` |
| Dịch vụ Web Push (FCM, Mozilla, Microsoft, Apple) | 1.26, 1.33 | `ChatPushNotifier` → `WebPushSender` |
| SMTP | 1.26, 1.33 (thư tóm tắt tin nhắn chưa đọc) | `ChatEmailNotifier` → `EmailSender` |
| Web Crypto + IndexedDB của trình duyệt | 1.31, 1.26, 1.32 (mã hóa đầu cuối) | `lib/chat-crypto.js` (chạy trên máy người dùng) |
| OSM tiles (Leaflet) | 1.4, 1.18 ("Hiện bản đồ") | `lib/map.js` (chỉ phía trình duyệt) |

## 2. Bảng Use Case Mapping

Số dòng (L) là dòng khai báo method trong file tại commit trên. Đường dẫn Java rút gọn từ `feature/`, JS rút gọn từ
`static/assets/js/`. Dòng 1.11–1.21 lấy số của danh sách SRS mới (xem §4.1).

| Use Case ID | Use Case Name | Actor | Frontend Entry Point | API Endpoint | Controller | Service | Implementation Status |
|---|---|---|---|---|---|---|---|
| 1.1 | Browse Personalized Feed (Duyệt bảng tin cá nhân hóa) | Member | `pages/home.js` `renderMember()` L81; trang "Xem tất cả": `pages/for-you.js` | `GET /api/me/home`; `GET /api/me/for-you?scope=&page=&q=` | `home/HomeController` `member()` L40, `forYou()` L51 | `PhraseOfDayService.phraseOfToday()` rồi `home/HomeService` `member()` L155, `forYouPage()` L187 (JdbcTemplate trực tiếp; dùng `InterestService`, `GuideProgressService`, `FeaturedSnapshotService`, `BlogFeedRepository`) | Implemented |
| 1.2 | Update Feed Preferences (Cập nhật tùy chọn bảng tin) | Member | `home.js` `bindForYou()` → click "Lưu" L439–L452; `pages/profile.js` `save()` L292; `components/interest-picker.js` L70 | `PUT /api/me/feed-preferences`; `PUT /api/me/profile`; `PUT /api/me/interests` | `user/ProfileController` `updateFeedPreferences()` L47, `update()` L37; `home/InterestController` `update()` L32 | `user/ProfileService` `updateFeedPreferences()` L137 (gọi `InterestService.update`), `update()` L115; `home/InterestService.update()` | Implemented |
| 1.3 | Browse Posts (Duyệt bài viết) | Guest, Member | `pages/blog.js` `start()` L341, `loadList()` L185 | `GET /api/blogs?q=&topicIds=&sort=&page=`; `GET /api/blogs/overview` | `blog/BlogFeedController` `list()` L33, `overview()` L45 | `blog/BlogFeedService` `list()` L49, `overview()` L62 → `BlogFeedRepository`, `FeaturedSnapshotService` | Implemented |
| 1.4 | View Post Details (Xem chi tiết bài viết) | Guest, Member | `pages/blog-detail.js` `load()` L124 (`<body data-kind="POST">`) | `GET /api/blogs/{id}` | `blog/BlogDetailController` `detail()` L45 | `blog/BlogDetailService.detail(id, me, "POST")` L54 → `BlogDetailRepository`, `BlogFeedRepository`, `ContentReportService`, `CommentTree`, `Ratings` | Implemented (khác SRS, §4.2) |
| 1.5 | Create Post (Tạo bài viết) | Member | `pages/blog-write.js` `loadOptions()` L159; submit L859 → `API.create` L891 | `GET /api/blogs/compose`; `POST /api/blogs` (multipart `post` + `images` + `video`, hoặc JSON) | `blog/BlogWriteController` `compose()` L40, `create()` L51, `createJson()` L60 | `blog/BlogWriteService.create(me, "POST", …)` L129 → `BlogWriteRules`, `MediaService`, `PlaceService`, `ContentFilter`, `BlogWriteRepository`; sau commit `BlogPublishService.scanSoon()` (@Async) → `MediaScanService` | Implemented |
| 1.6 | Update Post (Cập nhật bài viết) | Member (tác giả) | `blog-write.js` chế độ sửa: `start()` L147 → `API.editData` L163; submit L859 → `API.update` L891 | `GET /api/blogs/{id}/edit`; `PUT /api/blogs/{id}` | `BlogWriteController` `editData()` L70, `update()` L76, `updateJson()` L85 | `BlogWriteService` `editData()` L263, `update()` L285 (như 1.5; file mới → quét lại) | Implemented |
| 1.7 | Delete Post (Xóa bài viết) | Member (tác giả) | `blog-detail.js` click handler L775 → `API.remove` L821 | `DELETE /api/blogs/{id}` | `BlogDetailController` `delete()` L50 | `blog/BlogActionService.deleteBlog(me, "POST", id)` L178 → `BlogDetailRepository`, `PointService.withdrawAll`, `ContentReportService.closeCasesOf`, `MediaService.discard` | Implemented |
| 1.8 | Add Comment (Thêm bình luận) | Member | `blog-detail.js` submit handler L975 → `API.comment` L995 | `POST /api/blogs/{id}/comments` `{content, parentId}` | `BlogDetailController` `comment()` L103 | `BlogActionService.comment(me, "POST", …)` L238 → `ContentFilter.check`, `BlogDetailRepository`, `NotificationService.send`; rồi `BlogDetailService.detail()` | Implemented |
| 1.9 | Update Comment (Cập nhật bình luận) | Member (người viết) | `blog-detail.js` `saveEdit()` L697 → `apiClient.updateComment` L712 | `PUT /api/comments/{id}` `{content}` | `BlogDetailController` `updateComment()` L143 | `BlogActionService.updateComment()` L279 → `ContentFilter.check`, `BlogDetailRepository.updateComment`; rồi `BlogDetailService.detail()` | Implemented |
| 1.10 | Delete Comment (Xóa bình luận) | Member (người viết) | `blog-detail.js` click handler L775 → `apiClient.deleteComment` L899 | `DELETE /api/comments/{id}` | `BlogDetailController` `deleteComment()` L154 | `BlogActionService.deleteComment()` L395 → `BlogDetailRepository`, `PointService.withdrawAll`, `ContentReportService.closeCasesOf`; rồi `BlogDetailService.detail()` | Implemented |
| 1.11 | Submit Content Report (Gửi báo cáo nội dung) | Member | `blog-detail.js` report submit L1051 → `API.report` / `apiClient.reportComment` L1063; `lib/feed-card.js` + `lib/post-menu.js` (menu "…" trên thẻ) | `POST /api/blogs/{id}/report`; `POST /api/questions/{id}/report`; `POST /api/comments/{id}/report`; review: `POST /api/reviews/{id}/report`, `POST /api/event-reviews/{id}/report` | `BlogDetailController` `report()` L94, `reportComment()` L136; `qa/QaController` `report()` L182; `place/MapController` L145; `event/EventController` L130 | `BlogActionService` `reportBlog()` L162, `reportComment()` L376 → `report/ContentReportService.report()` L90 (JdbcTemplate) | Implemented |
| 1.12 | Add Item to Favorites (Thêm vào mục yêu thích) | Member | `blog-detail.js` `toggleSave()` L474; `lib/feed-card.js` / `post-menu.js`; Map, Cẩm nang, Nhật ngữ có nút riêng | `POST\|DELETE /api/blogs/{id}/save`; `…/api/questions/{id}/save`; `…/api/map/places/{id}/save`; `…/api/guides/{id}/save`; `…/api/phrases/{id}/save` | `BlogDetailController` L84/L89; `QaController` L172/L177; `MapController` L105/L110; `GuideMemberController` L31/L37; `PhraseController` L70/L75 | `BlogActionService.saveBlog()` L154; `MapService.save`; `GuideMemberService.save`; `PhraseService.save` | Implemented |
| 1.13 | Browse Favorites (Duyệt mục yêu thích) | Member | `pages/saved.js` (lệnh cấp module) → `apiClient.saved()` L40; "Bỏ lưu": `onClick()` L126 | `GET /api/me/saved` | `saved/SavedController` `saved()` L20 | `saved/SavedService.list()` L35 → `SavedRepository`, `BlogFeedRepository` | Implemented |
| 1.14 | Submit Question (Đặt câu hỏi) | Member | `blog-write.js` (trang `/qa/ask`, `data-kind="QA"`) submit L859 → `API.create` L891 | `GET /api/questions/compose`; `POST /api/questions` (multipart `question` hoặc JSON) | `QaController` `compose()` L92, `ask()` L101, `askJson()` L110 | `BlogWriteService.create(me, "QA", …)` L129 (dùng chung 1.5) | Implemented |
| 1.15 | Update Question (Cập nhật câu hỏi) | Member (người hỏi) | `blog-write.js` (`/qa/{id}/edit`) `start()` L147, submit L859 | `GET /api/questions/{id}/edit`; `PUT /api/questions/{id}` | `QaController` `editData()` L124, `update()` L130, `updateJson()` L139 | `BlogWriteService` `editData()` L263, `update()` L285 (dùng chung 1.6) | Implemented |
| 1.16 | Delete Question (Xóa câu hỏi) | Member (người hỏi) | `blog-detail.js` (`data-kind="QA"`) L775 → `API.remove` L821 | `DELETE /api/questions/{id}` | `QaController` `delete()` L153 | `BlogActionService.deleteBlog(me, "QA", id)` L178 (dùng chung 1.7) | Implemented |
| 1.17 | Browse Questions (Duyệt câu hỏi) | Guest, Member | `pages/qa.js` `loadList()` L225, `ensureOverview()` L441 | `GET /api/questions?q=&topicIds=&status=&sort=&page=`; `GET /api/questions/overview` | `QaController` `list()` L72, `overview()` L85 | `qa/QaService` `list()` L52, `overview()` L64 → `QaRepository`, `BlogFeedRepository` | Implemented |
| 1.18 | View Question Details (Xem chi tiết câu hỏi) | Guest, Member | `blog-detail.js` `load()` L124 (`data-kind="QA"`) | `GET /api/questions/{id}`; nhánh 5a: `PUT /api/questions/{id}/best-answer` | `QaController` `detail()` L148, `best()` L201 | `BlogDetailService.detail(id, me, "QA")` L54; `BlogActionService.chooseBest()` L199 | Implemented (khác SRS, §4.2) |
| 1.19 | Submit Answer (Gửi câu trả lời) | Member | `blog-detail.js` submit L975 → `API.comment` L995 | `POST /api/questions/{id}/answers` `{content, parentId}` | `QaController` `answer()` L192 | `BlogActionService.comment(me, "QA", …)` L238 (dùng chung 1.8) | Implemented |
| 1.20 | Update Answer (Cập nhật câu trả lời) | Member (người viết) | `blog-detail.js` `saveEdit()` L697 | `PUT /api/comments/{id}` (endpoint chung với 1.9) | `BlogDetailController` `updateComment()` L143 | `BlogActionService.updateComment()` L279 | Implemented |
| 1.21 | Delete Answer (Xóa câu trả lời) | Member (người viết) | `blog-detail.js` L775 → L899 | `DELETE /api/comments/{id}` (endpoint chung với 1.10) | `BlogDetailController` `deleteComment()` L154 | `BlogActionService.deleteComment()` L395 (gỡ đánh dấu câu trả lời hay nhất, thu lại +5) | Implemented |
| 1.23 | View Notifications (Xem thông báo) | Member (mọi tài khoản đã đăng nhập) | `components/site-header.js` `check()` L379 (đếm, poll); `components/notif-panel.js` `load()` L62, `markOne()` L207, đánh dấu tất cả L218; `pages/notifications.js`; `lib/live.js` (SSE) | `GET /api/me/notifications?page=&unread=`; `GET …/summary?after=&seen=`; `POST …/read`; `POST …/{id}/read`; `GET /api/me/live` | `notification/NotificationController` `list()` L34, `summary()` L42, `read()` L49, `readOne()` L57; `common/live/LiveController.live()` L31 | `NotificationService` `list()` L70, `summary()` L84, `markRead()` L94, `markOneRead()` L104 → `NotificationRepository`; nguồn thông báo: `NotificationService.send()` L57 → `LiveEvents.publish()` | Implemented |
| 1.25 | View Conversations (Xem danh sách tin nhắn) | Member | `pages/messages.js` L700 (danh sách), L243/L888/L1663 (mở hội thoại); `site-header.js` (số chưa đọc) | `GET /api/me/chats?box=&page=`; `GET …/counts`; `GET …/{id}`; `GET …/with/{userId}`; `GET …/{id}/messages`; `GET …/{id}/updates`; `POST …/{id}/read`; `DELETE …/{id}` | `chat/ChatController` `list()` L63, `counts()` L70, `open()` L75, `openWith()` L184, `older()` L81, `updates()` L89, `read()` L161, `clear()` L178 | `chat/ChatService` `list()` L264, `counts()` L287, `open()` L292, `openWith()` L302, `older()` L321, `updates()` L337, `markRead()` L835, `clear()` L883 → `ChatRepository` | Implemented |
| 1.26 | Send Message (Gửi tin nhắn) | Member | `messages.js` L1542–L1548 (`sendChat`, `sendChatTo`); mã hóa trước khi gửi: `lib/chat-crypto.js` | `POST /api/me/chats/{id}/messages`; `POST …/with/{userId}/messages`; `POST …/{id}/typing` | `ChatController` `send()` L96, `sendTo()` L190, `typing()` L135 | `ChatService` `send()` L384, `sendTo()` L378, `typing()` L716 → `ContentFilter`, `ChatRepository`, `LiveEvents`; sau commit `ChatPushNotifier.onMessageSent()` (@Async); `ChatEmailNotifier.run()` (@Scheduled) | Implemented |
| 1.27 | Respond to Message Request (Phản hồi lời mời nhắn tin) | Member | `messages.js` L2449 (accept), L2460 (decline) | `POST /api/me/chats/{id}/accept`; `POST …/{id}/decline`; `DELETE …/{id}` (xóa lời mời = từ chối) | `ChatController` `accept()` L167, `decline()` L172, `clear()` L178 | `ChatService` `accept()` L852, `decline()` L868, `clear()` L883 | Implemented |
| 1.28 | Edit, Recall or React to a Message (Sửa, thu hồi hoặc thả cảm xúc tin nhắn) | Member | `messages.js` L1755/L1759 (sửa), L1787 (thu hồi), L1806 (cảm xúc) | `PUT /api/me/chats/{id}/messages/{messageId}`; `DELETE …/messages/{messageId}`; `PUT\|DELETE …/messages/{messageId}/reaction` | `ChatController` `edit()` L108, `recall()` L115, `react()` L121, `unreact()` L128 | `ChatService` `edit()` L594, `recall()` L638, `react()` L680 | Implemented |
| 1.29 | Block Member (Chặn thành viên) | Member | `messages.js` L2468, L2474, L2521 | `POST\|DELETE /api/me/chats/blocks/{userId}`; `GET …/blocks` | `ChatController` `block()` L209, `unblock()` L215, `blocks()` L204 | `ChatService` `block()` L908, `unblock()` L917, `blocks()` L926 | Implemented |
| 1.30 | Report Message (Báo cáo tin nhắn) | Member | `messages.js` L2582 | `POST /api/me/chats/messages/{messageId}/report` | `ChatController` `report()` L197 | `ChatService.reportMessage()` L942 → `ContentReportService.report()` (đích MESSAGE), `ChatRepository.insertEvidence` (tin đã mã hóa), tùy chọn `ChatRepository.block` | Implemented |
| 1.31 | Set Up Message Encryption (Thiết lập mã hóa đầu cuối) | Member | `messages.js` L275, L457, L471, L499 + `lib/chat-crypto.js` (Web Crypto, IndexedDB) | `GET /api/me/chats/keys/me`; `POST …/keys`; `GET …/keys/{keyId}` | `ChatController` `myKey()` L223, `createKey()` L228, `key()` L234 | `chat/ChatKeyService` `myKey()` L66, `create()` L72, `key()` L112 → `ChatRepository` | Implemented |
| 1.32 | Send Photos, Video or Voice Message (Gửi ảnh, video hoặc tin nhắn thoại) | Member | `pages/chat-media.js` L708 (tải file đã mã hóa), sau đó gửi tin như 1.26 | `POST /api/me/chats/{id}/files`; `GET …/{id}/files/{fileId}` | `ChatController` `upload()` L142, `file()` L150 | `ChatService` `upload()` L737 (→ `MediaStorage.put`, `ChatRepository.insertFile`), `file()` L809 | Implemented |
| 1.33 | Configure Message Notifications (Cài đặt thông báo tin nhắn) | Member | `pages/chat-notify.js` L155; `lib/push.js` L78–L81; service worker `static/sw.js` | `GET\|PUT /api/me/chats/notify/settings`; `GET …/push-key`; `POST\|DELETE …/push-subscriptions` | `chat/notify/NotifyController` `settings()` L33, `updateSettings()` L39, `pushKey()` L45, `subscribe()` L51, `unsubscribe()` L58 | `NotifyService` `settings()` L56, `updateSettings()` L60, `pushKey()` L73, `subscribe()` L78, `unsubscribe()` L111 → `NotifyRepository`, `PushSubscriptionRepository` | Implemented |

Bằng chứng kiểm thử: mỗi UC 1.1–1.21 có một class trong `src/test/java/com/sep490/vsa/usecase/` (vd.
`feed/BrowsePersonalizedFeedTest`, `qa/ViewQuestionDetailsTest`, `answer/DeleteAnswerTest`, `report/SubmitContentReportTest`,
`saved/BrowseFavoritesTest`). Thông báo: `NotificationControllerTest`, `NotificationServiceTest`,
`ScanNotificationFlowTest`. Tin nhắn: `ChatFlowTest`, `ChatEncryptionFlowTest`, `ChatFilesFlowTest`, `ChatLiveFlowTest`,
`ChatServiceSendTest`… Chưa có UC nào trong phạm vi bị đánh giá "Partially", "Not Implemented" hay "Cannot Verify"
ở mức Phase 1. Trạng thái sẽ được xác nhận lại theo từng bước luồng khi truy vết ở Phase 3.

## 3. Các UC dùng chung luồng (đề xuất dùng `ref`)

Code dùng một method cho cặp Blog/Hỏi-Đáp và phân biệt bằng tham số `kind` ("POST" / "QA"):

| Luồng dùng chung | Blog | Hỏi-Đáp | Khác biệt |
|---|---|---|---|
| `BlogWriteService.create(me, kind, …)` | 1.5 | 1.14 | Endpoint, tên part multipart (`post`/`question`), thông báo trả về |
| `BlogWriteService.update(me, kind, id, …)` | 1.6 | 1.15 | Như trên |
| `BlogActionService.deleteBlog(me, kind, id)` | 1.7 | 1.16 | Thông báo "Đã xóa bài viết." / "Đã xóa câu hỏi." |
| `BlogDetailService.detail(id, me, kind)` | 1.4 | 1.18 | 1.18 có thêm nhánh chọn câu trả lời hay nhất (`chooseBest`); câu hỏi không có đánh giá sao |
| `BlogActionService.comment(me, kind, id, req)` | 1.8 | 1.19 | Endpoint `/comments` / `/answers` |
| `BlogActionService.updateComment(me, id, req)` | 1.9 | 1.20 | Cùng endpoint `PUT /api/comments/{id}` |
| `BlogActionService.deleteComment(me, id)` | 1.10 | 1.21 | 1.21: gỡ đánh dấu câu trả lời hay nhất, thu lại +5 |
| `ContentReportService.report(...)` | 1.11 | 1.30 | 1.30 đi qua `ChatService.reportMessage` và lưu bằng chứng tin đã mã hóa |

Cách đề xuất: vẽ đầy đủ cho UC Blog, còn UC Hỏi-Đáp vẽ biểu đồ ngắn với `ref` sang luồng chung và ghi rõ chỗ khác. Hoặc vẽ
riêng từng UC nếu báo cáo yêu cầu mỗi UC một biểu đồ độc lập.

## 4. Khác biệt giữa SRS và implementation (mức Phase 1)

### 4.1. Đánh số Use Case

- Bản SRS chính (`Report-3_Software Requirement Specification.docx`, 24/11) đánh số Hỏi-Đáp là **1.11–1.18** (Submit
  Question 1.11 … Delete Answer 1.18).
- Danh sách bạn đưa và bản bổ sung 26/11 chèn 1.11 Submit Content Report, 1.12 Add Item to Favorites, 1.13 Browse
  Favorites, nên Hỏi-Đáp thành **1.14–1.21**. Tài liệu này dùng số mới.
- Report 4 (SDS, 27/11) mục II đang có chỗ cho biểu đồ "1.2 Browse Personalized Feed" … "1.20 Delete Answer" (số lệch một
  vì 1.1 là Class Diagram). Danh sách đó thiếu **Browse Favorites** và **Browse Questions**.

### 4.2. Nội dung

| UC | SRS ghi | Code hiện tại |
|---|---|---|
| 1.4, 1.18 | Thanh thao tác "Thích · N", "Lưu", "Bình luận", "Báo cáo" | "Lưu" và "Báo cáo" nằm trong nút "…" ở góc bài (`lib/post-menu.js`, quyết định 30/11/2026) |
| 1.4, 1.18 | Bình luận / câu trả lời "cũ nhất trước" | Server xếp: câu trả lời hay nhất → nhiều đánh giá 4–5★ (từ `rating_min_count`) → cũ nhất (`CommentOrder`, `Ratings.helpfulForOrder`, quyết định 11/12/2026). (chưa commit) Trình duyệt có thêm "Phù hợp nhất / Mới nhất" (`lib/comment-order.js`) |
| 1.3, 1.4, 1.8 | Không có | "Đánh giá từ cộng đồng" (09/12/2026): `PUT\|DELETE /api/blogs/{id}/rating`, `/api/comments/{id}/rating`; Blog thêm sắp xếp `RATING` "Đánh giá cao" (`BlogFeedQuery.Sort` L23). Không thuộc UC nào trong SRS |
| 1.11 | Trigger gồm cả review trên Map và review sự kiện | Các đường đó đi qua `MapController` / `EventController` (feature place, event), không qua `BlogActionService`. Một biểu đồ cho 1.11 nên chọn một đường chính (bài viết/bình luận) và dùng `ref` cho các đường còn lại |
| 1.12 | Một thao tác "Lưu" | Năm endpoint và năm service khác nhau theo loại mục (bài, câu hỏi, địa điểm, cẩm nang, mẫu câu) |

Bản sửa UC 1.1–1.10 (24/11) **khớp** với code ở phần "Chủ đề quan tâm" (xếp hạng theo chủ đề, lưu
`topicIds` cùng khu vực và giai đoạn trong một transaction). Bản tiếng Anh cũ trong SRS chính thì chưa có phần này.

## 5. Gợi ý chọn UC cho Phase 2

Report 4 yêu cầu chọn 2–3 bộ thiết kế có nhiều tích hợp nhất. Ba ứng viên thể hiện được nhiều khía cạnh nhất:

1. **1.5 Create Post**: kiểm tra ngoài transaction, `TransactionTemplate`, afterCommit, quét ảnh/video bất đồng bộ
   (OpenAI, Gemini), OpenStreetMap, lưu file local/R2, điểm thưởng, thông báo, SSE.
2. **1.11 Submit Content Report**: thứ tự khóa dòng, ngưỡng tự ẩn, khóa quyền báo cáo, nhiều nhánh lỗi nghiệp vụ.
3. **1.26 Send Message**: bộ lọc từ khóa/liên kết, các giới hạn, lời mời và E2EE, Web Push sau commit (`@Async`
   `@TransactionalEventListener`), thư điện tử định kỳ, SSE.

UC đơn giản phù hợp làm mẫu đầu tiên: 1.3 Browse Posts hoặc 1.9 Update Comment.
