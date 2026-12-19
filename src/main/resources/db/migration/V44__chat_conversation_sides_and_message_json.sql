-- V44: "Tin nhắn" in three tables (block K10 of docs/database/rut-gon-50-bang, README §4.12).
--
-- Expand step only: the new columns are added and filled from the old tables; chat_members, chat_message_edits and
-- chat_reactions stay until docs/database/rut-gon-50-bang/contract/K10.sql drops them, after the code of K10 is deployed
-- (the code before K10 still reads and writes them). chat_keys is unchanged, so the end-to-end encryption format (AAD
-- with the key ids) stays the same and every old message can still be decrypted.
--
-- 1. chat_conversations takes over chat_members. A conversation always has exactly two members, user_low_id <
--    user_high_id (ck_chat_pair), so each member's side becomes a pair of columns: low_* for user_low_id, high_* for
--    user_high_id: state, last_read_id, cleared_id, notified_up_to_id, emailed_at, pushed_at, updated_at (meanings as in
--    V14 / V15). "The conversations of member X" read both pairs (feature/chat/ChatSides: one UNION ALL branch per side,
--    each using its own index below).
--    low_state / high_state default to what a new conversation needs (its starter ACCEPTED, the other member REQUEST):
--    an INSERT that names only the pair and started_by (the code before K10, tests) still gets the right states.
-- 2. chat_messages.edits (JSON array, oldest first) replaces chat_message_edits:
--      [{"content": …|null, "ciphertext": …|null, "iv": …|null, "frankingTag": …|null, "replacedAt": "yyyy-MM-ddTHH:mm:ssZ"}]
--    chat_messages.reactions (JSON object) replaces chat_reactions: {"<userId>": "<emoji>"}, one reaction per member.
--    Both are read and written only with their message, under the conversation row lock (ChatService); the database
--    checks their shape with JSON_SCHEMA_VALID (MySQL 8.0.17+), no longer the foreign keys and keys inside them.
--    The schemas mirror the old column limits (maxLength counts characters, like VARCHAR), so every old row fits,
--    except an empty emoji, which the old column accepted and the new schema refuses: it is not copied (see 2b).

-- ---------------------------------------------------------------- 1. the two sides of a conversation

ALTER TABLE chat_conversations
  ADD COLUMN low_state              VARCHAR(10) NOT NULL
             DEFAULT (IF(started_by = user_low_id, 'ACCEPTED', 'REQUEST')) AFTER created_at,
  ADD COLUMN low_last_read_id       BIGINT      NOT NULL DEFAULT 0 AFTER low_state,
  ADD COLUMN low_cleared_id         BIGINT      NOT NULL DEFAULT 0 AFTER low_last_read_id,
  ADD COLUMN low_notified_up_to_id  BIGINT      NOT NULL DEFAULT 0 AFTER low_cleared_id,
  ADD COLUMN low_emailed_at         DATETIME    NULL AFTER low_notified_up_to_id,
  ADD COLUMN low_pushed_at          DATETIME(3) NULL AFTER low_emailed_at,
  ADD COLUMN low_updated_at         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP AFTER low_pushed_at,
  ADD COLUMN high_state             VARCHAR(10) NOT NULL
             DEFAULT (IF(started_by = user_high_id, 'ACCEPTED', 'REQUEST')) AFTER low_updated_at,
  ADD COLUMN high_last_read_id      BIGINT      NOT NULL DEFAULT 0 AFTER high_state,
  ADD COLUMN high_cleared_id        BIGINT      NOT NULL DEFAULT 0 AFTER high_last_read_id,
  ADD COLUMN high_notified_up_to_id BIGINT      NOT NULL DEFAULT 0 AFTER high_cleared_id,
  ADD COLUMN high_emailed_at        DATETIME    NULL AFTER high_notified_up_to_id,
  ADD COLUMN high_pushed_at         DATETIME(3) NULL AFTER high_emailed_at,
  ADD COLUMN high_updated_at        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP AFTER high_pushed_at,
  ADD INDEX idx_chat_low_state (user_low_id, low_state),
  ADD INDEX idx_chat_high_state (user_high_id, high_state),
  ADD CONSTRAINT ck_chat_low_state CHECK (low_state IN ('REQUEST','ACCEPTED','DECLINED')),
  ADD CONSTRAINT ck_chat_high_state CHECK (high_state IN ('REQUEST','ACCEPTED','DECLINED'));

