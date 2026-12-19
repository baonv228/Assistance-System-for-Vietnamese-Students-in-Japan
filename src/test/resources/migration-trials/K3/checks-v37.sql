-- Block K3 (V37) data-copy test, K3AccountsMigrationFlowTest: run right after V37 on the schema seed-v36.sql filled.
-- Each statement answers one row (name, ok); ok must be 1. Compares with the k3_before_* snapshots the seed took.
-- Test-only fixture that names the old tables (DECISIONS G8).

-- 1. Google: every user with a GOOGLE row holds the provider_user_id of its lowest row id; nobody else has one
SELECT 'google ids copied' AS name,
       (SELECT COUNT(*) FROM users u
        JOIN (SELECT user_id, MIN(id) AS id FROM k3_before_links WHERE provider = 'GOOGLE' GROUP BY user_id) f
          ON f.user_id = u.id
        JOIN k3_before_links p ON p.id = f.id
        WHERE BINARY u.google_id = BINARY p.provider_user_id)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_links WHERE provider = 'GOOGLE')
   AND (SELECT COUNT(*) FROM users WHERE google_id IS NOT NULL)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_links WHERE provider = 'GOOGLE') AS ok;

-- 2. Facebook, the same rule
SELECT 'facebook ids copied' AS name,
       (SELECT COUNT(*) FROM users u
        JOIN (SELECT user_id, MIN(id) AS id FROM k3_before_links WHERE provider = 'FACEBOOK' GROUP BY user_id) f
          ON f.user_id = u.id
        JOIN k3_before_links p ON p.id = f.id
        WHERE BINARY u.facebook_id = BINARY p.provider_user_id)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_links WHERE provider = 'FACEBOOK')
   AND (SELECT COUNT(*) FROM users WHERE facebook_id IS NOT NULL)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_links WHERE provider = 'FACEBOOK') AS ok;

-- 3. The edge cases by name: the lower id wins (104, and 109 whose lower id was inserted second), case and a 255-character
-- id kept (95), a DELETED and a LOCKED account keep their link, accounts without a link have none
SELECT 'link edge cases' AS name,
       (SELECT BINARY google_id = BINARY 'AbCdEf-Mixed' AND facebook_id = REPEAT('9', 255) FROM users WHERE id = 95)
   AND (SELECT google_id = '1000000000000000003' AND facebook_id = '2000000003' FROM users WHERE id = 103)
   AND (SELECT google_id = '1000000000000000004' AND facebook_id IS NULL FROM users WHERE id = 104)
   AND (SELECT google_id = '1000000000000000005' FROM users WHERE id = 105)
   AND (SELECT facebook_id = '2000000006' AND google_id IS NULL FROM users WHERE id = 106)
   AND (SELECT facebook_id = '2000000009' FROM users WHERE id = 109)
   AND (SELECT COUNT(*) FROM users WHERE id IN (1, 96, 101, 107, 108)
          AND google_id IS NULL AND facebook_id IS NULL) = 5 AS ok;

-- 4. Chat notification choices: a user with a row has its two values, every other user both on
SELECT 'chat settings copied' AS name,
       (SELECT COUNT(*) FROM users u JOIN k3_before_settings s ON s.user_id = u.id
        WHERE u.chat_email_enabled = s.email_enabled AND u.chat_push_enabled = s.push_enabled)
       = (SELECT COUNT(*) FROM k3_before_settings)
   AND (SELECT COUNT(*) FROM users u WHERE NOT EXISTS (SELECT 1 FROM k3_before_settings s WHERE s.user_id = u.id)
          AND NOT (u.chat_email_enabled AND u.chat_push_enabled)) = 0
   AND (SELECT NOT chat_email_enabled AND NOT chat_push_enabled FROM users WHERE id = 103)
   AND (SELECT chat_email_enabled AND NOT chat_push_enabled FROM users WHERE id = 104)
   AND (SELECT NOT chat_email_enabled AND chat_push_enabled FROM users WHERE id = 106)
   AND (SELECT chat_email_enabled AND chat_push_enabled FROM users WHERE id = 101) AS ok;

