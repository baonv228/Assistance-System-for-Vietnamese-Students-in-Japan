# Bước thu gọn (contract) của từng khối

> **Cập nhật 29/12/2026: các file ở đây đã thành migration, không chạy chúng nữa.** Người dùng duyệt đưa database về 52
> bảng; mỗi file được chép thành một migration và khối K11 có thêm bước xóa của nó:
>
> | Khối | K1 | K2 | K3 | K4 | K5 | K6 | K7 | K8 | K9 | K10 | K11 |
> |---|---|---|---|---|---|---|---|---|---|---|---|
> | Migration | V49 | V50 | V51 | V52 | V53 | V54 | V55 | V56 | V57 | V58 | V59 |
>
> Các file `K<k>.sql` giữ lại làm hồ sơ; riêng `K10-catchup.sql` vẫn dùng được nếu V58 dừng vì còn dữ liệu code cũ ghi.
> V54 có thêm câu `DELETE` ở "Ghi chú triển khai, K6". Trạng thái: V48–V59 đã chạy thử trên bản sao của database chung và
> của database máy phát triển; đã áp lên database máy phát triển (`asvsj_v44`) ngày 29/12/2026, **chưa áp lên database
> chung**. Không sửa các file này nữa.
>
> **Áp lên một database đang dùng (database chung, hoặc máy có dữ liệu cần giữ).** Xóa bảng là không hoàn tác được:
>
> 1. Trên máy chủ, biến `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` phải là đúng cặp khóa trong dòng `web_push_keys`. Code
>    mới không đọc bảng đó và không khởi động khi thiếu cặp khóa; dùng cặp khác thì mọi trình duyệt phải đăng ký lại thông
>    báo đẩy.
> 2. Tắt senpaioi.com và mọi máy đang trỏ vào database đó. Sau bước 4, code cũ hơn bản này sẽ lỗi vì bảng không còn.
> 3. Sao lưu bằng `mysqldump`, nạp vào một MySQL tạm và chạy thử trước.
> 4. Áp mọi migration còn thiếu tới V59 bằng Flyway (bật out-of-order), **trước khi** khởi động bản build mới: thiếu V48 thì
>    Sổ làm thêm trả 503; FAQ hoặc Cẩm nang đổi chủ đề trước V55 sẽ bị V55 trả về chủ đề cũ. V55 phải chạy trong 90 ngày
>    (`log_keep_days`) kể từ 19/12/2026.
> 5. Migration nào dừng với lỗi 3141, 1242 hoặc 1062 nghĩa là bảng cũ còn dữ liệu chưa được chép; nó dừng trước khi xóa
>    bảng nào. Đọc phần đầu của file đó, không dùng `flyway repair`. Dừng giữa chừng một file: khôi phục bản sao lưu.
> 6. Kiểm tra: `SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE
>    TABLE' AND table_name <> 'flyway_schema_history'` phải bằng 52. Khởi động bản build mới.
>
> Phần dưới là nội dung viết trước ngày 29/12/2026.

Mỗi khối rút gọn database (README của thư mục cha, mục 7) làm theo ba bước "mở rộng → chuyển → thu gọn". Migration
`V<n>` của khối chỉ thêm bảng, cột và chép dữ liệu; code mới không còn đọc bảng cũ. Các câu lệnh xóa bảng hoặc cột cũ nằm
ở đây, trong `K<k>.sql`:

- **không phải** migration Flyway, không ai chạy tay trên database chung;
- chỉ chạy khi senpaioi.com và mọi nhánh, mọi máy dùng database chung đã chạy code của khối (điều kiện ghi ở đầu từng
  file);
- khi đủ điều kiện: chép nội dung vào file `V<n>__…sql` kế tiếp trong `src/main/resources/db/migration/`, sao lưu
  database, rồi áp bằng Flyway.

