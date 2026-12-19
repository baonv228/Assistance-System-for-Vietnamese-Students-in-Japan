-- V40: one table of daily counters, usage_counters, replaces api_usage, user_daily_usage and assistant_daily_usage
-- (block K6 of docs/database/rut-gon-50-bang, README 4.13). Expand step only: the three old tables are copied, not
-- dropped, because the code still deployed (senpaioi.com, the other branches on the shared database) reads and writes
-- them; docs/database/rut-gon-50-bang/contract/K6.sql drops them once the new code runs everywhere.
--
-- One row = one counter of one owner on one Japan day:
--   user_id NULL -> a counter of the whole server (what api_usage held): counter = the outside service, e.g.
--                   GEMINI_GENERATE, OSM_PHOTON_SEARCH (common/usage/UsageCounters.countServer);
--   user_id set  -> a counter of one member: POSTS, PINS, VIDEOS (posts + reviews, pins, videos of new accounts; was
--                   user_daily_usage), ASSISTANT_QUESTIONS, ASSISTANT_DOCUMENTS (Trợ lý Senpai; was
--                   assistant_daily_usage), and DAY, the member's lock row of the day (amount always 0): Write Post,
--                   reviews, pins, comments, chat messages, chat files and new chat keys lock it first, as they locked
--                   the member's user_daily_usage row before, and only then read or change their own counter.
-- owner_key = IFNULL(user_id, 0), so the server's rows are unique too (two NULLs never collide in a key). It is a plain
-- column held to that value by ck_ucnt_owner, not a generated column: MySQL refuses ON DELETE CASCADE on the base
-- column of a STORED generated column (error 1215), and a VIRTUAL one cannot be part of the PRIMARY KEY; a secondary
-- unique key next to an AUTO_INCREMENT id would make every upsert take a next-key lock and a lock on the end of the
-- table (supremum), where the old primary keys took one record lock. With this PRIMARY KEY every upsert of an existing
-- row and every exact locking read takes a record lock only (checked on MySQL 8.0.46).
-- Writers never decrement below 0 (ck_ucnt_amount): the assistant gives a question back with GREATEST(amount - 1, 0).
-- ck_ucnt_member_counter: the member counters need a member, the server counters must not have one; a new member
-- counter widens this CHECK in a later migration.
-- Like the other tables, the table takes the schema's default collation (utf8mb4_0900_ai_ci on every database of the
-- project): counter names compare without case there ('posts' = 'POSTS' in the key and in the CHECK). Before applying
-- this on another server, check that its schema default is the same.
-- Version 40: V35-V39 and V41+ belong to the other blocks of the slimming.
CREATE TABLE usage_counters (
  usage_date  DATE        NOT NULL,               -- Japan date (Asia/Tokyo)
  owner_key   BIGINT      NOT NULL,               -- = IFNULL(user_id, 0)
  user_id     BIGINT      NULL,                   -- NULL = the whole server
  counter     VARCHAR(40) NOT NULL,
  amount      INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (usage_date, owner_key, counter),
  KEY idx_ucnt_user (user_id, counter, usage_date),
  CONSTRAINT ck_ucnt_owner CHECK (owner_key = IFNULL(user_id, 0)),
  CONSTRAINT ck_ucnt_amount CHECK (amount >= 0),
  CONSTRAINT ck_ucnt_member_counter CHECK ((user_id IS NULL) = (counter NOT IN
      ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS'))),
  CONSTRAINT fk_ucnt_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- user_daily_usage, PRIMARY KEY (user_id, usage_date): one DAY row for every old row (the lock row, amount 0), then
-- one row for every counter above 0. A missing counter reads as 0, so zeros (and impossible negatives) are not copied.
-- Every new key (usage_date, user_id, counter) comes from one old row and one counter name: nothing to deduplicate.
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'DAY', 0 FROM user_daily_usage;
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'POSTS', posts FROM user_daily_usage WHERE posts > 0;
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'PINS', pins FROM user_daily_usage WHERE pins > 0;
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'VIDEOS', videos FROM user_daily_usage WHERE videos > 0;

-- assistant_daily_usage, PRIMARY KEY (user_id, usage_date): the two counters above 0. Its own counter names, so no key
-- meets a user_daily_usage one.
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'ASSISTANT_QUESTIONS', questions FROM assistant_daily_usage WHERE questions > 0;
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, user_id, user_id, 'ASSISTANT_DOCUMENTS', documents FROM assistant_daily_usage WHERE documents > 0;

-- api_usage, PRIMARY KEY (service, usage_date): the server's rows, owner_key 0. amount was DECIMAL(12,2) but only ever
-- grew by 1 per request sent; ROUND keeps a hand-typed fraction from failing the copy, LEAST keeps a hand-typed value
-- above the INT range (DECIMAL(12,2) allows 9,999,999,999.99) from failing it, and rows that round to 0 read as
-- 0 when missing. A service named like a member counter cannot exist (no code writes one) and would break
-- ck_ucnt_member_counter, so it is left out rather than failing the migration.
INSERT INTO usage_counters (usage_date, owner_key, user_id, counter, amount)
SELECT usage_date, 0, NULL, service, CAST(LEAST(ROUND(amount), 2147483647) AS SIGNED) FROM api_usage
WHERE ROUND(amount) > 0
  AND service NOT IN ('DAY', 'POSTS', 'PINS', 'VIDEOS', 'ASSISTANT_QUESTIONS', 'ASSISTANT_DOCUMENTS');
