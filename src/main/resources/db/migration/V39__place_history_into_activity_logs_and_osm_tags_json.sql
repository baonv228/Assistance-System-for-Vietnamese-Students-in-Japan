-- K5 of the database refactor (docs/database/rut-gon-50-bang/README.md, sections 4.6 and 4.13), expand step.
-- 1. place_categories.osm_tags (JSON list of OpenStreetMap tags, "shop=convenience") takes over category_osm_tags.
-- 2. activity_logs takes over place_history, place_merges and duplicate_dismissals: a place event is one log row with
--    target PLACE; history_detail (the old place_history.detail) marks the rows shown in the place's "Lịch sử" tab.
--    Rows with target PLACE are never purged (ActivityLogService.purgeOldLogs).
-- The four old tables stay until docs/database/rut-gon-50-bang/contract/K5.sql, which copies once more what code of
-- before K5 wrote meanwhile and then drops them. Needs MySQL 8.0.17+ (JSON_SCHEMA_VALID).
-- Code of before K5 still purges PLACE rows (log_keep_days) while it runs against this database; see spec 7.1-1b:
-- deploy the K5 code with this migration, and run the contract's guard (read only) daily until the contract step.

-- Stops before any change when a stored tag would break ck_pcat_osm_tags (error 1242): MySQL DDL is not
-- transactional, so a failure after the first ALTER would leave the migration half applied.
SELECT IF((SELECT COUNT(*) FROM category_osm_tags
           WHERE NOT REGEXP_LIKE(osm_tag, '^[a-z0-9_:]+=[a-z0-9_:.-]+$', 'c')
              OR CHAR_LENGTH(osm_tag) NOT BETWEEN 3 AND 80) > 0,
          (SELECT 1 UNION ALL SELECT 2), 'K5 tags ok') AS k5_tags;

-- ---------------------------------------------------------------- 1. place_categories.osm_tags
ALTER TABLE place_categories
    ADD COLUMN osm_tags JSON NULL AFTER sort_order,
    ADD CONSTRAINT ck_pcat_osm_tags CHECK (osm_tags IS NULL OR JSON_SCHEMA_VALID('{
        "type": "array", "uniqueItems": true,
        "items": {"type": "string", "minLength": 3, "maxLength": 80, "pattern": "^[a-z0-9_:]+=[a-z0-9_:.-]+$"}
    }', osm_tags));

-- category_osm_tags.osm_tag is its primary key, so each tag is in one list once. A category without tags keeps NULL
-- ("other", "Địa điểm khác").
UPDATE place_categories c
SET c.osm_tags = (SELECT JSON_ARRAYAGG(t.osm_tag) FROM category_osm_tags t WHERE t.category_id = c.id);

-- ---------------------------------------------------------------- 2. activity_logs.history_detail
-- "<=>" because a CHECK accepts UNKNOWN: with "=", a row with target_type NULL would pass.
ALTER TABLE activity_logs
    ADD COLUMN history_detail JSON NULL AFTER new_value,
    ADD KEY idx_logs_action (action, created_at),
    ADD CONSTRAINT ck_log_history CHECK (history_detail IS NULL
        OR (target_type <=> 'PLACE' AND target_id IS NOT NULL AND JSON_TYPE(history_detail) = 'OBJECT'));

-- ---------------------------------------------------------------- copy of place_history and duplicate_dismissals
-- Idempotent: an event already in activity_logs with the same place, code, actor, history_detail and time (within
-- 2 seconds) is not copied again, so contract/K5.sql runs this block once more to catch rows that code of before
-- K5 wrote after this migration.
-- Staging tables are ordinary tables (not TEMPORARY, not CREATE ... SELECT), so the script also runs on a server
-- with enforce_gtid_consistency; both are dropped at the end of the block.

DROP TABLE IF EXISTS k5_place_events;
DROP TABLE IF EXISTS k5_twins;

CREATE TABLE k5_place_events (
    seq            BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    src            VARCHAR(25)   NOT NULL,             -- 'place_history' | 'duplicate_dismissals'
    src_id         BIGINT        NOT NULL,             -- place_history.id | duplicate_dismissals.place_a_id
    place_id       BIGINT        NOT NULL,
    actor_id       BIGINT        NOT NULL,
    actor_role     VARCHAR(30)   NULL,
    code           VARCHAR(50)   NOT NULL,             -- activity_logs.action of the event
    history_detail JSON          NOT NULL,
    old_value      JSON          NULL,
    new_value      JSON          NULL,
    description    VARCHAR(1000) NULL,
    created_at     DATETIME      NOT NULL,
    KEY k5_pe_match (place_id, code, actor_id, created_at)
);

CREATE TABLE k5_twins (
    seq    BIGINT NOT NULL PRIMARY KEY,
    log_id BIGINT NOT NULL UNIQUE
);

-- 1) every place_history row = one event of its place. Detail that is not a JSON object (never written by the code)
--    becomes {}. Codes, values and texts as the code of K5 writes them (spec section 3).
INSERT INTO k5_place_events (src, src_id, place_id, actor_id, actor_role, code, history_detail, old_value, new_value,
                             description, created_at)
