# Xếp hạng bình luận và câu trả lời: chất lượng nội dung và cấp bậc thành viên

Báo cáo phân tích, 10/12/2026. Mã được đọc ở nhánh `ductq`, commit `4fb29a3`.

Khi viết báo cáo (10/12/2026) chỉ đọc mã, tài liệu và dữ liệu công khai rồi phân tích, không ghi gì lên database chung.
Dữ liệu thật chỉ lấy bằng các API GET công khai của senpaioi.com. Phần đã làm sau khi nhóm duyệt: xem mục "Trạng thái".

Nguồn đã đọc: `CommentTree`, `BlogDetailService`, `BlogDetailRepository`, `BlogDetailDtos`, `BlogDetailController`,
`BlogActionService`, `Ratings`, `PointService`, `PublicProfileService`, `QaService`, `QaRepository`, `QaController`,
`AuthRules`, `ProfileService`, `HomeService`, migration V1 và V31, `blog-detail.js`, `rating.js`, `profile.js`, các test
ở mục 2.7, `CLAUDE.md`, SRS Report 3 (bản 07/11/2026), và ba tài liệu trong `docs/contribution/`.

## Trạng thái (11/12/2026)

Nhóm đã duyệt báo cáo ngày 11/12/2026. Quyết định ở mục 15:

- C1: lượt hữu ích là lượt chấm 4★ hoặc 5★ của tài khoản ACTIVE (H2). Lượt thích không tính.
- C2: cấp bậc không tham gia thứ tự (D).
- C3: khi bằng số lượt hữu ích thì cũ trước, cả Blog lẫn Hỏi-Đáp.
- C4: số lượt hữu ích chỉ tính khi bình luận đã đủ `rating_min_count` lượt đánh giá (G2, mặc định 3).
- C5: phản hồi ở mọi tầng giữ cũ trước.
- C6: bỏ quyền lợi "Câu trả lời trong Hỏi đáp được hiện trước" của Senpai tin cậy, không thêm quyền lợi mới.
- C7: chưa làm chế độ sắp xếp trên giao diện. **Cập nhật 11/12/2026:** người dùng yêu cầu làm như Facebook, đã làm
  "Phù hợp nhất" (mặc định) / "Mới nhất" theo mục 7.5 (xem cuối danh sách "Đã làm").
- C8: chưa thêm quy tắc tuổi tài khoản.
- C9: báo cáo này thay đề xuất cũ "≥ 4,0 → Senpai → cũ nhất".

Thứ tự cấp gốc: câu trả lời hay nhất (chỉ Hỏi-Đáp) → số lượt hữu ích giảm dần → cũ trước → id. Ô trống tính 0. Mọi người
xem thấy cùng một thứ tự.

Đã làm trên nhánh `ductq`:

- Lớp mới `feature/blog/CommentOrder`: Comparator cho cấp gốc và cho phản hồi.
- `Ratings.HELPFUL_FROM` (= 4), `Ratings.helpfulForOrder(Sum, minCount)`; `Ratings.Sum` thêm thành phần `helpful`.
- `BlogDetailRepository.commentRatings` đếm thêm số lượt 4–5★ trong cùng một câu truy vấn gom nhóm.
- `CommentTree.build` bỏ tham số `question` và `senpaiMinPoints`.
- Trang Tôi (`profile.js`) bỏ dòng quyền lợi trên. `CLAUDE.md`, `danh-gia-bai-viet-va-binh-luan.md` và
  `ra-soat-danh-gia-cong-dong.md` đã ghi chú thay đổi.
- Test: `CommentOrderTest` (unit), `CommentOrderFlowTest` (MockMvc, database riêng).
- Không đổi database, không migration. Hình dạng JSON giữ nguyên, chỉ đổi thứ tự.
- Chế độ sắp xếp trên trang (11/12/2026): nút "Phù hợp nhất ▾" / "Mới nhất ▾" phía trên danh sách khi có từ 2 bình
  luận (câu trả lời) gốc, `lib/comment-order.js`. "Phù hợp nhất" vẽ đúng thứ tự server; "Mới nhất" sắp cấp gốc ở trình
  duyệt theo thời gian giảm dần rồi id giảm dần, câu hay nhất vẫn ghim đầu (BR-CR-11), phản hồi giữ cũ trước. Lựa chọn
  giữ nguyên qua mọi lần vẽ lại trong lúc mở trang, tải lại trang thì về "Phù hợp nhất". Không thêm tham số API.
  Test Node `src/test/js/comment-order.test.mjs`.

Chưa làm:

- C10 (ẩn huy hiệu "Người mới"): thuộc phân tích `ghi-nhan-dong-gop.md`.
- C11: sửa SRS (UC 1.4, UC 1.15, mục "Ranks and perks"). File .docx nằm ngoài repo.
- Các dòng UTC-087, UTC-224, UTC-225, UTC-226 trong file Excel Unit Test.
- Đưa lên senpaioi.com và kiểm tra ứng dụng di động (mục 8.5).

Các mục AS-IS và mọi tham chiếu file:dòng bên dưới mô tả mã ở commit `4fb29a3`, trước thay đổi này.

---

Ký hiệu:

| Ký hiệu | Nghĩa |
|---|---|
| **[OK]** | Đã đọc mã và xác nhận |
| **[THIẾU]** | Chức năng chưa có |
| **[RỦI RO]** | Có thể gây hại về nghiệp vụ hoặc kỹ thuật |
| **[ĐỀ XUẤT]** | Giải pháp chưa được duyệt |
| **[CHỐT]** | Nhóm cần quyết định |

---

## 1. Executive Summary

1. **Hệ thống chưa có "lượt hữu ích".** **[THIẾU]** Bình luận chỉ có hai tín hiệu: **Thích** (`comment_likes`) và
   **Đánh giá sao** 1–5 (`comment_ratings`, V31). Chưa tín hiệu nào được dùng để xếp thứ tự. Mức 4★ của câu trả lời
   đã mang nhãn "Đúng và hữu ích", của bình luận là "Bổ sung hữu ích" (`rating.js:24`, `:33`). Phần đánh giá sao cũng
   đã có sẵn các lớp chống gian lận: chỉ tính tài khoản ACTIVE, kiểm tra hộp thư, ẩn danh. Lượt thích thì không có các
   lớp này. **[ĐỀ XUẤT]** Định nghĩa "lượt hữu ích" là **một lượt chấm 4★ hoặc 5★ của tài khoản đang hoạt động**. Không
   cần thêm nút, bảng hay migration nào.
2. **Thứ tự hiện tại** **[OK]** (`CommentTree.java:60-65`):
   - Hỏi-Đáp: câu trả lời hay nhất → câu của người có ≥ 300 điểm → cũ trước → id.
   - Blog: cũ trước → id.
   - Phản hồi: cũ trước.

   Trên Hỏi-Đáp, cấp bậc đứng thứ hai trong thứ tự ưu tiên, **trước mọi tín hiệu về nội dung**. SRS (UC 1.15 bước 4,
   mục "Ranks and perks") và trang Tôi (`profile.js:16`) đều công bố đây là quyền lợi của Senpai tin cậy.
3. **Dữ liệu thật cho thấy "chưa ai đánh giá" là trường hợp phổ biến.** Số liệu senpaioi.com ngày 10/12/2026:
   - 11 câu hỏi, câu nhiều nhất có 3 câu trả lời (đã tính cả phản hồi).
   - 16 bài Blog, bài nhiều nhất có 4 bình luận.
   - Mọi bình luận đã xem có 0 lượt thích.
   - Bản đang chạy trên site chưa có đánh giá sao.

   Vì vậy kịch bản S08 (mọi bình luận 0 hữu ích) là trường hợp chính. Trường hợp hai câu trả lời có cùng số lượt hữu
   ích lớn hơn 0 gần như không xảy ra ở quy mô 100–200 người.
4. **Khuyến nghị: phương án D, cấp bậc không tham gia thuật toán.** **[ĐỀ XUẤT]** Thứ tự đề xuất:
   - Hỏi-Đáp: hay nhất → số lượt hữu ích giảm dần → cũ trước → id.
   - Blog: giống Hỏi-Đáp nhưng không có câu hay nhất.
   - Phản hồi: giữ cũ trước.

   Số lượt hữu ích chỉ được tính khi bình luận đã đủ `rating_min_count` lượt đánh giá (mặc định 3, cùng ngưỡng hiện
   điểm sao). Cấp bậc chỉ dùng để hiện huy hiệu. Cách này không đổi database, không đổi hình dạng JSON, ước tính
   1,5–2 ngày.
5. **Phản biện phương án B ("dùng cấp bậc khi bằng lượt hữu ích và lớn hơn 0").**
   - Chỉ cần một lượt hữu ích (có thể từ tài khoản phụ) là cơ chế được kích hoạt.
   - Thứ tự có thể đảo ngược khó giải thích: người mới đang đứng trước, sau khi cả hai câu cùng được 1 lượt thì người
     mới **bị đẩy xuống**.
   - Cấp bậc đo **số lượng** đóng góp (mỗi bài viết, câu hỏi hay review +10), không đo chuyên môn trả lời. Hỏi 30 câu
     là đủ 300 điểm.
   - Với dữ liệu hiện tại, lợi ích của B gần như bằng 0.

   B chỉ nên là phương án dự phòng nếu nhóm muốn giữ nguyên dòng quyền lợi trong SRS (mục 7.6).
