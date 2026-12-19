-- Block K4 (V38) data-copy test, K4MergeMigrationFlowTest: rows of the six old tables (chat_report_evidence,
-- faq_resources, faq_answers, faq_skipped_suggestions, tag_proof_types, user_tags), written into a fresh schema at V37,
-- before V38 runs; every edge case the new keys and checks care about. Test-only fixture that names the old tables
-- (DECISIONS G8). At the end it keeps what the old readers return (tables k4_old_*), which checks-v38.sql compares with.
-- The same rows were tried on the scratch server (K4-impl report).
SET @t0 := '2026-10-01 09:00:00';
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed, created_at, updated_at) VALUES
 (201, 'a@k4.test', 'A held',      'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (202, 'b@k4.test', 'B regrant',   'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (203, 'c@k4.test', 'C two appr',  'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (204, 'd@k4.test', 'D deleted',   'USER', 'DELETED', TRUE, @t0, @t0),
 (205, 'e@k4.test', 'E no ut',     'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (206, 'f@k4.test', 'F odd ut',    'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (207, 'g@k4.test', 'G pending',   'USER', 'ACTIVE',  TRUE, @t0, @t0),
 (210, 'm1@k4.test', 'Mod 1', 'MODERATOR', 'ACTIVE', TRUE, @t0, @t0),
 (211, 'm2@k4.test', 'Mod 2', 'MODERATOR', 'ACTIVE', TRUE, @t0, @t0);

INSERT INTO media (id, owner_id, media_type, storage_key, mime_type, size_bytes, scan_status) VALUES
 (901, 207, 'IMAGE', 'tagproof/2026/12/k4-proof.jpg', 'image/jpeg', 1000, 'PROCESSING');

INSERT INTO tag_types (id, name, description, color, is_active) VALUES (6, 'K4 tag tắt', 'test', 'gray', FALSE);

-- tag ids: 1 Kouhai (proofs 5, 6), 2 Mentor (7, 8, 9), 3 Giáo viên (1, 2, 3), 4 JLPT (4), 5 Người Nhật (10)
INSERT INTO tag_requests (id, user_id, tag_type_id, proof_type_id, proof_media_id, status, reject_reason, submitted_at,
                          expires_at, reviewed_by, reviewed_at) VALUES
 (1001, 201, 1, 5, NULL, 'APPROVED', NULL, '2026-10-30 10:00:00', '2026-11-13 10:00:00', 210, '2026-11-01 10:00:00'),
 (1002, 202, 1, 6, NULL, 'REJECTED', 'Ảnh mờ', '2026-10-20 10:00:00', '2026-11-03 10:00:00', 211, '2026-10-21 10:00:00'),
 (1003, 202, 1, 5, NULL, 'APPROVED', NULL, '2026-10-22 10:00:00', '2026-11-05 10:00:00', 211, '2026-10-23 10:00:00'),
 (1004, 203, 2, 7, NULL, 'APPROVED', NULL, '2026-10-10 10:00:00', '2026-10-24 10:00:00', 210, '2026-10-11 10:00:00'),
 (1005, 203, 2, 8, NULL, 'APPROVED', NULL, '2026-10-12 10:00:00', '2026-10-26 10:00:00', 211, '2026-10-13 10:00:00'),
 (1006, 204, 1, 5, NULL, 'APPROVED', NULL, '2026-10-05 10:00:00', '2026-10-19 10:00:00', 210, '2026-10-06 10:00:00'),
 (1007, 204, 2, 7, NULL, 'REJECTED', 'Tài khoản đã xóa', '2026-11-20 10:00:00', '2026-12-04 10:00:00', NULL, '2026-12-01 08:00:00'),
 (1008, 205, 1, 5, NULL, 'APPROVED', NULL, '2026-11-02 10:00:00', '2026-11-16 10:00:00', NULL, NULL),
 (1009, 206, 1, 6, NULL, 'EXPIRED',  NULL, '2026-09-01 10:00:00', '2026-09-15 10:00:00', NULL, NULL),
 (1010, 207, 2, 9, 901,  'PENDING',  NULL, '2026-12-16 10:00:00', '2026-12-30 10:00:00', NULL, NULL);

INSERT INTO user_tags (user_id, tag_type_id, request_id, granted_by, granted_at, revoked_at) VALUES
 (201, 1, 1001, 210, '2026-11-01 10:00:00', NULL),                    -- held, names its request
 (201, 2, NULL, 201, '2026-10-01 09:00:00', NULL),                    -- sample-account style, no request
 (201, 6, NULL, 210, '2026-10-02 09:00:00', NULL),                    -- held tag of an inactive tag type
 (202, 1, 1003, 211, '2026-10-23 10:00:00', NULL),                    -- held after an earlier rejection
 (203, 2, 1005, 211, '2026-10-13 10:00:00', NULL),                    -- re-granted: 1004 superseded
 (203, 3, 1001, 210, '2026-11-02 10:00:00', NULL),                    -- names another member's request
 (204, 1, 1006, 210, '2026-10-06 10:00:00', '2026-12-01 08:00:00'),   -- revoked by "Xóa tài khoản"
 (205, 4, NULL, 210, '2026-11-03 10:00:00', '2026-11-04 10:00:00'),   -- revoked, no request
 (206, 1, 1009, 210, '2026-09-02 10:00:00', NULL);                    -- names an EXPIRED request

-- chat + reports
INSERT INTO chat_conversations (id, user_low_id, user_high_id, started_by, created_at) VALUES
 (601, 201, 202, 201, @t0), (602, 201, 203, 203, @t0);
INSERT INTO chat_messages (id, conversation_id, sender_id, content, created_at) VALUES
 (5001, 601, 201, 'enc', '2026-12-01 10:00:00'), (5002, 601, 201, 'plain', '2026-12-01 10:01:00'),
 (5003, 602, 203, 'enc', '2026-12-01 11:00:00');
INSERT INTO report_cases (id, target_type, target_id, handler_role, report_count, priority, status) VALUES
 (701, 'MESSAGE', 5001, 'MODERATOR', 2, 'NORMAL', 'OPEN'),
 (702, 'MESSAGE', 5002, 'MODERATOR', 1, 'NORMAL', 'OPEN'),
 (703, 'MESSAGE', 5003, 'MODERATOR', 1, 'NORMAL', 'OPEN'),
 (704, 'BLOG',    999999, 'MODERATOR', 1, 'NORMAL', 'OPEN');
INSERT INTO reports (id, case_id, reporter_id, reason_id, note, created_at) VALUES
 (801, 701, 202, 1, NULL, '2026-12-02 10:00:00'),
 (802, 701, 203, 4, 'spam', '2026-12-02 11:00:00'),
 (803, 702, 202, 1, NULL, '2026-12-02 12:00:00'),
 (804, 703, 201, 3, NULL, '2026-12-02 13:00:00'),
 (805, 704, 202, 2, NULL, '2026-12-02 14:00:00');
INSERT INTO chat_report_evidence (id, report_id, message_id, plaintext, created_at) VALUES
 (91, 801, 5001, '{"text":"Tin bí mật \\" ’ 秘密","files":1}', '2026-12-02 10:00:00'),
 (92, 804, 5003, '{"text":"second","files":0}', '2026-12-02 13:00:00');

-- FAQ: community questions with best answers
INSERT INTO blogs (id, author_id, blog_type, title, content, status, created_at, updated_at) VALUES
 (3001, 201, 'QA', 'Q1', 'q', 'PUBLISHED', @t0, @t0), (3002, 201, 'QA', 'Q2', 'q', 'PUBLISHED', @t0, @t0),
 (3003, 201, 'QA', 'Q3', 'q', 'PUBLISHED', @t0, @t0), (3004, 201, 'QA', 'Q4', 'q', 'PUBLISHED', @t0, @t0),
 (3006, 201, 'QA', 'Q6', 'q', 'PUBLISHED', @t0, @t0), (3007, 201, 'QA', 'Q7', 'q', 'PUBLISHED', @t0, @t0);
INSERT INTO comments (id, blog_id, author_id, content, status, created_at, updated_at) VALUES
 (3101, 3001, 202, 'A1', 'PUBLISHED', @t0, @t0), (3102, 3002, 202, 'A2', 'PUBLISHED', @t0, @t0),
 (3103, 3003, 202, 'A3', 'PUBLISHED', @t0, @t0), (3104, 3004, 202, 'A4', 'PUBLISHED', @t0, @t0),
 (3106, 3006, 202, 'A6', 'PUBLISHED', @t0, @t0), (3107, 3007, 202, 'A7', 'PUBLISHED', @t0, @t0);
UPDATE blogs SET best_comment_id = id + 100 WHERE id BETWEEN 3001 AND 3007;

INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by, created_at, updated_at) VALUES
 (11, 'FAQ from 3001', '', 'LIVING', TRUE, 210, 210, '2026-11-10 10:00:00', '2026-11-10 10:00:00'),
 (12, 'FAQ appended twice', 'base text', 'LIVING', TRUE, 210, 211, '2026-11-11 10:00:00', '2026-11-12 10:00:00'),
 (13, 'Eval-style FAQ', 'eval', 'OTHER', TRUE, 210, 210, '2026-11-13 10:00:00', '2026-11-13 10:00:00'),
 (14, 'Legacy pre-V26 source', 'legacy text', 'OTHER', FALSE, 210, 210, '2026-11-05 10:00:00', '2026-11-05 10:00:00');

-- resources: inserted out of order; labels with quotes, backslash and Japanese; 20 long EXTERNAL links on FAQ 12
INSERT INTO faq_resources (id, faq_id, kind, target_id, url, label, sort_order) VALUES
 (51, 11, 'BLOG', 3001, NULL, 'Bài "gốc" \\ 1', 2),
 (52, 11, 'GUIDE', 20, NULL, 'Cẩm nang 日本', 0),
 (53, 11, 'EXTERNAL', NULL, 'https://www.moj.go.jp/isa/', 'Cục xuất nhập cảnh', 1),
 (54, 11, 'QUESTION', 3002, NULL, 'Same order tie A', 3),
 (55, 11, 'QUESTION', 3003, NULL, 'Same order tie B', 3);
INSERT INTO faq_resources (faq_id, kind, target_id, url, label, sort_order)
WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < 19)
SELECT 12, 'EXTERNAL', NULL, CONCAT('https://example.org/', LPAD(i, 2, '0'), '/', REPEAT('x', 1950)), CONCAT('Link ', i), 19 - i FROM n;

-- sources: 3001 → FAQ 11 (answer id 41), 3002 and 3006 → FAQ 12 (answers 47 then 43: ids out of processed order),
-- 3004 → FAQ 14 before V26 (no answer row), 3003 skipped, 3002 also skipped (USED must win)
INSERT INTO faq_sources (question_id, answer_id, faq_id, processed_by, processed_at) VALUES
 (3001, 3101, 11, 210, '2026-11-10 10:00:00'),
 (3002, 3102, 12, 211, '2026-11-12 09:00:00'),
 (3006, 3106, 12, 210, '2026-11-12 10:00:00'),
 (3004, 3104, 14, 210, '2026-11-05 10:00:00');
INSERT INTO faq_answers (id, faq_id, question_id, answer_id, content, created_at) VALUES
 (41, 11, 3001, 3101, 'A1 copied', '2026-11-10 10:00:00'),
 (47, 12, 3002, 3102, 'A2 copied', '2026-11-12 09:00:00'),
 (43, 12, 3006, 3106, 'A6 copied', '2026-11-12 10:00:00'),
 (44, 12, 3005, 3105, 'A5 copied, question deleted since', '2026-11-11 10:00:00'),
 (45, 13, -13, -1, 'eval answer 1', '2026-11-13 10:00:00'),
 (46, 13, -13, -2, 'eval answer 2', '2026-11-13 10:00:00');
INSERT INTO faq_skipped_suggestions (question_id, answer_id, skipped_by, skipped_at) VALUES
 (3003, 3103, 211, '2026-11-14 10:00:00'),
 (3002, 3102, 210, '2026-11-11 10:00:00');

-- ---------------------------------------------------------------- what the old readers return, kept before V38
CREATE TABLE k4_old_held AS
SELECT ut.user_id, ut.tag_type_id, t.name, t.color, t.is_active, ut.granted_at
FROM user_tags ut JOIN tag_types t ON t.id = ut.tag_type_id WHERE ut.revoked_at IS NULL;

CREATE TABLE k4_old_proofs AS
SELECT tag_type_id, id, name, ROW_NUMBER() OVER (PARTITION BY tag_type_id ORDER BY id) AS ord FROM tag_proof_types;

CREATE TABLE k4_old_request_rows AS
SELECT r.id, r.user_id, r.tag_type_id, p.name AS proof_name FROM tag_requests r JOIN tag_proof_types p ON p.id = r.proof_type_id;

CREATE TABLE k4_old_evidence AS
SELECT k.id AS case_id,
       (SELECT ev.plaintext FROM chat_report_evidence ev JOIN reports er ON er.id = ev.report_id
        WHERE er.case_id = k.id ORDER BY ev.id LIMIT 1) AS evidence
FROM report_cases k;

CREATE TABLE k4_old_resources AS
SELECT faq_id, kind, target_id, url, label, ROW_NUMBER() OVER (PARTITION BY faq_id ORDER BY sort_order, id) AS ord
FROM faq_resources;

CREATE TABLE k4_old_answers AS
SELECT faq_id, id, content, question_id, answer_id, ROW_NUMBER() OVER (PARTITION BY faq_id ORDER BY id) AS ord
FROM faq_answers;

CREATE TABLE k4_old_search AS
SELECT f.id, COALESCE((SELECT GROUP_CONCAT(fa.content SEPARATOR ' ') FROM faq_answers fa WHERE fa.faq_id = f.id), '') AS answers
FROM faq_entries f;

CREATE TABLE k4_old_faq_times AS SELECT id, created_at, updated_at FROM faq_entries;

-- suggestions as the Moderator page saw them: processed (faq id) or still open, skipped ones hidden
CREATE TABLE k4_old_suggestions AS
SELECT b.id AS question_id, c.id AS answer_id, fs.faq_id, (sk.question_id IS NOT NULL) AS skipped
FROM blogs b JOIN comments c ON c.id = b.best_comment_id AND c.blog_id = b.id
LEFT JOIN faq_sources fs ON fs.question_id = b.id AND fs.answer_id = c.id
LEFT JOIN faq_skipped_suggestions sk ON sk.question_id = b.id AND sk.answer_id = c.id
WHERE b.blog_type = 'QA';

CREATE TABLE k4_old_counts AS
SELECT (SELECT COUNT(*) FROM tag_requests) tag_requests, (SELECT COUNT(*) FROM user_tags) user_tags,
       (SELECT COUNT(*) FROM user_tags WHERE request_id IS NULL OR request_id NOT IN
          (SELECT id FROM tag_requests r WHERE r.user_id = user_tags.user_id AND r.tag_type_id = user_tags.tag_type_id
             AND r.status = 'APPROVED')) user_tags_without_request,
       (SELECT COUNT(*) FROM faq_sources) faq_sources, (SELECT COUNT(*) FROM faq_answers) faq_answers,
       (SELECT COUNT(*) FROM faq_skipped_suggestions) skipped,
       (SELECT COUNT(*) FROM chat_report_evidence) evidence, (SELECT COUNT(*) FROM faq_resources) resources;
