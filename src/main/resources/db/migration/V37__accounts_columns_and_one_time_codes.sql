-- V37 (block K3 of docs/database/rut-gon-50-bang, "Tài khoản" 7 → 3 tables): EXPAND step only.
--
-- users gets the one-to-one data that lived in three side tables:
--   google_id / facebook_id            ← user_auth_providers (one Google and one Facebook account per user)
--   chat_email_enabled / chat_push_enabled ← chat_notify_settings (no row meant "both on": the defaults are TRUE)
--   consents (JSON [{documentId, acceptedAt}]) ← user_consents (written once at sign-up, never queried per item)
-- user_tokens takes the sign-up codes of email_verification_codes: a row belongs either to an account (user_id: the
-- VERIFY_EMAIL / RESET_PASSWORD links) or to an email without an account yet (email: the REGISTER codes, with their
-- attempts, verified_at and one-time ticket).
--
-- Nothing is dropped or narrowed that the previous release (senpaioi.com, other branches on the shared database) still
-- reads or writes: the four old tables stay, with their data, until docs/database/rut-gon-50-bang/contract/K3.sql runs
-- after the new code is deployed. The only loosening of an existing object: user_tokens.user_id becomes NULL-able, the
-- purpose CHECK takes REGISTER too, and the UNIQUE key of user_tokens.token_hash becomes a plain index, because a
-- sign-up code hash (SHA-256 of email + ":" + 6 digits) can repeat for one email; the reset links of the previous release
-- are 32 random bytes and never relied on that key.
-- UPDATE statements assign updated_at to itself so the copy does not touch users.updated_at (ON UPDATE CURRENT_TIMESTAMP).

