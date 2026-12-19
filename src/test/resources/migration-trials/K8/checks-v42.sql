-- Block K8 migration trial: run after V42 on the rows of seed-v41.sql. Every statement answers one row (name, ok) and
-- ok must be 1. Test fixture only (DECISIONS G8): it names the old tables and columns, which V42 keeps.

-- ---- counts: every old row has its row of interactions (kind + item column)
SELECT 'LIKE of posts' AS name, (SELECT COUNT(*) FROM blog_likes)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'LIKE' AND blog_id IS NOT NULL) AS ok;
SELECT 'LIKE of comments' AS name, (SELECT COUNT(*) FROM comment_likes)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'LIKE' AND comment_id IS NOT NULL) AS ok;
SELECT 'LIKE of reviews' AS name, (SELECT COUNT(*) FROM review_likes)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'LIKE' AND review_id IS NOT NULL) AS ok;
SELECT 'SAVE of posts' AS name, (SELECT COUNT(*) FROM saved_blogs)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'SAVE' AND blog_id IS NOT NULL) AS ok;
SELECT 'SAVE of places' AS name, (SELECT COUNT(*) FROM saved_places)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'SAVE' AND place_id IS NOT NULL) AS ok;
SELECT 'SAVE of guides' AS name, (SELECT COUNT(*) FROM saved_guides)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'SAVE' AND guide_id IS NOT NULL) AS ok;
SELECT 'SAVE of phrases' AS name, (SELECT COUNT(*) FROM saved_phrases)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'SAVE' AND phrase_id IS NOT NULL) AS ok;
SELECT 'RATING of posts' AS name, (SELECT COUNT(*) FROM blog_ratings)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'RATING' AND blog_id IS NOT NULL) AS ok;
SELECT 'RATING of comments' AS name, (SELECT COUNT(*) FROM comment_ratings)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'RATING' AND comment_id IS NOT NULL) AS ok;
SELECT 'DONE of guides' AS name, (SELECT COUNT(*) FROM user_guide_progress)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'DONE' AND guide_id IS NOT NULL) AS ok;
SELECT 'DONE of checklist tasks' AS name, (SELECT COUNT(*) FROM guide_preparation_progress)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'DONE' AND guide_task_id IS NOT NULL) AS ok;
SELECT 'CARD = marks rows + pairs answered without a marks row' AS name,
       (SELECT COUNT(*) FROM user_phrase_marks)
       + (SELECT COUNT(*) FROM (SELECT DISTINCT l.user_id, l.phrase_id FROM phrase_answer_log l WHERE NOT EXISTS (
            SELECT 1 FROM user_phrase_marks m WHERE m.user_id = l.user_id AND m.phrase_id = l.phrase_id)) pairs)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'CARD') AS ok;
SELECT 'INTEREST = choices of catalogue blog topics = old rows minus the two of old-code topics' AS name,
       (SELECT COUNT(*) FROM user_interest_topics u JOIN catalog_items c ON c.id = u.topic_id AND c.scope = 'BLOG_TOPIC')
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'INTEREST')
       AND (SELECT COUNT(*) FROM user_interest_topics) - 2 = (SELECT COUNT(*) FROM interactions WHERE kind = 'INTEREST')
       AS ok;
SELECT 'BLOCK' AS name, (SELECT COUNT(*) FROM chat_blocks)
       = (SELECT COUNT(*) FROM interactions WHERE kind = 'BLOCK') AS ok;
SELECT 'nothing else copied' AS name, (SELECT COUNT(*) FROM interactions) = 41 AS ok;

-- ---- values: no old row without an identical copy
SELECT 'likes keep their time' AS name, NOT EXISTS (SELECT 1 FROM blog_likes o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'LIKE' AND i.blog_id = o.blog_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at AND i.value IS NULL AND i.updated_at IS NULL))
       AND NOT EXISTS (SELECT 1 FROM comment_likes o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'LIKE' AND i.comment_id = o.comment_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at))
       AND NOT EXISTS (SELECT 1 FROM review_likes o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'LIKE' AND i.review_id = o.review_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at)) AS ok;
SELECT 'saves keep their time (saved_places.saved_at -> created_at)' AS name,
       NOT EXISTS (SELECT 1 FROM saved_blogs o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'SAVE' AND i.blog_id = o.blog_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at))
       AND NOT EXISTS (SELECT 1 FROM saved_places o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'SAVE' AND i.place_id = o.place_id AND i.user_id = o.user_id
           AND i.created_at = o.saved_at))
       AND NOT EXISTS (SELECT 1 FROM saved_guides o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'SAVE' AND i.guide_id = o.guide_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at))
       AND NOT EXISTS (SELECT 1 FROM saved_phrases o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'SAVE' AND i.phrase_id = o.phrase_id AND i.user_id = o.user_id
           AND i.created_at = o.created_at)) AS ok;
