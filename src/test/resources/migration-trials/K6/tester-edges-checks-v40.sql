-- Block K6 migration trial, independent tester: run after V40 on the rows of tester-edges-v39.sql. Every statement
-- answers one row (name, ok) and ok must be 1. Test fixture only (DECISIONS G8): it names the old tables, which V40 keeps.

SELECT 'old tables unchanged' AS name,
       (SELECT COUNT(*) FROM user_daily_usage) = 4 AND (SELECT COUNT(*) FROM assistant_daily_usage) = 4
       AND (SELECT COUNT(*) FROM api_usage) = 15
       AND (SELECT SUM(posts) FROM user_daily_usage) = 0 AND (SELECT SUM(videos) FROM user_daily_usage) = 32768
       AND (SELECT SUM(questions) FROM assistant_daily_usage) = 2147483644 AS ok;
SELECT 'every old member row has its DAY row' AS name, NOT EXISTS (
       SELECT 1 FROM user_daily_usage o WHERE NOT EXISTS (
           SELECT 1 FROM usage_counters n WHERE n.usage_date = o.usage_date AND n.owner_key = o.user_id
             AND n.user_id = o.user_id AND n.counter = 'DAY' AND n.amount = 0)) AS ok;
