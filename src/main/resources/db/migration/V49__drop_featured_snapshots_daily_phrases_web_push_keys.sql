-- V49: database slimming, last step of block K1 (docs/database/rut-gon-50-bang): drops the three tables V35 stopped
-- using: "Bài nổi bật" and "Câu tiếng Nhật hôm nay" are computed when read, the VAPID pair comes from the environment.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Before it runs, VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY of the server hold the pair of the web_push_keys row, copied
-- exactly (SELECT public_key, private_key FROM web_push_keys WHERE id = 1; never into the repository): without a pair
-- the application does not start, and with another one every subscribed browser has to subscribe again.

-- "Bài nổi bật" is computed when read (FeaturedPostService); the hourly snapshot is no longer written or read.
DROP TABLE IF EXISTS featured_snapshots;

-- "Câu tiếng Nhật hôm nay" is computed from the phrases that existed at 00:00 Japan time (PhraseOfDayService).
DROP TABLE IF EXISTS daily_phrases;

-- The VAPID key pair comes from VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY (WebPushKeyStore); see condition 2 above.
DROP TABLE IF EXISTS web_push_keys;