| Khối | File | Xóa gì | Điều kiện riêng |
|---|---|---|---|
| K1 (V35) | `K1.sql` | `featured_snapshots`, `daily_phrases`, `web_push_keys` | Máy chủ đã đặt `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` đúng cặp khóa trong dòng `web_push_keys` và đã khởi động lại; các bạn dùng database chung có cùng cặp khóa trong `application-local.properties`. V35 đã xóa luôn `appeals` và `category_google_types` (không code nào dùng). |
| K2 (V36) | `K2.sql` | `user_quest_items`, `coin_transactions`, `ranks`; cột `users.coins` (cùng CHECK `ck_users_coins`) và `user_daily_quests.coins` | Trước khi triển khai code K2, chủ dự án chạy `SELECT name, min_points, featured_bonus FROM ranks ORDER BY min_points` trên database chung và thấy đúng ba dòng (Người mới, 0, 0), (Người chỉ đường, 100, 5), (Senpai tin cậy, 300, 10), tức hằng số `feature/user/Ranks`. Bước 0 của file chép lại các mục mà code cũ đếm vào `user_quest_items` sau khi V36 chạy (chạy lại không đổi gì). Xu bị bỏ, không đổi sang điểm (quyết định 17/12/2026); các dòng điểm "Đổi xu nhiệm vụ" cũ (`COIN_EXCHANGE`) vẫn giữ. Không cần chờ bản app di động mới: mọi khóa xu trong JSON trả 0 (`../mobile-quest-changes.md`). |
| K3 (V37) | `K3.sql` | `user_auth_providers`, `chat_notify_settings`, `user_consents`, `email_verification_codes` (một câu `DROP TABLE`, MySQL xóa cả bốn hoặc không xóa bảng nào) | senpaioi.com và mọi máy dùng database chung đều chạy code K3: code cũ vẫn ghi vào bốn bảng này (liên kết Google/Facebook, đăng ký, cài đặt thông báo tin nhắn, "Xóa tài khoản") và sẽ lỗi khi bảng mất. Phải có dòng V37 trong `flyway_schema_history` (file đọc thời điểm V37 chạy từ đó; thiếu thì dừng ngay với lỗi 3141, đặt `@v37` bằng tay). Bước 1 chép bù những gì code cũ ghi sau V37 (chạy lại không đổi gì): bỏ liên kết của tài khoản code cũ đã xóa, rồi liên kết mới, mã đăng ký, văn bản đã đồng ý; với cài đặt thông báo chỉ chép lựa chọn "tắt" (một lựa chọn "bật" lưu trong khoảng đó bị mất, thành viên bật lại). Chỉ chạy một lần; nếu dừng giữa chừng thì khôi phục bản sao lưu, không dùng `flyway repair`. |
| K4 (V38) | `K4.sql` | `user_tags`, `tag_proof_types`, `faq_answers`, `faq_skipped_suggestions`, `faq_resources`, `chat_report_evidence`; khóa ngoại `fk_tagreq_proof` (thêm CHECK `ck_tagreq_granted`: dòng APPROVED phải có người cấp) | senpaioi.com và mọi máy dùng database chung đều chạy code K4: code cũ vẫn đọc và ghi sáu bảng này (cấp tag, loại minh chứng, FAQ từ câu trả lời hay nhất, bỏ qua đề xuất, liên kết FAQ, bằng chứng báo cáo tin nhắn mã hóa). `GuideFaqSeedTest` không còn chạy lại V19 (V19 ghi vào `faq_resources`). Bước 1 chép bù những gì code cũ ghi sau V38 (chạy lại không đổi gì): bằng chứng báo cáo, câu trả lời FAQ đã chép, đề xuất đã bỏ qua, tag đã cấp hoặc đã thu hồi. Câu SELECT cuối bước 1 liệt kê các FAQ có danh sách liên kết cũ và mới khác nhau: phải không còn dòng nào, hoặc một người xem từng FAQ và chọn danh sách giữ lại. Đến lúc đó, thêm một loại minh chứng mới phải ghi vào cả `tag_proof_types` lẫn `tag_types.proof_types` (khóa ngoại cũ vẫn còn). |
| K5 (V39) | `K5.sql` | `category_osm_tags`, `place_merges`, `duplicate_dismissals`, `place_history` (thẻ OSM nằm trong `place_categories.osm_tags`, lịch sử địa điểm là các dòng `activity_logs` có `history_detail`) | senpaioi.com và mọi máy dùng database chung đều chạy code K5: code cũ vẫn ghi vào ba bảng lịch sử (mỗi thao tác của Moderator trên địa điểm, mỗi ghim, mỗi địa điểm OpenStreetMap một bài viết thêm vào) và đọc `category_osm_tags`. Code cũ còn xóa các dòng `activity_logs` của địa điểm cũ hơn `log_keep_days` lúc 03:30 giờ Nhật, kể cả những dòng V39 vừa chép: nên triển khai code K5 cùng lúc áp V39 và tắt các máy chạy code cũ trước 03:30; cho tới bước thu gọn, mỗi ngày có thể chạy riêng câu kiểm tra ở mục 2 của file (chỉ đọc), lỗi 1242 thì chạy lại mục 1. Bước 1 chép bù những gì code cũ ghi sau V39 và chép lại các dòng bị code cũ xóa (chạy lại không đổi gì); dòng chỉ code K5 ghi mà bị code cũ xóa thì mất hẳn. Bước 2 dừng với lỗi 1242 trước khi xóa bảng nào nếu còn dòng cũ chưa có trong `activity_logs` hoặc `osm_tags`. |
| K6 (V40) | `K6.sql` | `api_usage`, `user_daily_usage`, `assistant_daily_usage` (bộ đếm trong ngày nằm trong `usage_counters`: dòng của máy chủ có `user_id` NULL, dòng của thành viên gồm `DAY` là dòng khóa của ngày, `POSTS`, `PINS`, `VIDEOS`, `ASSISTANT_QUESTIONS`, `ASSISTANT_DOCUMENTS`) | senpaioi.com và mọi máy dùng database chung đều chạy code K6: code cũ vẫn đọc và ghi ba bảng này (giới hạn bài viết, review, ghim, video của tài khoản mới; khóa trong ngày của bình luận, tin nhắn, tệp và khóa chat; giới hạn câu hỏi và giấy tờ của Trợ lý Senpai; số yêu cầu Gemini, OpenStreetMap, GSI trên trang Admin) và sẽ lỗi khi bảng mất. Nên áp V40 bằng Flyway trong cùng khoảng bảo trì ngắn với lần triển khai code K6 (ban đêm giờ Nhật): giữa hai lúc đó code cũ chỉ đếm vào bảng cũ, nên trong ngày đó một tài khoản mới có thể đăng thêm một lần quá giới hạn và thanh hạn mức của Admin đọc thấp (đã chấp nhận). Bước 1 chép bù những gì code cũ đếm sau V40, mỗi bộ đếm lấy số lớn hơn của hai bên (chạy lại không đổi gì; không bao giờ hạ số đã có); không chép lại bộ đếm Trợ lý của tài khoản đã xóa. "Xóa tài khoản" chỉ xóa bộ đếm của Trợ lý, giữ `DAY` / `POSTS` / `PINS` / `VIDEOS` như trước. |
| K7 (V41) | `K7.sql` | `blog_topics`, `learning_topics`, `faq_topics`, `guide_topics`, `guide_stages`, `blog_topic_links`, `blog_place_links`, `phrase_topic_links`; cột `faq_entries.topic_code`, `guide_items.topic_code` (cùng khóa ngoại `fk_faq_topic`, `fk_guide_topic`, `fk_gitem_stage`; `faq_entries.topic_id` thành NOT NULL). Năm danh sách nhỏ nằm trong `catalog_items` (cột `scope`: chủ đề blog giữ nguyên id, chủ đề học dùng `code` = id cũ như "pay", chủ đề FAQ và Cẩm nang, giai đoạn), các liên kết nằm trong `content_links` (bài viết/câu hỏi hoặc mẫu câu → chủ đề hoặc địa điểm). Khóa ngoại `fk_uit_topic` của "Chủ đề quan tâm" được thêm lại, trỏ vào `catalog_items` (ON DELETE CASCADE) | senpaioi.com và mọi máy dùng database chung đều chạy code K7: code cũ vẫn đọc và ghi tám bảng và hai cột này (chủ đề và địa điểm của bài viết, câu hỏi, "Chủ đề blog" của Moderator, "Nhật ngữ" và chủ đề học của Biên tập viên, FAQ, Cẩm nang). Code K7 không ghi kép, trừ một chỗ: khi lưu FAQ hoặc Cẩm nang, nó chép mã chủ đề vào cột cũ `topic_code` (NULL khi không có chủ đề) chừng nào cột còn đó (`common/db/OldTopicCodeMirror`, không đổi `updated_at`), vì trang FAQ của code cũ nối bảng theo cột này; đây là phần chạy song song được phép (DECISIONS G11) và bỏ hết cùng lúc file thành migration: lớp `common/db/OldTopicCodeMirror`, hai lời gọi của nó (`FaqService.save`, `GuideService.save`), test `OldTopicCodeMirrorFlowTest` cùng fixture `migration-trials/K7/topic-code-of-row.sql` của test đó, và các lời gọi `OldTopicCodeMirror.write` trong `K7MigrationFlowTest` (`OldTopicCodeMirrorFlowTest` cố ý báo lỗi khi cột đã bị xóa, để không quên). Thứ tự với K8: V42 không chép các lựa chọn "Chủ đề quan tâm" trỏ vào chủ đề blog chưa có trong `catalog_items` (V42 nối với `catalog_items` nên không dừng với lỗi 1452; thành viên chọn lại; câu đếm chỉ đọc ở đầu `K8.sql`). Chạy kiểm tra 1a, kiểm tra 1g và câu lệnh đầu của bước 2 (chép chủ đề blog code cũ thêm) ngay trước V42 là tùy chọn và cần chủ dự án đồng ý: chỉ để giữ lựa chọn trên các chủ đề code cũ thêm sau V41 (dòng 1a có `name_taken = 1` và `deleted_by_new_code = 0` phải xử lý trước câu đó, như dưới đây). Câu `DELETE` của bước 3 không cần chạy trước V42. Hoặc áp V41 và V42 trong cùng một khoảng bảo trì; nếu bước thu gọn của K8 đã xóa `user_interest_topics` thì bỏ hai câu lệnh của bước 3 nhắc tới bảng đó. Khi file thành migration, `GuideFaqSeedTest` phải thôi chạy lại V19 (V19 ghi vào `guide_topics`, `faq_topics`, `topic_code`) hoặc bị bỏ, và bỏ `OldTopicCodeMirror` cùng hai lời gọi, test `OldTopicCodeMirrorFlowTest` và các lời gọi trong `K7MigrationFlowTest` như trên. Bước 1 chỉ đọc và không ai đọc nó bên trong migration: một người chạy bước 1 bằng tay vào ngày tạo file migration và xử lý mọi dòng có `section_2 = 0` là thay đổi của code cũ (làm lại bằng trang của code K7, hoặc ghi vào pull request là bỏ). Kiểm tra 1a có cột `name_taken`: 1 khi một chủ đề blog trong `catalog_items` đã mang đúng tên đó theo cách `uq_catalog_blog_topic_name` so sánh (không phân biệt dấu và chữ hoa, khoảng trắng cuối vẫn tính), vì code K7 đã thêm hoặc đổi tên một chủ đề trong lúc code cũ chỉ kiểm tra bảng của nó. Bước 2 không chép được dòng như vậy: mọi dòng 1a có `name_taken = 1` và `deleted_by_new_code = 0` phải được xử lý trước bước 2 (và trước V42 của K8), ví dụ đổi tên dòng cũ `UPDATE blog_topics SET name = CONCAT(name, ' (2)') WHERE id = <id>` (tối đa 60 ký tự) để bước 2 chép nó với tên đó, rồi Moderator đổi tên, ẩn hoặc xóa một trong hai ở "Chủ đề blog"; nếu không, câu lệnh đầu của bước 2 dừng với lỗi 1062 trên `uq_catalog_blog_topic_name` trước khi ghi gì. Bước 2 tự lấy lại, dựa vào bằng chứng trong nhật ký hoạt động (ngày bắt đầu V41 đọc từ `flyway_schema_history`; script dừng với lỗi 3141 nếu thiếu dòng V41): chủ đề blog code cũ thêm (trừ chủ đề code K7 đã xóa, dòng `BLOG_TOPIC_DELETED`), liên kết của bài viết code cũ viết sau V41 (bài chưa có chủ đề nào trong `content_links`; không chép lại địa điểm đã có, bỏ qua chủ đề không còn trong danh mục), chủ đề học code cũ thêm hoặc đổi tên (dòng nhật ký mới nhất về mã đó là CREATED/UPDATED và giữ đúng giá trị của bảng cũ), chủ đề của mẫu câu code cũ ghi sau cùng (dòng `PHRASE_CREATED`/`PHRASE_UPDATED` mới nhất giữ đúng danh sách của bảng cũ, hoặc mẫu câu tạo sau V41 chưa có liên kết nào), `topic_id` của FAQ và Cẩm nang khi `topic_code` khác (code K7 chép cùng mã, nên mã khác là của code cũ; giữ nguyên `updated_at`). Mất nếu không xử lý bằng tay: chủ đề blog code cũ đổi tên, ẩn, đổi thứ tự hoặc xóa (1b), liên kết của bài viết có từ trước V41 mà code cũ sửa (1d, 1e), chủ đề học code cũ xóa (1c), chủ đề Cẩm nang code cũ bỏ trống (1f). Nhật ký hoạt động bị xóa sau `log_keep_days` (mặc định 90 ngày): tạo file migration sớm trong khoảng đó. Kiểm tra 1g dừng với lỗi 1242 trước khi ghi gì nếu một id chủ đề blog code cũ cấp đã chạm tới các id V41 dành cho danh sách khác (kể cả id của chủ đề blog code K7 thêm sau đó). Bước 2 chạy lại không đổi gì. Bước 3 xóa các dòng "Chủ đề quan tâm" không còn trỏ vào chủ đề blog nào trước khi thêm khóa ngoại. |
| K8 (V42) | `K8.sql` | `blog_likes`, `comment_likes`, `review_likes`, `saved_blogs`, `saved_places`, `saved_guides`, `saved_phrases`, `blog_ratings`, `comment_ratings`, `user_guide_progress`, `guide_preparation_progress`, `user_phrase_marks`, `phrase_answer_log`, `user_interest_topics`, `chat_blocks` (một câu `DROP TABLE`, MySQL xóa cả 15 hoặc không xóa bảng nào). Mọi tương tác của thành viên nằm trong `interactions`: cột `kind` (LIKE thích, SAVE lưu, RATING đánh giá sao, DONE "Đánh dấu đã xong" và việc đã tick, CARD thẻ ghi nhớ, INTEREST "Chủ đề quan tâm", BLOCK chặn tin nhắn) và một cột cho mỗi loại đối tượng (`blog_id`, `comment_id`, `review_id`, `place_id`, `guide_id`, `guide_task_id`, `phrase_id`, `topic_id`, `member_id`); số sao và dấu "Đã thuộc"/"Chưa thuộc" nằm ở `value`, lần trả lời thẻ ghi nhớ gần nhất ở `answered_at` (chỉ giữ lần mới nhất của mỗi thẻ) | senpaioi.com và mọi máy dùng database chung đều chạy code K8: code cũ vẫn đọc và ghi 15 bảng này (thích, lưu, đánh giá, tiến độ Cẩm nang, thẻ ghi nhớ, "Chủ đề quan tâm", chặn tin nhắn) và sẽ lỗi khi bảng mất. Không có bước chép bù: áp V42 bằng Flyway và triển khai code K8 trong cùng một khoảng bảo trì ngắn; những gì code cũ ghi vào bảng cũ sau V42 không sang `interactions`. Chạy SAU `K7.sql` (bước 3 của K7 xóa các dòng "Chủ đề quan tâm" trỏ vào chủ đề không có trong danh mục và thêm lại `fk_uit_topic`; file này xóa bảng cùng khóa đó). Trước khi áp V42 trên database chung, chạy câu đếm chỉ đọc ghi ở đầu file (và ở phần INTEREST của V42): V42 không chép các lựa chọn "Chủ đề quan tâm" trên chủ đề blog không có trong `catalog_items` (chủ đề code cũ tạo sau V41, code K7 không hiển thị); thành viên chọn lại. Phải có dòng V42 thành công trong `flyway_schema_history` (file đọc thời điểm V42 chạy, giờ UTC; thiếu thì dừng với lỗi 3141, đặt `@v42` bằng tay). Bước 1 chỉ đọc, đếm các dòng code cũ ghi vào 15 bảng sau V42: mọi số phải là 0, nếu không file dừng với lỗi 3141 trước khi xóa bảng nào (xem xét từng dòng; nếu bỏ chúng thì ghi vào pull request, xóa các dòng đó khỏi bảng cũ rồi chạy lại). Việc bỏ thích hoặc bỏ lưu của code cũ sau V42 không nhìn thấy được ở bước 1, nên điều kiện cùng khoảng bảo trì là bắt buộc. |
| K9 (V43) | `K9.sql` | `blog_media`, `review_media` (một câu `DROP TABLE`). Ảnh và video của bài viết, câu hỏi và review nằm ngay trong `media`: cột `blog_id`, `review_id` (khóa ngoại `ON DELETE SET NULL`: xóa bài hoặc review thì dòng `media` vẫn còn, không thuộc gì, đã được đánh dấu xóa như trước) và `sort_order`. Mỗi file thuộc nhiều nhất một bài hoặc một review: CHECK `ck_media_link` trên cột ảo `link_count`, vì MySQL không cho CHECK trên cột có khóa ngoại SET NULL (lỗi 3823). Ảnh bìa sự kiện, ảnh Cẩm nang và ảnh minh chứng tag không thuộc bài nào (`link_count` = 0) | Trước khi áp V43 lên database chung: tắt **mọi** máy chạy code trước K9 trỏ vào database đó (senpaioi.com và máy của từng bạn trong nhóm, vì `application.properties` trỏ vào database chung); không máy nào chạy lại cho tới khi chạy code K9 trở lên; áp V43 và khởi động code K9 trong cùng một khoảng bảo trì. Lý do: sau V43 code cũ vẫn đọc và ghi hai bảng cũ, nên job đăng bài của nó thấy bài hoặc review của code K9 đang chờ quét là "không có file" và đăng luôn mà không quét (+10 điểm, thông báo "đã qua kiểm duyệt"), và khi xóa nội dung của code K9 nó không bỏ file nào (file nằm mãi trong kho). Trước khi áp V43, chạy hai câu chỉ đọc ghi ở đầu file: `SELECT VERSION()` (8.0.16 trở lên; đã thử trên 8.0.46) và danh sách file thuộc nhiều bài/review (V43 giữ bài có id nhỏ nhất, không có bài thì review có id nhỏ nhất; bài trước review; code không bao giờ tạo trường hợp này, chỉ dữ liệu test viết tay). Bước 1 chép bù liên kết code cũ ghi vào bảng cũ sau V43 (chỉ file chưa thuộc gì và chưa bị xóa, nên file code K9 đã gỡ khỏi bài không quay lại); chạy lại không đổi gì: chạy ngay sau khi triển khai code K9 và chạy lại ngay trước khi xóa bảng. Việc code cũ đổi thứ tự ảnh sau V43 không được chép bù (chấp nhận). Bước 2 chỉ đọc, ba danh sách cho một người xem trước khi xóa (mong đợi rỗng): 2a liên kết của file chưa xóa khác với `media` (chỉ những file từng thuộc nhiều bài/review), 2b file của bài/review mà code cũ đã xóa sau V43 nhưng không bỏ file (bỏ bằng tay: đặt `deleted_at`, xóa file trong kho), 2c bài/review đã rời PROCESSING khi còn file chưa quét (báo chủ bài, sửa bằng tay, ví dụ trả về PROCESSING để job quét). File không tự dừng ở bước 2, chỉ báo cáo (DECISIONS K9). |
| K10 (V44) | `K10.sql` (cùng `K10-catchup.sql`) | `chat_members`, `chat_message_edits`, `chat_reactions` (một câu `DROP TABLE`). Hai phía của một cuộc trò chuyện nằm ngay trong `chat_conversations`: cột `low_*` cho `user_low_id`, `high_*` cho `user_high_id` (`state` với CHECK `ck_chat_low_state` / `ck_chat_high_state`, mặc định ACCEPTED cho người bắt đầu và REQUEST cho người kia; `last_read_id`, `cleared_id`, `notified_up_to_id`, `emailed_at`, `pushed_at`, `updated_at`); code đọc "phía của tôi" bằng `UNION ALL` hai nhánh (`feature/chat/ChatSides`), mỗi nhánh dùng chỉ mục `idx_chat_low_state` / `idx_chat_high_state`. Các bản trước của tin nhắn nằm trong `chat_messages.edits` (mảng JSON theo thứ tự cũ, CHECK `ck_chat_message_edits`), cảm xúc trong `chat_messages.reactions` (đối tượng JSON `{"<id thành viên>": "<emoji>"}`, CHECK `ck_chat_message_reactions`) | senpaioi.com và mọi máy dùng database chung đều chạy code K10: code cũ vẫn đọc và ghi ba bảng này (nhận lời mời, đọc, "Xóa cuộc trò chuyện", nhắc qua e-mail và Web Push, sửa tin, thả cảm xúc) và sẽ lỗi khi bảng mất; code K10 không đọc chúng nên những gì code cũ ghi sau V44 không hiện ra cho tới khi chép bù. Áp V44 lên database chung trong khoảng bảo trì triển khai code K10. Phải có dòng V44 thành công trong `flyway_schema_history` (hai file đọc thời điểm V44 bắt đầu, giờ UTC; thiếu thì dừng với lỗi 3141, đặt `@v44` bằng tay). Mục 1 của `K10.sql` chỉ đọc (kiểm tra lệch): phía nào code cũ đẩy lên trước phía mới trong `chat_conversations`, bản sửa và cảm xúc code cũ ghi sau V44 mà JSON chưa có, tin đã thu hồi còn cảm xúc. Mọi số phải là 0; nếu không, file dừng với lỗi 3141 trước khi xóa bảng nào: chạy `K10-catchup.sql` **một lần** (sau khi mọi máy đã chạy code K10; chạy lại không đổi gì) rồi chạy lại `K10.sql`. Chép bù: số chỉ tăng lấy số lớn hơn, thời điểm e-mail/push lấy lúc muộn hơn, trạng thái theo lần ghi mới hơn (`updated_at`); bản sửa nối vào cuối danh sách theo thứ tự id (bỏ qua bản đã có; tin đã thu hồi thì không); cảm xúc gộp vào (emoji của code cũ thắng cho thành viên đó; emoji rỗng không chép); tin đã thu hồi không giữ cảm xúc nào. Không nhìn thấy và không chép bù được (chấp nhận): cảm xúc code cũ gỡ sau V44 (vẫn còn trong JSON), và một lần đổi trạng thái của code cũ trong cùng giây với lần đổi của code K10. Code K10 khi dọn tin đã thu hồi quá 30 ngày cũng xóa `reactions`. |

