-- Block K7 migration trial: rows of the old topic and link tables at V40 (run before V41). Test fixture only
-- (DECISIONS G8): it names the old tables and columns, which V41 keeps. Ids 801-899 are this fixture's.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (801, 'author@k7.test', 'Tác giả K7', 'USER', 'ACTIVE', TRUE),
 (802, 'member@k7.test', 'Thành viên K7', 'USER', 'ACTIVE', TRUE);

INSERT INTO places (id, name_vi, category_id, source, status, lat, lng, created_by) VALUES
 (831, 'Ga K7 một', (SELECT MIN(id) FROM place_categories), 'TEAM', 'ACTIVE', 35.7281, 139.7708, 801),
 (832, 'Quán K7 hai', (SELECT MIN(id) FROM place_categories), 'TEAM', 'ACTIVE', 35.7290, 139.7710, 801);

-- blog topics: 20 shown, 21 deleted (a gap), 22 hidden, 23 with a name of 60 characters
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active) VALUES
 (20, 'K7 Một', FALSE, 20, TRUE),
 (21, 'K7 Hai', FALSE, 21, TRUE),
 (22, 'K7 Ẩn', FALSE, 22, FALSE),
 (23, CONCAT('K7 dài ', REPEAT('x', 53)), FALSE, 23, TRUE);
DELETE FROM blog_topics WHERE id = 21;
-- a topic deleted long ago: only the activity log still names its id; blog_topics' AUTO_INCREMENT far above both
-- (topics created and deleted, their log rows purged), so V41's reserve must start from it (exam C3)
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, description) VALUES
 (801, 'MODERATOR', 'BLOG_TOPIC_DELETED', 'BLOG_TOPIC', 900, 'K7 fixture');
ALTER TABLE blog_topics AUTO_INCREMENT = 1500;

-- a post on two topics and two places, a question filed under "Khác", a post with a place and no topic (made by
-- tests and raw rows; the contract must not copy its place a second time, exam C1)
INSERT INTO blogs (id, author_id, blog_type, title, content, status) VALUES
 (821, 801, 'POST', 'Bài K7', 'Nội dung K7', 'PUBLISHED'),
 (822, 801, 'QA', 'Câu hỏi K7', 'Nội dung K7', 'PUBLISHED'),
 (823, 801, 'POST', 'Bài K7 không chủ đề', 'Nội dung K7', 'PUBLISHED');
INSERT INTO blog_topic_links (blog_id, topic_id) VALUES
 (821, 20), (821, 22), (822, (SELECT id FROM blog_topics WHERE is_other));
INSERT INTO blog_place_links (blog_id, place_id) VALUES (821, 831), (821, 832), (822, 831), (823, 832);

-- "Chủ đề quan tâm" on a shown and a hidden topic
INSERT INTO user_interest_topics (user_id, topic_id) VALUES (802, 20), (802, 22);

-- learning topics: two with one name, an id of 20 characters; links stored in another case ("TQ2", "PAY"); the
-- phrases were written long before V41 (the contract tells phrases created after V41 by created_at)
INSERT INTO learning_topics (id, name, icon) VALUES
 ('pay', 'Thanh toán K7', 'payments'),
 ('tQ1', 'Chủ đề lớn', 'label'),
 ('tQ2', 'Chủ đề lớn', 'label'),
 ('abcdefghijklmnopqrst', 'Mã dài K7', 'train');
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by, created_at) VALUES
 (811, (SELECT MIN(id) FROM place_categories), 'PHRASE', 'K7一', 'k7 ichi', 'K7 một', 801, '2026-01-01 00:00:00'),
 (812, (SELECT MIN(id) FROM place_categories), 'VOCAB', 'K7二', 'k7 ni', 'K7 hai', 801, '2026-01-01 00:00:00'),
 (813, (SELECT MIN(id) FROM place_categories), 'PHRASE', 'K7三', 'k7 san', 'K7 ba', 801, '2026-01-01 00:00:00');
INSERT INTO phrase_topic_links (phrase_id, topic_id) VALUES
 (811, 'pay'), (811, 'tQ1'), (812, 'TQ2'), (813, 'abcdefghijklmnopqrst'), (813, 'PAY');

-- an FAQ entry whose code is written in lower case, a guide likewise, a guide without stage or topic, and one more
-- FAQ entry and guide that the code of before changes after V41
INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by) VALUES
 (841, 'Câu hỏi thường gặp K7?', 'Trả lời K7.', 'other', TRUE, 801, 801),
 (843, 'Câu hỏi K7 đổi chủ đề?', 'Trả lời K7.', 'STUDY_WORK', TRUE, 801, 801);
INSERT INTO guide_items (id, stage_code, title, topic_code, published) VALUES
 (851, 'ARR', 'Cẩm nang K7', 'living', TRUE),
 (852, NULL, 'Cẩm nang K7 không giai đoạn', NULL, TRUE),
 (854, 'HOME', 'Cẩm nang K7 bỏ chủ đề', 'WORK', TRUE);
