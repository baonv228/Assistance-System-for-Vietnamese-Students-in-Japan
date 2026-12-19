-- =====================================================================================================================
-- Contract step of block K2 (docs/database/rut-gon-50-bang/README.md, sections 4.3, 4.14 and 7.2). NOT a Flyway
-- migration yet and never run by hand on the shared database: once the K2 code (V36) runs everywhere, it is copied into
-- the next free db/migration/V<n>__drop_coins_quest_items_and_ranks.sql and applied with Flyway (after a backup).
-- Needs MySQL 8.0.17+ (MEMBER OF, JSON_MERGE_PRESERVE on the lists V36 added).
--
-- Run it only when ALL of these hold:
--   1. senpaioi.com and every branch or developer run that uses the shared database (the developers' local runs too)
--      have the K2 code (V36 or later). The code before K2 reads and writes every object dropped below: after this
--      script such an instance fails on every quest, profile, point history and rank call. V36 and the deploy of the
--      K2 code belong in one maintenance window (see 3).
--   2. Before the K2 code was deployed, the owner checked that the ranks table still holds the V1 seed, which the code
--      constant feature/user/Ranks reproduces (no code ever wrote it, but it cannot be checked by an agent):
--        SELECT name, min_points, featured_bonus FROM ranks ORDER BY min_points;
--      must return exactly (Người mới, 0, 0), (Người chỉ đường, 100, 5), (Senpai tin cậy, 300, 10). Any other row
--      means the constant must be changed (and deployed) before this script, or the ranks shown would change.
--   3. Gap between V36 and the K2 deploy: the code before K2 kept counting entries into user_quest_items; step 0 below
--      copies those into the JSON lists first (idempotent). The reverse gap (an instance still on the code before K2
--      after the deploy) only paid xu, never rank points, so no point is paid twice; condition 1 ends it.
--   4. The mobile app keeps working without users.coins and coin_transactions: the K2 code answers every xu key of
--      the JSON with 0 (docs/database/rut-gon-50-bang/mobile-quest-changes.md); this script does not wait for the
--      mobile team's new build.
--   5. Xu are dropped, not converted (user decision 17/12/2026): nothing of users.coins or coin_transactions is moved.
--      The old "Đổi xu" point lines (reason COIN_EXCHANGE, ref_type COIN) stay; their ref_id then points at nothing
--      (no foreign key, never followed by the K2 code).
-- =====================================================================================================================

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