Trạng thái ngày 19/12/2026: V35–V44 đã được áp lên database chung bằng Flyway (senpaioi.com đã chạy code K1–K10 từ
trước); chưa file nào ở đây được chạy. Mốc cho K4: ngay sau V38, `MAX(id)` của `faq_resources` là 2.
Thứ tự bước thu gọn: theo số khối (K1 → K10), riêng `K7.sql` phải chạy trước
`K8.sql` và trong vòng `log_keep_days` kể từ khi triển khai code K7 (bước 2 của nó đọc nhật ký hoạt động). File migration
mới tiếp theo là V45.

## Ghi chú triển khai

Những điều kiện dưới đây đến từ lần rà soát cuối của từng khối. Chúng không đổi câu lệnh nào trong các file `K<k>.sql`;
người chạy đọc chúng cùng dòng của khối trong bảng trên.

**Chung**
- Trước V35..V44: dừng senpaioi.com và mọi máy đang dùng database chung; chỉ khởi động lại trên bản build mới. Kiểm tra
  `SELECT VERSION()` ≥ 8.0.17.

**K1**
- Trước khi deploy K1: `SELECT COUNT(*) FROM web_push_keys`. Bằng 0 → tạo cặp khóa P-256 (lệnh Node trong
  `application-local.properties.example`) và đặt `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` trước khi khởi động; bằng 1 →
  đặt env đúng bằng cặp khóa của dòng đó trước khi chạy K1.sql.