SELECT 'ratings: stars -> value, created_at and updated_at kept' AS name,
       NOT EXISTS (SELECT 1 FROM blog_ratings o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'RATING' AND i.blog_id = o.blog_id AND i.user_id = o.user_id
           AND i.value = o.stars AND i.created_at = o.created_at AND i.updated_at = o.updated_at))
       AND NOT EXISTS (SELECT 1 FROM comment_ratings o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'RATING' AND i.comment_id = o.comment_id AND i.user_id = o.user_id
           AND i.value = o.stars AND i.created_at = o.created_at AND i.updated_at = o.updated_at)) AS ok;
SELECT 'done: item_id -> guide_id, task_id -> guide_task_id, done_at / completed_at -> created_at' AS name,
       NOT EXISTS (SELECT 1 FROM user_guide_progress o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'DONE' AND i.guide_id = o.item_id AND i.user_id = o.user_id
           AND i.created_at = o.done_at))
       AND NOT EXISTS (SELECT 1 FROM guide_preparation_progress o WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'DONE' AND i.guide_task_id = o.task_id AND i.user_id = o.user_id
           AND i.created_at = o.completed_at)) AS ok;
SELECT 'cards: learned 1, learning 0, neither NULL, updated_at kept' AS name,
       NOT EXISTS (SELECT 1 FROM user_phrase_marks m WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'CARD' AND i.phrase_id = m.phrase_id AND i.user_id = m.user_id
           AND i.value <=> CASE WHEN m.is_learned THEN 1 WHEN m.is_learning THEN 0 END
           AND i.updated_at = m.updated_at)) AS ok;
SELECT 'cards: answered_at = the last logged answer of the pair, NULL without one' AS name,
       NOT EXISTS (SELECT 1 FROM interactions i WHERE i.kind = 'CARD' AND NOT (i.answered_at <=> (
         SELECT MAX(l.answered_at) FROM phrase_answer_log l WHERE l.user_id = i.user_id AND l.phrase_id = i.phrase_id)))
       AS ok;
SELECT 'cards: each member keeps the time of the last answer (the 1.5 s rule)' AS name,
       NOT EXISTS (SELECT 1 FROM (SELECT user_id, MAX(answered_at) AS last_at FROM phrase_answer_log GROUP BY user_id) o
         WHERE NOT o.last_at <=> (SELECT MAX(i.answered_at) FROM interactions i
                                  WHERE i.user_id = o.user_id AND i.kind = 'CARD')) AS ok;
SELECT 'cards: created_at never later than the first answer' AS name,
       NOT EXISTS (SELECT 1 FROM interactions i WHERE i.kind = 'CARD' AND i.created_at > (
         SELECT MIN(l.answered_at) FROM phrase_answer_log l WHERE l.user_id = i.user_id AND l.phrase_id = i.phrase_id))
       AS ok;
SELECT 'blocks: blocker -> user_id, blocked -> member_id, time kept' AS name,
       NOT EXISTS (SELECT 1 FROM chat_blocks b WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'BLOCK' AND i.user_id = b.blocker_id
           AND i.member_id = b.blocked_id AND i.created_at = b.created_at)) AS ok;
SELECT 'interests: copied with their time, every topic a catalogue blog topic' AS name,
       NOT EXISTS (SELECT 1 FROM user_interest_topics u JOIN catalog_items c ON c.id = u.topic_id
                     AND c.scope = 'BLOG_TOPIC' WHERE NOT EXISTS (
         SELECT 1 FROM interactions i WHERE i.kind = 'INTEREST' AND i.topic_id = u.topic_id AND i.user_id = u.user_id
           AND i.created_at = u.created_at))
       AND NOT EXISTS (SELECT 1 FROM interactions i WHERE i.kind = 'INTEREST' AND NOT EXISTS (
         SELECT 1 FROM catalog_items c WHERE c.id = i.topic_id AND c.scope = 'BLOG_TOPIC')) AS ok;
SELECT 'interests: the hidden topic and "Khác" kept, the old-code topics left out' AS name,
       (SELECT COUNT(*) FROM interactions WHERE kind = 'INTEREST' AND topic_id IN (6, 14)) = 2
       AND NOT EXISTS (SELECT 1 FROM interactions WHERE kind = 'INTEREST' AND (topic_id = 15
         OR topic_id = (SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC'))) AS ok;

-- ---- expand only: the old tables stay, untouched
SELECT 'the 15 old tables are still there' AS name,
       (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN (
         'blog_likes', 'comment_likes', 'review_likes', 'saved_blogs', 'saved_places', 'saved_guides', 'saved_phrases',
         'blog_ratings', 'comment_ratings', 'user_guide_progress', 'guide_preparation_progress', 'user_phrase_marks',
         'phrase_answer_log', 'user_interest_topics', 'chat_blocks')) = 15 AS ok;