SELECT 'place_history', v.id, v.place_id, v.actor_id,
       CASE
           WHEN v.action = 'CREATED' AND v.via = 'MODERATOR' THEN 'MODERATOR'
           WHEN v.action = 'CREATED' AND v.via IN ('PIN', 'BLOG', 'REVIEW') THEN 'USER'
           WHEN v.action = 'CREATED' THEN NULL
           WHEN v.action = 'APPROVED' AND v.via IN ('AUTO', 'TOP_RANK') THEN 'USER'
           ELSE 'MODERATOR'
       END,
       CASE v.action
           WHEN 'CREATED'         THEN IF(v.via = 'PIN', 'PIN_CREATED', 'PLACE_CREATED')
           WHEN 'APPROVED'        THEN 'PIN_APPROVED'
           WHEN 'REJECTED'        THEN 'PIN_REJECTED'
           WHEN 'EDITED'          THEN 'PLACE_UPDATED'
           WHEN 'CLOSED'          THEN 'PLACE_CLOSED'
           WHEN 'REOPENED'        THEN 'PLACE_REOPENED'
           WHEN 'REMOVED'         THEN 'PLACE_REMOVED'
           WHEN 'RESTORED'        THEN 'PLACE_RESTORED'
           WHEN 'REPORTS_HANDLED' THEN IF(v.outcome = 'FIXED', 'PLACE_REPORTS_RESOLVED', 'PLACE_REPORTS_DISMISSED')
           WHEN 'MERGED'          THEN IF(v.pin, 'PIN_MERGED', 'PLACE_MERGED')
       END,
       v.d,
       CASE
           WHEN v.action IN ('APPROVED', 'REJECTED') THEN JSON_OBJECT('status', 'PENDING')
           WHEN v.action = 'CLOSED'                  THEN JSON_OBJECT('closed', FALSE)
           WHEN v.action = 'REOPENED'                THEN JSON_OBJECT('closed', TRUE)
           WHEN v.action = 'REMOVED'                 THEN JSON_OBJECT('status', 'ACTIVE')
           WHEN v.action = 'RESTORED'                THEN JSON_OBJECT('status', 'REMOVED')
           WHEN v.action = 'REPORTS_HANDLED'         THEN JSON_OBJECT('reports', JSON_EXTRACT(v.d, '$.reports'))
           WHEN v.action = 'MERGED' AND v.pin AND v.into_id IS NOT NULL THEN JSON_OBJECT('status', 'PENDING')
           WHEN v.action = 'MERGED' AND NOT v.pin AND v.from_id IS NOT NULL THEN JSON_OBJECT('merged', v.from_id)
           WHEN v.action = 'MERGED' AND NOT v.pin AND v.into_id IS NOT NULL THEN JSON_OBJECT('status', 'ACTIVE')
           ELSE NULL
       END,
       JSON_MERGE_PATCH(
           CASE
               WHEN v.action = 'APPROVED' THEN JSON_OBJECT('status', 'ACTIVE')
               WHEN v.action = 'REJECTED' THEN JSON_OBJECT('status', 'REJECTED')
               WHEN v.action = 'CLOSED'   THEN JSON_OBJECT('closed', TRUE)
               WHEN v.action = 'REOPENED' THEN JSON_OBJECT('closed', FALSE)
               WHEN v.action = 'REMOVED'  THEN JSON_OBJECT('status', 'REMOVED')
               WHEN v.action = 'RESTORED' THEN JSON_OBJECT('status', 'ACTIVE')
               WHEN v.action = 'MERGED' AND v.into_id IS NOT NULL
                   THEN JSON_OBJECT('status', 'MERGED', 'movedReviews', COALESCE(pm.moved_reviews, 0))
               WHEN v.action = 'MERGED' AND v.pin
                   THEN JSON_OBJECT('movedReviews', COALESCE(pm.moved_reviews, 0))
               WHEN v.action = 'MERGED'
                   THEN JSON_OBJECT('kept', v.place_id, 'fields', COALESCE(pm.field_choices, JSON_OBJECT()))
               ELSE JSON_OBJECT()
           END,
           IF(v.action = 'REPORTS_HANDLED', JSON_OBJECT(), v.d),
           JSON_OBJECT('copiedFrom', 'place_history')),
       LEFT(CASE v.action
           WHEN 'CREATED' THEN CASE v.via
               WHEN 'PIN'       THEN CONCAT('Cắm ghim “', v.name, '”')
               WHEN 'MODERATOR' THEN CONCAT('Thêm địa điểm “', v.name, '”')
               WHEN 'BLOG'      THEN CONCAT('Thêm “', v.name, '” từ OpenStreetMap')
               WHEN 'REVIEW'    THEN CONCAT('Thêm “', v.name, '” từ OpenStreetMap')
               ELSE CONCAT('Thêm địa điểm “', v.name, '”') END
           WHEN 'APPROVED' THEN IF(v.via IN ('AUTO', 'TOP_RANK'),
               CONCAT('Ghim “', v.name, '” được duyệt tự động'), CONCAT('Duyệt ghim “', v.name, '”'))
           WHEN 'REJECTED' THEN CONCAT('Từ chối ghim “', v.name, '”: ', COALESCE(v.d->>'$.reason', ''))
           WHEN 'EDITED'   THEN CONCAT('Sửa địa điểm “', v.name, '”')
           WHEN 'CLOSED'   THEN CONCAT('Gắn nhãn đã đóng cửa “', v.name, '”')
           WHEN 'REOPENED' THEN CONCAT('Gỡ nhãn đóng cửa “', v.name, '”')
           WHEN 'REMOVED'  THEN CONCAT('Gỡ địa điểm “', v.name, '”: ', COALESCE(v.d->>'$.reason', ''))
           WHEN 'RESTORED' THEN CONCAT('Khôi phục địa điểm “', v.name, '”')
           WHEN 'REPORTS_HANDLED' THEN CONCAT(IF(v.outcome = 'FIXED', 'Đã xử lý ', 'Bỏ qua '),
               COALESCE(v.d->>'$.reports', '0'), ' báo cáo sai thông tin của “', v.name, '”')
           WHEN 'MERGED' THEN CASE
               WHEN v.pin AND v.into_id IS NOT NULL THEN CONCAT('Gộp ghim “', v.name, '” vào địa điểm #', v.into_id)
               WHEN v.pin THEN CONCAT('“', v.name, '” nhận gộp ghim #', COALESCE(v.from_id, 0))
               WHEN v.into_id IS NOT NULL THEN CONCAT('“', v.name, '” được gộp vào địa điểm #', v.into_id)
               ELSE CONCAT('Gộp địa điểm #', COALESCE(v.from_id, 0), ' vào “', v.name, '”') END
       END, 1000),
       v.created_at
