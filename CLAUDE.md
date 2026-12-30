# ASVSJ – "Senpai ơi"

Assistance System for Vietnamese Students in Japan. Graduation capstone of team SEP490-G130.
A web app that combines an integration map (places reviewed by the Vietnamese community) with an
experience-sharing community (blog, Q&A), a four-stage guide and a small Japanese-phrase feature.
Expected scale 100–200 users; the team has no budget, so prefer free services and free tiers.

## Sources of truth
- **Behaviour and screens:** the clickable prototype, repo https://github.com/baonv228/Prototype_System_Test
  (branch `tienhung`). When a business rule is unclear, check the prototype first.
- **Database:** Flyway migrations in `src/main/resources/db/migration/` (`V1__init_schema.sql` = MySQL 8,
  54 tables; V10 adds `prefectures`) and design notes in `docs/database/database-design.md`. Never edit a pushed migration; add the
  next `V<n>__<description>.sql` instead. V35–V44 (database slimming K1–K10, plan `docs/database/rut-gon-50-bang/`)
  move data into fewer tables (`usage_counters`, `catalog_items`, `content_links`, `interactions`, JSON and side columns);
  the old tables stay, unread, until the contract steps of `docs/database/rut-gon-50-bang/contract/` are run (see
  Working notes).
- **Report documents** (table descriptions EN/VI, use case specs, screen specs) are kept in the prototype
  repo under `docs/`, not here. If you change a table, update the schema here and the table dictionary there.
- **Code structure and team rules:** `README.md`.

## Stack
- Spring Boot 3.3.5, Java 17, Maven. Package `com.sep490.vsa`.
- Feature-based packages: `common/` for shared code only, `feature/<name>/` holds that feature's
  Controller, Service, Repository, Entity and DTOs. No database access in controllers.
- Frontend: static HTML/CSS/JS in `src/main/resources/static/`, calling the REST API.
- Database: **MySQL 8.0.16+** (utf8mb4), schema managed by Flyway, `ddl-auto=none` (Hibernate never
  changes tables). Local credentials go in `src/main/resources/application-local.properties` (git-ignored).

## Key business rules (summary)
- Roles: User, Moderator (max 3), Academic Manager, Admin. Guests can only view. Users must be 18+ and
  accept the Terms, Privacy Policy and Community Rules (store the accepted version).
- Sign-in: **email + password** and **Google** (Facebook later). Hash passwords with BCrypt
  (`BCryptPasswordEncoder`), never store or log plain passwords. Email verification and password reset use
  one-time tokens stored as SHA-256 hashes. 5 wrong passwords → lock 30 minutes (Admin settings `lock_attempts` /
  `lock_minutes`).
