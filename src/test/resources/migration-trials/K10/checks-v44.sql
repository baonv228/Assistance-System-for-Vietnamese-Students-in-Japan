-- Block K10 migration trial: checks after V44 over seed-v34.sql (each row: name, ok = 1 when right). Test fixture only
-- (DECISIONS G8): it compares the new columns with the old chat tables, which V44 keeps. Read by
-- feature/chat/ChatV44MigrationFlowTest; the scratch trials run it on bigger databases too (the checks compare old
-- with new, only the ones naming ids 1001… are about the seed).

-- every earlier version is in its message's edits, at its place (rank by id) and with the same values, compared as
-- bytes: a JSON_TABLE string column is utf8mb4_0900_ai_ci, so a plain comparison would ignore accents and letter case
-- (a lost accent, or a base64 ciphertext / iv / tag in another case, would pass)
SELECT 'edits copied, in order, equal' AS name,
       COUNT(*) = (SELECT COUNT(*) FROM chat_message_edits)
       AND COUNT(*) = SUM(CAST(j.content AS BINARY) <=> CAST(e.content AS BINARY)
           AND CAST(j.ciphertext AS BINARY) <=> CAST(e.ciphertext AS BINARY)
           AND CAST(j.iv AS BINARY) <=> CAST(e.iv AS BINARY)
           AND CAST(j.franking_tag AS BINARY) <=> CAST(e.franking_tag AS BINARY)
           AND CAST(j.replaced_at AS BINARY) = CAST(DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ') AS BINARY)) AS ok
FROM (SELECT x.*, ROW_NUMBER() OVER (PARTITION BY x.message_id ORDER BY x.id) AS rn FROM chat_message_edits x) e
JOIN chat_messages m ON m.id = e.message_id
JOIN JSON_TABLE(m.edits, '$[*]' COLUMNS (rn FOR ORDINALITY,
        content VARCHAR(2000) PATH '$.content' NULL ON EMPTY,
        ciphertext MEDIUMTEXT PATH '$.ciphertext' NULL ON EMPTY,
        iv VARCHAR(32) PATH '$.iv' NULL ON EMPTY,
        franking_tag CHAR(64) PATH '$.frankingTag' NULL ON EMPTY,
        replaced_at VARCHAR(20) PATH '$.replacedAt')) j ON j.rn = e.rn;

-- as many versions as rows, on as many messages, and no other message has edits
SELECT 'edit counts' AS name,
       (SELECT COUNT(*) FROM chat_message_edits) = (SELECT COALESCE(SUM(JSON_LENGTH(edits)), 0) FROM chat_messages)
       AND (SELECT COUNT(DISTINCT message_id) FROM chat_message_edits)
           = (SELECT COUNT(*) FROM chat_messages WHERE edits IS NOT NULL) AS ok;

-- a JSON null stays a JSON null (the version whose every column was NULL)
SELECT 'all-null version kept as nulls' AS name,
       JSON_EXTRACT(edits, '$[6]') = CAST('{"iv": null, "content": null, "ciphertext": null, "replacedAt": "2026-11-05T10:07:00Z", "frankingTag": null}' AS JSON)
       AND JSON_LENGTH(edits) = 7 AS ok
FROM chat_messages WHERE id = 1007;

-- 2,000 characters of 3 and 4 bytes each fit (maxLength counts characters)
SELECT 'long versions copied' AS name,
       JSON_UNQUOTE(JSON_EXTRACT(edits, '$[0].content')) = REPEAT('ệ', 2000)
       AND JSON_UNQUOTE(JSON_EXTRACT(edits, '$[1].content')) = REPEAT('😀', 2000)
       AND CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(edits, '$[1].content'))) = 2000 AS ok
FROM chat_messages WHERE id = 1004;

-- every reaction that is not empty is in the JSON, byte for byte
SELECT 'reactions copied, byte for byte' AS name,
       COUNT(*) = (SELECT COUNT(*) FROM chat_reactions WHERE CHAR_LENGTH(emoji) > 0)
       AND COUNT(*) = SUM(CAST(JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', r.user_id, '"')))
                                            AS BINARY) = CAST(r.emoji AS BINARY)) AS ok
FROM chat_reactions r JOIN chat_messages m ON m.id = r.message_id
WHERE CHAR_LENGTH(r.emoji) > 0;

SELECT 'reaction counts (empty ones left out)' AS name,
       (SELECT COUNT(*) FROM chat_reactions WHERE CHAR_LENGTH(emoji) > 0)
           = (SELECT COALESCE(SUM(JSON_LENGTH(reactions)), 0) FROM chat_messages)
       AND (SELECT COUNT(DISTINCT message_id) FROM chat_reactions WHERE CHAR_LENGTH(emoji) > 0)
           = (SELECT COUNT(*) FROM chat_messages WHERE reactions IS NOT NULL) AS ok;

SELECT 'empty emoji not copied' AS name,
       (SELECT reactions IS NULL FROM chat_messages WHERE id = 1010)
       AND (SELECT reactions = CAST('{"1005": "🙏"}' AS JSON) FROM chat_messages WHERE id = 1008) AS ok;

SELECT 'lone U+FE0F and 16 characters copied' AS name,
       (SELECT HEX(JSON_UNQUOTE(JSON_EXTRACT(reactions, '$."1002"'))) = 'EFB88F' FROM chat_messages WHERE id = 1001)
       AND (SELECT JSON_UNQUOTE(JSON_EXTRACT(reactions, '$."1002"')) = REPEAT('👍', 16)
                   AND HEX(JSON_UNQUOTE(JSON_EXTRACT(reactions, '$."1003"'))) = 'E29DA4EFB88F'
            FROM chat_messages WHERE id = 1005) AS ok;

