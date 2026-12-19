-- Block K10 migration trial: chat conversations, their member rows, earlier versions and reactions in the old tables
-- (chat_members, chat_message_edits, chat_reactions) on a fresh V34 schema (V34 is frozen, so later blocks cannot break
-- the seed; V35…V44 then run over it), with every case V44's copy cares about.
-- Test fixture only (DECISIONS G8): it names the old chat tables, which V44 keeps. Read by
-- feature/chat/ChatV44MigrationFlowTest, then checks-v44.sql.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed, created_at) VALUES
 (1001, 'k10-a@test.local', 'An',   'USER', 'ACTIVE',  TRUE, '2026-10-01 00:00:00'),
 (1002, 'k10-b@test.local', 'Bình', 'USER', 'ACTIVE',  TRUE, '2026-10-01 00:00:00'),
 (1003, 'k10-c@test.local', 'Chi',  'USER', 'ACTIVE',  TRUE, '2026-10-01 00:00:00'),
 (1004, 'k10-d@test.local', 'Dũng', 'USER', 'LOCKED',  TRUE, '2026-10-01 00:00:00'),
 (1005, 'k10-e@test.local', 'Em',   'USER', 'ACTIVE',  TRUE, '2026-10-01 00:00:00'),
 (1006, 'k10-f@test.local', 'Phúc', 'USER', 'DELETED', TRUE, '2026-10-01 00:00:00');

-- 1001: a request (the low member wrote first): low ACCEPTED, high REQUEST with the notification columns set
-- 1002: both accepted, the high side cleared; started by the HIGH member
-- 1003: only the low side has a row (the high row is missing: hand-made test data)
-- 1004: no member rows at all (as ReportCaseFlowTest inserts)
-- 1005: both rows + a stray row of a third member (cannot happen through the app)
-- 1006: a declined request (the low member declined and cleared)
INSERT INTO chat_conversations (id, user_low_id, user_high_id, started_by, created_at) VALUES
 (1001, 1001, 1002, 1001, '2026-11-01 10:00:00'),
 (1002, 1002, 1003, 1003, '2026-11-02 10:00:00'),
 (1003, 1001, 1003, 1003, '2026-11-03 10:00:00'),
 (1004, 1004, 1005, 1004, '2026-11-04 10:00:00'),
 (1005, 1001, 1005, 1005, '2026-11-05 10:00:00'),
 (1006, 1005, 1006, 1006, '2026-11-06 10:00:00');

INSERT INTO chat_members (conversation_id, user_id, state, last_read_id, cleared_id, updated_at, notified_up_to_id,
                          emailed_at, pushed_at) VALUES
 (1001, 1001, 'ACCEPTED', 1003, 0,    '2026-11-01 10:00:05', 0,    NULL,                  NULL),
 (1001, 1002, 'REQUEST',  1001, 0,    '2026-11-01 10:00:00', 1002, '2026-11-01 11:00:00', '2026-11-01 10:00:30.123'),
 (1002, 1002, 'ACCEPTED', 1005, 0,    '2026-11-02 11:00:00', 0,    NULL,                  '2026-11-02 10:30:00.999'),
 (1002, 1003, 'ACCEPTED', 1006, 1006, '2026-11-02 12:00:00', 1006, '2026-11-02 12:30:00', NULL),
 (1003, 1001, 'REQUEST',  0,    0,    '2026-11-03 10:00:00', 0,    NULL,                  NULL),
 (1005, 1001, 'ACCEPTED', 0,    0,    '2026-11-05 10:00:01', 0,    NULL,                  NULL),
 (1005, 1005, 'ACCEPTED', 0,    0,    '2026-11-05 10:00:02', 0,    NULL,                  NULL),
 (1005, 1003, 'DECLINED', 9,    9,    '2026-11-05 10:00:00', 9,    '2026-11-05 10:00:00', '2026-11-05 10:00:00.000'),
 (1006, 1005, 'DECLINED', 0,    1008, '2026-11-06 12:00:00', 0,    NULL,                  NULL),
 (1006, 1006, 'ACCEPTED', 0,    0,    '2026-11-06 10:00:00', 0,    NULL,                  NULL);

INSERT INTO chat_keys (id, user_id, public_key, wrapped_private_key, wrap_salt, wrap_iv, wrap_iterations) VALUES
 (1001, 1002, 'pk1002', 'w', 's', 'i', 600000),
 (1002, 1003, 'pk1003', 'w', 's', 'i', 600000);

