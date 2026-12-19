-- =====================================================================================================================
-- Contract step of block K6 (docs/database/rut-gon-50-bang/README.md, sections 4.13 and 7.2): drops api_usage,
-- user_daily_usage and assistant_daily_usage, replaced by usage_counters (V40__usage_counters.sql). NOT a Flyway
-- migration yet and never run by hand on the shared database: once the K6 code runs everywhere, it is copied into the
-- next free db/migration/V<n>__drop_old_usage_tables.sql and applied with Flyway (after a backup).
--
-- Run it only when ALL of these hold:
--   1. senpaioi.com and every branch or developer that uses the shared database (103.140.249.78) run the K6 code
--      (V40 or later). The code of before still reads and writes these three tables: the pages that count (Write Post,
--      reviews, pins, comments, Tin nhắn, Trợ lý Senpai, the Admin's quotas) would answer 500 once they are gone.
--   2. Section 1 below runs first, in the same migration. V40 itself should be applied with Flyway in the same short
--      maintenance window as the deploy of the K6 code (README 7.2.2), so that little is counted in the old tables
--      only; what was is caught up here, never by hand-run SQL.
-- =====================================================================================================================

-- ------------------------------------------------------------------- 1. catch up with counts of the code of before
-- Between V40 and the deploy the code of before kept counting in the old tables. Each counter takes the larger of both
-- sides (GREATEST), so running this twice changes nothing and nothing already in usage_counters is lowered. A count
-- made in both places during the overlap is not added twice; one made only by the code of before after the copy is
-- kept. (For the server counters during an overlap the true total is somewhat higher than GREATEST; they only feed the
-- Admin's quota bars of the day.)
-- The assistant's counters of accounts deleted by the K6 code ("Xóa tài khoản" deletes them from usage_counters only)
-- are not put back. Assistant rows older than 60 days that the K6 code's 03:55 clean-up removed may come back; the next
-- clean-up deletes them again.
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT s.usage_date, s.user_id, s.user_id, 'DAY', 0 FROM user_daily_usage AS s
ON DUPLICATE KEY UPDATE amount = usage_counters.amount;

INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT * FROM (
    SELECT usage_date, user_id AS owner_key, user_id, 'POSTS' AS counter, posts AS amount FROM user_daily_usage
    WHERE posts > 0
    UNION ALL
    SELECT usage_date, user_id, user_id, 'PINS', pins FROM user_daily_usage WHERE pins > 0
    UNION ALL
    SELECT usage_date, user_id, user_id, 'VIDEOS', videos FROM user_daily_usage WHERE videos > 0
    UNION ALL
    SELECT a.usage_date, a.user_id, a.user_id, 'ASSISTANT_QUESTIONS', a.questions FROM assistant_daily_usage AS a
    JOIN users AS u ON u.id = a.user_id AND u.status <> 'DELETED'
    WHERE a.questions > 0
    UNION ALL
    SELECT a.usage_date, a.user_id, a.user_id, 'ASSISTANT_DOCUMENTS', a.documents FROM assistant_daily_usage AS a
    JOIN users AS u ON u.id = a.user_id AND u.status <> 'DELETED'
    WHERE a.documents > 0
    UNION ALL
    SELECT usage_date, 0, NULL, service, CAST(LEAST(ROUND(amount), 2147483647) AS SIGNED) FROM api_usage
    WHERE ROUND(amount) > 0
      AND service NOT IN ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS')
) AS s
ON DUPLICATE KEY UPDATE amount = GREATEST(usage_counters.amount, s.amount);

-- ------------------------------------------------------------------- 2. drop
-- No foreign key points at these tables; their own keys to users go with them.
DROP TABLE user_daily_usage;
DROP TABLE assistant_daily_usage;
DROP TABLE api_usage;