-- every member row of the low or the high member is in its pair of columns, all 7 values (the state as written:
-- compared as bytes, since the columns ignore letter case)
SELECT 'sides copied' AS name,
       COUNT(*) = (SELECT COUNT(*) FROM chat_members x JOIN chat_conversations y ON y.id = x.conversation_id
                   WHERE x.user_id IN (y.user_low_id, y.user_high_id))
       AND COUNT(*) = SUM(IF(m.user_id = c.user_low_id,
              CAST(m.state AS BINARY) = CAST(c.low_state AS BINARY)
              AND m.last_read_id = c.low_last_read_id AND m.cleared_id = c.low_cleared_id
              AND m.notified_up_to_id = c.low_notified_up_to_id AND m.emailed_at <=> c.low_emailed_at
              AND m.pushed_at <=> c.low_pushed_at AND m.updated_at = c.low_updated_at,
              CAST(m.state AS BINARY) = CAST(c.high_state AS BINARY)
              AND m.last_read_id = c.high_last_read_id AND m.cleared_id = c.high_cleared_id
              AND m.notified_up_to_id = c.high_notified_up_to_id AND m.emailed_at <=> c.high_emailed_at
              AND m.pushed_at <=> c.high_pushed_at AND m.updated_at = c.high_updated_at)) AS ok
FROM chat_members m JOIN chat_conversations c ON c.id = m.conversation_id
WHERE m.user_id IN (c.user_low_id, c.user_high_id);

-- a side without a row reads as a new conversation: starter ACCEPTED, the other REQUEST, nothing read, created_at
SELECT 'sides without a row filled by default' AS name,
       COUNT(*) > 0 AND COUNT(*) = SUM(s.state = IF(c.started_by = s.user_id, 'ACCEPTED', 'REQUEST')
                    AND s.last_read_id = 0 AND s.cleared_id = 0 AND s.notified_up_to_id = 0
                    AND s.emailed_at IS NULL AND s.pushed_at IS NULL AND s.updated_at = c.created_at) AS ok
FROM chat_conversations c
JOIN (SELECT id, user_low_id AS user_id, low_state AS state, low_last_read_id AS last_read_id,
             low_cleared_id AS cleared_id, low_notified_up_to_id AS notified_up_to_id, low_emailed_at AS emailed_at,
             low_pushed_at AS pushed_at, low_updated_at AS updated_at FROM chat_conversations
      UNION ALL
      SELECT id, user_high_id, high_state, high_last_read_id, high_cleared_id, high_notified_up_to_id, high_emailed_at,
             high_pushed_at, high_updated_at FROM chat_conversations) s ON s.id = c.id
WHERE NOT EXISTS (SELECT 1 FROM chat_members m WHERE m.conversation_id = c.id AND m.user_id = s.user_id);

SELECT 'the seed: 1003 and 1004 by default, the stray row of 1005 left out' AS name,
       (SELECT COUNT(*) FROM chat_members m JOIN chat_conversations c ON c.id = m.conversation_id
        WHERE m.user_id NOT IN (c.user_low_id, c.user_high_id) AND c.id BETWEEN 1001 AND 1006) = 1
       AND (SELECT CONCAT_WS(' ', low_state, high_state, high_updated_at) FROM chat_conversations WHERE id = 1003)
           = 'REQUEST ACCEPTED 2026-11-03 10:00:00'
       AND (SELECT CONCAT_WS(' ', low_state, high_state, low_updated_at, high_updated_at) FROM chat_conversations
            WHERE id = 1004) = 'ACCEPTED REQUEST 2026-11-04 10:00:00 2026-11-04 10:00:00' AS ok;

-- messages without versions or reactions stay NULL
SELECT 'untouched messages stay NULL' AS name,
       (SELECT COUNT(*) FROM chat_messages m
        WHERE (m.edits IS NOT NULL AND NOT EXISTS (SELECT 1 FROM chat_message_edits e WHERE e.message_id = m.id))
           OR (m.reactions IS NOT NULL AND NOT EXISTS (SELECT 1 FROM chat_reactions r WHERE r.message_id = m.id))) = 0
       AND (SELECT COUNT(*) FROM chat_messages WHERE id IN (1003, 1009) AND edits IS NULL AND reactions IS NULL) = 2 AS ok;

-- the new constraints and indexes are there, the old tables stay (expand only)
SELECT 'new CHECKs' AS name, COUNT(*) = 4 AS ok FROM information_schema.TABLE_CONSTRAINTS
WHERE TABLE_SCHEMA = DATABASE() AND CONSTRAINT_TYPE = 'CHECK'
  AND CONSTRAINT_NAME IN ('ck_chat_low_state', 'ck_chat_high_state', 'ck_chat_message_edits', 'ck_chat_message_reactions');

SELECT 'new indexes' AS name, COUNT(DISTINCT INDEX_NAME) = 2 AS ok FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'chat_conversations'
  AND INDEX_NAME IN ('idx_chat_low_state', 'idx_chat_high_state');

SELECT 'state defaults are expressions' AS name, COUNT(*) = 2 AS ok FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'chat_conversations' AND COLUMN_NAME IN ('low_state', 'high_state')
  AND EXTRA LIKE '%DEFAULT_GENERATED%';

SELECT 'old tables kept' AS name, COUNT(*) = 3 AS ok FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('chat_members', 'chat_message_edits', 'chat_reactions');
