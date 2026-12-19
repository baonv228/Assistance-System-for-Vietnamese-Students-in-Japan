-- V42 (block K8 of docs/database/rut-gon-50-bang, section 4.9): "Tương tác của thành viên" in one table.
-- Each row is one member (user_id) doing one thing (kind) to one item; it replaces 15 tables that all had the shape
-- "member – item – time":
--   LIKE     post/question (blog_id), comment/answer/reply (comment_id), place or event review (review_id)
--            ← blog_likes, comment_likes, review_likes
--   SAVE     post/question (blog_id), place (place_id), guide (guide_id), phrase (phrase_id)
--            ← saved_blogs, saved_places, saved_guides, saved_phrases
--   RATING   post (blog_id), comment/answer/reply (comment_id); value = stars 1–5 ← blog_ratings, comment_ratings
--   DONE     guide without a checklist (guide_id), checklist task (guide_task_id)
--            ← user_guide_progress, guide_preparation_progress
--   CARD     phrase (phrase_id); value 0 = "Chưa thuộc", 1 = "Đã thuộc", NULL = neither ("Bỏ đánh dấu");
--            answered_at = the member's last flash card answer of that phrase, to the millisecond
--            ← user_phrase_marks, phrase_answer_log (only the last answer of each card is kept: the 1.5 s rule of
--              the daily quests needs the member's previous answer, MAX(answered_at), nothing more)
--   INTEREST blog topic chosen in "Chủ đề quan tâm" (topic_id → catalog_items, scope BLOG_TOPIC, ids of V41)
--            ← user_interest_topics
--   BLOCK    the member blocked in "Tin nhắn" (member_id; user_id is the blocker) ← chat_blocks
-- Exclusive arc: one nullable column per kind of item, CHECK exactly one set and a valid kind–item pair, one UQ per
-- item column (item, kind, user) in place of the old primary keys, ON DELETE CASCADE everywhere as before.
--
-- Expand step only: the 15 old tables stay (the code of the live site and of other branches still reads them) and
-- are dropped later by docs/database/rut-gon-50-bang/contract/K8.sql. Ids, timestamps and values are copied as they
-- are. Each old primary key maps one to one onto a new UQ, so no row is merged or lost, except:
--   - phrase_answer_log, whose rows of one (member, phrase) become the answered_at (latest answer) of that card's row;
--   - a "Chủ đề quan tâm" choice of a blog topic that is not in catalog_items (a topic older code created after V41,
--     which the new code does not show): not copied (see the INTEREST section).
-- Needs V41 (catalog_items with the blog topic ids kept).

CREATE TABLE interactions (
  id             BIGINT      AUTO_INCREMENT PRIMARY KEY,
  user_id        BIGINT      NOT NULL,            -- the member who acts (the blocker for BLOCK)
  kind           VARCHAR(10) NOT NULL,
  blog_id        BIGINT      NULL,
  comment_id     BIGINT      NULL,
  review_id      BIGINT      NULL,
  place_id       BIGINT      NULL,
  guide_id       BIGINT      NULL,
  guide_task_id  BIGINT      NULL,
  phrase_id      BIGINT      NULL,
  topic_id       BIGINT      NULL,
  member_id      BIGINT      NULL,
  value          TINYINT     NULL,                -- RATING: stars 1–5; CARD: 0 / 1 / NULL; else NULL
  answered_at    DATETIME(3) NULL,                -- CARD only
  created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME    NULL,                -- RATING and CARD: when value last changed
  UNIQUE KEY uq_inter_blog    (blog_id, kind, user_id),
  UNIQUE KEY uq_inter_comment (comment_id, kind, user_id),
  UNIQUE KEY uq_inter_review  (review_id, kind, user_id),
  UNIQUE KEY uq_inter_place   (place_id, kind, user_id),
  UNIQUE KEY uq_inter_guide   (guide_id, kind, user_id),
  UNIQUE KEY uq_inter_task    (guide_task_id, kind, user_id),
  UNIQUE KEY uq_inter_phrase  (phrase_id, kind, user_id),
  UNIQUE KEY uq_inter_topic   (topic_id, kind, user_id),
  UNIQUE KEY uq_inter_member  (member_id, kind, user_id),
  -- "Đã lưu", "Người đã chặn", learnt interests (newest first, last 90 days), deletion by kind
  KEY idx_inter_user_kind_created (user_id, kind, created_at),
  -- the member's previous flash card answer (daily quests, min-answer-interval-ms)
  KEY idx_inter_user_kind_answered (user_id, kind, answered_at),
  CONSTRAINT ck_inter_kind CHECK (kind IN ('LIKE', 'SAVE', 'RATING', 'DONE', 'CARD', 'INTEREST', 'BLOCK')),
  CONSTRAINT ck_inter_one_target CHECK (
      (blog_id IS NOT NULL) + (comment_id IS NOT NULL) + (review_id IS NOT NULL) + (place_id IS NOT NULL)
    + (guide_id IS NOT NULL) + (guide_task_id IS NOT NULL) + (phrase_id IS NOT NULL) + (topic_id IS NOT NULL)
    + (member_id IS NOT NULL) = 1),
  CONSTRAINT ck_inter_kind_target CHECK (
       (kind = 'LIKE'     AND (blog_id IS NOT NULL OR comment_id IS NOT NULL OR review_id IS NOT NULL))
    OR (kind = 'SAVE'     AND (blog_id IS NOT NULL OR place_id IS NOT NULL OR guide_id IS NOT NULL
                               OR phrase_id IS NOT NULL))
    OR (kind = 'RATING'   AND (blog_id IS NOT NULL OR comment_id IS NOT NULL))
    OR (kind = 'DONE'     AND (guide_id IS NOT NULL OR guide_task_id IS NOT NULL))
    OR (kind = 'CARD'     AND phrase_id IS NOT NULL)
    OR (kind = 'INTEREST' AND topic_id IS NOT NULL)
    OR (kind = 'BLOCK'    AND member_id IS NOT NULL)),
  -- IS NOT NULL spelled out: a CHECK that evaluates to NULL passes
  CONSTRAINT ck_inter_value CHECK (
       (kind = 'RATING' AND value IS NOT NULL AND value BETWEEN 1 AND 5)
    OR (kind = 'CARD'   AND (value IS NULL OR value IN (0, 1)))
    OR (kind NOT IN ('RATING', 'CARD') AND value IS NULL)),
  CONSTRAINT ck_inter_answered CHECK (answered_at IS NULL OR kind = 'CARD'),
  CONSTRAINT ck_inter_block_self CHECK (member_id IS NULL OR member_id <> user_id),
  CONSTRAINT fk_inter_user    FOREIGN KEY (user_id)       REFERENCES users(id)                   ON DELETE CASCADE,
  CONSTRAINT fk_inter_blog    FOREIGN KEY (blog_id)       REFERENCES blogs(id)                   ON DELETE CASCADE,
  CONSTRAINT fk_inter_comment FOREIGN KEY (comment_id)    REFERENCES comments(id)                ON DELETE CASCADE,
  CONSTRAINT fk_inter_review  FOREIGN KEY (review_id)     REFERENCES reviews(id)                 ON DELETE CASCADE,
  CONSTRAINT fk_inter_place   FOREIGN KEY (place_id)      REFERENCES places(id)                  ON DELETE CASCADE,
  CONSTRAINT fk_inter_guide   FOREIGN KEY (guide_id)      REFERENCES guide_items(id)             ON DELETE CASCADE,
  CONSTRAINT fk_inter_task    FOREIGN KEY (guide_task_id) REFERENCES guide_preparation_tasks(id) ON DELETE CASCADE,
  CONSTRAINT fk_inter_phrase  FOREIGN KEY (phrase_id)     REFERENCES phrases(id)                 ON DELETE CASCADE,
  CONSTRAINT fk_inter_topic   FOREIGN KEY (topic_id)      REFERENCES catalog_items(id)           ON DELETE CASCADE,
  CONSTRAINT fk_inter_member  FOREIGN KEY (member_id)     REFERENCES users(id)                   ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- LIKE
INSERT INTO interactions (user_id, kind, blog_id, created_at)
SELECT user_id, 'LIKE', blog_id, created_at FROM blog_likes ORDER BY created_at, blog_id, user_id;
INSERT INTO interactions (user_id, kind, comment_id, created_at)
SELECT user_id, 'LIKE', comment_id, created_at FROM comment_likes ORDER BY created_at, comment_id, user_id;
INSERT INTO interactions (user_id, kind, review_id, created_at)
SELECT user_id, 'LIKE', review_id, created_at FROM review_likes ORDER BY created_at, review_id, user_id;

-- ---------------------------------------------------------------- SAVE (saved_places calls its time saved_at)
INSERT INTO interactions (user_id, kind, blog_id, created_at)
SELECT user_id, 'SAVE', blog_id, created_at FROM saved_blogs ORDER BY created_at, blog_id, user_id;
INSERT INTO interactions (user_id, kind, place_id, created_at)
SELECT user_id, 'SAVE', place_id, saved_at FROM saved_places ORDER BY saved_at, place_id, user_id;
INSERT INTO interactions (user_id, kind, guide_id, created_at)
SELECT user_id, 'SAVE', guide_id, created_at FROM saved_guides ORDER BY created_at, guide_id, user_id;
INSERT INTO interactions (user_id, kind, phrase_id, created_at)
SELECT user_id, 'SAVE', phrase_id, created_at FROM saved_phrases ORDER BY created_at, phrase_id, user_id;

-- ---------------------------------------------------------------- RATING (stars were CHECKed 1–5 already)
INSERT INTO interactions (user_id, kind, blog_id, value, created_at, updated_at)
SELECT user_id, 'RATING', blog_id, stars, created_at, updated_at FROM blog_ratings
ORDER BY created_at, blog_id, user_id;
INSERT INTO interactions (user_id, kind, comment_id, value, created_at, updated_at)
SELECT user_id, 'RATING', comment_id, stars, created_at, updated_at FROM comment_ratings
ORDER BY created_at, comment_id, user_id;

-- ---------------------------------------------------------------- DONE
INSERT INTO interactions (user_id, kind, guide_id, created_at)
SELECT user_id, 'DONE', item_id, done_at FROM user_guide_progress ORDER BY done_at, item_id, user_id;
INSERT INTO interactions (user_id, kind, guide_task_id, created_at)
SELECT user_id, 'DONE', task_id, completed_at FROM guide_preparation_progress ORDER BY completed_at, task_id, user_id;

-- ---------------------------------------------------------------- CARD
-- 1. Every user_phrase_marks row (both flags off = "Bỏ đánh dấu" → value NULL, the row and its answer time stay),
--    with the time of its last logged answer. created_at = the earliest time known for the card (cut to the
--    second, never rounded up past the answer). ck_mark_card (never both flags) makes the CASE exact.
INSERT INTO interactions (user_id, kind, phrase_id, value, answered_at, created_at, updated_at)
SELECT m.user_id, 'CARD', m.phrase_id,
       CASE WHEN m.is_learned THEN 1 WHEN m.is_learning THEN 0 END,
       l.last_at,
       LEAST(m.updated_at, COALESCE(l.first_sec, m.updated_at)),
       m.updated_at
FROM user_phrase_marks m
LEFT JOIN (SELECT user_id, phrase_id, MAX(answered_at) AS last_at,
                  MIN(answered_at) - INTERVAL MICROSECOND(MIN(answered_at)) MICROSECOND AS first_sec
           FROM phrase_answer_log GROUP BY user_id, phrase_id) l
       ON l.user_id = m.user_id AND l.phrase_id = m.phrase_id
ORDER BY m.updated_at, m.phrase_id, m.user_id;
-- 2. Answers logged for a phrase without a marks row (only test fixtures write such rows): a card with no mark
--    ("Chưa luyện", as before) that keeps the answer time, so each member's MAX(answered_at) is unchanged.
INSERT INTO interactions (user_id, kind, phrase_id, value, answered_at, created_at)
SELECT l.user_id, 'CARD', l.phrase_id, NULL, MAX(l.answered_at),
       MIN(l.answered_at) - INTERVAL MICROSECOND(MIN(l.answered_at)) MICROSECOND
FROM phrase_answer_log l
WHERE NOT EXISTS (SELECT 1 FROM user_phrase_marks m WHERE m.user_id = l.user_id AND m.phrase_id = l.phrase_id)
GROUP BY l.user_id, l.phrase_id
ORDER BY MIN(l.answered_at), l.phrase_id, l.user_id;

-- ---------------------------------------------------------------- INTEREST
-- V41 copied every blog topic into catalog_items with its id (scope BLOG_TOPIC), so topic_id is copied as it is.
-- V41 also dropped fk_uit_topic: a blog topic created by older code after V41 is only in blog_topics, the new code
-- does not show it, and a choice of it is not copied (the join below; without it fk_inter_topic would stop this
-- migration half-way). Count such choices before applying (read only, see contract/K8.sql):
--   SELECT COUNT(*) FROM user_interest_topics u
--   LEFT JOIN catalog_items c ON c.id = u.topic_id AND c.scope = 'BLOG_TOPIC' WHERE c.id IS NULL;
INSERT INTO interactions (user_id, kind, topic_id, created_at)
SELECT u.user_id, 'INTEREST', u.topic_id, u.created_at
FROM user_interest_topics u
JOIN catalog_items c ON c.id = u.topic_id AND c.scope = 'BLOG_TOPIC'
ORDER BY u.created_at, u.topic_id, u.user_id;

-- ---------------------------------------------------------------- BLOCK (blocker → user_id, blocked → member_id)
INSERT INTO interactions (user_id, kind, member_id, created_at)
SELECT blocker_id, 'BLOCK', blocked_id, created_at FROM chat_blocks ORDER BY created_at, blocked_id, blocker_id;
