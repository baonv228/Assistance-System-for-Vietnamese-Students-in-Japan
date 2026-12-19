-- Block K7, independent tester (test-4): rows of the old tables at V40 that the pages hide, run before V41 by
-- K7HiddenRowsCopyTester4FlowTest. Test fixture only (DECISIONS G8): it names the old tables and columns, which V41
-- keeps. V41 must copy every link and every topic whatever the status of the post, place, phrase, FAQ entry or guide:
-- the K7 code applies the status rules when it reads, and a post restored by a Moderator, a phrase restored by the
-- Academic Manager or an account unlocked by an Admin must find its links again. Ids 8601-8699 are this fixture's.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (8601, 'tester@k7t4.test', 'Người kiểm thử K7 lần 4', 'MODERATOR', 'ACTIVE', TRUE),
 (8602, 'locked@k7t4.test', 'Tài khoản K7T4 đã khóa', 'USER', 'LOCKED', TRUE);

-- a hidden blog topic (is_active false)
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active) VALUES (71, 'K7T4 chủ đề đang ẩn', FALSE, 71, FALSE);

-- places in every status a post may still point at
INSERT INTO places (id, name_vi, category_id, source, status, merged_into_id, created_by, lat, lng, removed_reason) VALUES
 (8611, 'K7T4 nơi đang mở', 'food', 'TEAM', 'ACTIVE', NULL, 8601, 35.61, 139.61, NULL),
 (8612, 'K7T4 nơi đã gỡ', 'food', 'TEAM', 'REMOVED', NULL, 8601, 35.62, 139.62, 'k7t4'),
 (8613, 'K7T4 nơi đã gộp', 'food', 'TEAM', 'MERGED', 8611, 8601, 35.63, 139.63, NULL),
 (8614, 'K7T4 ghim chờ duyệt', 'konbini', 'USER', 'PENDING', NULL, 8602, 35.64, 139.64, NULL);

-- posts and questions in the statuses the lists leave out, one by a locked account, one with places only
INSERT INTO blogs (id, author_id, blog_type, title, content, status, created_at, updated_at) VALUES
 (8621, 8601, 'POST', 'K7T4 đang quét', 'x', 'PROCESSING', '2024-05-01 00:00:00', '2024-05-01 00:00:00'),
 (8622, 8601, 'POST', 'K7T4 bị từ chối', 'x', 'REJECTED', '2024-05-01 00:00:00', '2024-05-01 00:00:00'),
 (8623, 8601, 'QA', 'K7T4 câu hỏi bị ẩn', 'x', 'HIDDEN', '2024-05-01 00:00:00', '2024-05-01 00:00:00'),
 (8624, 8601, 'POST', 'K7T4 đã gỡ', 'x', 'REMOVED', '2024-05-01 00:00:00', '2024-05-01 00:00:00'),
 (8625, 8602, 'POST', 'K7T4 của tài khoản đã khóa', 'x', 'PUBLISHED', '2024-05-01 00:00:00', '2024-05-01 00:00:00'),
 (8626, 8601, 'POST', 'K7T4 chỉ có địa điểm', 'x', 'PUBLISHED', '2024-05-01 00:00:00', '2024-05-01 00:00:00');
INSERT INTO blog_topic_links (blog_id, topic_id) VALUES
 (8621, 1), (8621, 71), (8622, 14), (8623, 2), (8624, 3), (8625, 71);
INSERT INTO blog_place_links (blog_id, place_id) VALUES
 (8621, 8612), (8624, 8613), (8625, 8614), (8626, 8611), (8626, 8613), (8626, 8614);

-- learning topics: one stored in full-width letters and digits, one with an accent; a soft-deleted phrase keeps its
-- links; links name the topics in another width, case or without the accent (the old foreign key compared with
-- utf8mb4_0900_ai_ci, which takes all of them)
INSERT INTO learning_topics (id, name, icon) VALUES
 ('k7t4pay', 'K7T4 thanh toán', 'payments'),
 ('ｋ７ｔ４ｗｉｄｅ', 'K7T4 mã toàn độ rộng', 'label'),
 ('k7t4mùa', 'K7T4 mùa', 'label');
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by, deleted_at) VALUES
 (8631, 'konbini', 'PHRASE', 'K7T4一', 'k7t4 ichi', 'K7T4 một (đã xóa)', 8601, '2025-07-01 00:00:00'),
 (8632, 'station', 'VOCAB', 'K7T4二', 'k7t4 ni', 'K7T4 hai', 8601, NULL);
INSERT INTO phrase_topic_links (phrase_id, topic_id) VALUES
 (8631, 'k7t4pay'), (8631, 'K7T4MUA'), (8632, 'k7t4wide'), (8632, 'K7T4PAY');

-- an unpublished FAQ entry and guides that are unpublished or soft-deleted, topics named in another case
INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by, created_at, updated_at) VALUES
 (8641, 'Câu hỏi K7T4 chưa đăng?', 'Chưa.', 'study_work', FALSE, 8601, 8601, '2025-01-02 03:04:05',
  '2025-06-07 08:09:10');
INSERT INTO guide_items (id, stage_code, title, topic_code, published, created_at, updated_at, deleted_at) VALUES
 (8651, 'PRE', 'Cẩm nang K7T4 đã xóa', 'Health', TRUE, '2025-01-02 03:04:05', '2025-03-04 05:06:07',
  '2025-04-01 00:00:00'),
 (8652, 'LEAVE', 'Cẩm nang K7T4 chưa đăng', 'work', FALSE, '2025-01-02 03:04:05', '2025-03-05 05:06:07', NULL);
