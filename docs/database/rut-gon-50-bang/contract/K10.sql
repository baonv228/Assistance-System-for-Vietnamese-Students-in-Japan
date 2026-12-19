-- =====================================================================================================================
-- Contract step of block K10 (docs/database/rut-gon-50-bang/README.md, section 4.12): drops `chat_members`,
-- `chat_message_edits` and `chat_reactions`, whose rows V44
-- (src/main/resources/db/migration/V44__chat_conversation_sides_and_message_json.sql) copied into the two sides of
-- `chat_conversations` (low_* for user_low_id, high_* for user_high_id) and into `chat_messages.edits` /
-- `chat_messages.reactions` (JSON, each with its CHECK).
--
-- NOT a Flyway migration and never run by the build or by an agent. When the conditions below hold, copy it into the
-- next free db/migration/V<n>__drop_old_chat_tables.sql, back the database up and apply it with Flyway.
--
-- Rollout of V44 itself: apply V44 to the shared database in the K10 deploy window. Code before K10 (senpaioi.com
-- until the deploy, a teammate's local server on an older branch) keeps writing the old tables until it is replaced,
-- and K10 code never reads them, so what it writes there after V44 is not seen: a request accepted, a conversation
-- read or cleared, an e-mail or push spacing, an edit's earlier version, a reaction.
--
-- Run this file only when ALL of these hold:
--   1. the code that reads and writes the sides and the JSON columns (block K10) is deployed on senpaioi.com;
--   2. every branch and developer that still runs against the shared database has merged block K10;
--   3. section 1 below printed all zeros; when it did not, contract/K10-catchup.sql was run ONCE (it merges what older
--      code wrote after V44) and section 1 then printed all zeros;
--   4. the database was backed up just before.
--
-- Section 1 (read only) is the drift check: old code wrote after V44 when a side's column in `chat_members` is ahead
-- of the same side in `chat_conversations` (the counters only grow; the times and `updated_at` only move forward; K10
-- code never writes `chat_members`, so it never raises a false alarm), when an earlier version or a reaction written
-- since V44 started is missing from the JSON, or when a recalled message still holds reactions (old code's recall
-- deleted its rows only). Every number must be 0; otherwise the script stops with error 3141 (invalid JSON) before
-- dropping anything. It also stops (error 3141) when no successful V44 row exists (set @v44 by hand to the UTC time
-- V44 started). Not visible here: a reaction that old code took back after V44 (it stays in the JSON), and a state
-- that old code changed in the same second as K10 code changed that side (DATETIME seconds: `updated_at` is not
-- ahead). Both are limits the block accepted by default (listed in the K10 row of contract/README.md); the owner
-- confirms them before this file runs. The counters and times old code writes only grow, so nothing else can hide.
-- A local or test database where tests of older code wrote the old tables after V44 needs the same catch-up.
-- Section 2 drops the three tables; no other table holds a foreign key to them.
-- Tried on the scratch server (block K10 report): after V44 and a window of old-code writes simulated, section 1
-- printed non-zero numbers and stopped; after K10-catchup.sql it printed zeros (also after a second catch-up run, which
-- changed nothing), and section 2 ran, exit 0.
-- =====================================================================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';
SET @v44 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '44' AND script LIKE 'V44\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
SELECT IF(@v44 IS NULL, 'STOP: no successful V44 row in flyway_schema_history', 'ok') AS v44_check;
-- Stops the script (error 3141) when V44 has no history row: set @v44 by hand to the UTC time V44 started.
DO JSON_EXTRACT(IF(@v44 IS NULL, 'no V44 history row: set @v44 by hand', '[]'), '$');

-- ------------------------------------------------------------------- 1. drift check (read only)

SELECT
 (SELECT COUNT(*) FROM chat_members cm JOIN chat_conversations c ON c.id = cm.conversation_id
   WHERE (cm.user_id = c.user_low_id AND (cm.updated_at > c.low_updated_at OR cm.last_read_id > c.low_last_read_id
            OR cm.cleared_id > c.low_cleared_id OR cm.notified_up_to_id > c.low_notified_up_to_id
            OR cm.emailed_at > COALESCE(c.low_emailed_at, '1000-01-01')
            OR cm.pushed_at > COALESCE(c.low_pushed_at, '1000-01-01')))
      OR (cm.user_id = c.user_high_id AND (cm.updated_at > c.high_updated_at OR cm.last_read_id > c.high_last_read_id
            OR cm.cleared_id > c.high_cleared_id OR cm.notified_up_to_id > c.high_notified_up_to_id
            OR cm.emailed_at > COALESCE(c.high_emailed_at, '1000-01-01')
            OR cm.pushed_at > COALESCE(c.high_pushed_at, '1000-01-01')))
 ) AS sides_by_old_code,
 (SELECT COUNT(*) FROM chat_message_edits e JOIN chat_messages m ON m.id = e.message_id
   WHERE e.replaced_at >= @v44 AND m.recalled_at IS NULL
     AND NOT JSON_CONTAINS(COALESCE(m.edits, JSON_ARRAY()),
             JSON_OBJECT('content', e.content, 'ciphertext', e.ciphertext, 'iv', e.iv, 'frankingTag', e.franking_tag,
                         'replacedAt', DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ')))
 ) AS edits_by_old_code,
 (SELECT COUNT(*) FROM chat_reactions r JOIN chat_messages m ON m.id = r.message_id
   WHERE r.created_at >= @v44 AND CHAR_LENGTH(r.emoji) > 0 AND m.recalled_at IS NULL
     AND NOT (CAST(JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', r.user_id, '"'))) AS BINARY)
              <=> CAST(r.emoji AS BINARY))
 ) AS reactions_by_old_code,
 (SELECT COUNT(*) FROM chat_messages WHERE recalled_at IS NOT NULL AND reactions IS NOT NULL) AS recalled_with_reactions;

-- Stops the script (error 3141) when a number of the drift check is not 0: run contract/K10-catchup.sql once, then
-- this file again.
DO JSON_EXTRACT(IF(
       (SELECT COUNT(*) FROM chat_members cm JOIN chat_conversations c ON c.id = cm.conversation_id
         WHERE (cm.user_id = c.user_low_id AND (cm.updated_at > c.low_updated_at OR cm.last_read_id > c.low_last_read_id
                  OR cm.cleared_id > c.low_cleared_id OR cm.notified_up_to_id > c.low_notified_up_to_id
                  OR cm.emailed_at > COALESCE(c.low_emailed_at, '1000-01-01')
                  OR cm.pushed_at > COALESCE(c.low_pushed_at, '1000-01-01')))
            OR (cm.user_id = c.user_high_id AND (cm.updated_at > c.high_updated_at
                  OR cm.last_read_id > c.high_last_read_id OR cm.cleared_id > c.high_cleared_id
                  OR cm.notified_up_to_id > c.high_notified_up_to_id
                  OR cm.emailed_at > COALESCE(c.high_emailed_at, '1000-01-01')
                  OR cm.pushed_at > COALESCE(c.high_pushed_at, '1000-01-01'))))
     + (SELECT COUNT(*) FROM chat_message_edits e JOIN chat_messages m ON m.id = e.message_id
         WHERE e.replaced_at >= @v44 AND m.recalled_at IS NULL
           AND NOT JSON_CONTAINS(COALESCE(m.edits, JSON_ARRAY()),
                   JSON_OBJECT('content', e.content, 'ciphertext', e.ciphertext, 'iv', e.iv,
                               'frankingTag', e.franking_tag,
                               'replacedAt', DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ'))))
     + (SELECT COUNT(*) FROM chat_reactions r JOIN chat_messages m ON m.id = r.message_id
         WHERE r.created_at >= @v44 AND CHAR_LENGTH(r.emoji) > 0 AND m.recalled_at IS NULL
           AND NOT (CAST(JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', r.user_id, '"'))) AS BINARY)
                    <=> CAST(r.emoji AS BINARY)))
     + (SELECT COUNT(*) FROM chat_messages WHERE recalled_at IS NOT NULL AND reactions IS NOT NULL) > 0,
       'older code wrote the old chat tables after V44: run contract/K10-catchup.sql once', '[]'), '$');

-- ------------------------------------------------------------------- 2. drops

DROP TABLE IF EXISTS chat_reactions, chat_message_edits, chat_members;
