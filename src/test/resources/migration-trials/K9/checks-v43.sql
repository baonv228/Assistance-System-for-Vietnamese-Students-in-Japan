-- Block K9 migration trial: checks after V43 on the schema seeded by seed-v34.sql. Each statement answers one row with
-- a name and ok = 1. Test fixture only (DECISIONS G8). Read by feature/media/MediaLinkMigrationFlowTest.
SELECT 'every file of blog_media is on one post' AS name, COUNT(*) = 0 AS ok FROM blog_media l JOIN media m ON m.id = l.media_id WHERE m.blog_id IS NULL;
SELECT 'every file of review_media is on a review or a post' AS name, COUNT(*) = 0 AS ok FROM review_media l JOIN media m ON m.id = l.media_id WHERE m.blog_id IS NULL AND m.review_id IS NULL;
SELECT 'links not copied are the three duplicates' AS name, (SELECT COUNT(*) FROM blog_media l JOIN media m ON m.id = l.media_id WHERE NOT (m.blog_id <=> l.blog_id AND m.sort_order = l.sort_order)) = 1 AND (SELECT COUNT(*) FROM review_media l JOIN media m ON m.id = l.media_id WHERE NOT (m.review_id <=> l.review_id AND m.sort_order = l.sort_order)) = 2 AS ok;
SELECT 'no file has two owners' AS name, MAX(link_count) = 1 AND SUM(link_count = 2) = 0 AS ok FROM media;
SELECT 'files of no post or review stay unlinked' AS name, COUNT(*) = 3 AS ok FROM media WHERE id IN (977, 978, 979) AND link_count = 0 AND sort_order = 0;
SELECT 'the guide images of V19 stay unlinked' AS name, COUNT(*) = 0 AS ok FROM media WHERE storage_key LIKE 'guide/%' AND link_count <> 0;
SELECT 'the rejected file keeps its post, slot and deletion' AS name, COUNT(*) = 1 AS ok FROM media WHERE id = 964 AND blog_id = 941 AND sort_order = 4 AND deleted_at = '2026-12-02 00:00:00' AND scan_status = 'REJECTED';
SELECT 'the columns of before are unchanged' AS name, COUNT(*) = 16 AS ok FROM media WHERE id BETWEEN 961 AND 979 AND owner_id IN (911, 912, 913) AND size_bytes = 10 AND created_at IS NOT NULL;
SELECT 'ck_media_link is a check on link_count' AS name, COUNT(*) = 1 AS ok FROM information_schema.check_constraints WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_media_link' AND check_clause LIKE '%link_count%';
SELECT 'both owner keys set NULL on delete' AS name, COUNT(*) = 2 AS ok FROM information_schema.referential_constraints WHERE constraint_schema = DATABASE() AND table_name = 'media' AND constraint_name IN ('fk_media_blog', 'fk_media_review') AND delete_rule = 'SET NULL';
SELECT 'link_count is a virtual column' AS name, COUNT(*) = 1 AS ok FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'media' AND column_name = 'link_count' AND extra = 'VIRTUAL GENERATED';
SELECT 'indexes for the per-content lists' AS name, COUNT(DISTINCT index_name) = 2 AS ok FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'media' AND index_name IN ('idx_media_blog', 'idx_media_review') AND seq_in_index = 2 AND column_name = 'sort_order';
SELECT 'the old link tables are kept' AS name, COUNT(*) = 2 AS ok FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN ('blog_media', 'review_media');
