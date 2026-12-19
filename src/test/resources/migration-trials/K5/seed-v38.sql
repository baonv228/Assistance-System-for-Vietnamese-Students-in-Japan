-- Block K5 migration trial (K5PlaceLogMigrationFlowTest): what the code of before K5 wrote into place_history,
-- place_merges, duplicate_dismissals and activity_logs, on a fresh schema at V38. Test fixture only: it names the old
-- tables on purpose (DECISIONS G8). Part 1 = the examiner's edge cases (ids 2001-2012, users 601-603), part 2 = the
-- spec's hand cases (ids 1001-1016, users 501-503) and a bulk part (500 OSM places added by posts, 200 Moderator edits
-- with their log twins; the scratch trial used 5,000 / 2,000). Part 1 runs first: the bulk ids follow 2012.

SET @t = '2026-11-01 10:00:00';
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (601, 'mod1@k5x.test', 'Mod One', 'MODERATOR', 'ACTIVE', TRUE),
 (602, 'mem@k5x.test', 'Mem X', 'USER', 'ACTIVE', TRUE),
 (603, 'mod2@k5x.test', 'Mod Two', 'MODERATOR', 'ACTIVE', TRUE);
INSERT INTO places (id, name_vi, category_id, lat, lng, source, status, created_by) VALUES
 (2001, 'Sửa chậm', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601),
 (2002, 'Chi tiết mảng', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601),
 (2003, 'OSM từ review', 'food', 35.7, 139.7, 'OSM', 'ACTIVE', 602),
 (2004, 'Nhận ghim không có merges', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601),
 (2005, 'Ghim bị gộp', 'food', 35.7, 139.7, 'USER', 'ACTIVE', 602),
 (2008, 'Hai mod cùng giây', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601),
 (2009, 'Log trước V27', 'food', 35.7, 139.7, 'USER', 'ACTIVE', 602),
 (2010, 'Không via', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601),
 (2011, 'Top rank', 'food', 35.7, 139.7, 'USER', 'ACTIVE', 602),
 (2012, 'Tên rất dài ', 'food', 35.7, 139.7, 'TEAM', 'ACTIVE', 601);
UPDATE places SET status = 'MERGED', merged_into_id = 2004 WHERE id = 2005;
UPDATE places SET name_vi = CONCAT('Tên rất dài ', REPEAT('ơ', 140)) WHERE id = 2012;
-- 1. log twin 3 s after the history row (JPA Instant.now() taken after slow work)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2001, 'EDITED', 601, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Địa chỉ','from','a','to','b'))), @t);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (601, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 2001, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'Sửa địa điểm “Sửa chậm”', @t + INTERVAL 3 SECOND);
-- 2. detail is a JSON array (never written by code)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2002, 'RESTORED', 601, JSON_ARRAY(1,2), @t + INTERVAL 1 HOUR);
-- 3. CREATED via REVIEW by a member
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2003, 'CREATED', 602, JSON_OBJECT('source','OSM','via','REVIEW'), @t + INTERVAL 2 HOUR);
-- 4. pin merge target side with no place_merges row, pin side too
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2005, 'MERGED', 601, JSON_OBJECT('into', 2004, 'pin', TRUE), @t + INTERVAL 3 HOUR),
 (2004, 'MERGED', 601, JSON_OBJECT('from', 2005, 'pin', TRUE), @t + INTERVAL 3 HOUR);
-- 5. two Moderators edit one place in the same second, each with a log row
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2008, 'EDITED', 601, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Tên','from','1','to','2'))), @t + INTERVAL 4 HOUR),
 (2008, 'EDITED', 603, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Tên','from','2','to','3'))), @t + INTERVAL 4 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (603, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 2008, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'Sửa (mod 2)', @t + INTERVAL 4 HOUR),
 (601, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 2008, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'Sửa (mod 1)', @t + INTERVAL 4 HOUR + INTERVAL 1 SECOND);
-- 6. approval logged before V27 (actor_role NULL)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2009, 'APPROVED', 601, JSON_OBJECT('changes', JSON_ARRAY()), @t + INTERVAL 5 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (601, NULL, 'PIN_APPROVED', 'PLACE', 2009, JSON_OBJECT('status','PENDING'), JSON_OBJECT('status','ACTIVE'), 'Duyệt ghim “Log trước V27”', @t + INTERVAL 5 HOUR);
-- 7. CREATED without via, APPROVED via TOP_RANK
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2010, 'CREATED', 601, JSON_OBJECT(), @t + INTERVAL 6 HOUR),
 (2011, 'CREATED', 602, JSON_OBJECT('source','USER','via','PIN'), @t + INTERVAL 7 HOUR),
 (2011, 'APPROVED', 602, JSON_OBJECT('via','TOP_RANK'), @t + INTERVAL 7 HOUR);
