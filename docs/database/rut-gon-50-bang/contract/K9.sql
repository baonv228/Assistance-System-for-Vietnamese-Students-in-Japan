-- =====================================================================================================================
-- Contract step of block K9 (docs/database/rut-gon-50-bang/README.md, section 4.4): drops `blog_media` and
-- `review_media`, whose links V43 (src/main/resources/db/migration/V43__media_owns_post_and_review_links.sql) copied
-- into `media.blog_id`, `media.review_id` and `media.sort_order`.
--
-- NOT a Flyway migration and never run by the build or by an agent. When the conditions below hold, copy it into the
-- next free db/migration/V<n>__drop_old_media_link_tables.sql, back the database up and apply it with Flyway.
--
-- Rollout of V43 itself (before this file matters): before V43 is applied to the shared database, EVERY instance that
-- runs pre-K9 code against it is stopped (senpaioi.com and every teammate's local server, since
-- application.properties points at the shared database); none starts again until it runs K9-or-later code. Apply V43
-- and start the K9 code in the same maintenance window. Pre-K9 code still reads and writes the old tables and would,
-- after V43: publish a K9 post or review waiting for its scan without scanning it (its publish job sees no file in the
-- old table), and delete K9 content without discarding its files (they stay stored for ever). Before V43, read only:
--   SELECT VERSION();  -- 8.0.16 or later (CHECK constraints); tried on 8.0.46
--   SELECT media_id, COUNT(*) AS links FROM (SELECT media_id FROM blog_media UNION ALL SELECT media_id FROM review_media) x
--   GROUP BY media_id HAVING COUNT(*) > 1;  -- files on several posts/reviews: V43 keeps one owner (see its header)
--
-- Run this file only when ALL of these hold:
--   1. the code that reads and writes media.blog_id / media.review_id (block K9) is deployed on senpaioi.com;
--   2. every branch and developer that still runs against the shared database has merged block K9;
--   3. the database was backed up just before.
--
-- Section 1 (catch-up) can be run on its own, and should be: right after the K9 deploy, and once more just before the
-- drop. It copies the links that pre-K9 code wrote into the old tables after V43 ran, for files that belong to
-- nothing yet and are not deleted. A file the K9 code took off a post or review is always marked deleted (it is
-- discarded right after the unlink), so it never comes back. Running it again changes nothing. Not caught up:
-- reorders that pre-K9 code made in the old tables after V43 (accepted).
-- Section 2 is read only: three lists for a person to read before the drop (expected: empty).
-- Section 3 drops the two tables. No other table holds a foreign key to them.
-- Tried on the scratch server (block K9 report): after V43, a window of pre-K9 writes simulated, exit 0.
-- =====================================================================================================================

-- ------------------------------------------------------------------- 1. catch-up (idempotent)

UPDATE media m
JOIN (SELECT media_id, MIN(blog_id) AS blog_id FROM blog_media GROUP BY media_id) first_post ON first_post.media_id = m.id
JOIN blog_media l ON l.media_id = first_post.media_id AND l.blog_id = first_post.blog_id
SET m.blog_id = l.blog_id, m.sort_order = l.sort_order
WHERE m.blog_id IS NULL AND m.review_id IS NULL AND m.deleted_at IS NULL;

UPDATE media m
JOIN (SELECT media_id, MIN(review_id) AS review_id FROM review_media GROUP BY media_id) first_review
  ON first_review.media_id = m.id
JOIN review_media l ON l.media_id = first_review.media_id AND l.review_id = first_review.review_id
SET m.review_id = l.review_id, m.sort_order = l.sort_order
WHERE m.blog_id IS NULL AND m.review_id IS NULL AND m.deleted_at IS NULL;

-- ------------------------------------------------------------------- 2. look before dropping (read only)

-- 2a. Links of files that are not deleted and differ from media: only files that sat on several posts/reviews before
--     V43 (V43 kept the lowest post, else the lowest review); anything else means a writer V43 did not expect.
SELECT 'blog_media' AS old_table, l.blog_id AS owner_id, l.media_id, m.blog_id, m.review_id
FROM blog_media l JOIN media m ON m.id = l.media_id
WHERE m.deleted_at IS NULL AND NOT (m.blog_id <=> l.blog_id)
UNION ALL
SELECT 'review_media', l.review_id, l.media_id, m.blog_id, m.review_id
FROM review_media l JOIN media m ON m.id = l.media_id
WHERE m.deleted_at IS NULL AND NOT (m.review_id <=> l.review_id);

-- 2b. Files of posts/reviews that pre-K9 code deleted after V43 (it read the old tables, found nothing and discarded
--     nothing): unlinked, not deleted, used nowhere. Discard them by hand (set deleted_at, delete the stored file).
SELECT m.id, m.storage_key, m.created_at FROM media m
WHERE m.blog_id IS NULL AND m.review_id IS NULL AND m.deleted_at IS NULL
  AND (m.storage_key LIKE 'blog/%' OR m.storage_key LIKE 'review/%')
  AND NOT EXISTS (SELECT 1 FROM blog_media l WHERE l.media_id = m.id)
  AND NOT EXISTS (SELECT 1 FROM review_media l WHERE l.media_id = m.id)
  AND NOT EXISTS (SELECT 1 FROM events e WHERE e.cover_media_id = m.id)
  AND NOT EXISTS (SELECT 1 FROM guide_sections s WHERE s.media_id = m.id)
  AND NOT EXISTS (SELECT 1 FROM guide_items g WHERE g.cover_media_id = m.id)
  AND NOT EXISTS (SELECT 1 FROM tag_requests t WHERE t.proof_media_id = m.id);

-- 2c. Posts and reviews that left PROCESSING while a file of theirs was never scanned (a publish job of the other
--     version saw no files). A post REJECTED for a keyword keeps its files PROCESSING on purpose, so REJECTED is left
--     out. Otherwise tell the owner and fix by hand (e.g. back to PROCESSING, so the publish job scans the files).
SELECT 'BLOG' AS kind, b.id, b.status, COUNT(*) AS unscanned_files FROM blogs b JOIN media m ON m.blog_id = b.id
WHERE b.status IN ('PUBLISHED', 'HIDDEN', 'REMOVED') AND m.deleted_at IS NULL AND m.scan_status = 'PROCESSING'
GROUP BY b.id, b.status
UNION ALL
SELECT 'REVIEW', r.id, r.status, COUNT(*) FROM reviews r JOIN media m ON m.review_id = r.id
WHERE r.status IN ('PUBLISHED', 'HIDDEN', 'REMOVED') AND m.deleted_at IS NULL AND m.scan_status = 'PROCESSING'
GROUP BY r.id, r.status;

-- ------------------------------------------------------------------- 3. drops

DROP TABLE IF EXISTS blog_media, review_media;
