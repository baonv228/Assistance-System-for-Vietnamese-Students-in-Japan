-- Block K6 migration trial, independent tester: edge rows of the three daily usage tables of before, at V39 (run before
-- V40). Test fixture only (DECISIONS G8): it names the old tables, which V40 keeps. Members 711 (ACTIVE), 712 (DELETED)
-- and 5000000000 (an id above the INT range).
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (711, 'f@k6t.test', 'Mem F K6T', 'USER', 'ACTIVE', TRUE),
 (712, 'g@k6t.test', 'Mem G K6T', 'USER', 'DELETED', TRUE),
 (5000000000, 'h@k6t.test', 'Mem H K6T', 'USER', 'ACTIVE', TRUE);

-- SMALLINT at both ends, a leap day, a lock-only row of a deleted account, the big id
INSERT INTO user_daily_usage (user_id, usage_date, posts, pins, videos) VALUES
 (711, '2024-02-29', 32767, 32767, 32767),
 (711, '2026-12-15', -32768, 0, 1),
 (712, '2026-12-15', 0, 0, 0),
 (5000000000, '2026-12-15', 1, 0, 0);

-- INT max, a negative next to a positive, a deleted account (copied by V40), nothing at all
INSERT INTO assistant_daily_usage (user_id, usage_date, questions, documents) VALUES
 (711, '2026-12-15', 2147483647, 0),
 (711, '2026-12-16', -3, 1),
 (712, '2026-12-15', 0, 3),
 (5000000000, '2026-12-15', 0, 0);

-- rounding and the INT cap at the edge, negatives and fractions below one half, names that equal a member counter
-- only when case and accents are ignored, a trailing space (NO PAD: another name), lowercase, an emoji, 40 characters
INSERT INTO api_usage (service, usage_date, amount) VALUES
 ('A_249', '2026-12-15', 2147483647.49),
 ('A_250', '2026-12-15', 2147483647.50),
 ('A_OVER', '2026-12-15', 2147483648.00),
 ('A_NEG_HALF', '2026-12-15', -0.50),
 ('A_NEG', '2026-12-15', -4),
 ('A_PENNY', '2026-12-15', 0.01),
 ('A_HALF', '2026-12-15', 0.50),
 ('A_151', '2026-12-15', 1.51),
 ('POSTS ', '2026-12-15', 4),
 ('DÀY', '2026-12-15', 5),
 ('assistant_documents', '2026-12-15', 6),
 ('Pins', '2026-12-16', 2),
 ('gemini_generate', '2026-12-15', 7),
 ('X😀', '2026-12-15', 8),
 (REPEAT('L', 40), '2026-12-15', 9);