**K2**
- Dừng senpaioi.com trước V36 và chỉ chạy lại trên jar K2 (hoặc đưa bước 0 của K2.sql thành migration riêng ngay sau
  deploy): mục do code cũ đếm giữa V36 và deploy bị tính hai lần cho tới bước 0.
- K2.sql chạy một lần qua Flyway; DDL không có transaction và không có `IF EXISTS`, hỏng giữa chừng thì khôi phục bản
  sao lưu, không repair rồi chạy lại. "Chạy lại không đổi gì" chỉ đúng với bước 0.

**K3**
- Sau khi deploy K3, không chạy bản build trước K3 trên database chung; máy thành viên phải lên code K3 hoặc tắt
  scheduling và mail (nếu không: tài khoản đã xóa không đăng ký lại được bằng Google/Facebook, người đã tắt thông báo
  chat vẫn nhận e-mail/push).
- Giữ khoảng V37 → deploy trong vài phút (mã sống 10 phút): mã xác minh hoặc đoán qua code cũ trong khoảng đó không
  được chuyển (người dùng đăng ký lại), lần đoán sai không được đếm.

**K4**
- Áp V38 và deploy K4 trong cùng một cửa sổ; không duyệt tag hay xử lý gợi ý FAQ bằng code K4 cho tới khi senpaioi.com
  chạy K4 (approve của bản cũ gặp 1062, bản cũ không biết SKIPPED).