-- 5. Consents: as many items as rows, users without rows NULL
SELECT 'consent counts' AS name,
       (SELECT COUNT(*) FROM users u
        JOIN (SELECT user_id, COUNT(*) AS n FROM k3_before_consents GROUP BY user_id) c ON c.user_id = u.id
        WHERE JSON_LENGTH(u.consents) = c.n)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_consents)
   AND (SELECT COUNT(*) FROM users WHERE consents IS NOT NULL)
       = (SELECT COUNT(DISTINCT user_id) FROM k3_before_consents)
   AND (SELECT SUM(JSON_LENGTH(consents)) FROM users) = (SELECT COUNT(*) FROM k3_before_consents) AS ok;

-- 6. ... and item n of a list is the n-th row by id: same document, same time ("YYYY-MM-DDTHH:MM:SSZ")
SELECT 'consent items in id order' AS name, COUNT(*) = 0 AS ok
FROM (SELECT c.user_id, ROW_NUMBER() OVER (PARTITION BY c.user_id ORDER BY c.id) AS n, c.document_id,
             DATE_FORMAT(c.accepted_at, '%Y-%m-%dT%H:%i:%sZ') AS at
      FROM k3_before_consents c) b
LEFT JOIN (SELECT u.id AS user_id, j.n, j.doc, j.at
           FROM users u,
                JSON_TABLE(u.consents, '$[*]' COLUMNS (n FOR ORDINALITY, doc BIGINT PATH '$.documentId',
                                                       at VARCHAR(20) PATH '$.acceptedAt')) j) a
  ON a.user_id = b.user_id AND a.n = b.n AND a.doc = b.document_id AND a.at = b.at
WHERE a.user_id IS NULL;

-- 7. A list longer than GROUP_CONCAT's 1024-byte default is whole; the turn of a year is kept
SELECT 'long list and year turn' AS name,
       (SELECT JSON_LENGTH(consents) = 30 AND LENGTH(CAST(consents AS CHAR)) > 1024 FROM users WHERE id = 107)
   AND (SELECT JSON_UNQUOTE(JSON_EXTRACT(consents, '$[0].acceptedAt')) = '2025-12-31T23:59:59Z'
           AND JSON_UNQUOTE(JSON_EXTRACT(consents, '$[1].acceptedAt')) = '2026-01-01T00:00:00Z'
           AND JSON_EXTRACT(consents, '$[0].documentId') < JSON_EXTRACT(consents, '$[1].documentId')
        FROM users WHERE id = 96) AS ok;

-- 8. Every other users column is as before, updated_at included (the copies assign it to itself)
SELECT 'users rows untouched' AS name,
       (SELECT COUNT(*) FROM users u JOIN k3_before_users b ON b.id = u.id
        WHERE b.updated_at <=> u.updated_at AND b.created_at <=> u.created_at AND b.email <=> u.email
          AND b.password_hash <=> u.password_hash AND b.display_name <=> u.display_name AND b.role <=> u.role
          AND b.status <=> u.status AND b.points <=> u.points AND b.last_login_at <=> u.last_login_at)
       = (SELECT COUNT(*) FROM k3_before_users)
   AND (SELECT COUNT(*) FROM users) = (SELECT COUNT(*) FROM k3_before_users) AS ok;

-- 9. The links of accounts are untouched, ids included, with empty sign-up columns
SELECT 'account links untouched' AS name,
       (SELECT COUNT(*) FROM user_tokens t JOIN k3_before_tokens b ON b.id = t.id
        WHERE t.user_id = b.user_id AND t.purpose = b.purpose AND t.token_hash = b.token_hash
          AND t.expires_at = b.expires_at AND t.used_at <=> b.used_at AND t.created_at = b.created_at
          AND t.email IS NULL AND t.attempts = 0 AND t.verified_at IS NULL AND t.ticket_hash IS NULL
          AND t.ticket_expires_at IS NULL)
       = (SELECT COUNT(*) FROM k3_before_tokens)
   AND (SELECT COUNT(*) FROM user_tokens WHERE email IS NULL) = (SELECT COUNT(*) FROM k3_before_tokens) AS ok;

