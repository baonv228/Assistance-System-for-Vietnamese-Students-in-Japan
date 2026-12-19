-- Block K6 migration trial: run after V40 on the rows of seed-v39.sql. Every statement answers one row (name, ok) and
-- ok must be 1. Test fixture only (DECISIONS G8): it names the old tables, which V40 keeps.

SELECT 'old tables unchanged' AS name,
       (SELECT COUNT(*) FROM user_daily_usage) = 6 AND (SELECT COUNT(*) FROM assistant_daily_usage) = 4
       AND (SELECT COUNT(*) FROM api_usage) = 10
       AND (SELECT SUM(posts) + SUM(pins) + SUM(videos) FROM user_daily_usage) = 11
       AND (SELECT SUM(questions) + SUM(documents) FROM assistant_daily_usage) = 42 AS ok;
SELECT 'one DAY row of amount 0 for every old member row' AS name,
       (SELECT COUNT(*) FROM usage_counters WHERE counter = 'DAY') = (SELECT COUNT(*) FROM user_daily_usage)
       AND NOT EXISTS (SELECT 1 FROM user_daily_usage o WHERE NOT EXISTS (
           SELECT 1 FROM usage_counters n WHERE n.usage_date = o.usage_date AND n.owner_key = o.user_id
             AND n.user_id = o.user_id AND n.counter = 'DAY' AND n.amount = 0)) AS ok;
SELECT 'posts, pins, videos equal row by row (missing = 0, negatives not copied)' AS name, NOT EXISTS (
       SELECT 1 FROM user_daily_usage o
       WHERE GREATEST(o.posts, 0) <> COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date
                                               AND n.owner_key = o.user_id AND n.counter = 'POSTS'), 0)
          OR GREATEST(o.pins, 0) <> COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date
                                              AND n.owner_key = o.user_id AND n.counter = 'PINS'), 0)
          OR GREATEST(o.videos, 0) <> COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date
                                                AND n.owner_key = o.user_id AND n.counter = 'VIDEOS'), 0)) AS ok;
SELECT 'questions, documents equal row by row (missing = 0)' AS name, NOT EXISTS (
       SELECT 1 FROM assistant_daily_usage o
       WHERE o.questions <> COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date
                                      AND n.owner_key = o.user_id AND n.counter = 'ASSISTANT_QUESTIONS'), 0)
          OR o.documents <> COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date
                                      AND n.owner_key = o.user_id AND n.counter = 'ASSISTANT_DOCUMENTS'), 0)) AS ok;
SELECT 'server rows: rounded, capped, member counter names and zeros left out' AS name, NOT EXISTS (
       SELECT 1 FROM api_usage o
       WHERE COALESCE((SELECT amount FROM usage_counters n WHERE n.usage_date = o.usage_date AND n.owner_key = 0
                         AND n.user_id IS NULL AND n.counter = o.service), 0)
             <> IF(o.service IN ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS'), 0,
                   LEAST(ROUND(o.amount), 2147483647))) AS ok;
SELECT 'nothing else was made' AS name,
       (SELECT COUNT(*) FROM usage_counters)
       = (SELECT COUNT(*) FROM user_daily_usage)
         + (SELECT COUNT(*) FROM user_daily_usage WHERE posts > 0) + (SELECT COUNT(*) FROM user_daily_usage WHERE pins > 0)
         + (SELECT COUNT(*) FROM user_daily_usage WHERE videos > 0)
         + (SELECT COUNT(*) FROM assistant_daily_usage WHERE questions > 0)
         + (SELECT COUNT(*) FROM assistant_daily_usage WHERE documents > 0)
         + (SELECT COUNT(*) FROM api_usage WHERE ROUND(amount) > 0
            AND service NOT IN ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')) AS ok;