- Ngay sau V38 ghi lại `SELECT COALESCE(MAX(id), 0) FROM faq_resources`. Trong danh sách FAQ-links của K4.sql, chỉ mục
  có `faq_resources.id` lớn hơn mốc đó là sửa của code cũ; các mục khác giữ danh sách mới.
- Trước `ck_tagreq_granted`: `SELECT id, user_id, tag_type_id FROM tag_requests WHERE status = 'APPROVED' AND
  granted_by IS NULL` phải rỗng; nếu có thì chuyển như bước b của V38.

**K5**
- Trước V39, trên bản dump database chung, câu sau phải trả 0: `SELECT COUNT(*) FROM place_history WHERE
  JSON_TYPE(JSON_EXTRACT(detail,'$.into')) NOT IN ('INTEGER','UNSIGNED INTEGER') OR
  JSON_TYPE(JSON_EXTRACT(detail,'$.from')) NOT IN ('INTEGER','UNSIGNED INTEGER');`
- Cho tới khi chạy lại §1 của K5.sql, code K5 không thấy cặp "Không trùng" mới và ghim tự duyệt trong ngày do code cũ
  ghi; chạy guard §2 mỗi ngày, hỏng thì chạy lại §1 (idempotent).

**K6**
- Trước V40: collation mặc định của schema và cột `api_usage.service` phải là `utf8mb4_0900_ai_ci`.
- Trước các lệnh DROP của K6.sql chạy (lặp lại không đổi gì): `DELETE uc FROM usage_counters uc JOIN users u ON u.id =
  uc.user_id WHERE u.status = 'DELETED' AND uc.counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS');` (tài khoản do
  code cũ xóa giữa V40 và deploy).