-- 8. long name + REMOVED with note
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (2012, 'REMOVED', 601, JSON_OBJECT('reason', REPEAT('lý do ', 150), 'note', 'ghi chú'), @t + INTERVAL 8 HOUR);
-- 9. a dismissal pair with both ends having a later merge? and a pair whose log row is by the other moderator
INSERT INTO duplicate_dismissals (place_a_id, place_b_id, dismissed_by, dismissed_at) VALUES (2001, 2002, 601, @t + INTERVAL 9 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (601, 'MODERATOR', 'PLACE_DUPLICATE_DISMISSED', 'PLACE', 2001, NULL, JSON_OBJECT('a',2001,'b',2002), 'Không trùng', @t + INTERVAL 9 HOUR + INTERVAL 1 SECOND);

SET @t = '2026-10-01 10:00:00';
SET SESSION cte_max_recursion_depth = 10000;
INSERT INTO users (id, email, display_name, role, status, is_adult_confirmed) VALUES
 (501, 'mod@k5.test', 'Mod K5', 'MODERATOR', 'ACTIVE', TRUE),
 (502, 'mem@k5.test', 'Mem K5', 'USER', 'ACTIVE', TRUE),
 (503, 'adm@k5.test', 'Adm K5', 'ADMIN', 'ACTIVE', TRUE);
INSERT INTO places (id, name_vi, category_id, lat, lng, source, status, created_by) VALUES
 (1001, 'Ghim duyệt tay', 'super', 35.70, 139.70, 'USER', 'ACTIVE', 502),
 (1002, 'Ghim tự duyệt', 'food', 35.70, 139.70, 'USER', 'ACTIVE', 502),
 (1003, 'Quán OSM', 'food', 35.70, 139.70, 'OSM', 'ACTIVE', 502),
 (1004, 'Mod thêm', 'food', 35.70, 139.70, 'MODERATOR', 'ACTIVE', 501),
 (1005, 'Gỡ rồi khôi phục', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1006, 'Đóng mở', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1007, 'Ghim từ chối', 'food', 35.70, 139.70, 'USER', 'REJECTED', 502),
 (1008, 'Ghim gộp', 'food', 35.70, 139.70, 'USER', 'PENDING', 502),
 (1009, 'Nơi nhận ghim', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1010, 'Bản trùng', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1011, 'Bản giữ', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1012, 'Cặp 1A', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1013, 'Cặp 1B', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1014, 'Cặp 2A', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1015, 'Cặp 2B', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501),
 (1016, 'Chi tiết rỗng', 'food', 35.70, 139.70, 'TEAM', 'ACTIVE', 501);
UPDATE places SET status = 'MERGED', merged_into_id = 1009 WHERE id = 1008;
UPDATE places SET status = 'MERGED', merged_into_id = 1011 WHERE id = 1010;

-- A. pin approved by a Moderator (log row rounded one second later)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1001, 'CREATED', 502, JSON_OBJECT('source','USER','via','PIN'), @t),
 (1001, 'APPROVED', 501, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Danh mục','from','Quán ăn','to','Siêu thị'))), @t + INTERVAL 1 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PIN_APPROVED', 'PLACE', 1001, JSON_OBJECT('status','PENDING'),
  JSON_OBJECT('status','ACTIVE','categoryId', JSON_ARRAY('food','super')), 'Duyệt ghim “Ghim duyệt tay”', @t + INTERVAL 1 HOUR + INTERVAL 1 SECOND);
-- B. pin approved by the Moderators' rule, same second as its creation
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1002, 'CREATED', 502, JSON_OBJECT('source','USER','via','PIN'), @t + INTERVAL 2 HOUR),
 (1002, 'APPROVED', 502, JSON_OBJECT('via','AUTO'), @t + INTERVAL 2 HOUR);
