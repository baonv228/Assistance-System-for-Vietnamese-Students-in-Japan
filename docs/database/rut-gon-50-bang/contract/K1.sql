-- =====================================================================================================================
-- Contract step of block K1 (docs/database/rut-gon-50-bang/README.md, sections 4.14 and 7.2). NOT a Flyway migration
-- yet and never run by hand on the shared database: once the K1 code (V35) runs everywhere, it is copied into the next
-- free db/migration/V<n>__drop_featured_snapshots_daily_phrases_web_push_keys.sql and applied with Flyway (after a
-- backup).
--
-- Run it only when ALL of these hold:
--   1. senpaioi.com and every branch or developer that uses the shared database run the K1 code (V35 or later):
--      "Bài nổi bật" and "Câu tiếng Nhật hôm nay" are computed when read, and the VAPID key pair comes from the
--      configuration (code of HEAD before K1 still reads featured_snapshots, daily_phrases and web_push_keys).
--   2. The server's environment holds the pair of the web_push_keys row, copied exactly (never into the repository):
--        SELECT public_key, private_key FROM web_push_keys WHERE id = 1;
--      → VAPID_PUBLIC_KEY = public_key, VAPID_PRIVATE_KEY = private_key; the server restarted and logged
--      "Web Push VAPID keys: from the configuration" without the ERROR "VAPID_PUBLIC_KEY differs from the web_push_keys
--      row", and GET /api/me/chats/notify/push-key answers that public_key.
--      A different pair stops every browser subscription already stored in push_subscriptions (the browsers subscribe
--      again at their next visit, push.js).
--   3. Developers who point at the shared database have the same pair in their application-local.properties
--      (app.push.vapid.public-key / app.push.vapid.private-key): after this script a server without it refuses to
--      start, and one with another pair would make the push services refuse its pushes.
--   4. The tracked dump Database/Database_20261109.sql still holds INSERTs into featured_snapshots and web_push_keys:
--      never load it into a database after this step without removing those two statements.
-- =====================================================================================================================

-- "Bài nổi bật" is computed when read (FeaturedPostService); the hourly snapshot is no longer written or read.
DROP TABLE IF EXISTS featured_snapshots;

-- "Câu tiếng Nhật hôm nay" is computed from the phrases that existed at 00:00 Japan time (PhraseOfDayService).
DROP TABLE IF EXISTS daily_phrases;

-- The VAPID key pair comes from VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY (WebPushKeyStore); see condition 2 above.
DROP TABLE IF EXISTS web_push_keys;
