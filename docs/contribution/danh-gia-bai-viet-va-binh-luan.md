# Đánh giá sao bài viết và bình luận (đánh giá từ cộng đồng)

Phân tích nghiệp vụ (vai BA) và thiết kế đã làm, 09/12/2026. Ngày 09/12/2026 người dùng quyết định dùng **chấm sao 1–5**
cho bài viết, câu hỏi, bình luận, câu trả lời và phản hồi. Điểm trung bình được hiện để người đọc biết **thông tin đáng tin
đến đâu**. Các giá trị đánh dấu "cần chốt" là mặc định đề xuất, gom lại ở mục 13.

> **Cập nhật 10/12/2026 (Phase 1 của bản rà soát `ra-soat-danh-gia-cong-dong.md`, đã làm):**
> - Tên gọi là **"Đánh giá từ cộng đồng"**: điểm là ý kiến của thành viên, không phải xác minh. Mức hiện "Cộng đồng đánh giá
>   cao / trung bình / thấp", khối trên trang là "Đánh giá từ cộng đồng" (icon `groups`) kèm dòng miễn trừ.
> - **Câu hỏi không còn được chấm sao** (câu trả lời, bình luận, phản hồi dưới câu hỏi vẫn được). Hỏi-Đáp không còn cách
>   sắp "Đánh giá cao".
> - `stars` phải là số nguyên JSON 1–5; ngưỡng hiện điểm 3–20; chặn tài khoản cùng hộp thư (mục 5, BR-R02, BR-R17);
>   "Xóa tài khoản" xóa các lượt chấm của tài khoản; ba bộ nghĩa sao; câu cảnh báo trung lập; gợi ý "Báo cáo" sau 1–2★.
> - Quy tắc đúng hiện nay là **bảng ở mục 5**. Các mục 6, 8, 11, 12 dưới đây còn nhắc "độ tin cậy" hoặc việc chấm câu hỏi
>   là bản 09/12; chỗ nào khác mục 5 thì theo mục 5 và tài liệu rà soát (mục C.2, F).

## 0. Tóm tắt

- Thành viên chấm **1–5 sao** cho nội dung của người khác. Mỗi người có một lượt cho mỗi nội dung, sửa hay bỏ lúc nào cũng
  được.
- Hệ thống hiện **điểm trung bình** (một chữ số thập phân, ví dụ "4,3"), số lượt và mức độ tin cậy (cao / trung bình /
  thấp), nhưng **chỉ khi có từ 3 lượt** (cài đặt Admin `rating_min_count`). Dưới ngưỡng đó chỉ hiện "Cần thêm N lượt".
- Bài có điểm thấp (< 3,0) mang cảnh báo: người đọc nên kiểm tra lại với nguồn chính thức.
- Danh sách Blog và Hỏi-Đáp có thêm cách sắp **"Đánh giá cao"**. Cách này dùng trung bình có trọng số, nên một bài chỉ
  có 1 lượt 5★ không vượt được bài 3 lượt 5★.
- Giai đoạn 1 **chưa cộng điểm đóng góp** theo sao. Cách cộng điểm có trần, chống cày, ở mục 13 và 14, chờ nhóm chốt.
- Database: thêm 2 bảng (`blog_ratings`, `comment_ratings`) và 1 cài đặt, trong migration `V31__post_and_comment_ratings.sql`.

## 1. Bối cảnh và mục tiêu

### 1.1 Số liệu thật (senpaioi.com, API công khai, 09/12/2026)

| | Số bài | Tổng lượt thích | Bài có ≥ 1 thích | Bình luận / câu trả lời |
|---|---|---|---|---|
| Blog | 16 | 36 (bài nhiều nhất: 19) | 7/16 | 6 |
| Hỏi-Đáp | 11 | 6 | 4/11 | 14 |

Cộng đồng nhỏ (dự kiến 100–200 người), nên mỗi bài sẽ có rất ít lượt chấm. Vì vậy thiết kế **không hiện trung bình của 1–2
lượt** và xếp hạng theo trung bình có trọng số (mục 5, BR-R09).

### 1.2 Mục tiêu