-- C. OpenStreetMap place added by a post
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1003, 'CREATED', 502, JSON_OBJECT('source','OSM','via','BLOG'), @t + INTERVAL 3 HOUR);
-- D. Moderator creates, then edits twice in one second (ambiguous twins)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1004, 'CREATED', 501, JSON_OBJECT('source','MODERATOR','via','MODERATOR'), @t + INTERVAL 4 HOUR),
 (1004, 'EDITED', 501, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Địa chỉ','from','','to','A'))), @t + INTERVAL 5 HOUR),
 (1004, 'EDITED', 501, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Địa chỉ','from','A','to','B'))), @t + INTERVAL 5 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_CREATED', 'PLACE', 1004, NULL, JSON_OBJECT('nameVi','Mod thêm','categoryId','food','source','MODERATOR'), 'Thêm địa điểm “Mod thêm”', @t + INTERVAL 4 HOUR),
 (501, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 1004, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'Sửa địa điểm “Mod thêm” (1)', @t + INTERVAL 5 HOUR),
 (501, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 1004, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'Sửa địa điểm “Mod thêm” (2)', @t + INTERVAL 5 HOUR + INTERVAL 1 SECOND);
-- E. removed (its log row already purged by log_keep_days) and restored
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1005, 'REMOVED', 501, JSON_OBJECT('reason','Không còn tồn tại','note','Đã thành bãi xe'), @t - INTERVAL 200 DAY),
 (1005, 'RESTORED', 501, JSON_OBJECT(), @t + INTERVAL 6 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_RESTORED', 'PLACE', 1005, JSON_OBJECT('status','REMOVED'), JSON_OBJECT('status','ACTIVE'), 'Khôi phục địa điểm “Gỡ rồi khôi phục”', @t + INTERVAL 6 HOUR);
-- F. closed, reopened, wrong-info reports handled both ways; "Vẫn mở cửa" writes a log row only
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1006, 'CLOSED', 501, JSON_OBJECT('reports', 5), @t + INTERVAL 7 HOUR),
 (1006, 'REOPENED', 501, JSON_OBJECT('reports', 0), @t + INTERVAL 8 HOUR),
 (1006, 'REPORTS_HANDLED', 501, JSON_OBJECT('kind','WRONG_INFO','outcome','FIXED','reports',1), @t + INTERVAL 9 HOUR),
 (1006, 'REPORTS_HANDLED', 501, JSON_OBJECT('kind','WRONG_INFO','outcome','DISMISSED','reports',2), @t + INTERVAL 10 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_CLOSED', 'PLACE', 1006, JSON_OBJECT('closed', FALSE), JSON_OBJECT('closed', TRUE, 'reports', 5), 'Gắn nhãn đã đóng cửa “Đóng mở”', @t + INTERVAL 7 HOUR),
 (501, 'MODERATOR', 'PLACE_REOPENED', 'PLACE', 1006, JSON_OBJECT('closed', TRUE), JSON_OBJECT('closed', FALSE, 'reports', 0), 'Gỡ nhãn đóng cửa “Đóng mở”', @t + INTERVAL 8 HOUR),
 (501, 'MODERATOR', 'PLACE_REPORTS_RESOLVED', 'PLACE', 1006, JSON_OBJECT('reports', 1), NULL, 'Đã xử lý 1 báo cáo sai thông tin của “Đóng mở”', @t + INTERVAL 9 HOUR),
 (501, 'MODERATOR', 'PLACE_REPORTS_DISMISSED', 'PLACE', 1006, JSON_OBJECT('reports', 2), NULL, 'Bỏ qua 2 báo cáo sai thông tin của “Đóng mở”', @t + INTERVAL 10 HOUR - INTERVAL 1 SECOND),
 (501, 'MODERATOR', 'CLOSED_REPORTS_DISMISSED', 'PLACE', 1006, JSON_OBJECT('reports', 3), NULL, 'Vẫn mở cửa, xóa 3 báo đóng cửa của “Đóng mở”', @t + INTERVAL 11 HOUR);
-- G. pin rejected
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1007, 'REJECTED', 501, JSON_OBJECT('reason','Tên không rõ nghĩa hoặc spam'), @t + INTERVAL 12 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PIN_REJECTED', 'PLACE', 1007, JSON_OBJECT('status','PENDING'), JSON_OBJECT('status','REJECTED','reason','Tên không rõ nghĩa hoặc spam'), 'Từ chối ghim “Ghim từ chối”: Tên không rõ nghĩa hoặc spam', @t + INTERVAL 12 HOUR);
-- H. pin merged into a place nearby
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1008, 'MERGED', 501, JSON_OBJECT('into', 1009, 'pin', TRUE), @t + INTERVAL 13 HOUR),
 (1009, 'MERGED', 501, JSON_OBJECT('from', 1008, 'pin', TRUE), @t + INTERVAL 13 HOUR);