FROM (SELECT h.id, h.place_id, h.actor_id, h.action, h.created_at,
             IF(JSON_TYPE(h.detail) = 'OBJECT', h.detail, JSON_OBJECT()) AS d,
             JSON_UNQUOTE(JSON_EXTRACT(h.detail, '$.via')) AS via,
             JSON_UNQUOTE(JSON_EXTRACT(h.detail, '$.outcome')) AS outcome,
             COALESCE(JSON_EXTRACT(h.detail, '$.pin') = CAST('true' AS JSON), FALSE) AS pin,
             CAST(JSON_UNQUOTE(JSON_EXTRACT(h.detail, '$.into')) AS UNSIGNED) AS into_id,
             CAST(JSON_UNQUOTE(JSON_EXTRACT(h.detail, '$.from')) AS UNSIGNED) AS from_id,
             COALESCE(p.name_vi, CONCAT('#', h.place_id)) AS name
      FROM place_history h
      LEFT JOIN places p ON p.id = h.place_id) v
LEFT JOIN place_merges pm
       ON v.action = 'MERGED'
      AND pm.merged_place_id = IF(v.into_id IS NOT NULL, v.place_id, v.from_id)
ORDER BY v.created_at, v.id;

-- 2) every duplicate_dismissals pair = one event on each of its two places (history_detail {otherPlaceId}).
INSERT INTO k5_place_events (src, src_id, place_id, actor_id, actor_role, code, history_detail, old_value, new_value,
                             description, created_at)
SELECT 'duplicate_dismissals', d.place_a_id, IF(s.side = 'A', d.place_a_id, d.place_b_id), d.dismissed_by, 'MODERATOR',
       'PLACE_DUPLICATE_DISMISSED',
       JSON_OBJECT('otherPlaceId', IF(s.side = 'A', d.place_b_id, d.place_a_id)),
       NULL,
       JSON_OBJECT('a', d.place_a_id, 'b', d.place_b_id, 'copiedFrom', 'duplicate_dismissals'),
       LEFT(CONCAT('Không trùng: “', COALESCE(pa.name_vi, CONCAT('#', d.place_a_id)), '” và “',
                   COALESCE(pb.name_vi, CONCAT('#', d.place_b_id)), '”'), 1000),
       d.dismissed_at
