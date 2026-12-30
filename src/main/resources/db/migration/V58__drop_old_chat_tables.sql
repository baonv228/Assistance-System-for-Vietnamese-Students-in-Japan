-- V58: database slimming, last step of block K10 (V44): the two sides of a conversation are columns of
-- chat_conversations, the earlier versions and reactions of a message JSON columns of chat_messages.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Section 1 is the drift check: it stops the script with error 3141 (invalid JSON) before dropping anything when the
-- code before K10 wrote into the old tables after V44 (then docs/database/rut-gon-50-bang/contract/K10-catchup.sql is
-- run once first), or when V44 has no row in flyway_schema_history. Not visible to it (accepted): a reaction older code
-- took back after V44, and a state changed in the same second by both. Section 2 drops the three tables.

SET NAMES utf8mb4;
SET time_zone = '+00:00';
SET @v44 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '44' AND script LIKE 'V44\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
SELECT IF(@v44 IS NULL, 'STOP: no successful V44 row in flyway_schema_history', 'ok') AS v44_check;
-- Stops the script (error 3141) when V44 has no history row: restore the row of V44 first.
DO JSON_EXTRACT(IF(@v44 IS NULL, 'no V44 history row', '[]'), '$');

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

-- Stops the script (error 3141) when a number of the drift check is not 0: run contract/K10-catchup.sql once
-- first.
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