6. **Blog: khuyến nghị cũ trước khi hòa, không phải mới trước như đề bài.** Lý do: SRS UC 1.4 đang ghi cũ trước, hội thoại
   dễ đọc hơn, bình luận cũ không bị đẩy xuống khi có bình luận mới, và người bình luận sau không chiếm đầu danh sách chỉ
   nhờ đăng sau. Trang đã tự cuộn tới bình luận vừa gửi (`blog-detail.js:974-979`). Hệ quả là kỳ vọng của **S06** (và
   **S03** nếu chọn D) khác với khuyến nghị. Hai điểm này cần nhóm chốt (C2, C3).
7. **Chưa cần thêm chế độ sắp xếp trên giao diện.** Mỗi bài chỉ có vài bình luận. Nếu làm sau, chỉ cần "Mới nhất" (sắp
   ở trình duyệt, câu hay nhất vẫn ghim đầu). Không làm chế độ "Thành viên uy tín" (mục 7.5).
8. **Phạm vi phải sửa kèm theo:**
   - SRS: UC 1.4, UC 1.15 và mục "Ranks and perks". Mục này vốn **đã lệch code**: SRS ghi Senpai tự đưa bài vào "Bài nổi
     bật", trong khi code chọn tự động.
   - `profile.js:16`.
   - 6 test đang khóa thứ tự cũ, và các dòng UTC trong file Excel Unit Test.
   - `CLAUDE.md`.
   - Đề xuất cũ "≥ 4,0 → Senpai → cũ nhất" (`danh-gia-bai-viet-va-binh-luan.md:282`).

---

## 2. AS-IS Analysis

### 2.1 Luồng xử lý **[OK]**

```text
GET /api/blogs/{id}       BlogDetailController.detail        BlogDetailController.java:45-48   (kind POST)
GET /api/questions/{id}   QaController.detail                QaController.java:148-151         (kind QA)
        │
        ▼
BlogDetailService.detail                                     BlogDetailService.java:54-98
  ├─ repository.comments(blogId)       mọi bình luận của bài, ORDER BY created_at, id, không LIMIT
  │                                    (BlogDetailRepository.java:96-99), JOIN users lấy u.points, u.status (:84-87)
  ├─ repository.ranks()                bảng ranks cao → thấp (:152-155); senpaiMin = ngưỡng cao nhất (Service :67-68)
  ├─ best                              best_comment_id, chỉ khi bình luận đó còn hiện (Service :71-72)
  ├─ likedComments / commentRatings / myCommentStars   mỗi thứ 1 câu SQL cho cả bài (Service :73-77)
  └─ CommentTree.build(...)            sắp xếp và dựng cây (Service :78-81)
        │
        ▼
BlogDetail.comments : List<CommentNode>                      BlogDetailDtos.java:42-45, :53-58
        │
        ▼
blog-detail.js: vẽ đúng thứ tự server trả về, không sắp lại   blog-detail.js:202-204, commentHtml :526-548
```

Các thao tác gửi bình luận, chọn câu hay nhất, sửa, báo cáo và xóa đều trả lại toàn bộ chi tiết bài qua
`detailService.detail`. Chỗ gọi: `BlogDetailController.java:107`, `:140`, `:147`, `:159` và `QaController.java:197`,
`:205`. Vì vậy mọi thứ tự đều do `CommentTree` quyết định. `QaService` chỉ phục vụ danh sách câu hỏi và cột bên, không
đụng tới thứ tự câu trả lời.

### 2.2 Thuật toán và Comparator hiện tại **[OK]**

```java
// CommentTree.java:60-65
Comparator<CommentRow> oldestFirst = Comparator.comparing(CommentRow::createdAt,
        Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(CommentRow::id);
Comparator<CommentRow> topOrder = Comparator
        .comparing((CommentRow r) -> r.id().equals(bestCommentId) ? 0 : 1)
        .thenComparing(r -> question && r.authorPoints() >= senpaiMinPoints ? 0 : 1)
        .thenComparing(oldestFirst);
// :68 chỉ các bình luận gốc dùng topOrder; :122 phản hồi dùng oldestFirst
```

- **Hỏi-Đáp, cấp gốc:** (1) câu hay nhất → (2) tác giả có `points ≥ ngưỡng cao nhất` → (3) `created_at` tăng dần →
  (4) `id` tăng dần.
- **Blog, cấp gốc:** `question = false` nên bỏ bước 2. Bài viết không bao giờ có câu hay nhất, vì `chooseBest` chỉ nhận
  kind QA (`BlogActionService.java:201`). Kết quả là cũ trước.
- **Phản hồi:** luôn cũ trước, ở mọi tầng (`CommentTree.java:122`).
- **Chỉ có hai mức cấp bậc:** "≥ 300 điểm" hoặc không. Người chỉ đường được xếp như Người mới (`CommentTree.java:64`,
  `BlogDetailService.java:68`).
- **Không dùng trực tiếp số điểm làm khóa sắp xếp.** Điểm chỉ được so với ngưỡng, nên S04 (500 và 5.000 điểm) đã cho
  kết quả đúng.
- **Điểm được đọc ở mỗi request** (`u.points`, `BlogDetailRepository.java:85`). Thứ tự đổi ngay khi tác giả vượt lên
  hoặc rơi xuống dưới 300 điểm.
- **Bảng `ranks` rỗng** thì `senpaiMin = Integer.MAX_VALUE` và không ai được ưu tiên (`BlogDetailService.java:68`, test
  UTC-226).
- **Lượt thích và đánh giá sao không ảnh hưởng thứ tự.** `CLAUDE.md:656` ghi rõ "No … comment order … from stars yet".

### 2.3 Nguồn dữ liệu của từng tín hiệu **[OK]**

**Cấp bậc**

- Lưu ở đâu: `ranks` (V1:185-190, dữ liệu :836-837) và `users.points`, cập nhật qua `PointService.add`
  (`PointService.java:45-56`).
- Cách đọc: SQL JOIN `users`. Tên cấp bậc tính lại trong Java (`BlogDetailService.java:129-132`).
- Đang dùng để: xếp câu trả lời Hỏi-Đáp và hiện huy hiệu cạnh tên.
- Chống gian lận: không có. Điểm cày được: mỗi bài viết hoặc câu hỏi +10 (`PointService.java:32`), mỗi review +10
  (`:27`).

**Lượt thích bình luận**

- Lưu ở đâu: `comment_likes`, khóa chính `(comment_id, user_id)` (V1:495-502).
- Cách đọc: cột `comments.like_count` được đếm lại bằng `COUNT(*)` sau mỗi lần thích hoặc bỏ thích
  (`BlogDetailRepository.java:236-248`).
- Đang dùng để: chỉ hiện số. Ngoài ra được cộng vào "lượt thích nhận được" trên hồ sơ công khai
  (`PublicProfileService.java:125-131`).
- Chống gian lận:
  - Không tự thích được (`BlogActionService.java:295-297`).
  - Không kiểm tra hộp thư.
  - **Vẫn đếm lượt của tài khoản bị khóa hoặc đã xóa**: ngoài `BlogDetailRepository` không có chỗ nào khác đụng tới
    `comment_likes`.

**Đánh giá sao bình luận**

- Lưu ở đâu: `comment_ratings`, khóa chính `(comment_id, user_id)` (V31:20-31).
- Cách đọc: tính lúc đọc, chỉ tài khoản ACTIVE (`Ratings.java:48-49`). Một câu SQL gom theo bình luận cho cả bài
  (`BlogDetailRepository.java:296-307`).
- Đang dùng để: hiện điểm trung bình từ `rating_min_count` lượt.
- Chống gian lận:
  - Không tự chấm (`BlogActionService.java:312-314`).
  - Quy tắc hộp thư R1, R2 (`:342-353`).
  - Khóa dòng người chấm (`:363-368`).
  - Xóa lượt chấm khi xóa tài khoản (`ProfileService.java:229`).
  - Ẩn danh, không ai thấy người chấm.

**Câu trả lời hay nhất**

- Lưu ở đâu: `blogs.best_comment_id`, khóa ngoại `ON DELETE SET NULL` (V1:409, :492-493).
- Cách đọc: chỉ tính khi câu đó còn hiện (`BlogDetailService.java:71-72`).
- Đang dùng để: ghim lên đầu, đánh dấu "Đã giải quyết", cộng +5 điểm (`BlogActionService.java:222`).
- Ràng buộc:
  - Chỉ người hỏi chọn.
  - Chỉ chọn được câu trả lời gốc (`:208-210`), không chọn câu của chính mình (`:211-213`).
  - Tác giả tự xóa câu đó thì dấu bị gỡ (`:406-408`).

**"Hữu ích"** **[THIẾU]** cho bình luận. Nhãn "Hữu ích" hiện chỉ dùng cho review địa điểm có hơn 10 lượt thích
(`HomeService.java:145-149`).

### 2.4 Cấu trúc cây **[OK]**

- **Chỉ các nút cùng cấp được sắp với nhau.** Cấp gốc sắp trước (`CommentTree.java:68`). Sau đó mỗi nút tự sắp phản hồi
  của mình (`:122`), nên một nút cha đổi chỗ thì kéo theo cả cây con. Không có bình luận con nào bị đưa lên cấp gốc.
- **Độ sâu:** tối đa `MAX_REPLY_DEPTH = 20` (`BlogActionService.java:66`). Dữ liệu cũ sâu hơn được gắn vào tổ tiên ở
  tầng 20 (`CommentTree.java:76-108`). Trang thụt lề tối đa 3 mức (`blog-detail.js:50`).
- **Ô trống:** bình luận bị ẩn, bị gỡ hoặc của tài khoản bị khóa mà vẫn còn phản hồi hiện được thì thành một ô trống,
  không tên, không nội dung, `rating = null` (`CommentTree.java:124-131`).