FROM duplicate_dismissals d
CROSS JOIN (SELECT 'A' AS side UNION ALL SELECT 'B') s
LEFT JOIN places pa ON pa.id = d.place_a_id
LEFT JOIN places pb ON pb.id = d.place_b_id
ORDER BY d.dismissed_at, d.place_a_id, d.place_b_id, s.side;

-- 3) already in activity_logs (an earlier run of this block, or written by the code of K5): not copied again.
DELETE s FROM k5_place_events s
WHERE EXISTS (SELECT 1 FROM activity_logs l
              WHERE l.target_type = 'PLACE' AND l.target_id = s.place_id AND l.action = s.code
                AND l.actor_id = s.actor_id AND l.history_detail = s.history_detail
                AND l.created_at BETWEEN s.created_at - INTERVAL 2 SECOND AND s.created_at + INTERVAL 2 SECOND);

-- 4) twins: before K5 each Moderator action wrote a place_history row AND an activity_logs row (same place, actor,
--    code, time within 2 s; JPA rounds to the second). The log row receives history_detail instead of a second row.
--    Pairs are mutual best matches (smallest time gap, then lowest id), in two rounds; whatever is still unmatched
--    (a log row purged by log_keep_days, a member action, the second place of a merge or dismissal) is inserted.
INSERT INTO k5_twins (seq, log_id)
SELECT c.seq, c.log_id
FROM (SELECT s.seq, l.id AS log_id,
             ROW_NUMBER() OVER (PARTITION BY s.seq ORDER BY ABS(TIMESTAMPDIFF(SECOND, s.created_at, l.created_at)), l.id) AS rs,
             ROW_NUMBER() OVER (PARTITION BY l.id ORDER BY ABS(TIMESTAMPDIFF(SECOND, s.created_at, l.created_at)), s.seq) AS rl
      FROM k5_place_events s
      JOIN activity_logs l
        ON l.target_type = 'PLACE' AND l.target_id = s.place_id AND l.action = s.code AND l.actor_id = s.actor_id
       AND l.history_detail IS NULL
       AND l.created_at BETWEEN s.created_at - INTERVAL 2 SECOND AND s.created_at + INTERVAL 2 SECOND) c
WHERE c.rs = 1 AND c.rl = 1;

INSERT INTO k5_twins (seq, log_id)
SELECT c.seq, c.log_id
FROM (SELECT s.seq, l.id AS log_id,
             ROW_NUMBER() OVER (PARTITION BY s.seq ORDER BY ABS(TIMESTAMPDIFF(SECOND, s.created_at, l.created_at)), l.id) AS rs,
             ROW_NUMBER() OVER (PARTITION BY l.id ORDER BY ABS(TIMESTAMPDIFF(SECOND, s.created_at, l.created_at)), s.seq) AS rl
      FROM k5_place_events s
      JOIN activity_logs l
        ON l.target_type = 'PLACE' AND l.target_id = s.place_id AND l.action = s.code AND l.actor_id = s.actor_id
       AND l.history_detail IS NULL
       AND l.created_at BETWEEN s.created_at - INTERVAL 2 SECOND AND s.created_at + INTERVAL 2 SECOND
      WHERE s.seq NOT IN (SELECT seq FROM k5_twins)
        AND l.id NOT IN (SELECT log_id FROM k5_twins)) c
WHERE c.rs = 1 AND c.rl = 1;

UPDATE activity_logs l
JOIN k5_twins t ON t.log_id = l.id
JOIN k5_place_events s ON s.seq = t.seq
SET l.history_detail = s.history_detail;

-- 5) the rest becomes new rows, oldest first (ids follow the original order, as the history tab sorts by
--    created_at DESC, id DESC).
INSERT INTO activity_logs (actor_id, actor_role, action, target_type, target_id, old_value, new_value, history_detail,
                           description, created_at)
SELECT s.actor_id, s.actor_role, s.code, 'PLACE', s.place_id, s.old_value, s.new_value, s.history_detail,
       s.description, s.created_at
FROM k5_place_events s
WHERE NOT EXISTS (SELECT 1 FROM k5_twins t WHERE t.seq = s.seq)
ORDER BY s.created_at, s.seq;

DROP TABLE k5_twins;
DROP TABLE k5_place_events;
