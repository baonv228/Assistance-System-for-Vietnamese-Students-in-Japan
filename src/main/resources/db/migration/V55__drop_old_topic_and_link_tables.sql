-- V55: database slimming, last step of block K7 (V41): the five small lists live in catalog_items, the links of posts
-- and phrases in content_links, faq_entries.topic_id / guide_items.topic_id replace topic_code.
-- Applied with every older instance stopped and after a backup (contract/README.md: what to check first).
--
-- Runs before V56 (section 3 cleans user_interest_topics, which V56 drops) and within log_keep_days (90 by default) of
-- the K7 deploy: section 2 uses the activity log as evidence of what the code before K7 wrote after V41.
-- Section 1 only reads: a person reads its lists on a copy of the database before this script runs there, and settles
-- every row with section_2 = 0 that is a change of older code. A row of 1a with name_taken = 1 and
-- deleted_by_new_code = 0 must be renamed first (UPDATE blog_topics SET name = CONCAT(name, ' (2)') WHERE id = <id>):
-- section 2 cannot copy it and stops with error 1062 on uq_catalog_blog_topic_name before it writes anything.
--
-- What section 2 takes over by itself, and the evidence it uses:
--   - blog topics older code added (1a): copied with their ids unless the K7 code deleted them since (its
--     BLOG_TOPIC_DELETED row in the activity log);
--   - posts and questions older code wrote after V41 (1d, 1e): their topic and place links;
--   - learning topics older code added or renamed after V41 (1c): the newest activity-log row about the code since
--     V41 is a CREATED or UPDATED that holds the old table's values;
--   - phrase topics older code wrote after V41 (1e): the newest PHRASE_CREATED / PHRASE_UPDATED row of the phrase since
--     V41 holds the old table's topics, or the phrase was created after V41 and has no link in content_links;
--   - FAQ and guide topics (1f): a topic_code that names another topic than topic_id is older code's (the K7 code wrote
--     the code of topic_id into it).
-- Lost unless settled by hand: blog topics renamed, hidden, reordered or deleted by older code (1b); links of posts that
-- existed at V41 and that older code edited (1d, 1e); learning topics older code deleted (1c); guide topics older code
-- cleared (1f).
-- "Since V41" = from V41's flyway_schema_history row minus its run time, in UTC; without that row the script stops
-- (error 3141). Check 1g stops it with error 1242 before anything is written when an id older code gave a blog topic
-- reached the ids V41 reserved for the other lists. Running section 2 again changes nothing.

SET time_zone = '+00:00';
SET @v41 := (SELECT installed_on - INTERVAL (execution_time DIV 1000 + 1) SECOND FROM flyway_schema_history
             WHERE script LIKE 'V41\_\_%' AND success = 1 ORDER BY installed_rank LIMIT 1);
-- Stops the script (error 3141, invalid JSON) when V41 has no history row: restore the row of V41 first.
DO JSON_EXTRACT(IF(@v41 IS NULL, 'no V41 history row', '[]'), '$');

-- ------------------------------------------------------------------- 1. checks (read only; read on a copy first)

-- 1a. blog topics only the old table holds: added by older code after V41 (copied by section 2 with their ids), or
-- deleted by the new code since (the activity log holds its BLOG_TOPIC_DELETED row; older code never logs that for a
-- topic still in blog_topics; section 2 leaves them out). name_taken = 1: a blog topic of the catalogue already holds
-- that name as uq_catalog_blog_topic_name compares names (accents and case ignored, a trailing space counts), because
-- the K7 code added or renamed one meanwhile while older code checked its own table only. Section 2 cannot copy such
-- a row: with deleted_by_new_code = 0 it is resolved first
SELECT b.id, b.name,
       EXISTS (SELECT 1 FROM activity_logs l WHERE l.action = 'BLOG_TOPIC_DELETED' AND l.target_type = 'BLOG_TOPIC'
                 AND l.target_id = b.id) AS deleted_by_new_code,
       EXISTS (SELECT 1 FROM catalog_items c WHERE c.scope = 'BLOG_TOPIC' AND c.blog_topic_name = b.name) AS name_taken
