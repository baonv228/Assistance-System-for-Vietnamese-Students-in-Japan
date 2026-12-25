# Hướng dẫn cấu trúc code dự án

## 0. Cài đặt và chạy trên máy

Cần có: **JDK 17**, **MySQL 8.0.16 trở lên** (MySQL Installer kèm MySQL Workbench), IntelliJ hoặc Maven.

1. Cài MySQL Server 8 và nhớ mật khẩu tài khoản `root`.
2. Trong `src/main/resources/`, chép `application-local.properties.example` thành `application-local.properties`
   rồi điền mật khẩu MySQL của máy mình. File này đã nằm trong `.gitignore`, **không commit**.
3. Chạy ứng dụng (`VietnameseStudentAssistanceApplication` trong IntelliJ, hoặc `mvn spring-boot:run`).
   - Lần đầu chạy, database `asvsj` được tạo tự động và **Flyway** tạo đủ các bảng.
   - Mở MySQL Workbench, kết nối `localhost:3306`, sẽ thấy schema `asvsj`.

### Tài khoản mẫu (chỉ trên máy dev)
Khi chạy với profile `local` (mặc định), lần đầu khởi động app tự tạo các tài khoản sau, mật khẩu đều là `123456`:

| Email | Vai trò | Sau khi đăng nhập |
|---|---|---|
| `user@gmail.com` | Người dùng (Trần Minh, mới đến Nippori) | Trang chủ `/` |
| `moderator@gmail.com` | Moderator | `/moderator` |
| `academic@gmail.com` | Biên tập viên nội dung tiếng Nhật | `/academic` |
| `admin@gmail.com` | Admin | `/admin` |
| `mentor@gmail.com`, `kouhai@gmail.com` | Người dùng viết review, bài viết mẫu | Trang chủ `/` |

Mỗi vai trò chỉ vào được màn hình của mình: Admin chỉ `/admin/…`, Moderator chỉ `/moderator/…`, Biên tập viên chỉ
`/academic/…` (mỗi vai trò có trang "Tài khoản" riêng để đổi mật khẩu); trang người dùng (Trang chủ, Bản đồ, Blog, Tôi…)
dành cho khách và Người dùng. Mở sai trang thì được đưa về trang chủ của vai trò mình (`common/security/PageAccess`).

"Tin nhắn" mã hóa đầu cuối sau khi lời mời được chấp nhận: lần đầu mở Tin nhắn, mỗi tài khoản đặt một "mật khẩu khôi
phục" (chỉ lưu trên trình duyệt, server không biết). Khi thử trên máy dev, `user@gmail.com` và `mentor@gmail.com` đã dùng
`senpai-test-2026`; mở trên trình duyệt hoặc máy khác thì nhập lại mật khẩu này. Mã hóa, ghi âm và thông báo đẩy cần
HTTPS (hoặc `localhost`): mở bằng `http://<IP máy>:8090` từ điện thoại thì các phần đó không chạy.
Thử trên điện thoại: mở một đường hầm HTTPS tới cổng của app (ví dụ `ssh -p 443 -R0:localhost:8080 a.pinggy.io`, hoặc
Cloudflare Tunnel) rồi mở link `https://…` nó in ra bằng Safari/Chrome (không mở trong Facebook, Zalo, LINE). Link `http://`
của đường hầm tự chuyển sang `https://`.
Thử thư viện mã hóa trên trình duyệt: `node --test src/test/js/` (Node ≥ 20).

Cùng lúc đó app nạp dữ liệu mẫu từ prototype (địa điểm, review, sự kiện, blog, cẩm nang, mẫu câu) trong
`src/main/resources/dev/sample-data.sql`, chỉ khi bảng `places` còn trống.
**Không bao giờ bật profile `local` trên server deploy**: khi deploy, đặt `SPRING_PROFILES_ACTIVE=prod`.