- **Không phân trang, không lazy loading.** Cả cây trả về trong một lần (`BlogDetailRepository.java:96-99`).
- **Câu trả lời hay nhất chỉ ở cấp gốc.** Server kiểm tra ở `BlogActionService.java:208-210`, nút chọn chỉ hiện ở tầng
  0 (`blog-detail.js:587-590`).

### 2.5 Frontend **[OK]**

- **Không tự sắp xếp**, vẽ đúng thứ tự server trả về.
- **Thích một bình luận** chỉ thay nút đó (`blog-detail.js:799-815`). **Chấm sao** chỉ vẽ lại hàng thao tác
  (`refreshCommentActions`, `:598`). Cả hai đều không làm bình luận đổi chỗ khi đang đọc.
- **Gửi bình luận:** trang vẽ lại cả cây từ phản hồi của server rồi cuộn tới bình luận mới (`:966-979`). Thứ tự chỉ có
  thể đổi lúc này hoặc khi tải lại trang.
- **Huy hiệu cấp bậc** hiện cạnh mọi tên, kể cả "Người mới" (`authorHtml`, `:334-337`).

### 2.6 Tài liệu và quyền lợi đã công bố **[OK]**

- **SRS Report 3:**
  - UC 1.4 View Post Details, bước 5: *"comments and replies, oldest first"*.
  - UC 1.15 View Question Details: mô tả ghi *"the best answer first"*. Bước 4 ghi *"the best answer first …, then
    answers by 'Senpai tin cậy' members, then the others oldest first, each with its replies"*.
  - Màn hình User Profile, mục "Ranks and perks": *"Senpai tin cậy (from 300 points): put one's own post in 'Bài nổi
    bật', at most one per week; answers in Q&A are listed first"*.
- **Mục "Ranks and perks" của SRS đã lệch code.** **[RỦI RO]**
  - SRS ghi Người chỉ đường "đề cử" và Senpai "tự đưa" bài vào "Bài nổi bật".
  - Code chọn bài nổi bật tự động: điểm cấp bậc chỉ được cộng thêm 0, 5 hoặc 10 vào điểm xếp hạng
    (`BlogFeedRepository.java:356`), và `CLAUDE.md` ghi "No manual featuring".
- **`profile.js:13-17` (`PERKS`):** dòng `:16` ghi "Câu trả lời trong Hỏi đáp được hiện trước".
- **Các tài liệu trước:**
  - `danh-gia-bai-viet-va-binh-luan.md:282` đề xuất thứ tự "hay nhất → câu trả lời đang hiện điểm ≥ 4,0 → Senpai tin cậy
    → cũ nhất". `ra-soat-danh-gia-cong-dong.md:481` (Phase 4) nhắc lại đề xuất này.
  - `ra-soat-danh-gia-cong-dong.md:333-336` định nghĩa Thích là "Đồng tình, cảm ơn", còn đánh giá sao là chất lượng
    thông tin.
  - `ghi-nhan-dong-gop.md`: `:50` dẫn `CommentTree.java:64`. `:97-106` đề xuất gom `Ranks`. `:126` (C1) đề nghị không
    hiện "Người mới" cạnh nội dung.

### 2.7 Test đang khóa hành vi hiện tại **[OK]**

| Test | Khóa điều gì |
|---|---|
| `BlogDetailRulesTest.java:49` `bestAnswerFirstThenSenpaiOnQuestions` | Hay nhất → Senpai → cũ trước (QA). Trên Blog không ưu tiên cấp bậc |
| `BlogDetailServiceTest.java:464` UTC-087 | Trên Blog, Senpai không được đưa lên |
| `BlogDetailServiceTest.java:681` UTC-224 | Hay nhất, rồi Senpai 450 điểm, rồi cũ trước |
| `BlogDetailServiceTest.java:694` UTC-225 | Ngưỡng 300 được ưu tiên, 299 thì không |
| `BlogDetailServiceTest.java:704` UTC-226 | Bảng hạng rỗng thì cũ trước |
| `ViewQuestionDetailsTest.java:67` TC-1.18-02 | Toàn luồng qua MockMvc: hay nhất, Senpai, cũ trước; phản hồi cũ trước |

Ngoài các test này, file Excel `Report-5.1_Unit Test.xlsx` cũng có các dòng UTC-087, UTC-224, UTC-225, UTC-226.

### 2.8 Dữ liệu thật

Lấy ngày 10/12/2026 từ senpaioi.com, chỉ dùng GET công khai (`/api/questions`, `/api/blogs`, `/api/questions/{id}`,
`/api/blogs/{id}`):

