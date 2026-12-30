-- V56: database slimming, last step of block K8 (V42): every action of a member (like, save, rating, done, flash card,
-- interest, block) lives in interactions. Runs after V55.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Section 1 counts the rows older code wrote into the old tables since V42 started: V42 copied them once and nothing
-- copies again (it would bring back likes and saves taken back meanwhile). The script stops with error 3141 (invalid
-- JSON) before dropping anything when it counts a row, or when V42 has no row in flyway_schema_history: look at those
-- rows; if they are given up, delete them from the old table first. Section 2 drops the 15 tables in one statement.

SET time_zone = '+00:00';
SET @v42 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '42' AND script LIKE 'V42\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
SELECT IF(@v42 IS NULL, 'STOP: no successful V42 row in flyway_schema_history', 'ok') AS v42_check;
-- Stops the script (error 3141) when V42 has no history row: restore the row of V42 first.
DO JSON_EXTRACT(IF(@v42 IS NULL, 'no V42 history row', '[]'), '$');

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
