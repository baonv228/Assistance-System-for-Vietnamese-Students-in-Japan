-- =====================================================================================================================
-- Contract step of block K8 (docs/database/rut-gon-50-bang/README.md, section 4.9): drops the 15 tables that V42
-- (src/main/resources/db/migration/V42__member_interactions.sql) copied into `interactions`.
--
-- NOT a Flyway migration and never run by the build or by an agent. When the conditions below hold, copy it into the
-- next free db/migration/V<n>__drop_old_interaction_tables.sql, back the database up and apply it with Flyway.
--
-- Run it only when ALL of these hold:
--   1. the code that reads and writes `interactions` (block K8) is deployed on senpaioi.com;
--   2. every branch and developer that still runs against the shared database has merged block K8: older code writes
--      likes, saves, ratings, guide progress, flash card marks and answers, interests and chat blocks into the tables
--      below and reads them back. V42 copied them once; nothing written there afterwards reaches `interactions`
--      (no catch-up copy: DECISIONS K8 / spec Q1; it would also bring back likes and saves removed meanwhile). Apply
--      V42 and deploy the K8 code in one maintenance window, so the pre-check below reads 0;
--   3. the database was backed up just before;
--   4. it runs AFTER contract/K7.sql. K7's contract deletes the "Chủ đề quan tâm" rows that name no blog topic and
--      re-adds fk_uit_topic on catalog_items; this file then drops user_interest_topics together with that key. If
--      this file already ran, skip the two statements of K7's section 3 that name user_interest_topics.
--
-- Before V42 is applied to a database where older code may still run (read only; the K8 row of contract/README.md):
-- the "Chủ đề quan tâm" choices V42 will not copy, because their blog topic is not in catalog_items (a topic older
-- code created after V41, which the K7 code does not show; DECISIONS K8: not copied, members choose again):
--   SELECT COUNT(*) FROM user_interest_topics u
--   LEFT JOIN catalog_items c ON c.id = u.topic_id AND c.scope = 'BLOG_TOPIC' WHERE c.id IS NULL;
--
-- Section 1 counts the rows older code wrote into the old tables since V42 started (V42's flyway_schema_history row
-- minus its run time, rounded up to the next second, in UTC as the application writes its times); every number must
-- be 0. Deletions older code made after V42 (an unlike, an unsave) cannot be seen there; that is why condition 2
-- matters. The script stops with error 3141 (invalid JSON) before dropping anything when no successful V42 row
-- exists (set @v42 by hand to the UTC time V42 started) or when section 1 counts a row (investigate; if those rows
-- are given up, write it down in the pull request, delete them from the old table and run the file again). A local
-- or test database where tests of older code wrote the old tables after V42 needs the same clean-up.
-- Section 2 drops the 15 tables; no other table holds a foreign key to them, so their order does not matter.
-- Tried on the scratch server (block K8 report): after V42 and contract/K7.sql, exit 0, `interactions` unchanged.
-- =====================================================================================================================

SET time_zone = '+00:00';
SET @v42 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '42' AND script LIKE 'V42\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
SELECT IF(@v42 IS NULL, 'STOP: no successful V42 row in flyway_schema_history', 'ok') AS v42_check;
-- Stops the script (error 3141) when V42 has no history row: set @v42 by hand to the UTC time V42 started.
DO JSON_EXTRACT(IF(@v42 IS NULL, 'no V42 history row: set @v42 by hand', '[]'), '$');

-- ------------------------------------------------------------------- 1. pre-check (read only)

SELECT 'blog_likes' AS old_table, COUNT(*) AS written_after_v42 FROM blog_likes WHERE created_at >= @v42
UNION ALL SELECT 'comment_likes', COUNT(*) FROM comment_likes WHERE created_at >= @v42
UNION ALL SELECT 'review_likes', COUNT(*) FROM review_likes WHERE created_at >= @v42
UNION ALL SELECT 'saved_blogs', COUNT(*) FROM saved_blogs WHERE created_at >= @v42
UNION ALL SELECT 'saved_places', COUNT(*) FROM saved_places WHERE saved_at >= @v42
UNION ALL SELECT 'saved_guides', COUNT(*) FROM saved_guides WHERE created_at >= @v42
UNION ALL SELECT 'saved_phrases', COUNT(*) FROM saved_phrases WHERE created_at >= @v42
UNION ALL SELECT 'blog_ratings', COUNT(*) FROM blog_ratings WHERE updated_at >= @v42
UNION ALL SELECT 'comment_ratings', COUNT(*) FROM comment_ratings WHERE updated_at >= @v42
UNION ALL SELECT 'user_guide_progress', COUNT(*) FROM user_guide_progress WHERE done_at >= @v42
UNION ALL SELECT 'guide_preparation_progress', COUNT(*) FROM guide_preparation_progress WHERE completed_at >= @v42
UNION ALL SELECT 'user_phrase_marks', COUNT(*) FROM user_phrase_marks WHERE updated_at >= @v42
UNION ALL SELECT 'phrase_answer_log', COUNT(*) FROM phrase_answer_log WHERE answered_at >= @v42
UNION ALL SELECT 'user_interest_topics', COUNT(*) FROM user_interest_topics WHERE created_at >= @v42
UNION ALL SELECT 'chat_blocks', COUNT(*) FROM chat_blocks WHERE created_at >= @v42;

-- Stops the script (error 3141) when a row of the pre-check is not 0.
DO JSON_EXTRACT(IF(
       (SELECT COUNT(*) FROM blog_likes WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM comment_likes WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM review_likes WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM saved_blogs WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM saved_places WHERE saved_at >= @v42)
     + (SELECT COUNT(*) FROM saved_guides WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM saved_phrases WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM blog_ratings WHERE updated_at >= @v42)
     + (SELECT COUNT(*) FROM comment_ratings WHERE updated_at >= @v42)
     + (SELECT COUNT(*) FROM user_guide_progress WHERE done_at >= @v42)
     + (SELECT COUNT(*) FROM guide_preparation_progress WHERE completed_at >= @v42)
     + (SELECT COUNT(*) FROM user_phrase_marks WHERE updated_at >= @v42)
     + (SELECT COUNT(*) FROM phrase_answer_log WHERE answered_at >= @v42)
     + (SELECT COUNT(*) FROM user_interest_topics WHERE created_at >= @v42)
     + (SELECT COUNT(*) FROM chat_blocks WHERE created_at >= @v42) > 0,
       'older code wrote old interaction tables after V42: see the pre-check', '[]'), '$');

-- ------------------------------------------------------------------- 2. drops

DROP TABLE IF EXISTS
  blog_likes, comment_likes, review_likes,
  saved_blogs, saved_places, saved_guides, saved_phrases,
  blog_ratings, comment_ratings,
  user_guide_progress, guide_preparation_progress,
  user_phrase_marks, phrase_answer_log,
  user_interest_topics,
  chat_blocks;
