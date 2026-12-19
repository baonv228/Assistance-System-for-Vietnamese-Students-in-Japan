-- =====================================================================================================================
-- Catch-up of block K10 (docs/database/rut-gon-50-bang/README.md, section 4.12), run before contract/K10.sql when the
-- drift check of that file (section 1) is not all zeros. It merges into the V44 columns what code BEFORE K10 wrote
-- into `chat_members`, `chat_message_edits` and `chat_reactions` after V44
-- (src/main/resources/db/migration/V44__chat_conversation_sides_and_message_json.sql) ran.
--
-- NOT a Flyway migration and never run by the build or by an agent. Run it by hand in the maintenance window of the
-- contract, after every instance runs K10-or-later code (so nothing writes the old tables any more), right after a
-- backup. Idempotent: a second run changes nothing (tried on the scratch server, block K10 report).
--
-- What it does:
--   1. sides: the counters that only grow (last read, cleared, notified up to) take the greater value; e-mail and push
--      times the later one; the state the newer write (chat_members.updated_at against {s}_updated_at);
--   2. earlier versions of a message kept by old code: appended to `edits` in id order, each only when the list does
--      not hold it yet; a recalled message gets none (K10 empties it after 30 days anyway);
--   3. reactions added by old code: merged into `reactions` (old code's emoji wins for that member); an empty emoji is
--      never copied (V44 does the same, the CHECK refuses it); a recalled message keeps none.
-- Not caught up: a reaction that old code took back after V44 (a deletion leaves no trace, so it stays in the JSON),
-- and a reaction that K10 code changed after old code wrote one for the same member (old code's emoji wins). Both are
-- limits the block accepted by default (listed in the K10 row of contract/README.md); the owner confirms them before
-- this file runs.
-- =====================================================================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';
-- V44's start, in UTC as the application writes its times (history row minus its run time, rounded up a second).
SET @v44 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE version = '44' AND script LIKE 'V44\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
SELECT IF(@v44 IS NULL, 'STOP: no successful V44 row in flyway_schema_history', 'ok') AS v44_check;
-- Stops the script (error 3141) when V44 has no history row: set @v44 by hand to the UTC time V44 started.
DO JSON_EXTRACT(IF(@v44 IS NULL, 'no V44 history row: set @v44 by hand', '[]'), '$');

-- ------------------------------------------------------------------- 1. sides

-- The state goes first, in its own statement: in a multiple-table UPDATE MySQL does not promise to read
-- low_updated_at before the same statement moves it, so the comparison must not share a statement with that move.
UPDATE chat_conversations c
JOIN chat_members cm FORCE INDEX (PRIMARY) ON cm.conversation_id = c.id AND cm.user_id = c.user_low_id
SET c.low_state = cm.state
WHERE cm.updated_at > c.low_updated_at;

UPDATE chat_conversations c
JOIN chat_members cm FORCE INDEX (PRIMARY) ON cm.conversation_id = c.id AND cm.user_id = c.user_high_id
SET c.high_state = cm.state
WHERE cm.updated_at > c.high_updated_at;

UPDATE chat_conversations c
JOIN chat_members cm FORCE INDEX (PRIMARY) ON cm.conversation_id = c.id AND cm.user_id = c.user_low_id
SET c.low_updated_at = GREATEST(c.low_updated_at, cm.updated_at),
    c.low_last_read_id = GREATEST(c.low_last_read_id, cm.last_read_id),
    c.low_cleared_id = GREATEST(c.low_cleared_id, cm.cleared_id),
    c.low_notified_up_to_id = GREATEST(c.low_notified_up_to_id, cm.notified_up_to_id),
    c.low_emailed_at = IF(c.low_emailed_at IS NULL OR cm.emailed_at > c.low_emailed_at, cm.emailed_at, c.low_emailed_at),
    c.low_pushed_at = IF(c.low_pushed_at IS NULL OR cm.pushed_at > c.low_pushed_at, cm.pushed_at, c.low_pushed_at);

UPDATE chat_conversations c
JOIN chat_members cm FORCE INDEX (PRIMARY) ON cm.conversation_id = c.id AND cm.user_id = c.user_high_id
SET c.high_updated_at = GREATEST(c.high_updated_at, cm.updated_at),
    c.high_last_read_id = GREATEST(c.high_last_read_id, cm.last_read_id),
    c.high_cleared_id = GREATEST(c.high_cleared_id, cm.cleared_id),
    c.high_notified_up_to_id = GREATEST(c.high_notified_up_to_id, cm.notified_up_to_id),
    c.high_emailed_at = IF(c.high_emailed_at IS NULL OR cm.emailed_at > c.high_emailed_at, cm.emailed_at, c.high_emailed_at),
    c.high_pushed_at = IF(c.high_pushed_at IS NULL OR cm.pushed_at > c.high_pushed_at, cm.pushed_at, c.high_pushed_at);

-- ------------------------------------------------------------------- 2. earlier versions

SET SESSION group_concat_max_len = 1073741824;
UPDATE chat_messages m
JOIN (SELECT e.message_id,
             CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT('content', e.content, 'ciphertext', e.ciphertext, 'iv', e.iv,
                 'frankingTag', e.franking_tag, 'replacedAt', DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ'))
                 ORDER BY e.id SEPARATOR ','), ']') AS JSON) AS added
      FROM chat_message_edits e
      JOIN chat_messages mm ON mm.id = e.message_id
      WHERE e.replaced_at >= @v44 AND mm.recalled_at IS NULL
        AND NOT JSON_CONTAINS(COALESCE(mm.edits, JSON_ARRAY()),
                JSON_OBJECT('content', e.content, 'ciphertext', e.ciphertext, 'iv', e.iv, 'frankingTag', e.franking_tag,
                            'replacedAt', DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ')))
      GROUP BY e.message_id) x ON x.message_id = m.id
SET m.edits = JSON_MERGE_PRESERVE(COALESCE(m.edits, JSON_ARRAY()), x.added);
SET SESSION group_concat_max_len = DEFAULT;

-- ------------------------------------------------------------------- 3. reactions

UPDATE chat_messages m
JOIN (SELECT r.message_id, JSON_OBJECTAGG(CAST(r.user_id AS CHAR), r.emoji) AS added
      FROM chat_reactions r
      WHERE r.created_at >= @v44 AND CHAR_LENGTH(r.emoji) > 0
      GROUP BY r.message_id) x ON x.message_id = m.id
SET m.reactions = JSON_MERGE_PATCH(COALESCE(m.reactions, JSON_OBJECT()), x.added)
WHERE m.recalled_at IS NULL;

UPDATE chat_messages SET reactions = NULL WHERE recalled_at IS NOT NULL AND reactions IS NOT NULL;