INSERT INTO place_merges (kept_place_id, merged_place_id, field_choices, moved_reviews, merged_by, merged_at) VALUES
 (1009, 1008, JSON_OBJECT(), 1, 501, @t + INTERVAL 13 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PIN_MERGED', 'PLACE', 1008, JSON_OBJECT('status','PENDING'), JSON_OBJECT('status','MERGED','into',1009,'movedReviews',1), 'Gộp ghim “Ghim gộp” vào “Nơi nhận ghim”', @t + INTERVAL 13 HOUR);
-- I. two duplicates merged (kept 1011)
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1011, 'MERGED', 501, JSON_OBJECT('from', 1010, 'changes', JSON_ARRAY(JSON_OBJECT('field','Tên tiếng Anh','from','','to','Pho')), 'movedReviews', 2, 'droppedReviews', 0), @t + INTERVAL 14 HOUR),
 (1010, 'MERGED', 501, JSON_OBJECT('into', 1011), @t + INTERVAL 14 HOUR);
INSERT INTO place_merges (kept_place_id, merged_place_id, field_choices, moved_reviews, merged_by, merged_at) VALUES
 (1011, 1010, JSON_OBJECT('nameEn','MERGED'), 2, 501, @t + INTERVAL 14 HOUR);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_MERGED', 'PLACE', 1011, JSON_OBJECT('merged', 1010), JSON_OBJECT('kept',1011,'fields',JSON_OBJECT('nameEn','MERGED'),'movedReviews',2,'droppedReviews',0), 'Gộp “Bản trùng” vào “Bản giữ”', @t + INTERVAL 14 HOUR + INTERVAL 1 SECOND);
-- J. two pairs marked "Không trùng"; the log row of the second one was purged
INSERT INTO duplicate_dismissals (place_a_id, place_b_id, dismissed_by, dismissed_at) VALUES
 (1012, 1013, 501, @t + INTERVAL 15 HOUR), (1014, 1015, 501, @t - INTERVAL 300 DAY);
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_DUPLICATE_DISMISSED', 'PLACE', 1012, NULL, JSON_OBJECT('a',1013,'b',1012), 'Không trùng: “Cặp 1B” và “Cặp 1A”', @t + INTERVAL 15 HOUR);
-- K. a history row without detail
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES (1016, 'RESTORED', 501, NULL, @t + INTERVAL 16 HOUR);
-- L. logs that are not place events
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (503, 'ADMIN', 'SETTING_UPDATE', 'SETTING', NULL, JSON_OBJECT('x','1'), JSON_OBJECT('x','2'), 'Cập nhật cấu hình', @t);

-- Bulk: 500 OSM places added by posts (no log row) and 200 Moderator edits with their twin log rows
INSERT INTO places (name_vi, category_id, lat, lng, source, status, created_by)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 500)
SELECT CONCAT('Bulk ', i), 'food', 35.6, 139.6, 'OSM', 'ACTIVE', 502 FROM n;
INSERT INTO place_history (place_id, action, actor_id, detail, created_at)
SELECT id, 'CREATED', 502, JSON_OBJECT('source','OSM','via','BLOG'), @t - INTERVAL id MINUTE FROM places WHERE name_vi LIKE 'Bulk %';
INSERT INTO place_history (place_id, action, actor_id, detail, created_at)
SELECT id, 'EDITED', 501, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Địa chỉ','from','x','to','y'))), @t + INTERVAL id SECOND
FROM places WHERE name_vi LIKE 'Bulk %' ORDER BY id LIMIT 200;
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at)
SELECT 501, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', id, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'bulk edit', @t + INTERVAL id SECOND
FROM places WHERE name_vi LIKE 'Bulk %' ORDER BY id LIMIT 200;
