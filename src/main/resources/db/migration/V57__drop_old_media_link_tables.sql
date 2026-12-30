-- V57: database slimming, last step of block K9 (V43): a photo or video names its post or review itself
-- (media.blog_id / review_id / sort_order).
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Section 1 copies the links the code before K9 wrote after V43, for files that belong to nothing yet and are not
-- deleted (running it again changes nothing). Section 2 only reads: three lists for a person to read on a copy of the
-- database before this script runs there (expected: empty). Section 3 drops the two tables.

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