| Mã | Mục tiêu | Đo bằng |
|---|---|---|
| M1 | Người đọc biết thông tin trong bài, bình luận, câu trả lời đáng tin đến đâu | Tỷ lệ bài đã đọc có điểm hiện (≥ 3 lượt) |
| M2 | Đưa nội dung chính xác lên trước | Sắp "Đánh giá cao" trên Blog và Hỏi-Đáp |
| M3 | Cảnh báo sớm thông tin sai về thủ tục, visa, tiền bạc | Bài mức "thấp" được Moderator xem lại |
| M4 | Không mở đường gian lận | Lượt của tài khoản bị khóa không tính; giai đoạn 1 chưa có điểm từ sao |

### 1.3 Ngoài phạm vi

- Review địa điểm và sự kiện (đã có 1–5 sao, giữ nguyên).
- Moderator tự chọn "bài chất lượng": trái quyết định "Featured posts are automatic… No manual featuring".
- Cộng điểm đóng góp theo sao, thông báo cho tác giả, huy hiệu: giai đoạn 2 (mục 14).

## 2. Hiện trạng (AS-IS, trước 09/12/2026)

| Đối tượng | Hành động có sẵn | Điểm cho tác giả | Thứ tự |
|---|---|---|---|
| Bài viết (POST) | Thích, Lưu, Bình luận, Báo cáo | +10 lần đầu được đăng | Mới nhất / Nhiều thích / Nhiều bình luận |
| Câu hỏi (QA) | Thích, Lưu, Trả lời, Báo cáo | +10 lần đầu được đăng | Mới nhất / Nhiều thích / Nhiều trả lời |
| Bình luận, phản hồi | Thích, Trả lời, Sửa, Xóa, Báo cáo | 0 | Cũ nhất trước. Từ 11/12/2026: bình luận gốc theo số lượt 4–5★ (khi đủ `rating_min_count` lượt) rồi cũ trước; phản hồi vẫn cũ trước (`xep-hang-binh-luan.md`) |
| Câu trả lời | Như bình luận; người hỏi chọn "Câu trả lời hay nhất" | +5 khi được chọn | Hay nhất → "Senpai tin cậy" → cũ nhất. Từ 11/12/2026: hay nhất → số lượt 4–5★ (khi đủ `rating_min_count` lượt) → cũ trước; cấp bậc không tham gia (`xep-hang-binh-luan.md`) |
| Review địa điểm, sự kiện | Sao 1–5, Thích, Báo cáo | +10 | — |

Khoảng trống: "Thích" lẫn nghĩa xã giao với "chính xác"; người đọc không có cách nào biết một bài hướng dẫn thủ tục
có đúng không; tín hiệu "sai" duy nhất là "Báo cáo" (Sai sự thật), mà báo cáo đi thẳng tới Moderator và không hiện cho
người đọc.

## 3. Phương án và quyết định

Bản phân tích đầu (cùng ngày) đề xuất nút "Hữu ích" chỉ tích cực, vì chấm sao có ba rủi ro với cộng đồng nhỏ. Người dùng
chọn **chấm sao**, vì mục đích chính là cho người đọc thấy **độ tin cậy**: thang 1–5 nói được "sai", "tạm được, cần kiểm
chứng" và "chính xác", điều mà một nút "Hữu ích" không nói được. Thiết kế giảm từng rủi ro như sau:

| Rủi ro của sao | Cách giảm trong thiết kế |
|---|---|
| 1 người chấm 1★ là bài "1,0 sao" | Không hiện trung bình dưới 3 lượt (BR-R06); xếp hạng theo trung bình có trọng số (BR-R09) |
| Sao thấp là trải nghiệm của một người, dễ gây xích mích | Lượt chấm **ẩn danh**, không ai thấy ai chấm gì (BR-R12); thang sao có nhãn nói rõ là chấm **độ chính xác**, không chấm người viết |
| Dễ cày hoặc dìm bằng tài khoản phụ | Chỉ thành viên ACTIVE; lượt của tài khoản bị khóa hay đã xóa không tính (BR-R08); chưa có điểm đóng góp từ sao |
| Hộp sao trên từng bình luận làm trang rối | Bình luận chỉ hiện một chip "★ 4,5 (6)"; hàng sao mở ra khi bấm "Đánh giá" |