### Đăng nhập Google/Facebook trên server (https://senpaioi.com)
- Đặt biến môi trường `APP_PUBLIC_URL=https://senpaioi.com` (không có "/" ở cuối) và các khóa
  `SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_GOOGLE_CLIENT_ID`, `..._GOOGLE_CLIENT_SECRET`,
  `..._FACEBOOK_CLIENT_ID`, `..._FACEBOOK_CLIENT_SECRET`. Khi khởi động, log in ra địa chỉ cần khai báo
  ("Register this redirect URI at the provider: …").
- Google Cloud Console → Credentials → OAuth client: thêm Authorized redirect URI
  `https://senpaioi.com/login/oauth2/code/google`; OAuth consent screen → Audience → **Publish app** (In production),
  nếu không chỉ "Test users" mới đăng nhập được.
- Meta for Developers → Facebook Login → Settings: thêm Valid OAuth Redirect URI
  `https://senpaioi.com/login/oauth2/code/facebook`; App settings → Basic: App domains `senpaioi.com`, Privacy Policy URL
  `https://senpaioi.com/terms?doc=privacy`, User data deletion `https://senpaioi.com/data-deletion`, icon, category; rồi
  chuyển App mode sang **Live**, nếu không chỉ người có vai trò trong app mới đăng nhập được.
- Lỗi đăng nhập được ghi vào log server: "Social sign-in with google failed: …".

### Trợ lý Senpai: bật AI và nút "Đọc giấy tờ"
Code giống nhau trên mọi nhánh, nhưng Trợ lý chỉ dùng AI khi app có **khóa Gemini**. Không có khóa thì trang
`/assistant` hiện dòng "Trợ lý đang ở chế độ trích dẫn…", chỉ trích nguyên văn Cẩm nang/FAQ và **ẩn nút "Đọc giấy
tờ"**. Khóa không nằm trên git (`application-local.properties` bị `.gitignore`), nên mỗi máy phải tự đặt.

**Trên máy mình**
1. Lấy khóa (miễn phí, không cần thẻ): mở https://aistudio.google.com/apikey, đăng nhập Google, bấm **Create API
   key**, chép khóa (bắt đầu bằng `AIza`). Mỗi người tự tạo khóa riêng: hạn mức miễn phí tính theo từng project
   Google, dùng chung một khóa thì cả nhóm chia nhau. **Không** gửi khóa vào nhóm chat, không commit.
2. Mở `src/main/resources/application-local.properties` (chưa có thì chép từ file `.example`, xem mục 0) và thêm dòng
   sau (không có dấu `#` ở đầu):
   ```properties
   app.assistant.gemini.api-key=AIza...khóa-của-bạn
   ```
   Cách khác: IntelliJ → Run → Edit Configurations… → `VietnameseStudentAssistanceApplication` → Environment
   variables: `ASSISTANT_GEMINI_API_KEY=AIza...`. File đã có dòng `app.moderation.gemini.api-key=…` thì Trợ lý tự dùng
   khóa đó, không cần thêm.
   **Không** đặt `app.assistant.knowledge.write=true` trên máy mình: chỉ server được ghi kho tri thức.
3. Dừng hẳn app rồi chạy lại (Stop rồi Run). Log khởi động phải có dòng
   `Trợ lý Senpai answers with Gemini (…)`. Còn thấy WARN `Trợ lý Senpai has no Gemini key…` nghĩa là app chưa đọc
   được khóa (xem bảng dưới).
4. Đăng nhập `user@gmail.com` (Trợ lý chỉ dành cho Người dùng; tài khoản Admin, Moderator, Biên tập viên không mở được),
   mở `/assistant`, bấm Ctrl+F5. Dòng "chế độ trích dẫn" phải mất, nút **Đọc giấy tờ** hiện cạnh "Còn N câu hỏi hôm nay".

Khi thử "Đọc giấy tờ", dùng giấy tờ mẫu hoặc che thông tin cá nhân: với gói miễn phí, Google có thể dùng nội dung gửi
lên để cải thiện sản phẩm.

