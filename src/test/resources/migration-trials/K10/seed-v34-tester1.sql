-- Block K10 migration trial, tester 1: edge rows at V34 that seed-v34.sql does not hold. Test fixture only
-- (DECISIONS G8: the old chat tables are named only here and in checks-v44-tester1.sql). Read by
-- feature/chat/ChatV44CopyEdgesTester1FlowTest. No ";" inside values: the test splits the file at ";".
--
-- 3004 has the largest BIGINT id (a reaction key of 19 digits, ck_chat_message_reactions allows up to 19).
-- Conversation 3001: 3001 and 3004, started by 3004, both member rows.
-- Conversation 3002: 3001 and 3002, started by 3003, who is not in the pair (by hand only), no member rows: both
-- sides read as REQUEST.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed, created_at) VALUES
 (3001, 'k10t1-a@test.local', 'An', 'USER', 'ACTIVE', TRUE, '2026-10-01 00:00:00'),
 (3002, 'k10t1-b@test.local', 'Bình', 'USER', 'ACTIVE', TRUE, '2026-10-01 00:00:00'),
 (3003, 'k10t1-c@test.local', 'Chi', 'USER', 'ACTIVE', TRUE, '2026-10-01 00:00:00'),
 (9223372036854775807, 'k10t1-max@test.local', 'Max', 'USER', 'ACTIVE', TRUE, '2026-10-01 00:00:00');

INSERT INTO chat_conversations (id, user_low_id, user_high_id, started_by, created_at) VALUES
 (3001, 3001, 9223372036854775807, 9223372036854775807, '2026-12-01 10:00:00'),
 (3002, 3001, 3002, 3003, '2026-12-02 09:00:00');

INSERT INTO chat_members (conversation_id, user_id, state, last_read_id, cleared_id, updated_at, notified_up_to_id,
                          emailed_at, pushed_at) VALUES
 (3001, 3001, 'REQUEST', 0, 0, '2026-12-01 10:00:00', 3002, '2026-12-01 10:30:00', '2026-12-01 10:00:00.001'),
 (3001, 9223372036854775807, 'ACCEPTED', 3002, 3001, '2026-12-01 10:40:00', 0, NULL, '2026-12-01 10:00:59.999');

-- 3001: a NUL character in its text, written by the largest id
-- 3002: the versions with extreme times, empty strings and a CHAR(64) tag with trailing spaces
-- 3003: no version, no reaction (it gets one after V44 in the test)
INSERT INTO chat_messages (id, conversation_id, sender_id, content, created_at, edited_at, recalled_at, changed_at) VALUES
 (3001, 3001, 9223372036854775807, CONCAT('NUL', CHAR(0 USING utf8mb4), 'byte'), '2026-12-01 10:00:00',
  '2026-12-01 10:06:00', NULL, '2026-12-01 10:06:00.000'),
 (3002, 3001, 9223372036854775807, 'edge versions', '2026-12-01 10:02:00', '2026-12-01 10:40:00', NULL,
  '2026-12-01 10:40:00.000'),
 (3003, 3001, 3001, 'Xin chào', '2026-12-01 10:03:00', NULL, NULL, NULL);

-- 3001: version 1 twice (two identical rows: both are kept), then version 2 whose replaced_at is earlier than
-- version 1's: the list keeps the id order, never the time order. Version 1 holds a NUL, a line break, a tab,
-- quotes, a backslash, "</script>", U+2028 and an emoji with joiners.
INSERT INTO chat_message_edits (id, message_id, content, ciphertext, iv, franking_tag, replaced_at) VALUES
 (3001, 3001, CONCAT('a', CHAR(0 USING utf8mb4), 'b', CHAR(10 USING utf8mb4), CHAR(9 USING utf8mb4), '"q" \\ </script>',
                     CONVERT(0xE280A8 USING utf8mb4), '😀‍👩‍👧'), NULL, NULL, NULL, '2026-12-01 10:05:00'),
 (3002, 3001, CONCAT('a', CHAR(0 USING utf8mb4), 'b', CHAR(10 USING utf8mb4), CHAR(9 USING utf8mb4), '"q" \\ </script>',
                     CONVERT(0xE280A8 USING utf8mb4), '😀‍👩‍👧'), NULL, NULL, NULL, '2026-12-01 10:05:00'),
 (3003, 3001, 'v2', NULL, NULL, NULL, '2026-12-01 10:01:00'),
 (3004, 3002, 'first', NULL, NULL, NULL, '0001-01-01 00:00:00'),
 (3005, 3002, '', '', '', 'abc   ', '9999-12-31 23:59:59'),
 (3006, 3002, NULL, 'c2lw', REPEAT('x', 32), REPEAT('f', 64), '2026-12-01 10:20:00');

-- reactions keyed by the largest id, a NUL emoji (one character, so it is copied), a quote and a backslash
INSERT INTO chat_reactions (message_id, user_id, emoji, created_at) VALUES
 (3001, 9223372036854775807, '👍', '2026-12-01 10:07:00'),
 (3001, 3001, CHAR(0 USING utf8mb4), '2026-12-01 10:07:01'),
 (3002, 3001, '"', '2026-12-01 10:07:02'),
 (3002, 9223372036854775807, '\\', '2026-12-01 10:07:03');
