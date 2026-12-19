-- Block K7 migration trial: what the code of before writes after V41, before the contract step (run after the K7
-- code deleted blog topic 23 and learning topic tQ2, renamed learning topic tQ1, took every topic off phrase 813,
-- moved FAQ entry 841 to LIVING, cleared guide 851's topic and gave guide 852 one). Test fixture only (DECISIONS G8):
-- it names the old tables and columns, which V41 keeps. The code of before logs its learning-topic and phrase changes
-- as the K7 code does (the code as "id", target_id NULL for a learning topic; "topicIds" for a phrase).

-- a topic added (id 1500 from blog_topics' AUTO_INCREMENT) and one added, chosen and deleted again (1501); the
-- Member also chooses topic 23, which the K7 code deleted but blog_topics still offers
INSERT INTO blog_topics (name, is_other, sort_order, is_active) VALUES ('K7 code cũ thêm', FALSE, 40, TRUE);
INSERT INTO blog_topics (name, is_other, sort_order, is_active) VALUES ('K7 code cũ xóa', FALSE, 41, TRUE);
INSERT INTO user_interest_topics (user_id, topic_id) VALUES (802, 1500), (802, 1501), (802, 23);
DELETE FROM blog_topics WHERE id = 1501;

-- a post on the new old-code topic and on topic 23, which the K7 code deleted meanwhile, with a place
INSERT INTO blogs (id, author_id, blog_type, title, content, status) VALUES
 (824, 801, 'POST', 'Bài K7 của code cũ', 'Nội dung K7', 'PUBLISHED');
INSERT INTO blog_topic_links (blog_id, topic_id) VALUES (824, 1500), (824, 23);
INSERT INTO blog_place_links (blog_id, place_id) VALUES (824, 832);

-- learning topics: one added, "pay" renamed, the 20-character one deleted with its links
INSERT INTO learning_topics (id, name, icon) VALUES ('tK7new', 'Chủ đề code cũ', 'label');
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, new_value, description) VALUES
 (801, 'ACADEMIC_MANAGER', 'LEARNING_TOPIC_CREATED', 'LEARNING_TOPIC', NULL,
  JSON_OBJECT('id', 'tK7new', 'name', 'Chủ đề code cũ', 'icon', 'label'), 'K7 code cũ');
UPDATE learning_topics SET name = 'Thanh toán (code cũ)' WHERE id = 'pay';
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description)
VALUES (801, 'ACADEMIC_MANAGER', 'LEARNING_TOPIC_UPDATED', 'LEARNING_TOPIC', NULL,
        JSON_OBJECT('id', 'pay', 'name', 'Thanh toán K7', 'icon', 'payments'),
        JSON_OBJECT('id', 'pay', 'name', 'Thanh toán (code cũ)', 'icon', 'payments'), 'K7 code cũ');
DELETE FROM phrase_topic_links WHERE topic_id = 'abcdefghijklmnopqrst';
DELETE FROM learning_topics WHERE id = 'abcdefghijklmnopqrst';
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, description) VALUES
 (801, 'ACADEMIC_MANAGER', 'LEARNING_TOPIC_DELETED', 'LEARNING_TOPIC', NULL,
  JSON_OBJECT('id', 'abcdefghijklmnopqrst', 'name', 'Mã dài K7', 'phrases', 1), 'K7 code cũ');

-- phrases: 814 on "pay" (its log row purged: only created_at tells it is new), 815 on the new topic (logged), and
-- 811's topics edited to "pay" alone (logged)
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by) VALUES
 (814, (SELECT MIN(id) FROM place_categories), 'PHRASE', 'K7四', 'k7 yon', 'K7 bốn', 801),
 (815, (SELECT MIN(id) FROM place_categories), 'VOCAB', 'K7五', 'k7 go', 'K7 năm', 801);
INSERT INTO phrase_topic_links (phrase_id, topic_id) VALUES (814, 'pay'), (815, 'tK7new');
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, new_value, description) VALUES
 (801, 'ACADEMIC_MANAGER', 'PHRASE_CREATED', 'PHRASE', 815, JSON_OBJECT('topicIds', JSON_ARRAY('tK7new')), 'K7 code cũ');
DELETE FROM phrase_topic_links WHERE phrase_id = 811 AND topic_id = 'tQ1';
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, new_value, description) VALUES
 (801, 'ACADEMIC_MANAGER', 'PHRASE_UPDATED', 'PHRASE', 811, JSON_OBJECT('topicIds', JSON_ARRAY('pay')), 'K7 code cũ');

-- an FAQ entry and a guide written with their codes only, FAQ entry 843 moved to another topic, guide 854's topic
-- cleared (both by their codes only); 842, 843 and 853 carry a known updated_at, which section 2 must keep
INSERT INTO faq_entries (id, question, answer, topic_code, published, created_by, updated_by, updated_at) VALUES
 (842, 'Câu hỏi K7 của code cũ?', 'Trả lời K7.', 'LIVING', TRUE, 801, 801, '2026-03-02 02:02:02');
UPDATE faq_entries SET topic_code = 'PROCEDURES', updated_at = '2026-03-03 03:03:03' WHERE id = 843;
INSERT INTO guide_items (id, stage_code, title, topic_code, published, updated_at) VALUES
 (853, 'HOME', 'Cẩm nang K7 của code cũ', 'HEALTH', TRUE, '2026-03-05 05:05:05');
UPDATE guide_items SET topic_code = NULL WHERE id = 854;
