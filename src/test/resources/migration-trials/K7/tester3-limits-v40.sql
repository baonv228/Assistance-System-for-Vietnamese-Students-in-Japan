-- K7 test-3 (independent tester): rows written at V40 for K7NameLimitsTester3FlowTest (ids 8901-8999).
-- Names at the exact lengths the old columns allowed, in letters of two and three bytes (blog topic and learning topic
-- names 60, FAQ and guide topic titles 100, a stage title 120, icons 50), and activity-log rows that must not move the
-- id reserve of V41 (no target id, another target type) next to one that must (a blog topic id above every other).
-- Letters as hex literals so the bytes are exact: E1BB87 = U+1EC7, E1BBAF = U+1EEF, C6A1 = U+01A1, E1BAA1 = U+1EA1,
-- E1BAB1 = U+1EB1.
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active)
VALUES (8901, REPEAT(_utf8mb4 X'E1BB87', 60), 0, 30, 1);

INSERT INTO learning_topics (id, name, icon) VALUES ('k7t3lim', REPEAT(_utf8mb4 X'E1BBAF', 60), REPEAT('i', 50));

INSERT INTO faq_topics (code, title, sort_order) VALUES ('K7T3LIMF', REPEAT(_utf8mb4 X'C6A1', 100), 80);

INSERT INTO guide_topics (code, title, sort_order) VALUES ('K7T3LIMG', REPEAT(_utf8mb4 X'E1BAA1', 100), 80);

UPDATE guide_stages SET title = REPEAT(_utf8mb4 X'E1BAB1', 120) WHERE code = 'LEAVE';

UPDATE guide_stages SET icon = REPEAT('h', 50) WHERE code = 'HOME';

INSERT INTO activity_logs (action, target_type, target_id, description) VALUES
 ('BLOG_TOPIC_DELETED', 'BLOG_TOPIC', 8950, 'k7t3: the largest blog topic id ever given'),
 ('BLOG_TOPIC_REORDERED', 'BLOG_TOPIC', NULL, 'k7t3: no target id'),
 ('USER_LOCKED', 'USER', 999999, 'k7t3: another target type');
