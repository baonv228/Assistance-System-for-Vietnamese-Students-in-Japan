-- Block K3 (V37) data-copy test, K3AccountsMigrationFlowTest: rows of the four old account tables, written into a
-- fresh schema at V36, before V37 runs. Test-only fixture that names the old tables (DECISIONS G8): it builds the state
-- the shared database is in before V37. Edge cases first, then a bulk of users like the leftovers of many test runs.
-- The schema holds only the V1 seed: user 1 and the legal documents 1-3.
SET SESSION cte_max_recursion_depth = 10000;
SET @old := '2025-01-02 03:04:05';
INSERT INTO users (id, email, password_hash, display_name, role, status, is_adult_confirmed, created_at, updated_at) VALUES
 (95,  'long@k3.test',    NULL,       'Dai',        'USER', 'ACTIVE',  TRUE, '2024-06-01 00:00:00', '2024-06-02 00:00:00'),
 (96,  'plain@k3.test',   NULL,       'Tron',       'USER', 'ACTIVE',  TRUE, '2024-06-01 00:00:00', '2024-06-03 00:00:00'),
 (101, 'pw@k3.test',      '$2a$10$x', 'Mat khau',   'USER', 'ACTIVE',  TRUE, @old, @old),
 (102, 'google@k3.test',  NULL,       'Google',     'USER', 'ACTIVE',  TRUE, @old, @old),
 (103, 'both@k3.test',    '$2a$10$x', 'Hai cach',   'USER', 'ACTIVE',  TRUE, @old, @old),
 (104, 'twog@k3.test',    NULL,       'Hai Google', 'USER', 'ACTIVE',  TRUE, @old, @old),
 (105, 'deleted-105@deleted.invalid', NULL, 'Tài khoản đã xóa', 'USER', 'DELETED', TRUE, @old, @old),
 (106, 'locked@k3.test',  NULL,       'Bi khoa',    'USER', 'LOCKED',  TRUE, @old, @old),
 (107, 'many@k3.test',    '$2a$10$x', 'Nhieu dong', 'USER', 'ACTIVE',  TRUE, @old, @old),
 (108, 'mod@k3.test',     '$2a$10$x', 'Moderator',  'MODERATOR', 'ACTIVE', TRUE, @old, @old),
 (109, 'fbtwo@k3.test',   NULL,       'Hai FB',     'USER', 'ACTIVE',  TRUE, @old, @old);

-- Links: plain ones, a user with both, two GOOGLE rows of one user (the lower id must win), a DELETED and a LOCKED
-- account still linked, two FACEBOOK rows (the higher id inserted first), a mixed-case id and an id of 255 characters
INSERT INTO user_auth_providers (id, user_id, provider, provider_user_id, linked_at) VALUES
 (5,  95,  'GOOGLE',   'AbCdEf-Mixed', '2024-06-01 00:00:00'),
 (6,  95,  'FACEBOOK', REPEAT('9', 255), '2024-06-01 00:00:00'),
 (11, 102, 'GOOGLE',   '1000000000000000002', @old),
 (12, 103, 'GOOGLE',   '1000000000000000003', @old),
 (13, 103, 'FACEBOOK', '2000000003', @old),
 (14, 104, 'GOOGLE',   '1000000000000000004', @old),
 (15, 104, 'GOOGLE',   '1000000000000000044', @old),
 (16, 105, 'GOOGLE',   '1000000000000000005', @old),
 (17, 106, 'FACEBOOK', '2000000006', @old),
 (19, 109, 'FACEBOOK', '2000000099', @old),
 (18, 109, 'FACEBOOK', '2000000009', @old);

-- Chat notification choices: every off/on combination; 101 and 107 have no row (= both on)
INSERT INTO chat_notify_settings (user_id, email_enabled, push_enabled, updated_at) VALUES
 (102, FALSE, TRUE,  @old),
 (103, FALSE, FALSE, @old),
 (104, TRUE,  FALSE, @old),
 (105, TRUE,  TRUE,  @old),
 (106, FALSE, TRUE,  @old);

-- Consents: the three documents for most members; 107 gets 30 rows (repeats included, more than 1024 bytes of JSON);
-- 96 at the last second of a year and the first of the next; 108 (staff) none
INSERT INTO user_consents (user_id, document_id, accepted_at)
SELECT u.id, d.id, '2026-10-20 10:11:12' FROM users u CROSS JOIN legal_documents d
WHERE u.id IN (101, 102, 103, 104, 105, 106, 109) ORDER BY u.id, d.id;
INSERT INTO user_consents (user_id, document_id, accepted_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 30)
SELECT 107, (SELECT MIN(id) FROM legal_documents) + (i % 3), '2026-11-01 00:00:00' + INTERVAL i SECOND FROM n;
INSERT INTO user_consents (user_id, document_id, accepted_at)
SELECT 96, MIN(id), '2025-12-31 23:59:59' FROM legal_documents;
INSERT INTO user_consents (user_id, document_id, accepted_at)
SELECT 96, MAX(id), '2026-01-01 00:00:00' FROM legal_documents;