**Trên server (https://senpaioi.com)**: đặt biến môi trường `ASSISTANT_GEMINI_API_KEY=<khóa>` (nên là khóa của một
project Google riêng cho server) và `ASSISTANT_KB_WRITE=true` (chỉ server đặt, để ghi kho tri thức), cùng chỗ với
`DB_URL`, `APP_PUBLIC_URL`, rồi khởi động lại app. Ví dụ trên Windows, PowerShell mở bằng quyền Administrator:
```powershell
[Environment]::SetEnvironmentVariable("ASSISTANT_GEMINI_API_KEY", "AIza...", "Machine")
```
Biến môi trường chỉ có tác dụng với chương trình mở sau đó: mở lại cửa sổ dòng lệnh hoặc dịch vụ đang chạy file jar.

| Thấy gì | Lý do | Cách sửa |
|---|---|---|
| Log vẫn có WARN `Trợ lý Senpai has no Gemini key…` | Dòng khóa còn `#` ở đầu, sai tên, sai file (phải là `src/main/resources/application-local.properties`), hoặc app chạy profile khác `local` (file này chỉ được đọc với profile `local`) | Sửa dòng, Stop rồi Run lại |
| Không còn "chế độ trích dẫn" nhưng vẫn không có nút, hoặc bấm nút thì báo "Chức năng đọc giấy tờ đang tắt." | Admin đặt "Số lần đọc giấy tờ tối đa/ngày" = 0 | `admin@gmail.com` → "Cấu hình & Từ khóa", nhóm "Trợ lý Senpai": đặt lớn hơn 0 (mặc định 5) |
| Hỏi thì báo "Trợ lý gặp lỗi khi soạn câu trả lời…", log có `Assistant model request failed, check the key…` | Khóa sai hoặc đã bị xóa | Tạo khóa mới, thay vào, chạy lại app |
| "Trợ lý đang khởi động nên chưa tra được tài liệu…" | App vừa chạy, chưa nạp xong kho tri thức (thường vài giây). Hiện mãi: app không đọc được database, xem log `Knowledge base synchronisation failed` | Hỏi lại sau vài giây; câu này không tính lượt |
| Vừa chạy lại app, câu trả lời kém hơn mọi khi | Kho đang tìm theo từ khóa trong lúc tạo vector (lần đầu trên máy khoảng 2 phút). Vector được giữ ở `.cache/assistant-vectors.bin` nên các lần sau có ngay | Chờ log `Knowledge base synchronised`; đừng xóa thư mục `.cache/` |
| "Trợ lý đang bận, bạn thử lại sau ít phút nhé." | Quá 8 yêu cầu một phút, hoặc hết hạn mức miễn phí trong ngày của khóa (log: `paused 120 s`) | Chờ vài phút, hoặc hôm sau |