INSERT INTO chat_messages (id, conversation_id, sender_id, content, ciphertext, iv, sender_key_id, recipient_key_id,
                           franking_tag, reply_to_id, created_at, edited_at, recalled_at, changed_at) VALUES
 (1001, 1001, 1001, 'Chào bạn', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-01 10:00:00', NULL, NULL, NULL),
 (1002, 1001, 1001, 'Mình hỏi chút', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-01 10:01:00',
  '2026-11-01 10:05:00', NULL, '2026-11-01 10:05:00.000'),
 (1003, 1001, 1001, 'Bạn ơi', NULL, NULL, NULL, NULL, NULL, 1002, '2026-11-01 10:02:00', NULL, NULL, NULL),
 (1004, 1002, 1003, 'Xin chào', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-02 10:00:00', '2026-11-02 10:09:00', NULL,
  '2026-11-02 10:10:00.500'),
 (1005, 1002, 1002, NULL, REPEAT('A', 44000), 'aXZpdml2aXZpdml2', 1001, 1002, CONCAT('a3f1c0de', REPEAT('0', 55), '1'),
  NULL, '2026-11-02 10:01:00', '2026-11-02 10:06:00', NULL, '2026-11-02 10:06:00.000'),
 (1006, 1002, 1003, 'Tin bị thu hồi', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-02 10:02:00', '2026-11-02 10:03:00',
  '2026-11-02 10:04:00', '2026-11-02 10:04:00.000'),
 (1007, 1005, 1005, 'Tin của Em', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-05 10:00:00', '2026-11-05 10:20:00', NULL,
  NULL),
 (1008, 1006, 1006, 'Lời mời', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-06 10:00:00', NULL, NULL, NULL),
 (1009, 1004, 1004, 'Không có thành viên', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-04 10:00:00', NULL, NULL, NULL),
 (1010, 1006, 1006, 'Chỉ có cảm xúc rỗng', NULL, NULL, NULL, NULL, NULL, NULL, '2026-11-06 10:05:00', NULL, NULL, NULL);

-- Earlier versions: message 1002 has 2 (plain), 1005 one encrypted (44,000-character ciphertext), 1006 (recalled) one,
-- 1007 has 7 (more than EDIT_MAX, only possible by hand: quotes and a backslash, one with every column NULL), 1004 two
-- of 2,000 characters (2,000 × "ệ" = 6,000 bytes, 2,000 × "😀" = 8,000 bytes: maxLength counts characters)
INSERT INTO chat_message_edits (id, message_id, content, ciphertext, iv, franking_tag, replaced_at) VALUES
 (1001, 1002, 'Mình hoi chut', NULL, NULL, NULL, '2026-11-01 10:03:00'),
 (1002, 1002, 'Mình hỏi chút nha', NULL, NULL, NULL, '2026-11-01 10:05:00'),
 (1003, 1005, NULL, REPEAT('B', 44000), 'b2xkaXZvbGRpdm9s', CONCAT('b', REPEAT('0', 62), '1'), '2026-11-02 10:06:00'),
 (1004, 1006, 'Tin bi thu hoi', NULL, NULL, NULL, '2026-11-02 10:03:00'),
 (1005, 1007, 'v1', NULL, NULL, NULL, '2026-11-05 10:01:00'),
 (1006, 1007, 'v2', NULL, NULL, NULL, '2026-11-05 10:02:00'),
 (1007, 1007, 'v3', NULL, NULL, NULL, '2026-11-05 10:03:00'),
 (1008, 1007, 'v4', NULL, NULL, NULL, '2026-11-05 10:04:00'),
 (1009, 1007, 'v5', NULL, NULL, NULL, '2026-11-05 10:05:00'),
 (1010, 1007, 'v6 “ngoặc” \\ "quote"', NULL, NULL, NULL, '2026-11-05 10:06:00'),
 (1011, 1007, NULL, NULL, NULL, NULL, '2026-11-05 10:07:00'),
 (1012, 1004, REPEAT('ệ', 2000), NULL, NULL, NULL, '2026-11-02 10:07:00'),
 (1013, 1004, REPEAT('😀', 2000), NULL, NULL, NULL, '2026-11-02 10:08:00');

-- Reactions: message 1004 has two (one by a LOCKED account), 1005 "❤️" (U+2764 U+FE0F) and a 16-character value,
-- 1008 "🙏" and an empty one, 1010 only an empty one (not copied: the new CHECK refuses ''), 1001 a lone U+FE0F (one
-- character that utf8mb4_0900_ai_ci compares equal to '': still copied)
INSERT INTO chat_reactions (message_id, user_id, emoji, created_at) VALUES
 (1004, 1002, '👍', '2026-11-02 10:10:00'),
 (1004, 1004, '😂', '2026-11-02 10:10:00'),
 (1005, 1003, '❤️', '2026-11-02 10:07:00'),
 (1005, 1002, REPEAT('👍', 16), '2026-11-02 10:07:30'),
 (1008, 1005, '🙏', '2026-11-06 10:01:00'),
 (1008, 1006, '', '2026-11-06 10:02:00'),
 (1010, 1005, '', '2026-11-06 10:06:00'),
 (1001, 1002, CONVERT(0xEFB88F USING utf8mb4), '2026-11-01 10:00:10');
