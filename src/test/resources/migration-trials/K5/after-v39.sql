-- Block K5 migration trial: what happens on a database between V39 and the contract step (K5PlaceLogMigrationFlowTest).
-- A branch of before K5 still writes the old tables (and its log rows without history_detail), the K5 code writes
-- one log row per place, then the daily purge of the code of before (log_keep_days 30, no exception for PLACE rows)
-- deletes old place rows of activity_logs (contract/README.md, K5 row). Test fixture only (DECISIONS G8).
SET @t = '2026-12-20 09:00:00';
-- old code (a branch from before K5): history row + log row without history_detail; a dismissal pair + its log row
INSERT INTO place_history (place_id, action, actor_id, detail, created_at) VALUES
 (1003, 'EDITED', 501, JSON_OBJECT('changes', JSON_ARRAY(JSON_OBJECT('field','Địa chỉ','from','','to','Z'))), @t),
 (1003, 'CREATED', 502, JSON_OBJECT('source','OSM','via','BLOG'), @t);   -- impossible twice, only to test a copy
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_UPDATED', 'PLACE', 1003, NULL, JSON_OBJECT('changes', JSON_ARRAY()), 'old code edit', @t + INTERVAL 1 SECOND),
 (501, 'MODERATOR', 'PLACE_DUPLICATE_DISMISSED', 'PLACE', 1004, NULL, JSON_OBJECT('a',1004,'b',1005), 'old code dismiss', @t);
INSERT INTO duplicate_dismissals (place_a_id, place_b_id, dismissed_by, dismissed_at) VALUES (1004, 1005, 501, @t);
-- new code (K5): one log row per place, history_detail set, nothing in the old tables
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, history_detail, description, created_at) VALUES
 (501, 'MODERATOR', 'PLACE_CLOSED', 'PLACE', 1005, JSON_OBJECT('closed', FALSE), JSON_OBJECT('closed', TRUE, 'reports', 5), JSON_OBJECT('reports', 5), 'new code close', @t),
 (501, 'MODERATOR', 'PLACE_DUPLICATE_DISMISSED', 'PLACE', 1006, NULL, JSON_OBJECT('a',1006,'b',1007), JSON_OBJECT('otherPlaceId', 1007), 'new code dismiss', @t),
 (501, 'MODERATOR', 'PLACE_DUPLICATE_DISMISSED', 'PLACE', 1007, NULL, JSON_OBJECT('a',1006,'b',1007), JSON_OBJECT('otherPlaceId', 1006), 'new code dismiss', @t);
-- the purge of the code of before K5 (ActivityLogService.purgeOldLogs at HEAD 8773bdb) with a cutoff of 30 days
-- (2026-09-19 18:30 UTC): it deletes 1005 REMOVED and the two sides of 1014/1015 that V39 copied
DELETE FROM activity_logs WHERE created_at < '2026-09-19 18:30:00' ORDER BY id LIMIT 1000;
