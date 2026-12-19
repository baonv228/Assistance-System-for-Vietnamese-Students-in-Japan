-- Block K7, independent tester (test-1): rows of the old tables at V40 that the other K7 fixtures do not hold, run
-- before V41 by K7CopyEdgesTesterFlowTest. Test fixture only (DECISIONS G8): it names the old tables and columns, which
-- V41 keeps. Ids 8701-8799 and blog topics 61-63 are this fixture's.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (8701, 'tester@k7t1.test', 'Người kiểm thử K7', 'USER', 'ACTIVE', TRUE);

-- FAQ entries and guides last changed long ago: V41 gives them a topic_id and must keep created_at and updated_at
-- (HANDBOOK 2.4; both columns have ON UPDATE CURRENT_TIMESTAMP)
INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by, created_at, updated_at) VALUES
 (8741, 'Câu hỏi K7T một?', 'Trả lời K7T.', 'LIVING', TRUE, 8701, 8701, '2025-01-02 03:04:05', '2025-06-07 08:09:10'),
 (8742, 'Câu hỏi K7T hai?', 'Trả lời K7T.', 'other', FALSE, 8701, 8701, '2025-01-02 03:04:05', '2025-02-03 04:05:06');
INSERT INTO guide_items (id, stage_code, title, topic_code, published, created_at, updated_at) VALUES
 (8751, 'PRE', 'Cẩm nang K7T có chủ đề', 'housing', TRUE, '2025-01-02 03:04:05', '2025-03-04 05:06:07'),
 (8752, NULL, 'Cẩm nang K7T không chủ đề', NULL, TRUE, '2025-01-02 03:04:05', '2025-04-05 06:07:08');

-- blog topics whose names differ only by a trailing space (two topics: the collation is NO PAD) and one of 60
-- four-byte characters, hidden; a member's interest on the second
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active) VALUES
 (61, 'K7T Nhà', FALSE, 61, TRUE),
 (62, 'K7T Nhà ', FALSE, 62, TRUE),
 (63, REPEAT('🍜', 60), FALSE, 63, FALSE);
INSERT INTO user_interest_topics (user_id, topic_id, created_at) VALUES (8701, 62, '2025-05-06 07:08:09');

-- a learning topic with an accented code and a phrase link naming it without accents and in upper case (the old
-- utf8mb4_0900_ai_ci foreign key allowed it)
INSERT INTO learning_topics (id, name, icon) VALUES ('càphê', 'Cà phê K7T', 'local_cafe');
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by) VALUES
 (8761, (SELECT MIN(id) FROM place_categories), 'PHRASE', 'K7T珈琲', 'koohii', 'cà phê', 8701);
INSERT INTO phrase_topic_links (phrase_id, topic_id) VALUES (8761, 'CAPHE');

-- blog_topics' AUTO_INCREMENT read once through information_schema (cached), then moved on by an insert that is rolled
-- back (InnoDB keeps the counter): V41 must read the counter itself, so the reserve is 5555 + 1000
SELECT AUTO_INCREMENT FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'blog_topics';
START TRANSACTION;
INSERT INTO blog_topics (id, name) VALUES (5555, 'K7T rolled back');
ROLLBACK;