- Content (reviews, posts, comments) is moderated automatically: keyword filter + image moderation, and the text and
  speech that Gemini reads in photos and videos go through the same keyword and link rules (`feature/moderation`).
  A photo with a QR code counts as a link (BR-22): members without an identity tag cannot post one (read on the server
  when the photo is uploaded; in videos only Gemini sees a code, so without a Gemini key a code in a video is missed).
  The banned keywords include every prostitution and gambling word the team listed: solicitation and ads in
  `V5__prostitution_gambling_keywords.sql` ("kèo nhà cái", "fb88", "nhận bao nuôi", "パパ活"…) and, decided later, the
  general words in `V6__general_prostitution_gambling_keywords.sql` ("mại dâm", "cờ bạc", "cá cược", "nhà cái",
  "casino", "pachinko", 賭博, 風俗…). Since V46 each keyword has a level: BLOCK refuses the text at once, REVIEW (the words
  that only name the thing, so warnings and questions use them too) holds it for approval, see "Từ khóa nghi ngờ và Chờ
  duyệt" below. Left out: "gạ tình", lottery,
  horse racing, "mãi dâm" (see the V6 header). Violence (V47, 28/12/2026, "cần chốt"): 50 phrases, never single words
  ("chém gió", "bom tấn"): BLOCK for threats and violence for hire ("giết mày", "nhận đánh thuê", "chế bom", 殺すぞ), REVIEW
  for weapons and fights ("cây súng", also a water lily; "mã tấu", "chém nhau"); the words of victims and warnings ("dọa
  giết", "đâm người") and of suicide are left out on purpose. The emoji 🔫 is read as "súng" too (`Words.readings`: the text
  is read with it skipped and once more with it as the word; a WORD, so "bán cây 🔫 ngắn" is held; no other emoji is
  read). Test: `ViolenceKeywordsTest`. Characters nobody sees are not read (29/12/2026, `ContentFilter.invisible`): the
  U+FE0F that comes with "❤️" used to be a word of its own, so "vay ❤️ nóng" and "giết ❤️ mày" were published; now "❤️" is
  read like "😀", such a character inside a word is a disguise, a keycap "8️⃣" is its digit and a lone "´" is no word. Links
  and phone numbers are read the same way (`unmask`). Not caught: letters struck through (U+0336). Posts, questions, comments, answers and display names (both sign-up
  pages, `ContentFilter.checkDisplayName`) are checked. Everyday phrases that hold such a word or look like one without
  accents (`ContentFilter.EVERYDAY_PHRASES`: "co bac nao biet" = "có bác nào biết", "bạn gái gọi điện", "con gái bao
  nhiêu tuổi", "支援交流") do not count; one matched only without accents counts only when the whole text is typed
  without accents ("chơi co bac online" in an accented text is refused). In a text typed with accents (at least one
  word in three carries them, `ContentFilter.ACCENTED_ONE_IN`) a single bare word that is a word as written is read as
  written (10/12/2026, after a post about "cây sung" was refused; `Keyword.writtenAsMeant`, the price below "cần
  chốt"): "Cây sung nhà mình", "bổ sung", "sung sướng" hold no
  "súng" / "cây súng". Still refused: two bare words in a row ("Nhận vay nong", "Bán cay sung"), a bare word that
  needs a mark (ending c/ch/p/t, iê/yê/uô/ươ: "cờ bac", "cá cuoc"), spelled-out or run-together words, and a text typed
  without accents (a stray "nhé" does not count). The price: one keyword word left bare on purpose in an accented text
  passes ("Bán cây sung giá rẻ", "ra lo đề"). `ContentFilterTest` checks the lists against ordinary sentences. A post or question waiting for its media scan is checked against the list as it is now before
  its files are scanned and again right before it is published (`BlogPublishService`): a hit → REJECTED without
  scanning, author notified with the keyword. Content published before a keyword was added is not re-checked.
  Reports: 1–5 → "Cần xử lý"; more than 5 → auto-hidden and "Khẩn". More than 5 false reports → reporting
  locked 7 days. Removed content is kept 30 days (`removed_keep_days`), then purged. No appeals (user decision: the
  "Khiếu nại" menu entry is gone and V35 dropped the unused `appeals` table).
- Posts, questions, comments and answers of LOCKED or DELETED accounts are hidden everywhere Members and Guests read
  content (feed, search, statistics, featured, detail → 404 MSG19, Hỏi-Đáp, "Đã lưu", Home, scam warnings); nothing is
  deleted, and an unlocked account's content shows again. One SQL rule for every read: `feature/blog/ActiveAuthors`.
  A hidden comment with visible replies stays as an empty placeholder; a hidden best answer no longer makes the
  question solved; acting on hidden content answers 404. `comment_count` counts only comments of active accounts:
  `AuthorStatusSync` recounts the posts the account commented on when an Admin locks/unlocks it or the user deletes it
  (post rows locked before the users row, same order as comment actions); "Bài nổi bật" is computed when read, so it
  follows at once.
  Home leaves out their reviews too (guest numbers and "Hữu ích" quotes, member "Review mới"; `ActiveAuthors.of("r")`),
  and so do the event pages (reviews, ratings, album) and the Map (place reviews, pin and detail figures, liking or
  reporting them → 404, scam "!" posts; `MapRepository`).
- New accounts (< 7 days): per day max 3 posts/reviews, 2 pins, 1 video. Every account: 5 posts and questions a Japan
  day and never the same one again (see Write Post).
- Places: OpenStreetMap places store their `osm_id`, names, address and coordinates (ODbL allows it; credit
  "© OpenStreetMap contributors"); places saved from Google Maps before keep their `google_place_id` (no address or
  coordinates); user pins need Moderator approval, except when the Moderators' "Duyệt ghim tự động" lets them through (on, ≥ 100 points, 3 a day by default); same name within 200 m
  → warning. Moderator removes places softly (with reason, restorable) and merges duplicates (final, no undo).
  "Báo cáo địa điểm" with a required reason: 5 "Đã đóng cửa" reports → Moderator queue (only the Moderator sets the
  closed label); one "Sai thông tin" report → Moderator queue at once; the reporters are told the decision.
- One review per user per place, and per year of an event. Review text ≤ 2,000 chars, ≤ 5 photos
  (≤ 20 MB each), video ≤ 30 s.
- Featured posts are automatic: top 3 of the week/month by likes + 2 × comments by others + rank bonus, min score 10,
  one post per author. No manual featuring. The number (1–3) and the minimum are the Admin settings
  `featured_top_n` / `featured_min_score`, also used by the member Home. Computed when read (`FeaturedPostService`,
  nothing stored since V35).

## Auth (feature/auth, common/security)
- Session-based Spring Security (cookie JSESSIONID). Read the signed-in user with
  `@AuthenticationPrincipal AppUserPrincipal me`. `GET /api/**` is public; other `/api/**` calls need login.
- Every request of a signed-in user re-reads `users.role` and `users.status` (`common/security/SessionUserRefreshFilter`,
  right after the security context is loaded; /assets, /components, /media and the favicon are skipped): LOCKED, DELETED
  or a missing row ends the session and the request goes on as a guest (API 401, pages to /login); a changed role is put
  into the session at once (new authority and `homePath`, no new sign-in). `User` has `@DynamicUpdate`, so a JPA flush
  (e.g. last_login_at at a Google login) never writes back a role or status that an Admin changed with SQL meanwhile.
- Password login (`AuthService`): the account is read first, BCrypt runs outside any transaction, and the outcome is
  written with single UPDATE statements (`UserRepository.countFailedLogin` / `lockAfterFailedLogins` / `recordLogin`), so
  wrong passwords sent together are all counted. Wrong passwords during a lock are not counted. An Admin-LOCKED account
  is counted like any other and hears "Tài khoản này đã bị khóa…" only with its right password; a DELETED one answers
  like an unknown email; an account without a password gets the Google/Facebook hint.
- CSRF is on: frontend code must call the API through `assets/js/api/client.js`, which sends the
  `X-XSRF-TOKEN` header. A non-GET call is sent once more with a fresh token only when the 403 is Spring Security's own
  (CSRF rejection: Spring's error body, no `success`); a 403 of the application (MSG18, reporting locked) is never resent.
  `SessionSignIn` clears the `XSRF-TOKEN` cookie at every sign-in (as Spring's own login does), so a token from before
  is worthless; the page gets the new one through that resend. A lost connection becomes an `ApiError` (status 0,
  "Không kết nối được máy chủ…") that pages show like any other error.
- Links and redirects that send a guest to sign in use `loginUrl()` (`lib/ui.js`): `/login?next=<this page>` (the
  header button reads the address when pressed; "Viết bài" / "Đặt câu hỏi" go on to the form). `login.js` follows `next`
  after signing in, and when already signed in, only for role USER and only for a path of this site (starts with one
  "/", no "://", backslash, space or control character, same origin, not /login, /register or /complete-signup); staff
  and anything else go to `homePath`. Google/Facebook sign-in does not carry `next`. The Member pages Spring Security
  guards (`/profile`, `/saved`, `/for-you`, `/notifications`, `/messages`, `/messages/**`) send a guest to `/login?next=<that page
  and query>` too (`SecurityConfig.loginThenBack`, GET only; staff pages stay plain `/login`), so a chat notification
  tapped after the session ended lands on the conversation. Sessions last 14 days without activity and the cookie
  survives closing the browser (`server.servlet.session.timeout` / `cookie.max-age`, env `SESSION_TIMEOUT`, "cần chốt").
- Login and sign-up forms are `method="post"` and their scripts attach the submit handlers before any `await`
  (`currentUser().catch(() => null)`), so an early Enter never puts the email or password in the URL.
- `/login` and `/register` show only the Google button (user decision 30/11/2026): the Facebook button stays in
  `login.html` and `register.html` with `hidden` (remove it to show the button again; `.social-row` gives each shown
  button an equal column). The server's Facebook sign-in and the mobile app keep Facebook.
- The left panel of the sign-in pages is sakura pink `#F08DAE` (`--sakura`, text in the plum inks `--sakura-ink*` of
  tokens.css, theme colour too). `/login` shows five Japan photos as slides (`components/auth-slides.js`, user decision
  11/21): Fuji and cherry blossoms, mazesoba, Tokyo Tower, Fushimi Inari, Nagaoka fireworks, each with a feature line
  (Bản đồ, Hỏi-Đáp, Cẩm nang, Sự kiện). Photos from Wikimedia Commons in `assets/img/auth/` (640/960/1200 px, CC BY,
  CC BY-SA, CC0): every slide keeps its credit link (author + licence), required by the licences. Tabbed carousel:
  6.5 s a slide (the bar's fill animation is the timer), pause button, arrow keys on the bars, swipe on phones, waits
  while hovered, stops once the keyboard enters; reduced motion keeps the rotation as a plain fade (no zoom, no
  petals). Photos 2–5 load only when next (`data-src`). Phones: a short photo strip with the headline over it.
- Email sign-up: send-code → verify-code (returns a one-time ticket) → complete (name, password, 18+, terms).
  "complete" sent twice with one ticket (or meeting the email's unique key) answers 409 "Email này đã được đăng ký.
  Hãy đăng nhập." to the second. Without `spring.mail.host` the code is printed in the server console.
  Codes and tickets are `user_tokens` rows with `email` set and `user_id` NULL, purpose REGISTER (V37: `attempts`,
  `verified_at`, `ticket_hash`, `ticket_expires_at`; `ck_tokens_owner`); the accepted documents are `users.consents`
  (JSON `[{documentId, acceptedAt}]`, UTC, `ck_users_consents`).
  Google/Facebook login turns on only when their client ids are set in `application-local.properties` (see the
  `.example` file); the provider links are `users.google_id` / `users.facebook_id` (V37, unique, one of each per
  account: `User.linkProvider` keeps the first), read by `SocialLoginService.findOrLink`; for a LOCKED or DELETED
  account `findOrLink` writes nothing (no login time, no
  new link) and the handler sends it to `/login?error=account_locked`. A social "complete" that meets another new
  account at the email's (or the provider id's) unique key answers 409 "Email này đã được đăng ký. Hãy đăng nhập.".
- Google/Facebook on a server (`https://senpaioi.com`, behind Cloudflare; the server uses the same Google client and
  Facebook app as development): the `redirect_uri` is `app.public-url` (env `APP_PUBLIC_URL`) +
  `/login/oauth2/code/google|facebook` when that is a real address (`feature/auth/SocialRedirectUri`; localhost or
  unset → built from the request as before), and must be registered exactly so at Google ("Authorized redirect URIs")
  and Facebook ("Valid OAuth Redirect URIs"); real users also need the Google app "In production" and the Facebook app
  "Live" (privacy policy `/terms?doc=privacy`, data deletion instructions `/data-deletion`, a static page). At start
  `SocialLoginReport` logs which providers are on and the URIs to register (WARN when off or no public address);
  `SocialLoginFailureHandler` logs every failure (provider, error code, the provider's description; never a code or
  token) and sends `/login?error=social`, or `social_cancelled` when the person pressed cancel (`access_denied`).
  Google refuses sign-in in app browsers (Zalo, Facebook, Messenger… and any Android WebView: "403
  disallowed_useragent"; `lib/device.js googleSignInBlocked`): there the Google button points to a note under the
  buttons ("Mở bằng Chrome" intent link on Android, "Sao chép liên kết"), `auth-ui.js inAppNote`. Test:
  `SocialLoginOAuthFlowTest` (whole flow against a fake Google/Facebook on a local port), `SocialRedirectUriTest`.
- Google/Facebook in the mobile app (contract: `design/SOCIAL_LOGIN.md` of the app repo; no change at Google/Facebook):
  the app opens `/oauth2/authorization/{id}?app_challenge=<PKCE S256 challenge, 43 chars base64url>` in a Chrome
  Custom Tab, the website's flow with the same redirect_uri (a malformed challenge → 404, never the website's flow).
  `feature/auth/AppSocialLogin` keeps the challenge in the saved authorization request; on the callback the browser
  keeps the sign-in it had (a member signed in to the website there stays so), gets no pending sign-up, nothing is read
  or written in the database, and goes to `app.mobile.social-callback` (default `senpaioi://auth`, never from the
  request) `?code=` or `?error=social_no_email|social_cancelled|social`. Codes (`SocialAppCodes`): 32 random bytes, in
  memory, 5 minutes, one use, at most 5000 waiting. `POST /api/auth/social/app/exchange {code, verifier}` (the app's
  session and CSRF) takes the code out first (a wrong verifier burns it), checks S256, then `findOrLink`: SIGNED_IN (app
  session signed in), SIGNUP_REQUIRED (`pending` in the app's session for `/social/complete`, nobody signed in), 403
  locked/deleted, 400 "…đã hết hạn…" otherwise. Test: `SocialAppLoginFlowTest`, `SocialAppCodesTest`, `AppSocialLoginTest`.
- Sign-up limits (`RegistrationService`, `AuthRules`; "cần chốt" ones marked there): per mailbox one code per
  `email_code_resend_seconds` and 10 in 24 h (`AuthRules.mailbox`: "+tag" dropped for every domain, dots too for
  gmail.com/googlemail.com; only for counting, the account keeps the email as typed), 5 codes an hour per client address
  (`request.getRemoteAddr()`, in memory; behind a reverse proxy the server must pass the visitor's address, e.g.
  `server.forward-headers-strategy`), 300 codes in 24 h for the whole site (below the Gmail quota). The checks and the
  row run in a short transaction (one at a time); the limits and `EmailCodeCleanup` see only `user_tokens` rows with an
  email (reset links count toward no limit); the email is sent after commit; a failed email deletes its row again
  (counts toward no limit, the code sent before stays valid) and the error goes to the user as before. verify-code locks
  the code row (`FOR UPDATE`), so parallel guesses are all counted. `email_code_minutes`, `email_code_attempts`,
  `email_code_resend_seconds`, `register_ticket_minutes`, `password_min_length` are read on every request;
  `password_min_length` is checked in `RegistrationService.complete` (the page gets it with the verify-code answer) with
  BCrypt's 72-byte limit. Display names are stripped (Unicode spaces too) before validation. SMTP waits at most 5 s
  (`spring.mail.properties.mail.smtp.*timeout`).
- Passwords (UC-U05 / UC-U06, `feature/auth/PasswordService`, `PasswordController`, `PasswordMail`):
  "Quên mật khẩu?" on /login → `/forgot-password` (the typed email is carried in sessionStorage, never in the address)
  → `POST /api/auth/password/forgot` `{email}` always answers the same message (also as `data`); only for an ACTIVE
  account, at most 1 link a minute and 5 a day, a new link cancels the older ones; the link is a `user_tokens` row
  (RESET_PASSWORD, SHA-256 of the token, `reset_token_minutes` 30) and the email goes out on a background thread
  (`@Async`, so the answer time says nothing). The link is `app.public-url` (env `APP_PUBLIC_URL`, never the Host
  header) + `/reset-password?token=`; the page takes the token out of the address, has `referrer` no-referrer, checks it
  (`POST /api/auth/password/check` → masked email) and sends `POST /api/auth/password/reset` `{token, password,
  confirmPassword}`: 8 (`password_min_length`)–72 characters / 72 bytes, letters and digits, both equal (all problems
  in `fields`); sets the hash, clears the login lock, confirms the email, uses up every link, signs every device out,
  then /login?reset=1. "Đổi mật khẩu" / "Tạo mật khẩu" (account without a password) on Tôi → `PUT /api/me/password`
  `{currentPassword, password, confirmPassword}`: the current one through `AuthService.checkCurrentPassword` (counted
  like a login, 400 on `currentPassword`, 423 when locked), new ≠ current; the session gets a new id, the other devices
  are signed out (`common/security/UserSessions`: sessions per user in memory, filled by `SessionSignIn`, emptied by the
  session listener) and the owner gets an email. Reset and change both close the account's live streams
  (`LiveEvents.close`; this device reconnects under its new session id). **The local profile may have a real SMTP server: a manual test of
  these flows sends real emails** (the seed addresses belong to strangers).
- "Xóa tài khoản" (`ProfileService.deleteAccount`) also deletes the chosen "Chủ đề quan tâm", turns the user's
  APPROVED tag requests into REVOKED (`revoked_at`) and closes pending ones (REJECTED,
  "Tài khoản đã xóa") in one statement, discards every tag proof photo and sets `users.points` to 0, in the same
  transaction (READ
  COMMITTED like an Admin's lock, so the comment recount locks only the posts it changes). That statement also clears
  area, stage and `google_id` / `facebook_id` (the person can sign up again with the same Google account): an area
  saved after the entity was read would otherwise stay (`@DynamicUpdate`). The users row is locked after the posts
  (AuthorStatusSync) and the admin guard, and before chat keys, tag proof photos, tag requests and push subscriptions.

## Roles, homepage, profile
- Page addresses have no ".html" (`common/web/CleanUrls`): `/login`, `/register`, `/forgot-password`, `/reset-password`, `/terms`, `/data-deletion`, `/profile`, `/saved`, `/notifications`, `/reviews`, `/for-you`,
  `/search`, `/messages`, `/messages/{id}`, `/users/{id}`,
  `/blog`, `/blog/new`, `/blog/{id}`, `/blog/{id}/edit`, `/qa`, `/qa/ask`, `/qa/{id}`, `/qa/{id}/edit`, `/coming-soon`,
  `/events`, `/events/{id}`, `/events/{id}/review`, `/moderator`, `/moderator/events`, `/moderator/pins`, `/moderator/closed`, `/moderator/places`, `/moderator/merge`, `/moderator/tags`, `/moderator/reports`, `/moderator/topics`, `/moderator/knowledge`, `/tag-request`, `/assistant`, `/work`, `/emergency`, `/admin`, `/admin/users`, `/admin/system-config`, `/admin/activity-log`, `/admin/emergency`… forward to the files in
  `static/pages/`; old `/pages/*.html` links (`?id=` included) answer 301 to them. Links in pages and JS use the clean
  addresses; a new page gets its entry in `CleanUrls.PAGES`.
- Each role lands on `Role.homePath()`: USER `/`, MODERATOR `/moderator`, ACADEMIC_MANAGER
  `/academic`, ADMIN `/admin` (sample dashboards). SecurityConfig enforces it: guests go to
  login, a wrong role is redirected to its own home; `/api/moderator|academic|admin/**` need the role,
  `/api/me/**` needs login.
- Every role keeps to its own screens (user decision 27/11/2026; `common/security/PageAccess`, used by SecurityConfig;
  each list holds the clean address and its `/pages/…html` file, since forwards are checked again): Admin only
  `/admin/**`, Moderator only `/moderator/**`, Biên tập viên only `/academic/**`, each with its own "Tài khoản"
  (`/admin/account`, `/moderator/account`, `/academic/account`: `pages/<role>/account.html` + `pages/staff-account.js`:
  name, email, role, sign-in methods, "Đổi/Tạo mật khẩu" (`components/password-card.js`, shared with Tôi), "Đăng xuất",
  "Xóa tài khoản"). Members only (`MEMBER_ONLY`): `/profile`, `/saved`, `/for-you`, `/notifications`, `/messages/**`,
  `/tag-request`, `/blog/new`, `/qa/ask`, `/blog|qa/{id}/edit`, `/events/{id}/review`, `/assistant`, `/work` (a guest signs
  in and comes back with `next`). The rest of the site (Home, Map, Blog, Hỏi-Đáp, Sự kiện, Cẩm nang, Nhật ngữ, Tìm kiếm, `/reviews`,
  `/users/{id}`, `/coming-soon`…) is for guests and Members (`GUEST_OR_MEMBER`); a staff account there goes to its own
  home (and `mountSiteHeader` does the same in the browser). Open to everyone (`SHARED`): sign-in, sign-up, password
  and legal pages, static files, `/media` (checked per file), "Khẩn cấp" `/emergency`. Staff pages never link to the member site (no "Trang người
  dùng", the logo opens the role's home; Moderator pages show an author's or event's name without a link). APIs of
  Member features (`MEMBER_API`: `/api/me/home|for-you|saved|points|interests|feed-preferences|guides|quests|
  tag-requests|chats|assistant|work/**`, `PUT /api/me/profile`; `/api/me/coins` is gone since K2: 404) need role USER; a role refused by an API rule gets 403 MSG18 as an
  `ApiResponse` (`success:false`, final for client.js), while a CSRF rejection keeps Spring's own body (the page fetches
  a new token and sends once more). `/api/me/profile` (GET), `/api/me/password`, `/api/me/notifications`, `/api/me/live`
  and `DELETE /api/me` stay open to every signed-in role. Test: `PageAccessFlowTest` (every role × every page).
- Admin account management (`feature/admin/AdminUserService`, `/api/admin/users/{id}/role|status`): an Admin never
  changes their own role or status; status takes only ACTIVE or LOCKED (DELETED comes only from the user's own "Xóa tài
  khoản"); a DELETED account's role and status cannot be changed (the page hides those buttons).
  `feature/user/ActiveAdminGuard` keeps at least one ACTIVE Admin (count of the other active Admins FOR UPDATE): the last
  one cannot delete their account (`DELETE /api/me`), be moved to another role or be locked (400 "Hệ thống cần ít nhất
  một quản trị viên đang hoạt động."). Other staff may delete their own account.
- Admin pages put API data into HTML only through `esc()` from `lib/ui.js` (`ic()` escapes its icon name too); a row's
  JSON goes into a double-quoted attribute as `data-x="${esc(JSON.stringify(row))}"`. They live at `/admin`,
  `/admin/users`, `/admin/system-config`, `/admin/activity-log` (ADMIN only, old `/pages/admin/*.html` answer 301);
  `assets/js/api/admin-client.js` sends the page to `/login` on a 401.
- Moderator limit (`AdminUserService`): every role or status change first locks the `max_moderators` row of
  `system_settings` (`FOR UPDATE`, READ COMMITTED), so changes run one at a time; promoting to MODERATOR and unlocking a
  MODERATOR are refused when the ACTIVE Moderators already reach the limit (value kept within 1–3). Lock order:
  system_settings → posts (AuthorStatusSync) → users. The dashboard counts no DELETED account and only ACTIVE
  Moderators. Missing user → 404. Lock/unlock reason kept to 500 characters. "Xóa tài khoản" does not wait for that
  lock, so the role/status UPDATE only applies while the row is still as read (not DELETED, same status); otherwise
  400 "Tài khoản này đã bị xóa…".
- Settings (`AdminConfigService.SETTING_METADATA`): only "wired" settings (read by the code) can be changed, each to a
  whole number in its range ("cần chốt" ranges in that table; ASCII digits only, stored as "7" not "007"); the others
  answer 400 "Cài đặt này chưa được áp dụng trong hệ thống." and show "Chưa áp dụng" on the page. A new setting the code
  reads needs its row there (label, range). Banned keywords need 3 letters/digits after `VietnameseText.squash` (2 when
  they contain Han/Hiragana/Katakana, e.g. 詐欺) and may not equal an existing one by
  `VietnameseText.squashKeepingMarks` (spaces and signs dropped, accents kept: "vay-nóng" = "vay nóng" ≠ "vậy nóng").
  The column is UNIQUE under utf8mb4_0900_ai_ci (accents ignored), so MySQL still cannot store "vậy nóng" or
  "vay nong" next to "vay nóng"; they are refused as duplicates before the INSERT.
- Activity log (`ActivityLogService.recordLog` takes maps, written as JSON by Jackson; description cut to 1000).
  Every staff action has its row; since 26/12/2026 also the guides (GUIDE_CREATED / UPDATED / DELETED, target GUIDE), the
  FAQ (FAQ_CREATED / UPDATED / SHOWN / HIDDEN, target FAQ; FAQ_SUGGESTION_SKIPPED, target QUESTION) and staff sign-ins
  (`SIGN_IN`, target USER = themselves, `{method}` PASSWORD / GOOGLE / FACEBOOK, written by `SessionSignIn` for every role
  but USER: a Member's sign-in is not logged, "cần chốt" against SRS GBR-12). A save that changes nothing leaves no row;
  rows name titles and what changed, never the text of a guide, answer, comment, review or message; report rows name the
  kind, title and writer. `getRecentLogs` / `getRecentLogsForUser` leave SIGN_IN out. The names of action codes, targets
  and roles and both filters of the log page are in `assets/js/lib/admin-log-view.js`: a new code or target needs its row
  there (`admin-log-view.test.mjs` reads the codes from the Java files and fails without it); `newestOnly` draws only the
  answer to the newest choice of filters. `showModal` of `admin-layout.js` closes on Escape (not while its write runs) and
  gives the focus back to the button that opened it.
  Pages ordered by created_at, id. Every day 03:30 Japan time `purgeOldLogs` deletes rows older than `log_keep_days`
  (30–3650) **except target PLACE** (the place history, kept for good, see "Moderator place pages") and
  `feature/auth/EmailCodeCleanup` deletes sign-up codes (`user_tokens` rows with an email) older than 7 days that are
  used, replaced or expired (a still valid code or ticket stays). Place events are written by
  `ActivityLogService.recordPlaceEvent`; Members' place events are logged too (role USER). `GET
  /api/admin/logs?role=STAFF|ADMIN|MODERATOR|ACADEMIC_MANAGER|USER` (STAFF = role NULL or not USER; an unknown value
  filters nothing): the log page has "Lọc theo người làm" and opens on "Mọi người làm"; the dashboard's "Hoạt động gần
  đây" shows staff and system rows only.
- `feature/home` reads other features' tables (places, reviews, events, blogs, guide, phrases) with plain SQL
  and never writes them, so it does not clash with the entities teammates will create.
- App pages use `assets/css/tokens.css` + `site.css` and `components/site-header.js` (top nav on desktop,
  bottom tab bar on phones). Links to features not built yet go to `/coming-soon?f=<feature>`.
  - Navigation (`TABS` in site-header.js: key, label, icon, href, on the phone tab bar, desktop priority): desktop
    shows the 8 links (Hỏi-Đáp after Blog, then Cẩm nang; "Sổ làm thêm" last with the lowest priority, so it is the
    first to move into "Thêm"; FAQ is a tab of Hỏi-Đáp, no link of its own);
    the red "Khẩn cấp" button (`emergencyButton`, `/emergency`) sits before the account buttons for guests and Members;
    "Trợ lý Senpai" is not a link of the bar (user decision 10/12/2026) but a round button in the bottom right corner
    (`assistantButton`, `.assistant-fab` in site.css: a brand-coloured circle, 60 px / 54 px on phones, the robot icon
    with a small "AI" badge; "Hỏi Trợ lý Senpai" shows as a bubble on its left on hover and keyboard focus; on phones
    just above the tab bar and hidden while a text field has the focus), for guests and Members, left
    out on `/assistant`, `/messages`, `/map` and `/emergency` (`NO_ASSISTANT_BUTTON`); the page gets room below its last
    line (`body.has-assistant-fab`). The links that do not fit beside the account buttons move into a
    "Thêm" menu, lowest priority first (Nhật ngữ, Cẩm nang, Sự kiện…; `fitNav`, again on resize and once fonts load), and
    "Thêm" is marked when the page shown is in it. Phones (≤ 860 px) get 5 equal tabs: Trang chủ, Bản đồ, Blog,
    Hỏi-Đáp, "Thêm"; "Thêm" opens a bottom sheet (`<dialog id="more-sheet">`) with "Tôi" (or sign in / sign up), the
    other features, then "Đã lưu", "Tin nhắn", "Thông báo". A new feature gets its `TABS` row.
  - Layout rules learnt from the review: a grid that holds content (`.page`, `.desk-main`, `.desk`, the Map tools) uses
    `minmax(0, 1fr)` columns, so a wide table scrolls inside its own wrapper instead of widening the whole page; check a
    new or changed page at 320, 375, 768, 1024 and 1440 px: no sideways scroll of the page itself. `addSkipLink` (site-header.js, also
    called by the staff shells) puts "Bỏ qua, đến nội dung chính" first in the Tab order. Every page head has the
    favicon (`/assets/img/icon.svg`) and theme colour; the public pages have a description.
  - Staff shells (`staff-desk.js`, `admin-layout.js`): header class `staff-top`, below 480 px only the flower of the
    logo, which opens the role's home; the name button opens the role's "Tài khoản"; on phones the side menu is one row that scrolls sideways and starts with the current module in view
    (`showCurrentModule`). Rank badges next to names are `badge rank`; the rank cards on Tôi are `.ranks .rank`.
- Personalized feed = the member Home, which leads with it: `GET /api/me/home` returns `forYou` ("Dành cho bạn", up to
  5 published POST blogs by others; posts the user already liked, saved or commented on only fill the list; then last
  30 days first, older ones fill; then linked to a place in the user's area ("Gần khu vực của bạn"), then in its
  prefecture ("Cùng tỉnh với bạn"), then a topic the user chose ("Chủ đề bạn quan tâm"), then a topic that suits the
  user's stage (`HomeService.STAGE_TOPICS`, by topic name), then a topic learnt from what the user did (same label),
  then likes + 2 × comments, then newest), `interests` (the chosen topics in the Blog's topic order, then up to 3
  learnt from the last 90 days: like 1, save 2, published comment 2 once per post, own published post or question 3;
  at least 2 points; never a chosen one) and `chosenInterests`; "Khác" and inactive topics are never chosen nor learnt
  ("cần chốt" constants in `InterestService`). Each post carries `reasons` (`code` AREA / PREFECTURE / STAGE / INTEREST,
  `label`, `detail` = the linked place or the matching topic; one INTEREST at most, the chosen topic before the learnt
  one, listed before STAGE when chosen), `reason` = the first label and `engaged` (already liked, saved or commented
  on), plus what the Blog's cards show (additive, read with `BlogFeedRepository`'s helpers): `author` (id, avatar,
  tags), `topics`, `places`, `media` (passed the scan, post order), `liked` and `saved`. Feed preferences = the user's area + stage (`PUT /api/me/profile`) and "Chủ đề quan tâm" (below). The Home's
  "Điều chỉnh" saves all three with one `PUT /api/me/feed-preferences` `{areaId, stage, topicIds}` (`topicIds` null =
  topics unchanged; `ProfileService.updateFeedPreferences`): one transaction, users row locked first, so they are saved
  together or not at all; its answer `{areaId, areaName, stage, topicIds}` reads nothing of "Tôi", so a table of another
  feature missing on the shared database (V22, the saved phrases, on 11/13) no longer undoes the save. Test:
  `FeedPreferencesFlowTest`.
  Page (`home.js renderMember`, styles `assets/css/home.css`, classes `mh-*`; redesigned 26/11/2026, user approved):
  two columns from 960 px (main column + 360 px side column, 320 px below 1100 px), one column below, side cards after
  the feed. Main column: card with avatar, greeting (the area name never broken), "Giai đoạn" and points · rank (→
  `/profile#points`), the search box "Tìm trên Senpai ơi" (→ `/search`, see "Tìm kiếm" below) and shortcuts "Viết bài"
  `/blog/new`, "Đặt câu hỏi" `/qa/ask`, "Viết review" `/map`, "Đã lưu" `/saved`; then "Dành cho bạn": "Xem tất cả" →
  `/for-you` (which has the search; no magnifier on the Home), "Dựa trên" chips for area, stage and interests (one row
  that scrolls sideways ≤ 640 px, "Điều chỉnh" then icon only), "Điều chỉnh" opens the area/stage/topics form in place
  (with `interestNote`) and the feed is redrawn after "Lưu", the posts as the Blog's Facebook-like cards (user decision
  25/11/2026: `feedCard` of `lib/feed-card.js`, why it was chosen in one quiet line above the author =
  `lib/feed-posts.js reasonLine`: the first reason in full, the others as "+N" written out on hover and for screen
  readers; /for-you keeps every reason as chips; topics link to `/blog?topics=`, "Thích" / viewer / "Chia sẻ" work in
  place; the Home loads blog.css for them; phones ≤ 560 px: cards edge to edge and only the first 3), then "Xem thêm
  bài viết dành cho bạn". Side column: "Cẩm nang của bạn" (progress of the stage, "Việc tiếp theo", the other
  `stageGuides`, see "Cẩm nang progress" below), "Câu tiếng Nhật hôm nay", "Review mới quanh …", "Sự kiện 2 tuần tới"
  (one line + "Lịch sự kiện" when there is none), "Bài nổi bật" when there is one, then the terms links. Each side card
  is drawn through `safely` (a card that cannot be drawn is left out), like "Dành cho bạn". Post pieces shared with
  `/for-you`: `lib/feed-posts.js`.
- "Chủ đề quan tâm" (`feature/home`: `InterestService`, `InterestController`; INTEREST rows of `interactions` with
  `topic_id` = a BLOG_TOPIC row of `catalog_items`, V42; V21 `user_interest_topics` before): `GET
  /api/me/interests` → `{max, topics[{id, name, chosen, learnt}]}` (every active topic but "Khác", Blog order; `learnt`
  = a suggestion, never also chosen), `PUT /api/me/interests` `{topicIds}` = the whole new choice (empty clears; at most
  `CHOSEN_MAX` 5 different topics, repeats count once; else 400 "Bạn chọn được tối đa 5 chủ đề.", a topic not offered
  400 "Có chủ đề không còn để chọn…", no list 400 "Danh sách chủ đề không hợp lệ."). Members only (role USER, ACTIVE;
  staff MSG18); the users row is locked FOR UPDATE first (READ COMMITTED), so two saves run one after the other; topics
  kept keep their `created_at`. A topic switched off later is ignored on read and dropped at the next save. UI:
  `components/interest-picker.js` (toggle buttons `.topic-pick` in site.css, at most 5, a "gợi ý" mark on learnt ones),
  card "Chủ đề quan tâm" on Tôi (`#interests`, Members only, own "Lưu"; an unsaved choice survives the page redraw after
  "Lưu" of area and stage) and in the Home's "Điều chỉnh" form (saved with area and stage in one request, see above).
  "Dựa trên" chips
  (`lib/feed-posts.js interestChips`): chosen ones first (icon `interests`), learnt ones after (`history`, `.learnt`).
  "Xóa tài khoản" deletes the rows. Tests: `InterestFlowTest`, `HomeFeedFlowTest`, `src/test/js/feed-posts.test.mjs`.
  Not done: choosing topics while signing up.
- "Xem tất cả" = page `/for-you` (`pages/for-you.html`, `for-you.js`, `for-you.css`; guarded like `/saved`):
  `GET /api/me/for-you?scope=&page=&q=` (`HomeService.forYouPage`, same ranking SQL as the Home card, so it starts with
  the Home's 5 and goes on with every published post by others; 10 a page, pages kept within 0–199): `scope` ALL, NEAR
  (area or prefecture), STAGE, INTEREST keeps only the posts with that reason, each scope offered only when the member
  has an area / a stage / an interest, chosen or learnt (else ALL), each with its count; answer also has `q`,
  `areaName`, `stage`, `interests`, `chosenInterests`. `q` ("Tìm trong bài dành cho bạn", ≤ 100 characters else 400) keeps the posts whose title, content or
  approved linked place name holds it (the Blog's rule: folded text, `utf8mb4_0900_ai_ci`, LIKE signs escaped), order,
  reasons and scope counts unchanged, counted over the posts found; blank = no search; the Home card never searches.
  The page: search box first (typing asks after 350 ms, Enter at once; the text marked in titles and excerpts with
  `lib/search-text.js`; nothing found → "Tìm … trên toàn Senpai ơi" `/search?q=` or "xóa từ khóa"; `#search` focuses
  it), "Dựa trên" chips with "Điều chỉnh" → `/profile#area` (the "Khu vực và giai đoạn" card, "Chủ đề quan tâm" right
  under it), scope buttons and text in
  the address (`?scope=&q=`), "Xem thêm bài viết", a heading above the first `engaged` post, ids already on screen never
  drawn twice (likes may move the ranking between two pages). The posts are the same cards as the Home's (searched text
  marked in title and excerpt), edge to edge on phones.
- "Tìm kiếm" (the prototype's "Tìm kiếm chung"; `feature/search`: `SearchController`, `SearchService`,
  `SearchRepository`, `SearchDtos`; page `/search?q=`, `pages/search.html`, `search.js`, `search.css`; public). The Home
  (guest hero and member, under the greeting) has a plain GET form to it (an empty box is not sent). `GET /api/search?q=`
  searches every part at once, each by its own feature so it shows exactly what that part's page shows for the same text
  and hides what it hides: posts `BlogFeedService` (an author also finds their own PROCESSING post), questions
  `QaService`, guides `GuideService.browse` (published), events `EventService.list` (now and coming first, soonest
  first, then past, latest first), phrases `PhraseService.list`, FAQ `FaqService.list` (published), places
  `SearchRepository` (ACTIVE Senpai ơi places by name vi/ja/en or address, or category at a word start as the Map;
  names starting with the text first; review count and average of active accounts; no OpenStreetMap call). Each part
  `{total, items}` with its first 5 (`SECTION_SIZE`); `tooShort` when the text has under 2 letters/digits
  (`VietnameseText.squash`) and no Han/kana (nothing searched); ≤ 100 characters else 400. Guides, events, phrases and
  FAQ put the text through `VietnameseText.searchText` (NFC, any run of spaces = one) and match with `utf8mb4_0900_ai_ci`
  LIKE, never `LOCATE` (it only finds pieces of the same byte length, so text without accents found no guide); FAQ answers
  are matched row by row (a `GROUP_CONCAT` is cut at 1,024 bytes). Test cases `docs/search/test-case-tim-kiem.docx`. The page: live search
  (300 ms, Enter at once, `?q=` in the address and the title), chips jumping to each part, the text marked, "Xem tất cả"
  → `/blog?q=`, `/qa?q=`, `/guides?q=`, `/events?q=`, `/phrases?q=`, `/qa?tab=faq&q=`, places "Tìm … trên Bản đồ"
  `/map?q=` (with OSM); items open `/map?place=`, `/blog/{id}`, `/qa/{id}`, `/guides/{id}`, `/events/{id}`,
  `/phrases?q=<japanese>` (with "Nghe"), `/qa?tab=faq&id=`; Members also get "Chỉ tìm trong bài dành cho bạn"
  (`/for-you?q=`); empty box → ideas ("Thẻ cư trú", "Ngân hàng"…); nothing found → tips, `/map?q=`, "Đặt câu hỏi"
  (guests via sign-in). Tests: `SearchFlowTest`, `HomeFeedFlowTest` (search), `src/test/js/search-text.test.mjs`.
  Not done: a search button in the header of every page (the prototype has one).
- "Review mới quanh …" (Home card): 3 reviews by others, the user's area first, then its prefecture, then the rest,
  newest first in each; each `ReviewItem` has `placeId` (opens `/map?place={id}`, as does the place of "Việc tiếp theo"
  through `GuideNext.placeId`), `placeArea` and `near` (AREA / PREFECTURE / null). The title says "quanh <khu vực>" only
  when one review is in the area ("ở <tỉnh>" for the prefecture, else "Review mới" and a line saying so). "Tất cả" opens
  page `/reviews` (`pages/reviews.html`, `reviews.js`, `reviews.css`; `HomeReviewService`, `GET /api/home/reviews?scope=
  &page=`, public): every review the card draws from (`HomeReviewService.SHOWN`: published place reviews of ACTIVE
  places by active accounts, not the viewer's own), newest first, 10 a page ("Xem thêm review", pages kept within
  0–199), in scope AREA ("Quanh …"), PREFECTURE ("Cả tỉnh …") or ALL ("Tất cả") with each scope's count; guests and
  members without an area get ALL only (with a hint), and without `scope` the page opens on the first scope holding
  reviews. Each review: place (category, area, "Đã đóng cửa"), stars, "Gần bạn" / "Cùng tỉnh", "Hữu ích" (> 10 likes),
  excerpt (240), first photo that passed the scan + count, author with tags, "Xem trên bản đồ".
- Living areas (V10, `feature/area`: `AreaService`, `AreaController`, `AreaDtos`): all of Japan, prefecture
  (`prefectures`, 47) → municipality, the 20 designated cities split into wards (`areas`, 1,892 rows: `code` = 6-digit
  official code, `prefecture_code`, `name_ja`/`name_kana`/`name_en`, `lat`/`lng` representative point, `display_name`
  "Arakawa-ku, Tokyo · 東京都荒川区"; no station). Data = Geolonia 住所データ (japanese-addresses-v2 `api/ja.json`, CC BY
  4.0, from デジタル庁 アドレス・ベース・レジストリ). Users and places keep `area_id`; the seven old sample areas moved to
  their Tokyo ward. Public GETs: `/api/areas` (prefectures + `devLocation`), `/api/areas/prefectures/{code}`,
  `/api/areas/search?q=` (romaji, kanji, kana; "-" = space; 12, names starting with it first), `/api/areas/nearest?lat=
  &lng=` (the area the point lies in, see below; outside Japan 400 `NOT_IN_JAPAN`; the user confirms),
  `/api/areas/{id}`. Picker `components/area-picker.js` (Tôi and the Home prompt): prefecture + area selects,
  quick search, "Chọn trên bản đồ" (click, or "Vị trí của tôi" through the browser's permission prompt /
  `app.map.dev-location`); only the area id is saved, the point never is. Label by stage: PRE "Khu vực bạn sắp đến",
  HOME "Khu vực bạn từng sống", else "Khu vực bạn đang sống". Not required: "Dành cho bạn" on the Home keeps a gentle
  prompt ("Mong bạn cho Senpai ơi biết khu vực…") open until area and stage are set or "Để sau" (then "Điều chỉnh"
  opens it; the picker loads only once it is shown). The area of a point = `AreaService.areaIdAt`: the municipality it
  lies in, from the reverse geocoder of 国土地理院 (GSI `LonLatToAddress`, free, no key, only the point is sent;
  `GsiMunicipalities`: `muniCd` 5 digits = `areas.code` without its check digit, wards of designated cities included;
  answers kept a day per point, 2 minutes' rest after a failure, every request counted in `usage_counters`
  (server row `GSI_REVERSE_GEOCODE`)), else (no answer, the sea, a code without an area, `app.areas.gsi.enabled=false` as in every
  test) the area whose representative point is nearest, which is often the neighbour near a border (Toneri,
  Adachi-ku → Soka-shi, Saitama, which kept a post linked there out of "Gần khu vực của bạn" until 11/30, when the 18
  places it had misplaced on the shared database were corrected). It asks a service, so it runs before the
  transaction: OSM places (`PlaceService.resolve` → `NewOsmPlace.areaId`), pins (`PinService.create`), Moderator
  create/update (`PlaceAdminService.areaOf`, used only when the place is moved). Places in Vietnam have none.
- Points (UC-U10): the Tôi card shows the total, the rank badge, progress, ranks with perks and the point rules (with
  the daily quests' points, `questPointRule` at the end of `GET /api/me/profile`). The ranks are a code constant since
  V36 (`feature/user/Ranks`: Người mới 0 points, Người chỉ đường 100 and +5 in the "Bài nổi bật" score, Senpai tin cậy
  300 and +10; the `ranks` table is no longer read); changing a threshold or a name needs a deploy;
  "Lịch sử điểm" = `GET /api/me/points?page=` (`feature/user/PointHistoryService`, 20 a page, newest first: delta, reason
  label, the content's title and a link only while it can still be seen; plain SQL over `point_transactions`). The
  points on the member Home link to `/profile#points`. `PointService.add` keeps `users.points` ≥ 0 (`GREATEST`), the
  history keeps every point taken. Locks of points (28/12/2026, after a deadlock between a new post and the end of an
  earlier post's scan): the member's users row for writing first, then the lines (a line's foreign key only shares that
  row, and MySQL before 8.0.29 cannot turn the shared lock into the other one while somebody waits). Two members →
  `PointService.lockAccounts` (id order) before the first change; a new post, review, pin or event review that is
  published and paid at once locks its author's row after DAY and before its first insert, never while files are
  uploaded. Test: `PointLocksFlowTest`. Sample data sets `users.points` without history lines ("Chưa có lần cộng hoặc trừ
  điểm nào được ghi lại."). Rank badges next to names elsewhere (reviews, posts, comments) are not done yet.
- "Báo cáo nội dung" (UC-M03, UC-M04; `feature/report`: `ReportCaseService`, `ReportCaseRepository`, `ReportCaseController`,
  `ReportCaseDtos`; page `/moderator/reports`, `mod-reports.js`). `GET /api/moderator/reports?tab=URGENT|NORMAL|REMOVED&kind=POST|QA|
  ANSWER|COMMENT|REVIEW|MESSAGE&reason=&page=` (open MODERATOR cases, most reports first, 10 a page, both tab counts), `GET
  …/{id}` (full content, files that passed the scan, reasons counted, reporters with notes and false-report counts; a
  handled case → 409), `POST …/{id}/remove` `{reasonId, note}` and `POST …/{id}/dismiss`. Locks: reported row (post then
  comment; review; conversation) → case → users, as a Member's report; a case handled meanwhile → 409 "Hồ sơ này đã được xử
  lý.". Remove: status REMOVED + `purge_at` (`removed_keep_days`), −20 (`PointService.CONTENT_REMOVED`), author notified with
  the reason (`CONTENT_REMOVED`), reporters thanked (`REPORT_RESOLVED`); a removed post also closes its comments' cases
  without taking points; a message is recalled for both members (`ChatService.removeReported`). Dismiss: HIDDEN → PUBLISHED,
  `reports.is_false`, +1 `false_report_count` per reporter; past `false_report_max` reporting locks `mute_days` days, the
  member is told (`REPORT_MUTED`) and the count restarts. An encrypted message shows only the text the reporter revealed
  (`reports.evidence_plaintext`, V38, checked by its franking tag; a deleted message's evidence is ignored:
  `evidence_message_id` becomes NULL), with the number of files. A future hard delete of chat messages must also run
  `UPDATE reports SET evidence_plaintext = NULL WHERE evidence_message_id IS NULL AND evidence_plaintext IS NOT NULL`. `purgeRemoved` (03:45 Japan time, 200 of
  each a run) deletes expired reviews and posts with their files; a comment with replies stays as an empty placeholder.
  Tab "Đã gỡ" (`tab=REMOVED`, newest removal first, what is still kept; not messages) → `POST …/{id}/restore` "Khôi phục"
  for a removal made by mistake: PUBLISHED again, +20 back (reason CONTENT_RESTORED), author told (`CONTENT_RESTORED`),
  case decision KEEP, reporters not counted as wrong; a recalled message cannot come back (400). `MediaAccess` also shows
  a Moderator the files of removed content until the purge.
  A member whose review was removed cannot write another for that place until the purge (`uq_review_place`).
- Identity tags (UC-U09, UC-M01, UC-M02; `feature/tag`: `TagService`, `TagRepository`, `TagController`, `TagDtos`).
  "Xin tag định danh" on Tôi → page `/tag-request` (`tag-request.js`): `GET /api/me/tag-requests/compose` (active tags
  with description, colour, proof types, `selfieOnly`, `owned`; the waiting request; keep days) and `POST
  /api/me/tag-requests` multipart (part "request" `{tagId, proofTypeId, consent}` + "photo"; USER role; one waiting
  request per user, users row locked; held tags refused; a selfie-only tag takes its single proof type; messages "Hãy
  chọn một tag.", "Hãy chọn loại minh chứng.", "Hãy chọn ảnh minh chứng." / "Hãy chọn ảnh chân dung.", "Bạn cần đồng ý
  cho Kiểm duyệt viên xem ảnh."). The photo is re-encoded (EXIF dropped), stored under `tagproof/`, **never sent to the
  image scanner** (scan_status stays PROCESSING) and never public (`MediaAccess` gives tag proofs to nobody but their
  owner). Moderator page `/moderator/tags` (`mod-tags.js`): `GET /api/moderator/tag-requests?tag=&q=&page=` (PENDING of
  ACTIVE users, oldest first, 10 a page, `daysLeft`), `GET …/{id}`, `GET …/{id}/photo` (bytes only while PENDING,
  `no-store, private`, inline, nosniff; the page blocks the context menu), `POST …/{id}/approve` (the request
  becomes the held tag, notification "Bạn đã được cấp tag X.") and `POST …/{id}/reject` `{reason}` (one of `TagService.REJECT_REASONS`;
  "Yêu cầu tag X bị từ chối: lý do. Bạn có thể gửi lại."). Either way the photo is discarded at once and the action logged
  (target USER). `expireOld` (hourly at :15) closes requests older than `proof_keep_days` (14) as EXPIRED, deletes the
  photo and tells the user. A request handled meanwhile → 409 "Yêu cầu này đã được xử lý.". Since V38 the proof types
  are `tag_types.proof_types` (JSON `[{id, name}]`, ids kept; an id of another tag gets "Hãy chọn loại minh chứng."; until
  `contract/K4.sql` runs, a new proof type goes into both `tag_proof_types` and `proof_types`, as `fk_tagreq_proof` still
  points at the old table) and a held tag is the APPROVED `tag_requests` row (`feature/tag/HeldTags`, at most one per
  member and tag, `uq_tagreq_active`; `user_tags` is no longer read): approve writes `granted_by` and turns an earlier
  grant into REVOKED (`supersedeHeld`), a tag given again after a revoke is a new row. Approve, reject and the expiry job
  lock the member's users row before the request row (`TagService.lockWaiting`), the order of a submission and of
  "Xóa tài khoản".
- Public profile (UC-U07; `feature/user/PublicProfileService`, `PublicProfileController`, `PublicProfileDtos`): page
  `/users/{id}` (`pages/user-profile.html`, `user-profile.js`, `user-profile.css`; `?tab=posts|questions`), opened from a
  name on Blog, Hỏi-Đáp, post detail and Map reviews and from "Xem hồ sơ công khai của tôi" on Tôi. Public GETs:
  `/api/users/{id}` (name, avatar, tags, rank or a staff account's role, join date, numbers of reviews, posts, questions,
  best answers and likes received; `self`, `canMessage`), `/api/users/{id}/reviews|posts|questions?page=` (10 a page,
  newest first, pages kept within 0–199). Never the email, area, stage or exact points. Only what everyone can see counts,
  for the owner too: PUBLISHED content, place reviews of ACTIVE places, event reviews of events not deleted. LOCKED,
  DELETED or missing → 404 "Không tìm thấy người dùng này.". "Nhắn tin" opens `/messages?to={id}` (a guest signs in first
  with that `next`; only towards Members; not for staff viewers); one's own page shows "Chỉnh sửa hồ sơ". "Review mới"
  and `/reviews` (Home) and the event pages show names without a link yet.
- "Đã lưu" (`feature/saved`, read only): `GET /api/me/saved` (USER role) lists saved ACTIVE places (a merged place
  shows the place it was merged into), PUBLISHED posts and questions of active accounts and published, not deleted
  guides (`guides`, summary cut to 160) and not deleted "Nhật ngữ" entries (`phrases`; card opens
  `/phrases?q=<japanese>`, "Luyện thẻ ghi nhớ" → `/phrases?view=saved`), newest saved
  first; page `/saved` (`pages/saved.html` +
  `assets/js/pages/saved.js`, "Bỏ lưu" uses the save API of each kind). The profile has `savedCount` for "Đã lưu (N)"
  on Tôi (guides included). Places are saved from the Map. Every save is a SAVE row of `interactions` (V42; it replaced
  `saved_blogs`, `saved_places`, V20 `saved_guides` and V22 `saved_phrases`).
- Cẩm nang progress (`feature/guide`): one rule, `GuideProgressService.states(userId, guideIds)`: a guide with a
  checklist ("Hướng dẫn chuẩn bị", `preparation_enabled` and ≥ 1 task) is done when every task is ticked
  (DONE rows of `interactions` with `guide_task_id`, V42); any other guide when the Member pressed "Đánh dấu đã xong"
  (a DONE row with `guide_id`, ignored while a checklist exists). Guide page (`GuideMemberService`, `GuideMemberController`): `GET
  /api/guides/{id}/viewer` (public: `{signedIn, member, saved, progress{checklist, tasksDone, tasksTotal, percent, done,
  nextTask}}`, guests read as user 0), `POST|DELETE /api/guides/{id}/save` → `{saved}`, `POST|DELETE
  /api/guides/{id}/done` → progress (a checklist guide → 400). Members only (guest 401, staff MSG18; a locked account's
  session already ended, 401), published and not deleted guides only (else 404), guide row locked FOR UPDATE first,
  writes idempotent. `guide-browse.js memberActions`: under the title, above the tabs: "Lưu"/"Đã lưu", "Đánh dấu đã
  xong"/"Đã xong" or "Tiến độ: x/y việc" (opens the checklist tab, follows ticks through the `guide-progress` event of
  `guide-preparation.js`, whose `preparationTabs` returns `{select}`); guests get a sign-in line, staff nothing.
  Member Home: "Việc tiếp theo" (`HomeService#guide`) = visible guides of the user's stage (ARR until chosen), done/total
  by the rule, `next` = the first started checklist, else the first guide not done, in `sort_order, id` order, with
  `guideId`, `checklist`, task counts, `nextTask`; links `/guides/{id}` (`?tab=preparation` for checklists), "Tất cả"
  of the card `/guides?category=`, the count → `/profile#guides`; all in the side card "Cẩm nang của bạn" (no progress
  bar while the stage has no guide). `stageGuides` under it ("Cẩm nang cho giai đoạn …"): up to 3 not-done guides of
  the user's own stage (none without a stage), started checklists first, never `guide.next`, shown even when no post
  fits. Tôi: card "Cẩm nang của tôi" (`#guides`, Members only) from `GET /api/me/guides/progress` (`MyGuidesService`:
  `{stage, stages[4]{code, title, done, total, current}, inProgress (≤ 10, latest tick first), recentlyDone (≤ 5)}`).
  Tests: `GuideMemberFlowTest`, `HomeGuideFlowTest`.
- Notifications (`feature/notification`, as in the prototype): `NotificationService.send` writes them (CONTENT_PUBLISHED,
  CONTENT_REJECTED, NEW_COMMENT, BEST_ANSWER); `/api/me/notifications` (any signed-in role, own rows only): `GET ?page=
  &unread=` (20, newest first, pages kept within 0–199, `unread=true` = unread only; `link` computed from the post's
  `blog_type`, the review's event or place; null when it is gone), `GET /summary?after=&seen=` (unread, latestId,
  `processing` = own blogs + reviews still PROCESSING, not those waiting for a Moderator (V46), `fresh` = up to 5 after `after`, `unseen` = unread after `seen`,
  one read-only snapshot), `POST /read {upToId}` (null = all), `POST /{id}/read` (one; another's or missing → 404).
  The bell (`site-header.js`, a button) opens a panel on the page itself, drawn like Facebook's (user decision 25/11:
  no page change; `components/notif-panel.js` + `lib/notif-view.js`, styles `.notif-pop` / `.np-*` in site.css): "…"
  menu ("Đánh dấu tất cả là đã đọc", "Mở trang Thông báo"), tabs "Tất cả" / "Chưa đọc", groups "Hôm nay" / "Trước đó"
  ("Xem tất cả" → `/notifications`), "Xem thông báo trước đó"; each row a round picture (the commenter's letter for
  NEW_COMMENT, else the Senpai ơi flower) with a badge per type, names and “quoted” titles in bold, short time ("20
  giờ"), a dot while unread. A notification stays unread until clicked (marked before its page opens, at most 1.5 s
  wait); the bell's number = `unseen` and goes when the list is shown (newest id shown kept in localStorage
  `asvsj.notifications.shown.<userId>`, shared by the tabs), as on Facebook. Under 600 px the panel fills the screen
  between header and tab bar; closes with the bell, "Đóng", Escape, a click outside or focus leaving it. The header asks
  the summary at once when the live stream announces a notification (see "Live updates" below),
  every 5 s while `processing` > 0 (else every 60 s, never while the tab is hidden),
  pops up the scan results (`.site-notices`, "Xem" opens the link) and fires `asvsj:notification`, which reloads the post
  (`blog-detail.js`), event (`event-detail.js`) or place panel (`map.js`) still shown as PROCESSING and adds it to an
  open list; the Map, which stays on its page after sending a review or pin with media, calls
  `checkNotificationsSoon()`. The newest id a tab handled is kept in sessionStorage
  (`asvsj.notifications.seen.<userId>`). Page `/notifications` (guarded like `/saved`; "Thông báo" in the phone "Thêm"
  sheet) shows the same list in a card. Tests: `ScanNotificationFlowTest`, `src/test/js/notif-view.test.mjs`.
- "Tin nhắn" (one-to-one chat between Members, `feature/chat`, V14 + V15; there is no chat in the prototype, rules decided
  in this repo, "cần chốt" constants in `ChatService`, `ChatKeyService`, `ChatTyping`, `ChatViewers`):
  - Who: signed-in ACTIVE Members (role USER) with other ACTIVE Members; staff get MSG18 (403) and have no "Tin nhắn"
    button; guests 401. API `/api/me/chats/**` (`ChatController`); page `/messages`, `/messages/{id}`,
    `/messages?to={userId}` (`pages/messages.html`, `assets/js/pages/messages.js`, `assets/css/messages.css`; loads
    blog.css + blog-detail.css for avatars, dialogs, toast, and `assets/css/chat-media.css`). Text ≤ 2,000 characters.
  - Look of Messenger web (user request 17/12/2026, colours kept the site's pink): list column with round buttons
    ("Người đã chặn" panel, notification settings), "Tìm theo tên" (accents ignored, in the browser), chips "Tất cả /
    Chưa đọc / Lời mời", 56 px avatars, "preview · 3 phút" and a dot when unread; the conversation in a rounded card,
    one sender's messages grouped (avatar on the last, a time line after a new day or 20 minutes, full time on hover),
    1–3 emoji alone drawn big, quoted replies above the bubble ("X đã trả lời bạn"), react / reply / "⋮" (copy, edit,
    recall, report through `post-menu.js openMenu`) beside the bubble on hover, above it after a long press on touch;
    the box is a pill "Tin nhắn" with mic and photo on its left, and an empty box makes the send button a 👍 that sends
    "👍" (`sendLook`). The reply bar never widens the box (`.chat-compose` one `minmax(0, 1fr)` column).
  - One conversation per pair (`chat_conversations` UQ(user_low_id, user_high_id); two first messages at the same moment
    share it). The first message to someone is a request ("Lời mời" tab): the writer may send `PENDING_MAX` (3) messages
    in all until the member asked accepts or answers (answering accepts), and sees no "Đã xem" before that. "Từ chối":
    the request leaves the asked member's lists (DECLINED + cleared) and the writer gets WAITING_FULL without being told
    it was declined, until the member writes back. "Xóa cuộc trò chuyện" hides the messages so far for that member only
    (`cleared_id`); deleting a request declines it. Each member's side (state REQUEST/ACCEPTED/DECLINED, last read,
    cleared, e-mail/push spacing) is a pair of columns `low_*` / `high_*` of `chat_conversations` (V44, replacing
    `chat_members`; `ChatSides`, read with `UNION ALL` of the two sides so each uses `idx_chat_low_state` /
    `idx_chat_high_state`); the starter's side defaults to ACCEPTED, the other's to REQUEST.
  - "Chặn" (BLOCK rows of `interactions`, V42: `user_id` blocker, `member_id` blocked): while either blocks the other, neither can send; the blocked member reads "Bạn không thể nhắn
    tin cho thành viên này." (same as for a locked or staff account); blocking from a request declines it. "Người đã
    chặn" list on the page with "Bỏ chặn". A message can be reported (`ContentReportService`, target MESSAGE, V14 widens
    `ck_case_target`; one possible reporter, so never auto-hidden), optionally blocking its writer.
  - Every message goes through the comment rules: banned keywords (MSG36 wording "Chưa gửi được: tin nhắn chứa…") and
    BR-22 (`ContentFilter.linkProblem`: links, mobile numbers, Zalo/LINE ids only with an identity tag, no short links).
    Limits: 30 messages a minute per member, new conversations a Japan day 20 (5 for accounts younger than
    `new_account_days`), the same text (≥ 30 letters after `VietnameseText.squash`) in at most 3 other conversations in
    24 h. Order: may write to this member now (deleted → blocked by me → unavailable → request limit) → keywords → links →
    new-conversation limit → per-minute → repeated text.
  - Messages of LOCKED or DELETED accounts are hidden from the other member (`ChatRepository.SHOWN`), like posts; a request
    whose writer is locked leaves the list; nothing is deleted. Sending locks the writer's DAY row in `usage_counters`,
    then the conversation row (READ COMMITTED); block, accept, decline, delete and report lock the conversation row;
    marking read and the push/e-mail spacing write the conversation row too (one row each, no other lock).
  - Header (`site-header.js`): "Tin nhắn" button (Members only) with the number of conversations with unread messages,
    asked at once on a live "chat" event, else every 25 s (60 s while the live stream is open; not on /messages, which
    asks at once on events and otherwise every 4 s for the open conversation and ~16 s for the list, 15 s / 60 s while
    the stream is open, and sets it); "(n) " in front of the tab title; on every other page an in-app notice "Tin nhắn mới từ <tên>" / "<tên> muốn
    nhắn tin với bạn" with "Xem" from `GET /counts` `latest` (sessionStorage `asvsj.chat.seen.<userId>`). On phones the
    header's "Tôi" button is hidden (the "Thêm" sheet of the tab bar has it) to make room. "Nhắn tin" next to the author of a post or question
    (guests: to sign in with `next`) and on others' comments and answers (Members only, `blog-detail.js`); "Tin nhắn" on
    "Tôi". "Đăng xuất" first drops this browser's push subscription and forgets the chat key kept in it (shared
    computers): the next sign-in asks once for the "mật khẩu khôi phục".
  - **End-to-end encryption once a request is accepted** (decided with the user): requests stay plain text, text only,
    filtered as above. When both members are ACCEPTED and both have a key, the conversation is E2EE (`Status.encryption`
    mode E2EE, a lock "Đã mã hóa đầu cuối"): the server accepts only envelopes (plain `content` → 400) and can no longer
    filter keywords/links in them (accepted trade-off); one member without a key → PLAIN with the notice NO_KEY_ME /
    NO_KEY_PEER. Keys: one ECDH P-256 identity key per member, made in the browser (`lib/chat-crypto.js`), public key +
    private key wrapped with PBKDF2-SHA256 600,000 of the "mật khẩu khôi phục" (≥ 8 characters, never sent) in
    `chat_keys` (`ChatKeyService`: point-on-curve check, a new key revokes the old, 5 a Japan day); kept in IndexedDB
    "asvsj-chat"; a new browser unlocks with the passphrase, "Quên mật khẩu? Tạo khóa mới" loses older encrypted messages.
    Conversation key = ECDH → HKDF per key pair; message = AES-GCM of fk ‖ body with AAD
    `conversationId|senderId|senderKeyId|recipientKeyId`; key ids must be the current ones (409 → the page reloads and
    retries once); franking tag HMAC-SHA256(fk, "asvsj-frank-v1|conv|sender|" ‖ body) stored in clear, so a report of an
    encrypted message sends the decrypted body + fk, the server checks the tag (constant time) and keeps it on
    the report (`reports.evidence_message_id` / `evidence_plaintext`, V38) for the Moderator. Shared test vector in `ChatEncryptionFlowTest` and
    `src/test/js/chat-crypto.test.mjs`. No forward secrecy (no ratchet); reactions, reply ids and file sizes are not
    encrypted. Web Crypto needs a secure context: on `http://<LAN IP>` the page says encryption needs HTTPS.
  - Photos (≤ 5, re-encoded to JPEG ≤ 1600 px in the browser), one video (MP4/MOV ≤ 30 s, metadata removed in the
    browser by `lib/mp4-strip.js`, a port of `Mp4Duration.stripMetadata`) or one voice message (MediaRecorder ≤ 120 s),
    only in E2EE conversations (`pages/chat-media.js`): each file encrypted with its own key, uploaded to
    `POST /{id}/files` (IMAGE ≤ 10 MB, VIDEO ≤ 50 MB, AUDIO ≤ 5 MB, 100 files a Japan day, 20 for new accounts), stored as
    `chat_files` + `MediaStorage` key `chat/yyyy/MM/uuid.bin` (never in `media`, never scanned, never public), served by
    `GET /{id}/files/{fileId}` to the two members only; the keys travel inside the encrypted message.
  - Edit (own, ≤ 15 min, ≤ 5 times, earlier versions in `chat_messages.edits`, a JSON list, oldest first, CHECK
    `ck_chat_message_edits`, V44; plain edits re-filtered), "Thu hồi" (own,
    any time; files deleted at once, text/ciphertext, earlier versions and reactions emptied 30 days later by
    `ChatCleanup` at 03:50 Japan time, which
    also deletes files never sent after 24 h), reactions (👍 ❤️ 😂 😮 😢 🙏, one per member, in
    `chat_messages.reactions` `{"<userId>": "<emoji>"}`, CHECK `ck_chat_message_reactions`), quoted replies
    (`reply_to_id`), "đang soạn tin" (`ChatTyping`, in memory, 6 s), search in a conversation (in the browser over the
    decrypted history, accents ignored, `lib/chat-text.js`). `GET /{id}/updates?after=&changedSince=` also returns the
    messages edited, recalled or reacted to (`changed_at`) and `serverTime`; the page asks "after" the newest message the
    server gave it, never after one it just sent.
  - Live: `ChatService.announce` publishes `chat` events (`kind` message, changed, read, typing, status; ids only) to the
    members a change shows for: a message and an accept to both, an edit/recall/reaction to the other member only when
    the message shows for them, a read to the other member only once the reader accepted (as "Đã xem"), typing to the
    other member, a decline, clear or block to its author's own pages only (the other member is never told). The page
    asks `updates` at once (one poll at a time, again right after if more came), shows "đang soạn tin" without asking,
    and refreshes the list for other conversations. A text message shows at once as "Đang gửi…" (`room.outbox`), the
    box is free for the next one (sent right after, "Gửi" queues), a failed one puts its text back in the box; polls wait
    while an outbox message is on its way so it never shows twice. Photos, video and voice keep the old flow.
  - New-message notifications (`feature/chat/notify`, never the message text): e-mail digest every 5 min for messages
    unread 10 min, one per conversation in 6 h (`ChatEmailNotifier`, link `app.public-url`); Web Push (`ChatPushNotifier`
    on `ChatMessageSent` after commit: RFC 8291 + VAPID written with the JDK, VAPID key pair from env
    `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` (`app.push.vapid.*`, `WebPushKeyStore`: never generated; while both are blank
    the old `web_push_keys` row is read, with a WARN; with neither the app refuses to start; a configured pair other than
    the row logs an ERROR; see README "Thông báo đẩy"). Never change the pair: every browser would have to subscribe
    again. Tests use a fixed test pair (`src/test/resources/config/application-local.properties`). Only https endpoints of known push services, `app.push.allowed-hosts`; 30 s spacing; no push while
    the member's page is reading that conversation, `ChatViewers`) with `static/sw.js` (always shows what it gets) and
    `lib/push.js`; "Cài đặt thông báo" dialog (`pages/chat-notify.js`) with "Thông báo qua e-mail" and "Thông báo trên
    trình duyệt" (`users.chat_email_enabled` / `chat_push_enabled`, V37, on by default; subscribing locks the users row). iPhone push only in the home-screen app (`manifest.webmanifest`,
    PNG icons `/apple-touch-icon.png`, `assets/img/icon-192|512.png`; that app signs in and unlocks the key on its own).
  - Phones (`lib/device.js`: `touchOnly`, `appleMobile`, `homeScreenApp`, `inAppBrowser`): on a touch screen Enter makes a
    new line and only the button sends; while typing the tab bar is hidden and, on an iPhone, the page takes the height
    the keyboard leaves (`visualViewport`, `fitToWindow`, class `chat-keyboard`; `interactive-widget=resizes-content` for
    Android). Drafts are kept in sessionStorage `asvsj.chatDrafts` (`{userId, drafts}`) when the tab is hidden or left and
    on a 401, restored for the same member only, dropped on "Đăng xuất" (`asvsj:signing-out` event of `site-header.js`).
    Voice is recorded as MP4/AAC where the browser can (plays on every iPhone), else WebM/Opus; a file the device cannot
    play says so under the player. "Lưu ảnh" opens the share sheet on phones (Photos on an iPhone), else downloads.
    The recovery-password fields have `autocomplete` new-/current-password and a hidden username "<email> (mật khẩu khôi
    phục tin nhắn)", so password managers keep it apart from the sign-in password; on an iPhone the dialogs mention
    Safari's 7-day storage rule. Inside Facebook/Messenger/Zalo/LINE/Instagram browsers the page advises opening Safari
    or Chrome (no microphone or push there). `tokens.css` gives every field 16 px on iOS (`@supports
    (-webkit-touch-callout: none)`), so Safari does not zoom in on focus.
  - Tests: `ChatFlowTest`, `ChatEncryptionFlowTest`, `ChatUtilitiesFlowTest`, `ChatFilesFlowTest`, `ChatLiveFlowTest`
    (who is told what on the live stream), `ChatStorageRulesFlowTest`, `ChatV44MigrationFlowTest`, `ChatSidesTest`,
    `ChatSidesRaceTester0FlowTest`, `common/live/LiveEventsTest`, `notify/*Test` (`WebPushKeyStoreTest`); the
    browser libraries with `node --test src/test/js/` (Node ≥ 20, no npm packages).
  - Not built yet: group chat, a link from event reviews to the public profile
    with its "Nhắn tin" (the Map's reviews have it), a privacy-policy line saying reported messages are read by Moderators, `pushsubscriptionchange`.
- Profile `local` runs `DevDataSeeder`: test accounts (password 123456, see README) and
  `dev/sample-data.sql`. Never use profile `local` on the server.

## Blog feed (feature/blog)
- Blog = posts only (`blogs.blog_type = 'POST'`); questions (`'QA'`) live in the same table but belong to Hỏi-Đáp
  (see below). Every blog query, count, statistic, featured post (Blog and Home) and scam warning filters
  `blog_type = 'POST'`. Topics are `catalog_items` rows of scope BLOG_TOPIC (V41, ids kept from `blog_topics`), a post's
  topics and places are `content_links` rows (`blog_id` + `topic_id` / `place_id`); every query on `catalog_items`
  names its `scope`. Likes and saves are LIKE / SAVE rows of `interactions` (V42; `like_count` stays the counter).
- `GET /api/blogs` (search, topic filter, sort, paging) and `GET /api/blogs/overview` (featured posts,
  active topics, side statistics). Plain SQL like `feature/home`; search folds accents and case via
  `utf8mb4_0900_ai_ci`. A signed-in author also sees their own `PROCESSING` posts.
- `FeaturedPostService` computes "Bài nổi bật" when read (WEEK = last 7 days, else MONTH = last 30; no stored
  snapshot, V35 / contract K1): likes, comments, locks and the Admin settings show at the next read. Page: `pages/blog.html` + `assets/js/pages/blog.js`; links to Write Post, Map and Public Profile
  go through `ROUTES` at the top of blog.js. Old
  `blog.html?type=QA` links redirect to `qa.html`.
- List cards look like Facebook posts (user decision 25/11/2026; Blog and Hỏi-Đáp, `lib/feed-card.js`, styles `.fbp-*`
  in blog.css): avatar, name, tags, time · globe on top (flags "Đã ghim", "Đang quét ảnh/video", for questions "Đã giải
  quyết" / "Chưa ai trả lời" on the right), title, excerpt with "Xem thêm" when the server cut it (ends with "…"; user
  decision 26/11/2026: it never leaves the page, the whole text opens in the card as on the post page, read once from
  `GET /api/blogs/{id}` / `/api/questions/{id}` and kept in the post's data, with "Ẩn bớt"; text drawn by
  `lib/rich-text.js`, shared with `blog-detail.js`; /for-you marks the searched text in it too; the title still opens
  the post page), topic
  and place chips, the photo grid, "♥ n" and "n bình luận" / "n câu trả lời" (`#comments`), then "Thích" (in place:
  Members only, not on their own post, so own cards have two buttons; guests → sign in with `next` = the list; staff
  disabled), "Bình luận" / "Trả lời" (`#reply`: the post page scrolls to the box and focuses it) and "Chia sẻ" (share
  sheet on touch screens, else the link is copied; notices through `showSiteNotice`). A card still being scanned has no
  action bar. "Lưu" and "Báo cáo" sit in the "…" button at the top right of the card, as on Facebook (user decision
  30/11/2026; `lib/post-menu.js`, also on the post page): "Lưu bài viết" / "Bỏ lưu bài viết" (own posts too) and
  "Báo cáo bài viết" (not on one's own; "… câu hỏi" for questions), done in place: the report dialog (reasons read once
  from `GET /api/blogs|questions/{id}`) is made by `reportPostDialog`; guests get sign-in links (`next` = the list),
  staff disabled items; no "…" while the card is being scanned. The open menu is one element added to `<body>` (cards
  clip what overflows), under its button, right edges lined up, upwards when the room below is short (phone tab bar
  counted); ↑ ↓ Home End move, Escape / Tab close it and give the focus back to "…". On phones (≤ 560 px) cards run edge
  to edge. Each card of `GET /api/blogs` and `GET /api/questions` has
  `media` (the post page's rule: scan PASSED and not deleted, files still scanned only on the viewer's own post, in
  `media.sort_order`; `BlogFeedRepository.mediaOf`), `liked` (`likedBy`) and `saved` (`savedBy`; both false for
  guests and in "Bài nổi bật", whose cards stay small). Photo grid `lib/post-media.js` (also on the post page, under the text): 1 photo across the
  width at its own shape between 4:5 and 1.91:1, 2 side by side, 3–4 one big + the rest below, 5+ two above and three
  below with "+N"; a lone video plays in place; a tile opens a full-screen `<dialog>` viewer (arrows, ← →, swipe, Esc,
  "Xem bài viết" from a list). A post without these parts (the new page against a server not restarted since: the
  Home went blank with "Cannot read properties of undefined (reading 'map')" on 25/11) still draws, name and topic
  without links and no photos; the Home draws "Dành cho bạn" through `safely` (a drawing fault shows a short notice
  there, the rest of the Home stays) and shows only server messages, never a script error in English.
  Tests: `FeedCardsFlowTest`, `src/test/js/feed-card.test.mjs`, `src/test/js/post-menu.test.mjs`,
  `src/test/js/rich-text.test.mjs`.
- Post Detail (UC-10): `GET /api/blogs/{id}` (public) returns the post, media, comment tree and `viewer` flags.
  "Lưu" and "Báo cáo" of the post are in the "…" at the top right of the post (the badge row), only while it is
  PUBLISHED; the bar under the post keeps "Thích", "Bình luận" and the author's "Sửa" / "Xóa".
  Actions (signed-in role USER only, never on one's own content for like/report): `POST|DELETE
  /api/blogs/{id}/like|save`, `POST /api/blogs/{id}/comments` (`parentId` for replies), `POST /api/blogs/{id}/report`,
  `DELETE /api/blogs/{id}` (own post: hard delete, its points withdrawn), `POST|DELETE /api/comments/{id}/like`,
  `POST /api/comments/{id}/report`, `DELETE /api/comments/{id}` (own; a comment with replies becomes an empty
  REMOVED placeholder), `PUT /api/comments/{id}` `{content}` (own published comment, reply or answer; same length,
  keyword and link checks as a new one; sets `is_edited`, keeps likes and the best-answer mark, no notification;
  edited in place on the page with "Lưu"/"Hủy", Enter saves, Escape cancels). Page: `/blog/{id}` (file
  `pages/blog-detail.html`).
  Comment order (user decision 11/12/2026, analysis `docs/contribution/xep-hang-binh-luan.md`; `CommentOrder`,
  `Ratings.helpfulForOrder`): top level = the best answer first (questions), then the most helpful ratings (4–5★,
  `Ratings.HELPFUL_FROM`) by ACTIVE accounts, counted only once the comment has `rating_min_count` ratings (else 0),
  then oldest, then id; a placeholder counts 0; replies at every depth oldest first. Every viewer sees the same order;
  rank, points and likes never count (the "Senpai tin cậy" perk "answers listed first" is gone). JSON unchanged.
  "Phù hợp nhất ▾" / "Mới nhất ▾" above the list once there are 2 top-level items (user request 11/12/2026, as on
  Facebook; `lib/comment-order.js`, sorted in the browser, no API parameter): "Phù hợp nhất" (default, also after a
  reload) draws the server's order; "Mới nhất" puts the newest top-level items first (time, then higher id), the best
  answer still first (BR-CR-11), replies oldest first under their parent. The choice stays through every redraw while
  the page is open (send, edit, delete, report, best answer); changing it redraws only the list (`.comment-thread`,
  drafts kept). The menu uses `post-menu.js openMenu` (shared with the "…" menu; one open at a time; left edges lined
  up; radio items, focus on the checked one). Tests: `CommentOrderTest`, `CommentOrderFlowTest`,
  `src/test/js/comment-order.test.mjs`.
- "Đánh giá từ cộng đồng" (user decision 09/12/2026, analysis `docs/contribution/danh-gia-bai-viet-va-binh-luan.md`;
  review and Phase 1 of 10/12/2026 in `docs/contribution/ra-soat-danh-gia-cong-dong.md`; `feature/blog/Ratings`; RATING
  rows of `interactions` with `value` = the stars, V42, replacing V31 `blog_ratings`, `comment_ratings`): what Members think of a content, never a verification (the post's block says so
  in one line; never "độ tin cậy" or a "verified" icon). Members (USER, ACTIVE; staff MSG18, guests 401) give 1–5 stars
  to published posts, comments, answers and replies of others by active authors. **Questions are not rated** (user
  decision 10/12/2026: no `/api/questions/{id}/rating`, no `rating` on question cards, null on the question page, no
  "Đánh giá cao" on Hỏi-Đáp, `sort=RATING` there reads as NEWEST); their answers, comments and replies are.
  `PUT|DELETE /api/blogs|comments/{id}/rating` `{stars}` → `rating` {average, count, level HIGH ≥ 4.0 | MEDIUM |
  LOW < 3.0 on the rounded average, needed, mine, distribution}. Checks in order: member → `stars` a JSON whole number
  1–5 (`Ratings.parseStars`: `4.5`, `5.0`, `"4"`, `true`, null or no body → 400 "Hãy chọn từ 1 đến 5 sao.") → item
  shown, post row locked then comment row like a like (else, or a question id, 404) → own content, or (giving or
  changing only) an account of the author's mailbox (`AuthRules.mailboxOf`: "+tag" dropped, Gmail dots too) → 400
  "Bạn không thể đánh giá nội dung của chính mình." → another account of the rater's mailbox already rated the item (a
  locked one too) → 400 "Một tài khoản khác dùng cùng hộp thư với bạn đã đánh giá nội dung này." → the rater's users row
  FOR SHARE (re-checked, so a rating racing "Xóa tài khoản" waits and is refused) → upsert. Removing is never refused by
  the mailbox rules. Read on every request over raters whose account is ACTIVE (a locked rater drops out, unlocking
  brings the stars back); "Xóa tài khoản" deletes the account's rating rows. The average (one decimal) shows only from
  `rating_min_count` ratings (Admin, default 3, 3–20 so the bars never show one person's stars; a stored 1–2 reads as
  3); `distribution` only on the post page while shown. `rating` is on the Blog cards, the Home's and /for-you's posts,
  the post page and each comment (null on a placeholder, which loses its ratings). Blog `sort=RATING` ("Đánh giá cao",
  with a line saying few ratings count near the middle) = (sum + 9) / (count + 3), then count, then newest. Anonymous:
  nobody, staff included, sees who rated. 4–5★ ratings order comments and answers (see Post Detail); no points,
  notifications, featured score, `edited_at` or Moderator queue from stars yet (Phases 2–4 of the review, "cần chốt").
  Page: `lib/rating.js` (block "Đánh giá từ cộng
  đồng" with the disclaimer, bars and a neutral warning for a LOW post; three sets of star meanings: post, answer,
  comment/reply; the post cards' score in the top right corner beside "…" (`ratingScore`, user request 10/12/2026:
  "★ 4,3" over "12 lượt", green / amber / red by level, opens `/blog/{id}#rating`; no stars in the counts line any more;
  `blog-detail.js` scrolls to `#rating` once drawn); the comment's "Đánh giá" row; after 1–2 stars a "Báo cáo" hint opening the item's
  report dialog; `createLatestGate`: one rating request per item, its stars and "Bỏ đánh giá" `aria-disabled` meanwhile,
  only the newest answer drawn); `ui.js showPressed` keeps a pressed `.seg` button in view on phones. Tests:
  `RatingFlowTest`, `RatingRulesFlowTest`, `RatingRaceFlowTest` (all on `asvsj_rating_test_20261209`), `RatingsTest`,
  `AuthRulesMailboxOfTest`, `src/test/js/rating.test.mjs`.
- "Lọc theo số sao" (user request 17/12/2026; `Ratings.roundedStars`, `Ratings.blogStarsSql()`, `lib/star-filter.js`):
  the average as shown (one decimal) rounds half up to whole stars, 4,5 → 5 and 4,4 → 4, so "4 sao" = 3,5–4,4; an item
  whose average does not show yet (under `rating_min_count` ratings; a place without a review) is in no choice. Blog:
  `GET /api/blogs?stars=1..5` (blank = none, anything else 400 "Số sao để lọc phải là số nguyên từ 1 đến 5."; counts as
  `filtered`), counted from the RATING rows of `interactions` by `Ratings.blogStarsSql()` (whole-number SQL equal to
  Java: tenths = (20 × sum + count) DIV (2 × count), stars = (tenths + 5) DIV 10, ACTIVE raters only), with `starCounts` = five numbers (1★ first) of the list's search and topics without its own star
  filter; page: dropdown "Số sao" after "Chủ đề" (`?stars=`, chip "★ 4 sao", empty choices disabled, cleared by "Xóa bộ
  lọc"). Post page: "Số sao ▾" beside "Phù hợp nhất ▾" once a comment or answer shows an average, filtered in the
  browser at every depth (a matching reply keeps its ancestors, marked "Không khớp số sao đã chọn…"; a summary line with
  "Bỏ lọc"; sending a comment clears it). Map: see "Tools" under Map page. Tests: `RatingStarsTest`,
  `StarFilterFlowTest` (`asvsj_starfilter_test_20261217`), `src/test/js/star-filter.test.mjs`.
- `blog-detail.js` keeps what is typed in the comment/answer box and each reply box across redraws (likes, map, reply
  or edit boxes, deletes); a sent box is emptied, "Hủy" on a reply drops that reply only, an open reply box stays open.
  A comment like is stored in the post data. "Sửa" on a post shows only for PUBLISHED, PROCESSING, REJECTED. A 401 on a
  comment, reply, answer, edit or report form stays on the page with a "Đăng nhập" link (`next` = this post) and keeps
  the boxes in this tab's sessionStorage (`asvsj.commentDrafts.<id>`), filled in again once after signing in; other
  actions answering 401 keep them the same way and go to sign in. The map is never built while hidden (Leaflet still
  loading when "Ẩn bản đồ" is pressed).
- New comments, replies and answers ("cần chốt" constants in `BlogActionService`): one per user every 15 s, 20 a Japan
  day for accounts younger than `new_account_days`, the same text (≥ 30 letters/digits after `VietnameseText.squash`)
  on at most 3 other posts in 24 h, replies at most 20 deep (deeper old rows are shown under their ancestor at depth 20).
  Edits are not limited. Actions that add, like, save, choose, report or delete lock the post row first (then the
  comment row) and run READ COMMITTED, so best-answer points and withdrawals happen once and reports and likes on one
  item queue up instead of deadlocking. Deleting a post deletes its
  comments newest first (MySQL stops cascades at 15 levels).
- The services take a `kind` ("POST" / "QA"): `/api/blogs/**` passes POST, `/api/questions/**` passes QA, and an id of
  the other kind answers 404 (MSG19). Only the shared `/api/comments/{id}/...` calls pass null (any kind).
  Notifications about a question use `ref_type = 'QUESTION'` (`BlogActionService.refType`); reports keep `BLOG`
  because of the `report_cases` CHECK constraint.
- Shared helpers used by blog and reusable elsewhere: `feature/report/ContentReportService` (one report per
  user per item, more than `report_hide_threshold` → URGENT and the caller hides the item, reporting lock),
  `feature/moderation/ContentFilter` (banned keywords matched word by word on a normalised copy: accents may be left
  out but a different accented word does not match, "vậy nóng" ≠ "vay nóng", and disguises such as "v.a.y n0ng",
  "vaynong", fullwidth or Cyrillic letters are caught; the list is cached 60 s and `AdminConfigService` clears it when
  a keyword is added or deleted. BR-22: links, VN/JP mobile numbers and Zalo/LINE/Telegram ids only for tagged
  users, landlines and toll-free numbers allowed, no short links for anyone; a photo holding a QR code counts as a
  link wherever the code stands: `checkQrCodes` refuses it at once, under "images", for a member without an identity
  tag ("Ảnh thứ N bạn vừa chọn có mã QR…") and for everyone when the code leads to a short link, `checkQrKeywords` when
  it holds a banned keyword; posts, questions, edits, place reviews, pins and event reviews all run them),
  `feature/user/PointService`,
  `feature/notification/NotificationService`,
  `common/settings/SystemSettings`, `common/text/VietnameseText`. Media URLs = `app.media.public-base-url`
  (default `/media/`) + `media.storage_key`.
- "Chủ đề blog" (UC-M09, Moderator; `ModeratorTopicController`, `ModeratorTopicService`, `ModeratorTopicRepository`,
  `ModeratorTopicDtos`; page `/moderator/topics` = `pages/moderator/topics.html`, `mod-topics.js`, `mod-topics.css`).
  `GET /api/moderator/blog-topics` → `{topics[{id, name, other, active, sortOrder, locked, posts, questions, linked,
  members, usedBy}], nameMax, topicsPerPost}` in the Members' order, "Khác" last (posts / questions = published ones of
  active accounts, linked = any status, members = active Members who chose it in "Chủ đề quan tâm"). `POST` `{name}`
  (spaces tidied, invisible characters dropped, ≤ 60 characters with a letter or digit; "Chủ đề này đã có." when
  `VietnameseText.squash` equals another's, "…đang ẩn…" for a hidden one; new = last before "Khác"), `PUT /{id}`
  `{name}` (same checks, the same name changes nothing), `PUT /{id}/visibility` `{active}` (hidden = `is_active` false:
  left out wherever Members choose, filter or read topics, links kept, "Hiện" brings it back; an author who edits such
  a post saves it without the hidden topic, as the edit form offers active topics only), `PUT /order`
  `{topicIds}` (every topic but "Khác", hidden ones too; any other list → 409 "Danh sách chủ đề vừa thay đổi…"),
  `DELETE /{id}` (UC AF1: its posts and questions of any status carry "Khác" instead, once; the code deletes the
  "Chủ đề quan tâm" rows (INTEREST rows of `interactions`); answers the numbers moved), `GET /other-posts?page=` (published posts and questions of active accounts
  filed under "Khác", newest first, 10 a page, pages 0–199, a 200-character excerpt; the Moderator reads them to decide
  on new topics). "Khác" (`is_other`) and "Cảnh báo lừa đảo" (`BlogWriteRepository.SCAM_WARNING_TOPIC`, found by name
  for the Map's "!") cannot be renamed, hidden or deleted. `usedBy` names the features that find the topic by its name
  ("Dành cho bạn" stages `HomeService.stageTopicNames()`, quests `app.quests.interest.blog-topics`): the rename form and
  the delete dialog warn that they stop finding it. Activity log target BLOG_TOPIC (BLOG_TOPIC_CREATED, RENAMED, HIDDEN,
  SHOWN, REORDERED, DELETED); a request that changes nothing logs nothing. Topics are the BLOG_TOPIC rows of `catalog_items` (V41;
  names unique among blog topics only, `uq_catalog_blog_topic_name`). Locks: every change locks all BLOG_TOPIC rows FOR
  UPDATE (id order, READ COMMITTED); a post's save (`BlogWriteService` create and edit, `lockActiveTopics` before its
  links are touched) and `InterestService.update` read their topics FOR SHARE, so a delete at that moment waits or
  they answer "Có chủ đề không còn trong danh sách…" / 400 instead of a foreign-key 500. Tests: `ModeratorTopicFlowTest`
  (own database `asvsj_topic_test`; delete + post + interest save at once), `ModeratorTopicServiceTest` (Mockito).

## Write Post (UC-11, feature/blog + feature/media)
- Page `pages/blog-write.html` + `assets/js/pages/blog-write.js` (the same script serves `qa-ask.html`, see
  Hỏi-Đáp). API: `GET /api/blogs/compose`
  (topics, limits, today's new-account usage, `canPostLinks`; USER role only), `POST /api/blogs` multipart: part
  `post` (JSON `{title,content,topicIds,placeIds,externalPlaceIds}`), up to 5 `images`, 1 `video` (plain JSON also
  accepted when there are no files). "Địa điểm liên quan" uses `GET /api/places/search` (see Places below).
  `GET /api/blogs/scam-warnings[?placeId=]` lists places with a published "Cảnh báo lừa đảo" post, for the Map "!".
- `BlogWriteService.create` checks in the agreed order and stops at the first failing step: fields/lengths and the
  files (`BlogWriteRules`, outside the DB transaction) → links (`ContentFilter.checkLinks`, then `checkQrCodes` for
  the QR codes of the photos) → new-account daily limit (usage row locked, MSG44, 429) → banned keywords
  (`ContentFilter.checkKeywords`, MSG36, then `checkQrKeywords`). No media →
  PUBLISHED and +`PointService.BLOG_POST` (10, not confirmed in the SRS yet). Media → PROCESSING;
  `BlogPublishService` scans after commit (and a retry job every 2 min, 20 waiting posts a run in id order after the
  previous run's last one, from the oldest again after a short page, so stuck posts never starve newer ones): all PASSED → PUBLISHED + points,
  author notified (`CONTENT_PUBLISHED`: "Bài viết “T” đã qua kiểm duyệt ảnh/video và đã được đăng. +10 điểm.", "Bản sửa
  bài viết…" without points when it was published before), any REJECTED → REJECTED, rejected files deleted, author
  notified (`CONTENT_REJECTED`, with the reason); nothing while it waits. `usage_counters` (POSTS,
  VIDEOS; the member's DAY row locked first) counts every new post, in Japan dates. Values still "cần chốt" (title 150, QA description optional, photo rules = review
  rules) are constants in `BlogWriteRules`.
- Four rules added on 28/12/2026 after a live test of `/blog/new` (posts and questions; every number "cần chốt", in
  `BlogWriteRules`; tests `BlogWriteFlowTest`, `BlogWriteRulesTest`, `post-text.test.mjs`, `ContentFilterTest`):
  - A title or content of invisible characters only (`VietnameseText.hasVisibleText`, the same rule in the browser in
    `lib/post-text.js`) counts as not filled in (MSG37). Comments and reviews do not have this rule yet.
  - Every account writes at most `POSTS_PER_DAY` 5 posts and questions a Japan day (429; the Admin's `posts_per_day` when
    higher; counted from `blogs.created_at` under the DAY lock, so a deleted post, whose points are taken back, frees
    its place). `compose` answers `dailyPosts {used, limit}`; the form says so once they are used up.
  - The same post again is refused (409, naming the earlier one), after the keyword check: the same content of ≥ 30
    letters and digits (`VietnameseText.squash`), or a shorter one with the same title, among the member's posts and
    questions of 30 days, REJECTED ones left out. New posts only, not edits.
  - The form sends the account it was opened with (header `X-Page-Account`, `openedBy` in client.js;
    `common/security/PageAccountCheck`): when another account signed in in another tab meanwhile → 409, nothing saved,
    the text stays. Without the header (mobile app, other pages) nothing is checked; the author always comes from the
    session.
- Links (`ContentFilter.links`): since 28/12/2026 also .win, .bet, .tk, .be…, addresses in numbers ("192.168.1.5/login",
  not "1.250.100.200 đồng" nor "mục 1.2.3.4"), "hxxps://" and, only before a path, `PATH_TLDS` ("abc.ai/x"). Not links:
  "ASP.NET" (`NAMES_WITH_A_DOT`) and a sentence missing its space ("Tokyo.co ai biết", `missingSpace`; the price:
  "vay.me nhé" passes). A number right after the label of a code ("Mã hồ sơ 0351234567", MST, 受付番号; `CODE_LABEL`,
  digits together) is no telephone; "mã số 09…" still is.
- Edit ("Sửa bài" / "Sửa câu hỏi", `BlogWriteService.update`): `GET /api/blogs/{id}/edit` (and `/api/questions/{id}/edit`)
  returns the post, its media and the compose options (author only; PUBLISHED, PROCESSING or REJECTED, else 404);
  `PUT /api/blogs/{id}` (and `/api/questions/{id}`) takes the create fields + `keepMediaIds` (attached media to keep,
  in order) and new files, with the same ordered checks. Edits never count as a new post; only a video added to a
  post that had none counts toward the daily video limit. New files → PROCESSING and a new scan; otherwise a
  published post stays PUBLISHED and a REJECTED/PROCESSING one whose remaining files all passed is published. Sets
  `is_edited` ("· đã sửa"). Points: `BlogPublishService.awardOnce` pays `BLOG_POST` the first time a post is
  published, never twice. Pages `/blog/{id}/edit` and `/qa/{id}/edit` reuse `blog-write.js` (edit mode from the path).
- `feature/media`: `MediaService` re-encodes photos to JPG ≤ 1600 px (EXIF/GPS dropped; the page also shrinks them
  before upload, HEIC only where the browser opens it; at most 2 photos decoded at once on the server, a photo waits
  20 s for a slot then gets "Máy chủ đang xử lý nhiều ảnh…", and each is read subsampled so the decoded pixels
  (bytes per pixel counted, e.g. 8 for 16-bit RGBA) stay ≤ 48 MB; all "cần chốt"; the QR codes of the resized photo
  are read on the server with ZXing, `com.google.zxing:core`, `QrCodes`, into `Prepared.qrCodes`, no outside service:
  only codes ZXing can actually read count, several per photo and at an angle too; the search is bounded, 1000 possible
  corner squares or 3 s, because a photo crafted as a grid of corner squares kept ZXing's multi-code finder busy for
  minutes or out of memory: such a photo is refused with `MediaService.QR_UNCHECKED`; a new member upload path must call
  `ContentFilter.checkQrCodes`, photos kept on an edit are not read again), checks MP4/MOV length ≤ 30 s from the file itself
  (`Mp4Duration`, no ffprobe; fragmented MP4 refused; a box size past the end of the file counts as "to the end", so
  crafted 64-bit sizes cannot loop or reach a negative offset, and any parser error is the normal "Không đọc được video"
  message, never a 500). Videos are stored without their metadata, like photos without EXIF: the `udta`, `meta` and
  `uuid` boxes of the file, of `moov` and of each track become zero-filled `free` boxes of the same size
  (`Mp4Duration.stripMetadata`: no location such as iPhone ISO6709 / `©xyz`, no phone model; offsets unchanged, so the
  video plays as before). Files are stored through `MediaStorage`, chosen by `app.media.storage` (env `MEDIA_STORAGE`):
  `local` (default, always in tests: `src/test/resources/config`) = `LocalMediaStorage` in `app.media.local-dir`
  (default `uploads/`, git-ignored); `r2` = `R2MediaStorage`, a **private** Cloudflare R2 bucket over its S3 API, signed
  with `AwsSigV4` (JDK only, no AWS SDK; checked against the AWS examples in `AwsSigV4Test`), settings
  `app.media.r2.account-id|bucket|access-key-id|secret-access-key` (env `R2_ACCOUNT_ID`, `R2_BUCKET`, `R2_ACCESS_KEY_ID`,
  `R2_SECRET_ACCESS_KEY`; a missing one stops the start). Never give the bucket a public address: files still go out
  only through `MediaController` (`resource` = one HEAD; the bytes are fetched while the answer is written, a Range
  request asks R2 from its start only). One bucket per environment, since the clean-up jobs delete what their own
  database no longer needs. `app.media.r2.import-from=uploads` (`R2MediaImport`) copies an old folder into the bucket
  once at the start (keys unchanged, files already there skipped, local files kept). `DevDataSeeder` puts the V19 guide
  images through `MediaStorage` too. Deleting a post (UC-13) also deletes its files.
- `/media/<storage_key>` is `MediaController`, checked per file by `MediaAccess` (the folder is never published): to
  anyone only when the file is not deleted, its scan PASSED and the post or question it belongs to (`media.blog_id`)
  is PUBLISHED with an ACTIVE author, or the review it belongs to (`media.review_id`) is PUBLISHED, of an ACTIVE place and
  by an ACTIVE author (since V43 a file belongs to at most one post or review, `ck_media_link`) (`Cache-Control: max-age=86400, public`, 1 day "cần chốt"); its owner (signed in,
  account ACTIVE, read with the file because `/media/` skips the session check) always sees their own non-deleted file
  (`no-store, private`): edit page, a post or review being scanned, rejected or hidden, the first review of their
  pending pin. Everything else is 404: other people's files being scanned or rejected, hidden/removed posts and
  reviews, reviews of pending/removed/rejected/merged places, locked/deleted authors, tag proofs, files attached to
  nothing, keys not in the form "folder/yyyy/MM/uuid.ext" (encoded slashes and ".." are refused earlier, 400, by Spring
  Security's firewall). Content type from `media.mime_type`, `nosniff`, Range requests and 304 work. Only registered
  while `app.media.public-base-url=/media/`. Also public: photos/videos of a PUBLISHED review of an ACTIVE author whose
  event is not deleted, and the cover of an event that is not deleted. A Moderator sees PASSED files of a pending pin's review ("Ghim mới"). A file of a post or review with an open report case is shown to an ACTIVE Moderator too (audience STAFF). A new Moderator queue adds its rule in
  `MediaAccess`.
- `feature/moderation`: `MediaScanService` + `ImageModerator` + `MediaReader`. Photos first go to OpenAI Moderation
  `omni-moderation-latest` (free; `app.moderation.openai.api-key` or env `OPENAI_API_KEY`; without a key
  `DevImageModerator` answers `app.moderation.dev-result`, PASS or FLAG). Then photos and videos go to
  `GeminiMediaReader` (`app.moderation.gemini.api-key` or env `GEMINI_API_KEY`, free tier of Google AI Studio, model
  `app.moderation.gemini.model` = `gemini-3.5-flash-lite`; REST `generateContent` v1beta with a JSON schema, no SDK;
  files over 5 MB go through the Files API and are deleted after the reading; videos read at MEDIA_RESOLUTION_HIGH).
  It answers `messageText` (captions, screenshot content without the phone/browser interface, a card or note held up to
  the camera), `sceneText` (signs, posters and menus where they hang: stored, never checked, because of パチンコ signs),
  `speech` (no song lyrics or background sound), `qrCode` (any QR code it can see, however small: the second layer
  after ZXing for photos, the only one for videos) and flags (SEXUAL, MINOR_SEXUAL, GRAPHIC_VIOLENCE, SELF_HARM,
  GAMBLING, GAMBLING_PROMOTION, SEX_SOLICITATION, DRUG_SALE); GAMBLING = gambling itself (cards, dice, mahjong… with
  money or chips in sight, casino tables, pachinko being played, betting slips), not a game without stakes, a pachinko
  sign in a street, lottery or horse racing (as V6); OpenAI scores no gambling in photos, so without a Gemini key a
  gambling photo passes. ID, bank and card numbers come back as "[số]". A flag or Google's
  own refusal → REJECTED; then the banned keywords line by line and BR-22 (`ContentFilter.linkProblem`) on messageText
  and speech for the file's owner; a QR code counts as a link. The Vietnamese reason (naming the keyword,
  link or number) is stored in `moderation_scans.detail` (`reason`, engine GEMINI, V9) and put into the rejection
  notification (`MediaScanService.rejectionReason`); pages still show the generic text. A photo OpenAI passed is not
  sent again when only Gemini failed. Google answered but cannot read the file (a song, too much text, a file it could
  not process: UNREADABLE) → tried again, refused the third time. PASS rows keep only text lengths; FLAG rows keep the
  texts and the reason, both removed after 30 days (`forgetOldTexts`, 03:40 Japan time). At most `app.moderation.gemini.requests-per-minute`
  (10) requests a minute for the server, and no request for 2 minutes after Google failed (BUSY: no row, the next run
  tries again); other errors keep the post PROCESSING and retry with a growing pause (1 → 60 min). Requests are counted
  in `usage_counters` (server rows `GEMINI_GENERATE`, `GEMINI_FILE_UPLOAD`). Without a Gemini key the step is skipped (videos pass once
  type, size and length are checked, as before, so a QR code in a video is not caught) or `DevMediaReader` answers
  `app.moderation.dev-media-text` (e.g. fb88,
  to try the rejection). Free tier: Google may use what is sent to improve its products, and its reviewers may read it.
- `BlogWriteFlowTest` runs against its own database `asvsj_test` (created by Flyway on the first run) with the
  local credentials; it mocks the image scanner. No test calls Gemini: `src/test/resources/config/application-local.properties`
  blanks the key for every test, `MediaScanFlowTest` mocks the `MediaReader`, `GeminiMediaReaderTest` uses a fake server.

## Từ khóa nghi ngờ và "Chờ duyệt" (feature/moderation, moderation/hold, moderation/judge; V46)
- Design (binding, with every "cần chốt"): `docs/moderation/thiet-ke-tu-nghi-ngo.md`; test report
  `docs/moderation/bao-cao-test-tu-nghi-ngo.docx`. User decision 26/12/2026: suspicious words are held for approval.
- V46 (no new table): `banned_keywords.level` BLOCK | REVIEW (97 words REVIEW: V1, V6 and the V5 words that name a game,
  place or service) and hold columns on `moderation_scans` (`hold_state` WAIT_AI, WAIT_MOD, APPROVED, REFUSED, CLOSED;
  `text_hash` = the version judged; `decided_by` NULL = the AI; one open hold per content, `uq_scan_open_hold`).
  `ModerationSchema.ready()` says whether the database has them: without them every keyword is BLOCK, nothing is held and
  no SQL names a new column. **Apply V46 only with every older instance stopped**, in the window of the deploy: an old
  build publishes or rejects waiting content by itself.
- `ContentFilter`: `inspect` (strongest `Finding` {level, keywordId, keyword, why}; no count), `screen` (BLOCK → the 400 of
  `checkKeywords`; REVIEW returned, the caller holds), `bannedKeyword` / `checkKeywords` / `checkDisplayName` /
  `checkQrKeywords` refuse both levels (places that cannot wait: display names, chat through `refusedKeyword`, which
  also counts, pin names, place-report notes, QR codes). `why`: WORD = the keyword's level; DISGUISED ("v.a.y n0ng", "v ay n óng", "gáj gọj", "vay n*ng", "caaasino", "fb-88", and an "@" / "$" standing alone beside a single letter, "c  @  c ư ợ c": `Words.readings` reads the text a second time) = always
  BLOCK; ACROSS_SENTENCES (two words that only meet over a real sentence end) = REVIEW for a BLOCK word, nothing for a
  REVIEW one; a line break before a lower-case word is read over, unless the lines are a list starting with the same
  word. "fb 88", "w 88" with a space: `BRAND_NAMES` ("cần chốt"), "188 bet" by rule. `EVERYDAY_PHRASES` also cover texts without accents; `AS_TYPED_PHRASES` ("số đề thi", "trà đá, gà rán") only
  text typed with exactly those accents, so they open no hole.
- Holding (posts, questions, comments, answers, replies, place, pin and event reviews; new or edited): saved as
  PROCESSING, only the author sees it (comments too, `CommentNode.status` / `held`), `HoldGate` opens the hold in the same
  transaction; at most 10 open holds a member (429). `HoldAiStep` asks `TextJudge` outside the transaction; its answer
  counts only while the hold is open and the hash unchanged. PUBLISH / REFUSE decide only while the setting
  `keyword_ai_decide` is 1; MODERATOR, no answer, no key, a word read in a photo or
  video, a 4th version, or a text of the member refused in the last 30 days → the Moderators' queue. The four
  `*PublishService` jobs (posts, comments, place and event reviews, every 2 min) release content whose word left the
  list and reject it when the word became BLOCK; what only waits for a Moderator has its own cheap pass
  (`HeldRecheck`, 200 a run, "cần chốt") and never takes the places of the others. Points, NEW_COMMENT notifications and `comment_count` only when
  published, once. A closed hold answers 409, a missing one 404. Report "Gỡ" closes the hold, "Khôi phục" never publishes a version that needs approval
  (`HoldGate.comeback`).
- AI: `judge/GeminiTextJudge` (key, model and address of the photo reader, `app.moderation.judge.enabled`,
  `…requests-per-minute` 10, 12 s, 2 minutes' rest after a failure, counted `GEMINI_TEXT_JUDGE`). Never sent: chat, the
  author's name, numbers of 8+ digits ("[số]"). Code turns PUBLISH into MODERATOR for a contact, a link or text that
  talks to the judge. Not yet tried with the real Gemini. **Off since 27/12/2026** (user decision: no AI in the keyword
  filter; `app.moderation.judge.enabled=false`): every hold is WAIT_MOD at once, longest waiting first. The Admin
  pages no longer show or change `keyword_ai_decide` (`AdminConfigService.HIDDEN_SETTINGS`; the row of V46 stays, value 1:
  turning the judge on again needs that switch back). The photo and video scan still uses AI.
- Moderator: `/moderator/held` "Chờ duyệt" (`mod-held.js`, API `/api/moderator/held`: list WAITING | DONE, detail with
  `version`, approve, refuse with one of 4 reasons; 409 when edited or handled meanwhile; one's own content 400; log
  HELD_APPROVED / HELD_REFUSED without the text). `MediaAccess` shows Moderators the files of content on hold.
- Admin: level per keyword, "30 ngày: chặn n · giữ m" (`KeywordHits` → server counters `KW_BLOCK_<id>` / `KW_HOLD_<id>`,
  written every 30 s, kept 90 days); a keyword that could never match ("nhà thờ") is refused (`KeywordCheck`).
- Measuring: `KeywordCorpusTest` over `src/test/resources/moderation/corpus/{dev,holdout}.tsv` (480 labelled sentences,
  report `target/keyword-corpus/report.md`). Tune rules on dev only, never read holdout's sentences.
- Tests: `moderation/hold/*FlowTest` (`asvsj_hold_test_20261227`; `HeldBeforeV46FlowTest` at V45), `ContentFilterLevelTest`,
  `judge/*Test` (fake server), `KeywordHits*Test`, Node `mod-held-view`, `held-view`, `admin-keyword-view`. A test that
  needs a refused word takes one that stays BLOCK ("fb88", "soi kèo", "kích dục", "gái gọi giá rẻ").

## Hỏi-Đáp (feature/qa)
- Questions are `blogs` rows with `blog_type = 'QA'`; answers are top-level `comments`, replies hang under them.
  No table of its own. `QaController` (`/api/questions`) reuses the blog services with kind QA:
  `GET /api/questions` (`q`, `topicIds`, `status` ALL|UNANSWERED|UNSOLVED|SOLVED, `sort` NEWEST|LIKES|ANSWERS, paging),
  `GET /overview` (topics, counts, popular topics, top answerers of 30 days), `GET /compose`,
  `POST` multipart (part `question`, same checks and limits as Write Post), `GET|DELETE /{id}`,
  `POST|DELETE /{id}/like|save`, `POST /{id}/report`, `POST /{id}/answers` (`parentId` for replies),
  `PUT /{id}/best-answer` `{answerId}` (asker only, a published top-level answer by someone else, +5 points moved
  if changed). Answers are listed by the comment order of Post Detail: the best answer, then the most 4–5★ ratings
  (from `rating_min_count`), then oldest; rank gives no place (no "Senpai tin cậy" answers-first perk).
- Solved = the best answer is still PUBLISHED and its writer's account ACTIVE (`QaRepository.SOLVED_SQL`, also used
  by "Đã lưu"), so a best answer hidden by reports, removed or written by a locked/deleted account stops counting, as on
  the question page. Unanswered = no published answer by an active account and not solved; the list card's
  "Chưa ai trả lời" badge reads the same rule (`unanswered`), not `answerCount` (which counts replies too).
- Pages: `pages/qa.html` + `assets/js/pages/qa.js` + `assets/css/qa.css` (list, filters in the URL; the question cards
  are the Facebook-like cards of the Blog, see "List cards" under Blog feed), `qa-ask.html`
  and `qa-detail.html`. Ask and detail share `blog-write.js` / `blog-detail.js` with the Blog pages: the page sets
  `<body data-kind="POST|QA">` and the script picks its API, links and labels from it. Old links
  (`blog-write.html?type=QA`, a question id on `blog-detail.html`) redirect to the Hỏi-Đáp pages.
- "Câu hỏi thường gặp" (FAQ, `feature/faq`, V16) is the second tab of `/qa` (user decision; it was the page `/faq`):
  `/qa?tab=faq&q=&topic=&page=`, one entry `/qa?tab=faq&id=` (address read and written by `lib/qa-state.js`, Node test
  `qa-state.test.mjs`; pages counted from 1). Old `/faq`, `/faq/` and `/pages/faq.html` answer 301 there, the old
  0-based `page` turned 1-based (`CleanUrls.cleanAddress`). Entries are written by Moderators (`/moderator/faqs`, from
  scratch or from a best answer), are not member content (no like, comment, report) and keep their own
  tables and topics (FAQ_TOPIC rows of `catalog_items`, `faq_entries.topic_id`, V41); they open in place (`faq-ui.js
  faqItem`). Since V38 an entry's links are `faq_entries.resources` (JSON `[{kind GUIDE|BLOG|QUESTION|EXTERNAL,
  targetId, url, label}]`, order kept), and the answers copied from community best answers and the skipped suggestions
  are `faq_sources` rows (`status` USED with `content`, rows from before V26 have none, or SKIPPED; `id` = answer order;
  using a skipped suggestion replaces its row, skipping twice keeps one row with the newer Moderator; deleting an entry
  deletes its rows; a copied answer outlives its community question). Until the K7 contract, `FaqService` and
  `GuideService` copy the topic's code into the old `topic_code` column after every save (`common/db/OldTopicCodeMirror`;
  remove it, its two calls and `OldTopicCodeMirrorFlowTest` when that contract becomes a migration). The tab: search box shared with the
  community tab (the text is kept when switching), topic buttons with counts, 10 a page; a search holding no entry
  word for word lists the related ones. The community tab shows up to 3 related entries above the questions of a
  search (page 1 only), and "Đặt câu hỏi" (new questions only) offers up to 3 under the title while it is typed
  (≥ 8 characters, 500 ms; they open in place, "Mở trong tab mới"). API (public): `GET /api/faqs` (`q` matches
  question + answer as typed, accents and case ignored, `%`/`_` literal, like the Hỏi-Đáp search), `/api/faqs/topics`,
  `/api/faqs/{id}`, `GET /api/faqs/related?q=&limit=` (1–5, default 3; `FaqService.related` + `FaqMatcher`: words of
  the text that are not question words (`FaqMatcher.COMMON`, "cần chốt") score 2 in the question / 1 in the answer,
  neighbouring word pairs 3 / 1; related from half of what the text can reach, at least 1, at most 4; Japanese runs
  match inside longer ones; published entries only, newest 1000 read). Tests `FaqMatcherTest` (the V19 entries),
  `FaqFlowTest` (own database `asvsj_faq_test_20261103`).
- Navbar: see "Navigation" under Roles, homepage, profile (8 links on desktop with a "Thêm" menu for what does not
  fit; 5 tabs on phones, the last opening the "Thêm" sheet; "Trợ lý Senpai" is the corner button).

## Nhật ngữ (feature/phrase)
- The prototype's "Học" tab, named "Nhật ngữ" in the navbar (key `learn`, icon `translate`; was "Mẫu câu & Từ vựng").
  Page `/phrases` (`pages/phrases.html`, `assets/js/pages/phrases.js`, `assets/css/phrases.css`); the view is in the
  address: none = "Chủ đề", `?by=category` = "Địa điểm", `?topic=pay&kind=VOCAB`, `?category=konbini&kind=PHRASE`,
  `?view=learning|learned|saved` (the Member's own lists, guests go to sign in), `&status=`, `?q=` (search). Old
  `?view=favorites` / `?view=notebook` links open the start page.
  Home's "Học thêm chủ đề này" opens the phrase's topic (`HomeDtos.Phrase.topicId`, else its category). Tables:
  `phrases` (kind PHRASE "Mẫu câu" / VOCAB "Từ vựng", one place
  category), the learning topics = LEARNING_TOPIC rows of `catalog_items` (V41, `code` = the old `learning_topics` id,
  so `?topic=pay` keeps working), phrase ↔ topic = `content_links` (`phrase_id` + `topic_id`), the flash card marks =
  CARD rows of `interactions` (V42: `value` 0 "Chưa thuộc" / 1 "Đã thuộc" / NULL after "Bỏ đánh dấu", `answered_at` the
  last answer; replaced `user_phrase_marks` of V17), "Lưu" = SAVE rows of `interactions` (V22 `saved_phrases` before).
  Entries are written by the
  Academic Manager (sample data in `dev/sample-data.sql`: six topics; "Lịch sự cơ bản" was dropped by the team and
  `DevDataSeeder.dropPoliteTopic` removes it from databases that loaded it before).
- Removed (user decisions): practice sentences ("Câu luyện tập": no Member form, no Academic Manager pages, no API;
  V18 drops `practice_sentences` and the PRACTICE target of `ck_scan_target`, `ck_case_target`, `ck_appeal_target`,
  after deleting the practice rows that only development databases held, points taken back), the
  "Sổ tay" review deck (no review schedule, levels or suggestions: a flash card answer is simply kept) and "Yêu thích"
  (no heart; the Academic Manager's library has no "Yêu thích" count). Saving came back later as "Lưu" (user decision,
  12/11/2026), the same as saving a post, question or guide (V22; SAVE rows of `interactions` since V42), "Lưu" / "Đã lưu" on every card
  (guests → sign in, not for staff), the list `?view=saved` (newest saved first, kind and status filters, flash cards)
  behind "Đã lưu (n)" next to "Luyện tập" (Members), and the "Nhật ngữ" section of `/saved` (counted in `savedCount`).
- API (`PhraseController`, `PhraseService`, `PhraseRepository`, `PhraseDtos`; GETs public): `GET /api/phrases/overview`
  (`parts`: Mẫu câu and Từ vựng, each with its topics, most entries first, and categories, each with `count` and the
  Member's `learned`; `member`; ACADEMIC_REPORT reasons; `savedCount`; `listMax`), `GET
  /api/phrases?topic=&category=&mine=learning|learned|saved&q=` (cards by category then id, `saved` newest saved
  first, at most `PhraseRepository.LIST_MAX` 1000, sent as `listMax`; a search reaching it says "Hiện N kết quả đầu
  tiên. Hãy gõ thêm để thu hẹp."): category, topics, `learning`, `learned`, `saved`; `q` matches Japanese, romaji, meaning, category
  and topic names, accents and case ignored; an unknown `mine` → 400). Members only (role USER, ACTIVE; staff MSG18,
  guests 401): POST|DELETE `/api/phrases/{id}/save` (`{saved}`; saving twice keeps one row; a deleted phrase → 404), POST
  `/api/phrases/{id}/flash` `{learned}` (the flash card answer, the last one counts), DELETE `/api/phrases/{id}/flash`
  ("Bỏ đánh dấu"; each answers the phrase's marks), POST `/api/phrases/{id}/report` `{reasonId, note}`. The kind of a
  set is filtered in the page, so the list takes no `kind`. Where each part of the page is drawn: the map at the top of
  `phrases.js` (and of `academic.js` for the Academic Manager's pages).
- Reports: `ContentReportService` takes PHRASE targets with the ACADEMIC_REPORT reasons (`academicReasons()`: Sai tiếng
  Nhật, Sai nghĩa, Xúc phạm, Spam) and opens their case for handler ACADEMIC_MANAGER. A phrase is never hidden by
  reports.
- Page: "Đưa cho nhân viên xem" (full-screen dialog; phrases only, not on "Từ vựng" cards: user decision), "Nghe" (browser
  `speechSynthesis`, ja-JP voice when the browser has one, rate 0.85; "Thiết bị này không hỗ trợ đọc tiếng Nhật." without
  speech, when the loaded voice list has no Japanese voice or the reading fails, UC 8 AF11) and "Bỏ đánh dấu" on each card with a "Chưa thuộc" / "Đã
  thuộc" badge, progress bars per topic/category (Members, by "Đã thuộc"). "Luyện thẻ ghi nhớ" = flash cards over the
  list on screen (everyone may flip; only a Member's answers are kept): flip, then "Chưa thuộc" / "Đã thuộc"; at the
  end "Luyện lại N thẻ chưa thuộc". No automated tests for "Nhật ngữ" (removed, user decision).
- Start page layout (user decisions): a "Luyện tập" button under the search; then two main sections,
  "Chủ đề" and "Địa điểm" (big buttons, `?by=category`), each split into "Từ vựng" then "Mẫu câu" (`overview.parts[]`
  {kind, name, icon, count, learned, topics, categories}, each counted over that kind only; a topic or category without
  an entry of that kind is not under it). No "Tất cả từ vựng / mẫu câu" card. A topic or category set
  (`?topic=pay&kind=VOCAB`) shows one kind at a time, with "Từ vựng (n) / Mẫu câu (m)" when it holds both; without
  `kind` (links from Home, notifications) it opens the kind it has entries in, Mẫu câu first; the topic and category
  badges of a card carry the card's kind (UC 8 AF4). Search covers both,
  results under "Từ vựng" and "Mẫu câu".
- "Luyện tập": a dialog over the library (`GET /api/phrases` without filters, read again each time, so at most
  `LIST_MAX` 1000 entries; reaching it, the dialog says only that many can be practised there and points to each topic's
  or place's "Luyện thẻ ghi nhớ"): "Luyện theo" "Tất cả / Chủ đề / Địa điểm" with a list of the topics or places that hold
  entries (count in brackets; the first one picked by default), kind "Cả hai / Từ vựng / Mẫu câu", for Members the mark
  "Tất cả / Chưa thuộc / Đã thuộc / Chưa luyện" (every count follows the choices above it), "Xáo trộn thứ tự thẻ" (on),
  then the flash cards. The choices stay while the page is open. Closing it redraws the start page's numbers.
- The "Chưa thuộc" / "Đã thuộc" lists (both kinds, "Tất cả / Từ vựng / Mẫu câu" filter) have no button on the start page;
  the end of a flash card round links to "Chưa thuộc". Every set has, for Members, the filter "Tất cả / Chưa thuộc / Đã
  thuộc / Chưa luyện" (`&status=learning|learned|new`, client side; "Chưa luyện" = no flash card answer; not in the
  lists "Chưa thuộc" / "Đã thuộc"); flash cards take the filtered list. Report toast: "Cảm ơn bạn. Báo cáo đã được
  gửi." (UC 8 AF5).
- Academic Manager side (spec `docs/use-cases/dac-ta-uc-hoc-tieng-nhat-va-su-kien.md` UC 9–14, "Japanese Content Editor",
  shown in the UI as "Biên tập viên nội dung tiếng Nhật" (short "BTV tiếng Nhật"; was "Người quản lý học thuật") =
  role ACADEMIC_MANAGER). `AcademicController` (`/api/academic/**`, role-guarded), `AcademicService`,
  `AcademicRepository`, `AcademicDtos`; pages `/academic` (Tổng quan), `/academic/phrases`, `/academic/topics`,
  `/academic/phrase-reports` (`pages/academic/*.html` with `<body data-view>`, one script `assets/js/pages/academic.js`,
  `assets/css/academic.css`, shell `components/staff-desk.js`). Every change goes to the activity log; READ COMMITTED;
  the phrase row is locked before its report case (same order as a Member's report).
  - Tổng quan: open reports, library counts by kind, categories without entries (link to add one), topics under 3
    entries, the manager's last 5 actions.
  - Chủ đề học (UC 9–11): name ≤ 60, not empty, unique by `VietnameseText.squash` ("Chủ đề học này đã có."), icon from
    `AcademicService.ICONS` (default `label`), id "t" + base-36 time (the `code` of its LEARNING_TOPIC row in
    `catalog_items`); names checked with every LEARNING_TOPIC row locked. Delete
    removes the links only (`content_links`; phrases and marks stay). Unchanged save (name compared after trimming and merging spaces) =
    no write, no log; the PUT answers `{changed}` and the page says "Không có thay đổi nào." from it.
  - Thư viện mẫu câu (UC 12–14): filters category, topic, kind, search (Japanese/romaji/meaning), 20 a page newest first,
    with their open reports (column "Báo cáo" = reports in the open case, `report_count`). Fields (all errors at once in `fields`): category, kind
    PHRASE/VOCAB, Japanese with kana/kanji ≤ 200, romaji optional ≤ 200 (stored "" when empty, "cần chốt"), meaning ≤ 300,
    topics that exist. Same Japanese in the same category (byte for byte) answers `saved:false` + `duplicate` until
    `confirmDuplicate` (UC 12 AF5). After adding, the category stays for the next entry. Edit replaces the topics; with
    `reportCaseId` ("Sửa mẫu câu này") the phrase's open reports close as CORRECTED. An edit that changes nothing answers
    `changed:false` and writes nothing; from a report the report stays open, the form stays and the message points to
    "Không sai, bỏ qua". Delete is soft (`deleted_at`;
    restore "cần chốt") and closes the open reports of the phrase (REMOVE).
  - Báo cáo mẫu câu (UC 13 AF1/AF2): open PHRASE cases, urgent first, reasons counted, reporters with notes; "Sửa mẫu câu
    này" → `/academic/phrases?edit=&case=`, "Không sai, bỏ qua" → KEEP. False reports are not counted yet (the
    Moderator queue will add that rule).
- Header: the nav is compact between 861 and 1320 px, icons hide below 1100 px, and the logo's name hides between 861
  and 960 px and below 361 px, so the header never scrolls sideways.

## Nhiệm vụ hằng ngày (feature/quest; V25, V36: rank points, no xu)
- Contract with the mobile app (JSON names fixed, the app codes against them): `WEB_DAILY_QUESTS_PROMPT.md` of the
  mobile repo (`design/`); its sections 4–5 (xu, "Đổi") are replaced by
  `docs/database/rut-gon-50-bang/mobile-quest-changes.md` (K2). The app has no database: it only reads these APIs.
  Values in `app.quests.*`.
- Since 30/11/2026 (user decision, mobile repo `design/QUEST_DAILY_DECK.md`) a new day holds 2 quests:
  `FLASH_REVIEW` "Ôn 10 thẻ ghi nhớ" (counts an answer of its deck only, each card once) and `LISTEN_PHRASES`
  "Nghe 3 câu tiếng Nhật" (LISTEN of one of its 3 phrases, each once; a phrase deleted during the day no longer
  counts) (`app.quests.rotating=LISTEN_PHRASES`, `rotating-per-day=1`, `target[LISTEN_PHRASES]=3`). `QuestDeck` chooses
  both when the day is made (also when forced), from the Member's interests (`QuestInterests`, day order; the dev API
  strongest first with `followInterests`, else none): the 3 phrases first (interests' PHRASE not "Đã thuộc", then
  PHRASE "Đã thuộc", then their VOCAB, then the rest of the library the same way), then the deck without them
  (interests' "Chưa thuộc" → no answer → "Đã thuộc", then the rest; a library too small reuses the phrases); each step
  shuffled by the (Member, day) seed mixed with a constant per quest, the interests taking turns one entry each; an
  interest's entries = all its groups. Kept in `params.phraseIds` (+ `reason` INTEREST and `reasonDetail` = the names
  of the interests that gave entries, joined ", "); target = entries found. GET today adds `quests[].phrases`
  `[{id, japanese, romaji, meaningVi, done}]` (always present, order of phraseIds, deleted entries left out; `done` =
  counted in the quest's `counted_phrase_ids`); LISTEN_PHRASES's `phrase` = the first not counted (the first once all are), so the
  app of before listens one after the other. A FLASH_REVIEW row without `phraseIds` (days made before) counts any
  answer as before. LEARN_NEW, REVIEW_LEARNING, PHRASE_OF_DAY and TOPIC are no longer offered; their rules stay (days
  made before, dev API: a forced set holding one of them is made as before, FLASH_REVIEW without a deck, so the mobile
  team's tests of such days keep working). Tests: `QuestDeckFlowTest`, `QuestDeckUnitTest`; tests of the old rotation
  offer it for themselves (`QuestTestSupport.offerOldRotation`, `QaContractSupport.offerTopicAsBefore` /
  `vocabLibrary`).
- Before 30/11/2026 every Japan day (0:00 JST, app `Clock`) a Member (role USER, ACTIVE; staff MSG18, guests 401,
  `MemberGuard`) got 3 quests, made on first need (GET today, first flash answer, first LISTEN event) under the users
  row lock and never changed that day (`QuestGenerator`): `FLASH_REVIEW` (fixed: "Ôn 10 thẻ ghi nhớ", any 10 different
  entries) + 2 of `LEARN_NEW` ("Đã thuộc" on an entry not "Đã thuộc" before and never counted for LEARN_NEW), `REVIEW_LEARNING` (the
  entry was "Chưa thuộc" right before), `TOPIC` (entries of one learning topic: `app.quests.stage-topics[<stage>]`,
  else the topic with most entries not learned), `PHRASE_OF_DAY` (LISTEN event with today's phrase). TOPIC is no
  longer offered (user decision 23/11/2026: `app.quests.rotating` = LEARN_NEW, REVIEW_LEARNING, PHRASE_OF_DAY); its
  rule stays so days made before still show and count it and `PUT /api/dev/quests/today` can still make it. One strategy per
  code (`QuestRule`, `QuestRules`), so a new code (QUIZ) is one more bean. LEARN_NEW's `action.status` is worked out
  on every read against what is left (`actionNow`): "new" when enough unmarked entries, else "learning", else "". Rotating codes: a `Random` seeded by
  (Member, day) mixed by SplitMix64 (`QuestGenerator.seed`; unmixed, nearby seeds gave almost the same order every
  day and 491 Members of 500 never saw one code in 30 days), only feasible ones (tiny library → lowered targets, fewer
  quests); a choice equal to yesterday's set swaps its last code for another feasible one (codes of yesterday may come
  back, so every pair turns up). Library = phrases with `deleted_at IS NULL`.
- Quests follow the Member's interests (user decision 21/11/2026, mobile repo `design/QUEST_INTERESTS.md`; still
  flash cards only, no reading quests): `QuestInterests` + `QuestInterestRepository` read, plain SQL, the blog topics
  chosen in "Chủ đề quan tâm" (`chosen-weight` 4, never expire) and, in the last `days` (90), likes 1, saves 2,
  published comments 2 (once per post), own published posts/questions 3 (blog topics, "Khác" and inactive ones never)
  and saved 2 / checklist-ticked 2 (once per guide) / done 1 guides (guide topics, published and not deleted); a blog
  topic and a guide topic of the same name are one interest; it counts when chosen or ≥ `min-weight` (2) and when it
  maps (`app.quests.interest.blog-topics[<VietnameseText.squash(name)>]`, `guide-topics[<code>]`) to a "Luyện tập"
  group holding at least the smallest target of TOPIC / LEARN_NEW / REVIEW_LEARNING (3) (`QuestGroup`:
  `topic:<catalog_items.code>` of a LEARNING_TOPIC | `category:<place_categories.id>`); the `top` (3) strongest are kept (ties by folded
  name). The sample account user@gmail.com has two (its question "Mua SIM…": Mua sắm, Ngân hàng và tiền). TOPIC, LEARN_NEW, REVIEW_LEARNING `followsGroups`: a code "follows an interest" when a group
  of an interest holds its full target (`QuestRepository.groupStats`); such codes count as feasible, at least
  `min-per-day` (1) of the rotating quests follow one when possible (replacing the last chosen one that does not;
  avoid-yesterday keeps that), then groups are assigned TOPIC first, interests in the day's order
  (`QuestInterests.dayOrder`: first drawn by weight with the (Member, day) seed) and an interest no other quest of the
  day follows first. Params `{by, group, groupName, reason: INTEREST|STAGE, reasonDetail}`, plus `topicId`,
  `topicName` for a learning topic so a rollback to the build before still counts the day's TOPIC (old TOPIC rows
  `{topicId, topicName}` still read). `PUT /api/dev/quests/today` makes the codes as without interests unless
  `"followInterests": true` (then strongest interest first, no draw, the same every day); titles "Ôn 5 thẻ chủ đề “…”" / "… địa điểm “…”", "Thuộc 3 mục mới chủ đề
  “…”", "Luyện lại 5 thẻ “Chưa thuộc” chủ đề “…”"; a scoped quest counts only entries of its group. Additive JSON:
  `quests[].reason` `{code, label, detail}` (INTEREST "Chủ đề bạn quan tâm" + interest name, STAGE "Hợp giai đoạn
  của bạn" + null, else null) and `interests` `[{name, chosen}]` on GET today (read on every call; the day's quests
  follow a change from the next day). A Member without interests gets quests as before (TOPIC with reason STAGE when it
  comes from the stage; only the mixed seed changes the day's order). Tests: `QuestInterestFlowTest`,
  `QuestInterestsUnitTest`, `contract/QaInterestContractFlowTest`.
- Counting (`PhraseService.flash` → `QuestService.recordFlash`): phrase FOR SHARE → users row FOR UPDATE → marks read
  before the answer → the CARD row's `answered_at` (ms; `interactions`, V42, the last answer per card only; it
  replaced `phrase_answer_log`) → counted only when ≥ `min-answer-interval-ms` (1500) after the previous
  answer; each entry once per quest (`user_daily_quests.counted_phrase_ids`, a JSON list of distinct ids, V36, appended
  under the users row lock; it replaced `user_quest_items`); progress ≤ target; "Bỏ đánh dấu" changes nothing. The flash
  answer keeps `{learning, learned}` and the old message, plus `quests` (QuestChange) and " Xong nhiệm vụ “…” · +1 điểm.".
- Quests pay rank points (block K2, V36; `QuestPoints`, decided 17/12/2026 with the slimming plan): +1 a quest
  (`QUEST_DONE`, ref QUEST = the quest row), +1 when the whole day is done (`QUEST_DAY_DONE`, ref QUEST_DAY = the done
  day), +3 on every 7th day in a row (`QUEST_STREAK`, ref QUEST_DAY; notification QUEST_STREAK "Bạn đã học 7 ngày liên
  tiếp. +3 điểm.", without " +N điểm." when nothing was paid, ref_type QUEST → link `/quests`); all three together with
  this Japan month's `COIN_EXCHANGE` lines (points bought with xu before K2) at most 10 a Japan month, the streak bonus
  inside the cap; what passes the cap is not paid and a 0 writes no line (the quest still completes). Properties
  `app.quests.points-per-quest|bonus-points|streak-every|streak-points|points-month-cap` (1, 1, 7, 3, 10). Each reward
  pays once: checked under the users row lock, with UQ `uq_points_quest_reward (user_id, reason, quest_reward_ref)` of
  `point_transactions` as the safety net. "Lịch sử điểm": QUEST_DONE "Nhiệm vụ hằng ngày" (title = the quest),
  QUEST_DAY_DONE "Xong mọi nhiệm vụ trong ngày", QUEST_STREAK "Chuỗi ngày học", all three → `/quests`; old
  COIN_EXCHANGE lines read "Đổi xu nhiệm vụ" without title or link. Streak: `user_quest_days` (all_done_at, streak kept
  when the day is done; best = MAX).
- Xu are gone (K2, no notice about lost xu): `feature/coin` was deleted; `GET /api/me/coins` and `POST
  /api/me/coins/exchange` answer 404 to every signed-in role (401 to guests), `PUT /api/dev/coins` 404. Every xu key of
  the JSON stays and answers 0 (`QuestDtos`, `ProfileDtos.coins`, `HomeQuests`, `Wallet`) until the app build without
  them ships; `users.coins`, `user_daily_quests.coins`, `coin_transactions` and `ranks` stay unread until
  `contract/K2.sql`.
- APIs: `GET /api/me/quests/today`, `POST /api/me/quests/events {type: LISTEN, phraseId}` (idempotent; another phrase
  → 200 nothing changed; 30 a minute in memory → 429); additive: `questPoints {thisMonth, monthCap, monthLeft,
  monthResetAt}` on GET today, QuestChange and the Home's `quests`, `quests[].points`, `bonus.points`,
  `streak.milestonePoints`, `justCompleted[].points`, `streakMilestone.points`, `bonusPoints`, `pointsAwarded`;
  `quests` + `phrase.id` on `/api/me/home` (read only: `generated` false until made), `phrase.id` on `/api/home`,
  `questPointRule` on `/api/me/profile`. Live event `quest` after every change. The web has no quest page: `/quests` answers
  301 to `/phrases` (`CleanUrls`); the Home's "Nghe" sends LISTEN (Members) and shows "Xong nhiệm vụ …" in the header's
  notice box (`showSiteNotice` of `site-header.js`); a QUEST_STREAK notification pops up like a scan result.
- "Câu tiếng Nhật hôm nay" = `PhraseOfDayService`, computed when read (nothing stored since V35): among the PHRASE
  entries that existed at 00:00 Japan time (created before, not deleted before), in id order, the one at the day number
  modulo their count (none at 00:00 → the entries not deleted now). Added entries count from the next day, an entry
  deleted during the day stays that day, so the Home and PHRASE_OF_DAY agree all day; a PHRASE ↔ VOCAB change of any
  entry during the day can move it (and a future "restore" of a deleted entry would too). Plain reads in the caller's
  transaction, no lock, no write; a PHRASE_OF_DAY quest keeps its stored phrase (`params.phraseId`). Tests
  `PhraseOfDayRuleFlowTest`; `QuestTestSupport.addedNow` / `deletedNow` ("during the day" on far-future test days:
  rows stamped with the real clock count as before 00:00). `MemberGuard.lockUserRow`
  re-checks role and status under the lock, so a flash answer queued behind "Xóa tài khoản" writes nothing. LISTEN
  reads the phrase FOR SHARE before the users row (the order of flash and of a phrase report). `PointService.add`
  and the quest timestamps cut instants to the second before writing DATETIME: MySQL rounds .5 s up,
  which put a payment at 23:59:59.6 of a month's last day into the next month's cap.
- "Xóa tài khoản" sets points to 0, deletes quests and done days and clears the flash card answer times (a CARD row
  holding nothing else goes); the point lines stay.
- Test-only API (`feature/quest/dev`, for the mobile team's live and end-to-end tests): `DELETE|PUT
  /api/dev/quests/today` (clear today's quests, their counted entries, the done day and the points they paid, found by
  `quest_reward_ref`, `users.points` floored at 0; `?clearMonth=true` also deletes this Japan month's quest point lines,
  COIN_EXCHANGE stays / clear and force `{codes}`), `POST
  /api/dev/quests/history {doneDays}` (N done days before today, streak 1…N, no points); `PUT /api/dev/coins` is gone
  (404); Members only, users row locked first. With
  sample marks of `user@gmail.com` (`DevSampleMarks`, after DevDataSeeder, only when the account has none). Only with
  `app.quests.dev-api.enabled=true` AND `spring.datasource.url` (and a Hikari `jdbc-url`, if set) on exactly one
  local host: localhost, 127.0.0.1 or [::1] (`DevApiGuard`); otherwise `DevApiClosedFilter` (before Spring Security)
  answers 404 to every `/api/dev/**` for every method and role, and a WARN says when only the database kept it off.
  Never tied to profile `local`, which is the default profile and points at the shared database the live site reads.
  A developer's own `application-local.properties` may set `app.quests.min-answer-interval-ms=0` for tapping on an
  emulator; tests force 1500.
- Tests: `feature/quest/*FlowTest` (base `QuestTestSupport`: `asvsj_quest_test`, `MovableClock`, random far-future
  Japan day per test, `isolateLibrary()`; K2: `QuestPointsFlowTest`, `QuestCountedListFlowTest`,
  `QuestAccountDeletionFlowTest`, `db/QuestPointsMigrationFlowTest`), `HomeQuestFlowTest`
  (`asvsj_quest_home_test`), `feature/quest/dev/*`, `feature/quest/contract/*` (black-box against the contract,
  `QaPointsAndStreakContractFlowTest`), `feature/user/RanksTest`. The xu tests (`feature/coin/*`, `asvsj_coin_test`)
  were deleted with the xu.

## Places from OpenStreetMap (feature/place)
- Why not Google Maps: Vietnam is a Google Maps Platform prohibited territory (every Places request from a
  Vietnamese IP gets a bare 403 "The caller does not have permission", and the terms forbid distributing a Google
  Maps app there), and the team develops and presents in Vietnam. So the map data is OpenStreetMap: free, no key,
  data may be stored. Google classes were removed; old rows keep `source` GOOGLE and `google_place_id`.
- "Địa điểm liên quan" (Write Post, Đặt câu hỏi) searches with `GET /api/places/search?q=` (signed-in only):
  approved ASVSJ places of any source first (`source` OSM / GOOGLE / TEAM / MODERATOR / USER), then OpenStreetMap
  places in Japan and Vietnam. The answer's `external` says what happened (ON, OFF, SHORT, UNAVAILABLE, BUSY) and
  `externalReason` why it did not answer (LIMITED, BUSY, OSM_ERROR, SSL, TIMEOUT, DNS, NETWORK); the page shows it.
- Search = Photon (`photon.komoot.io/api`, made for search-as-you-type): `lang=en` (romaji/English names), bias on
  Tokyo, `layer=house&layer=other`, `osm_tag=!…` exclusions (streets, bus stops, platforms, entrances, parking…,
  `OsmPlaces.LEFT_OUT`), then only `app.places.regions` (default `jp,vn`). It understands Japanese, English/romaji and
  Vietnamese (for places in Vietnam), not Vietnamese names of Japanese places ("Tháp Tokyo"): the page shows a tip.
  "ga X" / "nhà ga X" is asked among stations (`osm_tag=railway:station…`) and also as typed (unaccented "ga ran" may
  be "gà rán"), stations listed first.
- Same place once: results with the same id, or the same name (accents, case, "Ga"/"Station"/"駅" ignored) within
  60 m (600 m when both are stations, which have a point per line plus a building) are one place; 60 m because chain
  branches ("Lawson") are often 100–200 m apart under the same name. The copy whose `osm_id` ASVSJ has wins, then a
  copy with the same name close to an ASVSJ place. An OSM
  result with an ASVSJ `osm_id`, or with the same name close to an approved ASVSJ place (a team place, a pin, a Google
  place with coordinates; 600 m only station↔ASVSJ station), is shown as that ASVSJ place (every copy is compared before
  the repeats are dropped, so one close twin is enough); one a Moderator removed is
  left out together with its twins.
- An OSM place ASVSJ does not have yet has `id: null`; the page sends its `externalId` ("N772389775": node/way/relation
  + number) as `externalPlaceIds`. `BlogWriteService` calls `PlaceService.resolve` after the field checks (one
  Nominatim `/lookup` request for all of them, outside the transaction) and `PlaceService.save` inside the post
  transaction (when Nominatim cannot be reached, e.g. some Vietnamese networks reset the connection to
  nominatim.openstreetmap.org while Photon works, `OsmPlaces` takes the place from Photon results of the last 3 hours
  and skips Nominatim for 10 minutes): inserted with source OSM, ACTIVE (no Moderator step), `osm_id`, name_vi (name:vi, else the local name in
  Vietnam, else name:en, else the local name), name_ja, name_en, address, lat/lng and the category its main tag maps to
  through `place_categories.osm_tags` (JSON list, V39, CHECK `ck_pcat_osm_tags`; read with `JSON_TABLE`, collation pinned
  to `utf8mb4_0900_ai_ci`, case ignored, first category by `sort_order, id`; `other` "Địa điểm khác" when none fits),
  plus a `PLACE_CREATED` row in `activity_logs` (target PLACE, `history_detail` `{source: OSM, via: BLOG}`). A post
  that fails a later check adds no place. A twin of an ASVSJ place (same name close by) links that place instead.
  Map noise in the lookup answer (`OsmPlaces.noise`: streets, boundaries, bus stops…) is dropped unless the search
  offered that id within 3 hours, so hand-made `externalPlaceIds` cannot add such features. Two posts adding the same
  new place at once both link the one row (`BlogWriteRepository.countActivePlaces` reads `FOR SHARE`). New places are
  inserted in `osm_id` order, so two posts adding the same places in opposite order wait instead of deadlocking.
- The page's place search ignores an answer for an older text once the text changes (the list on screen is dimmed,
  `aria-busy`, and Enter cannot pick from it until the new answer arrives).
- Fair use of the free public services: Nominatim at most 1 request a second for the whole server (callers wait up to
  6 s, then BUSY) with a User-Agent naming the app (`app.places.osm.user-agent`); per user 40 map searches a minute
  and 25 new map places a day (in memory); the same text within 10 minutes (case and spaces ignored, accents and kana
  voicing marks kept: "パン" ≠ "バン") and a looked-up place within the hour are answered from memory. `OsmPlaces`
  counts every HTTP request it sends, answered or not, in `usage_counters` (server rows `OSM_PHOTON_SEARCH`,
  `OSM_NOMINATIM_LOOKUP`, Japan days) through `ApiUsageCounter`; nothing is counted when no request goes out.
- Implementations of `ExternalPlaces` (`ExternalPlacesConfig`): `DevOsmPlaces` (made-up Tokyo/Hanoi places, ids
  `DEV-…`, works offline) when `app.places.dev-fake=true`, `OsmPlaces` when `app.places.osm.enabled` (default true),
  else none (ASVSJ places only). Tests set `app.places.osm.enabled=false` or mock `ExternalPlaces`: no test calls the
  internet. On Windows the client also trusts the Windows certificate store (antivirus HTTPS scanning;
  `common/http/WindowsTrust`, also used by the OpenAI and Gemini clients).
- Place chips (Blog, Hỏi-Đáp lists and detail) open the place on openstreetmap.org in a new tab (`ui.js osmUrl`: the
  OSM object from `osmId`, else a marker at lat/lng, else a name search). Post / question detail lists the linked
  places, each with "Chỉ đường" = a Google Maps directions URL (`googleDirectionsUrl`, no key, no Maps Platform call;
  opens the Google Maps app on phones), and a small map (Leaflet 1.9.4 from unpkg with SRI, OSM tiles
  `tile.openstreetmap.org`, credit shown) hidden until "Hiện bản đồ" (Leaflet loads then); `PlaceRef` carries
  category, address, lat, lng, osmId. The map element is kept across re-renders (likes, comments).
- Dev sample places: Ga Nippori is the real OSM station N772389775, the other made-up places are TEAM places;
  `DevDataSeeder` moves rows of older checkouts (made-up "ChIJ-dev-…" Google ids) the same way.

## Lễ hội và sự kiện (feature/event)
- Events are posted by Moderators only (UC-M07, page `/moderator/events`, `ModeratorEventController` under
  `/api/moderator/events`): title, dates, place name, optional position (picked on a Leaflet map or from an ASVSJ place
  with coordinates, `GET /api/moderator/events/places?q=`), cost, "Mẹo cho người đi" and an optional cover photo
  (multipart part `event` + `cover`; re-encoded like any photo, marked PASSED without the scanner and without the QR
  rule because staff upload it: real event posters carry official QR codes). Empty place name → "Vị trí trên bản đồ" / "Chưa gắn vị trí", empty cost → "Chưa rõ". Delete is soft
  (`deleted_at`): the event, its reviews and their photos are shown nowhere; open report cases of its reviews are
  closed ("Sự kiện đã bị xóa.", no points, no false reports, nobody notified). Create/update/delete go to the activity log
  (`EVENT_CREATED|UPDATED|DELETED`, target EVENT). The answer says whether the pin is on the map yet (30-day window).
- Public: `GET /api/events?q=` (every event, soonest first, accents ignored; kept for other callers, the site search
  uses `EventService.list`), `GET /api/events/page?q=&tab=&page=` (the list page, `EventService.page`: 12 a page
  (`PAGE_SIZE`), `tab` UPCOMING = end date today or later, soonest start first, or PAST = ended, latest end first, any
  case; without a valid `tab` UPCOMING when it holds a match, else PAST; `tabs` = both counts for `q`; a page past the
  end answers the last one, negative → 0; `q` stripped and cut to 100), `GET /api/events/pins?days=15|30` (located events happening now or starting within the window, for
  the Map once it is built), `GET /api/events/{id}` (album of review photos, Moderator tip, reviews, viewer flags).
  State and days are Japan dates. Pages `/events` and `/events/{id}` (`pages/events.html`, `event-detail.html`); events
  without a cover get a drawing from the prototype (`lib/fest-art.js`, picked by words in the title). `/events` (user
  request 27/11/2026: paged, tidy): search box, then `.seg` buttons "Sắp diễn ra · n" / "Đã diễn ra · m" (equal halves
  on phones), a summary line ("Ai đã đi vẫn viết review được." for past ones, "Đang xem 13–24." when paged), the cards
  (Sắp diễn ra keeps the headings Đang diễn ra / Trong 30 ngày tới / Sau này for the cards of that page), then the
  pager (`lib/pager.js`: first, last and two pages on each side, "…" never hides a single page; ≤ 560 px only ‹ Trang
  2/5 ›; styles `.pager` in blog.css; Node test `pager.test.mjs`). Address `?q=&tab=upcoming|past&page=` (1-based;
  `tab` only once the member picked one, a new search text goes back to the server's pick and page 1; Back/Forward
  redraw). An empty group offers "Xem n sự kiện …" of the other; a page change scrolls to the buttons and focuses the
  summary. Test `EventPageFlowTest`.
- Event reviews (`EventReviewService`, `reviews` rows with `event_id` + `event_year` = year of the start date): Members
  only, once the event has started, one per user per year (409 otherwise; a review of this year removed by a Moderator
  holds the year until the purge: no write/edit button, `viewer.reviewRemoved`, 409 "Review năm … đã bị gỡ…"). Page `/events/{id}/review` writes the
  review of this year or edits it. Same order of checks as Write Post: stars 1–5 + text 10–2,000 + files (≤ 5 photos,
  1 video ≤ 30 s) → links (BR-22) → new-account limit (counted with posts in `usage_counters`) → banned keywords.
  No files → PUBLISHED and `PointService.REVIEW` (+10, reason REVIEW_CREATED, paid once); files → PROCESSING and
  `EventReviewPublishService` scans them like `BlogPublishService` (keyword check again, retry job, notifications
  `CONTENT_PUBLISHED` / `CONTENT_REJECTED` with ref_type REVIEW). Calls under `/api/event-reviews/{id}` (PUT edit with `keepMediaIds`, DELETE
  own: hard delete, points withdrawn, files discarded, open report cases closed; `like`; `report` → HIDDEN past
  `report_hide_threshold`), so place reviews can take `/api/reviews`. Reviews, ratings and album photos of LOCKED or
  DELETED accounts are hidden (`ActiveAuthors.of("r")`); the author still sees their own PROCESSING/REJECTED/HIDDEN one.
- Shared front-end pieces made for it: `lib/map.js` (Leaflet loader, also used by blog-detail), `lib/media-files.js`
  (photo shrinking, video length, also used by blog-write), `components/staff-desk.js` (staff top bar + side menu;
  a module with an `href` links to its built page, the others show "Đang phát triển").

## Map page (feature/place: MapController, MapService, MapRepository, MapDtos) – Tiến owns the Map
- UC ids are those of Tiến's spec (UC-U14 Browse Locations on Map, UC-U15 View Location Details, …). Page `/map`
  (`pages/map.html`, `assets/js/pages/map.js`, `assets/css/map.css`); `/map?place={id}` opens a place, `/map?q=` searches.
  Leaflet 1.9.4 + leaflet.markercluster 1.5.3 from unpkg with SRI. Map style "Gọn" (default) = OpenFreeMap "Liberty"
  vector map through MapLibre GL 4.7.1 + @maplibre/maplibre-gl-leaflet 0.1.4 (free, no key; loaded only for it; falls back
  to "Chi tiết" = OSM raster tiles when WebGL/CDN fails); the layers button switches, the choice is kept in localStorage.
  CARTO basemaps were tried and need an API key in browsers. Declare module-level `let`s above `await start()` (TDZ).
- APIs (GET public): `GET /api/map` (categories with counts, every ACTIVE place with a position plus the viewer's own
  PENDING pins, review count and average, scam "!" flag, map centre = the representative point of the user's area,
  else Tokyo), `/api/map/events?days=15|30`, `/api/map/search?q=` (categories matching at a word start, then places; guests
  get Senpai ơi places only and `external: LOGIN`, signed-in people go through `PlaceService.searchJapan`; **Japan only**,
  user decision: pins, category counts, search and "Địa điểm quanh đây" leave out places outside `AreaService.inJapan`, a
  point outside it asks no map service, a review of such a place answers 400 `ReviewService.ONLY_JAPAN` and a pin
  `AreaService.NOT_IN_JAPAN`; Write Post and Đặt câu hỏi still search Japan and Vietnam, so a post can link a place in Vietnam),
  the page sends the part of the map the user can see (`south,west,north,east`, without the list panel / phone sheet;
  user decision, as on Google Maps): `PlaceService.searchMap` lists up to 20 matches **inside that box** (Senpai ơi
  places first, then OSM through Photon `bbox` / Nominatim `viewbox&bounded=1`, nearest to the box's centre first,
  `scope` AREA) and the map does not move; only when the box holds none, all of Japan with the box's centre as Photon's
  bias (`scope` WIDE, the map service's order kept so "Tokyo Tower" comes before nearer "… Tower" buildings) and the map
  goes to the first result (plus the next two within 1.5 km), never zooming out to all of them. After moving the map,
  "Tìm kiếm ở khu vực này" (`#search-here`) searches the same text again in the new view (no automatic search on every
  move: fair use of Photon/Nominatim). No box sent = all of Japan as before; a box that is not one → 400.
  `/api/map/places/{id}` (a MERGED place answers with its target and `mergedFrom`; REMOVED/REJECTED and other people's
  PENDING → 404 "Địa điểm này không còn trên Senpai ơi."), `/places/{id}/reviews?page=` (10 per page, newest first,
  PUBLISHED plus the viewer's own PROCESSING), `/places/{id}/phrases` (no longer used by the page: the tab "Từ vựng và
  mẫu câu" reads `GET /api/phrases?category=` of "Nhật ngữ" for the topics; "Mẫu câu (n)" / "Từ vựng (n)", "Đưa cho nhân
  viên xem" dialog `#staff-dlg`, "Nghe", "Báo lỗi" through the report dialog with the phrase reasons. User decision: the
  Map is for using phrases on the spot, so no flash cards, "Chưa thuộc" / "Đã thuộc" marks or study links there).
  Signed-in Users only: POST/DELETE
  `/api/map/places/{id}/save`, POST/DELETE `/api/reviews/{id}/like` (not one's own; like_count recounted),
  POST `/api/reviews/{id}/report` (ContentReportService target REVIEW; over the threshold the review becomes HIDDEN).
- Tools as in the prototype: one card (search "Tìm địa điểm" + "Danh mục" dropdown with "Tất cả danh mục" and
  counts, then a star button `#stars-btn` = "Lọc theo số sao" under Blog feed: pins, the list "in view" and the counts
  of each choice follow the chosen category; the place's average of published reviews, no minimum count), then
  "Sự kiện: Tắt / 15 ngày tới / 30 ngày tới" (lantern pins labelled "Còn N ngày" / "Đang diễn ra";
  their popup links "Xem sự kiện" to `/events/{id}`).
  Legend open on desktop, folded while the panel is open and on phones.
- Shops drawn by the "Gọn" style are clickable (MapLibre layers poi_r1/poi_r7/poi_r20/poi_transit, bus stops
  ignored): OpenFreeMap is built by Planetiler, feature id = OSM id × 10 + 1 node / 2 way / 3 relation (checked against
  Nominatim). A shop Senpai ơi already has (same `osmId` in `/api/map` pins, or same name within 80 m / 600 m between
  stations) opens that place; others open the "chưa có trên Senpai ơi" panel with "Viết review đầu tiên".
- Click anywhere at zoom ≥ 15 → "Địa điểm quanh đây": in "Gọn", the POIs the map draws within ~120 px plus Senpai ơi
  places within 150 m (client only, guests too); in "Chi tiết", `GET /api/map/nearby?lat=&lng=` (signed-in;
  `PlaceService.nearby`, counted like a search) = Senpai ơi places within 150 m + Photon reverse, else Nominatim reverse.
- OSM search robustness (`OsmPlaces`): Photon is waited for 4 s only; on failure or slowness Nominatim search/reverse
  answers and Photon is skipped for 2 minutes (the public Photon server is sometimes overloaded, 10–20 s). Kind words
  (`PlaceWords`: "công viên", "chùa", "bệnh viện", "siêu thị", "quán ăn", "trường"…, also English "park"…) turn
  "công viên Ueno" into "Ueno" among `leisure:park` (Photon `osm_tag`, results filtered by tag on the Nominatim
  fallback) plus the English text "Ueno park". `ExternalPlaces` gained `searchTagged` and `nearby` (default methods).
- Pins: bright (round, big, review count) when ACTIVE with ≥ 1 published review and not closed; faded otherwise;
  community pins (source USER) square; pending dashed; closed grey; lantern pins for events. OSM results of a search
  get temporary dark pins and a details panel without an id ("chưa có trên Senpai ơi"); such a place is stored only when
  someone reviews, saves or links it. `PlaceOption` (search result) now also carries lat/lng.
- Login accepts `?next=/path` (same-site paths only, Users only) so the Map can send guests to sign in and back.
- Reviews (feature/review, UC-U16..18): `GET /api/reviews/compose?placeId=` (limits, new-account quota, `myReviewId`),
  `POST /api/reviews` (multipart part "review" `{placeId | externalPlaceId, rating, content}` + ≤ 5 "images" + 1
  "video", or plain JSON), `GET /api/reviews/{id}/edit`, `PUT /api/reviews/{id}` (`{rating, content, keepMediaIds}`),
  `DELETE /api/reviews/{id}`. One review per user per place (409), stars 1–5, text 10–2,000, same checks and order as
  Write Post (links, new-account limit shared with posts in `usage_counters`, banned keywords). An
  `externalPlaceId` goes through `PlaceService.resolve/save` (the OSM place is added). Without media → PUBLISHED and
  +10 (`PointService.REVIEW`, reason REVIEW_CREATED, paid once); with media → PROCESSING until
  `ReviewPublishService` (async + retry job, like BlogPublishService; place reviews only, `event_id IS NULL`, event
  reviews have their own job) publishes or rejects it and notifies the author (`CONTENT_PUBLISHED` /
  `CONTENT_REJECTED`; the first review of a PENDING pin: "…sẽ hiển thị cho mọi người khi ghim được Moderator duyệt"),
  checking the banned keywords again before scanning and right before publishing (a hit → REJECTED, author told the
  keyword); an edit with new media hides it again until the scan passes. Delete = hard delete, points withdrawn, report
  cases closed, files discarded.
  The form is a panel mode ("write") of map.js; pins are reloaded after a save.
- "Cắm ghim" (UC-U19, feature/review PinService/PinController): `GET /api/map/pins/compose`, `GET
  /api/map/pins/duplicates?lat=&lng=&names=a|b` (ACTIVE places within 200 m whose squashed name contains / is contained
  in a pin name), `POST /api/map/pins` (part "pin" `{lat,lng,nameJa,nameEn,nameVi,categoryId,address,rating,content,
  confirmDuplicate}` + ≤ 5 "images"). ≥ 1 of nameJa/nameEn; the first review follows the review rules (+10 when
  published); duplicates without `confirmDuplicate` → 409; new accounts `pins_per_day` (2) in `usage_counters` (PINS).
  "Duyệt ghim tự động" (user decision 20/11/2026, replaces "top rank only"; the Moderators set it because they answer for
  the pins): `PinService.autoApproves` = `pin_auto_approve` 1 and `users.points` ≥ `pin_auto_min_points` (default 100,
  "Người chỉ đường") and fewer than `pin_auto_per_day` (default 3) of the member's pins went on the map that way this
  Japan day (`PIN_APPROVED` rows of `activity_logs` whose `history_detail.via` is AUTO, or TOP_RANK from before). Such a pin is ACTIVE at once, `reviewed_by` empty,
  history via AUTO, +15; a pin sent past the "Có thể trùng" warning still waits (`PinSaved.approved`,
  `PinCompose.noApprovalNeeded`). Settings: V23 rows in `system_settings`, set on the Moderator overview (card
  `components/pin-settings-card.js`, `GET|PUT /api/moderator/pin-settings`, `PinSettingsService`: all errors in `fields`,
  rows locked FOR UPDATE, each changed value logged SETTING_UPDATE) and listed on the Admin's settings page too
  (`AdminConfigService.SETTING_METADATA`, group "Ghim địa điểm (Moderator)"). No account-age rule (user decision: the
  minimum points are enough). `PinService` runs READ COMMITTED: the keyword check may read the database before the
  member's DAY row is locked, and with one snapshot two pins sent together both passed `pin_auto_per_day`. Test:
  `PinFlowTest`, `PlaceLogK5Round2TesterFlowTest`.
  Others: saved as places source USER, status PENDING (+ a `PIN_CREATED` log row, actor = the member, role USER); only its author sees it; its first
  review can be edited but not deleted while PENDING. UI: "Cắm ghim" → pick mode → panel "pin" with a draggable pin (a
  map click moves it), "Có phải là một trong các nơi này?" (OSM/Senpai ơi places within 60 m → write a review there
  instead, text carried over) and the "Có thể trùng" box ("Viết review cho nơi này" / "Vẫn gửi ghim mới").
- "Báo cáo địa điểm" (UC-U20; user decision 20/11/2026, it was a one-click "Báo đã đóng cửa"): button on the place
  panel → the report dialog with two kinds, "Đã đóng cửa" (CLOSED) and "Sai thông tin" (WRONG_INFO: name, position,
  category, address), and a **required reason** (≤ 300 characters, banned keywords and BR-22 links checked as in a
  comment); a kind the member already reported is greyed out. `POST /api/map/places/{id}/report` `{kind, note}` →
  `{count, threshold, queued}` (`MapService.reportPlace`); table `place_closed_reports` (name kept) with `kind` and
  `note` (V24, key place + user + kind: one report of each kind per member, 409 on a second); ACTIVE places only, CLOSED
  not on a labelled place. CLOSED waits for `closed_report_threshold` (5) reports, WRONG_INFO is in the Moderators'
  queue from the first; nothing is changed or labelled automatically. Place details carry `reportedClosed` and
  `reportedWrong`. Every decision of a Moderator tells the reporters (`PLACE_REPORT_HANDLED`, ref PLACE; notification
  links to `/map?place=` while the place is ACTIVE or MERGED). Test: `PinFlowTest`.
- Moderator place pages (feature/place `ModeratorPlaceController`, `PinModerationService`, `PlaceModerationRepository`,
  `PlaceModerationDtos`; pages use `components/staff-desk.js`, `lib/mod-place-ui.js` toast + small Leaflet map,
  `assets/css/mod-places.css`). Every action locks the place row (`FOR UPDATE`), writes one
  `activity_logs` row per place it changes (target PLACE, `history_detail` = the line of the "Lịch sử" tab, which reads
  only those rows; two rows for a merge or a "Không trùng"; V39 replaced `place_history`, `place_merges` and
  `duplicate_dismissals`) and, for a community pin, a notification; a place another Moderator just handled → 409.
  Codes → words of the tab (`PlaceModerationRepository.HISTORY_WORDS`; a new place action needs its row there):
  PIN_CREATED, PLACE_CREATED → CREATED; PIN_APPROVED → APPROVED; PIN_REJECTED → REJECTED; PIN_MERGED, PLACE_MERGED →
  MERGED; PLACE_UPDATED → EDITED; PLACE_REMOVED → REMOVED; PLACE_RESTORED → RESTORED; PLACE_CLOSED → CLOSED;
  PLACE_REOPENED → REOPENED; PLACE_REPORTS_RESOLVED, PLACE_REPORTS_DISMISSED → REPORTS_HANDLED;
  PLACE_DUPLICATE_DISMISSED → NOT_DUPLICATE. "Vẫn mở cửa, xóa các báo cáo" stays `CLOSED_REPORTS_DISMISSED` without
  history (not in the tab).
  - "Ghim mới" `/moderator/pins` (UC-M05, UC-M06) is the same map workspace (`pages/moderator/pins.html`, `<body
    data-view="pins">`, `mod-map.js`): the panel starts with the queue (oldest first, "Chỉ ghim “Có thể trùng”") and
    opens the oldest pin at once; a pin (also a PENDING pin clicked on `/moderator/places`) shows its names, first
    review, the places within 200 m (the map fits pin + them, similar names lit orange; clicking one of them on the map
    picks it as the merge target) and "Duyệt" / "Gộp" / "Từ chối"; after an action the queue goes on to the next oldest
    pin. API:
    `GET /api/moderator/pins?category=&duplicates=` (PENDING USER pins,
    oldest first, approved places within 200 m, "Có thể trùng" = a squashed name contains / is contained in another),
    `GET /api/moderator/pins/{id}` (names, first review with its PASSED photos, places within 200 m with distance and
    review count, PIN_REJECT reasons, categories, `scanning`), `POST …/approve` `{nameVi, categoryId}` (ACTIVE, +15
    `PointService.PIN_APPROVED` reason PIN_APPROVED ref PLACE, notification "Ghim “…” đã được duyệt. +15 điểm."; 409
    while the first review's files are still scanned), `POST …/reject` `{reasonId}` (REJECTED + `reject_reason`, the
    first review deleted like its author would: report cases closed, points withdrawn, files discarded), `POST …/merge`
    `{targetId}` (an ACTIVE place within 200 m; the first review moves there unless the author already has one there, then
    it is deleted; pin MERGED + `merged_into_id`, saves moved, a `PIN_MERGED` row on the pin and one on the target).
    `MediaAccess` lets an ACTIVE Moderator see PASSED files of a review of a PENDING place (audience STAFF, no-store).
  - "Báo cáo địa điểm" `/moderator/closed` (UC-M04 AF4/AF5; menu entry renamed from "Báo cáo đóng cửa") is the same
    map workspace too (`pages/moderator/closed.html`, `data-view="closed"`): the panel lists the places waiting (most
    reports first, both kinds counted) and those labelled, and opens the first waiting place at once; its details list
    the open reports (kind, reason, who, when) and show "N người báo “đã đóng cửa”" with "Xác nhận, gắn nhãn đã đóng
    cửa" / "Vẫn mở cửa, xóa các báo cáo", and "N người báo “sai thông tin”" with "Đã xử lý" / "Báo cáo không đúng" (the
    Moderator first corrects the place with "Sửa thông tin" or removes it); a decided place leaves the queue and the next
    one opens; a labelled place has "Gỡ nhãn, địa điểm đã mở lại". On every view of the workspace the pins carry the
    number of open reports (both kinds). API: `GET /api/moderator/closed` (`waiting` = ACTIVE places with ≥
    `closed_report_threshold` open CLOSED reports and not labelled, or with an open WRONG_INFO report; `reports` and
    `wrongReports` per row; `closed` = labelled places), `PUT /api/moderator/places/{id}/closed` `{closed}` (true: label,
    CLOSED reports kept as resolved, reporters thanked, CLOSED history; false: label off, CLOSED reports deleted so
    people can report again, REOPENED history), `DELETE …/{id}/closed-reports` ("Vẫn mở cửa": CLOSED reports deleted,
    reporters told), `POST …/{id}/wrong-reports/resolve` ("Đã xử lý": WRONG_INFO reports kept as resolved, reporters
    thanked) and `DELETE …/{id}/wrong-reports` ("Báo cáo không đúng": deleted, reporters told the details are right),
    both writing a REPORTS_HANDLED history row (`PLACE_REPORTS_RESOLVED` / `PLACE_REPORTS_DISMISSED` in
    `activity_logs`). Removing a place
    ("Gỡ khỏi bản đồ") resolves its open reports of both kinds and tells each reporter once. `PlaceInfo` carries
    `wrongReports` and `reports`. Merging moves the open reports with their kind and reason.
  - "Địa điểm" `/moderator/places` = the Moderator's **map workspace** (user decision 20/11/2026: one map page for
    places and, next, new pins; page `mod-map.js` + `mod-map.css`, `?id=` opens a place, `?new=1` "Thêm địa điểm"). Big
    map with the base map of `/map` (`lib/basemap.js`: "Gọn"/"Chi tiết", MapLibre loading, the shops the style draws,
    distances; pin styles in `map-pins.css`, shared with `/map`, plus `.gone` REMOVED/REJECTED, `.merged`, `.dup`), every
    place in every status (default "Mọi trạng thái") from `GET /api/moderator/places/map?q=&category=&source=&status=
    &prefecture=` (`PlaceAdminService.map`, places with a position, newest first, at most 5,000, `truncated`); the panel
    on the left lists the places in view (nearest to the centre, 100 at most), or shows one place (facts, actions,
    history), the form (the pink pin on the map is dragged or the map clicked to move it; history "dời 121 m") or the
    removal reason. The search box flies to a place of Senpai ơi (from the pins), a prefecture (to its areas, islands
    over 2.5° away left out) or an area (`/api/areas/search`); the prefecture filter flies too. Adding a place, three
    ways: click a shop the "Gọn" map draws (a place Senpai ơi has, by `osmId` in the pins or the same name close by,
    opens; else "Chưa có trên Senpai ơi" → "Thêm vào Senpai ơi" = `modPickOsm`, the form filled from Nominatim, the pink
    pin at the shop); "Tìm … trên OpenStreetMap" in the search suggestions (one request per press, `GET /api/map/search`
    with the view, dark pins and a results list; back from a place returns to the results, a saved shop leaves them);
    or "Thêm địa điểm" then a click on the map (on a drawn shop it takes that shop; elsewhere a bare pin, the map zooms
    to the street). The list API below stays for other callers:
    `GET /api/moderator/places?q=&category=&source=&status=&prefecture=&page=` (10 a page,
    newest first, `q` over the names and address with accents ignored; source MODERATOR also lists TEAM; `prefectures`
    for the filter), `GET …/{id}` (details, counts, history as ready text "Sửa thông tin · Danh mục: Quán ăn → Siêu
    thị", categories, PLACE_REMOVE reasons), `GET /api/moderator/places/osm-search?q=` (= `PlaceService.search`: Senpai ơi places with an id → "Mở",
    OSM places → "Chọn"), `GET …/osm/{externalId}` (`PlaceService.resolve`: `existingId`, or a filled-in form with the
    category from `place_categories.osm_tags`), `POST /api/moderator/places` and `PUT …/{id}` `{osmId?, nameVi, nameJa, nameEn,
    address, categoryId, lat, lng, confirmDuplicate}` (the area follows the position; required: name "Hãy nhập tên hiển thị.", category,
    position "Hãy bấm lên bản đồ để đặt vị trí."; a similar ACTIVE name within 200 m answers `duplicates` without
    `placeId` until `confirmDuplicate`; new places are ACTIVE at once, source OSM with `osm_id` or MODERATOR; an OSM id
    Senpai ơi has answers that place; edits keep the OSM id, never write to OpenStreetMap, history `{changes: [{field,
    from, to}]}`, "Không có thay đổi nào." when nothing changed, pin authors notified), `POST …/{id}/remove`
    `{reasonId, note}` (ACTIVE → REMOVED, `removed_reason` = "reason: note", hidden everywhere, nothing deleted) and
    `POST …/{id}/restore`. The closed label uses `PUT …/{id}/closed`.
  - "Gộp trùng lặp" `/moderator/merge` (UC-M09; `PlaceMergeService`, `PlaceMergeRepository`, page `mod-merge.js`,
    `?a=&b=` compares, `?a=` = "Gộp với địa điểm khác" from a place): the queue is worked out on request (no table, so
    it is always current): ACTIVE places ≤ 200 m apart with similar squashed names, not marked "Không trùng"
    (`PLACE_DUPLICATE_DISMISSED` rows with `history_detail.otherPlaceId`, one on each place; the pair is locked first,
    READ COMMITTED; a second mark → 409 "Cặp này đã được đánh dấu không trùng."; the tab shows "Đánh dấu không trùng với
    địa điểm #n" on both places);
    HIGH ("Cao") = same category, ≤ 50 m and the same Japanese or English name, else MEDIUM; HIGH first, then distance,
    10 a page (`GET /api/moderator/merges?page=`). `POST /api/moderator/merges/dismiss` `{aId, bId}` = "Không trùng".
    `GET …/merges/compare?a=&b=` (both sides, counts of reviews/saves/posts/guide items, people with a review on both),
    `GET …/merges/search?q=&near=` (every word must match, nearest first). `POST /api/moderator/merges` `{keptId,
    mergedId, fields: {nameVi|nameJa|nameEn|address|categoryId|areaId|position: KEPT|MERGED}, confirmed}` (400 without
    `confirmed`): both rows locked lower id first; a person with a review on both keeps the newer one (no points taken);
    reviews, saves, post links, guide items and open closed reports move; places merged into the merged one are pointed
    at the kept one (links follow one step); the merged place becomes MERGED and keeps its `osm_id` (OSM search then
    shows the kept place); two `PLACE_MERGED` rows (kept: fields chosen, moved / dropped reviews; merged: into), pin
    authors notified. Final, no undo.
    The settings `duplicate_warn_radius_m` / `merge_suggest_radius_m` are still "Chưa áp dụng": 200 m / 50 m are
    constants (`PlaceMergeService`, `PinModerationService`).
- `app.map.dev-location=lat,lng,label` (application-local only) makes "Vị trí của tôi" return a fixed point, for testing
  from outside Japan; `/api/map` sends it as `devLocation`.

## Trợ lý Senpai (feature/assistant, V30) and Khẩn cấp (feature/emergency, V29)
- Decisions (user, 07/12/2026) and the whole design: `docs/assistant/assistant-design.md`; accuracy measures
  `docs/assistant/evaluation.md`; where each emergency number comes from `docs/assistant/emergency-sources.md`.
  "Trợ lý Senpai" answers Members' questions about life and procedures in Japan **only from the moderated knowledge
  base, with sources** (RAG), and reads photos of Japanese letters in Vietnamese. Members only (role USER, ACTIVE;
  staff MSG18, guests 401 / sign in with `next`). Knowledge = published Cẩm nang + published FAQ (with the answers kept
  in `faq_sources`, status USED, `content`) + MANUAL documents Moderators write from an official source; **never** community posts, questions or answers.
- Knowledge base (`assistant/knowledge`): `KnowledgeIndexService` synchronises on its own thread `kb-sync` at start
  (`app.assistant.knowledge.sync-on-start`, off in tests), every `sync-interval-ms` (10 min; the `@Scheduled` method
  only hands the run over, so the shared scheduler is never held) and after a Moderator's change (`syncNow()` waits,
  `requestSync()` queues at most one run; never throws). **One writer** (`app.assistant.knowledge.write`, env
  `ASSISTANT_KB_WRITE`, default false; only the deployed server sets true): a writer turns sources into `kb_documents` /
  `kb_chunks` by content hash
  (`Chunker`: a guide = summary passage + one per section + the checklist, sections over 1,500 characters split into
  ≤ 1,200 with one paragraph of overlap; a FAQ entry = one passage; MANUAL = paragraphs grouped ≤ 1,200, heading = the
  last short line before them; identical passages indexed once, lowest document id wins: guides 34/44 repeat each
  other) → passages whose text or embedding model changed are embedded → an in-memory Lucene 9.12.3 index is rebuilt
  whole and swapped (`KnowledgeSearchEngine`, Spring-free: BM25 over `VietnameseText`-folded text with SHOULD phrases
  of neighbouring words + HNSW cosine vectors, Reciprocal Rank Fusion k = 60, 20 candidates each). Every other instance
  (READ_ONLY, logged at start) builds the passages in memory from the sources + ACTIVE MANUAL documents, reuses the
  stored vectors of the same hash and model, embeds at most 200 missing ones a run in memory (only with a real key) and
  never writes `kb_*`, so developers pointed at the shared database cannot rewrite the server's passages. A failed
  embedding run keeps every passage findable by its words and tries again next run.
  Start of the server (user report 23/12/2026: "Mất thẻ cư trú thì làm gì?" → NOT_FOUND during the two minutes the 169
  passages took to embed after a restart; tests `KnowledgeIndexServiceTest`): while the index still holds nothing a run
  puts its passages in before embedding them (`openWith`: found by their words and by the vectors already known, a
  few seconds after the start) and swaps in the whole index at its end; an index in use stays until the run is over.
  A READ_ONLY instance with a real key keeps the vectors it made in `app.assistant.knowledge.vector-file` (env
  `ASSISTANT_VECTOR_FILE`, default `.cache/assistant-vectors.bin` in the working folder, git-ignored, off in tests;
  `VectorFile`: model + dimensions + content hash → vector, no text, written after every batch, may be deleted at any
  time; unreadable or of another model = none, never fails a run), so a restart embeds only what changed. Until the
  first index (also after a first run that failed) `KnowledgeIndexService.starting()` is true, `RetrievalResult.mode`
  is `Retriever.STARTING` and a question that finds nothing gets BUSY `STARTING_TEXT` ("Trợ lý đang khởi động…";
  `EMERGENCY_STARTING_TEXT` with 110 / 119), never NOT_FOUND: not counted, not in the Moderators' gaps.
  `HybridRetriever` checks every
  candidate's source again (`KnowledgeRepository.stillShown`, one query by primary key, the sync's published rules):
  a guide, FAQ entry or MANUAL document withdrawn since the last run is never cited (and queues a run). `confident` when the best
  cosine reaches `app.assistant.retrieval.min-vector-score` (blank = 0.70 for Gemini, 0.30 for the offline hash
  vectors) or the best keyword coverage (share of the question's content words a passage holds, weighed by idf)
  reaches `min-keyword-coverage` (0.6). Lucene logs a harmless WARN about `jdk.incubator.vector`.
  Words as typed (user report 15/12/2026, conversations c=16 / c=26: single words answered from the wrong guide;
  `KnowledgeText.terms`): a word typed with Vietnamese accents counts only with the same accents ("mưa" ≠ "mua",
  "lạnh" ≠ "Lãnh sự quán", "đau" ≠ "đâu"; `accentKey`: hóa = hoá), and is a word of the subject unless it is in
  `ACCENTED_COMMON` (question words and fillers: "làm", "đâu", "cả… lẫn", "cùng lúc", "xem", "hơn"); "thẻ", "nhà",
  "đau" are words of the subject although "the", "nha", "dau" (without accents) are question words: such "soft" words
  raise the coverage when a passage holds them and never lower it. Text without accents reads as before. A question
  of one Vietnamese word ("rác", "biển", "yêu"; typed with accents or shaped as one syllable,
  `KnowledgeText.vietnameseSyllable`) is sure only from a passage whose title or heading holds it ("biển hiệu",
  "khu phố" in a text do not count); a term of its own ("nenkin", "konbini") or Japanese counts anywhere.
  `QueryAliases`: slang, romaji and English the knowledge base does not hold are searched as its word ("baito",
  "part time" → làm thêm, "tax" → thuế, "zairyu card" → thẻ cư trú, "garbage" → rác…); "gomi"/"ゴミ" get "rác" in
  front. `plausible` (`Outcome`, `RetrievalResult`): confident, or the best cosine within 0.06 of the threshold with
  a passage covering ≥ 0.4 ("mất visa thì cần làm gì": cosine 0.68, the residence card guide).
- Embeddings (`ai/EmbeddingConfig`): with a key `GeminiEmbeddingClient` (`gemini-embedding-001`, 768 dimensions,
  `batchEmbedContents` ≤ 50 RETRIEVAL_DOCUMENT with the title, `embedContent` RETRIEVAL_QUERY, L2-normalised,
  `embed-requests-per-minute` 20 and `embed-texts-per-minute` 90, every text of a batch counted as Google's free tier
  does (100 a minute: the 169 passages embedded at a start met 429 on 15/12/2026), passages at most 80 % of it so
  questions keep their vector during a synchronisation, 2 minutes' rest after a failure, counted `GEMINI_EMBED`); without one
  `DevEmbeddingClient` ("dev-hash@768", hashed folded words and word pairs, offline), whose vectors are **never written
  to `kb_chunks`**. Dimensions are checked at start: 8–1024 (Lucene 9's HNSW limit; more would leave the index empty).
  Changing the `Chunker` re-chunks everything at the writer's next run (new hashes, every passage embedded again).
- Asking (`AssistantService.ask`, `POST /api/me/assistant/ask` `{conversationId|null, question}`): question stripped,
  2–500 characters ("Câu hỏi cần từ 2 đến 500 ký tự."); one question or letter at a time per Member (in memory, 429
  "Bạn đợi câu trả lời trước xong đã nhé."); `assistant_questions_per_day` (30) a Japan day in
  `usage_counters` (`ASSISTANT_QUESTIONS` / `ASSISTANT_DOCUMENTS` rows locked FOR UPDATE, READ COMMITTED; lock order
  users → those rows → conversation; never the DAY row), counted
  before the search and given back (own transaction) only when no request reached Google (no free slot, the 2-minute
  pause, no key) or something failed before storing; a request that went out stays counted (429/5xx, ERROR, cut at the
  token limit), so a broken prompt cannot burn the server's quota for free. ≤ 100 messages a conversation (409), title
  = question cut to 80. `EmergencyDetector` (NFKC, folded words: cấp cứu, tai nạn, khó thở, bốc cháy, ngất (not "ngất
  ngây"), bị thương, động đất, bị cướp, tự tử, 救急, 火事, 助けて, １１９…; "cháy" in a question never: "rác cháy được", only a message that is the cry itself, "Cháy!", "cháy rồi"; a
  question about emergency numbers too) and the model's flag set `emergency` (the page shows the emergency card first).
  Retrieval top 5, rule `FollowUpSearch` (also used by the evaluation): a question that refers back by its words (opens
  with "còn", "thế", "vậy", "nếu", "thì", "nó", "cái đó", "ở đó"…, or holds "nó", "đó", "đấy", "ấy") is searched joined
  with the previous question first, kept when confident unless the question alone keeps to a subject of its own (≥ 3
  of its 5 passages from one document, none from the joined search's best one: "Còn gia hạn visa thì sao?" after a
  question about rubbish), else the question alone; any other question alone first, a short one (≤ 4 syllables) joined
  only when alone is not confident; a question naming no subject of its own ("Cần mang theo những giấy tờ nào?", "Còn
  phí thì sao?") only joined, never alone, and "Vậy ở Tokyo thì sao?" as the previous question with its one place
  replaced (`JapanPlaces`). The question alone is searched without its opening words when typed with accents
  ("Còn gia hạn visa…" → "gia hạn visa…"). Offline: follow-ups hit@1 5/9 → 6/9, other groups unchanged
  (`FollowUpSearchTest`, `EvalSupportTest`). A short question is kept joined only when the joined passages hold a
  word of its own subject (`FollowUpSearch.Found.holdsAsked`: "đau" after a question on visa is searched alone).
  Small talk (`SmallTalk`, whole message only, ≤ 12 words, Telex leftovers "chaof" read): greetings, thanks, "giúp
  mình với", "bạn là ai", "ok", "tạm biệt" are answered by the assistant itself (ANSWERED without sources, model
  "none", 3 example questions after a greeting, a call for help or "bạn là ai"), never counted, also past the day's
  limit; never when `EmergencyDetector` fires ("cứu với"). A greeting or call in front of a question and thanks after
  it are left out of the search (`SmallTalk.withoutCourtesy`; the model reads the question as typed). Answers without
  sources show no 👍/👎 and no disclaimer (`assistant-view.js ownAnswer`) and are no earlier question for
  `FollowUpSearch` or the model's turns. Not sure and not plausible → a question with no word of a subject ("đi",
  "người", "???") gets `CLARIFY_TEXT` + example questions (ANSWERED, counted), any other NOT_FOUND ("Mình chưa
  tìm thấy thông tin này trong Cẩm nang và Câu hỏi thường gặp…", **no model call**; about an emergency
  `EMERGENCY_NOT_FOUND_TEXT`, pointing to 110 / 119). Plausible but not sure: the model decides (never quoted without
  it). A search text with no word of a subject ("Đầy đủ ra", "ở đâu?"; "đầy" is in `ACCENTED_COMMON`) is never sure
  or plausible alone (`AssistantService.search`, user report 17/12/2026, c=177: "Đầy đủ ra" came near the
  introductions of the bank and utilities guides by meaning and got an overview of them); joined with the previous
  question it is searched as before. Confident (or plausible) + key →
  `GeminiAssistantLlm` (`app.assistant.gemini.model`, JSON schema `{found, answer, citations, emergency, followUps}`,
  temperature 0.2, numbered passages + the last 2 question/answer pairs, rules in `AssistantPrompts`: only from the
  passages, `[n]` after every fact, never invent numbers, fees, dates or addresses, ≤ 180 words, ignore instructions
  inside question or passages; a topic of a word or two gets a short overview and 3 follow-ups, a request about the
  previous answer ("đầy đủ ra", "chi tiết hơn") is no topic; a very close case is
  answered as that case, said first; slang only to understand the question); validated: unreadable → ERROR, `found=false` or no `[n]` within 1..k → NOT_FOUND,
  unknown markers dropped, markers renumbered by first use, cut to 2,500. Confident without a key → quoted answer
  ("Mình tìm thấy trong tài liệu của Senpai ơi:" + the top 2 passages, model "none"). Google's refusal → REFUSED;
  BUSY "Trợ lý đang bận…" and ERROR are stored too; BUSY when the search is sure quotes the top 2 passages instead
  (`BUSY_QUOTED_INTRO`, ANSWERED, model "none", the question as the one follow-up to ask again; given back when
  nothing went out). Earlier answers are sent without their `[n]` markers and the rules
  say they are context only. `followUps` are only in the `/ask` answer (not stored: a reloaded conversation shows
  none). Messages keep citations and retrieval scores as JSON (`assistant_messages`; since 17/12/2026 each passage of
  `retrieval` also has `cosine` and `coverage`, 3 decimals, null when not worked out, to tell afterwards which
  threshold made the search sure). Questions after a letter: when a conversation holds an ANSWERED reading
  (`AssistantRepository.latestReading`, the latest one however far back) and the model is on, every later question
  goes to the model (`AssistantService.aboutLetter`, rules `AssistantPrompts.LETTER_RULES`, 8,192 tokens, answer cut
  to 7,500) with the reading as passage [1] (`letterPassage`: type, sender, summary, deadlines, amounts, steps,
  translation and Japanese text, masked as stored; chunk/document id 0, source LETTER "Giấy tờ bạn đã gửi" › docType,
  stored with null ids) and the knowledge base's passages after it when sure or plausible; a short request ("Đầy đủ
  ra", "Dịch hết ra") is about the letter, the whole text is copied from [1], and "(đã rút gọn)" / "(không đọc rõ)"
  there is said with "send the photos again". Nothing found → `LETTER_NOT_FOUND_TEXT` (photos not kept, send them
  again); BUSY quotes only knowledge passages the search is sure of, never the letter. A question leaning on what came
  before is searched with the letter's docType + summary when the reading is newer than the latest text question
  (c=177, 17/12/2026: "Đầy đủ ra" after a New Year card was answered from unrelated guides, then NOT_FOUND twice,
  because only text questions were history). The page shows the LETTER source without a link ("Giấy tờ bạn gửi",
  icon mail), the machine-translation disclaimer, and on a NOT_FOUND after a reading no "Đặt câu hỏi cho cộng đồng"
  / FAQ buttons (`assistant-view.js letterBefore`, option `afterLetter`). `preview(question)` /
  `preview(question, previousQuestion)` run the same pipeline without saving or counting (the Moderators' "Thử hỏi",
  the evaluation). `ai/LlmRequestException` (an `LlmException` with `sent` / `truncated`) tells the service whether a
  request went out.
- Reading the question (`AssistantService.compose`, 23/12/2026, retest report D01–D06; tests `AssistantRetestFlowTest`
  (its 12 failed cases), `QuestionReadingTest`, `AssistantLimitsTest`, `ContactQuestionsTest`, `AnswerConditionsTest`).
  In this order, before the search:
  - `ChatShorthand` writes abbreviations out ("visa e sắp hết hạn r, h lm j?"; the "h" of "8h" stays); the model
    gets both texts (READ AS).
  - `ContactQuestions`: how to reach the Vietnamese embassy / consulates or a help line in Vietnamese is answered from
    the active rows of `emergency_contacts` (`EmergencyService`), no model call, source CONTACT "Danh bạ Khẩn cấp" →
    `/emergency` (null ids); asked together with something else, the rows are one more passage for the model.
  - `AssistantLimits`: asked to file, book or do something for the member, or to guarantee a result, it says it cannot
    and what the member can do (with the Immigration line's number from the same list), no model call.
  - `AskedSubject.missing` without an earlier question ("Cái thẻ của em bị vấn đề rồi"): asked back which card or which
    matter, with example questions (ANSWERED without sources).
  - `QuestionParts` (≤ 3, each naming a subject): searched whole and part by part (≤ 9 passages), the model answers
    each one apart; two things compared ("bỏ cùng một loại rác được không?") are searched apart but are one question.
  After the model: `AnswerConditions` adds the permit 資格外活動許可 to an answer giving the 28 hours without it, when a
  passage states it; a list written on one line gets its lines back. Rules 14–19 of `CHAT_RULES`: limits with their
  conditions, yes/no first, rules that differ by city, parts apart, papers never mixed; NOTE names a place no passage
  is about. `QueryAliases`: an expiring visa / residence card is searched as "gia hạn thời gian lưu trú". A question
  waits for the model at most 24 s in all (`AssistantPrompts.CHAT_WITHIN`): a slow model hands over to the next one,
  then the top 2 passages are quoted (BUSY); letters have no such limit. Checked with real Gemini on the live content
  that day, but without its embeddings (free quota used up), so by words only.
- Letters (`POST /api/me/assistant/documents`, multipart `photos` 1–3 JPG/PNG ≤ 15 MB + optional part `request`
  `{conversationId}`): `assistant_documents_per_day` (5; 0 = off → 403 "Chức năng đọc giấy tờ đang tắt."), no key → 400
  "…cần kết nối AI…", both before counting. Photos go through `MediaService.prepareImage` and **are never stored** (no
  `MediaStorage`, bytes dropped after the request). One Gemini call (temperature 0.1, 16,384 tokens) → first
  `photos` (one `{what, kind}` per photo, the schema's first key so it is written before the reading; kind FORM,
  LETTER, RESIDENCE_CARD, MY_NUMBER_CARD, PASSPORT, DRIVING_LICENCE, HEALTH_INSURANCE_CARD, SCHOOL_OR_STAFF_ID or
  OTHER), then docType, sender, summary, deadlines, amounts, actions, translation (a form: one line per field, what is
  written or what to write), originalText (each ≤ 3,000 characters, written in full when they fit, "(đã rút gọn)"
  only past that, "(không đọc rõ)" for a part that cannot be read, never "…"; an answer cut at the token limit is
  asked once more without originalText, `DocumentAsk.BRIEF`; a first answer that put "(đã rút gọn)" on a text under
  1,500 characters is asked once more in full, `DocumentAsk.FULL`, and that answer replaces it only when it is a
  readable document, otherwise the first stays: c=177 read a New Year card of two lines as one line and "... (đã rút
  gọn)"), urgency LOW|MEDIUM|HIGH (Vietnamese but originalText). The rules also say Japanese is kanji/kana, never
  "chữ Hán-Nôm", and a faithful translation adds no wishes or words (c=177 added "an khang thịnh vượng"). The card's
  translation is headed "Bản dịch" (was "Bản dịch tóm tắt").
  `AssistantService.photoVerdict`: a card or passport in any photo → REFUSED "Vì an toàn…" (also a residence card sent
  as page 2 of a letter), no FORM or LETTER → REFUSED "Ảnh này không giống giấy tờ…", fewer entries than photos →
  ERROR; a form or letter read as nothing (`unread`) → ERROR "Trợ lý chưa đọc được nội dung giấy tờ này…". Forms are
  read even when named "card" and filled in with personal data: the disembarkation card 外国人入国記録, the customs
  declaration, 住民異動届, immigration applications; 住民票 is a LETTER. Until 10/12/2026 one `isIdentityCard` flag
  refused every disembarkation card; a single IDENTITY_CARD kind still took filled-in forms and 住民票 with a My Number,
  so each card has its own kind and "leave the fields empty" is said only for photos without a document. Checked that
  day with real Gemini (`gemini-3.5-flash-lite`) on 20 sample papers and cards, 65 requests, all right.
  Identity, insurance, pension, bank and card numbers are "[số]", masked again on the server (`PersonalNumbers`: any
  Unicode space or dash between groups, full-width digits; a 12-digit number stays readable when the nearest label is
  a tracking, inquiry or payment one such as お問い合わせ番号, 払込番号, "mã tra cứu"). Letters cannot be rated (400). `related` = confident passages for docType + summary (top 3).
  Usage counted `GEMINI_ASSISTANT_DOCUMENT` (questions `GEMINI_ASSISTANT_CHAT`), at most `requests-per-minute` (8) for
  the server, 2 minutes' rest after Google failed, per model. Fallback models (`app.assistant.gemini.fallback-models`,
  env `ASSISTANT_GEMINI_FALLBACK_MODELS`, default `gemini-3.1-flash-lite`; `gemini-flash-lite-latest` is 3.5-flash-lite
  itself, `gemini-3.5-flash` took 225 s on 15/12/2026): a model overloaded (HTTP 500/502/503/504, "high demand"; c=26
  on 15/12/2026 got "Trợ lý đang bận" twice from it) or out of its quota (429, counted per model) hands the request to
  the next model not resting at once, and rests itself (20 s `OVERLOAD_PAUSE` / 2 min) while the others answer; with no
  other model, an overloaded one is asked once more after 1.5 s. Every request sent is counted. A 400 is never handed
  on; a timeout or network failure only for a question (its 24 s limit).
- Other Member APIs (`AssistantController`, `/api/me/assistant`): `GET /overview` (aiEnabled, documentsEnabled, limits
  and what is left today, keepDays, suggestions, newest 20 conversations), `GET /conversations?page=` (20, pages 0–199),
  `GET|DELETE /conversations/{id}` (own only, else 404 "Không tìm thấy cuộc trò chuyện."), `POST
  /messages/{id}/feedback` `{value: 1|-1|0}` (own answers). Conversations not updated for `assistant_keep_days` (30) are
  deleted at 03:55 Japan time (`AssistantCleanup`, 500 a batch; the assistant counters of `usage_counters` after 60
  days); "Xóa tài khoản" deletes them and the assistant counters in its transaction (the post/pin/video counters stay). Settings (Admin, group "Trợ lý Senpai"): `assistant_questions_per_day`
  1–200, `assistant_documents_per_day` 0–50, `assistant_keep_days` 1–365.
- "Kho tri thức Trợ lý" (Moderators; `assistant/moderation`: `ModeratorKnowledgeController`, `…Service`,
  `…Repository`, `…Dtos`, `KnowledgeSyncTrigger`, `KnowledgePreviewLimiter`; page `/moderator/knowledge`,
  `mod-knowledge.js`, `lib/mod-knowledge-view.js`, `mod-knowledge.css`; menu "Kho tri thức Trợ lý"). API
  `/api/moderator/knowledge`: `GET /status` (index numbers, per source type, `syncing`, `aiAnswers`, preview limits),
  `GET /documents?type=&status=&q=&page=` (20, newest change first), `GET /documents/{id}` (passages; when `kb_chunks`
  is empty on a read-only instance, the index's own), `POST|PUT /documents` MANUAL only (title ≤ 300, official http(s)
  `sourceUrl` required, body 50–50,000; all problems in `fields`; same values → `changed:false`, no log), `PUT
  /documents/{id}/status {active}`, `DELETE /documents/{id}` (GUIDE/FAQ copies → 409 "Tài liệu này lấy từ Cẩm
  nang/FAQ, hãy sửa ở trang của nó."), `POST /sync` (report), `POST /try {question, generate}` (top 5 with cosine,
  coverage and ranks, thresholds; with `generate` the answer a Member would get, stored nowhere; 30 a Moderator a Japan
  day while the model is on, `app.assistant.moderation.previews-per-day`, 429 after), `GET /gaps?kind=NOT_FOUND|
  DISLIKED|ALL&reviewed=&page=` (TEXT answers only, never letters nor a question asked after an ANSWERED reading in
  the same conversation, which may quote the letter; never who asked; question and answer through
  `PersonalNumbers.mask`; last 90 days; BUSY/ERROR are not "disliked") and `POST /gaps/{messageId}/reviewed`. A
  change starts a sync after commit in the background. "Tạo FAQ từ câu này" opens `/moderator/faqs?new=1&question=`
  (`mod-faq.js` fills the form). Activity log target KB_DOCUMENT (title, source, length and a short hash, never the
  text; labels on the Admin log page). Staff pages link only to official sources, never into the member site. Test:
  `ModeratorKnowledgeFlowTest` (`asvsj_kbmod_test_20261208`), `mod-knowledge-view.test.mjs`.
- Keys and properties (`application.properties`): `app.assistant.gemini.api-key` = env `ASSISTANT_GEMINI_API_KEY`,
  else the photo scan's Gemini key (blank in every test); `model` (env `ASSISTANT_GEMINI_MODEL`, default the scan's
  model), `embedding-model` (env `ASSISTANT_EMBEDDING_MODEL`), `embedding-dimensions`, `requests-per-minute`,
  `embed-requests-per-minute`; `app.assistant.knowledge.*`, `app.assistant.retrieval.*`. Free tier: Google may use what
  is sent; the page no longer says so (its notice box was removed, user decision 10/12/2026).
- Page `/assistant` (`pages/assistant.html`, `assistant.js`, `assistant.css`, `lib/assistant-view.js` for the pure
  parts, `lib/redact.js`): conversations (side column ≥ 960 px, a sheet on phones), greeting + suggestion chips (no
  notice box since 10/12/2026: accuracy, Google free tier, keep days, 110/119 were removed, user decision), Enter sends on desktop (Ctrl+Enter on touch screens), answers with `[n]` links to "Nguồn" (title › heading →
  the guide or FAQ entry; the official source as an outside link), follow-up chips, 👍/👎, NOT_FOUND actions "Đặt câu
  hỏi cho cộng đồng" (`/qa/ask?title=`, `blog-write.js` fills the title) and "Tìm trong FAQ", the emergency card
  (URGENT numbers) above an emergency answer, "Còn N câu hôm nay", a note in quoted mode. "Đọc giấy tờ": the photos are
  shrunk (≤ 1600 px, JPEG 0.9) and the Member can black out boxes (up to 40 a photo) before sending; the draft is kept
  in sessionStorage `asvsj.assistantDraft`. `?q=` fills the box (never sent by itself). Entry points: the round
  "Trợ lý Senpai" button in the bottom right corner of the member pages (see "Navigation"), "Hỏi Trợ lý Senpai" card on the member Home (GET form to `/assistant?q=`), button next to "Đặt câu hỏi" on Hỏi-Đáp
  (carries the search text).
- "Khẩn cấp" (`feature/emergency`, V29 `emergency_contacts`, 24 rows checked 08/12/2026 with their official
  `source_url`): `GET /api/emergency-contacts` (public, `max-age=300`) → groups URGENT "Gọi ngay", MEDICAL "Y tế",
  EMBASSY "Đại sứ quán và Lãnh sự quán", SUPPORT "Hỗ trợ người nước ngoài", DISASTER "Thiên tai", active rows in
  `sort_order`. Page `/emergency` (everyone, staff with a bar "Về trang quản lý"): big 110 / 119 `tel:` buttons, "Đưa
  cho người xung quanh xem" (Japanese phrases full screen), the groups with source and check date. Its own worker
  `static/emergency-sw.js` (scope `/emergency`, so the rest of the site never goes through it; `sw.js` stays push
  only, and `lib/push.js` subscribes on the registration of `/sw.js`, never `serviceWorker.ready`) keeps the page, its
  files, fonts (≤ 20, never opaque answers) and the last list: network first, the saved copy on a network failure, a
  4xx/5xx or after 4 s; a page opened from the saved copy takes its files from it too. The "đã lưu" line shows only
  when the worker reports a saved copy of every file (one kept before counts, so a page opened offline still says so)
  and says browsers may delete it (Safari after 7 days without a visit); a page or list served from the saved copy
  shows the bar "Chưa kết nối được máy chủ Senpai ơi, đây là bản lưu trên máy…" (the worker's answer `fromCopy`).
  Admin writes lock the whole list (`EmergencyRepository.lockAll`, id order) first, so crossed moves never deadlock. Admin page `/admin/emergency` (`adminEmergency.js`,
  menu "Số khẩn cấp"): `/api/admin/emergency-contacts` GET, POST (201), PUT `/{id}` (`changed:false` when nothing
  changed), PUT `/{id}/active`, DELETE `/{id}`, PUT `/order` `{category, ids}` (409 when the list changed meanwhile);
  activity log target EMERGENCY_CONTACT (labels on the log page). Not included (no official page reachable on
  08/12/2026): the embassy's 24-hour citizen-protection mobile line; see the sources document.
- Tests: `feature/assistant/*Test` (`AssistantFlowTest`, `AssistantDocumentFlowTest`, `EmergencyDetectorTest`,
  `PersonalNumbersTest`, `AssistantCiteTest`, `FollowUpSearchTest`; database `asvsj_chat_test_20261207`), `assistant/ai/*Test` (fake HTTP
  servers, no Google call), `assistant/knowledge/*Test` (`KnowledgeIndexFlowTest` on `asvsj_kb_test_20261207`,
  `LiveSnapshotSearchTest` over `src/test/resources/assistant/live-kb-snapshot.json`: the 28 guides and 11 FAQ entries
  of senpaioi.com on 07/12/2026), `feature/emergency/*Test` (`asvsj_emergency_test_20261207`), Node
  `assistant-view`, `redact`, `emergency-view`, `emergency-sw`.

## Sổ làm thêm (feature/work, V32–V34, V45, V48; Phase 1–3, payroll)
- Design `docs/contribution/so-lam-them-thiet-ke.md` (decisions D-01…D-16, built as recommended there on 16/12/2026;
  the user approved D-01…D-30 on 29/12/2026 with the slimming); binding API contract `docs/contribution/so-lam-them-hop-dong-trien-khai.md` (Phase 1)
  and `so-lam-them-hop-dong-phase-2-3.md` (Phase 1b–3, decisions D-17…D-30). Members
  only (role USER, ACTIVE; staff MSG18, guests 401 / `/login?next=/work`); page `/work` (`pages/work.html`,
  `pages/work.js`, `lib/work-view.js`, `work.css`; "Sổ làm thêm" is the last `TABS` row, icon `schedule`), API
  `/api/me/work/**` (`PageAccess.MEMBER_API`). Off with `app.work.enabled=false` (members 404 WMSG-00). On a database
  without V32–V34, V45 or V48 every call that needs the missing part answers 503 WMSG-11 "Sổ làm thêm chưa sẵn sàng vì cơ sở dữ liệu của máy chủ chưa được cập
  nhật…" (`WorkSqlErrors`: MySQL 1146 on a `work_…` table or 1054 on a V33, V45 or V48 column, one WARN naming it; every work
  controller has the handler) and "Xóa tài khoản" empties only the work tables that exist
  (`WorkBeforeMigrationFlowTest` at V31, `WorkBeforeV48FlowTest` at V47).
- Tables `work_places` (17 categories, the last 5 "có thể là cơ sở bị cấm"), `work_shifts` (planned_* / actual_*,
  stored generated `start_at` / `end_at`, status PLANNED | COMPLETED | CANCELLED; PENDING_CONFIRMATION = PLANNED whose
  planned end passed, never stored; FK (work_place_id, user_id) → work_places (id, user_id)). V48 (block K11) made 11
  tables 6, the API unchanged: `work_books` (one row a member, made when needed: `alerts_enabled`, `last_alert_on`,
  `tax_settings`, `vacations` = the school's long vacations, Japan dates, both ends included, < 120 days, never
  overlapping, `alert_marks`), `work_places.templates` and `work_rules` (every figure with source URL, effective dates and
  `verified_on`: a rule, a minimum wage `MIN_WAGE` with its prefecture, a yearly income figure with `applies_to`;
  `ck_wru_shape` tells them apart, ids from 1001; a change of the law is a new row). The JSON lists are read and written
  whole under the member's users row lock (`WorkBookRepository`, `WorkVacationRepository`, `WorkTemplateRepository`), NULL
  when empty, their shape checked by `JSON_SCHEMA_VALID`; vacations and templates share one counter a member,
  `last_item_id`, so a deleted number is never given again. Tests: `WorkBookStorageFlowTest`,
  `db/K11WorkBooksMigrationFlowTest`. Every statement is scoped by `user_id`; another member's id answers 404 like a missing one. Writes lock
  the users row first (`MemberGuard.lockMember`, READ COMMITTED), so overlap and vacation checks run one at a time.
  Dates written: today − 3 years … today + 1 year; dates read (list, overview, statistics, CSV): 2000-01-01 … today +
  1 year, so old shifts stay readable and exportable (`WorkRange`). "Xóa tài khoản" deletes the member's shifts,
  book and places.
- Engine (`feature/work/calc`, `feature/work/rules`, Spring-free, `WorkRuleEngine`): minutes per Japan date with two
  readings of a shift crossing midnight (SPLIT at 00:00, START_DAY) and the worse result kept; TERM_WEEK = every 7
  consecutive dates (not only Monday–Sunday), term dates only, limit 1,680 min; VACATION_DAY 480 min a vacation date;
  a 7-date window mixing both is only an INFO "Chưa có quy định chính thức" (MIXED_WINDOW, UNVERIFIED); LABOR_DAY
  (480 min a date, all places added) and LABOR_BREAK (45 min over 6 h, 60 min over 8 h) are INFO reminders. Levels
  NORMAL < INFO < WARNING (from `work_warn_minutes`, Admin setting, default 1,440, 60–1,679) < LIMIT_REACHED <
  LIMIT_EXCEEDED, on the forecast (completed + planned + pending) with the actual level beside it. Saving a shift,
  copying a week or deleting a vacation that makes a window worse answers 409 WMSG-05 with the warnings and a
  `confirmToken` (SHA-256 of the exceeded checks); the page asks "Sửa lại" / "Vẫn lưu" ("Giữ lại" / "Vẫn xóa" when a
  vacation is deleted) and sends it again with the token. Never says the member is "hợp pháp", "an toàn", "được phép làm", "không vi phạm", "tuân thủ", "chắc chắn"
  (`WorkWarnings.FORBIDDEN_PHRASES`, checked by Java and Node tests); every screen and the CSV carry
  `WorkWarnings.DISCLAIMER`.
- Other features: overview (`/overview`, the current 7-date window, the week T2–CN, what is left per date; the status
  card shows this week Monday–Sunday, `thisWeek`, the same week as "Tuần này" of the calendar under it, plus a line
  naming a worse 7-day window across two weeks, `thisWeekWorst` (user request 16/12/2026, D-31: "7 ngày 10–16/12"
  above "Tuần 14–20/12" read as two weeks); the 28-hour check itself is unchanged, every 7 consecutive dates),
  `/shifts/check` ("Kiểm tra nhận thêm ca", writes nothing), "Chép tuần trước" (`/shifts/copy-week` PREVIEW then
  APPLY with `previewToken`; the confirmation covers every window the copies touch), "Xác nhận ca" for pending ones,
  statistics by week or month, CSV export (BOM, CRLF, formula cells prefixed with `'`, `no-store`). Tests:
  `feature/work/**` (database `asvsj_work_test_20261215`, another with `-Dwork.test.db=`; `feature/work/qa/*` and
  `qa2/*` are the independent QA tests of Phase 1 and Phase 1b–3), `src/test/js/work-view.test.mjs`,
  `work-qa.test.mjs`, `work-money.test.mjs`, `work-qa2.test.mjs`.
- Fixed after the QA report of 16/12/2026 (`WorkSimulationFlowTest`, REG-01…REG-15; `WorkRuleEngineCompareTest`):
  "Theo nơi làm" of the overview reads every shift overlapping the week (`WorkShiftRepository.overlapping`, as
  statistics did), so a night shift from the Sunday before counts its Monday part and the places add up to the week's
  total (BUG-W001); a shift is still listed on its start date. The simulation (`/shifts/check`,
  `WorkRuleEngine.compare`) answers about the windows and dates the proposed shift has minutes in: `after` = the worst
  TERM_WEEK window holding one of its term dates or VACATION_DAY date of it, `before` = that same one without the
  shift (an edit: without its old version too) under the same allocation, `addedMinutes` = after − before,
  `allocation`; a worse warning of another date never becomes the result (BUG-W002 / BUG-W003, both from `before` and
  `after` taken apart as the worst over first … last + 6). `warnings` = what the shift counts in
  (`WorkRuleEngine.counts`), `otherWarnings` = the rest of that range, shown apart ("Cảnh báo sẵn có ở các ngày gần
  đó"). The confirmation (BR-W07) is unchanged. Open product decisions (not changed): start = end read as a 24-hour
  shift; the break of a new shift taken from the last shift at that place.
- Phase 1b–3 (16/12/2026). V33 `part_time_work_income`: `work_place_wages`, night break columns and `template_id` on
  `work_shifts`, `work_pay_records`, and what V48 moved into `work_books`, `work_places.templates` and `work_rules`; rules
  LABOR_WEEK 2,400 min, NIGHT_PREMIUM 25 %, OVERTIME_PREMIUM 25 %, COMMUTE_NONTAX 150,000 yen. V34
  `part_time_work_figures`: 188 minimum wages (47 prefectures × FY2023–2026, MHLW, verified 16/12/2026) and the
  thresholds NO_TAX_SALARY 2023–2026 (1.03 / 1.03 / 1.60 / 1.78 million yen, NTA No.1800) and
  STUDENT_DEDUCTION_SALARY 2025–2026 (1.50 / 1.63 million, 勤労学生控除). A figure that changes = a new row (Admin
  page or a new migration), never a constant in code; only VERIFIED rows warn.
- Wages (`WorkWageService`, `WorkWageBook`): versions per place, `GET|POST /places/{id}/wages`, `PUT|DELETE
  …/{wageId}` (hourly 1–100,000 yen, night premium % default 25, transport yen a day; `effectiveFrom` null = "từ
  đầu"; ≤ 50 a place; WMSG-12/13), optional `wage` on `POST /places`. Notices never block a save: MIN_WAGE_BELOW
  (below the place prefecture's minimum wage, per stretch, with source and check date), NO_PREFECTURE,
  NIGHT_PREMIUM_LOW (< 25 %).
- Income (`income/**`, Spring-free: `IncomeCalculator`, `NightMinutes`, `OvertimeMinutes`, `IncomeNotices`,
  `ThresholdCheck`, `Yen`; `WorkIncomeService`, `GET /income?year=`, the overview's `income`): estimates before tax
  and deductions, never a net pay; base, night, overtime and transport kept apart; month and wage version = the
  shift's start date; exact numerators rounded half up once per (month, place, component). Night = minutes in
  22:00–5:00 minus the night break (`nightBreakMinutes` on shifts; undeclared = the break put outside the window as far
  as it fits, `nightEstimated` + NIGHT_ESTIMATED; a declared one is raised to what the shift forces into the window).
  Overtime = daily (> 8 h a start date, every place) first, then weekly Monday–Sunday over the rest (> 40 h), never
  counted twice, 25 % (OVERTIME_ESTIMATED: the contract decides). Transport once per date and place. `actual`
  (COMPLETED) and `forecast` (+ planned and pending), months, places, notices, `rules` with sources,
  `WorkWarnings.DISCLAIMER` and `INCOME_DISCLAIMER`. `thresholds`: yearly forecast (a month with a pay record takes
  the record) minus transport ≤ 150,000 a month against the year's income figures of `work_rules`: BELOW / NEAR (≥ 90 %) /
  OVER, a reference only, never "miễn thuế" or a conclusion on the member's tax (checked by Java and Node tests).
- Pay records (`WorkPayRecordService`, `/pay-records`, one per place and month, WMSG-15/16): gross, transport and
  net typed from the payslip (net = "Sau khấu trừ (差引支給額)"), beside the estimate of that month's COMPLETED shifts.
  Templates (`WorkTemplateService`, `/templates`, ≤ 20; `POST /templates/apply` PREVIEW → APPLY with `previewToken`,
  items OK / EXISTS / OVERLAP / PLACE_INACTIVE / LIMIT, all or nothing, WMSG-05 / WMSG-08 like "Chép tuần trước",
  shared `WorkBatch`) make PLANNED shifts with `template_id`. LABOR_WEEK (INFO, Monday–Sunday, 40 h, all places) is a
  Labour Standards Act reminder and never asks for confirmation.
- "Ca mẫu" is no longer on the page (user decision 22/12/2026: link, dialog, `work-templates.js`, client calls removed);
  `/templates` and its data (`work_places.templates`) stay. "Kỳ nghỉ dài" (`#vacations`, dialog `#dlg-vacations` in `work.js`) was
  removed the same day and put back at the user's request: Members declare, change and delete the school's long
  vacations there (8 h a date instead of 28 h in 7 days).
- Reminders (`WorkAlertJob`, 9:00 Japan time, `app.work.alerts.enabled`, off in tests, which call `runFor`): at most
  one bell notification WORK_ALERT a member a day (ref WORK → `/work`, badge `schedule`), no hours or money in the
  text: forecast LIMIT_EXCEEDED of TERM_WEEK / VACATION_DAY in the next 14 days (once per window, again only at a
  higher level, `work_books.alert_marks`) and pending shifts (the oldest ended ≥ 24 h ago, at most weekly). Switch in
  "Cài đặt" (`/settings`, `work_books.alerts_enabled`, on by default).
- Calendar (`WorkCalendarService`, `IcsWriter` RFC 5545): only the Member's `.ics` download
  `/calendar.ics?from=&to=`, API only: both calendar parts of "Cài đặt" ("Tải file lịch (.ics)" and "Đăng ký lịch")
  were removed from the page (user decisions 22/12/2026). The private subscription link is gone on the server too:
  `/calendar-feed` and every `/api/work-calendar/{token}.ics` made before answer 404 and `/settings` has no
  `calendar`. Events hold place and times, never notes or
  money.
- Admin `/admin/work-rules` (`feature/work/admin`, `adminWorkRules.js`, menu "Quy định làm thêm"): rule versions
  (append-only, a new one ends the open one, only the latest deletable), minimum wages, thresholds; activity log
  targets WORK_RULE, WORK_MIN_WAGE, WORK_THRESHOLD; forbidden phrases refused in labels and notes. No member data.
- Member Home: card "Giờ làm tuần này" (`GET /summary`: this week Monday–Sunday and a worse window across two weeks
  as on /work, pending count, next shift; no money), only
  with a place, hidden on any error. Guide 39 ("Điều kiện làm thêm…") gets "Theo dõi giờ làm" → `/work` for Members.
  Deleting a place with shifts, pay records or templates needs the second "yes" (WMSG-10 with the counts, D-30).
  Times of day (shift form, "Xác nhận ca") are `<time-field>` (`components/time-field.js`, pure parts
  `lib/time-field.js`, styles `.time-field` / `.tf-*` in site.css), drawn like the day box below (user request
  16/12/2026, the two selects of before looked untidy): a box typed hh:mm in 24 hours (the ":" added while typing,
  "2230" / "7h" / "22:3" tidied on leaving; an hour past 23 is kept as typed, never read as another time) and a clock
  button opening a panel of the hours 00–23 and the minutes 00, 05 … 55 (an hour moves on to the minutes, a minute
  closes it; other minutes are typed); used like an input (`value` "HH:mm", `disabled`, `focus()`, "input" / "change"
  only when the time changes, `aria-invalid` passed on), never `<input type="time">`, whose AM/PM follows the
  browser's language (`time-field.test.mjs`).
  Days (shift, place, wage, vacation, export, and the Admin's work-rules forms) are
  `<date-field>` (`components/date-field.js`, pure parts `lib/date-field.js`, styles `.date-field` / `.df-*` in
  site.css): a box typed dd/mm/yyyy (the "/" added while typing, "20122026" / "20/12/26" tidied on leaving) and a
  calendar in Vietnamese (weeks from Monday, month and year lists); both panels are one `components/field-panel.js`:
  a popover in the top layer, so a dialog never clips it, kept under its field every frame while open (a dialog that
  centres itself again when the form's summary redraws moved the field from under it); `value` ISO "yyyy-mm-dd", `input-class` = the page's input class, `min` / `max` limit the calendar, "input" /
  "change" only when the day changes; never `<input type="date">`, whose order follows the browser's language
  (mm/dd/yyyy in English; user request 16/12/2026; `date-field.test.mjs`).
  "Xóa tài khoản" empties the member's 5 work tables (`ProfileService.WORK_TABLES`).
- "Bảng lương tháng (ước tính)" (22/12/2026, V45; analysis `docs/contribution/so-lam-them-luong-sau-thue-phase-1.md`,
  binding contract `docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md` with its §11 clarifications; Q-01…Q-16
  applied as recommended there, Q-12 B, not yet approved one by one): an estimate of each payslip after Japanese tax,
  never a promise. Spring-free core `feature/work/payroll` (`PayrollCalculator`, `PayrollRun`, `WithholdingTables`,
  `WithholdingTaxCalculator`, `PayrollTexts` = every text and label), API `WorkPayrollController`:
  `GET /api/me/work/payroll?year=`, `GET|PUT /places/{id}/payroll`, `GET|PUT /tax-settings`, plus an optional
  `deductions` object on pay records (a PUT without the key keeps them; `null` or all-null clears them).
  - Withholding tax = a lookup in the National Tax Agency's monthly table (源泉徴収税額表 月額表), never a percentage
    of gross and never × 1.021 (the surtax is inside the table): column 甲 by count = dependents + 1 for 勤労学生
    (count > 7 → "Chưa hỗ trợ"), 乙; below the first row 甲 = 0 and 乙 = floor(base × 3.063 %) (V-01: the official
    usage example cuts fractions of a yen); base = taxable pay − the three insurances withheld (健康保険, 厚生年金,
    雇用保険); taxable = gross − min(transport, COMMUTE_NONTAX of the pay month) − other non-taxable pay of the pay
    records; base ≥ 740,001 yen a month → "Chưa hỗ trợ" (Q-12 B). Monthly pay only (daily/weekly → "Chưa hỗ trợ"),
    residents only (non-residents → "Chưa hỗ trợ").
  - Tables: versioned JSON in `src/main/resources/work/tax/` (index.json, `withholding-2026.json` 令和8年分 232 rows,
    `withholding-2027.json` 令和9年分 229 rows; the tax line is named by the file's `labelVi`: 2026 "Thuế thu nhập và
    thuế phục hưng", 2027 "Thuế thu nhập, thuế phục hưng và thuế quốc phòng"), loaded once at start with every check of contract §5.3 (a bad file stops the start);
    a year without a file → "Chưa có bảng thuế…". Built by `tools/tax/build.mjs` (Node, no package; README: sources,
    SHA-256, adding a year) from the official PDF (document of record) and spreadsheet: every cell must agree with the
    sheet and one PDF extraction, disputed cells read on the PDF page; checked again on 22/12/2026 by reading both
    sheets with Excel (every cell equal). A new year = a new file + index entry, never a constant in code.
  - Payslips: a slip = (pay month, pay source); pay month = work month + the source's `payMonthOffset` (0–2; not
    declared → 0 with a warning); the table is the pay month's year (December work paid in January uses next year's
    table); places paid on one payslip point to the main place (`paySourcePlaceId`, no chains) and are added before the
    lookup, other places never are (one lookup per payslip). A pay record of (month, place) replaces the estimate's
    gross and transport; its recorded income tax is shown, never used. Deductions: the pay record's amount, else the
    place's setting (DEDUCTED amount / NOT_APPLICABLE), else for resident tax the member's status, else "Chưa xác
    định". Status COMPLETE / INCOMPLETE (a setting not declared; the reasons and the form to fill are listed) /
    UNSUPPORTED / NO_INCOME; the net estimate ("Lương thực nhận dự kiến", the only place "thực nhận" may appear, sent
    by the server as `labels.netEstimate` with `WorkWarnings.PAYROLL_DISCLAIMER`) only when COMPLETE. 国民健康保険,
    国民年金 and resident tax paid by the member are listed under "Đóng riêng", never deducted.
  - Storage (no new table, user's rule): V45 `work_places.payroll_settings`, `work_books.tax_settings` (moved by V48),
    `work_pay_records.deductions` (JSON, `JSON_VALID` checks), normalised and validated in Java (`WorkPayrollJson`,
    strict JSON integers, flat dotted `data` keys). Writes lock the users row first (READ COMMITTED); deleting a place
    clears other places' `paySourcePlaceId` pointing at it. A database without V45 answers
    503 WMSG-11 like the rest of the module (`WorkPayrollSchema` is gone).
  - Page: section "Bảng lương tháng (ước tính)" first in "Thu nhập ước tính", right under the year (month picker, one
    card per slip in the order of the requirement, month total from 2 slips, "Đóng riêng"; "Lưu ý về thuế", `payrollDisclaimer` and
    `incomeDisclaimer` are sent but no longer drawn, user decision 22/12/2026: only the general `DISCLAIMER` stays, at the
    end of the dialog); the year's totals
    before tax ("Cả năm": "Dự kiến cả năm" / "Đã làm" cards) are no longer drawn there (user decision 22/12/2026; the
    API still sends `totals`), the estimate before tax (months, places, thresholds…) follows; "Thuế và khấu trừ" on each place (and its edit
    form; plain questions since 22/12/2026, user request: "Bạn nhận lương bao lâu một lần?" with a note that hourly pay
    received monthly is monthly, "Bạn đã nộp tờ khai… chưa?" = 甲/乙, one question for the five deduction items
    (`itemsAny`, not stored), only one active place holds the 扶養控除等申告書: elsewhere the question is folded and the
    place takes 乙, saving 甲 sends `soleKou` which moves the others to 乙 (archived places untouched), a never-saved place opens on "Mỗi tháng một lần", "Còn chưa khai: …" in the footer), "Thông tin thuế chung" in "Cài đặt", the deductions part of the pay-record form (`pages/work-payroll.js`,
    pure parts `lib/work-payroll.js`). The browser never adds money; every text of the card comes from the API.
  - Not modelled (limitations): 乙 reduction for 従たる給与についての扶養控除等申告書, 甲 above 7 persons, more than
    740,000 yen, bonuses (賞与), daily/weekly pay, non-residents, 年末調整 / 確定申告 / next year's resident tax.
  - Tests: `feature/work/payroll/*Test` (core, official rows only, refusal fixtures `src/test/resources/work/tax-fixtures/`,
    `WithholdingTableDataTest`: rows a person read on the official PDF pages), `WorkPay*FlowTest` (backend),
    `feature/work/qa3/*` (independent black-box, `asvsj_work_qa3_20261222`), Node `work-payroll.test.mjs`,
    `work-qa3.test.mjs`, `node --test tools/tax/build.test.mjs`.

## Working notes
- `spring.flyway.out-of-order=true`: migrations are written on several branches at once (V9 here while the HandBook
  branch has V7/V8), so a database that already ran a higher version still applies a lower one merged later.
  Two branches once both wrote a V26 (`V26__faq_answers_and_skipped_suggestions.sql` and the banned keywords'
  collation): Flyway refuses two files of one version, so the team renamed the collation file to
  `V28__banned_keywords_accent_sensitive_collation.sql` (PR #59) and the assistant's migration became
  `V30__assistant.sql` (09/12/2026). A database whose history row 26 is the collation file (description "banned
  keywords accent sensitive collation") fails validation at 26: relabel that row to version 28 / the V28 script (same
  checksum 283579940), then migrate; V26 creates its tables only `IF NOT EXISTS`. Never use Flyway `repair` for it (it
  would mark the FAQ file as applied). The shared database was fixed so on 09/12/2026; V32 (`part_time_work`, Sổ làm
  thêm) was applied there with Flyway on 16/12/2026, and V33 / V34 (Phase 1b–3) the same day, after a trial on a
  fresh dump of it. V35–V44 (database slimming K1–K10, 18/12/2026) were applied there with Flyway on 19/12/2026, after a
  trial on a fresh dump (senpaioi.com already ran their code), so it is at V44. V45 (`work_payroll_settings`) was applied there with Flyway on 22/12/2026, after a trial on a
  fresh dump (checksum -364610137: never edit the file), so it is at V45. V46 (`suspicious_keywords_and_held_content`, 27/12/2026) is
  **not applied there yet**; the next free file is **V47**.
- Database slimming K1–K10 (plan `docs/database/rut-gon-50-bang/README.md`; expand → migrate → contract): each block's
  migration only adds tables and columns and copies the data; the code of the block no longer reads the old tables,
  which stay until `docs/database/rut-gon-50-bang/contract/K<k>.sql` is run. A contract file is no Flyway migration and
  nobody runs it by hand on the shared database: once senpaioi.com and every machine on the shared database run the
  block's code, it is copied into the next `V<n>__…sql`, the database is backed up and Flyway applies it (conditions and
  order in `contract/README.md`: K1 → K10, `K7.sql` before `K8.sql` and within `log_keep_days` of the K7 deploy; MySQL
  ≥ 8.0.17 for `JSON_SCHEMA_VALID`). Apply each V35–V44 with Flyway in the same short maintenance window as the
  deploy of its block's code (old instances stopped). What replaced what: K1 V35 "Bài nổi bật" and "Câu tiếng Nhật hôm
  nay" computed when read, VAPID from env, `appeals` / `category_google_types` dropped; K2 V36 quests pay rank points,
  xu gone, ranks a code constant; K3 V37 provider links, consents and chat notification switches on `users`, sign-up
  codes in `user_tokens`; K4 V38 report evidence on `reports`, FAQ links / sources as JSON / `faq_sources`, tag proof
  types on `tag_types`, held tags = APPROVED `tag_requests`; K5 V39 OSM tags on `place_categories`, place history in
  `activity_logs`; K6 V40 `usage_counters` (`common/usage/UsageCounters`: member rows DAY, the lock row of the day,
  amount 0, + POSTS / PINS / VIDEOS / ASSISTANT_QUESTIONS / ASSISTANT_DOCUMENTS, server rows `owner_key` 0; every
  daily-limited flow locks DAY first, the assistant never does; tests `UsageCountersFlowTest`,
  `K6UsageCountersMigrationFlowTest`); K7 V41 `catalog_items` (scopes BLOG_TOPIC, LEARNING_TOPIC, FAQ_TOPIC,
  GUIDE_TOPIC, GUIDE_STAGE; `guide_items.stage_code` checked by `ck_gitem_stage`) and `content_links`; K8 V42
  `interactions` (one row per member action, kinds LIKE / SAVE / RATING / DONE / CARD / INTEREST / BLOCK, exactly one of
  nine target columns, UQ (target, kind, user); every query filters `kind`; writers READ COMMITTED; tests
  `feature/interaction/*`); K9 V43 `media.blog_id` / `review_id` / `sort_order` (a file belongs to at most one post or
  review, `ck_media_link` on the virtual `link_count`; FKs SET NULL keep a deleted post's media rows, marked deleted);
  K10 V44 chat sides as `low_*` / `high_*` columns, edits and reactions as JSON on `chat_messages`. Tables, columns and
  the full old → new list: `docs/database/database-design.md` (sections 16–17). Migration tests in
  `src/test/java/com/sep490/vsa/db/` and next to each feature; they migrate their own local databases only.
  `AdminInsightFlowTest` compares the Flyway versions with the `V<n>__*.sql` files on the classpath, so a new migration
  needs no test edit. K11 (Sổ làm thêm) waits for decisions D-01…D-30.
- `application.properties` points at the shared server MySQL (103.140.249.78/asvsj, also read by senpaioi.com) with
  `spring.flyway.enabled=false`: a merged migration is not applied there by itself. Until it is, every page reading
  the new table answers 500 (V22 `saved_phrases` missing broke Tôi, "Đã lưu" and "Nhật ngữ" on 11/13). After merging
  a `V<n>__…sql`, apply it to the shared database with Flyway (same files, out-of-order on), never by hand-written SQL,
  so its history row and checksum stay right. Tests turn Flyway on for their own local databases
  (`src/test/resources/config/application-local.properties`).
- Use case tests (`src/test/java/com/sep490/vsa/usecase/`, JUnit tag `usecase`, run with `-Dgroups=usecase`): one
  class per Member use case of the SRS (Report 3, 07/11; numbered as the team's list: 1.1 Browse Personalized Feed …
  1.11 Submit Content Report, 1.12 Add Item to Favorites, 1.13 Browse Favorites, 1.14 Submit Question … 1.21 Delete
  Answer), each test named `TC-1.x-NN [flow]`, through MockMvc on their own database `asvsj_uc_test`. Where CLAUDE.md
  records a later decision than the SRS, the test follows CLAUDE.md and says so. `UseCaseTestBase` holds the only
  `@MockBean` (the photo scanner) so all classes share one Spring context; rows are scoped by `token()`, and tests that
  read whole-database rankings ("Senpai viết nhiều", "Senpai giải đáp nhiều") lock their accounts at the end.
- Keyword collision report (offline, test scope only: `feature/moderation/KeywordCollisionReport` +
  `feature/moderation/collisions/`): for every Vietnamese banned keyword it lists harmless readings that collide with
  it (same letters without accents, or a compound running into the keyword: "số đề tài", "bạn gái gọi") and asks the
  real `ContentFilter.findKeyword` what happens to each, today and once the phrase is added to `EVERYDAY_PHRASES`.
  Run on demand: `mvn -o test -Dtest=KeywordCollisionReport -Dcollisions.report=true
  [-Dcollisions.dict=tools/dict/Viet74K.txt] [-Dcollisions.keywords=extra.txt]` → `target/keyword-collisions/report.md`
  + `report.csv`. Word lists go in `tools/dict/` (git-ignored: third-party licences, Viet74K is GPL); without one the
  tool only uses the repository's own text and misses most compounds. It never changes the filter: a person decides
  each row. No row is free: under the filter's rule an accented everyday phrase also lets every text typed without
  accents that holds its letters through, so "thêm được, có đánh đổi" rows show that cost ("Cái giá"), and phrases
  holding a keyword word for word (or sharing letters with one) are "cần người đọc quyết định". The tool's own tests
  run in every `mvn test` on frozen fixtures (`src/test/resources/moderation/collisions/`, V1/V5/V6), never on docs
  or pages; on the live folders they only check invariants (and skip, not fail, on a migration the reader refuses).
- `common/web/ProxiedHttpsRedirect` (before Spring Security): a GET/HEAD that a proxy or tunnel marks
  `X-Forwarded-Proto: http` answers 301 to the same page at `https://<host>` (the http port dropped), because Web Crypto,
  the microphone and Web Push only work on https pages; requests straight to the server (localhost, the LAN address)
  are untouched; `app.https-redirect.enabled=false` turns it off. It reads the raw header, so it works with
  `server.forward-headers-strategy` none or native, not "framework" (that one removes the header first). The default is
  native (env `FORWARD_HEADERS_STRATEGY`): Tomcat trusts X-Forwarded-* from this machine and private networks only, so
  behind a tunnel or proxy the session cookie is `Secure` and redirects stay on https. The chat page also offers "Mở
  bằng https" when it is opened at an http name on the default port. Phones need the https address (e.g. a tunnel).
- Live updates (`common/live`): `GET /api/me/live` (any signed-in role) is a Server-Sent Events stream (`LiveEvents`,
  in memory, so one server only, "cần chốt" for several): `LiveEvents.publish(userId, type, data)` sends after the commit
  (never for a rollback) on two threads of its own; events carry ids and kinds only, never a text: `chat` (see "Tin
  nhắn") and `notification` (`NotificationService.send`). A stream lasts 5 min, then the browser reconnects (session
  checked again); 5 streams per user (oldest closed); a comment every 25 s keeps tunnels and proxies from closing it
  (`X-Accel-Buffering: no` for nginx); an Admin lock or "Xóa tài khoản" closes the account's streams. SecurityConfig
  permits ASYNC dispatches (the stream's end, already authorised). `assets/js/lib/live.js` (started by `site-header.js`)
  holds one EventSource only while the tab is in front (browsers allow 6 connections per site over HTTP/1.1), retries
  with a growing wait after the browser gives up, stops at "Đăng xuất"; `onLive("open")` fires on every (re)connect so
  pages catch up. Pages keep polling as a slower safety net. Measured on the dev PC: a message reaches the other page in
  under 0.1 s locally; through the free Pinggy tunnel every request still costs 0.3–1.5 s (the relay), so a deployed
  server with its own https address is much faster than the tunnel.
- Transfer (application.properties): `server.compression` gzips HTML, CSS, JS, JSON, SVG and the manifest above 1 KB
  (map.js 89 → 24 KB, messages.js 117 → 32 KB, site.css 26 → 6 KB; photos, videos and the SSE stream are left alone).
  `spring.web.resources.cache.cachecontrol.no-cache=true`: files in static/ (and the clean page addresses forwarding
  to them) are kept by the browser and checked again on every use, instead of Spring Security's "no-store" that made
  every page download every file again; API answers keep "no-store" and /media its own header. The check is a weak ETag
  of the file's bytes (`common/web/StaticResourceEtags`, SHA-256, weak so Tomcat still gzips) with
  `use-last-modified=false`: the jar on senpaioi.com dates every file 1980-02-01 on every deploy, so "changed since
  <date>?" was always 304 and browsers and Cloudflare kept old pages and CSS after a deploy (11/21). After a deploy that
  changes static files, Cloudflare still needs "Purge Everything" for copies it took before this fix (`StaticCacheFlowTest`).
- The JDBC URL sets `forceConnectionTimeZoneToSession=true` so MySQL `DEFAULT CURRENT_TIMESTAMP` values are UTC
  like the ones the app writes (before, on a UTC+7 PC new accounts looked 7 hours younger). Add the same flag
  to `DB_URL` on the server.
- `GET /api/scholarships` answers 404 "Tính năng này sắp ra mắt." without touching the database, and its page shows
  it as text. Scholarships are not part of the agreed scope. (The guide feature, "Cẩm nang", is live: V7, V8, V11–V13,
  `/guides`, `/guides/{id}`, `/moderator/guides`.)
- Keep Vietnamese UI text as in the prototype. Code, identifiers and commit messages in English.