- 11 câu hỏi, 7 đã giải quyết. Câu nhiều nhất có 3 câu trả lời, các câu còn lại 1–2 (đã tính phản hồi).
- 16 bài Blog. Bài nhiều nhất có 4 bình luận, 12 bài chưa có bình luận nào.
- Mọi bình luận đã xem có `likeCount = 0`. Người viết là "Người chỉ đường" hoặc "Người mới", không thấy Senpai tin cậy.
- JSON trên site **không có trường `rating`**, tức bản đang chạy chưa có "Đánh giá từ cộng đồng" (PR #60 chưa deploy).

Đây là môi trường demo nên số liệu nhỏ. Kết luận rút ra được: cơ chế xếp hạng phải chạy đúng và dễ giải thích ngay cả
khi **không có tín hiệu nào**. Đó là trạng thái phổ biến nhất hiện nay và vẫn sẽ phổ biến ở quy mô 100–200 người.

---

## 3. Gap Analysis

| Yêu cầu | Hiện trạng | Kết luận |
|---|---|---|
| Ưu tiên chất lượng của từng bình luận | Thứ tự không dùng tín hiệu chất lượng nào (2.2) | **[THIẾU]** |
| Có "Helpful Count" | Không có. Chỉ có Thích và đánh giá sao | **[THIẾU]**, dùng lại đánh giá sao (5.1) |
| Cấp bậc chỉ là tín hiệu phụ | Trên Hỏi-Đáp, cấp bậc đứng thứ 2, trước mọi tín hiệu nội dung | **[RỦI RO]** |
| Công bằng khi chưa ai đánh giá (S02, S08) | Trên Hỏi-Đáp, câu của Senpai luôn đứng ngay sau câu hay nhất | **[RỦI RO]** |
| Tránh vòng lặp "giàu càng giàu" | Câu của Senpai hiện trước → người hỏi dễ chọn làm câu hay nhất → +5 điểm, và danh sách "Senpai giải đáp nhiều" xếp theo số câu hay nhất (`QaRepository.java:168-174`) | **[RỦI RO]**. Đây là suy luận từ mã, chưa có số liệu đo |
| Không dùng trực tiếp `users.points` | Chỉ so với ngưỡng | **[OK]** |
| Không dùng huy hiệu thành tích | Chưa có huy hiệu thành tích | **[OK]**, chưa có gì để dùng |
| Mỗi lượt có trọng số 1 | Thích và sao đều là một dòng cho mỗi người | **[OK]** |
| Mỗi người một lượt trên mỗi bình luận | Khóa chính `(comment_id, user_id)` ở cả hai bảng | **[OK]** |
| Không tự đánh giá | Có ở cả hai. Kiểm tra hộp thư chỉ có ở đánh giá sao | **[OK]** sao / **[RỦI RO]** thích |
| Gửi đồng thời không cộng trùng | Khóa dòng bài rồi dòng bình luận, khóa chính, đếm lại (`BlogActionService.java:560-566`) | **[OK]** |
| Hủy đánh giá cập nhật đúng | Thích: xóa dòng rồi đếm lại. Sao: tính lúc đọc | **[OK]** |
| Tài khoản bị khóa hoặc xóa | Sao: không tính ngay. Thích: vẫn tính trong `like_count` | **[OK]** / **[RỦI RO]** |
| Tài khoản phụ | Sao: chặn cùng hộp thư (R1, R2). Thích: không chặn | Một phần |
| Đánh dấu tài khoản gian lận | Không có cờ riêng. Admin chỉ khóa được tài khoản | **[THIẾU]**, chưa cần làm (mục 11) |
| Chỉ sắp các nút cùng cấp, giữ nguyên cây | Đúng | **[OK]** |
| Quy tắc minh bạch, giải thích được | SRS và trang Tôi mô tả đúng quy tắc hiện tại. Quy tắc mới phải sửa cả hai | Cần sửa tài liệu |
| Chế độ sắp xếp trên giao diện | Không có | **[THIẾU]**, chưa cần (7.5) |
| Logic xếp hạng ở một chỗ | Chỉ `CommentTree` sắp. Riêng việc tính tên cấp bậc bị chép ở 6 chỗ (`ghi-nhan-dong-gop.md:56-71`) | **[OK]** / **[RỦI RO]** |

---

## 4. Business Rules (đề xuất, mã BR-CR) **[ĐỀ XUẤT]**

| Mã | Quy tắc |
|---|---|
| BR-CR-01 | **Lượt hữu ích** là một lượt chấm **4★ hoặc 5★** còn hiệu lực của **tài khoản ACTIVE**, đặt trên bình luận, câu trả lời hoặc phản hồi của người khác. Lượt thích không tính. Không thêm nút "Hữu ích" riêng |
| BR-CR-02 | Mọi lượt có trọng số 1, không nhân theo cấp bậc, điểm hay tuổi tài khoản |
| BR-CR-03 | Bình luận có **ít hơn `rating_min_count` lượt chấm** (Admin chỉnh, 3–20, mặc định 3) thì số lượt hữu ích dùng để xếp là 0. Đây cũng là ngưỡng hiện điểm sao |
| BR-CR-04 | Chỉ bình luận đang hiện (PUBLISHED, tác giả ACTIVE) mới có số lượt hữu ích. Ô trống luôn là 0, kể cả khi bảng còn lượt chấm cũ |
| BR-CR-05 | **Câu trả lời Hỏi-Đáp:** câu hay nhất → số lượt hữu ích giảm dần → `created_at` tăng dần → `id` tăng dần |
| BR-CR-06 | **Bình luận gốc của Blog:** số lượt hữu ích giảm dần → `created_at` tăng dần → `id` tăng dần |
| BR-CR-07 | **Phản hồi ở mọi tầng:** `created_at` tăng dần → `id` tăng dần, không xếp theo hữu ích. Phản hồi luôn nằm dưới bình luận cha và đi theo cha |
| BR-CR-08 | Cấp bậc, tổng điểm và huy hiệu **không** tham gia thứ tự, chỉ để nhận diện ([CHỐT] C2) |
| BR-CR-09 | Mọi người xem thấy cùng một thứ tự. Bình luận của chính mình không được đưa lên đầu |
| BR-CR-10 | Thích hay chấm sao không làm bình luận đổi chỗ khi đang đọc. Thứ tự mới chỉ thấy khi tải lại trang hoặc sau một thao tác vẽ lại cả danh sách từ server: gửi, sửa, xóa bình luận, chọn câu hay nhất, báo cáo (như hiện nay) |
| BR-CR-11 | Câu trả lời hay nhất luôn đứng đầu, kể cả ở chế độ sắp xếp khác nếu sau này có |
| BR-CR-12 | Các quy tắc chấm sao hiện có giữ nguyên (một lượt mỗi người, không tự chấm, hộp thư R1/R2, chỉ tính ACTIVE, ẩn danh) |

---

## 5. Ranking Algorithm Alternatives

### 5.1 Tín hiệu "hữu ích" lấy từ đâu

| | H1 Lượt thích | **H2 Số lượt 4–5★** | H3 4–5★ trừ 1–2★ | H4 Trung bình có trọng số | H5 Nút "Hữu ích" mới |
|---|---|---|---|---|---|
| Ý nghĩa | "Đồng tình, cảm ơn" (`ra-soat…md:335`), không phải hữu ích | Nhãn 4★ đã là "Đúng và hữu ích" / "Bổ sung hữu ích" | Hữu ích trừ có hại | Chất lượng trung bình (như sắp "Đánh giá cao" của Blog, `Ratings.java:131-135`) | Đúng tên gọi |
| Chống gian lận có sẵn | Chặn tự thích. **Không** kiểm tra hộp thư, **có** tính tài khoản bị khóa | Đủ cả: ACTIVE, R1/R2, ẩn danh, khóa dòng | Như H2 | Như H2 | Không có, phải làm lại từ đầu |
| Nhóm bạn dìm một câu xuống | Không dìm được | **Không dìm được**, chỉ tín hiệu tốt mới đẩy lên | **Dìm được** bằng 1★ | **Dìm được** (1★ kéo xuống dưới câu chưa ai chấm) | Tùy thiết kế |
| Câu vừa có nhiều lượt khen vừa nhiều lượt chê | Không biết | Vẫn lên, kèm cảnh báo "đánh giá thấp" nếu trung bình < 3 | Cân bằng | Cân bằng | — |
| Giải thích cho người dùng | Dễ | Dễ: "nhiều người chấm 4–5 sao" | Vừa | Khó | Dễ |
| Đổi schema | Không | Không | Không | Không | Thêm bảng, đi ngược đề xuất rút gọn 87 → 59 bảng |
| Công sức | +1 ngày để vá chống gian lận cho lượt thích | Thấp | Thấp | Thấp | 2–3 ngày, thêm một thao tác thứ ba trên giao diện |

**Chọn H2.** Lý do:

- Dùng lại đúng tín hiệu và đúng các lớp chống gian lận vừa làm xong ở Phase 1–2 của bản rà soát.
- Người mới không bị nhóm khác dìm bằng 1★. Nội dung sai đã có kênh riêng: cảnh báo "đánh giá thấp" và nút Báo cáo.

Nếu nhóm chọn H1 thì phải làm thêm hai việc: kiểm tra hộp thư cho lượt thích, và không đếm lượt thích của tài khoản bị
khóa hoặc xóa (đếm lúc đọc, hoặc đếm lại khi khóa và mở khóa).

### 5.2 Vai trò của cấp bậc

| Phương án | Quy tắc khi hai câu bằng lượt hữu ích | Ưu điểm | Nhược điểm |
|---|---|---|---|
| A | Luôn xét cấp bậc, kể cả khi cùng 0 lượt | Giữ nguyên quyền lợi đã công bố | Khi chưa ai đánh giá thì giống hệt hiện tại: Senpai luôn đứng trước. Sai S02, S08 |
| B | Chỉ xét khi cùng số lượt và số lượt > 0 | Hợp nguyên tắc "uy tín là tín hiệu phụ". Đạt S03 | Một lượt là đủ kích hoạt. Thứ tự đảo ngược khó hiểu. Cấp bậc đo số lượng đóng góp. Gần như không bao giờ xảy ra ở quy mô này (6.2) |
| C | Chỉ xét khi cùng số lượt và số lượt ≥ N | Khó lợi dụng hơn B | Với N ≥ 3, hai câu cùng số lượt gần như không có, nên C gần bằng D nhưng có thêm một tham số. Với N nhỏ thì gần bằng B |
| **D** | Không xét. Cấp bậc chỉ là huy hiệu | Công bằng nhất, đơn giản nhất, dễ giải thích nhất, không có động cơ cày điểm để giành chỗ | Mất một quyền lợi đã ghi trong SRS và trang Tôi. Sai kỳ vọng S03 |

### 5.3 Ngưỡng bắt đầu tính số lượt hữu ích

| | G1: từ 1 lượt | **G2: từ `rating_min_count` lượt** |
|---|---|---|
| Phản ứng | Nhanh | Chậm hơn. Câu chưa đủ lượt xếp theo thời gian |
| Thao túng | Một tài khoản phụ khác hộp thư là đủ đẩy câu của mình lên trên mọi câu chưa ai chấm | Cần 3 tài khoản ACTIVE khác hộp thư |
| Ẩn danh | Khi bình luận chỉ có 1 lượt chấm mà đổi chỗ, người ta suy ra được lượt đó là 4–5★. Điều này đi ngược lý do của RT-04 | Cùng ngưỡng hiện điểm, không lộ thêm gì |
| Giải thích | "Có người chấm 4–5 sao" | "Từ khi đủ 3 lượt đánh giá, câu được nhiều người chấm 4–5 sao đứng trước". Thứ tự khớp với điểm đang hiện |

**Chọn G2.** Cái giá phải trả là khi tín hiệu còn thưa, thứ tự gần như theo thời gian. Ở dữ liệu hiện tại thì đó là
cách trung lập và đúng nhất.

### 5.4 Hướng thời gian khi hòa

| | Cũ trước (tăng dần) | Mới trước (giảm dần) |
|---|---|---|
| SRS | Đúng UC 1.4 và 1.15 | Phải sửa |
| Đọc hội thoại | Tự nhiên ("như bạn ở trên nói…") | Đứt mạch |
| Ổn định khi đọc | Bình luận mới thêm vào cuối, bình luận cũ giữ chỗ | Mỗi bình luận mới đẩy mọi bình luận khác xuống |
| Lợi thế người đến trước | Có | Không, người đến sau được lợi |
| Lợi dụng | Không lợi dụng được bằng thời gian | Đăng lại (cách 15 giây, `BlogActionService.java:68`; chỉ chặn chép nguyên văn ở bài khác, `:495-508`) để giữ vị trí đầu |
| Thấy ngay bình luận mình vừa gửi | Trang tự cuộn tới (`blog-detail.js:974-979`) | Nằm ngay dưới ô nhập |

**Khuyến nghị: cũ trước cho cả Blog và Hỏi-Đáp.** Một quy tắc dùng chung, nên Blog chính là Hỏi-Đáp không có câu hay
nhất. Lợi thế của người đến trước là có thật, nhưng với chuỗi chỉ 1–4 bình luận thì không đáng kể. Khi có chuỗi dài,
nên giải quyết bằng chế độ "Mới nhất" (7.5), không đổi thứ tự mặc định.

---

## 6. Trade-off Analysis

### 6.1 Các thiên lệch, hiện trạng và cách xử lý

| Vấn đề | Hiện trạng | Với khuyến nghị (H2 + G2 + D + cũ trước) |
|---|---|---|
| **Position bias** (câu đầu được chú ý nhiều hơn) | Hỏi-Đáp: chỗ đầu (sau câu hay nhất) dành sẵn cho Senpai | Chỗ đầu thuộc về câu hay nhất, rồi câu được cộng đồng chấm hữu ích, rồi câu đăng trước. Chuỗi ngắn nên ảnh hưởng nhỏ |
| **Cold start** (bình luận mới chưa có dữ liệu) | Cấp bậc lấp chỗ trống | Thời gian lấp chỗ trống, trung lập với mọi cấp bậc |
| **Rich-get-richer** | Có vòng lặp: Senpai hiện trước → được chọn hay nhất → +5 → tiếp tục là Senpai, và lên "Senpai giải đáp nhiều" | Vòng lặp bị cắt vì cấp bậc không còn quyết định vị trí. Câu hay nhất (+5) vẫn do người hỏi chọn |
| **Reputation bias** (đánh giá theo cấp bậc người viết) | Huy hiệu hiện cạnh mọi tên, kể cả "Người mới" | Không xử lý được bằng thứ tự. Nên kết hợp C1 của `ghi-nhan-dong-gop.md` (không hiện "Người mới" cạnh nội dung) để người mới trông trung lập ([CHỐT] C10) |
| **First-mover advantage** | Có (cũ trước) | Vẫn còn khi hòa. Chấp nhận vì chuỗi ngắn. Để ngỏ chế độ "Mới nhất" |
| **Ranking manipulation** | Cày điểm lên 300 là có chỗ đầu | Cày điểm không còn tác dụng. Đẩy bằng tài khoản phụ cần 3 tài khoản ACTIVE khác hộp thư, và Admin khóa một tài khoản là lượt chấm của nó mất tác dụng ngay |

### 6.2 Phản biện Conditional Rank Priority (phương án B)

1. **Một lượt là đủ kích hoạt.** Ví dụ: câu của người mới có 1 lượt hữu ích, Senpai dùng một tài khoản phụ khác hộp thư
   chấm cho câu mình 1 lượt. Hai bên hòa 1–1 và Senpai được đẩy lên. Theo G2 thì cần 3 lượt chấm, khó hơn, nhưng cơ chế
   này vẫn chỉ có lợi cho người có cấp bậc cao.
2. **Thứ tự đảo ngược khó giải thích.** Người mới A đăng trước, Senpai B đăng sau. Khi cả hai có 0 lượt thì A đứng
   trước. Khi **cả hai cùng được 1 lượt** thì B đứng trước. Được ghi nhận ngang nhau mà A lại **tụt hạng**. Rất khó giải
   thích điều này với người dùng và với hội đồng.
3. **Cấp bậc không đo chuyên môn trả lời.** Mỗi bài viết hoặc câu hỏi +10 (`PointService.java:32`), review +10 (`:27`),
   câu hay nhất chỉ +5 (`:23`). Giới hạn đăng mỗi ngày chỉ áp cho tài khoản dưới 7 ngày (`CLAUDE.md:68`). Một người đặt
   30 câu hỏi là thành Senpai tin cậy và được ưu tiên khi trả lời người khác.
4. **Lợi ích thực tế gần bằng 0.** Ở dữ liệu thật (2.8), hai câu trả lời cùng một câu hỏi, cùng số lượt hữu ích > 0 gần
   như không xảy ra. Trong khi đó vẫn phải trả giá: thêm một quy tắc, thêm test, và một câu trong SRS hứa nhiều hơn những
   gì thực tế diễn ra.
5. **Thay đổi ngầm:** B ba mức (Senpai > Người chỉ đường > Người mới) khác code hiện tại, vốn chỉ có hai mức. Nếu chọn B
   thì phải nói rõ điều này.

### 6.3 Ma trận kịch bản

Đối chiếu kỳ vọng trong đề bài. Giả sử số lượt hữu ích ở S01, S03, S04, S06 đều đã qua ngưỡng G2.

| # | Kỳ vọng | Hiện tại | A | B | C (N = 3) | **D (khuyến nghị)** |
|---|---|---|---|---|---|---|
| S01 | A (10) trước B (5) | QA: **B** ✗ | ✓ | ✓ | ✓ | ✓ |
| S02 | QA: A (đăng trước) trước | **B** ✗ | ✗ | ✓ | ✓ | ✓ |
| S03 | QA: B (Senpai) trước | ✓ | ✓ | ✓ | ✓ | **Theo thời gian**: A nếu A đăng trước. Khác kỳ vọng, cần nhóm chốt (C2) |
| S04 | A (đăng trước) trước | ✓ | ✓ | ✓ | ✓ | ✓ |
| S05 | Câu hay nhất trước | ✓ | ✓ | ✓ | ✓ | ✓ |
| S06 | Blog: A (đăng sau) trước | **B** (cũ trước) | Cấp bậc không áp dụng cho Blog. Kết quả chỉ phụ thuộc hướng thời gian | | | Với cũ trước: **B** đứng trước, vì đăng trước chứ không vì cấp bậc. Khác kỳ vọng, cần chốt (C3) |
| S07 | Ổn định theo id | ✓ | ✓ | ✓ | ✓ | ✓ (id tăng dần) |
| S08 | Không ưu tiên cấp bậc | QA ✗ | ✗ | ✓ | ✓ | ✓ |
| S09 | Chỉ hiện bình luận hợp lệ | ✓ | ✓ | ✓ | ✓ | ✓ nếu làm BR-CR-04 |
| S10 | Đổi cấp bậc | Thứ tự đổi khi qua mốc 300 | Đổi khi hòa | Đổi khi hòa > 0 | Đổi khi hòa ≥ 3 | **Không đổi** |

---

## 7. Recommended TO-BE Solution **[ĐỀ XUẤT]**

### 7.1 Quy tắc

```text
helpful(c) = 0                                   nếu c không hiện (ô trống, bị ẩn, tác giả bị khóa hoặc đã xóa)
           = 0                                   nếu số lượt chấm của tài khoản ACTIVE < rating_min_count
           = số lượt chấm 4–5★ của tài khoản ACTIVE      trường hợp còn lại

Cấp gốc (Hỏi-Đáp và Blog):
    ORDER BY (c.id = best_comment_id) DESC,     -- bài Blog không có câu hay nhất, bước này không có tác dụng
             helpful(c) DESC,
             c.created_at ASC,
             c.id ASC
Phản hồi:
    ORDER BY c.created_at ASC, c.id ASC
```

Đây là quy tắc nghiệp vụ, không phải câu SQL thật. Việc sắp xếp vẫn diễn ra trong Java (`CommentTree`), vì cần cây
và quy tắc ô trống (mục 8).

### 7.2 Vì sao chọn phương án này

- **Chất lượng nội dung:** sau câu hay nhất, tín hiệu duy nhất là đánh giá của cộng đồng về chính câu đó.
- **Công bằng:** khi chưa có tín hiệu, mọi người được xếp như nhau, theo thời gian đăng.
- **Ghi nhận uy tín:** qua huy hiệu, điểm cộng "Bài nổi bật", duyệt ghim tự động từ 100 điểm, và "Senpai giải đáp
  nhiều". Không qua thứ tự bình luận.
- **Chống gian lận:** dùng lại toàn bộ các lớp đã có, thêm ngưỡng 3 lượt. Cày điểm không còn mang lại chỗ đứng.
- **Dễ giải thích:** một câu là nói hết (7.3). Thứ tự khớp với điểm sao đang hiện.
- **Dễ bảo trì:** một Comparator dùng chung cho hai loại nội dung. Bỏ được tham số `question` và `senpaiMinPoints`.

### 7.3 Câu giải thích cho người dùng (dùng trong SRS, có thể hiện dưới tiêu đề danh sách)

> Câu trả lời hay nhất đứng đầu. Sau đó là những câu đã có từ 3 lượt đánh giá và được nhiều thành viên chấm 4–5 sao,
> rồi đến các câu còn lại theo thời gian đăng. Cấp bậc không ảnh hưởng thứ tự.

### 7.4 Ghi nhận uy tín không qua thứ tự

- Giữ huy hiệu cấp bậc cạnh tên. Nên theo C1 của `ghi-nhan-dong-gop.md`: chỉ hiện từ Người chỉ đường trở lên.
- Mốc 300 trên trang Tôi còn lại dòng "+10 điểm ưu tiên khi xếp hạng Bài nổi bật". Bỏ dòng "Câu trả lời trong Hỏi đáp
  được hiện trước". Không tự bịa thêm quyền lợi mới; nếu muốn thêm thì nhóm chốt (C6).

### 7.5 Các chế độ sắp xếp trên giao diện

| Chế độ | Blog | Hỏi-Đáp | Đánh giá |
|---|---|---|---|
| Hữu ích nhất (mặc định, theo 7.1) | Cần | Cần | Server quyết định. Đây là thứ tự mặc định duy nhất |
| Mới nhất | Có ích khi chuỗi dài | Có ích vì thủ tục ở Nhật thay đổi theo thời gian, câu trả lời mới có thể đúng hơn | **Để sau.** Nếu làm thì sắp ở trình duyệt và câu hay nhất vẫn ghim đầu |
| Cũ nhất | Trùng với mặc định khi chưa có đánh giá | Như Blog | Không cần |
| Thành viên uy tín | Đưa cấp bậc thành tín hiệu chính, trái nguyên tắc | Như Blog | **Không làm** |

- **Chưa cần làm ngay.** Mỗi bài chỉ có 1–4 bình luận, thêm nút chọn chế độ chỉ làm rối. Nên xem lại khi có chuỗi trên
  khoảng 10 bình luận gốc.
- **Nếu làm "Mới nhất", sắp ở frontend.** Cây đã có sẵn trên trang và chế độ này chỉ sắp theo thời gian. Nếu thêm tham số
  API thì mọi thao tác trả lại chi tiết bài (gửi, chọn câu hay nhất, sửa, báo cáo, xóa) cũng phải mang theo tham số đó.
  Logic "hữu ích" vẫn chỉ nằm ở server.
- **Không làm cây nhảy chỗ đột ngột.** Đổi chế độ chỉ khi người dùng bấm. Thích hay chấm sao không sắp lại cây (đã đúng
  như vậy, 2.5).

### 7.6 Phương án dự phòng nếu nhóm muốn giữ quyền lợi Senpai

Dùng B có ngưỡng: `helpful DESC, (helpful > 0 ? rankLevel : 0) DESC, created_at ASC, id ASC`, với `helpful` đã qua
ngưỡng G2. Cần thêm `Ranks.levelOf(points)` trong thành phần `Ranks` (`ghi-nhan-dong-gop.md:97-106`) để không tạo bản
sao thứ 7 của đoạn đọc bảng `ranks`. Phải chốt xét hai mức hay ba mức. Câu trong SRS sửa thành *"…answers by 'Senpai
tin cậy' come first among answers that the community rated equally helpful"*. Công sức thêm 0,25–0,5 ngày.

---

## 8. Technical Design **[ĐỀ XUẤT]**

### 8.1 Đặt logic xếp hạng ở đâu

- **Server, một chỗ duy nhất:** lớp mới `feature/blog/CommentOrder` (package-private), chứa Comparator của cấp gốc và
  của phản hồi. `CommentTree` dùng lớp này. Không có nơi nào khác sắp xếp bình luận.
- **Ý nghĩa của các mức sao nằm ở `Ratings`:** thêm hằng `HELPFUL_FROM = 4` cạnh `HIGH_FROM` và `LOW_UNDER`, và hàm
  `helpfulForOrder`. Nghĩa của sao được định nghĩa một lần, dùng chung cho mọi nơi.
- **Frontend và ứng dụng di động:** vẽ theo thứ tự server trả về, không tự sắp lại. Ngoại lệ duy nhất là chế độ
  "Mới nhất" người đọc tự chọn trên trang web (`lib/comment-order.js`, 11/12/2026), chỉ sắp theo thời gian.

### 8.2 Thay đổi theo file

| File | Thay đổi |
|---|---|
| `Ratings.java` | `HELPFUL_FROM = 4`. `Sum` thêm thành phần `helpful`, giữ một constructor 2 tham số (`helpful = 0`) để `BlogFeedRepository.ratingsOf` và các chỗ gọi khác không phải sửa. Thêm `static int helpfulForOrder(Sum s, int minCount)`: trả 0 khi `s == null` hoặc `s.count() < minCount`, ngược lại trả `s.helpful()` |
| `BlogDetailRepository.java:296-307` | Câu `commentRatings` thêm `SUM(r.stars >= 4)`. Vẫn một câu, gom theo bình luận, chỉ tính ACTIVE |
| `CommentOrder.java` (mới) | `topLevel(Long bestId, ToIntFunction<CommentRow> helpful)` và `REPLIES` |
| `CommentTree.java:40-69` | `build` bỏ `question` và `senpaiMinPoints`, nhận hàm `helpful` (hoặc Comparator). Phản hồi dùng `CommentOrder.REPLIES`. Sửa javadoc `:18-30` |
| `BlogDetailService.java:67-81` | Bỏ `senpaiMin` (bảng `ranks` vẫn đọc để lấy tên cấp bậc). `helpful = r -> CommentTree.visible(r, null) ? Ratings.helpfulForOrder(commentRatings.get(r.id()), ratingMin) : 0`. Gọi `visible(r, null)` để thứ tự không phụ thuộc người xem (BR-CR-09) |
| `profile.js:16` | Bỏ dòng quyền lợi "Câu trả lời trong Hỏi đáp được hiện trước" |
| Test | Xem mục 12 |

### 8.3 Phác thảo mã

```java
/** The order of top-level comments and answers (Blog and Hỏi-Đáp) and of replies (BR-CR-05..07). */
final class CommentOrder {

    static final Comparator<CommentRow> REPLIES = Comparator.comparing(CommentRow::createdAt,
            Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(CommentRow::id);

    /** Best answer, then more 4–5★ ratings ({@link Ratings#helpfulForOrder}), then oldest, then lowest id. */
    static Comparator<CommentRow> topLevel(Long bestCommentId, ToIntFunction<CommentRow> helpful) {
        return Comparator.comparingInt((CommentRow r) -> r.id().equals(bestCommentId) ? 0 : 1)
                .thenComparing(Comparator.comparingInt(helpful).reversed())
                .thenComparing(REPLIES);
    }
}
```

### 8.4 Hiệu năng, N+1 và bộ nhớ đệm **[OK]**

- **Không có N+1.** Cấp bậc có sẵn trong câu JOIN `users`. Lượt chấm đọc bằng một câu gom cho cả bài. Đề xuất chỉ thêm
  một cột vào câu đó, không thêm câu truy vấn nào. `rating_min_count` đã được đọc sẵn (`BlogDetailService.java:74`).
- **Sắp xếp trong bộ nhớ** O(n log n) với n là số bình luận của một bài. Không cần thêm index: khóa chính
  `(comment_id, user_id)` và `idx_comments_blog` đã đủ.
- **Không lưu thứ tự vào đâu cả.** Thứ tự được tính ở mỗi request, nên khóa hoặc mở khóa người chấm, đổi ngưỡng, hay
  xóa tài khoản đều có tác dụng ngay.

### 8.5 API contract, tương thích ngược và ứng dụng di động

- **JSON giữ nguyên hình dạng** (`BlogDetail`, `CommentNode`). Chỉ thứ tự phần tử trong `comments` thay đổi. Không cần
  phiên bản API mới.
- **Không đề xuất thêm trường `helpfulCount`.** Số lượt chấm dưới ngưỡng không nên lộ (lý do của RT-04), và trang đã có
  khối điểm sao. Nếu sau này cần thì chỉ thêm trường, không xóa trường nào.
- **Ứng dụng di động** gọi `GET /api/blogs/{id}` và `GET /api/questions/{id}` (`docs/mobile/mobile-app-analysis.md:110`,
  `:125`). **[RỦI RO]** Repo của ứng dụng không có trong workspace này. Cần kiểm tra ứng dụng vẽ theo thứ tự API hay tự
  sắp lại, và có hiện chữ "Senpai được ưu tiên" ở đâu không.

---

## 9. Impact Analysis

**Backend**

- Sửa 4 file: `Ratings`, `BlogDetailRepository`, `CommentTree`, `BlogDetailService`. Thêm 1 file: `CommentOrder`.
- Không đụng `BlogActionService`, `PointService` hay quy tắc chấm sao.
- Thành phần `Ranks` (`ghi-nhan-dong-gop.md`) không còn cần cho việc xếp hạng; khi nào làm thì độc lập. Riêng phương án
  B thì cần.

**Frontend**

- Phase 1 không sửa trang, vì trang vẽ theo thứ tự server trả về.
- Chỉ sửa chữ trong `profile.js:16`.
- Câu giải thích ở 7.3 dưới tiêu đề danh sách là tùy chọn.

**Database**

- Không có. Không migration, không index, không ghi gì lên database chung.

**API và ứng dụng di động**

- Hình dạng JSON giữ nguyên, chỉ đổi thứ tự.
- Cần xác nhận phía ứng dụng di động (8.5).

**SRS và tài liệu**

- SRS UC 1.4 bước 5, sửa thành: *"…top-level comments that the community rated helpful first (4–5★ ratings, counted
  once a comment has the minimum number of ratings, 3 by default), then oldest first; replies under each comment, oldest
  first."*
