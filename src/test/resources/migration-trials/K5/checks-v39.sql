-- Block K5 migration trial: run after V39 on the rows of seed-v38.sql. Every statement answers one row (name, ok) and
-- ok must be 1. Test fixture only (DECISIONS G8): it names the old tables, which V39 keeps.

-- every place_history row and both sides of each "Không trùng" pair are one row with history_detail (exam 5)
SELECT 'history and dismissal sides = rows with history_detail' AS name,
       (SELECT COUNT(*) FROM place_history) + 2 * (SELECT COUNT(*) FROM duplicate_dismissals)
       = (SELECT COUNT(*) FROM activity_logs WHERE history_detail IS NOT NULL) AS ok;
SELECT 'every history row is in activity_logs' AS name, NOT EXISTS (
       SELECT 1 FROM place_history h
       WHERE NOT EXISTS (SELECT 1 FROM activity_logs l
                         WHERE l.target_type = 'PLACE' AND l.target_id = h.place_id AND l.actor_id = h.actor_id
                           AND l.history_detail = IF(JSON_TYPE(h.detail) = 'OBJECT', h.detail, JSON_OBJECT())
                           AND l.created_at BETWEEN h.created_at - INTERVAL 2 SECOND AND h.created_at + INTERVAL 2 SECOND)) AS ok;
SELECT 'paired log rows and rebuilt rows' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE history_detail IS NOT NULL AND new_value->>'$.copiedFrom' IS NULL) = 217
       AND (SELECT COUNT(*) FROM activity_logs WHERE new_value->>'$.copiedFrom' IN ('place_history', 'duplicate_dismissals')) = 521 AS ok;
SELECT 'only place rows have history_detail' AS name,
       NOT EXISTS (SELECT 1 FROM activity_logs WHERE history_detail IS NOT NULL
                   AND (target_type <> 'PLACE' OR target_id IS NULL OR JSON_TYPE(history_detail) <> 'OBJECT'))
       AND (SELECT history_detail IS NULL FROM activity_logs WHERE action = 'SETTING_UPDATE' AND actor_id = 503) AS ok;

-- place_categories.osm_tags holds the 48 tags of category_osm_tags, "other" none (exam 5)
SELECT 'osm tags copied' AS name,
       (SELECT SUM(JSON_LENGTH(osm_tags)) FROM place_categories) = 48
       AND (SELECT COUNT(*) FROM category_osm_tags) = 48
       AND (SELECT COUNT(*) FROM place_categories WHERE osm_tags IS NOT NULL) = 14
       AND (SELECT osm_tags IS NULL FROM place_categories WHERE id = 'other')
       AND NOT EXISTS (SELECT 1 FROM category_osm_tags t JOIN place_categories c ON c.id = t.category_id
                       WHERE NOT JSON_CONTAINS(COALESCE(c.osm_tags, JSON_ARRAY()), JSON_QUOTE(t.osm_tag))) AS ok;

-- 2001: the log row written 3 s after its history row is not its twin: it keeps NULL, the event gets a rebuilt row
SELECT '3 s late log row keeps NULL, one rebuilt row' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 2001 AND action = 'PLACE_UPDATED' AND history_detail IS NULL
          AND description = 'Sửa địa điểm “Sửa chậm”') = 1
       AND (SELECT COUNT(*) FROM activity_logs WHERE target_id = 2001 AND action = 'PLACE_UPDATED'
          AND history_detail IS NOT NULL AND new_value->>'$.copiedFrom' = 'place_history') = 1 AS ok;
-- 1001: the Moderator's approval logged one second later received the history
SELECT 'pin approved by a Moderator: log row paired' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1001 AND action = 'PIN_APPROVED') = 1
       AND (SELECT history_detail->>'$.changes[0].to' FROM activity_logs WHERE target_id = 1001 AND action = 'PIN_APPROVED')
           = 'Siêu thị'
       AND (SELECT CONCAT(actor_role, '/', description) FROM activity_logs WHERE target_id = 1001 AND action = 'PIN_CREATED')
           = 'USER/Cắm ghim “Ghim duyệt tay”' AS ok;
-- 1002 / 2011: approvals by the rule are the member's own (AUTO now, TOP_RANK before)
SELECT 'auto approvals are rows of the member' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE action = 'PIN_APPROVED' AND actor_role = 'USER'
          AND history_detail->>'$.via' IN ('AUTO', 'TOP_RANK')
          AND description IN ('Ghim “Ghim tự duyệt” được duyệt tự động', 'Ghim “Top rank” được duyệt tự động')) = 2 AS ok;
-- 1003 / 2003 / 2010: CREATED texts by via (exam 6)
SELECT 'created texts by via' AS name,
       (SELECT CONCAT(action, '/', actor_role, '/', description) FROM activity_logs WHERE target_id = 1003)
           = 'PLACE_CREATED/USER/Thêm “Quán OSM” từ OpenStreetMap'
       AND (SELECT CONCAT(actor_role, '/', description) FROM activity_logs WHERE target_id = 2003)
           = 'USER/Thêm “OSM từ review” từ OpenStreetMap'
       AND (SELECT CONCAT(action, '/', actor_role IS NULL, '/', description) FROM activity_logs WHERE target_id = 2010)
           = 'PLACE_CREATED/1/Thêm địa điểm “Không via”' AS ok;
