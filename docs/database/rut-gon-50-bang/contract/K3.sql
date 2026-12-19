-- =====================================================================================================================
-- Contract step of block K3 ("Tài khoản", docs/database/rut-gon-50-bang/README.md, section 4.1). NOT a Flyway
-- migration yet and never run by hand on the shared database: once the K3 code (V37) runs everywhere, it is copied into
-- the next free db/migration/V<n>__drop_old_account_tables.sql and applied with Flyway (out-of-order on), after a backup.
-- Needs MySQL 8.0.17+ (the JSON_SCHEMA_VALID check V37 added on users.consents).
--
-- Run it only when ALL of these hold:
--   1. senpaioi.com and every branch or developer run that uses the shared database (the developers' local runs too)
--      have the K3 code (V37 or later). The code before K3 reads and writes the four tables dropped below:
--      user_auth_providers, chat_notify_settings, user_consents, email_verification_codes. After this script such an
--      instance fails on Google/Facebook sign-in, sign-up, chat notification settings and "Xóa tài khoản".
--   2. V37 has its row in flyway_schema_history (the start time of V37 is read from it below). Without that row the
--      script stops at once (error 3141): set @v37 by hand to the UTC time V37 started, and run it again.
--   3. Run it once. Step 1 is idempotent (running it twice changes nothing), and step 2 drops the four tables in one
--      atomic statement. If the script stops in the middle anyway, restore the backup taken before it and find the
--      cause; do not use `flyway repair` and run it again.
--
-- Step 1 copies what the code before K3 wrote into the old tables after V37 ran (it kept writing there until the K3
-- code was deployed); step 2 drops the old tables. Between V37 and the K3 deploy the K3 code does not see those writes:
--   * a Google/Facebook link made by the old code: the K3 code finds the ACTIVE account by its email and links it again
--     in users.google_id / facebook_id (self-healing); 1a below links the others;
--   * a chat notification choice saved by the old code: only an "off" is carried over (1c, user decision: a row the old
--     code made with the defaults when a browser subscribed must not switch on what the member switched off with the
--     K3 code); an "on" saved in that window is lost and the member switches it on again;
--   * a sign-up code sent by the old code: the K3 code does not know it (the person asks for a new code); 1e copies it
--     so the 24-hour sending limits and the 7-day keep of EmailCodeCleanup still count it.
-- Times: DATETIME columns hold UTC, so the session works in UTC.
-- =====================================================================================================================

SET time_zone = '+00:00';
-- When V37 started: Flyway writes installed_on when the script has ended, so the run time is taken off (rounded up to
-- the next whole second). Rows the old code wrote while V37 ran are then caught up too; 1c and 1e cannot copy a row
-- twice (1c only switches off, 1e skips a code already in user_tokens).
SET @v37 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE script LIKE 'V37\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
-- Stops the script (error 3141, invalid JSON) when V37 has no history row: set @v37 by hand to the UTC time V37 started.
DO JSON_EXTRACT(IF(@v37 IS NULL, 'no V37 history row: set @v37 by hand', '[]'), '$');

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
