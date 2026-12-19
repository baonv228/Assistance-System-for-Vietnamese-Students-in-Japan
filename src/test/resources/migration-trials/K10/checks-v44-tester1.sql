-- Block K10 migration trial, tester 1: checks after V44 over seed-v34-tester1.sql (each row: name, ok = 1 when
-- right). Test fixture only (DECISIONS G8): it compares the new columns with the old chat tables, which V44 keeps.
-- Read by feature/chat/ChatV44CopyEdgesTester1FlowTest.

-- every version row is an item of its message's list, at the place of its id (duplicates included), byte for byte
SELECT 'versions copied by id, duplicates kept, byte for byte' AS name,
       COUNT(*) = (SELECT COUNT(*) FROM chat_message_edits)
       AND COUNT(*) = SUM(CAST(j.content AS BINARY) <=> CAST(e.content AS BINARY)
           AND CAST(j.ciphertext AS BINARY) <=> CAST(e.ciphertext AS BINARY)
           AND CAST(j.iv AS BINARY) <=> CAST(e.iv AS BINARY)
           AND CAST(j.franking_tag AS BINARY) <=> CAST(e.franking_tag AS BINARY)
           AND j.replaced_at = DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ')) AS ok
FROM (SELECT x.*, ROW_NUMBER() OVER (PARTITION BY x.message_id ORDER BY x.id) AS rn FROM chat_message_edits x) e
JOIN chat_messages m ON m.id = e.message_id
JOIN JSON_TABLE(m.edits, '$[*]' COLUMNS (rn FOR ORDINALITY,
        content VARCHAR(2000) PATH '$.content' NULL ON EMPTY,
        ciphertext MEDIUMTEXT PATH '$.ciphertext' NULL ON EMPTY,
        iv VARCHAR(32) PATH '$.iv' NULL ON EMPTY,
        franking_tag CHAR(64) PATH '$.frankingTag' NULL ON EMPTY,
        replaced_at VARCHAR(20) PATH '$.replacedAt')) j ON j.rn = e.rn;

SELECT 'as many items as version rows' AS name,
       (SELECT COUNT(*) FROM chat_message_edits WHERE message_id = 3001) = 3
       AND (SELECT JSON_LENGTH(edits) FROM chat_messages WHERE id = 3001) = 3
       AND (SELECT JSON_LENGTH(edits) FROM chat_messages WHERE id = 3002) = 3 AS ok;

SELECT 'reactions copied, byte for byte, keys of 19 digits' AS name,
       COUNT(*) = (SELECT COUNT(*) FROM chat_reactions) AND COUNT(*) = 4
       AND COUNT(*) = SUM(CAST(JSON_UNQUOTE(JSON_EXTRACT(m.reactions, CONCAT('$."', r.user_id, '"'))) AS BINARY)
                          = CAST(r.emoji AS BINARY)) AS ok
FROM chat_reactions r JOIN chat_messages m ON m.id = r.message_id;

SELECT 'both member rows of 3001 in their columns' AS name,
       COUNT(*) = 2 AND COUNT(*) = SUM(IF(m.user_id = c.user_low_id,
              CAST(m.state AS BINARY) = CAST(c.low_state AS BINARY) AND m.last_read_id = c.low_last_read_id
              AND m.cleared_id = c.low_cleared_id AND m.notified_up_to_id = c.low_notified_up_to_id
              AND m.emailed_at <=> c.low_emailed_at AND m.pushed_at <=> c.low_pushed_at AND m.updated_at = c.low_updated_at,
              CAST(m.state AS BINARY) = CAST(c.high_state AS BINARY) AND m.last_read_id = c.high_last_read_id
              AND m.cleared_id = c.high_cleared_id AND m.notified_up_to_id = c.high_notified_up_to_id
              AND m.emailed_at <=> c.high_emailed_at AND m.pushed_at <=> c.high_pushed_at
              AND m.updated_at = c.high_updated_at)) AS ok
FROM chat_members m JOIN chat_conversations c ON c.id = m.conversation_id
WHERE c.id = 3001;

SELECT 'a starter outside the pair makes both sides REQUEST' AS name,
       (SELECT COUNT(*) FROM chat_members WHERE conversation_id = 3002) = 0
       AND (SELECT CONCAT_WS(' ', low_state, high_state, low_last_read_id, high_cleared_id, low_updated_at,
                             high_updated_at, COALESCE(low_pushed_at, '-'), COALESCE(high_emailed_at, '-'))
            FROM chat_conversations WHERE id = 3002)
           = 'REQUEST REQUEST 0 0 2026-12-02 09:00:00 2026-12-02 09:00:00 - -' AS ok;
