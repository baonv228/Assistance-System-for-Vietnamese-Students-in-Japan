-- Block K8 migration trial: rows in the 15 tables V42 copies into interactions, on a fresh V41 schema, with the edge
-- cases the new UQs and CHECKs care about. Test fixture only (DECISIONS G8): it names the old tables and columns,
-- which V42 keeps. Read by feature/interaction/InteractionsMigrationFlowTest, then checks-v42.sql.
SET @t0 = '2026-12-01 10:00:00';
INSERT INTO users (id, email, display_name, is_adult_confirmed, status) VALUES
 (101, 'k8a@test', 'A', TRUE, 'ACTIVE'), (102, 'k8b@test', 'B', TRUE, 'ACTIVE'), (103, 'k8c@test', 'C', TRUE, 'LOCKED'),
 (104, 'k8d@test', 'D', TRUE, 'ACTIVE'), (105, 'k8e@test', 'E', TRUE, 'DELETED');
INSERT INTO places (id, name_vi, category_id, source, created_by, status, lat, lng) VALUES
 (201, 'P1', 'food', 'TEAM', 101, 'ACTIVE', 35.6, 139.7), (202, 'P2', 'bank', 'TEAM', 101, 'ACTIVE', 35.61, 139.71);
INSERT INTO blogs (id, author_id, title, content, blog_type, status) VALUES
 (301, 101, 'Post 1', 'x', 'POST', 'PUBLISHED'), (302, 101, 'Question 1', 'y', 'QA', 'PUBLISHED'),
 (303, 104, 'Post 2', 'z', 'POST', 'PUBLISHED');
INSERT INTO comments (id, blog_id, author_id, content, status) VALUES
 (401, 301, 104, 'c1', 'PUBLISHED'), (402, 302, 104, 'a1', 'PUBLISHED'), (403, 302, 102, 'r1', 'PUBLISHED');
INSERT INTO reviews (id, author_id, rating, content, place_id, status) VALUES
 (501, 101, 5, 'good place', 201, 'PUBLISHED'), (502, 104, 3, 'ok place', 202, 'PUBLISHED');
INSERT INTO phrases (id, category_id, kind, japanese, romaji, meaning_vi, created_by) VALUES
 (601, 'food', 'PHRASE', 'これ', 'kore', 'cái này', 101), (602, 'food', 'VOCAB', 'みず', 'mizu', 'nước', 101),
 (603, 'bank', 'PHRASE', 'ください', 'kudasai', 'xin', 101), (604, 'bank', 'VOCAB', 'ぎんこう', 'ginkou', 'ngân hàng', 101);

-- likes: posts, comments (an answer and a reply too, one by a LOCKED member), place reviews
INSERT INTO blog_likes (blog_id, user_id, created_at) VALUES (301, 102, @t0), (301, 103, @t0), (302, 102, '2026-12-02 08:00:00');
INSERT INTO comment_likes (comment_id, user_id, created_at) VALUES
 (401, 102, @t0), (402, 101, @t0), (403, 101, '2026-12-03 10:00:00'), (401, 103, '2026-12-03 10:00:00');
INSERT INTO review_likes (review_id, user_id, created_at) VALUES (501, 102, @t0), (502, 101, '2026-12-03 09:00:00');
-- saves (member 102 likes, saves and rates post 301: three rows on one blog_id, three kinds)
INSERT INTO saved_blogs (blog_id, user_id, created_at) VALUES (301, 102, '2026-12-01 11:00:00'), (302, 104, @t0);
INSERT INTO saved_places (user_id, place_id, saved_at) VALUES (102, 201, '2026-12-01 12:00:00'), (104, 202, @t0);
INSERT INTO saved_guides (user_id, guide_id, created_at) VALUES (102, 1, @t0), (104, 2, @t0);
INSERT INTO saved_phrases (user_id, phrase_id, created_at) VALUES (102, 601, @t0), (104, 604, @t0);
-- ratings (created_at <> updated_at: "Đánh giá lại"), one by a LOCKED member, one on a reply of a question
INSERT INTO blog_ratings (blog_id, user_id, stars, created_at, updated_at) VALUES
 (301, 102, 5, @t0, '2026-12-05 10:00:00'), (301, 103, 1, @t0, @t0), (303, 101, 4, @t0, @t0);