-- Account links (the old shape of user_tokens): reset links used, open, expired; a VERIFY_EMAIL link; a hash equal to
-- a sign-up code hash below
INSERT INTO user_tokens (user_id, purpose, token_hash, expires_at, used_at, created_at) VALUES
 (101, 'RESET_PASSWORD', REPEAT('a', 64), '2026-12-01 10:30:00', '2026-12-01 10:10:00', '2026-12-01 10:00:00'),
 (101, 'RESET_PASSWORD', REPEAT('b', 64), '2099-01-01 00:00:00', NULL,                  '2026-12-16 10:00:00'),
 (102, 'RESET_PASSWORD', REPEAT('c', 64), '2026-11-01 00:30:00', NULL,                  '2026-11-01 00:00:00'),
 (103, 'VERIFY_EMAIL',   REPEAT('d', 64), '2026-11-02 00:00:00', NULL,                  '2026-11-01 00:00:00'),
 (101, 'RESET_PASSWORD', REPEAT('e', 64), '2026-12-02 10:30:00', NULL,                  '2026-12-02 10:00:00');

-- Sign-up codes: open, wrong attempts (5 and the TINYINT maximum), verified with an open ticket, used, expired, an old
-- ticket, a RESET_PASSWORD code, the same hash many times, a hash equal to a link hash, several codes of one email in
-- one second, an email typed with capitals and a "+tag"
INSERT INTO email_verification_codes (email, purpose, code_hash, attempts, expires_at, verified_at, ticket_hash,
                                      ticket_expires_at, used_at, created_at) VALUES
 ('open@k3.test',     'REGISTER', REPEAT('1', 64), 0, '2099-01-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-17 00:00:00'),
 ('wrong@k3.test',    'REGISTER', REPEAT('2', 64), 5, '2099-01-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-17 00:00:01'),
 ('ticket@k3.test',   'REGISTER', REPEAT('3', 64), 1, '2026-12-17 00:10:00', '2026-12-17 00:05:00', REPEAT('t', 64), '2099-01-01 00:00:00', NULL, '2026-12-17 00:00:02'),
 ('used@k3.test',     'REGISTER', REPEAT('4', 64), 0, '2026-12-10 00:10:00', '2026-12-10 00:05:00', REPEAT('u', 64), '2026-12-10 00:35:00', '2026-12-10 00:06:00', '2026-12-10 00:00:00'),
 ('expired@k3.test',  'REGISTER', REPEAT('5', 64), 0, '2026-12-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-01 00:00:00'),
 ('resetcode@k3.test','RESET_PASSWORD', REPEAT('6', 64), 0, '2026-12-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-01 00:00:00'),
 ('same@k3.test',     'REGISTER', REPEAT('a', 64), 0, '2026-12-01 00:10:00', NULL, NULL, NULL, '2026-12-01 00:02:00', '2026-12-01 00:00:00'),
 ('same@k3.test',     'REGISTER', REPEAT('7', 64), 0, '2026-12-01 00:12:00', NULL, NULL, NULL, NULL, '2026-12-01 00:02:00'),
 ('same@k3.test',     'REGISTER', REPEAT('7', 64), 0, '2026-12-01 00:12:00', NULL, NULL, NULL, NULL, '2026-12-01 00:02:00'),
 ('max@k3.test',      'REGISTER', REPEAT('8', 64), 127, '2026-12-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-01 00:00:03'),
 ('tickold@k3.test',  'REGISTER', REPEAT('9', 64), 0, '2026-11-01 00:10:00', '2026-11-01 00:05:00', REPEAT('v', 64), '2026-11-01 00:35:00', NULL, '2026-11-01 00:00:00'),
 ('Upper.Case+tag@K3.test', 'REGISTER', REPEAT('c', 64), 0, '2026-12-01 00:10:00', NULL, NULL, NULL, NULL, '2026-12-01 00:00:04');
INSERT INTO email_verification_codes (email, purpose, code_hash, expires_at, created_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 300)
SELECT CONCAT('bulk-', i, '@k3.test'), 'REGISTER', REPEAT('0', 64), '2026-12-16 01:10:00' + INTERVAL i SECOND,
       '2026-12-16 01:00:00' + INTERVAL i SECOND FROM n;

-- Bulk users (ids from 110) with links, settings and consents
INSERT INTO users (email, display_name, role, status, is_adult_confirmed, created_at, updated_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 300)
SELECT CONCAT('bulk-user-', i, '@k3.test'), CONCAT('Bulk ', i), 'USER', 'ACTIVE', TRUE, @old, @old FROM n;
INSERT INTO user_auth_providers (user_id, provider, provider_user_id, linked_at)
SELECT id, IF(id % 2 = 0, 'GOOGLE', 'FACEBOOK'), CONCAT('bulk-', id), @old FROM users WHERE email LIKE 'bulk-user-%';
INSERT INTO chat_notify_settings (user_id, email_enabled, push_enabled)
SELECT id, id % 3 <> 0, id % 5 <> 0 FROM users WHERE email LIKE 'bulk-user-%' AND id % 4 = 0;
INSERT INTO user_consents (user_id, document_id, accepted_at)
SELECT u.id, d.id, @old FROM users u CROSS JOIN legal_documents d WHERE u.email LIKE 'bulk-user-%';

-- Snapshot of everything V37 reads or must leave alone, compared after it by checks-v37.sql
CREATE TABLE k3_before_users AS SELECT * FROM users;
CREATE TABLE k3_before_tokens AS SELECT * FROM user_tokens;
CREATE TABLE k3_before_codes AS SELECT * FROM email_verification_codes;
CREATE TABLE k3_before_links AS SELECT * FROM user_auth_providers;
CREATE TABLE k3_before_settings AS SELECT * FROM chat_notify_settings;
CREATE TABLE k3_before_consents AS SELECT * FROM user_consents;
