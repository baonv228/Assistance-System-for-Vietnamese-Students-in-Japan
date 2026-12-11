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

### Thay đổi database (quan trọng)
- Mọi bảng được tạo bởi các file **Flyway migration** trong `src/main/resources/db/migration/`.
  Hibernate **không** tự tạo hay sửa bảng (`ddl-auto=none`).
- Muốn đổi database, tạo file mới với số tiếp theo, ví dụ `V2__add_avatar_to_users.sql`.
  **Không sửa file migration đã push**: Flyway sẽ báo lỗi checksum trên máy những người đã chạy file đó.
- Pull code của người khác về rồi chạy app, Flyway tự chạy các file còn thiếu. Không cần nhắn lệnh SQL cho nhau.
- Nếu hai người cùng tạo `V2__...`, người merge sau đổi số file của mình thành `V3__...`.
- `application.properties` đang trỏ cả nhóm vào **MySQL chung** (103.140.249.78/asvsj) với
  `spring.flyway.enabled=false`, nên Flyway **không** tự chạy ở đó: sau khi merge một file migration mới, một người áp
  nó lên database chung bằng Flyway (đúng file đó, bật out-of-order), không chạy SQL bằng tay. Từ 09/12/2026 database
  chung ở **V31**; file mới dùng từ **V32**.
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