## 4. Phạm vi chức năng (TO-BE)

| Mã | Chức năng | Giai đoạn |
|---|---|---|
| F1 | Chấm, đổi, bỏ sao cho bài viết và câu hỏi (trang chi tiết) | 1, đã làm |
| F2 | Chấm, đổi, bỏ sao cho bình luận, câu trả lời, phản hồi | 1, đã làm |
| F3 | Hiện trung bình, số lượt, mức độ tin cậy, biểu đồ số lượt theo sao; cảnh báo bài điểm thấp | 1, đã làm |
| F4 | Chip điểm trên thẻ bài (Blog, Hỏi-Đáp, Trang chủ "Dành cho bạn", `/for-you`) | 1, đã làm |
| F5 | Sắp xếp "Đánh giá cao" trên Blog và Hỏi-Đáp | 1, đã làm |
| F6 | Cài đặt Admin "Số lượt đánh giá tối thiểu để hiện điểm sao" | 1, đã làm |
| F7 | Điểm đóng góp theo lượt từ 4★ trở lên, có trần | 2, cần chốt |
| F8 | Moderator xem bài mức "thấp" và các lượt chấm bất thường | 2 |
| F9 | Xếp câu trả lời theo điểm; điểm sao trong "Bài nổi bật"; hiện trên hồ sơ | 2, cần chốt |

### Tác nhân và quyền

| Tác nhân | Quyền |
|---|---|
| Khách | Xem điểm. Thay cho hàng sao là nút "Đăng nhập để đánh giá" (`/login?next=<trang này>`). |
| Thành viên (USER, ACTIVE) | Chấm, đổi, bỏ sao cho nội dung của người khác. Tác giả bài được chấm bình luận dưới bài mình; người hỏi được chấm câu trả lời. |
| Moderator, BTV tiếng Nhật, Admin | Không vào trang thành viên (đã chốt 27/11); API trả 403 MSG18. Admin đổi `rating_min_count` ở "Cài đặt hệ thống". |

## 5. Quy tắc nghiệp vụ

