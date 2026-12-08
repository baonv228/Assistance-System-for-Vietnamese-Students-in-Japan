-- =====================================================================================================================
-- Đề xuất rút gọn database: 87 bảng (V1–V26) xuống 59 bảng.
-- CHƯA áp dụng vào repo. Mỗi khối "V27 … V34" dưới đây sẽ thành một file Flyway riêng khi code của khối đó đã sửa
-- xong (cùng một pull request). Không sửa migration cũ; áp vào database chung chỉ bằng Flyway, sau khi sao lưu.
-- Đã chạy thử từ đầu đến cuối trên MySQL 8.0.46: V1–V26 + dữ liệu mẫu (dev/sample-data.sql) + dữ liệu thử cho mọi
-- bảng bị gộp; số dòng trước/sau khớp (xem README.md, mục "Kết quả chạy thử").
-- Ghi chú: ON DELETE CASCADE dùng được trên cột có CHECK; ON DELETE SET NULL thì không (MySQL lỗi 3823).
-- =====================================================================================================================


-- =====================================================================================================================
-- V27  Bỏ 5 bảng không dùng hoặc không cần lưu                                                     87 → 82
-- =====================================================================================================================
-- appeals: chức năng khiếu nại đã bỏ. category_google_types: Google Maps đã thay bằng OpenStreetMap.
DROP TABLE appeals;
DROP TABLE category_google_types;

-- place_merges: chỉ được ghi, không ai đọc. Lựa chọn từng trường được giữ lại trong place_history (dòng MERGED của
-- địa điểm bị gộp; mỗi địa điểm chỉ bị gộp một lần).
UPDATE place_history h
JOIN place_merges m ON m.merged_place_id = h.place_id AND h.action = 'MERGED'
SET h.detail = JSON_SET(COALESCE(h.detail, JSON_OBJECT()),
                        '$.keptPlaceId', m.kept_place_id,
                        '$.fieldChoices', m.field_choices,
                        '$.movedReviews', m.moved_reviews);
DROP TABLE place_merges;

-- featured_snapshots: "Bài nổi bật" tính trực tiếp khi đọc (trang chủ đã làm vậy).
DROP TABLE featured_snapshots;

-- web_push_keys: cặp khóa VAPID chuyển sang biến môi trường VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY.
-- TRƯỚC KHI CHẠY: chép đúng hai giá trị đang có sang môi trường của server (đổi khóa = mọi trình duyệt đã đăng ký
-- ngừng nhận thông báo). Không đưa khóa bí mật vào repo.
DROP TABLE web_push_keys;


-- =====================================================================================================================
-- V28  Gộp cài đặt 1–1 vào users, gộp hai loại mã xác thực                                       82 → 79
-- =====================================================================================================================
-- user_auth_providers → users.google_id / users.facebook_id (mỗi tài khoản có tối đa một Google và một Facebook).
-- Khóa dưới đây làm migration dừng nếu có tài khoản nối hai tài khoản Google (hoặc hai Facebook).
ALTER TABLE user_auth_providers ADD UNIQUE KEY uq_one_per_provider (user_id, provider);
ALTER TABLE users
  ADD COLUMN google_id          VARCHAR(255) NULL AFTER password_hash,
  ADD COLUMN facebook_id        VARCHAR(255) NULL AFTER google_id,
  ADD COLUMN chat_email_enabled BOOLEAN      NOT NULL DEFAULT TRUE AFTER report_muted_until,
  ADD COLUMN chat_push_enabled  BOOLEAN      NOT NULL DEFAULT TRUE AFTER chat_email_enabled,
  ADD CONSTRAINT uq_users_google   UNIQUE (google_id),
  ADD CONSTRAINT uq_users_facebook UNIQUE (facebook_id);
UPDATE users u JOIN user_auth_providers p ON p.user_id = u.id AND p.provider = 'GOOGLE'   SET u.google_id = p.provider_user_id;
UPDATE users u JOIN user_auth_providers p ON p.user_id = u.id AND p.provider = 'FACEBOOK' SET u.facebook_id = p.provider_user_id;
DROP TABLE user_auth_providers;

-- chat_notify_settings → users.chat_email_enabled / chat_push_enabled (không có dòng = bật, nay mặc định TRUE).
UPDATE users u JOIN chat_notify_settings s ON s.user_id = u.id
SET u.chat_email_enabled = s.email_enabled, u.chat_push_enabled = s.push_enabled;
DROP TABLE chat_notify_settings;

