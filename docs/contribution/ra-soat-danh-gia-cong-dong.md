# Rà soát hệ thống đánh giá sao: Community-based Content Rating

Báo cáo phân tích, 09/12/2026. Phạm vi: chấm sao 1–5 cho bài viết, câu hỏi, bình luận, câu trả lời, phản hồi (V31).
Lần này chỉ làm **READ → ANALYZE → VALIDATE → DESIGN → PROPOSE**: không sửa code, database, migration; không commit.
Bản phân tích gốc của tính năng: `docs/contribution/danh-gia-bai-viet-va-binh-luan.md` (BR-R01–R16, UC 1.22–1.24).

> **10/12/2026:** Phase 1 và hai quy tắc R1/R2 của Phase 2 đã được làm (chưa commit). Trạng thái từng mục và các test đã
> chạy nằm ở **mục H**. Các mục 0–G bên dưới giữ nguyên như lúc rà soát; số dòng code trích trong đó là của bản 09/12.

Ký hiệu dùng trong báo cáo:

| Ký hiệu | Nghĩa |
|---|---|
| **[OK]** | Verified Existing Implementation: đã đọc code (và test) xác nhận đúng |
| **[LỖI]** | Identified Defect: sai so với yêu cầu, có bằng chứng |
| **[RỦI RO]** | Potential Risk: chưa sai, nhưng có kịch bản gây hại |
| **[CẢI TIẾN]** | Proposed Improvement |
| **[CHỐT]** | Business Decision Required: cần nhóm hoặc người dùng quyết |

---

## 0. Tóm tắt điều hành

- Phần lõi đã làm **đúng và chắc**: phân quyền, chặn tự chấm ở Service, mỗi người một lượt (khóa chính + upsert), chỉ
  tính tài khoản ACTIVE lúc đọc, Bayesian ranking, không N+1, thứ tự khóa không sinh deadlock, ẩn danh người chấm.
  **Không có lỗi CRITICAL.** Đã chạy: 561 test Java (gồm `RatingFlowTest` 5/5) và 37 test Node, tất cả qua.
- Vấn đề lớn nhất là **ngữ nghĩa**: chữ "Độ tin cậy", icon khiên `verified_user` và huy hiệu đầu bài khiến người đọc hiểu
  là **đã được xác minh** (RT-01, HIGH). Sửa được chỉ ở nhãn hiển thị, giữ nguyên API.
- Lỗ hổng toàn vẹn đáng kể nhất nằm **ngoài** module: một hộp thư Gmail tạo được nhiều tài khoản (`a+1@…`, `a.b@…`), nên
  3 tài khoản phụ đủ gắn nhãn "thấp" kèm cảnh báo công khai cho bất kỳ bài nào, hoặc tự nâng điểm bài mình (RT-02, HIGH).
  Có cách chặn rẻ, không đổi schema (so hộp thư đã chuẩn hóa lúc ghi).
- Lỗi kỹ thuật thật: bấm hai sao liên tiếp gửi hai request song song, phản hồi về sai thứ tự sẽ **ghi đè** điểm mới bằng
  điểm cũ trên trang (RT-03); `{"stars": 4.9}` bị **cắt thành 4** im lặng (RT-09, đã kiểm bằng Jackson 2.17.2).
- Cấu hình `rating_min_count` hiện cho phép **1–2**, trái lý do thiết kế và làm lộ số sao của một người qua biểu đồ (RT-04).
- Cần chốt: **bỏ chấm sao câu hỏi** (khuyến nghị, RT-05); cách xử lý **sửa bài sau khi đã có lượt chấm** (khuyến nghị
  Option A, RT-06); hàng chờ Moderator cho nội dung bị chấm thấp (RT-07).
- **Thời điểm thuận lợi**: toàn bộ code chấm sao **chưa commit, chưa deploy**, nên đổi API contract lúc này gần như không tốn
  gì (app di động, site thật chưa dùng). Nhưng **V31 đã áp lên database chung**: tuyệt đối không sửa file V31; mọi thay đổi
  schema đi vào V32 trở đi.

### 0.1 Đính chính tiền đề của yêu cầu

| Tiền đề trong yêu cầu | Thực tế (đã kiểm) |
|---|---|
| Có `V28__assistant.sql`, `V26_1__…` | Không còn. Thư mục hiện có V26 (FAQ), V27, **V28 = collation từ khóa cấm**, V29 số khẩn cấp, **V30 = Trợ lý**, V31 chấm sao. `V26_1` đã bỏ; `target/classes/db/migration` cũng sạch (không còn bản cũ gây trùng số). |
| Khoảng cấu hình đề xuất 3–20 là "mới" | Code đang chạy là **1–20** (`AdminConfigService.java:207-211`, `Ratings.java:27-28,67-70`). |
| Cần bổ sung Bayesian ranking | **Đã có**, đúng công thức (C = 3, M = 3) và đúng thứ tự phụ (`Ratings.blogOrder`, `Ratings.java:106-110`). |
| Cần tách nhãn sao theo loại nội dung | **Đã tách một phần**: câu hỏi có bộ nhãn riêng và không có cảnh báo (`rating.js:18-24,139`). Chưa tách câu trả lời với bình luận/phản hồi. |
| Cần kiểm tra BR-08 với ON DELETE CASCADE | App **không bao giờ xóa cứng** `users` ("Xóa tài khoản" là ẩn danh hóa, status DELETED), nên CASCADE trên `user_id` chỉ chạy khi dọn tay hoặc trong test. Không mâu thuẫn; chi tiết ở RT-10. |

---

## A. Hiện trạng (AS-IS)

### A.1 Thành phần và phụ thuộc

| Lớp | Thành phần | Vai trò (đã đọc code) |
|---|---|---|
| Luật dùng chung | `feature/blog/Ratings.java` | Hằng số (ngưỡng mặc định 3, kẹp 1–20, HIGH ≥ 4.0, LOW < 3.0, prior 3×3), `ACTIVE_RATER` (L38), `of()` tính average/level/needed/distribution (L83-88), `blogOrder()` cho sắp RATING (L106-110) |
| Controller | `BlogDetailController` L70-80 (bài), L120-131 (bình luận); `QaController` L173-183 (câu hỏi) | `PUT` thân `{stars}` / `DELETE`, trả `ApiResponse<Rating>` |
| Service ghi | `BlogActionService.rateBlog` L120-131, `rateComment` L285-296 | Kiểm tra theo thứ tự: tài khoản (L369-384) → số sao → khóa dòng bài (`FOR UPDATE OF b`) / bài rồi bình luận (L467-472, L492-498) → không phải của mình → upsert → đọc lại điểm |
| Service đọc | `BlogDetailService.detail` L73-80, L96-97; `BlogFeedService` L109-118; `QaService` L94-103; `HomeService` L391-402 | Gắn `rating` vào trang chi tiết, từng bình luận, thẻ Blog/Hỏi-Đáp/Trang chủ/`/for-you` |
| Repository | `BlogDetailRepository` L253-328 (upsert, `blogStars`, `commentRatings`, `myCommentStars`, `commentRating`), L407-413 (`blankComment` xóa lượt chấm); `BlogFeedRepository` L80 (sắp), L246-259 (`ratingsOf` theo lô), L262-264; `QaRepository` L89 | SQL thuần (JdbcTemplate), không entity JPA |
| DTO | `BlogDtos.Rating` L61-63 `{average, count, level, needed, mine, distribution}`; `RatingRequest(Integer stars)` L66 | Trường `rating` chỉ **thêm** vào `BlogCard`, `QuestionCard`, `FeedPost`, `BlogDetail`, `CommentNode` |
| Database | `V31__post_and_comment_ratings.sql` | `blog_ratings`, `comment_ratings`: PK (đối tượng, user), CHECK 1–5, FK CASCADE tới nội dung và `users`, index `user_id`; dòng `rating_min_count = 3` |
| Cài đặt | `SystemSettings.RATING_MIN_COUNT` L35-36; `AdminConfigService.SETTING_METADATA` L207-211 | Admin đổi trong 1–20 |
| Frontend | `lib/rating.js` (vẽ), `pages/blog-detail.js` L214-259, L465-519, L698-723, L788-803; `lib/feed-card.js` L121-130; `api/client.js` L75-77, L296-299; `blog.js` L51, `lib/qa-state.js` L8 | Khối "Độ tin cậy của bài viết", chip trên thẻ và bình luận, hàng sao mở tại chỗ, nút sắp "Đánh giá cao" |
| Test | `RatingFlowTest` (5 kịch bản, database riêng `asvsj_rating_test_20261209`), `src/test/js/rating.test.mjs` (11) | |

Không phụ thuộc vào: `PointService`, `NotificationService`, `FeaturedSnapshotService`, thứ tự bình luận (`CommentTree`
L62-65), activity log. **[OK]** BR-R16 đúng: sao không đụng điểm, thông báo, "Bài nổi bật".

### A.2 Luồng thực thi

**Ghi (PUT/DELETE `/api/blogs|questions/{id}/rating`)**

1. Spring Security: `PUT|DELETE /api/**` cần đăng nhập → khách nhận 401 trước khi vào controller.
2. `rateBlog`: `member(me)` đọc lại `users` → không phải USER hoặc không ACTIVE → 403 MSG18.
3. Không phải xóa và `stars` ngoài 1–5 (hoặc null) → 400 `BAD_STARS`.
4. `lockBlog(id) FOR UPDATE OF b`, lọc đúng loại (POST/QA), PUBLISHED, tác giả ACTIVE → không thì 404 MSG19.
5. Tác giả = người chấm → 400 `OWN_CONTENT`.
6. `INSERT … ON DUPLICATE KEY UPDATE stars, updated_at` hoặc `DELETE`.
7. Đọc lại phân bố sao của người chấm ACTIVE trong cùng transaction (READ COMMITTED) → `Ratings.fromStars` → trả về.