-- Copy each side from its chat_members row (key (conversation_id, user_id), so at most one row per side: nothing to
-- deduplicate). Rows of a user who is neither user_low_id nor user_high_id cannot be made by the app and are not
-- copied. A side without a row (only hand-made test data) gets what a new conversation has: its starter ACCEPTED, the
-- other member REQUEST, nothing read, cleared or announced, updated when the conversation was made.
-- FORCE INDEX: right after a big load InnoDB may still count chat_members as nearly empty and scan it once per
-- conversation (a trial with 3,000 conversations took 65 s instead of 0.2 s); the primary key is one lookup a side.
UPDATE chat_conversations c
LEFT JOIN chat_members lo FORCE INDEX (PRIMARY) ON lo.conversation_id = c.id AND lo.user_id = c.user_low_id
LEFT JOIN chat_members hi FORCE INDEX (PRIMARY) ON hi.conversation_id = c.id AND hi.user_id = c.user_high_id
SET c.low_state              = COALESCE(lo.state, IF(c.started_by = c.user_low_id, 'ACCEPTED', 'REQUEST')),
    c.low_last_read_id       = COALESCE(lo.last_read_id, 0),
    c.low_cleared_id         = COALESCE(lo.cleared_id, 0),
    c.low_notified_up_to_id  = COALESCE(lo.notified_up_to_id, 0),
    c.low_emailed_at         = lo.emailed_at,
    c.low_pushed_at          = lo.pushed_at,
    c.low_updated_at         = COALESCE(lo.updated_at, c.created_at),
    c.high_state             = COALESCE(hi.state, IF(c.started_by = c.user_high_id, 'ACCEPTED', 'REQUEST')),
    c.high_last_read_id      = COALESCE(hi.last_read_id, 0),
    c.high_cleared_id        = COALESCE(hi.cleared_id, 0),
    c.high_notified_up_to_id = COALESCE(hi.notified_up_to_id, 0),
    c.high_emailed_at        = hi.emailed_at,
    c.high_pushed_at         = hi.pushed_at,
    c.high_updated_at        = COALESCE(hi.updated_at, c.created_at);

-- ---------------------------------------------------------------- 2. edits and reactions of a message

ALTER TABLE chat_messages
  ADD COLUMN edits     JSON NULL AFTER changed_at,
  ADD COLUMN reactions JSON NULL AFTER edits,
  ADD CONSTRAINT ck_chat_message_edits CHECK (edits IS NULL OR JSON_SCHEMA_VALID('{
      "type": "array",
      "items": {
        "type": "object",
        "required": ["content", "ciphertext", "iv", "frankingTag", "replacedAt"],
        "additionalProperties": false,
        "properties": {
          "content":     {"type": ["string", "null"], "maxLength": 2000},
          "ciphertext":  {"type": ["string", "null"]},
          "iv":          {"type": ["string", "null"], "maxLength": 32},
          "frankingTag": {"type": ["string", "null"], "maxLength": 64},
          "replacedAt":  {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$"}
        }
      }
    }', edits)),
  ADD CONSTRAINT ck_chat_message_reactions CHECK (reactions IS NULL OR JSON_SCHEMA_VALID('{
      "type": "object",
      "patternProperties": {"^[1-9][0-9]{0,18}$": {"type": "string", "minLength": 1, "maxLength": 16}},
      "additionalProperties": false
    }', reactions));

-- 2a. Earlier versions, oldest first (chat_message_edits.id order). JSON_ARRAYAGG has no ORDER BY, so the array is
-- built with GROUP_CONCAT … ORDER BY; an encrypted version holds up to ~44,000 characters, so the session's limit is
-- raised for this statement and set back after it (Flyway runs the whole file on one connection). Should the limit ever
-- cut a list, CAST(… AS JSON) fails and the migration stops: nothing is lost silently. replaced_at is UTC like every
-- DATETIME the app writes. There is no maximum number of versions: EDIT_MAX stays in ChatService.
SET SESSION group_concat_max_len = 1073741824;

UPDATE chat_messages m
JOIN (
    SELECT e.message_id,
           CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT(
                   'content', e.content,
                   'ciphertext', e.ciphertext,
                   'iv', e.iv,
                   'frankingTag', e.franking_tag,
                   'replacedAt', DATE_FORMAT(e.replaced_at, '%Y-%m-%dT%H:%i:%sZ'))
               ORDER BY e.id SEPARATOR ','), ']') AS JSON) AS edits
    FROM chat_message_edits e
    GROUP BY e.message_id
) x ON x.message_id = m.id
SET m.edits = x.edits;

SET SESSION group_concat_max_len = DEFAULT;

-- 2b. Reactions: key (message_id, user_id), so one emoji per member and message: nothing to deduplicate. The time of a
-- reaction is not kept (README §4.12: {userId: emoji}); the page never showed it. An empty emoji (only hand-made rows;
-- the page never showed one, ChatService counts only its fixed REACTIONS) is not copied: ck_chat_message_reactions
-- refuses it. CHAR_LENGTH, not <> '': under utf8mb4_0900_ai_ci a value made only of ignorable code points (a lone
-- U+FE0F) equals ''.
UPDATE chat_messages m
JOIN (
    SELECT r.message_id, JSON_OBJECTAGG(CAST(r.user_id AS CHAR), r.emoji) AS reactions
    FROM chat_reactions r
    WHERE CHAR_LENGTH(r.emoji) > 0
    GROUP BY r.message_id
) x ON x.message_id = m.id
SET m.reactions = x.reactions;