-- 1004: two edits in one second, two log rows one second apart: each log row gets its own edit
SELECT 'ambiguous twins paired in order' AS name,
       (SELECT history_detail->>'$.changes[0].to' FROM activity_logs WHERE description = 'Sửa địa điểm “Mod thêm” (1)') = 'A'
       AND (SELECT history_detail->>'$.changes[0].to' FROM activity_logs WHERE description = 'Sửa địa điểm “Mod thêm” (2)') = 'B'
       AND (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1004) = 3 AS ok;
-- 1005: the REMOVED row whose log row was purged is rebuilt; RESTORED paired
SELECT 'purged log row rebuilt' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1005 AND action = 'PLACE_REMOVED' AND actor_role = 'MODERATOR'
          AND new_value->>'$.status' = 'REMOVED' AND new_value->>'$.copiedFrom' = 'place_history'
          AND description = 'Gỡ địa điểm “Gỡ rồi khôi phục”: Không còn tồn tại') = 1
       AND (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1005) = 2 AS ok;
-- 1006: closed, reopened and both report outcomes paired; "Vẫn mở cửa" stays out of the history
SELECT 'reports handled, CLOSED_REPORTS_DISMISSED keeps NULL' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1006 AND history_detail IS NOT NULL) = 4
       AND (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1006) = 5
       AND (SELECT history_detail IS NULL FROM activity_logs WHERE target_id = 1006 AND action = 'CLOSED_REPORTS_DISMISSED')
       AND (SELECT history_detail->>'$.outcome' FROM activity_logs WHERE target_id = 1006 AND action = 'PLACE_REPORTS_DISMISSED')
           = 'DISMISSED' AS ok;
-- 1008/1009 and 2004/2005: pin merges; the receiving side is rebuilt with the moved reviews (0 without place_merges)
SELECT 'pin merges' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1008 AND action = 'PIN_MERGED' AND history_detail->>'$.into' = '1009') = 1
       AND (SELECT CONCAT(JSON_EXTRACT(new_value, '$.movedReviews'), '/', description) FROM activity_logs
            WHERE target_id = 1009 AND action = 'PIN_MERGED') = '1/“Nơi nhận ghim” nhận gộp ghim #1008'
       AND (SELECT COUNT(*) FROM activity_logs WHERE target_id IN (2004, 2005) AND action = 'PIN_MERGED'
            AND JSON_EXTRACT(new_value, '$.movedReviews') = 0) = 2 AS ok;
-- 1010/1011: the kept side is the Moderator's log row, the merged side is rebuilt
SELECT 'place merge' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 1011 AND action = 'PLACE_MERGED'
          AND history_detail->>'$.from' = '1010' AND new_value->>'$.fields.nameEn' = 'MERGED') = 1
       AND (SELECT CONCAT(new_value->>'$.status', '/', description) FROM activity_logs WHERE target_id = 1010)
           = 'MERGED/“Bản trùng” được gộp vào địa điểm #1011' AS ok;
-- 1012/1013, 1014/1015, 2001/2002: one row on each place of a pair, its other place in history_detail
SELECT 'dismissal pairs' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED') = 6
       AND (SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED'
            AND history_detail = JSON_OBJECT('otherPlaceId', CASE target_id WHEN 1012 THEN 1013 WHEN 1013 THEN 1012
                WHEN 1014 THEN 1015 WHEN 1015 THEN 1014 WHEN 2001 THEN 2002 WHEN 2002 THEN 2001 END)) = 6
       AND (SELECT description FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED' AND target_id = 1012)
           = 'Không trùng: “Cặp 1B” và “Cặp 1A”'
       AND (SELECT COUNT(*) FROM activity_logs WHERE action = 'PLACE_DUPLICATE_DISMISSED'
            AND new_value->>'$.copiedFrom' = 'duplicate_dismissals') = 4 AS ok;
-- 1016 (NULL detail) and 2002 (a JSON array) become {}
SELECT 'detail that is not an object becomes an empty object' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id IN (1016, 2002) AND action = 'PLACE_RESTORED'
          AND history_detail = JSON_OBJECT()) = 2 AS ok;
-- 2008: two Moderators in the same second, each log row gets that Moderator's edit
SELECT 'twins paired by actor' AS name,
       (SELECT history_detail->>'$.changes[0].to' FROM activity_logs WHERE description = 'Sửa (mod 2)') = '3'
       AND (SELECT history_detail->>'$.changes[0].to' FROM activity_logs WHERE description = 'Sửa (mod 1)') = '2' AS ok;
-- 2009: a log row of before V27 (actor_role NULL) is paired too
SELECT 'role NULL log row paired' AS name,
       (SELECT COUNT(*) FROM activity_logs WHERE target_id = 2009) = 1
       AND (SELECT history_detail IS NOT NULL AND actor_role IS NULL FROM activity_logs WHERE target_id = 2009) AS ok;
-- 2012: descriptions are cut to 1000 characters
SELECT 'long description cut' AS name,
       (SELECT CHAR_LENGTH(description) FROM activity_logs WHERE target_id = 2012 AND action = 'PLACE_REMOVED') = 1000 AS ok;
