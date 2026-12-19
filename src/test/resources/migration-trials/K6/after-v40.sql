-- Block K6 migration trial: between V40 and the contract step. The code of before (on another machine) keeps counting
-- in the old tables, the K6 code in usage_counters. Test fixture only (DECISIONS G8): it names the old tables.

-- 701 posted once more on 2026-12-15 with each code: the old table and usage_counters both read 3
UPDATE user_daily_usage SET posts = 3 WHERE user_id = 701 AND usage_date = '2026-12-15';
UPDATE usage_counters SET amount = 3 WHERE usage_date = '2026-12-15' AND owner_key = 701 AND counter = 'POSTS';
-- the code of before on a new day: 702 posts with a video and asks the assistant, 703 only takes its lock row
INSERT INTO user_daily_usage (user_id, usage_date, posts, pins, videos) VALUES
 (702, '2026-12-17', 1, 0, 1),
 (703, '2026-12-17', 0, 0, 0);
INSERT INTO assistant_daily_usage (user_id, usage_date, questions, documents) VALUES (702, '2026-12-17', 4, 0);
-- the K6 code: 703 posts twice on 2026-12-17
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount) VALUES
 ('2026-12-17', 703, 703, 'DAY', 0),
 ('2026-12-17', 703, 703, 'POSTS', 2);
-- the K6 code: "Xóa tài khoản" of 701 deletes its assistant counters (only from usage_counters)
UPDATE users SET status = 'DELETED' WHERE id = 701;
DELETE FROM usage_counters WHERE user_id = 701 AND counter IN ('ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS');
-- requests to outside services counted by both
UPDATE api_usage SET amount = 15 WHERE service = 'GEMINI_GENERATE' AND usage_date = '2026-12-15';
UPDATE usage_counters SET amount = 13 WHERE usage_date = '2026-12-15' AND owner_key = 0 AND counter = 'GEMINI_GENERATE';
INSERT INTO api_usage (service, usage_date, amount) VALUES ('OSM_PHOTON_SEARCH', '2026-12-17', 3);
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
VALUES ('2026-12-17', 0, NULL, 'OSM_PHOTON_SEARCH', 5);