- SRS UC 1.15 bước 4, sửa thành: *"…the best answer first with the badge …, then answers rated helpful by the community
  (same rule), then the others oldest first, each with its replies."*
- SRS mục "Ranks and perks": bỏ *"answers in Q&A are listed first"*. Sửa luôn hai dòng "Bài nổi bật" cho khớp code (điểm
  cộng 5 / 10 tự động).
- `CLAUDE.md`: thêm quy tắc thứ tự vào phần Post Detail và Hỏi-Đáp; sửa câu "No … comment order … from stars yet"
  (`:656`).
- `danh-gia-bai-viet-va-binh-luan.md:282, :290-291` và `ra-soat-danh-gia-cong-dong.md:481`: ghi chú rằng báo cáo này
  thay cho đề xuất cũ.
- File Excel Unit Test: các dòng UTC-087, UTC-224, UTC-225, UTC-226.

**Quyền lợi đã công bố**

- Người đang là Senpai tin cậy mất một quyền lợi hiện trên trang Tôi, nên cần thông báo khi đổi.
- Trong dữ liệu thật đã xem không có câu trả lời nào của Senpai tin cậy, nên thứ tự đang hiển thị trên site không đổi.

**Test**

- 6 test phải viết lại (2.7) và thêm test mới (mục 12).