INSERT INTO comment_ratings (comment_id, user_id, stars, created_at, updated_at) VALUES
 (401, 102, 4, @t0, @t0), (402, 101, 2, @t0, '2026-12-06 10:00:00'),
 (403, 104, 5, '2026-12-03 10:00:00', '2026-12-03 10:00:00');
-- guide progress: guides without checklist marked done, checklist tasks ticked
INSERT INTO user_guide_progress (user_id, item_id, done_at) VALUES (102, 2, '2026-12-04 10:00:00'), (104, 3, @t0);
INSERT INTO guide_preparation_progress (user_id, task_id, completed_at) VALUES
 (102, 1, '2026-12-04 11:00:00'), (102, 2, '2026-12-04 12:00:00'), (104, 4, @t0);
-- flash cards: learned with 3 answers, learning without answers, both off ("Bỏ đánh dấu") with 1 answer, a pair
-- answered without a marks row, another member; member 101: one card answered twice in the same millisecond (its
-- mark older than its answers) and a pair answered without a marks row
INSERT INTO user_phrase_marks (user_id, phrase_id, is_learned, is_learning, updated_at) VALUES
 (102, 601, TRUE, FALSE, '2026-12-07 10:00:05'), (102, 602, FALSE, TRUE, '2026-12-07 09:00:00'),
 (102, 603, FALSE, FALSE, '2026-12-07 08:00:00'), (104, 601, FALSE, TRUE, '2026-12-07 07:00:00'),
 (101, 602, FALSE, TRUE, '2026-12-07 05:59:59');
INSERT INTO phrase_answer_log (user_id, phrase_id, learned, answered_at) VALUES
 (102, 601, FALSE, '2026-12-07 10:00:01.100'), (102, 601, TRUE, '2026-12-07 10:00:03.250'),
 (102, 601, TRUE, '2026-12-07 10:00:05.999'), (102, 603, TRUE, '2026-12-06 08:00:00.500'),
 (102, 604, TRUE, '2026-12-07 10:00:07.400'), (104, 601, FALSE, '2026-12-07 07:00:00.000'),
 (101, 602, TRUE, '2026-12-07 06:00:00.000'), (101, 602, FALSE, '2026-12-07 06:00:00.000'),
 (101, 603, TRUE, '2026-12-07 06:30:00.999');
-- interests: "Khác" (14) is never offered but an old row may hold it; topic 6 hidden in the catalogue keeps its choice
INSERT INTO user_interest_topics (user_id, topic_id, created_at) VALUES
 (102, 3, @t0), (102, 6, '2026-12-02 10:00:00'), (104, 14, @t0);
UPDATE catalog_items SET is_active = FALSE WHERE id = 6 AND scope = 'BLOG_TOPIC';
-- exam correction 1: blog topics older code created after V41 (only in blog_topics), one of them on an id the
-- catalogue holds in another list; the choices of them are not copied
INSERT INTO blog_topics (id, name, sort_order, is_active, is_other) VALUES (15, 'K8 old-code topic', 15, TRUE, FALSE);
INSERT INTO user_interest_topics (user_id, topic_id, created_at) VALUES (101, 15, '2026-12-08 10:00:00');
SET @other := (SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC');
INSERT INTO blog_topics (id, name, sort_order, is_active, is_other) VALUES (@other, 'K8 colliding topic', 16, TRUE, FALSE);
INSERT INTO user_interest_topics (user_id, topic_id, created_at) VALUES (104, @other, '2026-12-08 11:00:00');
-- blocks both ways, and a third member
INSERT INTO chat_blocks (blocker_id, blocked_id, created_at) VALUES
 (102, 104, @t0), (104, 102, '2026-12-02 10:00:00'), (101, 102, @t0);
