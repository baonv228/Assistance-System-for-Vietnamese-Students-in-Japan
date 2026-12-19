-- Block K7, independent tester (test-2): rows of the old tables at V40 that the other K7 fixtures do not hold, run
-- before V41 by K7StageAndCodeTwinsTester2FlowTest. Test fixture only (DECISIONS G8): it names the old tables and
-- columns, which V41 keeps. Ids 8801-8899 are this fixture's.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (8801, 'tester@k7t2.test', 'Người kiểm thử K7 lần 2', 'MODERATOR', 'ACTIVE', TRUE);

-- guides whose stage code is written in another case (the old fk_gitem_stage compared with utf8mb4_0900_ai_ci, so it
-- took them): V41 adds ck_gitem_stage over these rows
INSERT INTO guide_items (id, stage_code, title, topic_code, published, created_at, updated_at) VALUES
 (8851, 'arr', 'Cẩm nang K7T2 giai đoạn chữ thường', 'Living', TRUE, '2025-01-02 03:04:05', '2025-03-04 05:06:07'),
 (8852, 'Home', 'Cẩm nang K7T2 giai đoạn chữ hoa đầu', NULL, FALSE, '2025-01-02 03:04:05', '2025-03-05 05:06:07');

-- FAQ topic codes that differ only by a trailing space (two topics: the collation is NO PAD) and one of 30 characters
-- (the longest faq_topics.code took); entries naming them in another case
INSERT INTO faq_topics (code, title, sort_order) VALUES
 ('K7T2F', 'K7T2 FAQ', 60),
 ('K7T2F ', 'K7T2 FAQ có dấu cách', 61),
 ('K7T2ABCDEFGHIJKLMNOPQRSTUVWXYZ', 'K7T2 ba mươi ký tự', 62);
INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by, created_at, updated_at) VALUES
 (8841, 'Câu hỏi K7T2 một?', 'Một.', 'k7t2f', TRUE, 8801, 8801, '2025-01-02 03:04:05', '2025-06-07 08:09:10'),
 (8842, 'Câu hỏi K7T2 hai?', 'Hai.', 'K7T2F ', TRUE, 8801, 8801, '2025-01-02 03:04:05', '2025-06-08 08:09:10'),
 (8843, 'Câu hỏi K7T2 ba?', 'Ba.', 'k7t2abcdefghijklmnopqrstuvwxyz', FALSE, 8801, 8801, '2025-01-02 03:04:05',
  '2025-06-09 08:09:10');

-- a guide topic code of 30 characters, named by a guide in another case
INSERT INTO guide_topics (code, title, sort_order) VALUES ('K7T2GABCDEFGHIJKLMNOPQRSTUVWXY', 'K7T2 chủ đề cẩm nang', 70);
INSERT INTO guide_items (id, stage_code, title, topic_code, published, created_at, updated_at) VALUES
 (8853, 'LEAVE', 'Cẩm nang K7T2 chủ đề dài', 'k7t2gabcdefghijklmnopqrstuvwxy', TRUE, '2025-01-02 03:04:05',
  '2025-03-06 05:06:07');

-- learning topics: a code of 20 characters (learning_topics.id) and two codes that differ only by a trailing space;
-- one phrase on all three, the first named in upper case
INSERT INTO learning_topics (id, name, icon) VALUES
 ('k7t2abcdefghijklmnop', 'K7T2 hai mươi ký tự', 'label'),
 ('k7t2sp', 'K7T2 không dấu cách', 'label'),
 ('k7t2sp ', 'K7T2 có dấu cách', 'label');
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by) VALUES
 (8861, (SELECT MIN(id) FROM place_categories), 'VOCAB', 'K7T2語', 'go', 'từ', 8801);
INSERT INTO phrase_topic_links (phrase_id, topic_id) VALUES
 (8861, 'K7T2ABCDEFGHIJKLMNOP'), (8861, 'k7t2sp'), (8861, 'k7t2sp ');