---

## 10. Edge Cases

| # | Tình huống | Hành vi đề xuất | Bằng chứng / ghi chú |
|---|---|---|---|
| E1 | Câu hay nhất bị ẩn vì báo cáo | Không ghim; khôi phục thì ghim lại | `BlogDetailService.java:71-72` **[OK]** |
| E2 | Tác giả tự xóa câu hay nhất | Gỡ dấu, rút +5, xếp lại theo 7.1 | `BlogActionService.java:406-409` **[OK]** |
| E3 | Câu hay nhất của tài khoản bị khóa | Không hiện, không ghim; mở khóa thì trở lại | `ActiveAuthors`, `CommentTree.visible` **[OK]** |
| E4 | `best_comment_id` trỏ vào một phản hồi (dữ liệu cũ) | Không tạo mới được; Comparator gốc không ảnh hưởng tầng dưới | `BlogActionService.java:208-210` |
| E5 | Bình luận HIDDEN còn phản hồi và vẫn còn lượt chấm cũ | Thành ô trống, `helpful = 0`, giữ vị trí theo thời gian | `hideComment` không xóa lượt chấm (`BlogDetailRepository.java:456-458`). **[RỦI RO]** nếu quên BR-CR-04 thì ô trống bị đẩy lên đầu |
| E6 | Ô trống do tác giả tự xóa | Lượt thích và lượt chấm đã bị xóa | `BlogDetailRepository.java:442-448` **[OK]** |
| E7 | Người chấm bị khóa | Lượt không tính ngay; tụt dưới ngưỡng thì `helpful = 0` | `Ratings.ACTIVE_RATER` **[OK]** |
| E8 | Người chấm xóa tài khoản | Lượt chấm bị xóa | `ProfileService.java:229` **[OK]** |
| E9 | Admin đổi `rating_min_count` | Thứ tự đổi ngay ở request kế tiếp | Đọc ở mỗi request (`BlogDetailService.java:74`) |
| E10 | Bình luận được sửa sau khi đã nhận 4–5★ | Lượt chấm giữ nguyên | **[RỦI RO]** "mồi rồi đổi": chưa có `edited_at` (RT-06). Giảm nhẹ nhờ bộ lọc từ khóa và đường link khi sửa (`BlogActionService.java:285-287`) và nút Báo cáo |
| E11 | Hai bình luận cùng giây | Xếp theo `id` | `created_at` là DATETIME tính đến giây (V1:482) **[OK]** |
| E12 | Vừa nhiều 4–5★ vừa nhiều 1–2★ | Vẫn được đẩy lên; hiện cảnh báo "đánh giá thấp" nếu trung bình < 3 | **[RỦI RO]** nhỏ, theo dõi khi có dữ liệu |
| E13 | Chuỗi phản hồi sâu hơn 20 tầng | Không đổi | `CommentTree.shownParents` **[OK]** |
| E14 | Người khác chấm sao trong lúc mình đang đọc | Không nhảy chỗ; tải lại mới thấy thứ tự mới | 2.5 **[OK]** |
| E15 | Câu hỏi không được chấm sao (RT-05) | Câu trả lời, bình luận và phản hồi của câu hỏi vẫn được chấm, nên H2 vẫn áp dụng | `BlogActionService.java:137-140, :306-321` |
| E16 | Bình luận của chính người xem | Không ưu tiên lên đầu (BR-CR-09) | |
| E17 | Bảng `ranks` rỗng | Không ảnh hưởng (phương án D) | Test UTC-226 viết lại |
| E18 | Bài đang PROCESSING hoặc HIDDEN (chỉ tác giả xem được) | Bình luận vẫn xếp như thường | |
| E19 | Câu của Senpai đứng sau câu của người mới khi chưa ai đánh giá | Đúng quy tắc mới. Khác những gì trang Tôi đang hứa nếu chưa sửa `profile.js` | Sửa cùng đợt |