| Mã | Quy tắc |
|---|---|
| BR-R01 | Chỉ thành viên vai USER, ACTIVE được chấm. Khách: 401. Nhân viên: 403 MSG18. |
| BR-R02 | Không chấm nội dung của chính mình: 400 "Bạn không thể đánh giá nội dung của chính mình." Tài khoản **cùng hộp thư** với tác giả (bỏ "+tag", Gmail bỏ cả dấu chấm) bị coi là chính tác giả khi chấm hoặc đổi sao. Trang không hiện hàng sao trên nội dung của mình; bài của mình hiện "Bạn không tự đánh giá bài viết của mình. Điểm do các thành viên khác chấm." |
| BR-R03 | Chỉ chấm được nội dung **đang hiện**: bài PUBLISHED của tác giả ACTIVE; bình luận, câu trả lời, phản hồi PUBLISHED của tác giả ACTIVE dưới bài hoặc câu hỏi như vậy. Đang quét, bị ẩn, bị gỡ, bị từ chối, ô trống "Bình luận đã bị xóa.", câu hỏi (kể cả qua đường dẫn Blog) → 404. |
| BR-R04 | Số sao là **số nguyên JSON** 1–5; số thập phân (`4.5`, `5.0`), chuỗi (`"4"`), `true`, null, thiếu hoặc ngoài khoảng → 400 "Hãy chọn từ 1 đến 5 sao." |
| BR-R05 | Mỗi thành viên có **một lượt** cho mỗi nội dung. Chấm lại là đổi số sao, "Bỏ đánh giá" là xóa lượt. Bỏ hai lần không lỗi. |
| BR-R06 | Trung bình chỉ hiện khi có **≥ `rating_min_count` lượt** (mặc định 3, Admin đổi trong **3–20**, để biểu đồ không lộ số sao của một người; giá trị 1–2 đã lưu được đọc như 3). Ngưỡng chỉ là điều kiện hiển thị, không phải xác minh. Dưới ngưỡng: "Đã có N lượt đánh giá. Cần thêm M lượt nữa để hiện điểm trung bình." |
| BR-R07 | Trung bình = tổng sao / số lượt, làm tròn một chữ số thập phân; mức tính trên số đã làm tròn (3,95 hiện "4,0" và là cao). Mức: "Cộng đồng đánh giá **cao**" từ 4,0; "**trung bình**" 3,0–3,9; "**thấp**" dưới 3,0. |
| BR-R08 | Chỉ tính lượt của người chấm đang ACTIVE, tính lại mỗi lần đọc. Tài khoản bị khóa: lượt giữ nguyên nhưng không tính, mở khóa thì tính lại. "Xóa tài khoản": các lượt chấm của tài khoản bị xóa. |
| BR-R09 | Sắp "Đánh giá cao" (chỉ Blog) = trung bình có trọng số **(tổng sao + 3 × 3) / (số lượt + 3)** giảm dần, rồi số lượt, rồi mới nhất. Ví dụ: 3 lượt 5★ → 4,0; 1 lượt 5★ → 3,5; chưa ai chấm → 3,0; 3 lượt 1★ → 2,0. Trang ghi một dòng: bài ít lượt được tính gần mức trung bình. |
| BR-R10 | Bài viết có mức thấp hiện cảnh báo trung lập: "Nội dung này nhận được đánh giá thấp từ cộng đồng. Bạn nên đối chiếu với các nguồn thông tin chính thức trước khi áp dụng." Khối đánh giá luôn có dòng: "Điểm phản ánh đánh giá của các thành viên, không phải kết quả xác minh thông tin." |
| BR-R11 | Nghĩa của từng sao (hiện khi rê chuột hay chọn), ba bộ: **bài viết** 1 "Kém: có dấu hiệu sai lệch hoặc gây hiểu lầm" … 5 "Rất tốt: đầy đủ, rõ ràng, có cơ sở đáng tin"; **câu trả lời** 1 "Sai hoặc không trả lời đúng câu hỏi" … 5 "Đúng, đầy đủ, có nguồn"; **bình luận, phản hồi** 1 "Sai hoặc gây hiểu lầm" … 5 "Bổ sung rất giá trị, có cơ sở". |
| BR-R12 | Lượt chấm **ẩn danh**: không trang hay API nào (kể cả của nhân viên) cho biết ai chấm gì. Người chấm chỉ thấy lượt của mình (`mine`). |
| BR-R13 | Biểu đồ số lượt theo sao chỉ có trên trang chi tiết, và chỉ khi trung bình đang hiện. |
| BR-R14 | Xóa bài, câu hỏi, bình luận: lượt chấm của nó mất theo. Bình luận bị xóa nhưng còn phản hồi (thành ô trống) mất lượt chấm của nó. |
| BR-R15 | Sửa nội dung giữ nguyên các lượt chấm (như "Thích"). |
| BR-R16 | Không đổi: "Thích", điểm đăng bài +10, +5 câu trả lời hay nhất, −20 khi bị gỡ, thứ tự bình luận, "Bài nổi bật". Giai đoạn 1 không cộng hay trừ điểm theo sao, không gửi thông báo. Thứ tự bình luận đổi sau đó, từ 11/12/2026 (`xep-hang-binh-luan.md`). |
| BR-R17 | Một hộp thư chấm **một lần** cho mỗi nội dung: tài khoản khác cùng hộp thư (kể cả đang bị khóa) đã chấm thì chấm hoặc đổi sao → 400 "Một tài khoản khác dùng cùng hộp thư với bạn đã đánh giá nội dung này." Bỏ đánh giá thì luôn được. |
| BR-R18 | Trên trang, mỗi nội dung chỉ có một yêu cầu chấm sao đang chạy: trong lúc đó các sao và "Bỏ đánh giá" của nó tạm khóa (`aria-disabled`), và trang luôn hiện kết quả của yêu cầu mới nhất. |
| BR-R19 | Sau khi thành viên chấm 1 hoặc 2 sao, trang gợi ý: "Thông tin sai nghiêm trọng? Báo cáo để Moderator xem xét." kèm nút "Báo cáo" mở hộp báo cáo sẵn có của nội dung đó. Sao không tự gửi gì tới Moderator. |
| (câu hỏi) | Câu hỏi **không được chấm sao** (quyết định 10/12/2026). |

