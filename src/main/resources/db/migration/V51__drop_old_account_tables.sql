-- V51: database slimming, last step of block K3 (V37): provider links, consents and chat notification switches live on
-- users, sign-up codes in user_tokens.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Section 1 copies what the code before K3 wrote into the old tables after V37 ran (running it again changes nothing):
--   * a Google / Facebook link; a chat notification choice, only an "off" (a row made with the defaults when a browser
--     subscribed must not switch on what the member switched off since); consents; sign-up codes (for the 24-hour
--     sending limits).
-- The time V37 ran is read from flyway_schema_history; without that row the script stops at once (error 3141). Section 2
-- drops the four tables in one atomic statement. Times: DATETIME columns hold UTC, so the session works in UTC.

SET time_zone = '+00:00';
-- When V37 started: Flyway writes installed_on when the script has ended, so the run time is taken off (rounded up to
-- the next whole second). Rows the old code wrote while V37 ran are then caught up too; 1c and 1e cannot copy a row
-- twice (1c only switches off, 1e skips a code already in user_tokens).
SET @v37 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE script LIKE 'V37\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
-- Stops the script (error 3141, invalid JSON) when V37 has no history row: restore the row of V37 first.
DO JSON_EXTRACT(IF(@v37 IS NULL, 'no V37 history row', '[]'), '$');

-- ---------------------------------------------------------------------------------------------- 1. catch-up copies
-- 1a. Accounts the old code deleted after V37: it removed their user_auth_providers rows, not the new columns. A deleted
--     account keeps no link, so the person can sign up again with the same Google / Facebook account. This runs before
--     1b: when the person did sign up again through the old code, the new account's link (1b) needs the id this
--     deleted account still holds.
UPDATE users u SET u.google_id = NULL, u.updated_at = u.updated_at
WHERE u.status = 'DELETED' AND u.google_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_auth_providers p
                  WHERE p.user_id = u.id AND p.provider = 'GOOGLE' AND p.provider_user_id = u.google_id);

UPDATE users u SET u.facebook_id = NULL, u.updated_at = u.updated_at
WHERE u.status = 'DELETED' AND u.facebook_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_auth_providers p
                  WHERE p.user_id = u.id AND p.provider = 'FACEBOOK' AND p.provider_user_id = u.facebook_id);

-- 1b. Google / Facebook links the old code made after V37 (accounts without a link yet; never a deleted account), the
--     first link (lowest id) of each account and provider, as V37 did. IGNORE: an id another account holds already
--     (only possible if the two releases linked it to different accounts meanwhile) is skipped instead of stopping the
--     script.
UPDATE IGNORE users u
JOIN (SELECT user_id, MIN(id) AS id FROM user_auth_providers WHERE provider = 'GOOGLE' GROUP BY user_id) f
  ON f.user_id = u.id
JOIN user_auth_providers p ON p.id = f.id
SET u.google_id = p.provider_user_id, u.updated_at = u.updated_at
WHERE u.google_id IS NULL AND u.status <> 'DELETED';

UPDATE IGNORE users u
JOIN (SELECT user_id, MIN(id) AS id FROM user_auth_providers WHERE provider = 'FACEBOOK' GROUP BY user_id) f
  ON f.user_id = u.id
JOIN user_auth_providers p ON p.id = f.id
SET u.facebook_id = p.provider_user_id, u.updated_at = u.updated_at
WHERE u.facebook_id IS NULL AND u.status <> 'DELETED';

-- 1c. Chat notification choices the old code saved after V37. Only an "off" is carried over (see the header).
UPDATE users u
JOIN chat_notify_settings s ON s.user_id = u.id
SET u.chat_email_enabled = u.chat_email_enabled AND s.email_enabled,
    u.chat_push_enabled  = u.chat_push_enabled AND s.push_enabled,
    u.updated_at = u.updated_at
WHERE s.updated_at >= @v37 AND NOT (s.email_enabled AND s.push_enabled);

-- 1d. Consents of accounts the old code created after V37 (their users.consents is still NULL; V37 copied the others).
--     Same shape and order as V37.
SET SESSION group_concat_max_len = 1048576;
UPDATE users u
JOIN (SELECT c.user_id,
             CONCAT('[', GROUP_CONCAT(JSON_OBJECT('documentId', c.document_id,
                                                  'acceptedAt', DATE_FORMAT(c.accepted_at, '%Y-%m-%dT%H:%i:%sZ'))
                                      ORDER BY c.id SEPARATOR ','), ']') AS list
      FROM user_consents c
      GROUP BY c.user_id) x ON x.user_id = u.id
SET u.consents = CAST(x.list AS JSON), u.updated_at = u.updated_at
WHERE u.consents IS NULL;
SET SESSION group_concat_max_len = DEFAULT;

-- 1e. Sign-up codes the old code sent after V37 (they count toward the 24-hour sending limits). A code V37 or an earlier
--     run copied already is recognised by email, hash and time.
INSERT INTO user_tokens (user_id, email, purpose, token_hash, attempts, expires_at, verified_at, ticket_hash,
                         ticket_expires_at, used_at, created_at)
SELECT NULL, c.email, c.purpose, c.code_hash, c.attempts, c.expires_at, c.verified_at, c.ticket_hash,
       c.ticket_expires_at, c.used_at, c.created_at
FROM email_verification_codes c
WHERE c.created_at >= @v37
  AND NOT EXISTS (SELECT 1 FROM user_tokens t
                  WHERE t.email = c.email AND t.token_hash = c.code_hash AND t.created_at = c.created_at)
ORDER BY c.id;

-- ------------------------------------------------------------------------------------------------ 2. drop old tables
-- One statement: MySQL 8 drops the four InnoDB tables atomically (all or none).
DROP TABLE user_auth_providers, chat_notify_settings, user_consents, email_verification_codes;
-- user_tokens keeps the shape V37 gave it; nothing else of K3 is left to drop.