FROM blog_topics b
WHERE NOT EXISTS (SELECT 1 FROM catalog_items c WHERE c.id = b.id AND c.scope = 'BLOG_TOPIC')
ORDER BY b.id;
-- 1b. blog topics renamed, hidden, reordered or deleted on one side only (decide by hand; section 2 changes nothing)
SELECT c.id, c.name AS catalog_name, b.name AS old_name, c.is_active, b.is_active AS old_active,
       c.sort_order, b.sort_order AS old_sort
FROM catalog_items c LEFT JOIN blog_topics b ON b.id = c.id
WHERE c.scope = 'BLOG_TOPIC' AND c.id < (SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC')
  AND (b.id IS NULL OR NOT (b.name <=> c.name AND b.is_active <=> c.is_active AND b.sort_order <=> c.sort_order));
-- 1c. learning topics that differ between the two lists (names compared as written), with the newest activity-log row
-- about the code since V41. section_2 = 1: older code added the topic (only the old table holds it, the newest row is
-- a CREATED or UPDATED: the K7 code cannot touch a topic the catalogue lacks, and its delete leaves a DELETED) or
-- renamed it last (the newest row holds the old table's name and icon); section 2 copies it. Otherwise the K7 code
-- changed it last (the old row is simply stale), or older code deleted it (catalogue only, newest row DELETED).
SELECT d.code, d.old_name, d.catalog_name, IFNULL(l.action, '-') AS newest_log_since_v41,
       IFNULL(l.action IN ('LEARNING_TOPIC_CREATED', 'LEARNING_TOPIC_UPDATED') AND d.old_name IS NOT NULL
              AND (d.catalog_name IS NULL OR (BINARY (l.new_value ->> '$.name') = BINARY d.old_name
                                              AND BINARY (l.new_value ->> '$.icon') = BINARY d.old_icon)), 0) AS section_2
FROM (SELECT o.id AS code, o.name AS old_name, o.icon AS old_icon, c.name AS catalog_name
      FROM learning_topics o LEFT JOIN catalog_items c ON c.scope = 'LEARNING_TOPIC' AND c.code = o.id
      WHERE c.id IS NULL OR NOT (BINARY c.name = BINARY o.name AND BINARY c.icon = BINARY o.icon)
      UNION ALL
      SELECT c.code, NULL, NULL, c.name FROM catalog_items c
      WHERE c.scope = 'LEARNING_TOPIC' AND NOT EXISTS (SELECT 1 FROM learning_topics o WHERE o.id = c.code)) d
LEFT JOIN activity_logs l ON l.id = (
    SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'LEARNING_TOPIC' AND x.created_at >= @v41
      AND COALESCE(x.new_value ->> '$.id', x.old_value ->> '$.id') = d.code)
ORDER BY d.code;
-- 1d. topic links only the old table holds: a post or question older code wrote after V41 (it has no topic in
-- content_links; section 2 copies its links, but only to a topic in the catalogue once the topics of 1a are copied:
-- topic_in_catalog), one older code edited, or one the new code edited since (the old row is simply stale)
SELECT o.blog_id, o.topic_id,
       NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id IS NOT NULL) AS copied_by_section_2,
       EXISTS (SELECT 1 FROM catalog_items c WHERE c.id = o.topic_id AND c.scope = 'BLOG_TOPIC')
       OR NOT EXISTS (SELECT 1 FROM activity_logs l WHERE l.action = 'BLOG_TOPIC_DELETED' AND l.target_type = 'BLOG_TOPIC'
                        AND l.target_id = o.topic_id) AS topic_in_catalog
FROM blog_topic_links o
WHERE NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id = o.topic_id);
-- 1e. the same for post places, and the phrases whose topics differ between the two link tables (codes compared with
-- case ignored, as the old foreign key did). section_2 = 1: section 2 makes the phrase's links the old table's (a
-- topic the catalogue lacks left out), because the newest PHRASE_CREATED / PHRASE_UPDATED row of the phrase since V41
-- holds the old table's topics (older code wrote them last) or the phrase was created after V41 and has no link in
-- content_links. Otherwise the K7 code wrote them last, or older code's change is not decidable (no log row since V41)
SELECT o.blog_id, o.place_id,
       NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id IS NOT NULL) AS copied_by_section_2