-- email_verification_codes + user_tokens → verification_tokens.
-- Mã đăng ký gắn với email (chưa có tài khoản); link xác thực / đặt lại mật khẩu gắn với user_id.
CREATE TABLE verification_tokens (
  id                 BIGINT       AUTO_INCREMENT PRIMARY KEY,
  purpose            VARCHAR(20)  NOT NULL,
  email              VARCHAR(255) NULL,
  user_id            BIGINT       NULL,
  secret_hash        CHAR(64)     NOT NULL,            -- SHA-256 của mã hoặc của token trong link
  attempts           TINYINT      NOT NULL DEFAULT 0,
  expires_at         DATETIME     NOT NULL,
  verified_at        DATETIME     NULL,
  ticket_hash        CHAR(64)     NULL,                -- vé một lần sau khi nhập đúng mã đăng ký
  ticket_expires_at  DATETIME     NULL,
  used_at            DATETIME     NULL,
  created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_token_ticket (ticket_hash),
  KEY ix_token_email (email, purpose, created_at),
  KEY ix_token_user (user_id, purpose),
  KEY ix_token_secret (secret_hash),
  CONSTRAINT ck_token_purpose CHECK (purpose IN ('REGISTER', 'VERIFY_EMAIL', 'RESET_PASSWORD')),
  CONSTRAINT ck_token_owner   CHECK ((email IS NOT NULL) + (user_id IS NOT NULL) = 1),
  CONSTRAINT fk_token_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;
INSERT INTO verification_tokens (purpose, email, secret_hash, attempts, expires_at, verified_at, ticket_hash,
                                 ticket_expires_at, used_at, created_at)
  SELECT purpose, email, code_hash, attempts, expires_at, verified_at, ticket_hash, ticket_expires_at, used_at, created_at
  FROM email_verification_codes ORDER BY id;
INSERT INTO verification_tokens (purpose, user_id, secret_hash, expires_at, used_at, created_at)
  SELECT purpose, user_id, token_hash, expires_at, used_at, created_at FROM user_tokens ORDER BY id;
DROP TABLE email_verification_codes, user_tokens;


-- =====================================================================================================================
-- V29  Mọi loại báo cáo về một hệ thống report_cases / reports                                   79 → 77
-- =====================================================================================================================
-- place_closed_reports → report_cases (PLACE_CLOSED / PLACE_INFO) + reports.
-- Hai loại đích vì reports chỉ cho một người báo một lần trong một hồ sơ, mà một thành viên được báo cả "Đã đóng cửa"
-- lẫn "Sai thông tin" cho cùng địa điểm.
ALTER TABLE report_cases DROP CHECK ck_case_target;
ALTER TABLE report_cases ADD CONSTRAINT ck_case_target
  CHECK (target_type IN ('REVIEW', 'BLOG', 'COMMENT', 'PHRASE', 'MESSAGE', 'PLACE_CLOSED', 'PLACE_INFO'));
ALTER TABLE reason_options DROP CHECK ck_reason_scope;
ALTER TABLE reason_options ADD CONSTRAINT ck_reason_scope
  CHECK (scope IN ('REPORT', 'ACADEMIC_REPORT', 'PIN_REJECT', 'PLACE_REMOVE', 'PLACE_REPORT'));
INSERT INTO reason_options (scope, label, sort_order) VALUES
  ('PLACE_REPORT', 'Đã đóng cửa', 1), ('PLACE_REPORT', 'Sai thông tin', 2);

INSERT INTO report_cases (target_type, target_id, handler_role, report_count, status, decision, handled_at, created_at)
  SELECT target_type, place_id, 'MODERATOR', COUNT(*), status,
         IF(status = 'OPEN', NULL, 'CORRECTED'), MAX(resolved_at), MIN(created_at)
  FROM (SELECT IF(kind = 'CLOSED', 'PLACE_CLOSED', 'PLACE_INFO') AS target_type, place_id,
               IF(resolved_at IS NULL, 'OPEN', 'RESOLVED') AS status, resolved_at, created_at
        FROM place_closed_reports) x
  GROUP BY target_type, place_id, status;
INSERT INTO reports (case_id, reporter_id, reason_id, note, created_at)
  SELECT c.id, p.user_id, r.id, p.note, p.created_at
  FROM place_closed_reports p
  JOIN report_cases c ON c.target_id = p.place_id
                     AND c.target_type = IF(p.kind = 'CLOSED', 'PLACE_CLOSED', 'PLACE_INFO')
                     AND c.status = IF(p.resolved_at IS NULL, 'OPEN', 'RESOLVED')
  JOIN reason_options r ON r.scope = 'PLACE_REPORT'
                       AND r.label = IF(p.kind = 'CLOSED', 'Đã đóng cửa', 'Sai thông tin');
DROP TABLE place_closed_reports;

-- chat_report_evidence → hai cột của reports (mỗi báo cáo có tối đa một chứng cứ).
-- Trước đây chứng cứ tự mất khi tin nhắn bị xóa (CASCADE); nay khóa ngoại SET NULL, code phải tự xóa
-- evidence_plaintext trong trường hợp đó.
ALTER TABLE reports
  ADD COLUMN evidence_message_id BIGINT     NULL AFTER is_false,
  ADD COLUMN evidence_plaintext  MEDIUMTEXT NULL AFTER evidence_message_id,
  ADD CONSTRAINT fk_report_evidence FOREIGN KEY (evidence_message_id) REFERENCES chat_messages(id) ON DELETE SET NULL;
UPDATE reports r JOIN chat_report_evidence e ON e.report_id = r.id
SET r.evidence_message_id = e.message_id, r.evidence_plaintext = e.plaintext;
DROP TABLE chat_report_evidence;


-- =====================================================================================================================
-- V30  Thích, Lưu, Ảnh/video đính kèm: mỗi loại một bảng ("exclusive arc")                       77 → 71
-- =====================================================================================================================
-- Mỗi loại đối tượng một cột; CHECK bắt đúng một cột có giá trị. Giữ khóa ngoại, xóa lan và chống trùng.
CREATE TABLE likes (
  id          BIGINT   AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT   NOT NULL,
  blog_id     BIGINT   NULL,
  comment_id  BIGINT   NULL,
  review_id   BIGINT   NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_like_blog (user_id, blog_id),
  UNIQUE KEY uq_like_comment (user_id, comment_id),
  UNIQUE KEY uq_like_review (user_id, review_id),
  KEY ix_like_blog (blog_id),
  KEY ix_like_comment (comment_id),
  KEY ix_like_review (review_id),
  CONSTRAINT ck_like_target CHECK ((blog_id IS NOT NULL) + (comment_id IS NOT NULL) + (review_id IS NOT NULL) = 1),
  CONSTRAINT fk_like_user    FOREIGN KEY (user_id)    REFERENCES users(id)    ON DELETE CASCADE,
  CONSTRAINT fk_like_blog    FOREIGN KEY (blog_id)    REFERENCES blogs(id)    ON DELETE CASCADE,
  CONSTRAINT fk_like_comment FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE,
  CONSTRAINT fk_like_review  FOREIGN KEY (review_id)  REFERENCES reviews(id)  ON DELETE CASCADE
) ENGINE=InnoDB;
INSERT INTO likes (user_id, blog_id, created_at)    SELECT user_id, blog_id, created_at    FROM blog_likes    ORDER BY created_at;
INSERT INTO likes (user_id, comment_id, created_at) SELECT user_id, comment_id, created_at FROM comment_likes ORDER BY created_at;
INSERT INTO likes (user_id, review_id, created_at)  SELECT user_id, review_id, created_at  FROM review_likes  ORDER BY created_at;
DROP TABLE blog_likes, comment_likes, review_likes;

CREATE TABLE saved_items (
  id          BIGINT   AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT   NOT NULL,
  place_id    BIGINT   NULL,
  blog_id     BIGINT   NULL,                             -- bài viết hoặc câu hỏi
  guide_id    BIGINT   NULL,
  phrase_id   BIGINT   NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_saved_place (user_id, place_id),
  UNIQUE KEY uq_saved_blog (user_id, blog_id),
  UNIQUE KEY uq_saved_guide (user_id, guide_id),
  UNIQUE KEY uq_saved_phrase (user_id, phrase_id),
  KEY ix_saved_user (user_id, created_at),
  KEY ix_saved_place (place_id),
  KEY ix_saved_blog (blog_id),
  KEY ix_saved_guide (guide_id),
  KEY ix_saved_phrase (phrase_id),
  CONSTRAINT ck_saved_target CHECK ((place_id IS NOT NULL) + (blog_id IS NOT NULL) + (guide_id IS NOT NULL)
                                    + (phrase_id IS NOT NULL) = 1),
  CONSTRAINT fk_saved_user   FOREIGN KEY (user_id)   REFERENCES users(id)       ON DELETE CASCADE,
  CONSTRAINT fk_saved_place  FOREIGN KEY (place_id)  REFERENCES places(id)      ON DELETE CASCADE,
  CONSTRAINT fk_saved_blog   FOREIGN KEY (blog_id)   REFERENCES blogs(id)       ON DELETE CASCADE,
  CONSTRAINT fk_saved_guide  FOREIGN KEY (guide_id)  REFERENCES guide_items(id) ON DELETE CASCADE,
  CONSTRAINT fk_saved_phrase FOREIGN KEY (phrase_id) REFERENCES phrases(id)     ON DELETE CASCADE
) ENGINE=InnoDB;
INSERT INTO saved_items (user_id, place_id, created_at)  SELECT user_id, place_id, saved_at    FROM saved_places  ORDER BY saved_at;
INSERT INTO saved_items (user_id, blog_id, created_at)   SELECT user_id, blog_id, created_at   FROM saved_blogs   ORDER BY created_at;
INSERT INTO saved_items (user_id, guide_id, created_at)  SELECT user_id, guide_id, created_at  FROM saved_guides  ORDER BY created_at;
INSERT INTO saved_items (user_id, phrase_id, created_at) SELECT user_id, phrase_id, created_at FROM saved_phrases ORDER BY created_at;
DROP TABLE saved_places, saved_blogs, saved_guides, saved_phrases;

CREATE TABLE content_media (
  id          BIGINT   AUTO_INCREMENT PRIMARY KEY,
  blog_id     BIGINT   NULL,
  review_id   BIGINT   NULL,
  media_id    BIGINT   NOT NULL,
  sort_order  SMALLINT NOT NULL DEFAULT 0,
  UNIQUE KEY uq_cmedia_blog (blog_id, media_id),
  UNIQUE KEY uq_cmedia_review (review_id, media_id),
  KEY ix_cmedia_media (media_id),
  CONSTRAINT ck_cmedia_owner  CHECK ((blog_id IS NOT NULL) + (review_id IS NOT NULL) = 1),
  CONSTRAINT fk_cmedia_blog   FOREIGN KEY (blog_id)   REFERENCES blogs(id)   ON DELETE CASCADE,
  CONSTRAINT fk_cmedia_review FOREIGN KEY (review_id) REFERENCES reviews(id) ON DELETE CASCADE,
  CONSTRAINT fk_cmedia_media  FOREIGN KEY (media_id)  REFERENCES media(id)
) ENGINE=InnoDB;
INSERT INTO content_media (blog_id, media_id, sort_order)   SELECT blog_id, media_id, sort_order   FROM blog_media   ORDER BY blog_id, sort_order;
INSERT INTO content_media (review_id, media_id, sort_order) SELECT review_id, media_id, sort_order FROM review_media ORDER BY review_id, sort_order;
DROP TABLE blog_media, review_media;


-- =====================================================================================================================
-- V31  Một bảng "topics" cho mọi danh mục chủ đề + giai đoạn; một bảng "topic_links"             71 → 66
-- =====================================================================================================================
-- scope BLOG (chủ đề Blog/Hỏi-Đáp, giữ nguyên id nên "Chủ đề quan tâm" không mất), LEARN (chủ đề Nhật ngữ, mã chữ cũ
-- như "pay" nằm ở cột code), FAQ, GUIDE (chủ đề Cẩm nang) và STAGE (4 giai đoạn PRE/ARR/LEAVE/HOME, thay guide_stages).
CREATE TABLE topics (
  id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
  scope       VARCHAR(10)  NOT NULL,
  code        VARCHAR(30)  NULL,
  name        VARCHAR(120) NOT NULL,
  icon        VARCHAR(50)  NULL,
  sort_order  INT          NOT NULL DEFAULT 0,
  is_active   BOOLEAN      NOT NULL DEFAULT TRUE,
  is_other    BOOLEAN      NOT NULL DEFAULT FALSE,     -- "Khác" của Blog
  UNIQUE KEY uq_topic_code (scope, code),
  UNIQUE KEY uq_topic_name (scope, name),
  CONSTRAINT ck_topic_scope CHECK (scope IN ('BLOG', 'LEARN', 'FAQ', 'GUIDE', 'STAGE')),
  CONSTRAINT ck_topic_code  CHECK (scope = 'BLOG' OR code IS NOT NULL)
) ENGINE=InnoDB;
INSERT INTO topics (id, scope, name, sort_order, is_active, is_other)
  SELECT id, 'BLOG', name, sort_order, is_active, is_other FROM blog_topics ORDER BY id;
INSERT INTO topics (scope, code, name, icon) SELECT 'LEARN', id, name, icon FROM learning_topics ORDER BY id;
INSERT INTO topics (scope, code, name, sort_order) SELECT 'FAQ', code, title, sort_order FROM faq_topics ORDER BY sort_order, code;
INSERT INTO topics (scope, code, name, sort_order) SELECT 'GUIDE', code, title, sort_order FROM guide_topics ORDER BY sort_order, code;
INSERT INTO topics (scope, code, name, icon, sort_order) SELECT 'STAGE', code, title, icon, sort_order FROM guide_stages ORDER BY sort_order;

CREATE TABLE topic_links (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  topic_id   BIGINT NOT NULL,
  blog_id    BIGINT NULL,
  phrase_id  BIGINT NULL,
  UNIQUE KEY uq_tlink_blog (blog_id, topic_id),
  UNIQUE KEY uq_tlink_phrase (phrase_id, topic_id),
  KEY ix_tlink_topic (topic_id),
  CONSTRAINT ck_tlink_target CHECK ((blog_id IS NOT NULL) + (phrase_id IS NOT NULL) = 1),
  CONSTRAINT fk_tlink_topic  FOREIGN KEY (topic_id)  REFERENCES topics(id),
  CONSTRAINT fk_tlink_blog   FOREIGN KEY (blog_id)   REFERENCES blogs(id)   ON DELETE CASCADE,
  CONSTRAINT fk_tlink_phrase FOREIGN KEY (phrase_id) REFERENCES phrases(id) ON DELETE CASCADE
) ENGINE=InnoDB;
INSERT INTO topic_links (blog_id, topic_id) SELECT blog_id, topic_id FROM blog_topic_links ORDER BY blog_id, topic_id;
INSERT INTO topic_links (phrase_id, topic_id)
  SELECT l.phrase_id, t.id FROM phrase_topic_links l JOIN topics t ON t.scope = 'LEARN' AND t.code = l.topic_id
  ORDER BY l.phrase_id, t.id;

-- "Chủ đề quan tâm" trỏ sang topics (id Blog giữ nguyên).
ALTER TABLE user_interest_topics DROP FOREIGN KEY fk_uit_topic;
ALTER TABLE user_interest_topics
  ADD CONSTRAINT fk_uit_topic FOREIGN KEY (topic_id) REFERENCES topics(id) ON DELETE CASCADE;

-- faq_entries.topic_code → topic_id
ALTER TABLE faq_entries ADD COLUMN topic_id BIGINT NULL AFTER answer;
UPDATE faq_entries x JOIN topics t ON t.scope = 'FAQ' AND t.code = x.topic_code SET x.topic_id = t.id;
ALTER TABLE faq_entries DROP FOREIGN KEY fk_faq_topic;
ALTER TABLE faq_entries
  DROP INDEX idx_faq_public_topic,
  DROP COLUMN topic_code,
  MODIFY topic_id BIGINT NOT NULL,
  ADD INDEX idx_faq_public_topic (published, topic_id, updated_at),
  ADD CONSTRAINT fk_faq_topic FOREIGN KEY (topic_id) REFERENCES topics(id);

-- guide_items.topic_code → topic_id; stage_code giữ mã (như users.stage), kiểm bằng CHECK thay cho khóa ngoại.
ALTER TABLE guide_items ADD COLUMN topic_id BIGINT NULL AFTER stage_code;
UPDATE guide_items x JOIN topics t ON t.scope = 'GUIDE' AND t.code = x.topic_code SET x.topic_id = t.id;
ALTER TABLE guide_items DROP FOREIGN KEY fk_guide_topic;
ALTER TABLE guide_items DROP FOREIGN KEY fk_gitem_stage;
ALTER TABLE guide_items
  DROP INDEX idx_guide_topic_status,
  DROP COLUMN topic_code,
  ADD INDEX idx_guide_topic_status (topic_id, published, created_at),
  ADD CONSTRAINT fk_guide_topic FOREIGN KEY (topic_id) REFERENCES topics(id),
  ADD CONSTRAINT ck_gitem_stage CHECK (stage_code IN ('PRE', 'ARR', 'LEAVE', 'HOME'));

DROP TABLE blog_topic_links, phrase_topic_links;
DROP TABLE blog_topics, learning_topics, faq_topics, guide_topics, guide_stages;


-- =====================================================================================================================
-- V32  FAQ: một bảng cho mọi gợi ý từ câu trả lời hay nhất; tiến độ Cẩm nang một bảng             66 → 63
-- =====================================================================================================================
-- faq_sources + faq_answers + faq_skipped_suggestions có cùng khóa (question_id, answer_id) → một bảng.
-- status USED: đã thành mục FAQ (faq_id, content = câu trả lời được chép vào mục); SKIPPED: Moderator "Bỏ qua".
CREATE TABLE faq_sources_new (
  question_id   BIGINT      NOT NULL,
  answer_id     BIGINT      NOT NULL,
  status        VARCHAR(10) NOT NULL,
  faq_id        BIGINT      NULL,
  content       MEDIUMTEXT  NULL,
  processed_by  BIGINT      NOT NULL,
  processed_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (question_id, answer_id),
  KEY ix_fsrc_entry (faq_id),
  KEY ix_fsrc_answer (answer_id),
  CONSTRAINT ck_fsrc_status CHECK (status IN ('USED', 'SKIPPED')),
  CONSTRAINT ck_fsrc_entry  CHECK ((status = 'USED') = (faq_id IS NOT NULL)),
  CONSTRAINT fk_fsrc_question FOREIGN KEY (question_id)  REFERENCES blogs(id)       ON DELETE CASCADE,
  CONSTRAINT fk_fsrc_answer   FOREIGN KEY (answer_id)    REFERENCES comments(id)    ON DELETE CASCADE,
  CONSTRAINT fk_fsrc_entry    FOREIGN KEY (faq_id)       REFERENCES faq_entries(id) ON DELETE CASCADE,
  CONSTRAINT fk_fsrc_user     FOREIGN KEY (processed_by) REFERENCES users(id)
) ENGINE=InnoDB;
INSERT INTO faq_sources_new (question_id, answer_id, status, faq_id, content, processed_by, processed_at)
  SELECT s.question_id, s.answer_id, 'USED', s.faq_id, a.content, s.processed_by, s.processed_at
  FROM faq_sources s
  LEFT JOIN faq_answers a ON a.question_id = s.question_id AND a.answer_id = s.answer_id;
INSERT INTO faq_sources_new (question_id, answer_id, status, faq_id, content, processed_by, processed_at)
  SELECT a.question_id, a.answer_id, 'USED', a.faq_id, a.content, f.updated_by, a.created_at
  FROM faq_answers a JOIN faq_entries f ON f.id = a.faq_id
  WHERE NOT EXISTS (SELECT 1 FROM faq_sources s WHERE s.question_id = a.question_id AND s.answer_id = a.answer_id);
INSERT INTO faq_sources_new (question_id, answer_id, status, processed_by, processed_at)
  SELECT question_id, answer_id, 'SKIPPED', skipped_by, skipped_at FROM faq_skipped_suggestions;
DROP TABLE faq_sources, faq_answers, faq_skipped_suggestions;
RENAME TABLE faq_sources_new TO faq_sources;

-- user_guide_progress ("Đánh dấu đã xong" một cẩm nang) + guide_preparation_progress (tick một việc của checklist).
CREATE TABLE guide_progress (
  id        BIGINT   AUTO_INCREMENT PRIMARY KEY,
  user_id   BIGINT   NOT NULL,
  guide_id  BIGINT   NULL,
  task_id   BIGINT   NULL,
  done_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_gp_guide (user_id, guide_id),
  UNIQUE KEY uq_gp_task (user_id, task_id),
  KEY ix_gp_guide (guide_id),
  KEY ix_gp_task (task_id),
  CONSTRAINT ck_gp_target CHECK ((guide_id IS NOT NULL) + (task_id IS NOT NULL) = 1),
  CONSTRAINT fk_gp_user   FOREIGN KEY (user_id)  REFERENCES users(id)                   ON DELETE CASCADE,
  CONSTRAINT fk_gp_guide  FOREIGN KEY (guide_id) REFERENCES guide_items(id)             ON DELETE CASCADE,
  CONSTRAINT fk_gp_task   FOREIGN KEY (task_id)  REFERENCES guide_preparation_tasks(id) ON DELETE CASCADE
) ENGINE=InnoDB;
INSERT INTO guide_progress (user_id, guide_id, done_at) SELECT user_id, item_id, done_at      FROM user_guide_progress        ORDER BY done_at;
INSERT INTO guide_progress (user_id, task_id, done_at)  SELECT user_id, task_id, completed_at FROM guide_preparation_progress ORDER BY completed_at;
DROP TABLE user_guide_progress, guide_preparation_progress;


-- =====================================================================================================================
-- V33  Nhật ngữ: bỏ hai bảng tính lại được                                                        63 → 61
-- =====================================================================================================================
-- phrase_answer_log: chỉ dùng để biết lần trả lời thẻ trước của thành viên (chống bấm quá nhanh, 1,5 s).
-- Thay bằng user_phrase_marks.answered_at (lần trả lời gần nhất của từng thẻ); lần trước = MAX(answered_at).
-- "Bỏ đánh dấu" đã chỉ đặt hai cờ về FALSE (không xóa dòng), nên answered_at không mất.
ALTER TABLE user_phrase_marks
  ADD COLUMN answered_at DATETIME(3) NULL AFTER is_learning,
  ADD INDEX ix_mark_answered (user_id, answered_at);
UPDATE user_phrase_marks m
JOIN (SELECT user_id, phrase_id, MAX(answered_at) AS last_at FROM phrase_answer_log GROUP BY user_id, phrase_id) l
  ON l.user_id = m.user_id AND l.phrase_id = m.phrase_id
SET m.answered_at = l.last_at;
DROP TABLE phrase_answer_log;

-- daily_phrases: "Câu tiếng Nhật hôm nay" tính được mà vẫn cố định cả ngày: chọn trong các mẫu câu (kind PHRASE) đã có
-- lúc 0:00 giờ Nhật của ngày đó (created_at < đầu ngày, deleted_at NULL hoặc ≥ đầu ngày), theo thứ tự id, vị trí =
-- số ngày (epoch day) chia lấy dư cho số mẫu câu. Mẫu câu thêm hay xóa trong ngày không đổi lựa chọn của ngày đó.
DROP TABLE daily_phrases;


-- =====================================================================================================================
-- V34  Địa điểm: bảng ánh xạ OSM thành cột của danh mục; "Không trùng" ghi vào lịch sử              61 → 59
-- =====================================================================================================================
-- category_osm_tags (thẻ OSM → danh mục, ~50 dòng, không có màn hình sửa) → place_categories.osm_tags (mảng JSON).
ALTER TABLE place_categories ADD COLUMN osm_tags JSON NULL AFTER sort_order;
UPDATE place_categories c
SET c.osm_tags = (SELECT JSON_ARRAYAGG(t.osm_tag) FROM category_osm_tags t WHERE t.category_id = c.id);
DROP TABLE category_osm_tags;

-- duplicate_dismissals → place_history, hành động NOT_DUPLICATE ghi ở cả hai địa điểm (như MERGED),
-- detail = {"otherPlaceId": …}. Hàng đợi "Gộp trùng lặp" đọc các cặp từ đây.
ALTER TABLE place_history DROP CHECK ck_phist_action;
ALTER TABLE place_history ADD CONSTRAINT ck_phist_action CHECK (action IN
  ('CREATED', 'APPROVED', 'REJECTED', 'EDITED', 'CLOSED', 'REOPENED', 'REMOVED', 'RESTORED', 'MERGED',
   'REPORTS_HANDLED', 'NOT_DUPLICATE'));
INSERT INTO place_history (place_id, action, actor_id, detail, created_at)
  SELECT place_a_id, 'NOT_DUPLICATE', dismissed_by, JSON_OBJECT('otherPlaceId', place_b_id), dismissed_at
  FROM duplicate_dismissals
  UNION ALL
  SELECT place_b_id, 'NOT_DUPLICATE', dismissed_by, JSON_OBJECT('otherPlaceId', place_a_id), dismissed_at
  FROM duplicate_dismissals;
DROP TABLE duplicate_dismissals;

-- Kết quả: 59 bảng (không tính flyway_schema_history).