## 6. Đặc tả use case

Đánh số nối tiếp danh sách 1.1–1.21 của nhóm (đề xuất).

### UC 1.22 Đánh giá sao bài viết / câu hỏi (Rate Post)

| Mục | Nội dung |
|---|---|
| Tác nhân | Thành viên |
| Mô tả | Thành viên chấm độ chính xác và hữu ích của một bài viết, hoặc độ rõ ràng của một câu hỏi, từ 1 đến 5 sao. |
| Kích hoạt | Bấm một ngôi sao trong khối "Độ tin cậy của bài viết" / "Đánh giá câu hỏi" trên trang chi tiết. |
| Tiền điều kiện | Đã đăng nhập, vai USER, ACTIVE; bài đang hiện (BR-R03); không phải bài của mình. |
| Hậu điều kiện | Có đúng một lượt của thành viên cho bài với số sao đã chọn; khối điểm và huy hiệu đầu bài cập nhật. |

Luồng chính:

1. Thành viên mở bài. Hệ thống hiện khối đánh giá: trung bình, sao, số lượt, mức độ tin cậy, biểu đồ (hoặc "Cần thêm
   N lượt"), câu hỏi "Thông tin trong bài này chính xác và hữu ích đến đâu?" và 5 ngôi sao.
2. Thành viên rê chuột hoặc dùng phím ← → trên các sao; dòng gợi ý hiện nghĩa của sao đó (BR-R11).
3. Thành viên bấm một sao (hoặc Enter / Space).
4. Hệ thống kiểm tra theo thứ tự: tài khoản (BR-R01) → số sao (BR-R04) → bài còn hiện, khóa dòng bài (BR-R03) → không
   phải bài của mình (BR-R02).
5. Hệ thống ghi hoặc đổi lượt (BR-R05), tính lại điểm (BR-R06 – R08) và trả về điểm mới.
6. Trang cập nhật khối điểm và huy hiệu "★ 4,3 · Độ tin cậy cao" tại chỗ, không tải lại. Thông báo "Đã lưu đánh giá
   N sao của bạn.".

Luồng thay thế:

- 1a. Khách: thay hàng sao là nút "Đăng nhập để đánh giá", đăng nhập xong quay lại bài.
- 1b. Bài của mình: không có hàng sao, chỉ có dòng giải thích (BR-R02).
- 3a. Đổi số sao: bấm sao khác, lượt cũ được thay.
- 3b. "Bỏ đánh giá": xóa lượt, thông báo "Đã bỏ đánh giá.".
- 5a. Chưa đủ lượt: khối hiện "Cần thêm N lượt…" thay cho trung bình.

Ngoại lệ:

- E1. Bài của mình: 400 (BR-R02).
- E2. Bài không còn hiện: 404 MSG19.
- E3. Số sao không hợp lệ: 400 (BR-R04).
- E4. Tài khoản nhân viên: 403 MSG18. Phiên hết hạn: 401, trang dẫn tới đăng nhập.
- E5. Mất kết nối: "Không kết nối được máy chủ…", điểm giữ như cũ.

### UC 1.23 Đánh giá sao bình luận / câu trả lời (Rate Comment)

Giống UC 1.22, khác ở:

| Mục | Khác biệt |
|---|---|
| Kích hoạt | Nút "Đánh giá" (hoặc "Bạn: 4★" khi đã chấm) cạnh "Thích · Trả lời"; bấm mở hàng sao ngay dưới bình luận, Escape hay "Đóng" để đóng. |
| Câu hỏi hiển thị | "Bình luận này chính xác và hữu ích đến đâu?"; với câu trả lời: "Câu trả lời này chính xác đến đâu?" |
| Hiển thị điểm | Chip "★ 4,5 (6)" cạnh "Thích"; dưới ngưỡng: "★ 2 lượt" (rê chuột: "Cần thêm 1 lượt đánh giá để hiện điểm"). |
| Tiền điều kiện | Bình luận PUBLISHED, tác giả ACTIVE, dưới bài đang hiện; không phải ô trống "Bình luận đã bị xóa." |

### UC 1.24 Xem độ tin cậy trong danh sách và sắp theo đánh giá

1. Thẻ bài trên Blog, Hỏi-Đáp, Trang chủ ("Dành cho bạn") và `/for-you` hiện chip "★ 4,3 (12)" cạnh lượt thích, màu theo
   mức (xanh: cao, đỏ: thấp). Bài chưa đủ lượt không có chip.
2. Người xem chọn "Đánh giá cao" trong nhóm nút sắp xếp; danh sách sắp theo BR-R09. Lựa chọn nằm trên địa chỉ
   (`?sort=RATING`), giống các cách sắp khác.

## 7. Dữ liệu

Migration `V31__post_and_comment_ratings.sql` (V28 là collation của từ khóa cấm, V29 số khẩn cấp, V30 Trợ lý Senpai).

| Bảng | Cột | Ghi chú |
|---|---|---|
| `blog_ratings` (mới) | `blog_id`, `user_id`, `stars` TINYINT, `created_at`, `updated_at` | Khóa chính (`blog_id`, `user_id`); CHECK `stars` 1–5; khóa ngoại ON DELETE CASCADE tới `blogs` và `users`; chỉ mục `user_id` |
| `comment_ratings` (mới) | `comment_id`, `user_id`, `stars`, `created_at`, `updated_at` | Như trên, tới `comments` |
| `system_settings` | Dòng `rating_min_count` = 3 | Có trong `AdminConfigService.SETTING_METADATA` (khoảng 1–20) |

Không lưu cột tổng hay trung bình: điểm được tính khi đọc, nên luật BR-R08 (bỏ người chấm bị khóa) luôn đúng mà không cần
việc đếm lại. Thêm 2 bảng làm kế hoạch rút gọn database (`docs/database/rut-gon-59-bang`) thành 61 bảng; nếu làm kế hoạch
đó, có thể gộp hai bảng thành một bảng `ratings` (đối tượng, loại, người, sao).

## 8. API và màn hình

API (thân `{ "stars": 1–5 }`; trả về `rating` mới):

- `PUT|DELETE /api/blogs/{id}/rating`, `PUT|DELETE /api/questions/{id}/rating`, `PUT|DELETE /api/comments/{id}/rating`.
- Đối tượng `rating`: `average` (null khi chưa hiện), `count`, `level` (HIGH / MEDIUM / LOW / null), `needed`, `mine`
  (số sao của người xem, null với khách và trên thẻ danh sách), `distribution` (5 số, 1★ → 5★; chỉ trên trang chi tiết khi
  đang hiện).
- Trường mới (chỉ thêm, app di động không vỡ): `rating` trên thẻ `GET /api/blogs`, `GET /api/questions`, bài của
  `/api/me/home` và `/api/me/for-you`, trên `GET /api/blogs/{id}` / `GET /api/questions/{id}` và trên từng bình luận
  (null với ô trống). `sort=RATING` cho `GET /api/blogs` và `GET /api/questions`.

Màn hình:

- Trang chi tiết (`blog-detail.js`, `lib/rating.js`): huy hiệu "★ 4,3 · Độ tin cậy cao" ở hàng đầu bài (bấm để tới khối
  đánh giá); khối "Độ tin cậy của bài viết" ngay trên thanh "Thích · Bình luận", hai cột (điểm và biểu đồ | sao của tôi),
  một cột khi màn hình ≤ 640 px.
- Bình luận: chip điểm, nút "Đánh giá", hàng sao mở tại chỗ.
- Thẻ (`lib/feed-card.js`): chip cạnh lượt thích. Blog và Hỏi-Đáp: nút "Đánh giá cao".
- Truy cập: mỗi sao là một nút có nhãn đọc màn hình ("4 sao: Chính xác, hữu ích") và `aria-pressed`; ← → chuyển sao;
  vùng điểm có chữ cho đọc màn hình; sao trang trí `aria-hidden`.

## 9. Đồng thời và toàn vẹn

- Thứ tự khóa như "Thích": dòng bài (FOR UPDATE) → dòng bình luận; READ COMMITTED. Không sinh thứ tự khóa mới.
- Khóa chính (đối tượng, người) cùng `INSERT … ON DUPLICATE KEY UPDATE` chặn hai lượt của một người gửi cùng lúc.
- Điểm tính từ bảng lượt mỗi lần đọc, nên không có bộ đếm nào lệch.

## 10. Rủi ro

| Rủi ro | Mức | Cách giảm |
|---|---|---|
| Nhóm bạn hay tài khoản phụ nâng hoặc dìm điểm một bài | Trung bình | Ẩn dưới 3 lượt, trung bình có trọng số, chỉ tài khoản ACTIVE; Admin khóa tài khoản phụ thì lượt mất tác dụng; F8 ở giai đoạn 2 |
| Người đọc tin điểm cao như "đã kiểm chứng" | Trung bình | Nhãn là "độ tin cậy do thành viên đánh giá"; bài hướng dẫn thủ tục vẫn nên dẫn nguồn chính thức |
| Tác giả bị chấm thấp thấy bị công kích | Thấp | Ẩn danh, thang sao nói về độ chính xác của thông tin; "Báo cáo" vẫn là kênh cho nội dung sai nghiêm trọng |
| Tín hiệu thưa, phần lớn bài chưa có điểm | Trung bình | Ngưỡng 3 do Admin chỉnh; câu "Cần thêm N lượt" mời người đọc chấm |
| Database chung chưa có bảng mới khi deploy | Cao | Đã xử lý: V31 đã áp lên database chung bằng Flyway ngày 09/12/2026 (mục 11) |

## 11. Phạm vi ảnh hưởng (đã làm)

| Phần | Việc |
|---|---|
| `feature/blog` | `Ratings` (luật và công thức), `BlogActionService.rateBlog/rateComment`, `BlogDetailRepository`, `BlogFeedRepository` (điểm của thẻ, sắp RATING), `BlogDetailService`, `CommentTree`, `BlogDtos.Rating`, `BlogDetailController` |
| `feature/qa` | `QaController` (đường dẫn của câu hỏi), `QaService`, `QaRepository` (sắp RATING), `QaDtos` |
| `feature/home` | `HomeService`, `HomeDtos` (điểm trên bài "Dành cho bạn") |
| `feature/admin`, `common/settings` | Cài đặt `rating_min_count` |
| Giao diện | `lib/rating.js` (mới), `blog-detail.js`, `lib/feed-card.js`, `api/client.js`, `blog.html`, `qa.html`, `blog.js`, `lib/qa-state.js`, `blog.css` |
| Kiểm thử | `RatingFlowTest` (5 kịch bản trên database riêng), Node `rating.test.mjs` (11) |
| Database chung | `V31` đã áp bằng Flyway ngày 09/12/2026 (database chung không tự chạy migration; thiếu bảng thì Blog, Hỏi-Đáp, Trang chủ trả 500) |
| Việc của nhóm | Đã xong 09/12/2026: bỏ `V26_1__…` (trùng `V28__banned_keywords_accent_sensitive_collation.sql`), Trợ lý đổi sang `V30__assistant.sql`; thư mục migration hết trùng số |
| Tài liệu còn lại | SRS: thêm UC 1.22–1.24; từ điển bảng (`blog_ratings`, `comment_ratings`); hợp đồng app di động (trường `rating`) |

## 12. Tiêu chí chấp nhận

| Mã | Cho trước | Khi | Thì |
|---|---|---|---|
| AC1 | Bài của Bình chưa ai chấm | An chấm 5★ | Khối hiện "Đã có 1 lượt… Cần thêm 2 lượt nữa", sao của An sáng 5 |
| AC2 | An 5★, Chi 4★ | Dũng chấm 4★ | Hiện "4,3", 3 lượt, "Độ tin cậy cao", biểu đồ 4★: 2, 5★: 1 |
| AC3 | AC2 | An đổi thành 1★ | "3,0", vẫn 3 lượt, "Độ tin cậy trung bình" |
| AC4 | AC3 | An bỏ đánh giá | Còn 2 lượt, trung bình ẩn |
| AC5 | Bài của chính An | An mở bài | Không có hàng sao; API trả 400 |
| AC6 | Ba lượt 1★, 2★, 2★ | Mở bài | "1,7", "Độ tin cậy thấp" và cảnh báo kiểm tra nguồn chính thức |
| AC7 | AC6 | Admin khóa tài khoản người chấm 1★ | Còn 2 lượt, trung bình ẩn; mở khóa thì trở lại |
| AC8 | Bốn bài: 3 × 5★, 1 × 5★, chưa chấm, 3 × 1★ | Chọn "Đánh giá cao" | Thứ tự đúng như vậy |
| AC9 | Câu trả lời có 3 lượt | Mở câu hỏi | Chip "★ 4,7 (3)" cạnh "Thích" |
| AC10 | Câu trả lời đã được chấm, có phản hồi | Tác giả xóa câu trả lời | Ô trống không có điểm, lượt chấm bị xóa, chấm tiếp → 404 |
| AC11 | Moderator đăng nhập | Gọi API chấm sao | 403 MSG18 |
| AC12 | Khách | Mở bài | Thấy điểm, nút "Đăng nhập để đánh giá" quay lại đúng bài |

## 13. Cần chốt

| # | Câu hỏi | Mặc định đang chạy / đề xuất |
|---|---|---|
| 1 | Ngưỡng hiện điểm | 3 lượt (Admin đổi 1–20) |
| 2 | Mốc mức độ tin cậy | Cao ≥ 4,0; thấp < 3,0 |
| 3 | Trọng số khi sắp "Đánh giá cao" | Như thêm 3 lượt 3★ |
| 4 | Có cộng điểm đóng góp theo sao không | Đề xuất có, giai đoạn 2: mỗi lượt **từ 4★** của tài khoản ≥ 7 ngày cho tác giả +2 (bình luận, phản hồi +1), trần 20 điểm mỗi nội dung và 20 điểm mỗi tác giả một ngày, tối đa 3 lượt có điểm từ một người cho một tác giả trong 7 ngày; đổi sao xuống dưới 4★ hay bỏ lượt thì thu lại đúng số điểm đã cho |
| 5 | Có trừ điểm khi bị chấm thấp không | Không (thấp đã có cảnh báo; nội dung sai nghiêm trọng đi qua "Báo cáo") |
| 6 | Xếp câu trả lời theo điểm sao | Giai đoạn 2: hay nhất → câu trả lời đang hiện điểm ≥ 4,0 → "Senpai tin cậy" → cũ nhất. **Đã thay ngày 11/12/2026** bằng `xep-hang-binh-luan.md`: hay nhất → số lượt 4–5★ khi đủ `rating_min_count` lượt → cũ trước; cấp bậc không tham gia; bình luận gốc của Blog xếp cùng quy tắc |
| 7 | Điểm sao trong "Bài nổi bật" | Chưa; xem lại sau một tháng có dữ liệu |
| 8 | Moderator xem bài mức "thấp" | Giai đoạn 2: hàng chờ riêng, không tự ẩn bài |

## 14. Lộ trình

- **Giai đoạn 1 (đã làm, chưa commit)**: F1–F6, kiểm thử, tài liệu này. File V28 trùng đã gỡ và V31 đã áp
  lên database chung bằng Flyway (09/12/2026).
- **Giai đoạn 2**: F7 điểm đóng góp (mục 13 dòng 4) kèm "Lịch sử điểm" và thông báo mốc; F8 hàng chờ Moderator; F9 xếp câu
  trả lời, "Bài nổi bật", hồ sơ công khai ("điểm tin cậy trung bình của các câu trả lời").
  - Phần "xếp câu trả lời" của F9 đã thay ngày 11/12/2026 bằng `xep-hang-binh-luan.md`, làm trên nhánh `ductq`: hay
    nhất → số lượt 4–5★ khi đủ `rating_min_count` lượt → cũ trước, áp dụng cho cả bình luận gốc của Blog. Cấp bậc
    không tham gia, quyền lợi "Câu trả lời trong Hỏi đáp được hiện trước" của Senpai tin cậy đã bỏ.