FROM blog_place_links o
WHERE NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.place_id = o.place_id);
SELECT d.phrase_id, NULLIF(d.old_topics, '') AS old_topics, NULLIF(d.new_topics, '') AS new_topics,
       EXISTS (SELECT 1 FROM activity_logs l
               WHERE l.id = (SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'PHRASE'
                               AND x.target_id = d.phrase_id AND x.action IN ('PHRASE_CREATED', 'PHRASE_UPDATED')
                               AND x.created_at >= @v41)
                 AND JSON_LENGTH(l.new_value, '$.topicIds')
                     = (SELECT COUNT(*) FROM phrase_topic_links o WHERE o.phrase_id = d.phrase_id)
                 AND NOT EXISTS (SELECT 1 FROM phrase_topic_links o WHERE o.phrase_id = d.phrase_id
                                   AND NOT JSON_CONTAINS(CAST(LOWER(l.new_value ->> '$.topicIds') AS JSON),
                                                         JSON_QUOTE(LOWER(o.topic_id)))))
       OR (d.created_at >= @v41 AND d.new_topics = '') AS section_2
FROM (SELECT p.id AS phrase_id, p.created_at,
             COALESCE((SELECT GROUP_CONCAT(DISTINCT LOWER(o.topic_id) ORDER BY LOWER(o.topic_id))
                       FROM phrase_topic_links o WHERE o.phrase_id = p.id), '') AS old_topics,
             COALESCE((SELECT GROUP_CONCAT(DISTINCT LOWER(c.code) ORDER BY LOWER(c.code))
                       FROM content_links n JOIN catalog_items c ON c.id = n.topic_id WHERE n.phrase_id = p.id), '')
               AS new_topics
      FROM phrases p) d