Bình luận đi cùng đường, chỉ khác bước 4 (khóa bài rồi khóa bình luận, bình luận phải PUBLISHED và tác giả ACTIVE).

**Đọc**: trang chi tiết gọi 1 truy vấn phân bố sao bài + 1 truy vấn tổng theo bình luận của cả bài + 1 truy vấn sao của
người xem cho cả bài; danh sách gọi 1 truy vấn `ratingsOf(ids)` theo lô. **[OK]** Không N+1.

**Sắp "Đánh giá cao"**: `ORDER BY (SUM+9)/(COUNT+3) DESC, COUNT DESC, created_at DESC, id DESC` bằng hai subquery tương
quan trên PK `(blog_id, user_id)`; phân trang bằng `LIMIT/OFFSET` ở server, trang dùng pager đánh số (không sắp ở
frontend). **[OK]**

### A.3 Đối chiếu quy tắc nghiệp vụ trong yêu cầu với code

| Quy tắc yêu cầu | Hiện trạng | Bằng chứng |
|---|---|---|
| BR-01 Chỉ USER + ACTIVE | **[OK]** khách 401, staff 403, tài khoản khóa: phiên bị hủy (`SessionUserRefreshFilter`) | `BlogActionService.java:375-383`; test `RatingFlowTest.java:161-164` |
| BR-02 Chặn tự chấm ở backend | **[OK]** sau khi khóa dòng | L126-128, L291-293; test L155-156, L189-190 |
| BR-03 Chỉ nội dung đang hiện | **[OK]** PUBLISHED, tác giả ACTIVE, đúng loại; bình luận ô trống → 404 | L467-472, L492-498; test L166-176, L214 |
| BR-04 Duy nhất | **[OK]** PK + upsert | V31 L13, L26; test L121-122 |
| BR-05 Vòng đời, idempotent | **[OK]** PUT lặp cùng sao cho cùng trạng thái; DELETE hai lần 200 | test L128 |
| BR-06 Ngưỡng hiện | **[OK]** nhưng khoảng 1–20 (xem RT-04) | `Ratings.java:84-87` |
| BR-07 Trung bình, mức | **[OK]** mức tính trên **số đã làm tròn** (3,95 → "4,0" → HIGH), khớp số hiển thị | `Ratings.java:85,95-100` |
| BR-08 Lọc trạng thái tài khoản | **[OK]** cho LOCKED; DELETED giữ dòng vĩnh viễn (RT-10) | `ACTIVE_RATER` L38; test L141-147 |
| Bayesian | **[OK]** | `Ratings.java:106-110`; test L217-247 |
| Ẩn danh | **[OK]** không API nào trả `user_id` người chấm; chỉ `mine` của chính người xem | grep toàn bộ `src/main` |

### A.4 Kết quả kiểm chứng đã chạy (09/12/2026, máy dev)

| Lệnh | Kết quả |
|---|---|
| `mvn -o test -Dtest=RatingFlowTest,FeedCardsFlowTest,HiddenAuthorFlowTest,QaFlowTest,CommentEditFlowTest,BlogDetailServiceTest,BlogFeedServiceTest,QaServiceTest,BlogActionService*Test` | **561 test, 0 fail, 0 error** (gồm `RatingFlowTest` 5/5 và các test hồi quy Thích, Báo cáo, Câu trả lời hay nhất, Xóa) |
| `node --test src/test/js/rating.test.mjs src/test/js/feed-card.test.mjs` | **37/37 qua** |
| Probe Jackson 2.17.2 (`ObjectMapper` mặc định như Spring Boot) với `record RatingRequest(Integer stars)` | `4.9` → `4`, `"5"` → `5`, `1e0` → `1`, `true` → lỗi 400 |

Không chạy: test toàn bộ dự án (đã biết lỗi "Too many connections" khi chạy hết, không liên quan); kiểm tra trên trình duyệt
(chưa có thay đổi giao diện để kiểm). Trạng thái Flyway của database chung lấy từ ghi chép của nhóm ngày 09/12/2026 (V1–V31),
lần này **không** truy vấn lại database chung.

---

## B. Gap Analysis

### B.1 Bảng tổng hợp

| ID | Vấn đề | Loại | Severity |
|---|---|---|---|
| RT-01 | Thuật ngữ "Độ tin cậy", icon khiên, huy hiệu đầu bài ngụ ý đã xác minh | [LỖI] nghiệp vụ | **HIGH** |
| RT-02 | Tài khoản phụ cùng hộp thư: dìm điểm, tự nâng điểm, vượt BR-02 | [RỦI RO] | **HIGH** |
| RT-03 | Hai request song song, phản hồi cũ ghi đè điểm mới trên trang | [LỖI] | MEDIUM |
| RT-04 | `rating_min_count` cho phép 1–2 | [LỖI] cấu hình | MEDIUM |
| RT-05 | Chấm sao câu hỏi: nhãn công khai "Bị đánh giá thấp" trên câu hỏi người mới | [CHỐT] | MEDIUM |
| RT-06 | Rating Staleness khi tác giả sửa nội dung; không có mốc "sửa lúc" đáng tin | [RỦI RO] + [CHỐT] | MEDIUM |
| RT-07 | Nội dung bị chấm thấp không tới được Moderator (mục tiêu M3 chưa đạt) | Thiếu chức năng | MEDIUM |
| RT-08 | Thiếu test: đồng thời, đổi cài đặt, làm tròn biên, Home, nội dung ẩn, tài khoản xóa, kiểu `stars` | Thiếu test | MEDIUM |
| RT-09 | `stars` số thực bị cắt, chuỗi được nhận | [LỖI] | LOW |
| RT-10 | Lượt chấm của tài khoản đã xóa nằm lại vĩnh viễn | [CẢI TIẾN] | LOW |
| RT-11 | Một bộ nhãn "chính xác" cho mọi loại bình luận; câu cảnh báo LOW mang tính khẳng định | [CẢI TIẾN] | LOW |
| RT-12 | Sắp "Đánh giá cao" xếp cả nội dung chưa đủ lượt (thẻ không có điểm) nên thứ tự khó hiểu | [CẢI TIẾN] | LOW |
| RT-13 | V31 đã áp lên database chung nhưng file chưa commit | [RỦI RO] triển khai | LOW |
| RT-14 | Tài liệu, SRS, CLAUDE.md, hợp đồng app di động chưa khớp | Tài liệu | LOW |

### B.2 Chi tiết

#### RT-01: Thuật ngữ ngụ ý "đã xác minh" (HIGH)