-- 10. Every sign-up code is in user_tokens once, with all its columns (repeated rows as many times as before)
SELECT 'codes copied' AS name,
       (SELECT COUNT(*) FROM user_tokens WHERE email IS NOT NULL) = (SELECT COUNT(*) FROM k3_before_codes)
   AND (SELECT COUNT(*) FROM user_tokens WHERE email IS NOT NULL AND user_id IS NULL)
       = (SELECT COUNT(*) FROM k3_before_codes)
   AND (SELECT COUNT(*)
        FROM (SELECT email, purpose, code_hash, attempts, expires_at, verified_at, ticket_hash, ticket_expires_at,
                     used_at, created_at, COUNT(*) AS n
              FROM k3_before_codes
              GROUP BY email, purpose, code_hash, attempts, expires_at, verified_at, ticket_hash, ticket_expires_at,
                       used_at, created_at) b
        LEFT JOIN (SELECT email, purpose, token_hash, attempts, expires_at, verified_at, ticket_hash,
                          ticket_expires_at, used_at, created_at, COUNT(*) AS n
                   FROM user_tokens WHERE email IS NOT NULL
                   GROUP BY email, purpose, token_hash, attempts, expires_at, verified_at, ticket_hash,
                            ticket_expires_at, used_at, created_at) a
          ON BINARY a.email = BINARY b.email AND a.purpose = b.purpose AND a.token_hash = b.code_hash
         AND a.attempts = b.attempts AND a.expires_at = b.expires_at AND a.verified_at <=> b.verified_at
         AND a.ticket_hash <=> b.ticket_hash AND a.ticket_expires_at <=> b.ticket_expires_at
         AND a.used_at <=> b.used_at AND a.created_at = b.created_at AND a.n = b.n
        WHERE a.email IS NULL) = 0 AS ok;

-- 11. The codes keep their old order (new ids, all above the links' ids) and the edge values
SELECT 'codes order and edge values' AS name,
       (SELECT COUNT(*)
        FROM (SELECT ROW_NUMBER() OVER (ORDER BY id) AS n, email, code_hash, created_at FROM k3_before_codes) b
        JOIN (SELECT ROW_NUMBER() OVER (ORDER BY id) AS n, email, token_hash, created_at
              FROM user_tokens WHERE email IS NOT NULL) a
          ON a.n = b.n AND BINARY a.email = BINARY b.email AND a.token_hash = b.code_hash
         AND a.created_at = b.created_at)
       = (SELECT COUNT(*) FROM k3_before_codes)
   AND (SELECT MIN(id) FROM user_tokens WHERE email IS NOT NULL) > (SELECT MAX(id) FROM k3_before_tokens)
   AND (SELECT attempts FROM user_tokens WHERE email = 'max@k3.test') = 127
   AND (SELECT attempts FROM user_tokens WHERE email = 'wrong@k3.test') = 5
   AND (SELECT ticket_hash = REPEAT('t', 64) AND ticket_expires_at = '2099-01-01 00:00:00'
               AND verified_at = '2026-12-17 00:05:00'
        FROM user_tokens WHERE email = 'ticket@k3.test')
   AND (SELECT purpose FROM user_tokens WHERE email = 'resetcode@k3.test') = 'RESET_PASSWORD'
   AND (SELECT COUNT(*) FROM user_tokens WHERE BINARY email = BINARY 'Upper.Case+tag@K3.test') = 1
   AND (SELECT COUNT(*) FROM user_tokens WHERE token_hash = REPEAT('0', 64)) = 300
   -- a code hash equal to a link hash: both rows, the link keeps its account
   AND (SELECT COUNT(*) FROM user_tokens WHERE token_hash = REPEAT('a', 64)) = 2
   AND (SELECT COUNT(*) FROM user_tokens WHERE token_hash = REPEAT('a', 64) AND user_id = 101) = 1 AS ok;

-- 12. The four old tables still hold every row (dropped only by contract/K3.sql)
SELECT 'old tables kept' AS name,
       (SELECT COUNT(*) FROM user_auth_providers) = (SELECT COUNT(*) FROM k3_before_links)
   AND (SELECT COUNT(*) FROM chat_notify_settings) = (SELECT COUNT(*) FROM k3_before_settings)
   AND (SELECT COUNT(*) FROM user_consents) = (SELECT COUNT(*) FROM k3_before_consents)
   AND (SELECT COUNT(*) FROM email_verification_codes) = (SELECT COUNT(*) FROM k3_before_codes) AS ok;
