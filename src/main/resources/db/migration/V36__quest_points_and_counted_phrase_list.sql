-- Block K2 of docs/database/rut-gon-50-bang (README 4.3, 4.14, 5.1, 8.1): daily quests pay rank points instead of
-- "xu", and the entries a quest counted move from user_quest_items into a JSON list on the quest row. The three ranks
-- become a constant in the code (feature/user/Ranks); the ranks table itself is only dropped by the contract.
--
-- EXPAND ONLY. The code before K2 still reads and writes users.coins (+ ck_users_coins), coin_transactions,
-- user_quest_items, user_daily_quests.coins and ranks, so nothing is dropped or narrowed here; the drops are in
-- docs/database/rut-gon-50-bang/contract/K2.sql, run once the new code is deployed everywhere.
-- Existing xu are dropped, not converted (user decision 17/12/2026, README 8.1): no xu becomes a point, and
-- user_daily_quests.points of the quests completed before this migration stays 0.
-- Needs MySQL 8.0.17+ (JSON_SCHEMA_VALID, MEMBER OF, JSON_TABLE).

-- 1. What a quest paid, now in rank points (replaces user_daily_quests.coins, dropped by the contract), and the entries
--    it counted, each once (replaces user_quest_items and its primary key). NULL = none counted yet. The schema keeps
--    the list to distinct whole numbers >= 1 (phrase ids); the code appends under the Member's users row lock.
ALTER TABLE user_daily_quests
    ADD COLUMN points INT NOT NULL DEFAULT 0 AFTER progress,
    ADD COLUMN counted_phrase_ids JSON NULL AFTER points,
    ADD CONSTRAINT ck_udq_points CHECK (points >= 0),
    ADD CONSTRAINT ck_udq_counted_ids CHECK (counted_phrase_ids IS NULL OR JSON_SCHEMA_VALID(
        '{"type":"array","items":{"type":"integer","minimum":1},"uniqueItems":true}', counted_phrase_ids));

-- 2. Copy the counted entries. user_quest_items has PRIMARY KEY (user_daily_quest_id, phrase_id), so every list is
--    already free of repeats and no deduplication is needed; phrase_id references phrases(id) (AUTO_INCREMENT, >= 1).
--    The order inside a list carries no meaning (a set); counted_at is not kept (only "counted or not" is ever read).
--    Quests without items keep NULL. Idempotent: a list already filled is left alone.
UPDATE user_daily_quests q
JOIN (SELECT user_daily_quest_id, JSON_ARRAYAGG(phrase_id) AS ids
      FROM user_quest_items
      GROUP BY user_daily_quest_id) i ON i.user_daily_quest_id = q.id
SET q.counted_phrase_ids = i.ids
WHERE q.counted_phrase_ids IS NULL;

-- 3. Each quest reward is paid once (README 5.1: the code checks for the line under the users row lock). This unique
--    key is the database's own guarantee, as uq_coin_ref of coin_transactions was for xu: one QUEST_DONE line per
--    quest row (ref_type QUEST, ref_id = user_daily_quests.id), one QUEST_DAY_DONE and one QUEST_STREAK line per done
--    day (ref_type QUEST_DAY, ref_id = user_quest_days.id); the reason fixes the ref_type. Every other reason gets NULL
--    here, which a unique key never compares, so no other point line is limited (and no old line can conflict: the
--    three reasons are new).
ALTER TABLE point_transactions
    ADD COLUMN quest_reward_ref BIGINT GENERATED ALWAYS AS (
        CASE WHEN reason IN ('QUEST_DONE', 'QUEST_DAY_DONE', 'QUEST_STREAK') THEN ref_id END) VIRTUAL,
    ADD UNIQUE KEY uq_points_quest_reward (user_id, reason, quest_reward_ref);