-- ---------------------------------------------------------------------------------------------------- 1. users columns
ALTER TABLE users
  ADD COLUMN google_id          VARCHAR(255) NULL AFTER password_hash,
  ADD COLUMN facebook_id        VARCHAR(255) NULL AFTER google_id,
  ADD COLUMN chat_email_enabled BOOLEAN      NOT NULL DEFAULT TRUE AFTER report_muted_until,
  ADD COLUMN chat_push_enabled  BOOLEAN      NOT NULL DEFAULT TRUE AFTER chat_email_enabled,
  ADD COLUMN consents           JSON         NULL AFTER chat_push_enabled,
  ADD CONSTRAINT uq_users_google   UNIQUE (google_id),
  ADD CONSTRAINT uq_users_facebook UNIQUE (facebook_id),
  -- NULL = no acceptance recorded (staff and seeded accounts made before V37 may have none)
  ADD CONSTRAINT ck_users_consents CHECK (consents IS NULL OR JSON_SCHEMA_VALID('{
    "type": "array", "minItems": 1,
    "items": {
      "type": "object", "required": ["documentId", "acceptedAt"], "additionalProperties": false,
      "properties": {
        "documentId": {"type": "integer", "minimum": 1},
        "acceptedAt": {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$"}
      }
    }
  }', consents));

-- ---------------------------------------------------------------------------------------- 2. user_auth_providers → users
-- uq_provider_user (provider, provider_user_id) already made an id belong to one user, so uq_users_google /
-- uq_users_facebook cannot be violated. The old table had no UQ (user_id, provider): a user with two Google (or two
-- Facebook) rows keeps the first one linked (lowest id); the other account still signs in through its email.
UPDATE users u
JOIN (SELECT user_id, MIN(id) AS id FROM user_auth_providers WHERE provider = 'GOOGLE' GROUP BY user_id) f
  ON f.user_id = u.id
JOIN user_auth_providers p ON p.id = f.id
SET u.google_id = p.provider_user_id, u.updated_at = u.updated_at;

UPDATE users u
JOIN (SELECT user_id, MIN(id) AS id FROM user_auth_providers WHERE provider = 'FACEBOOK' GROUP BY user_id) f
  ON f.user_id = u.id
JOIN user_auth_providers p ON p.id = f.id
SET u.facebook_id = p.provider_user_id, u.updated_at = u.updated_at;

-- --------------------------------------------------------------------------------------- 3. chat_notify_settings → users
-- One row per user (PK user_id); a user without a row keeps the defaults (both on), as before.
UPDATE users u
JOIN chat_notify_settings s ON s.user_id = u.id
SET u.chat_email_enabled = s.email_enabled, u.chat_push_enabled = s.push_enabled, u.updated_at = u.updated_at;

-- -------------------------------------------------------------------------------------------- 4. user_consents → users
-- Every row is kept (no UQ inside the list), in id order; accepted_at is UTC like every DATETIME the app writes.
-- GROUP_CONCAT keeps the order (JSON_ARRAYAGG does not promise one); its 1024-byte default would cut a long list.
SET SESSION group_concat_max_len = 1048576;
UPDATE users u
JOIN (SELECT c.user_id,
             CONCAT('[', GROUP_CONCAT(JSON_OBJECT('documentId', c.document_id,
                                                  'acceptedAt', DATE_FORMAT(c.accepted_at, '%Y-%m-%dT%H:%i:%sZ'))
                                      ORDER BY c.id SEPARATOR ','), ']') AS list
      FROM user_consents c
      GROUP BY c.user_id) x ON x.user_id = u.id
SET u.consents = CAST(x.list AS JSON), u.updated_at = u.updated_at;
SET SESSION group_concat_max_len = DEFAULT;

-- ------------------------------------------------------------------------------- 5. user_tokens takes the sign-up codes
ALTER TABLE user_tokens
  MODIFY COLUMN user_id BIGINT NULL,
  ADD COLUMN email             VARCHAR(255) NULL AFTER user_id,
  ADD COLUMN attempts          TINYINT      NOT NULL DEFAULT 0 AFTER token_hash,
  ADD COLUMN verified_at       DATETIME     NULL AFTER expires_at,
  ADD COLUMN ticket_hash       CHAR(64)     NULL AFTER verified_at,
  ADD COLUMN ticket_expires_at DATETIME     NULL AFTER ticket_hash,
  DROP INDEX token_hash,
  ADD INDEX idx_tokens_hash (token_hash),
  ADD UNIQUE KEY uq_tokens_ticket (ticket_hash),
  ADD INDEX idx_tokens_email (email, purpose, created_at),
  ADD INDEX idx_tokens_created (created_at),
  DROP CHECK ck_tokens_purpose;

ALTER TABLE user_tokens
  ADD CONSTRAINT ck_tokens_purpose CHECK (purpose IN ('REGISTER', 'VERIFY_EMAIL', 'RESET_PASSWORD')),
  -- exactly one owner: an account (links) or an email without an account yet (sign-up codes)
  ADD CONSTRAINT ck_tokens_owner CHECK ((user_id IS NOT NULL) + (email IS NOT NULL) = 1),
  -- the sign-up columns stay empty on the links of an account
  ADD CONSTRAINT ck_tokens_code_only CHECK (email IS NOT NULL OR (attempts = 0 AND verified_at IS NULL
                                                                   AND ticket_hash IS NULL AND ticket_expires_at IS NULL));

-- Every code, used or not, so the 24-hour sending limits and the 7-day keep of EmailCodeCleanup go on as before. New
-- ids (no API or page shows a code id), given in the old id order so "newest code" and "older open codes" keep their
-- order; ticket_hash was UNIQUE in the old table too.
INSERT INTO user_tokens (user_id, email, purpose, token_hash, attempts, expires_at, verified_at, ticket_hash,
                         ticket_expires_at, used_at, created_at)
SELECT NULL, c.email, c.purpose, c.code_hash, c.attempts, c.expires_at, c.verified_at, c.ticket_hash,
       c.ticket_expires_at, c.used_at, c.created_at
FROM email_verification_codes c
ORDER BY c.id;