### Thông báo đẩy (Web Push): khóa VAPID
Từ khối K1 (V35) cặp khóa VAPID của thông báo đẩy được đọc từ cấu hình `app.push.vapid.public-key` /
`app.push.vapid.private-key`, tức biến môi trường `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` (`WebPushKeyStore`). App
không bao giờ tự tạo khóa.
- **Server (https://senpaioi.com):** đặt `VAPID_PUBLIC_KEY` và `VAPID_PRIVATE_KEY` đúng cặp khóa đang có trong bảng
  `web_push_keys` của database chung (chủ dự án gửi riêng, không đưa vào git), cùng chỗ với `DB_URL`, trước bước thu
  gọn K1 (bước này xóa bảng `web_push_keys`). Không bao giờ đổi cặp khóa: mọi trình duyệt đã bật thông báo sẽ phải đăng
  ký lại.
- **Máy mình:** database riêng trên máy: đặt một cặp bất kỳ trong `application-local.properties` (tạo bằng script ở
  `application-local.properties.example`). Máy trỏ vào database chung sau bước thu gọn K1 cần đúng cặp khóa của server.
- Hai biến đều trống: app đọc dòng cũ của `web_push_keys` (chỉ đọc, log WARN); thiếu cả hai và không có dòng trong bảng
  thì app không khởi động. Chỉ đặt một trong hai cũng không khởi động. Cặp khóa đặt khác dòng trong bảng: log ERROR, app
  vẫn chạy bằng cặp đã đặt.

### Thay đổi database (quan trọng)
- Mọi bảng được tạo bởi các file **Flyway migration** trong `src/main/resources/db/migration/`.
  Hibernate **không** tự tạo hay sửa bảng (`ddl-auto=none`).
- Muốn đổi database, tạo file mới với số tiếp theo, ví dụ `V2__add_avatar_to_users.sql`.
  **Không sửa file migration đã push**: Flyway sẽ báo lỗi checksum trên máy những người đã chạy file đó.
- Pull code của người khác về rồi chạy app, Flyway tự chạy các file còn thiếu. Không cần nhắn lệnh SQL cho nhau.
- Nếu hai người cùng tạo `V2__...`, người merge sau đổi số file của mình thành `V3__...`.
- `application.properties` đang trỏ cả nhóm vào **MySQL chung** (103.140.249.78/asvsj) với
  `spring.flyway.enabled=false`, nên Flyway **không** tự chạy ở đó: sau khi merge một file migration mới, một người áp
  nó lên database chung bằng Flyway (đúng file đó, bật out-of-order), không chạy SQL bằng tay. Từ 16/12/2026 database
  chung ở **V34**. V35–V44 (rút gọn database, khối K1–K10, `docs/database/rut-gon-50-bang/`) nằm trên nhánh `ductq`,
  chưa áp lên database chung; file mới dùng từ **V45**. Các bước xóa bảng cũ của từng khối không phải migration: chúng nằm
  trong `docs/database/rut-gon-50-bang/contract/` và chỉ chạy theo điều kiện ghi ở `contract/README.md`.
- Database trên máy chỉ để code thử. Bản deploy dùng một MySQL chung trên cloud, cấu hình qua biến môi
  trường `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.

Thiết kế từng bảng: `docs/database/database-design.md`.

## 1. Cấu trúc Backend

Mã nguồn Java nằm trong `src/main/java/com/sep490/vsa/`.

### `common/` — Thành phần dùng chung
Chứa code được nhiều chức năng sử dụng.

- `config/`: cấu hình ứng dụng. Hiện có `CorsConfig.java`, cấu hình những frontend origin được phép gọi API.
- `dto/`: dữ liệu dùng chung khi trao đổi API. Hiện có `ApiResponse.java`, định nghĩa định dạng response chung nếu các API sử dụng nó.
- `exception/`: xử lý lỗi chung. Hiện có `ApiExceptionHandler.java`, tập trung chuyển exception thành HTTP response.
- `seed/`: tạo dữ liệu ban đầu hoặc dữ liệu mẫu. Hiện có `DevDataSeeder.java`.

Chỉ đặt code dùng chung tại `common/`. Code phục vụ riêng một chức năng phải đặt trong feature tương ứng.

### `feature/` — Các chức năng nghiệp vụ
Mỗi thư mục con là một chức năng của website.

- `auth/`: đăng ký, đăng nhập, đăng xuất và xác thực tài khoản. Chứa Controller, Service, DTO hoặc các class cần cho luồng xác thực.
- `user/`: thông tin tài khoản và hồ sơ người dùng. Chứa `User.java` (mô hình dữ liệu người dùng) và `UserRepository.java` (truy cập dữ liệu người dùng), cùng các class khác khi được phát triển.
- `guide/`: chức năng xem, tìm kiếm và quản lý nội dung hướng dẫn. Chứa các class xử lý API, nghiệp vụ, truy cập dữ liệu và DTO của hướng dẫn.
  - `GuideController.java`: nhận request HTTP liên quan đến hướng dẫn và trả response.
  - `GuideService.java`: xử lý nghiệp vụ guide.
  - `GuideResponse.java`: định nghĩa dữ liệu hướng dẫn trả về qua API.
- `assistant/`: Trợ lý Senpai, trả lời câu hỏi về đời sống và thủ tục chỉ từ Cẩm nang, FAQ và tài liệu Moderator đã duyệt, kèm nguồn; đọc ảnh giấy tờ tiếng Nhật. `knowledge/` cắt đoạn, tính vector và tìm kiếm (Lucene), `ai/` gọi Gemini; `moderation/` là trang "Kho tri thức" của Moderator. Thiết kế: `docs/assistant/assistant-design.md`. Khóa AI: biến môi trường `ASSISTANT_GEMINI_API_KEY` (không có thì dùng khóa Gemini của phần quét ảnh; không có khóa nào thì Trợ lý chỉ trích nguyên văn đoạn tìm được).
- `emergency/`: số điện thoại khẩn cấp (trang `/emergency` cho mọi người, Admin quản lý ở `/admin/emergency`).
- `work/`: Sổ làm thêm (trang `/work`, chỉ Thành viên). Ghi nơi làm, ca làm và kỳ nghỉ dài của trường, cộng giờ mọi nơi làm và nhắc trước giới hạn 28 giờ trong 7 ngày / 8 giờ một ngày nghỉ dài; dữ liệu chỉ chính chủ xem. `calc/` và `rules/` là phần tính giờ và bộ quy tắc, không phụ thuộc Spring. Từ V33/V34: lương theo giờ theo ngày áp dụng, thu nhập ước tính trước thuế (lương, phụ cấp đêm, làm thêm giờ ước tính, tiền đi lại tách riêng), bảng lương thật, lời nhắc 9:00, lịch `.ics`, mốc thu nhập tham khảo và trang Admin `/admin/work-rules` (quy định, lương tối thiểu theo tỉnh, mốc thu nhập; mọi số liệu có nguồn và ngày kiểm tra). `income/` là phần tính tiền, không phụ thuộc Spring. Thiết kế: `docs/contribution/so-lam-them-thiet-ke.md`, hợp đồng API: `docs/contribution/so-lam-them-hop-dong-trien-khai.md` (giai đoạn 1) và `docs/contribution/so-lam-them-hop-dong-phase-2-3.md` (giai đoạn 1b–3).

### `VietnameseStudentAssistanceApplication.java`
Class khởi động Spring Boot. Không đặt nghiệp vụ riêng của feature vào class này.

## 2. Cấu trúc Frontend

Frontend nằm trong `src/main/resources/static/`. Spring Boot có thể phục vụ các file tĩnh tại đây.

- `index.html`: trang vào chính của website.
- `assets/`: hình ảnh, icon, font và tài nguyên tĩnh.
- `components/`: các phần giao diện dùng lại, ví dụ navbar hoặc footer. Với HTML thuần, cần có cơ chế nạp các file component; chúng không tự được ghép vào trang.
- `pages/`: các trang HTML theo chức năng, ví dụ trang đăng nhập, hướng dẫn, học bổng và hồ sơ người dùng.

Trong `assets/`:
- `css/`: định dạng giao diện.
- `js/api/`: các hàm gọi REST API.
- `js/components/` và `js/lib/`: thành phần và tiện ích dùng lại.
- `js/pages/`: xử lý sự kiện và hiển thị dữ liệu cho từng trang.

## 3. Luồng hoạt động của code

Ví dụ người dùng mở danh sách cẩm nang:

1. Người dùng mở trang HTML trong `static/pages/`.
2. JavaScript của trang gọi API, ví dụ `GET /api/guides/browse`.
3. `GuideController` nhận request và gọi `GuideService`.
4. Service xử lý nghiệp vụ và truy vấn database bằng `JdbcTemplate`.
5. Controller trả kết quả JSON qua `ApiResponse`.
6. JavaScript nhận JSON và hiển thị danh sách lên trang HTML.

## 4. Quy tắc để cả nhóm làm thống nhất

1. Chức năng nào thì đặt code trong feature đó: hướng dẫn ở `guide/`, tài khoản ở `user/`, xác thực ở `auth/`.
2. Controller nhận request và trả response; Service xử lý nghiệp vụ; Repository truy cập database; Entity mô tả dữ liệu lưu trữ; DTO mô tả dữ liệu API.
3. Không truy vấn database trực tiếp trong Controller.
4. Không đặt class riêng của một feature vào `common/`.
5. Khi sửa API hoặc cấu trúc JSON, báo cho thành viên phụ trách Frontend và các module liên quan.
6. Tên file và package cần thống nhất trong nhóm; không tạo thêm class trùng chức năng nếu chưa kiểm tra code hiện có.