- **Description**: Giao diện gọi điểm sao là "Độ tin cậy" và trình bày như một chứng nhận.
- **Evidence**:
  - `lib/rating.js:26-30`: "Độ tin cậy cao / trung bình / thấp".
  - `lib/rating.js:122`: tiêu đề khối "Độ tin cậy của bài viết"; `:143` icon **`verified_user`** (khiên có dấu tích, nghĩa
    quen thuộc là "đã xác minh").
  - `pages/blog-detail.js:214-219`: huy hiệu "★ 4,3 · Độ tin cậy cao" đặt cạnh các huy hiệu chính thức ("Đã ghim", "Đã giải
    quyết"); `:515` tooltip "Chấm độ tin cậy của …".
  - `lib/rating.js:66`: tooltip chip "Độ tin cậy 4,3/5…"; `AdminConfigService.java:209` "(độ tin cậy)".
- **Root Cause**: Mục tiêu ban đầu được diễn đạt là "độ tin cậy của thông tin"; không có dòng nói rõ nguồn gốc điểm.
- **Business Impact**: Du học sinh mới có thể làm theo một hướng dẫn visa/thuế sai chỉ vì thấy "Độ tin cậy cao" và khiên
  xác minh; nhóm chịu rủi ro uy tín khi thông tin sai mang "nhãn" của hệ thống.
- **Technical Impact**: Không có; chỉ là chuỗi hiển thị. API giữ mã `HIGH | MEDIUM | LOW`.
- **Recommended Solution**: Đổi nhãn như mục C.2, icon `groups` (hoặc `reviews`), thêm một dòng miễn trừ trong khối:
  "Điểm phản ánh đánh giá của các thành viên, không phải kết quả xác minh thông tin." Không đổi tên trường API.

#### RT-02: Tài khoản phụ cùng hộp thư (HIGH)

- **Description**: Một người tạo được nhiều tài khoản từ một hộp thư rồi dùng chúng chấm sao.
- **Evidence**:
  - `RegistrationService.java:191,210`: kiểm tra trùng bằng `existsByEmailIgnoreCase(email)` **như người dùng gõ**.
  - `AuthRules.java:51` `mailbox()` bỏ "+tag" (mọi tên miền) và dấu chấm (gmail.com) **chỉ để đếm mã**; `AuthRules.java:20`
    `CODES_PER_DAY = 10` mỗi hộp thư / 24 giờ. Vậy một hộp Gmail tạo được tới 10 tài khoản mỗi ngày.
  - `Ratings.java:26`: 3 lượt là đủ hiện điểm và mức; `rating.js:139-141`: mức LOW hiện cảnh báo công khai.
  - `BlogActionService.java:126`: chặn tự chấm so `author_id`, không so hộp thư.
- **Root Cause**: Quy tắc "một người một tài khoản" không được ép ở bước đăng ký; module chấm sao tin vào `user_id`.
- **Business Impact**: (1) 3 tài khoản phụ gắn được nhãn "Cộng đồng đánh giá thấp" + cảnh báo lên bài **đúng** của người
  khác (bắt nạt, cạnh tranh). (2) Tác giả tự nâng bài mình lên "cao", vượt BR-02. Cùng lỗ hổng này đã có sẵn với Thích và
  với Báo cáo (quá 5 báo cáo thì bài **tự ẩn**), nên đây là rủi ro sẵn có của hệ thống, chấm sao chỉ làm nó lộ rõ hơn.
- **Technical Impact**: Admin khóa tài khoản phụ thì lượt mất tác dụng ngay (BR-08), nhưng không có gì giúp phát hiện.
- **Recommended Solution** (rule-based, không AI, không đổi schema; Phase 2):
  - R1: Lúc ghi, nếu `AuthRules.mailbox(email người chấm)` = `mailbox(email tác giả)` → 400 như tự chấm.
  - R2: Lúc ghi (đã khóa dòng bài nên các lượt chấm cùng nội dung chạy tuần tự), nếu một tài khoản khác cùng hộp thư đã
    chấm nội dung này → 400 "Mỗi hộp thư chỉ chấm một lần cho mỗi nội dung."
  - Gốc rễ (ngoài phạm vi chấm sao, **[CHỐT]**): từ chối đăng ký khi hộp thư đã chuẩn hóa đã có tài khoản; cần quyết cách xử
    lý các tài khoản trùng đang có. Đề xuất mở việc riêng vì nó cũng bảo vệ Báo cáo và điểm.

#### RT-03: Phản hồi cũ ghi đè điểm mới (MEDIUM)

- **Description**: Bấm 5★ rồi bấm ngay 2★ gửi hai request cùng lúc.
- **Evidence**: `blog-detail.js:867-874` `busy()` chỉ vô hiệu **nút vừa bấm**; bốn nút sao còn lại và "Bỏ đánh giá" vẫn bấm
  được. `ratePost` L241-248 và `rateComment` L250-259 nhận phản hồi nào thì vẽ phản hồi đó.
- **Root Cause**: Không giới hạn một request đang bay cho mỗi nội dung; không bỏ qua phản hồi cũ.
- **Business Impact**: Trang hiện "Bạn đã chấm 5 sao" trong khi server giữ 2★ (hoặc ngược lại, vì server xử lý theo thứ tự
  request tới, không theo thứ tự bấm). Người dùng mất niềm tin vào thao tác.
- **Technical Impact**: Dữ liệu server vẫn toàn vẹn (khóa dòng bài + PK), chỉ hiển thị sai đến lần tải sau.
- **Recommended Solution**: Khi một request chấm sao của một nội dung đang chạy, khóa **cả nhóm** sao và "Bỏ đánh giá" của
  nội dung đó (`aria-busy="true"`); thêm bộ đếm thứ tự theo nội dung, phản hồi nào không phải của request mới nhất thì bỏ.
  Đặt helper thuần trong `lib/rating.js` để có test Node.

#### RT-04: Ngưỡng hiện điểm cho phép 1–2 (MEDIUM)

- **Description**: Admin đặt được `rating_min_count` = 1 hoặc 2.
- **Evidence**: `AdminConfigService.java:211` khoảng `1, 20`; `Ratings.java:27,67-70` kẹp tối thiểu 1.
- **Root Cause**: Khoảng chọn rộng hơn lý do thiết kế ("1★ của một người không được biến bài thành bài 1,0 sao").
- **Business Impact**: Với 1, một lượt 1★ hiện ngay "1,0 · thấp" kèm cảnh báo; biểu đồ phân bố (BR-R13) cho thấy đúng số sao
  của **một người**, ai biết người đó vừa chấm là biết họ chấm gì, phá BR-R12 (ẩn danh).
- **Technical Impact**: Nhỏ.
- **Recommended Solution**: Khoảng 3–20 ở cả `SETTING_METADATA` và `Ratings.MIN_COUNT_FLOOR` (giá trị cũ 1–2 nếu có sẽ bị kẹp
  lên 3). Database chung đang là 3, không cần migration.

#### RT-05: Chấm sao câu hỏi (MEDIUM, [CHỐT])

- **Description**: Câu hỏi được chấm "độ rõ ràng"; điểm và mức hiện công khai.
- **Evidence**: `QaController.java:173-183`; `rating.js:18-30` (nhãn "Bị đánh giá thấp"); huy hiệu đầu câu hỏi
  `blog-detail.js:214-219`; sắp RATING trên Hỏi-Đáp `QaRepository.java:89`, `qa-state.js:8`.
- **Root Cause**: Dùng chung một luồng cho cả hai `blog_type`.
- **Business Impact**: Người hỏi phần lớn là người mới (giai đoạn PRE/ARR). Một huy hiệu "★ 2,3 · Bị đánh giá thấp" trên câu
  hỏi đầu tiên của họ làm giảm động lực hỏi, đúng điều Hỏi-Đáp cần nhất. Câu hỏi không chứa tuyên bố thông tin để kiểm chứng,
  nên điểm sao câu hỏi gần như không phục vụ mục tiêu "chất lượng thông tin". "Thích" và "Lưu" đã nói được "tôi cũng cần".
- **Technical Impact**: Bỏ thì gọn hơn: một biến thể nhãn, một cách sắp, hai endpoint ít đi.
- **Recommended Solution**: **Phương án Q-B (khuyến nghị)**: tắt chấm sao câu hỏi; vẫn chấm câu trả lời, bình luận, phản hồi
  dưới câu hỏi. Vì chưa deploy nên gỡ hẳn được `PUT|DELETE /api/questions/{id}/rating`, `QuestionCard.rating` và
  `sort=RATING` của Hỏi-Đáp mà không phá ai. Phương án Q-A (giữ, nhưng không hiện mức và không có huy hiệu cho câu hỏi) thì
  hiển thị thiên lệch và vẫn giữ độ phức tạp, không khuyến nghị. Dòng chấm câu hỏi đã có trong `blog_ratings` (nếu có, từ
  thử tay) chỉ nằm yên, không hiện; muốn xóa thì làm bằng V32 sau khi được đồng ý.

#### RT-06: Rating Staleness khi sửa nội dung (MEDIUM, [CHỐT])

- **Description**: BR-R15 giữ mọi lượt chấm khi tác giả sửa; lượt chấm bản cũ vẫn tính cho bản mới.
- **Evidence**: `BlogWriteRepository.java:230` chỉ đặt `is_edited = TRUE, updated_at = ?`; `BlogDetailRepository.java:393-396`
  tương tự cho bình luận; `blogs.updated_at` và `comments.updated_at` là `ON UPDATE CURRENT_TIMESTAMP` (V1), nên cũng nhảy khi
  bài bị ẩn, đổi trạng thái…: **không dùng được làm mốc "sửa lúc"**. `blog_ratings.updated_at` thì có sẵn.
- **Root Cause**: Không có cột "nội dung sửa lần cuối lúc".
- **Business Impact**: (a) Bài được sửa cho đúng vẫn mang cảnh báo thấp; (b) bài được "cao" rồi sửa thành sai vẫn hiện cao.
- **Technical Impact**: Xem bảng so sánh ở C.5.
- **Recommended Solution**: Option A có mốc thời gian (C.5): thêm `edited_at` (V32), hiện "Nội dung đã sửa sau N lượt đánh
  giá" và mời người đã chấm chấm lại. **Không** chọn Option B: tác giả sửa một dấu phẩy là xóa sạch điểm thấp của mình, tức
  là mở thêm một đường gian lận.

#### RT-07: Nội dung bị chấm thấp không tới Moderator (MEDIUM)

- **Description**: Mức LOW chỉ sinh cảnh báo cho người đọc.
- **Evidence**: Không có truy vấn nào của Moderator đọc `blog_ratings`/`comment_ratings`. Moderator chỉ gỡ được nội dung qua
  một hồ sơ báo cáo (`ReportCaseService.remove`, L158; `report_cases.ck_case_target` V1).
- **Root Cause**: Phạm vi giai đoạn 1 (F8 để sau, tài liệu gốc mục 4).
- **Business Impact**: Mục tiêu M3 ("bài mức thấp được Moderator xem lại") chưa đạt; bài visa/thuế sai có thể nằm lâu với
  cảnh báo mà không ai xử lý.
- **Recommended Solution**: Hàng chờ "Đánh giá thấp" tính khi đọc (giống `/moderator/merge`), bảng nhỏ `rating_reviews` ghi
  "đã xem" (V32); Moderator xử lý theo quy trình hiện có. Thiết kế ở C.6.

#### RT-08: Thiếu test (MEDIUM)

- **Evidence**: `RatingFlowTest` có 5 kịch bản, không có: đồng thời, đổi `rating_min_count`, biên làm tròn, nội dung bị
  HIDDEN/REMOVED, bình luận của tác giả bị khóa, tài khoản DELETED, Trang chủ/`/for-you`, kiểu `stars` lạ, sắp ổn định khi
  bằng điểm; không có test nào cho thứ tự phản hồi ở trang.
- **Recommended Solution**: Ma trận test ở phụ lục 1.

#### RT-09: `stars` số thực hoặc chuỗi (LOW)

- **Evidence**: `BlogDtos.java:66` `RatingRequest(Integer stars)`; Jackson mặc định `ACCEPT_FLOAT_AS_INT` và cho ép chuỗi
  sang số; dự án không tự cấu hình `ObjectMapper` (đã grep). Probe: `4.9` → 4.
- **Business Impact**: Client lỗi gửi 4,9 thành 4★ mà không ai biết; trái BR-R04 "số nguyên 1–5".
- **Recommended Solution**: Nhận `JsonNode stars` trong `RatingRequest` và chỉ chấp nhận số nguyên JSON (`isIntegralNumber`,
  không phải chuỗi) trong 1–5; giữ thông báo `BAD_STARS`. Không đổi cấu hình Jackson toàn cục (ảnh hưởng mọi API khác).

#### RT-10: Lượt chấm của tài khoản đã xóa (LOW)

- **Evidence**: `ProfileService.deleteAccount` (khoảng L205-222) xóa quest, trợ lý, chủ đề quan tâm… nhưng không xóa
  `blog_ratings`/`comment_ratings`. Admin không đổi được trạng thái DELETED (`AdminUserService`), nên các dòng này không bao giờ
  được tính lại.
- **Business Impact**: Không sai số liệu (đã bị lọc), nhưng giữ dữ liệu hành vi không còn mục đích, gắn với một id đã ẩn danh.
- **Recommended Solution**: [CHỐT] Xóa hai loại dòng này trong transaction "Xóa tài khoản" (data minimization). Phân biệt rõ:
  LOCKED = giữ, không tính, mở khóa thì tính lại; DELETED = xóa lượt chấm; xóa cứng `users` = CASCADE (app không làm).

#### RT-11: Nhãn sao theo loại nội dung; câu cảnh báo (LOW)

- **Evidence**: `rating.js:192-203` bình luận và phản hồi dùng `STAR_LABELS` "chính xác"; một phản hồi xã giao ("Cảm ơn bạn")
  bị chấm "độ chính xác". `rating.js:140` cảnh báo "Nhiều thành viên đánh giá thông tin trong bài này **chưa chính xác**" nói
  thay cộng đồng một nhận định cụ thể.
- **Recommended Solution**: Ba bộ nhãn (bài viết, câu trả lời, bình luận/phản hồi) ở C.2; câu cảnh báo trung lập theo đề xuất
  của yêu cầu.

#### RT-12: Sắp theo đánh giá và nội dung chưa đủ lượt (LOW)

- **Evidence**: `Ratings.blogOrder` dùng mọi lượt; thẻ dưới ngưỡng không có chip (`rating.js:63-64`). Một bài 1 lượt 5★ (3,5)
  đứng trên bài chưa ai chấm (3,0) mà người xem không thấy vì sao.
- **Ý kiến**: Đây là **đúng chủ đích** của Bayesian (lượt ít thì bị kéo về 3,0), không phải lỗi; ẩn bài dưới ngưỡng khỏi cách
  sắp này sẽ giấu gần hết nội dung của một cộng đồng 100–200 người.
- **Recommended Solution**: Giữ nguyên công thức; thêm một dòng giải thích dưới nút sắp: "Xếp theo đánh giá của cộng đồng, bài
  ít lượt được tính gần mức trung bình."

#### RT-13: V31 đã áp lên database chung nhưng chưa commit (LOW)

- **Evidence**: `git status`: `V31__post_and_comment_ratings.sql`, `Ratings.java`, `RatingFlowTest.java`, `rating.js` là file
  chưa theo dõi; ghi chép nhóm: database chung V1–V31 từ 09/12/2026.
- **Technical Impact**: Ai bật Flyway trỏ vào database chung bằng code chưa có V31 sẽ gặp "Detected applied migration not
  resolved locally: 31". Đổi nội dung V31 bây giờ làm lệch checksum đã lưu trên database chung.
- **Recommended Solution**: Coi V31 là bất biến; commit nguyên văn cùng code; mọi thay đổi schema dùng V32+. Kế hoạch ở phụ lục 2.

#### RT-14: Tài liệu (LOW)

- CLAUDE.md và tài liệu gốc gọi tính năng là "Đánh giá độ tin cậy"; SRS chưa có UC 1.22–1.24; từ điển bảng chưa có hai bảng
  mới; hợp đồng app di động chưa có trường `rating`. Cập nhật sau khi chốt các mục [CHỐT].

### B.3 Đã kiểm, không có vấn đề

| Mục | Kết luận |
|---|---|
| Khóa và deadlock | Chấm sao: dòng bài X → dòng bình luận X → khóa S trên `users` của người chấm (FK). Admin khóa tài khoản: `system_settings` → bài người đó từng bình luận (theo id) → `users` X. Hai thứ tự không tạo vòng. "Xóa tài khoản" cùng thứ tự. |
| Đồng thời cùng người | Hai PUT của một người trên một nội dung chạy tuần tự nhờ khóa dòng bài; PK không cho dòng thứ hai. |
| Ẩn, gỡ, xóa | HIDDEN/REMOVED giữ lượt chấm, khôi phục thì hiện lại; xóa bài hay bình luận không phản hồi: CASCADE; bình luận có phản hồi thành ô trống: xóa lượt chấm (`BlogDetailRepository.java:411`) và `rating = null` (`CommentTree.java:129-131`). |
| Hiệu năng | Không N+1; PK phục vụ mọi truy vấn theo nội dung; `idx_*rating_user` phục vụ FK và truy vấn theo người chấm (dùng cho R2 ở Phase 2). **Không cần thêm index** ở quy mô này. |
| Phân trang | Thứ tự phụ `created_at DESC, id DESC` nên mỗi lần đọc là xác định; điểm đổi giữa hai trang làm bài dịch trang, giống hệt sắp "Nhiều thích". |
| Mã lỗi | 400 (sao sai, tự chấm), 401, 403 MSG18, 404 MSG19; thông điệp tiếng Việt thống nhất. |

### B.4 Phản biện một số yêu cầu

| Yêu cầu | Ý kiến | Đề xuất thay thế |
|---|---|---|
| Configurable Rate Limiting cho chấm sao | Chấm sao không sinh thông báo, điểm hay nội dung; spam chỉ là ghi đè một dòng của chính mình. Thêm giới hạn bây giờ là YAGNI. | Chỉ thêm khi Phase 3 gắn điểm vào sao. |
| Optional Rating Reason (bảng + API) cho 1–2★ | Thêm ma sát, thêm bảng, ít giá trị khi mỗi bài chỉ có vài lượt. Sai nghiêm trọng đã có kênh "Báo cáo → Sai sự thật". | Sau khi chấm 1–2★, hiện một dòng "Thông tin sai nghiêm trọng? Báo cáo để Moderator xem." mở hộp báo cáo sẵn có. Không bảng mới. |
| Version-based Rating (Option C) | Quá tay cho đồ án 100–200 người: thêm cột phiên bản, logic tổng hợp theo phiên bản, khó giải thích cho người dùng. | Option A có `edited_at` (C.5). |
| Màn hình Moderator/Admin xem ai chấm gì | Đi ngược BR-R12 và chưa có nhu cầu đã chứng minh. | R1/R2 chặn lúc ghi; hàng chờ chỉ hiện tín hiệu tổng hợp. Nếu sau này cần xem từng người chấm thì ghi activity log mỗi lần xem. |
| Polymorphic `ratings` | Đồng ý không làm: hai bảng giữ FK thật. | Giữ nguyên. |
| Ưu tiên nội dung visa, cư trú, tài chính | Làm được **không cần danh mục mới**: chủ đề sẵn có "Visa và cư trú", "Thủ tục giấy tờ", "Việc làm thêm", "Ngân hàng và tiền", "Cảnh báo lừa đảo", "Y tế" (V1 L804-808). | Danh sách tên chủ đề trong `application.properties`, như `app.quests.interest.blog-topics`; Moderator đổi tên chủ đề thì trang cảnh báo như `usedBy` hiện có. |

---

## C. Giải pháp đề xuất (TO-BE)

### C.1 Định hướng

**Community-based Information Quality Rating**: hệ thống tổng hợp đánh giá chủ quan của thành viên để người đọc tham khảo,
**không** xác nhận nội dung đúng. Ba tín hiệu tách bạch:

| Tín hiệu | Nghĩa | Ai thấy | Hệ quả |
|---|---|---|---|
| Thích | Đồng tình, cảm ơn | Mọi người (số) | "Bài nổi bật" |
| Đánh giá sao | Cộng đồng thấy thông tin tốt đến đâu | Mọi người (từ ngưỡng) | Sắp "Đánh giá cao", cảnh báo trung lập, hàng chờ Moderator (Phase 2) |
| Báo cáo | Có dấu hiệu vi phạm | Chỉ Moderator | Hồ sơ xử lý, tự ẩn quá 5 |
| Câu trả lời hay nhất | Người hỏi thấy đã giải quyết | Mọi người | +5 điểm |

### C.2 Thuật ngữ và nhãn (chỉ đổi hiển thị, API giữ `HIGH | MEDIUM | LOW`)

| Hiện tại | Đề xuất |
|---|---|
| Khối "Độ tin cậy của bài viết", icon `verified_user` | "Đánh giá từ cộng đồng", icon `groups` |
| Độ tin cậy cao / trung bình / thấp | Cộng đồng đánh giá cao / trung bình / thấp |
| Huy hiệu "★ 4,3 · Độ tin cậy cao" | "★ 4,3 · Cộng đồng đánh giá cao" (vẫn dẫn tới khối) |
| (không có) | Dòng miễn trừ: "Điểm phản ánh đánh giá của các thành viên, không phải kết quả xác minh thông tin." |
| Cảnh báo LOW "Nhiều thành viên đánh giá thông tin… chưa chính xác…" | "Nội dung này nhận được đánh giá thấp từ cộng đồng. Bạn nên đối chiếu với các nguồn thông tin chính thức trước khi áp dụng." |
| Tooltip "Chấm độ tin cậy của bình luận này", "Độ tin cậy 4,3/5…" | "Đánh giá bình luận này", "Cộng đồng đánh giá 4,3/5 từ 12 lượt" |

Nhãn sao theo loại nội dung (một hệ thống, ba bộ chữ):

| Sao | Bài viết: chất lượng thông tin | Câu trả lời: chất lượng câu trả lời | Bình luận, phản hồi: giá trị đóng góp |
|---|---|---|---|
| 1 | Kém: có dấu hiệu sai lệch hoặc gây hiểu lầm | Sai hoặc không trả lời đúng câu hỏi | Sai hoặc gây hiểu lầm |
| 2 | Chưa tốt: thiếu hoặc nhiều điểm chưa chính xác | Thiếu, nhiều điểm chưa đúng | Ít giá trị thông tin |
| 3 | Trung bình: có giá trị nhưng cần kiểm chứng thêm | Giúp được một phần, cần kiểm chứng | Có ích một phần |
| 4 | Tốt: chất lượng tốt, còn vài điểm cần bổ sung | Đúng và hữu ích | Bổ sung hữu ích |
| 5 | Rất tốt: đầy đủ, rõ ràng, có cơ sở đáng tin | Đúng, đầy đủ, có nguồn | Bổ sung rất giá trị, có cơ sở |

Câu hỏi: không chấm (Q-B). Nếu nhóm chọn giữ (Q-A): giữ bộ nhãn rõ ràng hiện có, bỏ huy hiệu đầu câu hỏi và bỏ chữ "Bị đánh giá
thấp".

### C.3 Quy tắc mới hoặc sửa (tóm tắt; danh sách đầy đủ ở mục F)

- `stars` phải là **số nguyên JSON** 1–5.
- Ngưỡng hiện 3–20.
- Mức tính trên **trung bình đã làm tròn một chữ số** (đang làm, nay ghi thành luật): 3,95 hiện "4,0" và là cao.
- Trang chỉ có **một request chấm sao đang chạy** cho mỗi nội dung và luôn hiện trạng thái của request mới nhất.
- Phase 2: chặn chấm từ tài khoản cùng hộp thư với tác giả hoặc với người đã chấm; mốc `edited_at`; hàng chờ Moderator.

### C.4 Luồng ghi sau Phase 1

1. Người dùng bấm sao → trang khóa nhóm sao của nội dung đó, ghi `seq` mới.
2. Server: như A.2, thêm bước đọc `stars` nghiêm ngặt (số nguyên JSON).
3. Phản hồi về: `seq` cũ → bỏ; `seq` mới → vẽ lại, mở khóa nhóm sao, giữ focus.

### C.5 Sửa nội dung sau khi đã có lượt chấm

| Tiêu chí | Option A: giữ + mốc sửa | Option B: xóa khi sửa | Option C: theo phiên bản |
|---|---|---|---|
| Data integrity | Tốt: không mất dữ liệu; biết lượt nào trước lần sửa | Kém: sửa chính tả cũng xóa; tác giả "giặt" điểm thấp bằng một lần sửa | Tốt nhất về lý thuyết |
| Độ phức tạp | Thấp: 1 cột `edited_at` ở `blogs` và `comments`, 1 dòng chữ | Thấp về code, nhưng phải định nghĩa "sửa đáng kể" (rất khó) | Cao: cột phiên bản, tổng hợp theo phiên bản, migration dữ liệu |
| Database | V32: 2 cột NULL | Không | V32: nhiều cột + logic |
| UX | Người đọc thấy "Nội dung đã sửa sau 3 trong 5 lượt đánh giá"; người đã chấm thấy "Bạn chấm trước khi tác giả sửa. Chấm lại?" | Điểm biến mất khó hiểu | Khó giải thích |
| Backward compatibility | Thêm trường (`staleCount`), không phá gì | Không đổi API | Có thể đổi nghĩa `count` |
| **Khuyến nghị** | **Chọn** | Không | Không |

Chi tiết Option A: `BlogWriteService.update` và `updateComment` đặt `edited_at = now` (chỉ khi tiêu đề hoặc nội dung thật sự
đổi); `Rating` thêm `staleCount` = số lượt có `updated_at < edited_at` (chỉ trên trang chi tiết, đọc trong cùng truy vấn phân
bố); trung bình vẫn tính mọi lượt. Bài cũ có `edited_at = NULL` nên không hiện gì.

### C.6 Hàng chờ "Đánh giá thấp" cho Moderator (Phase 2)

- **Vào hàng chờ**: bài viết, câu trả lời, bình luận đang PUBLISHED, tác giả ACTIVE, mức LOW (đủ `rating_min_count`).
- **Tính khi đọc**, không có bảng "task" (giống `/moderator/merge`): không thể sinh task trùng; điểm lên khỏi LOW, nội dung bị
  sửa, ẩn, gỡ hay xóa thì tự rời hàng chờ.
- **Bảng `rating_reviews`** (V32): `target_type` (BLOG/COMMENT), `target_id`, `reviewed_count`, `reviewed_by`, `reviewed_at`,
  PK (`target_type`, `target_id`). "Đã xem, giữ nguyên" ghi số lượt lúc xem; nội dung chỉ quay lại hàng chờ khi vẫn LOW **và**
  có thêm ≥ 3 lượt mới, hoặc bị sửa sau lần xem (`edited_at > reviewed_at`). Không FK vì đối tượng đa hình (cùng kiểu
  `report_cases`); dòng của nội dung đã mất được bỏ qua và dọn trong job purge sẵn có.
- **Thứ tự**: chủ đề ưu tiên (B.4) trước, rồi trung bình thấp hơn, rồi nhiều lượt hơn.
- **Hành động**: xem nội dung ngay trong trang Moderator (Moderator không vào trang thành viên); "Đã xem, giữ nguyên"; "Gỡ nội
  dung" = mở một hồ sơ `report_cases` do Moderator tạo (0 báo cáo) rồi dùng `ReportCaseService.remove` sẵn có, nên thông báo,
  −20 điểm và "Khôi phục" theo đúng moderation policy hiện tại. Mỗi hành động ghi activity log.
- **Nguyên tắc**: không tự ẩn, không tự xóa, không tự trừ điểm; điểm thấp không phải bằng chứng vi phạm. Thông tin hiển thị
  là số liệu tổng hợp (trung bình, phân bố, số lượt từ tài khoản dưới `new_account_days`), không có danh tính người chấm.

### C.7 Điểm đóng góp (Phase 3, chưa làm)

| Tiêu chí | Option A: mỗi lượt ≥ 4★ | Option B: mốc chất lượng |
|---|---|---|
| Point farming | Dễ: mỗi tài khoản phụ là một lần cộng | Khó hơn nhiều: cần nhiều lượt và trung bình ≥ 4,0 |
| Số giao dịch điểm | Nhiều, phải thu hồi mỗi khi đổi sao | Ít, mỗi mốc một dòng |
| Thu hồi | Phức tạp (đổi 5★ → 3★ phải thu) | Mốc không thu khi điểm dao động; chỉ thu khi tác giả tự xóa (`withdrawAll` theo ref, như bài) |
| **Khuyến nghị** | Không | **Chọn**, sau khoảng một tháng có dữ liệu thật |

Yêu cầu kỹ thuật nếu làm: `point_transactions` **không có unique key** (V1), nên cần bảng `rating_milestones` PK (đối tượng,
mốc) để cộng đúng một lần (insert trước, cộng sau, cùng transaction và sau khóa dòng nội dung); chỉ đếm lượt của tài khoản
ACTIVE, ≥ `new_account_days` ngày, khác hộp thư; trần điểm mỗi tác giả mỗi ngày; giá trị mốc là cài đặt Admin. Không đổi
+10 đăng bài, +5 câu trả lời hay nhất, −20 bị gỡ.

---

## D. Impact Analysis

### D.1 Phase 1 (không đổi schema, không phá API)

| Loại | File | Việc |
|---|---|---|
| Modify | `static/assets/js/lib/rating.js` | Nhãn, icon, dòng miễn trừ, cảnh báo trung lập, bộ nhãn câu trả lời và bình luận; helper `latestOnly` (thứ tự phản hồi); bỏ biến thể câu hỏi nếu Q-B |
| Modify | `static/assets/js/pages/blog-detail.js` | Khóa cả nhóm sao khi đang gửi, dùng `latestOnly`; tooltip; huy hiệu; câu hỏi không có khối sao nếu Q-B; dòng gợi ý "Báo cáo" sau 1–2★ |
| Modify | `static/assets/js/lib/feed-card.js` | Không truyền cờ câu hỏi nếu Q-B |
| Modify | `static/pages/qa.html`, `static/assets/js/lib/qa-state.js`, `static/assets/js/pages/qa.js` | Bỏ nút "Đánh giá cao" của Hỏi-Đáp nếu Q-B |
| Modify | `static/pages/blog.html` hoặc `blog.js` | Dòng giải thích dưới nút sắp (RT-12) |
| Modify | `static/assets/css/blog.css` | Kiểu cho dòng miễn trừ, trạng thái `aria-busy` |
| Modify | `feature/blog/BlogDtos.java` | `RatingRequest(JsonNode stars)` |
| Modify | `feature/blog/Ratings.java` | `MIN_COUNT_FLOOR = 3`; hàm đọc `stars` nghiêm ngặt; Javadoc đổi thuật ngữ |
| Modify | `feature/blog/BlogActionService.java` | Dùng hàm đọc `stars`; `rateBlog` từ chối kind QA nếu Q-B |
| Modify | `feature/blog/BlogDetailController.java`, `feature/qa/QaController.java` | Truyền `JsonNode`; gỡ endpoint câu hỏi nếu Q-B |
| Modify | `feature/qa/QaService.java`, `QaDtos.java`, `QaRepository.java`, `QaListQuery.java` | Gỡ `rating` và `RATING` của câu hỏi nếu Q-B |
| Modify | `feature/admin/AdminConfigService.java` | Khoảng 3–20, mô tả không dùng "độ tin cậy" |
| Modify | `feature/user/ProfileService.java` | Xóa lượt chấm khi "Xóa tài khoản" (nếu chốt RT-10) |
| Modify | `test/.../RatingFlowTest.java`, `test/js/rating.test.mjs` | Ca mới (phụ lục 1) |
| Create | `test/.../RatingsTest.java` | Unit test thuần cho làm tròn biên, mức, kẹp ngưỡng, đọc `stars` |
| Modify | `CLAUDE.md`, `docs/contribution/danh-gia-bai-viet-va-binh-luan.md` | Thuật ngữ, BR mới |
| Remove | Không | |

- **Database**: không. **API**: `stars` nghiêm ngặt hơn (chỉ ảnh hưởng client gửi sai); Q-B gỡ endpoint và trường của câu hỏi
  (chưa ai dùng). **Security**: BR-R04 chặt hơn, khoảng ngưỡng an toàn hơn cho ẩn danh. **SRS**: UC 1.22 chỉ còn bài viết (Q-B),
  UC 1.23 nhãn theo loại, UC 1.24 bỏ sắp của Hỏi-Đáp.

### D.2 Phase 2 (V32)

| Loại | Thành phần | Việc |
|---|---|---|
| Create | `db/migration/V32__rating_validity_and_review.sql` | `blogs.edited_at`, `comments.edited_at` (DATETIME NULL); bảng `rating_reviews`; (tùy chọn) xóa dòng chấm câu hỏi nếu Q-B |
| Modify | `BlogWriteService`/`BlogWriteRepository`, `BlogDetailRepository.updateComment` | Đặt `edited_at` khi nội dung đổi |
| Modify | `BlogActionService`, `BlogDetailRepository` | R1, R2 (đọc email người chấm của nội dung đang khóa, so `AuthRules.mailbox`); `staleCount` |
| Create | `feature/report/LowRatingQueueService` (+ Repository, Dtos, Controller dưới `/api/moderator/low-ratings`) | Hàng chờ, "Đã xem", "Gỡ" qua `ReportCaseService` |
| Modify | `ReportCaseService` | Mở hồ sơ do Moderator tạo (0 báo cáo) |
| Create | `static/pages/moderator/low-ratings.html`, `assets/js/pages/mod-low-ratings.js` | Trang hàng chờ; mục mới trong `staff-desk.js` |
| Modify | `common/security/PageAccess`, `common/web/CleanUrls` | Trang mới |
| Modify | `application.properties` | `app.ratings.priority-topics` |
| Modify | `docs/database/database-design.md`, từ điển bảng | Cột và bảng mới |

### D.3 Phase 3–4

`rating_milestones` (V33), lý do điểm `RATING_MILESTONE` trong "Lịch sử điểm"; thứ tự câu trả lời, "Bài nổi bật", hồ sơ công
khai. Chỉ thiết kế chi tiết khi có dữ liệu thật.

---

## E. Implementation Plan

| Phase | Nội dung | Phụ thuộc | Ước lượng | Rủi ro |
|---|---|---|---|---|
| **1. Core Rating Correctness** | RT-01, RT-03, RT-04, RT-05 (theo chốt), RT-09, RT-10 (theo chốt), RT-11, RT-12, RT-08 (phần Phase 1), tài liệu; commit V31 nguyên văn cùng code (RT-13) | Chốt Q-A/Q-B, RT-10 | 1–1,5 ngày | Thấp |
| **2. Validity, Anti-abuse, Moderation** | R1/R2 (RT-02), Option A `edited_at` (RT-06), hàng chờ thấp (RT-07), test | Phase 1; áp V32 lên database chung bằng Flyway (cần đồng ý) | 3–4 ngày | Trung bình (migration database chung, trang Moderator mới) |
| **3. Contribution Point** | Mốc chất lượng (C.7) | Phase 2 (R1/R2 để không cày bằng tài khoản phụ); một tháng dữ liệu | 1,5–2 ngày | Trung bình (điểm cho quyền lợi thật) |
| **4. Ranking & Recommendation** | Câu trả lời ≥ 4,0 lên trước "Senpai tin cậy"; điểm sao trong "Bài nổi bật"; hồ sơ công khai. Phần xếp câu trả lời đã thay ngày 11/12/2026 bằng `xep-hang-binh-luan.md`: hay nhất → số lượt 4–5★ khi đủ `rating_min_count` lượt → cũ trước, cấp bậc không tham gia | Dữ liệu thật | 1–2 ngày | Thấp–trung bình |

Thứ tự làm Phase 1: (1) test thất bại trước cho `stars` và ngưỡng → (2) backend → (3) frontend nhãn và khóa nhóm sao →
(4) Q-B nếu được chọn → (5) chạy `RatingFlowTest`, các test hồi quy ở A.4, Node, kiểm tra trên trình duyệt ở 320/375/768/1024/
1440 px → (6) tài liệu → (7) commit theo nhóm logic sau khi người dùng duyệt.

---

## F. Business Rules và Use Case cập nhật

### F.1 BR-R01 – BR-R16

| Mã | Quyết định | Nội dung mới / ghi chú |
|---|---|---|
| BR-R01 | Giữ | |
| BR-R02 | Sửa (Phase 2) | Thêm: tài khoản cùng hộp thư (đã chuẩn hóa) với tác giả coi như chính tác giả |
| BR-R03 | Giữ | Ghi rõ: nội dung không còn hiện thì cũng không bỏ được lượt chấm (404); lượt đó không hiện ở đâu |
| BR-R04 | Sửa | "Số sao là **số nguyên JSON** 1–5; số thập phân, chuỗi, thiếu → 400" |
| BR-R05 | Giữ | Ghi rõ idempotency của PUT/DELETE |
| BR-R06 | Sửa | Khoảng Admin 3–20 (mặc định 3). Ngưỡng chỉ là điều kiện hiển thị, không phải xác minh |
| BR-R07 | Sửa | Mức tính trên trung bình đã làm tròn; nhãn "Cộng đồng đánh giá cao / trung bình / thấp"; bỏ nhãn câu hỏi (Q-B) |
| BR-R08 | Sửa | LOCKED: giữ, không tính, mở khóa thì tính lại; DELETED: lượt chấm bị xóa trong "Xóa tài khoản" (nếu chốt RT-10); xóa cứng `users`: CASCADE |
| BR-R09 | Giữ | Ghi rõ: áp dụng cho mọi nội dung kể cả dưới ngưỡng; tie-break `id` |
| BR-R10 | Sửa | Câu cảnh báo trung lập (C.2); chỉ bài viết |
| BR-R11 | Sửa | Ba bộ nhãn theo loại (C.2) |
| BR-R12 | Giữ | Thêm: nhân viên cũng không xem được từng lượt chấm |
| BR-R13 | Giữ | Ngưỡng ≥ 3 bảo đảm biểu đồ không lộ lượt của một người |
| BR-R14 | Giữ | |
| BR-R15 | Sửa (Phase 2) | Giữ lượt chấm khi sửa; hiện số lượt chấm trước lần sửa cuối; người đã chấm được mời chấm lại |
| BR-R16 | Giữ | |
| BR-R17 | **Mới** | Mỗi nội dung chỉ có một request chấm sao đang chạy trên trang; trang luôn hiện kết quả của request mới nhất |
| BR-R18 | **Mới** | Dòng miễn trừ: điểm là đánh giá của cộng đồng, không phải xác minh |
| BR-R19 | **Mới** (Phase 2) | Một hộp thư chấm một lần cho mỗi nội dung |
| BR-R20 | **Mới** (Phase 2) | Nội dung mức thấp vào hàng chờ Moderator; không tự ẩn, xóa, trừ điểm |
| (câu hỏi) | **Bỏ** nếu Q-B | Câu hỏi không được chấm sao |

### F.2 Use case

- **UC 1.22** đổi tên "Đánh giá bài viết" (Q-B): bỏ phần câu hỏi; kích hoạt trong khối "Đánh giá từ cộng đồng"; thêm luồng
  thay thế 3c "bấm sao khác khi request trước chưa xong: nhóm sao đang khóa"; ngoại lệ E3 nêu rõ số thập phân/chuỗi.
- **UC 1.23** "Đánh giá câu trả lời / bình luận": câu hỏi hiển thị và nhãn sao theo loại (C.2).
- **UC 1.24** "Xem đánh giá cộng đồng trong danh sách và sắp theo đánh giá": chip "★ 4,3 (12)", tooltip "Cộng đồng đánh giá…";
  chỉ Blog có "Đánh giá cao" (Q-B); dòng giải thích cách sắp.
- **UC M-mới** (Phase 2) "Xem nội dung bị cộng đồng đánh giá thấp" (Moderator).

### F.3 Tiêu chí chấp nhận cần sửa hoặc thêm

| Mã | Cho trước | Khi | Thì |
|---|---|---|---|
| AC2 (sửa) | An 5★, Chi 4★ | Dũng chấm 4★ | "4,3", 3 lượt, "Cộng đồng đánh giá cao", dòng miễn trừ, biểu đồ |
| AC6 (sửa) | Ba lượt 1★, 2★, 2★ | Mở bài | "1,7", "Cộng đồng đánh giá thấp", câu cảnh báo trung lập |
| AC13 | Bài chưa ai chấm | Gửi `{"stars": 4.5}` hoặc `{"stars": "4"}` | 400 "Hãy chọn từ 1 đến 5 sao.", không có dòng nào |
| AC14 | Admin | Đặt `rating_min_count` = 2 | 400 ngoài khoảng 3–20 |
| AC15 | Trang bài mở, mạng chậm | Bấm 5★ rồi 2★ ngay | Nhóm sao khóa sau lần bấm đầu; trang và server cùng giữ một giá trị |
| AC16 (Q-B) | Câu hỏi đã đăng | Gọi `PUT /api/questions/{id}/rating` | 404; trang câu hỏi không có khối sao; Hỏi-Đáp không có "Đánh giá cao" |
| AC17 (RT-10) | An đã chấm 3 bài | An xóa tài khoản | Không còn dòng nào của An trong hai bảng |
| AC18 (Phase 2) | `an+1@gmail.com` là tài khoản phụ của tác giả `an@gmail.com` | Chấm bài của tác giả | 400 như tự chấm |

---

## G. Khuyến nghị cuối cùng

**Làm Phase 1 ngay, Phase 2 trước buổi bảo vệ nếu còn thời gian, Phase 3–4 để sau khi có dữ liệu.**

- Phase 1 tốn khoảng một ngày, không đụng database, sửa đúng điều dễ bị hội đồng hỏi nhất ("điểm cao có nghĩa là đúng
  không?") và hai lỗi kỹ thuật có thật. Rủi ro thấp vì API chưa ai dùng.
- Trong Phase 2, **R1/R2 (chặn tài khoản cùng hộp thư lúc ghi)** có tỷ lệ giá trị/công sức cao nhất: vài chục dòng, không
  schema, chặn được kịch bản gian lận rẻ nhất. Hàng chờ Moderator là phần tốn công nhất; nếu thiếu thời gian, làm R1/R2 và
  `edited_at` trước, hàng chờ sau.
- Không làm: Option B/C cho việc sửa nội dung, bảng lý do chấm thấp, rate limiting, màn hình xem từng người chấm, bảng
  `ratings` đa hình, cache hay hạ tầng mới. Tất cả đều thêm độ phức tạp mà quy mô 100–200 người chưa cần.
- Việc nên mở riêng (ngoài chấm sao): chặn đăng ký nhiều tài khoản từ một hộp thư. Nó đóng cùng lúc lỗ hổng của Báo cáo (tự
  ẩn bài khi quá 5 báo cáo), Thích và điểm.

**Cần người dùng chốt trước khi làm**: (1) Q-B bỏ chấm sao câu hỏi hay Q-A giữ; (2) xóa lượt chấm khi "Xóa tài khoản";
(3) phạm vi Phase 2 (R1/R2, `edited_at`, hàng chờ).

---

## H. Tình trạng triển khai (10/12/2026)

Đã làm Phase 1 và R1/R2 (RT-02) của Phase 2, vì R1/R2 không cần đổi schema. Các mục cần V32 (RT-06 `edited_at`, RT-07
hàng chờ Moderator) **chưa làm**: áp V32 lên database chung cần người dùng đồng ý. Không file migration nào bị sửa; V31 giữ
nguyên từng byte. Chưa commit.

Các mục [CHỐT] được làm theo khuyến nghị của báo cáo: **Q-B** (bỏ chấm sao câu hỏi), **RT-10** (xóa lượt chấm khi "Xóa tài
khoản"). Người dùng có thể đổi ý trước khi commit.

### H.1 Trạng thái từng mục

| Mã | Trạng thái | Đã làm |
|---|---|---|
| RT-01 | Xong | Tên "Đánh giá từ cộng đồng", icon `groups`, mức "Cộng đồng đánh giá cao / trung bình / thấp", dòng miễn trừ trong khối đánh giá, chú thích trong code. API vẫn trả `HIGH | MEDIUM | LOW` |
| RT-02 | Xong R1, R2 | `AuthRules.mailboxOf`. R1: người chấm cùng hộp thư với tác giả → 400 như tự chấm. R2: một tài khoản khác cùng hộp thư (kể cả đang bị khóa) đã chấm nội dung → 400 "Một tài khoản khác dùng cùng hộp thư với bạn đã đánh giá nội dung này." (câu chữ khác bản đề xuất ở B.2 cho rõ nghĩa). Chỉ áp khi chấm hoặc đổi sao, không áp khi bỏ đánh giá. **Chưa làm** phần gốc rễ (chặn đăng ký hộp thư trùng): vẫn là [CHỐT] riêng |
| RT-03 | Xong | `createLatestGate` trong `lib/rating.js`: mỗi nội dung một request; các sao và "Bỏ đánh giá" `aria-disabled` (giữ tiêu điểm, không dùng `disabled`); chỉ vẽ phản hồi mới nhất. Phía server: khóa dòng users của người chấm `FOR SHARE` và kiểm lại vai trò, trạng thái trước khi ghi, nên một lượt chấm chạy cùng lúc với "Xóa tài khoản" phải chờ và bị từ chối (có test song song; bỏ `lockRater` thì test đó thất bại: tài khoản đã xóa còn để lại lượt chấm) |
| RT-04 | Xong | Khoảng 3–20 ở `AdminConfigService` và `Ratings.MIN_COUNT_FLOOR`; giá trị 1–2 đã lưu được đọc như 3 |
| RT-05 | Xong (Q-B) | Gỡ `PUT/DELETE /api/questions/{id}/rating` (giờ 404), `rating` trên thẻ câu hỏi, khối và huy hiệu trên trang câu hỏi (`rating` null), nút "Đánh giá cao" của Hỏi-Đáp. `sort=RATING` của Hỏi-Đáp được đọc như NEWEST (liên kết cũ không lỗi); giá trị sắp lạ khác vẫn 400. Câu trả lời, bình luận, phản hồi dưới câu hỏi vẫn chấm được. Dòng chấm câu hỏi cũ (nếu có) nằm yên, không hiện |
| RT-06 | Chưa | Cần V32 |
| RT-07 | Chưa | Cần V32. Thay vào đó (BR-R19): sau 1–2★ trang gợi ý "Báo cáo" và mở hộp báo cáo sẵn có của nội dung |
| RT-08 | Xong phần Phase 1 | Xem H.2 |
| RT-09 | Xong | `RatingRequest(JsonNode stars)` + `Ratings.parseStars`: chỉ số nguyên JSON 1–5 (`4.5`, `5.0`, `"4"`, `true`, null, không có body → 400 "Hãy chọn từ 1 đến 5 sao."). Không đổi cấu hình Jackson toàn cục |
| RT-10 | Xong | `ProfileService.deleteAccount` xóa `blog_ratings`, `comment_ratings` của tài khoản trong cùng transaction, sau khi đã khóa dòng users |
| RT-11 | Xong | Ba bộ nghĩa sao (bài viết, câu trả lời, bình luận/phản hồi) và câu cảnh báo trung lập theo C.2 |
| RT-12 | Xong | Dòng giải thích dưới nút sắp của Blog, chỉ hiện khi đang chọn "Đánh giá cao" (`aria-describedby` trên nhóm nút) |
| RT-13 | Chờ commit | V31 chưa sửa; commit nguyên văn cùng code khi người dùng duyệt |
| RT-14 | Phần lớn | CLAUDE.md, `danh-gia-bai-viet-va-binh-luan.md` (mục 5, BR-R17–R19), `docs/database/database-design.md` (hai bảng, cài đặt), báo cáo này. **Chưa**: SRS (UC 1.22–1.24), từ điển bảng trong bộ tài liệu báo cáo, hợp đồng app di động |

### H.2 Test đã chạy (máy dev, 10/12/2026)

| Bộ test | Kết quả |
|---|---|
| Lớp mới: `RatingsTest` (12), `AuthRulesMailboxOfTest` (4), `RatingRulesFlowTest` (19), `RatingRaceFlowTest` (5); `RatingFlowTest` cập nhật (7) | 47/47 qua |
| Kiểm tra đột biến: tạm bỏ hai lời gọi `lockRater` rồi chạy `RatingRaceFlowTest` | Test "chấm khi đang xóa tài khoản" thất bại (đúng mong đợi: còn 1 lượt chấm của tài khoản đã xóa); code đã khôi phục, mã băm khớp bản trước, chạy lại 47/47 qua |
| Hồi quy 30 lớp gần tính năng (blog, Hỏi-Đáp, Home, feed, admin, auth, profile, search, coin…) | 841 test: 839 qua, **2 lỗi có từ trước**: `AdminInsightFlowTest` cố định Flyway version "27" trong khi repo đã có V28–V31; không liên quan thay đổi này |
| Test use case (`-Dgroups=usecase`, 21 lớp) | 306/306 qua |
| Node `node --test src/test/js/` | 267/267 qua |
| Trình duyệt (app thứ hai trên cổng 8092, database `asvsj_test`) | R1 (mentor chấm bài của chính mình), R2 (`user+alt@gmail.com` sau `user@gmail.com`) trả đúng câu; mức thấp, dòng miễn trừ, cảnh báo, biểu đồ; khóa sao khi request chậm 1,5 s (bấm sao khác bị bỏ qua, tiêu điểm giữ nguyên, trang và server cùng 4★); gợi ý "Báo cáo" sau 2★ mở đúng hộp báo cáo; câu hỏi không có khối hay huy hiệu, PUT rating câu hỏi → 404, Hỏi-Đáp không còn nút "Đánh giá cao", `?sort=RATING` bị bỏ khỏi địa chỉ; nhãn câu trả lời và phản hồi đúng bộ; không cuộn ngang ở 320/375/768/1024/1440 px |

`RatingRulesFlowTest` phủ: thứ tự kiểm tra (401 → 403 → sao sai → 404 → tự chấm → R1 → R2), kiểu `stars`, câu hỏi 404
(câu trả lời vẫn chấm được), R1/R2 với "+tag", dấu chấm và googlemail.com (ngoài Gmail dấu chấm vẫn tính), R2 với tài khoản
đang bị khóa, bỏ đánh giá không bị R1/R2 chặn, ngưỡng 1–2 đọc như 3 và Admin chỉ đặt được 3–20, bài/bình luận bị ẩn hoặc gỡ,
bình luận của tác giả bị khóa, nhân viên không chấm được, người chấm bị khóa giữa chừng, "Xóa tài khoản" xóa lượt chấm, thứ
tự sắp khi bằng điểm. `RatingRaceFlowTest` chạy song song: 10 thành viên chấm một bài cùng lúc (đủ 10 lượt), hai lượt chấm
cùng lúc của một người (một dòng, đúng lượt cuối), hai tài khoản cùng hộp thư chấm cùng lúc (chỉ một lượt được lưu), chấm
trong lúc Admin khóa người chấm, chấm trong lúc chính người chấm "Xóa tài khoản" (có và không có bình luận trên bài, để "Xóa
tài khoản" khóa hoặc không khóa dòng bài trước): dù thứ tự nào, tài khoản đã xóa không còn lượt chấm nào.

### H.3 Rà soát độc lập sau khi làm

Một agent rà soát chỉ đọc (không sửa) đối chiếu code với hợp đồng, không thấy lỗi mức cao. Xử lý:

| Phát hiện | Mức | Xử lý |
|---|---|---|
| Chấm sao bình luận khi hàng sao đang mở vẽ lại cả trang: ô trả lời đang gõ mất tiêu điểm | MEDIUM | **Đã sửa**: `refreshCommentRating` chỉ vẽ lại hàng nút và hàng sao của bình luận đó (cả khi mở, đóng, Escape); tiêu điểm chỉ được đặt lại khi nó vừa mất theo phần được vẽ lại |
| Escape chỉ đóng hàng sao khi đang ở một ngôi sao | LOW | **Đã sửa**: Escape ở mọi nút của hàng ("Bỏ đánh giá", "Đóng", "Báo cáo") đều đóng hàng |
| Javadoc `ratingMinCount` còn ghi 1–20; `database-design.md` chưa có hai bảng và cài đặt | LOW | **Đã sửa** |
| Thân request không phải đối tượng JSON (`5`, `[]`, JSON hỏng) bị bộ xử lý chung trả 400 "Dữ liệu gửi lên không đúng định dạng" trước bước kiểm tra vai trò | LOW | **Giữ nguyên**, như mọi API khác của hệ thống; trang không bao giờ gửi thân như vậy. Thứ tự kiểm tra ở F/CLAUDE.md áp cho thân là đối tượng JSON |
| Một câu trả lời đầy đủ của trang (báo cáo, xóa bình luận, chọn câu trả lời hay nhất) về sau một lượt chấm có thể vẽ lại số sao cũ | LOW | **Giữ nguyên**: trường hợp hiếm, server vẫn đúng, tải lại trang là đúng |
| Nhánh "phản hồi cũ" của `createLatestGate.end` không xảy ra được từ trang hiện nay | INFO | Giữ làm phòng thủ (có test Node) |
| R1 cho người chấm biết tác giả dùng cùng hộp thư (khác "+tag" hoặc dấu chấm Gmail) | INFO | Chấp nhận theo RT-02; chỉ người nắm hộp thư gốc mới gặp. Nên thêm một dòng vào chính sách quyền riêng tư khi cập nhật |

### H.4 Còn lại

1. Người dùng duyệt các commit (V31 nguyên văn + code + test + tài liệu).
2. Phase 2 còn lại (RT-06, RT-07) với V32: cần đồng ý áp V32 lên database chung.
3. [CHỐT] chặn đăng ký hộp thư đã chuẩn hóa trùng (gốc của RT-02), nên làm thành việc riêng.
4. Cập nhật SRS, từ điển bảng của bộ tài liệu báo cáo và hợp đồng app di động (RT-14).

---

## Phụ lục 1: Ma trận test

| # | Kịch bản | Loại | Hiện có | Cần thêm |
|---|---|---|---|---|
| 1 | Tạo lượt hợp lệ | Functional, API | `RatingFlowTest` L97-98 | |
| 2 | Đổi số sao | Functional | L117-122 | |
| 3 | Bỏ đánh giá | Functional | L125-127 | |
| 4 | DELETE nhiều lần | Idempotency | L128 | Kiểm tra số dòng = 0 |
| 5 | Tự chấm | Authorization | L155-156, L189-190 | Phase 2: tài khoản cùng hộp thư (R1) |
| 6 | Khách chấm | Authorization | L162-164 | |
| 7 | Nhân viên chấm | Authorization | L161 (Moderator) | Admin, BTV tiếng Nhật |
| 8 | Tài khoản bị khóa gửi chấm | Authorization | Không | Phiên bị hủy → 401, không có dòng mới |
| 9 | Ngoài 1–5 | Validation | L157-160 | `4.5`, `"4"`, `true`, `-1` (RT-09) |
| 10 | Nội dung không hợp lệ | Eligibility | L166-176 | Bài HIDDEN, bình luận REMOVED/HIDDEN, bình luận của tác giả bị khóa, bình luận dưới bài bị ẩn |
| 11 | Chưa đủ ngưỡng | Business rule | L98-101 | |
| 12 | Đạt ngưỡng | Business rule | L105-107 | |
| 13 | Rơi xuống dưới ngưỡng | Business rule | L125-127 | Biểu đồ biến mất |
| 14 | Khóa / mở khóa người chấm | Business rule | L141-147 (bài) | Bình luận; tài khoản DELETED (RT-10) |
| 15 | Nội dung bị sửa | Regression | Không | Lượt giữ nguyên; Phase 2: `staleCount` |
| 16 | Nội dung bị xóa | DB constraint | Không trực tiếp | Xóa bài → hai bảng sạch (CASCADE); bình luận không phản hồi |
| 17 | Bình luận xóa còn phản hồi | DB, UI | L208-214 | |
| 18 | Đồng thời | Concurrency | Không | 10 thành viên chấm một bài cùng lúc → `count` = 10; một người gửi 5★ và 2★ cùng lúc → 1 dòng, giá trị là một trong hai; chấm trong lúc Admin khóa người chấm (không deadlock), theo kiểu `BlogRaceFlowTest` |
| 19 | Bayesian | Ranking | L218-235 | Bằng điểm → nhiều lượt hơn trước |
| 20 | Làm tròn biên | Unit | Không | `RatingsTest`: 3,95 → 4,0 HIGH; 3,949… → 3,9 MEDIUM; 2,95 → 3,0 MEDIUM; 2,94 → 2,9 LOW |
| 21 | Phân trang ổn định | API | Không | `size=1`, hai bài cùng điểm, cùng lượt: thứ tự theo mới nhất rồi id, không trùng giữa trang 0 và 1 |
| 22 | Gian lận | Security | Không | Phase 2: R1, R2 |
| 23 | Đổi cài đặt | Settings | Không | `rating_min_count` = 5 → `needed` đổi; giá trị 1 trong database bị kẹp lên 3 |
| 24 | Hồi quy Thích, Báo cáo, Hay nhất, Điểm | Regression | Đã chạy 09/12 (A.4), qua | Chạy lại sau mỗi phase, thêm `FeaturedPostsFlowTest`, `PointHistoryFlowTest`, `HomeFeedFlowTest` |
| F1 | Nhãn, miễn trừ, cảnh báo trung lập | Frontend (Node) | `rating.test.mjs` | Sửa theo C.2 |
| F2 | Thứ tự phản hồi | Frontend (Node) | Không | `latestOnly`: phản hồi cũ bị bỏ |
| F3 | Bàn phím, đọc màn hình | Accessibility | Một phần (`aria-pressed`, nhãn) | `aria-busy` khi đang gửi; kiểm tra tay trên trình duyệt |

## Phụ lục 2: Flyway

| Hạng mục | Trạng thái |
|---|---|
| Thư mục migration | V1–V31, mỗi số một file; không còn `V26_1`, không còn `V28__assistant.sql` |
| `target/classes/db/migration` | Sạch, khớp thư mục nguồn (đã kiểm) |
| Database chung (103.140.249.78/asvsj) | Theo ghi chép 09/12/2026: V1–V31 đã áp bằng Flyway; dòng lịch sử 26 (collation) đã gắn lại thành version 28, checksum 283579940. Lần này không truy vấn lại. App chạy với `spring.flyway.enabled=false` trên database này |
| Database test cục bộ | Tạo bởi Flyway khi test chạy (đã chạy 09/12, qua) |

Kế hoạch an toàn:

1. **Không sửa, đổi tên hay xóa V31** (đã có trên database chung dù chưa commit). Không `repair`, không `clean`.
2. Commit V31 nguyên văn cùng code Phase 1 (cần người dùng duyệt commit).
3. Thay đổi schema của Phase 2 đi vào `V32__rating_validity_and_review.sql`, chỉ thêm (cột NULL, bảng mới), chạy được trên
   database mới tinh lẫn database đã ở V31.
4. Áp V32: database test cục bộ trước (test tự chạy), sau đó database chung bằng công cụ Flyway của nhóm (out-of-order,
   chỉ chạy khi V32 là migration duy nhất đang chờ), **sau khi người dùng đồng ý**. Kiểm tra lại `flyway_schema_history`.
5. Nếu một nhánh khác cũng viết V32: đổi số file **chưa** áp ở đâu cả, giống cách nhóm đã xử lý V26/V28.