**K7** (câu về V42 trong dòng K7 ở bảng trên đã sửa theo ghi chú này)
- V42 không chép lựa chọn "Chủ đề quan tâm" của chủ đề chưa có trong `catalog_items` (không dừng với 1452). Chạy 1a,
  1g và câu đầu của §2 ngay trước V42 là tùy chọn, cần chủ dự án đồng ý; DELETE của §3 không cần chạy trước V42.

**K8**
- Câu kiểm tra trước V42 (số lựa chọn chủ đề V42 sẽ bỏ qua) nằm ở đầu K8.sql và trong dòng K8 ở bảng trên, không có
  "checklist mục 7" nào khác:
  `SELECT COUNT(*) FROM user_interest_topics u LEFT JOIN catalog_items c ON c.id = u.topic_id AND c.scope = 'BLOG_TOPIC'
  WHERE c.id IS NULL;`

**K9**
- Không có ghi chú thêm: quy tắc tắt mọi máy chạy code trước K9 trước khi áp V43 đã nằm trong dòng K9 ở bảng trên.

**K10**
- Trước V44: `SELECT COUNT(*) FROM chat_reactions WHERE user_id < 1` phải bằng 0; `DB_URL` của máy chủ phải có
  `forceConnectionTimeZoneToSession=true` (phiên UTC) trước cửa sổ K10.
- K10-catchup.sql cập nhật trạng thái (`low_state` / `high_state`) bằng câu riêng, chạy trước câu dời `*_updated_at`,
  vì MySQL không hứa thứ tự gán trong một UPDATE nhiều bảng. Đã chạy thử trên bản sao database thử V44 (18/12/2026): bốn
  trường hợp (code cũ đổi sau, ghi cũ hơn, phía `high`, code K10 đổi sau) đều đúng, chạy lần hai không đổi gì.
- Giới hạn chấp nhận, chủ dự án xác nhận trước khi chạy K10.sql: reaction code cũ gỡ sau V44 vẫn còn; trạng thái đổi
  cùng giây với code K10 không thấy; emoji của code cũ thắng; bản sửa cũ được nối không theo thứ tự thời gian và có thể
  vượt EDIT_MAX.
