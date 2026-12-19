-- Block K6 migration trial: rows of the three daily usage tables of before, at V39 (run before V40). Test fixture only
-- (DECISIONS G8): it names the old tables, which V40 keeps. Members 701-705; 704 LOCKED, 705 DELETED.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (701, 'a@k6.test', 'Mem A K6', 'USER', 'ACTIVE', TRUE),
 (702, 'b@k6.test', 'Mem B K6', 'USER', 'ACTIVE', TRUE),
 (703, 'c@k6.test', 'Mem C K6', 'USER', 'ACTIVE', TRUE),
 (704, 'd@k6.test', 'Mem D K6', 'USER', 'LOCKED', TRUE),
 (705, 'e@k6.test', 'Mem E K6', 'USER', 'DELETED', TRUE);

-- posts / pins / videos of new accounts and the lock row of the day
INSERT INTO user_daily_usage (user_id, usage_date, posts, pins, videos) VALUES
 (701, '2026-12-15', 2, 1, 1),
 (701, '2026-12-16', 0, 0, 0),
 (702, '2026-12-15', 0, 2, 0),
 (702, '2025-01-03', -1, 0, 2),
 (704, '2026-12-15', 1, 0, 0),
 (705, '2026-12-14', 3, 0, 0);

-- Trợ lý Senpai; (701, 2026-12-15) is also a user_daily_usage row
INSERT INTO assistant_daily_usage (user_id, usage_date, questions, documents) VALUES
 (703, '2026-12-15', 4, 0),
 (703, '2026-12-16', 0, 0),
 (701, '2026-12-15', 30, 5),
 (705, '2026-12-14', 2, 1);

-- requests to outside services; fractions and an amount above the INT range typed by hand, names of member counters
INSERT INTO api_usage (service, usage_date, amount) VALUES
 ('GEMINI_GENERATE', '2026-12-15', 12),
 ('GEMINI_GENERATE', '2026-12-16', 7),
 ('OSM_PHOTON_SEARCH', '2026-12-15', 2.50),
 ('OSM_NOMINATIM_LOOKUP', '2026-12-15', 0.49),
 ('GSI_REVERSE_GEOCODE', '2026-12-15', 0.50),
 ('ZERO', '2026-12-15', 0),
 ('HUGE', '2026-12-15', 9999999999.99),
 ('POSTS', '2026-12-15', 3),
 ('posts', '2026-12-16', 3),
 ('DAY', '2026-12-15', 1);
