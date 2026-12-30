-- V54: database slimming, last step of block K6 (V40): every daily counter lives in usage_counters.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).

-- ------------------------------------------------------------------- 0. accounts deleted by the code of before
-- "Xóa tài khoản" deletes the assistant's counters of the account; the code before K6 did so in its own table only.
DELETE uc FROM usage_counters uc JOIN users u ON u.id = uc.user_id
WHERE u.status = 'DELETED' AND uc.counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS');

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
