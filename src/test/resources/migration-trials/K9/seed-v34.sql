-- Block K9 migration trial: posts, reviews and their files in blog_media / review_media on a fresh V34 schema (V34 is
-- frozen, so later blocks cannot break the seed; V35…V43 then run over it), with every case V43's copy cares about.
-- Test fixture only (DECISIONS G8): it names the old link tables, which V43 keeps. Read by
-- feature/media/MediaLinkMigrationFlowTest, then checks-v43.sql.
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (911, 'k9a@test', 'A', 'USER', 'ACTIVE', TRUE), (912, 'k9b@test', 'B', 'USER', 'ACTIVE', TRUE),
 (913, 'k9mod@test', 'Mod', 'MODERATOR', 'ACTIVE', TRUE);
INSERT INTO places (id, name_vi, category_id, lat, lng, source, status, created_by) VALUES
 (921, 'K9 quán', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 911), (922, 'K9 ghim', 'food', 35.71, 139.71, 'USER', 'PENDING', 912);
INSERT INTO media (id, owner_id, media_type, storage_key, mime_type, size_bytes, scan_status, deleted_at) VALUES
 (961, 911, 'IMAGE', 'blog/2026/12/k9-941-0.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (962, 911, 'IMAGE', 'blog/2026/12/k9-941-1.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (963, 911, 'VIDEO', 'blog/2026/12/k9-941-2.mp4', 'video/mp4', 10, 'PASSED', NULL),
 (964, 911, 'IMAGE', 'blog/2026/12/k9-941-rejected.jpg', 'image/jpeg', 10, 'REJECTED', '2026-12-02 00:00:00'),
 (965, 911, 'IMAGE', 'blog/2026/12/k9-two-posts.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (966, 911, 'IMAGE', 'blog/2026/12/k9-post-and-review.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (967, 912, 'IMAGE', 'blog/2026/12/k9-945-a.jpg', 'image/jpeg', 10, 'PROCESSING', NULL),
 (968, 912, 'IMAGE', 'blog/2026/12/k9-945-b.jpg', 'image/jpeg', 10, 'PROCESSING', NULL),
 (969, 912, 'IMAGE', 'review/2026/12/k9-two-reviews.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (970, 911, 'IMAGE', 'review/2026/12/k9-951-0.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (971, 911, 'IMAGE', 'review/2026/12/k9-951-1.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (972, 912, 'IMAGE', 'review/2026/12/k9-952-0.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (973, 912, 'IMAGE', 'review/2026/12/k9-953-0.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (977, 912, 'IMAGE', 'blog/2026/12/k9-loose.jpg', 'image/jpeg', 10, 'PASSED', NULL),
 (978, 912, 'IMAGE', 'tagproof/2026/12/k9-proof.jpg', 'image/jpeg', 10, 'PROCESSING', NULL),
 (979, 913, 'IMAGE', 'event/2026/12/k9-cover.jpg', 'image/jpeg', 10, 'PASSED', NULL);
INSERT INTO events (id, title, cover_media_id, start_date, end_date, location_name, created_by) VALUES
 (931, 'K9 lễ hội', 979, '2026-07-01', '2026-07-02', 'Tokyo', 913);
INSERT INTO blogs (id, author_id, blog_type, title, content, status) VALUES
 (941, 911, 'POST', 'K9 bài ba ảnh', 'x', 'PUBLISHED'), (942, 911, 'POST', 'K9 bài A', 'x', 'PUBLISHED'),
 (943, 911, 'POST', 'K9 bài B', 'x', 'HIDDEN'), (944, 911, 'QA', 'K9 câu hỏi', 'x', 'PUBLISHED'),
 (945, 912, 'POST', 'K9 bài đang quét', 'x', 'PROCESSING');
INSERT INTO reviews (id, author_id, place_id, event_id, event_year, rating, content, status) VALUES
 (951, 911, 921, NULL, NULL, 5, 'Quán ngon.', 'PUBLISHED'), (952, 912, NULL, 931, 2026, 4, 'Lễ hội vui.', 'PUBLISHED'),
 (953, 912, 922, NULL, NULL, 4, 'Ghim mới.', 'PUBLISHED'), (954, 912, 921, NULL, NULL, 3, 'Tạm được.', 'PUBLISHED');
INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, expires_at) VALUES
 (912, 1, 5, 978, 'PENDING', '2026-12-31 00:00:00');

-- a post with three files at sort 0/1/2 and a rejected (deleted) file still linked at sort 4
INSERT INTO blog_media (blog_id, media_id, sort_order) VALUES (941, 961, 0), (941, 962, 1), (941, 963, 2), (941, 964, 4);
-- one file on posts 943 (sort 3) and 942 (sort 1): the lower post id and its sort win
INSERT INTO blog_media (blog_id, media_id, sort_order) VALUES (943, 965, 3), (942, 965, 1);
-- one file on a question (sort 2) and on a review: the post wins
INSERT INTO blog_media (blog_id, media_id, sort_order) VALUES (944, 966, 2);
INSERT INTO review_media (review_id, media_id, sort_order) VALUES (951, 966, 0);
-- a post being scanned whose two files both have sort 0 (order then by id)
INSERT INTO blog_media (blog_id, media_id, sort_order) VALUES (945, 968, 0), (945, 967, 0);
-- review files: a place review with two, an event review, the first review of a pending pin
INSERT INTO review_media (review_id, media_id, sort_order) VALUES (951, 970, 0), (951, 971, 1), (952, 972, 0), (953, 973, 0);
-- one file on reviews 954 (sort 1) and 952 (sort 3): the lower review id and its sort win
INSERT INTO review_media (review_id, media_id, sort_order) VALUES (954, 969, 1), (952, 969, 3);
