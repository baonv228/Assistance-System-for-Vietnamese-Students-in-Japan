-- V50: database slimming, last step of block K2 (V36): the counted entries of a quest live in
-- user_daily_quests.counted_phrase_ids, quests pay rank points instead of xu, the ranks are the constant
-- feature/user/Ranks.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Xu are dropped, not converted (user decision 17/12/2026). The old "Đổi xu" point lines (reason COIN_EXCHANGE, ref_type
-- COIN) stay; their ref_id points at nothing (no foreign key, never followed by the code). The ranks table must hold
-- the V1 seed the constant reproduces: (Người mới, 0, 0), (Người chỉ đường, 100, 5), (Senpai tin cậy, 300, 10).
-- MySQL cannot take a DROP back: if the script stops in the middle, restore the backup, never "flyway repair".

-- 0. Catch-up: entries counted by the code before K2 (it writes user_quest_items) after V36 ran and before the K2 code
--    was deployed. Adds only the ids a list does not hold yet, so running it twice changes nothing.
UPDATE user_daily_quests q
JOIN (SELECT i.user_daily_quest_id, JSON_ARRAYAGG(i.phrase_id) AS ids
      FROM user_quest_items i
      JOIN user_daily_quests q2 ON q2.id = i.user_daily_quest_id
      WHERE q2.counted_phrase_ids IS NULL OR NOT (i.phrase_id MEMBER OF (q2.counted_phrase_ids))
      GROUP BY i.user_daily_quest_id) x ON x.user_daily_quest_id = q.id
SET q.counted_phrase_ids = JSON_MERGE_PRESERVE(COALESCE(q.counted_phrase_ids, JSON_ARRAY()), x.ids);

-- 1. The entries a quest counted live in user_daily_quests.counted_phrase_ids (QuestRepository).
DROP TABLE IF EXISTS user_quest_items;

-- 2. Xu are gone: quests pay rank points through point_transactions (QuestPoints). The CHECK goes before its column.
DROP TABLE IF EXISTS coin_transactions;
ALTER TABLE users DROP CHECK ck_users_coins;
ALTER TABLE users DROP COLUMN coins;
ALTER TABLE user_daily_quests DROP COLUMN coins;

-- 3. The three ranks are the constant feature/user/Ranks (see condition 2).
DROP TABLE IF EXISTS ranks;