WHERE d.old_topics <> d.new_topics
ORDER BY d.phrase_id;
-- 1f. FAQ entries and guides whose topic_code names another topic than topic_id. A topic_code that is there was
-- written by older code (topic_id empty: a new row; else an edit), since the K7 code writes the code of topic_id:
-- section 2 takes it (section_2 = 1). A guide with topic_id and no topic_code is listed only: older code cleared its
-- topic, or the row was written without the old column (raw SQL, tests)
SELECT f.id, f.topic_code, c.code, f.topic_code IS NOT NULL AS section_2
FROM faq_entries f LEFT JOIN catalog_items c ON c.id = f.topic_id
WHERE NOT f.topic_code <=> c.code
ORDER BY f.id;
SELECT g.id, g.topic_code, c.code, g.topic_code IS NOT NULL AS section_2
FROM guide_items g LEFT JOIN catalog_items c ON c.id = g.topic_id
WHERE NOT g.topic_code <=> c.code
ORDER BY g.id;
-- 1g. guard: blog topic ids older code gave at or above the first id V41 reserved for the other lists (blog_topics'
-- AUTO_INCREMENT passed the reserve), which another list or a blog topic the K7 code added may already use: must be
-- none, else the script stops here
SELECT IF(EXISTS (SELECT 1 FROM blog_topics b
                  WHERE b.id >= (SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC')),
          (SELECT 1 UNION ALL SELECT 2), 'K7 blog topic ids free') AS k7_guard;

-- ------------------------------------------------------------------- 2. catch up with writes of the code of before

-- Blog topics older code added
INSERT INTO catalog_items (id, scope, code, name, icon, sort_order, is_active, is_other)
SELECT b.id, 'BLOG_TOPIC', NULL, b.name, NULL, b.sort_order, b.is_active, b.is_other
FROM blog_topics b
WHERE NOT EXISTS (SELECT 1 FROM catalog_items c WHERE c.id = b.id AND c.scope = 'BLOG_TOPIC')
  AND NOT EXISTS (SELECT 1 FROM activity_logs l WHERE l.action = 'BLOG_TOPIC_DELETED' AND l.target_type = 'BLOG_TOPIC'
                    AND l.target_id = b.id)
ORDER BY b.id;

-- A post or question without any topic in content_links was written by older code after V41 (or holds no topic at
-- all): its place links and its topic links are copied, places first (the topic copy is what marks the post as done).
-- A place link V41 already copied is skipped; a topic the new code deleted meanwhile is skipped (1d lists it). Links
-- of posts that older code edited are only listed (1d/1e).
INSERT INTO content_links (blog_id, place_id)
SELECT o.blog_id, o.place_id FROM blog_place_links o
WHERE NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.place_id = o.place_id)
ORDER BY o.blog_id, o.place_id;
INSERT INTO content_links (blog_id, topic_id)
SELECT o.blog_id, o.topic_id FROM blog_topic_links o
JOIN catalog_items c ON c.id = o.topic_id AND c.scope = 'BLOG_TOPIC'
WHERE NOT EXISTS (SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id IS NOT NULL)
ORDER BY o.blog_id, o.topic_id;

-- Learning topics older code added after V41 (1c, section_2 = 1, only in the old table), then those it renamed last
INSERT INTO catalog_items (scope, code, name, icon, sort_order, is_active, is_other)
SELECT 'LEARNING_TOPIC', o.id, o.name, o.icon, 0, TRUE, FALSE
FROM learning_topics o
JOIN activity_logs l ON l.id = (
    SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'LEARNING_TOPIC' AND x.created_at >= @v41
      AND COALESCE(x.new_value ->> '$.id', x.old_value ->> '$.id') = o.id)
WHERE l.action IN ('LEARNING_TOPIC_CREATED', 'LEARNING_TOPIC_UPDATED')
  AND NOT EXISTS (SELECT 1 FROM catalog_items c WHERE c.scope = 'LEARNING_TOPIC' AND c.code = o.id)
ORDER BY o.id;
UPDATE catalog_items c
JOIN learning_topics o ON c.scope = 'LEARNING_TOPIC' AND c.code = o.id
JOIN activity_logs l ON l.id = (
    SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'LEARNING_TOPIC' AND x.created_at >= @v41
      AND COALESCE(x.new_value ->> '$.id', x.old_value ->> '$.id') = o.id)
SET c.name = o.name, c.icon = o.icon
WHERE NOT (BINARY c.name = BINARY o.name AND BINARY c.icon = BINARY o.icon)
  AND l.action IN ('LEARNING_TOPIC_CREATED', 'LEARNING_TOPIC_UPDATED')
  AND BINARY (l.new_value ->> '$.name') = BINARY o.name AND BINARY (l.new_value ->> '$.icon') = BINARY o.icon;

-- Phrase topics older code wrote last (1e, section_2 = 1): the links the old table no longer holds go, then the old
-- table's links come in (also those of a phrase created after V41 without any link in content_links)
DELETE n FROM content_links n
JOIN catalog_items c ON c.id = n.topic_id
WHERE n.phrase_id IN (
        SELECT l.target_id FROM activity_logs l
        WHERE l.id IN (SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'PHRASE' AND x.created_at >= @v41
                         AND x.action IN ('PHRASE_CREATED', 'PHRASE_UPDATED') GROUP BY x.target_id)
          AND JSON_LENGTH(l.new_value, '$.topicIds')
              = (SELECT COUNT(*) FROM phrase_topic_links o WHERE o.phrase_id = l.target_id)
          AND NOT EXISTS (SELECT 1 FROM phrase_topic_links o WHERE o.phrase_id = l.target_id
                            AND NOT JSON_CONTAINS(CAST(LOWER(l.new_value ->> '$.topicIds') AS JSON),
                                                  JSON_QUOTE(LOWER(o.topic_id)))))
  AND NOT EXISTS (SELECT 1 FROM phrase_topic_links o WHERE o.phrase_id = n.phrase_id AND o.topic_id = c.code);
INSERT INTO content_links (phrase_id, topic_id)
SELECT o.phrase_id, c.id FROM phrase_topic_links o
JOIN phrases p ON p.id = o.phrase_id
JOIN catalog_items c ON c.scope = 'LEARNING_TOPIC' AND c.code = o.topic_id
WHERE (o.phrase_id IN (
        SELECT l.target_id FROM activity_logs l
        WHERE l.id IN (SELECT MAX(x.id) FROM activity_logs x WHERE x.target_type = 'PHRASE' AND x.created_at >= @v41
                         AND x.action IN ('PHRASE_CREATED', 'PHRASE_UPDATED') GROUP BY x.target_id)
          AND JSON_LENGTH(l.new_value, '$.topicIds')
              = (SELECT COUNT(*) FROM phrase_topic_links ol WHERE ol.phrase_id = l.target_id)
          AND NOT EXISTS (SELECT 1 FROM phrase_topic_links ol WHERE ol.phrase_id = l.target_id
                            AND NOT JSON_CONTAINS(CAST(LOWER(l.new_value ->> '$.topicIds') AS JSON),
                                                  JSON_QUOTE(LOWER(ol.topic_id)))))
       OR (p.created_at >= @v41 AND NOT EXISTS (SELECT 1 FROM content_links n WHERE n.phrase_id = o.phrase_id)))
  AND NOT EXISTS (SELECT 1 FROM content_links n WHERE n.phrase_id = o.phrase_id AND n.topic_id = c.id)
ORDER BY o.phrase_id, c.id;

-- FAQ entries and guides: a topic_code naming another topic than topic_id is older code's (1f, section_2 = 1). A guide
-- with topic_id and no topic_code keeps its topic (1f lists it). updated_at = updated_at keeps the time older code
-- saved the row (the column is ON UPDATE CURRENT_TIMESTAMP; the FAQ pages show and sort by it), as V41 does.
UPDATE faq_entries f JOIN catalog_items c ON c.scope = 'FAQ_TOPIC' AND c.code = f.topic_code
SET f.topic_id = c.id, f.updated_at = f.updated_at WHERE NOT f.topic_id <=> c.id;
UPDATE guide_items g JOIN catalog_items c ON c.scope = 'GUIDE_TOPIC' AND c.code = g.topic_code
SET g.topic_id = c.id, g.updated_at = g.updated_at WHERE NOT g.topic_id <=> c.id;

-- ------------------------------------------------------------------- 3. drop the old tables and columns

ALTER TABLE faq_entries
    DROP FOREIGN KEY fk_faq_topic,
    DROP INDEX idx_faq_public_topic,
    DROP INDEX fk_faq_topic,
    DROP COLUMN topic_code,
    MODIFY topic_id BIGINT NOT NULL;

ALTER TABLE guide_items
    DROP FOREIGN KEY fk_guide_topic,
    DROP FOREIGN KEY fk_gitem_stage,
    DROP INDEX idx_guide_topic_status,
    DROP COLUMN topic_code;

-- "Chủ đề quan tâm": rows naming no blog topic of the catalogue (a topic older code deleted, or one the K7 code
-- deleted that older code still offered) go, then the key comes back
-- with its cascade, now on catalog_items
DELETE uit FROM user_interest_topics uit
LEFT JOIN catalog_items c ON c.id = uit.topic_id AND c.scope = 'BLOG_TOPIC'
WHERE c.id IS NULL;
ALTER TABLE user_interest_topics
    ADD CONSTRAINT fk_uit_topic FOREIGN KEY (topic_id) REFERENCES catalog_items (id) ON DELETE CASCADE;

DROP TABLE blog_topic_links, blog_place_links, phrase_topic_links;
DROP TABLE blog_topics, learning_topics, faq_topics, guide_topics, guide_stages;