---

## 11. Anti-abuse Strategy

| Hành vi | Đã có | Khoảng trống | Đề xuất |
|---|---|---|---|
| Tự chấm bình luận của mình | `OWN_CONTENT` (`BlogActionService.java:312-314`), R1 cùng hộp thư với tác giả (`:347-349`) | | Giữ nguyên |
| Tài khoản phụ cùng hộp thư (`+tag`, dấu chấm Gmail) | R2 (`:350-352`), `AuthRules.mailboxOf` (`AuthRules.java:75-77`) | | Giữ nguyên |
| Tài khoản phụ khác hộp thư hoặc khác nhà cung cấp | Giới hạn gửi mã đăng ký: 5 mã một giờ cho mỗi địa chỉ IP, 300 mã một ngày cho cả site | `mailboxOf` chỉ bỏ `+tag` và dấu chấm Gmail. Không nhận ra alias của Outlook, Gmail khác, hay tên miền riêng (`AuthRules.java:69-74`) **[RỦI RO]** | Ngưỡng 3 lượt (G2). Admin khóa một tài khoản là lượt chấm của nó mất tác dụng ngay. Chấp nhận ở quy mô này |
| Nhóm bạn chấm cho nhau | Không | **[THIẾU]** | Chưa làm. Khi có dữ liệu, có thể thêm cho Moderator một truy vấn "chấm qua lại" (A chấm B ≥ 4★ và B chấm A ≥ 4★ nhiều lần) |
| Gửi đồng thời | Khóa dòng bài rồi dòng bình luận, khóa chính, upsert | | Giữ nguyên **[OK]** |
| Đổi sao liên tục | Chỉ ghi đè một dòng; frontend chỉ vẽ kết quả mới nhất | | Giữ nguyên **[OK]** |
| Cày điểm để lên Senpai giành chỗ | — | Hiện có động cơ này | Phương án D bỏ hẳn động cơ |
| Bấm thích để đẩy lên | Lượt thích không dùng để xếp | | Giữ nguyên |
| Dìm câu người khác bằng 1★ | H2 không trừ | | Chỉ ảnh hưởng điểm trung bình và cảnh báo |
| "Mồi rồi đổi" (sửa nội dung sau khi được chấm cao) | Lọc từ khóa và đường link khi sửa, nút Báo cáo | **[RỦI RO]** | Phase 2 của bản rà soát: thêm `edited_at`, chỉ tính lượt chấm sau lần sửa cuối |
| Đánh dấu tài khoản gian lận | Admin khóa (chuyển LOCKED) | Không có cờ riêng **[THIẾU]** | Chưa cần. Khóa đã đủ vì lượt chấm được tính lúc đọc |

Mọi lượt chấm có trọng số 1 (`COUNT` / `SUM` trên từng dòng). Không nhân trọng số theo cấp bậc. **[OK]**

---

## 12. Test Cases và Acceptance Criteria

### 12.1 Test case

**Unit test cho `CommentOrder` / `CommentTree`** (thuần Java, không cần database):

| Mã | Kịch bản | Mong đợi |
|---|---|---|
| TC-CR-01 | S01: người mới 10 lượt, Senpai 5 lượt (QA và Blog) | Người mới trước |
| TC-CR-02 | S02: cùng 0 lượt, người mới đăng trước (QA) | Người mới trước |
| TC-CR-03 | S03: cùng 5 lượt, người mới đăng trước | Người mới trước (D). Nếu chọn B: Senpai trước |
| TC-CR-04 | S04: 500 và 5.000 điểm, cùng 5 lượt, A đăng trước | A trước |
| TC-CR-05 | S05: câu hay nhất 0 lượt, câu khác 100 lượt | Câu hay nhất trước |
| TC-CR-06 | S06: Blog, cùng 5 lượt, A đăng sau | B trước (cũ trước, theo C3) |
| TC-CR-07 | S07: cùng giây, khác id; đưa đầu vào xáo trộn | id tăng dần, kết quả giống nhau mọi lần |
| TC-CR-08 | S08: mọi câu 0 lượt, nhiều cấp bậc | Đúng thứ tự thời gian |
| TC-CR-09 | S09: bình luận HIDDEN còn phản hồi và còn lượt chấm | Ô trống, `helpful = 0`, giữ vị trí theo thời gian; bình luận HIDDEN không có phản hồi thì biến mất |
| TC-CR-10 | S10: tác giả từ 299 lên 300 điểm | Thứ tự không đổi |
| TC-CR-11 | Ngưỡng G2: câu có 2 lượt (5★, 5★) và câu có 3 lượt (4★, 4★, 1★) | Câu 3 lượt trước (helpful 2 so với 0) |
| TC-CR-12 | Phản hồi có nhiều lượt hữu ích | Vẫn xếp cũ trước dưới bình luận cha; cha đổi chỗ thì kéo theo cả cây con |
| TC-CR-13 | Câu hay nhất không còn hiện | Không ghim, xếp theo 7.1 |
| TC-CR-14 | Bảng `ranks` rỗng | Không ảnh hưởng thứ tự |

**Test service** (`BlogDetailServiceTest`, Mockito):

| Mã | Kịch bản | Mong đợi |
|---|---|---|
| TC-CR-15 | Tính `helpful` từ `commentRatings` | Đọc `ratingMinCount`; không phụ thuộc người xem (khách và thành viên thấy cùng thứ tự) |

**Test toàn luồng** (MockMvc, database test riêng):

| Mã | Kịch bản | Mong đợi |
|---|---|---|
| TC-CR-16 | 3 thành viên chấm 4★ một câu trả lời | GET trả câu đó ngay sau câu hay nhất. Admin khóa 1 người chấm → còn 2 lượt, dưới ngưỡng → trở về thứ tự thời gian. Mở khóa → trở lại |
| TC-CR-17 | Bỏ lượt chấm | Thứ tự trở lại như trước |
| TC-CR-18 | Người chấm xóa tài khoản | Lượt mất, thứ tự tính lại |
| TC-CR-19 | Gửi bình luận | Phản hồi có thứ tự mới; JSON giữ đủ các trường cũ |
| TC-CR-20 | Bình luận có nhiều lượt thích | Không đổi thứ tự (lượt thích không dùng để xếp) |
| TC-CR-21 | Hồi quy | `RatingRulesFlowTest` (hộp thư, tự chấm, 404) và `RatingRaceFlowTest` vẫn qua |

**Viết lại các test cũ:**

- UTC-087: giữ ý nghĩa "Senpai không được đưa lên", mở rộng sang QA.
- UTC-224 và UTC-225: chuyển thành "Senpai không được đưa lên trên QA".
- UTC-226: chuyển thành "bảng `ranks` không ảnh hưởng".
- TC-1.18-02 và `BlogDetailRulesTest.bestAnswerFirstThenSenpaiOnQuestions`: viết lại theo thứ tự mới.

**Frontend:** phase 1 không cần test mới. Nếu sau này làm chế độ "Mới nhất" thì thêm test Node cho hàm sắp cây.

### 12.2 Acceptance Criteria

| Mã | Given | When | Then |
|---|---|---|---|
| AC-01 | Câu hỏi có câu hay nhất X | Bất kỳ ai mở câu hỏi | X đứng đầu |
| AC-02 | Không câu trả lời nào đủ `rating_min_count` lượt chấm | Mở câu hỏi hoặc bài viết | Cũ trước rồi id, bất kể cấp bậc |
| AC-03 | Y đủ ngưỡng và có k ≥ 1 lượt 4–5★; Z chưa đủ ngưỡng | Mở trang | Y đứng trước Z (trừ khi Z là câu hay nhất) |
| AC-04 | Hai câu cùng `helpful` | Gọi nhiều lần, bằng nhiều tài khoản khác nhau | Câu đăng trước đứng trước, rồi id nhỏ hơn; kết quả luôn như nhau |
| AC-05 | Đổi điểm của tác giả từ 0 lên 5.000 | Mở lại trang | Thứ tự không đổi |
| AC-06 | Bình luận cha đổi vị trí | Mở trang | Các phản hồi vẫn nằm dưới cha, cũ trước |
| AC-07 | Bình luận bị ẩn, gỡ, hoặc của tác giả bị khóa | Mở trang | Không hiện. Nếu còn phản hồi thì hiện ô trống với `helpful = 0` ở vị trí theo thời gian |
| AC-08 | Người chấm bị khóa | Mở trang | Lượt của người đó không tính; mở khóa thì tính lại |
| AC-09 | Đang đọc trang | Thích hoặc chấm sao | Không bình luận nào đổi chỗ cho tới khi tải lại hoặc gửi bình luận |
| AC-10 | Ứng dụng di động và trang web cũ | Gọi API chi tiết | Các trường JSON không đổi |
| AC-11 | Bài có 200 bình luận | GET chi tiết | Không thêm câu truy vấn nào so với hiện tại |

---

## 13. Implementation Roadmap

1. **Bước 0, trước khi code.**
   - Nhóm chốt C1–C4 và C6.
   - Deploy PR #60 lên senpaioi.com. Đánh giá sao chưa có trên site thì quy tắc mới cũng chưa có dữ liệu để chạy.
2. **Bước 1, backend và test.**
   - Viết test thất bại trước: TC-CR-01 đến 14.
   - Làm `CommentOrder`, `Ratings.helpfulForOrder` và thêm cột trong câu SQL, rồi nối vào `CommentTree` và
     `BlogDetailService`.
   - Viết lại 6 test cũ.
   - Chạy các bộ test blog, qa, rating, use case Hỏi-Đáp. Không cần database chung.
3. **Bước 2, tài liệu và giao diện.**
   - `profile.js:16`.
   - `CLAUDE.md`.
   - SRS: UC 1.4, UC 1.15, mục perks.
   - Các dòng UTC trong file Excel.
   - Ghi chú vào hai tài liệu cũ.
4. **Bước 3, deploy và kiểm tra.**
   - Gọi GET công khai trên site để đối chiếu thứ tự.
   - Kiểm tra ứng dụng di động (8.5).
5. **Bước 4, sau khoảng 1 tháng có dữ liệu.** Xem lại các việc sau:
   - Chế độ "Mới nhất".
   - Chỉ tính lượt của tài khoản từ 7 ngày tuổi (C8).
   - `edited_at` cho chống "mồi rồi đổi".
   - Truy vấn "chấm qua lại".
   - Có cần chuyển sang H3 hoặc H4 không.

---

## 14. Effort Estimation

| Hạng mục | Ước tính |
|---|---|
| Backend: `CommentOrder`, `Ratings`, câu SQL, nối vào service | 0,5 ngày |
| Test: 14 unit, 1 service, 6 luồng; viết lại 6 test cũ; chạy hồi quy | 0,5–0,75 ngày |
| Tài liệu: SRS, `CLAUDE.md`, `profile.js`, file Excel, ghi chú hai tài liệu cũ | 0,25–0,5 ngày |
| Deploy và kiểm tra trên site | 0,25 ngày |
| **Tổng phương án khuyến nghị** | **1,5–2 ngày** |
| Thêm nếu chọn B (`Ranks.levelOf`, test hai hoặc ba mức) | +0,25–0,5 ngày |
| Thêm nếu chọn H1 (vá chống gian lận cho lượt thích) | +1 ngày |
| Chế độ "Mới nhất" ở frontend, có test Node | +0,5–1 ngày |
| Chỉ tính lượt của tài khoản từ 7 ngày tuổi | +0,5 ngày |

---

## 15. Các quyết định nghiệp vụ cần nhóm xác nhận **[CHỐT]**

| # | Câu hỏi | Khuyến nghị |
|---|---|---|
| C1 | "Hữu ích" nghĩa là gì: lượt thích, lượt chấm 4–5★, hay một nút mới? | **Lượt chấm 4–5★ của tài khoản ACTIVE** (H2) |
| C2 | Cấp bậc có tham gia thứ tự không? | **Không (D).** Dự phòng B có ngưỡng (7.6) nếu muốn giữ dòng quyền lợi. Chọn D thì kỳ vọng của S03 đổi thành "theo thời gian" |
| C3 | Blog, khi bằng lượt hữu ích: cũ trước hay mới trước? | **Cũ trước.** Chọn vậy thì kỳ vọng của S06 đổi thành "B trước vì đăng trước" |
| C4 | Số lượt hữu ích tính từ 1 lượt hay từ `rating_min_count` lượt? | **Từ `rating_min_count`** (G2) |
| C5 | Phản hồi có xếp theo hữu ích không? | **Không**, giữ cũ trước |
| C6 | Quyền lợi của Senpai tin cậy sau khi bỏ "câu trả lời hiện trước"; sửa mục perks của SRS cho khớp code | Bỏ dòng đó, không thêm quyền lợi mới. Sửa luôn hai dòng "Bài nổi bật" đang sai |
| C7 | Có làm chế độ sắp xếp trên giao diện không? | **Chưa.** Khi có chuỗi trên khoảng 10 bình luận gốc thì làm "Mới nhất" ở frontend. *Đã làm ngày 11/12/2026 theo yêu cầu người dùng.* |
| C8 | Có chỉ tính lượt chấm của tài khoản từ 7 ngày tuổi không? | **Chưa.** Lúc mới ra mắt, mọi tài khoản đều mới |
| C9 | Có thay đề xuất cũ "≥ 4,0 → Senpai → cũ nhất" (`danh-gia-bai-viet-va-binh-luan.md:282`) không? | **Có**, báo cáo này thay đề xuất đó |
| C10 | Có hiện huy hiệu "Người mới" cạnh nội dung không? | Theo C1 của `ghi-nhan-dong-gop.md`: **không**, để giảm reputation bias |
| C11 | Nhóm có đồng ý sửa SRS UC 1.4 và UC 1.15 không? | Có. Đây là điều kiện bắt buộc trước khi code, vì đổi hành vi đã đặc tả |

---

## Phụ lục A. Bằng chứng (file:dòng)

| Nội dung | Vị trí |
|---|---|
| Comparator hiện tại | `src/main/java/com/sep490/vsa/feature/blog/CommentTree.java:60-65`, `:68`, `:122` |
| Ô trống, bình luận còn hiện được | `CommentTree.java:111-114`, `:124-131` |
| Độ sâu, gắn vào tổ tiên | `CommentTree.java:76-108`; `BlogActionService.java:66` |
| Ngưỡng Senpai, câu hay nhất còn hiện, gọi `build` | `BlogDetailService.java:67-68`, `:71-72`, `:74-81` |
| Đọc bình luận (không LIMIT), JOIN `users` | `BlogDetailRepository.java:84-87`, `:96-99` |
| Lượt thích: ghi và đếm lại | `BlogDetailRepository.java:236-248` |
| Lượt chấm: ghi, gom theo bình luận | `BlogDetailRepository.java:265-274`, `:296-307` |
| Ô trống xóa lượt thích và lượt chấm; ẩn giữ lại lượt chấm | `BlogDetailRepository.java:442-448`, `:456-458` |
| Chọn câu hay nhất | `BlogActionService.java:199-226` |
| Thích bình luận (không kiểm tra hộp thư) | `BlogActionService.java:292-299` |
| Chấm sao bình luận, hộp thư, khóa người chấm | `BlogActionService.java:306-321`, `:342-353`, `:363-368` |
| Khóa dòng bài rồi dòng bình luận | `BlogActionService.java:560-566` |
| Chỉ tính tài khoản ACTIVE, ngưỡng hiện điểm | `Ratings.java:34-37`, `:48-49`, `:79-81`, `:108-113` |
| Điểm thưởng | `PointService.java:23-34`, `:45-56` |
| `mailboxOf` | `src/main/java/com/sep490/vsa/feature/auth/AuthRules.java:51-77` |
| Hồ sơ công khai cộng `like_count` của bình luận | `PublicProfileService.java:125-131` |
| "Senpai giải đáp nhiều" | `QaRepository.java:168-174` |
| Bảng `ranks`, `comments`, `comment_likes` | `V1__init_schema.sql:185-190`, `:471-490`, `:495-502`, `:836-837` |
| Bảng `comment_ratings` | `V31__post_and_comment_ratings.sql:20-31` |
| Xóa lượt chấm khi xóa tài khoản | `ProfileService.java:229` |
| Vẽ cây, thích, chấm, gửi bình luận | `blog-detail.js:202-204`, `:334-337`, `:526-592`, `:598`, `:799-815`, `:966-979` |
| Nhãn các mức sao | `rating.js:21-36` |
| Quyền lợi theo cấp bậc trên trang Tôi | `profile.js:13-17` |
| Test đang khóa thứ tự cũ | `BlogDetailRulesTest.java:49`; `BlogDetailServiceTest.java:464`, `:681`, `:694`, `:704`; `ViewQuestionDetailsTest.java:67` |
| SRS | Report 3 (07/11/2026): UC 1.4 bước 5; UC 1.15 mô tả và bước 4; màn hình User Profile "Ranks and perks" |
