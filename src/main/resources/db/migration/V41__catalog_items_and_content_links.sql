-- V41: one catalogue for the small fixed lists (blog topics, learning topics, FAQ topics, guide topics, guide
-- stages) and one link table for "content -> topic / place" (blog topics, blog places, phrase topics).
-- Block K7 of docs/database/rut-gon-50-bang (README 4.8). Expand step only: the old tables blog_topics,
-- learning_topics, faq_topics, guide_topics, guide_stages, blog_topic_links, blog_place_links, phrase_topic_links and
-- the columns faq_entries.topic_code, guide_items.topic_code stay until docs/database/rut-gon-50-bang/contract/K7.sql
-- (copied into a later migration once the new code runs everywhere), because the code of before still reads and
-- writes them.
-- Works on a fresh database (V1...V40 then this) and on one holding leftover test rows.

-- ---------------------------------------------------------------- catalog_items

CREATE TABLE catalog_items (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    scope           VARCHAR(20)  NOT NULL,
    -- the code pages, URLs, settings and quest params use: learning topics ("pay", "t1a2b3c"), FAQ and guide topics
    -- ("LIVING"), guide stages ("PRE"); blog topics are known by id (ids kept from blog_topics) and have none
    code            VARCHAR(30)  NULL,
    name            VARCHAR(120) NOT NULL,
    icon            VARCHAR(50)  NULL,
    sort_order      INT          NOT NULL DEFAULT 0,
    is_active       BOOLEAN      NOT NULL DEFAULT TRUE,
    is_other        BOOLEAN      NOT NULL DEFAULT FALSE,
    -- blog topic names stay unique as blog_topics.name was (same collation, so "Nhà ở" = "nha o"); the names of the
    -- other lists were never unique in the database (learning topics are checked by the code, test rows repeat names)
    blog_topic_name VARCHAR(120) GENERATED ALWAYS AS (CASE WHEN scope = 'BLOG_TOPIC' THEN name END) STORED,
    -- also the index the locks of one list go through (FORCE INDEX in ModeratorTopicRepository and
    -- AcademicRepository), so a lock on the rows of one scope never waits for the rows of another
    CONSTRAINT uq_catalog_scope_code UNIQUE (scope, code),
    CONSTRAINT uq_catalog_blog_topic_name UNIQUE (blog_topic_name),
    CONSTRAINT ck_catalog_scope
        CHECK (scope IN ('BLOG_TOPIC', 'LEARNING_TOPIC', 'FAQ_TOPIC', 'GUIDE_TOPIC', 'GUIDE_STAGE')),
    CONSTRAINT ck_catalog_code CHECK (scope = 'BLOG_TOPIC' OR code IS NOT NULL),
    -- the lengths the old columns allowed (blog/learning names 60, FAQ/guide topic titles 100, stage titles 120,
    -- learning ids 20)
    CONSTRAINT ck_catalog_name_length CHECK (CHAR_LENGTH(name) <= CASE scope
        WHEN 'BLOG_TOPIC' THEN 60 WHEN 'LEARNING_TOPIC' THEN 60 WHEN 'GUIDE_STAGE' THEN 120 ELSE 100 END),
    CONSTRAINT ck_catalog_code_length CHECK (scope <> 'LEARNING_TOPIC' OR CHAR_LENGTH(code) <= 20),
    CONSTRAINT ck_catalog_icon CHECK (scope NOT IN ('LEARNING_TOPIC', 'GUIDE_STAGE') OR icon IS NOT NULL),
    CONSTRAINT ck_catalog_stage CHECK (scope <> 'GUIDE_STAGE' OR code IN ('PRE', 'ARR', 'LEAVE', 'HOME')),
    CONSTRAINT ck_catalog_other CHECK (scope = 'BLOG_TOPIC' OR NOT is_other)
);

-- Blog topics first, with their ids: /blog?topics=, topicIds of posts and "Chủ đề quan tâm", the activity log
-- (target BLOG_TOPIC) and user_interest_topics name them by id.
INSERT INTO catalog_items (id, scope, code, name, icon, sort_order, is_active, is_other)
SELECT id, 'BLOG_TOPIC', NULL, name, NULL, sort_order, is_active, is_other FROM blog_topics ORDER BY id;

-- The other lists (and every topic made from now on) get ids far after every blog topic id ever given: a deleted
-- topic's id stays in the activity log, blog_topics' AUTO_INCREMENT may be far above its largest id (topics created
-- and deleted, their log rows purged), and the code of before still adds blog topics to blog_topics (ids counted on
-- from there) until the contract, which copies them here with their ids. 1000 leaves room for those.
-- information_schema caches AUTO_INCREMENT (information_schema_stats_expiry, 1 day by default): read it fresh in this
-- session, then put the session setting back.
SET @k7_stats_expiry = @@SESSION.information_schema_stats_expiry;
SET SESSION information_schema_stats_expiry = 0;
SET @k7_next_id = GREATEST(
    (SELECT COALESCE(MAX(id), 0) FROM blog_topics),
    (SELECT COALESCE(MAX(target_id), 0) FROM activity_logs WHERE target_type = 'BLOG_TOPIC'),
    (SELECT COALESCE(MAX(AUTO_INCREMENT), 1) - 1 FROM information_schema.tables
     WHERE table_schema = DATABASE() AND table_name = 'blog_topics')) + 1000;
SET SESSION information_schema_stats_expiry = @k7_stats_expiry;
SET @k7_sql = CONCAT('ALTER TABLE catalog_items AUTO_INCREMENT = ', @k7_next_id);
PREPARE k7_stmt FROM @k7_sql;
EXECUTE k7_stmt;
DEALLOCATE PREPARE k7_stmt;

-- learning_topics.id ("pay", "t...") becomes the code; the lists are read by name, so sort_order stays 0
INSERT INTO catalog_items (scope, code, name, icon, sort_order, is_active, is_other)
SELECT 'LEARNING_TOPIC', id, name, icon, 0, TRUE, FALSE FROM learning_topics ORDER BY id;

INSERT INTO catalog_items (scope, code, name, icon, sort_order, is_active, is_other)
SELECT 'FAQ_TOPIC', code, title, NULL, sort_order, TRUE, FALSE FROM faq_topics ORDER BY sort_order, code;

INSERT INTO catalog_items (scope, code, name, icon, sort_order, is_active, is_other)
SELECT 'GUIDE_TOPIC', code, title, NULL, sort_order, TRUE, FALSE FROM guide_topics ORDER BY sort_order, code;

INSERT INTO catalog_items (scope, code, name, icon, sort_order, is_active, is_other)
SELECT 'GUIDE_STAGE', code, title, icon, sort_order, TRUE, FALSE FROM guide_stages ORDER BY sort_order, code;

-- ---------------------------------------------------------------- content_links

-- Exclusive arc: a link has one source (post/question or phrase) and one target (topic or place). Which list a
-- topic belongs to (BLOG_TOPIC for posts, LEARNING_TOPIC for phrases) is checked by the code, as no foreign key can.
CREATE TABLE content_links (
    id        BIGINT AUTO_INCREMENT PRIMARY KEY,
    blog_id   BIGINT NULL,
    phrase_id BIGINT NULL,
    topic_id  BIGINT NULL,
    place_id  BIGINT NULL,
    CONSTRAINT uq_clink_blog_topic UNIQUE (blog_id, topic_id),
    CONSTRAINT uq_clink_blog_place UNIQUE (blog_id, place_id),
    CONSTRAINT uq_clink_phrase_topic UNIQUE (phrase_id, topic_id),
    INDEX ix_clink_topic (topic_id),
    INDEX ix_clink_place (place_id),
    CONSTRAINT ck_clink_source CHECK ((blog_id IS NULL) <> (phrase_id IS NULL)),
    CONSTRAINT ck_clink_target CHECK ((topic_id IS NULL) <> (place_id IS NULL)),
    CONSTRAINT ck_clink_phrase_topic CHECK (phrase_id IS NULL OR topic_id IS NOT NULL),
    CONSTRAINT fk_clink_blog FOREIGN KEY (blog_id) REFERENCES blogs (id) ON DELETE CASCADE,
    CONSTRAINT fk_clink_phrase FOREIGN KEY (phrase_id) REFERENCES phrases (id) ON DELETE CASCADE,
    CONSTRAINT fk_clink_topic FOREIGN KEY (topic_id) REFERENCES catalog_items (id),
    CONSTRAINT fk_clink_place FOREIGN KEY (place_id) REFERENCES places (id)
);

-- The old primary keys make every copy free of repeats.
INSERT INTO content_links (blog_id, topic_id)
SELECT blog_id, topic_id FROM blog_topic_links ORDER BY blog_id, topic_id;

INSERT INTO content_links (blog_id, place_id)
SELECT blog_id, place_id FROM blog_place_links ORDER BY blog_id, place_id;

-- phrase_topic_links.topic_id may hold a learning topic id in another case ("TQ2" for "tQ2": the foreign key compares
-- with utf8mb4_0900_ai_ci); the join uses the same collation, so it finds the topic as the old foreign key did
INSERT INTO content_links (phrase_id, topic_id)
SELECT l.phrase_id, c.id
FROM phrase_topic_links l
JOIN catalog_items c ON c.scope = 'LEARNING_TOPIC' AND c.code = l.topic_id
ORDER BY l.phrase_id, c.id;

-- ---------------------------------------------------------------- FAQ entries and guides point at the catalogue

-- topic_code stays (the code of before writes it) but may now be left empty: the new code writes topic_id only
ALTER TABLE faq_entries
    MODIFY topic_code VARCHAR(30) NULL,
    ADD COLUMN topic_id BIGINT NULL AFTER topic_code,
    ADD INDEX idx_faq_public_topic_id (published, topic_id, updated_at),
    ADD INDEX ix_faq_topic_id (topic_id),
    ADD CONSTRAINT fk_faq_catalog_topic FOREIGN KEY (topic_id) REFERENCES catalog_items (id);

-- updated_at = updated_at keeps the column's ON UPDATE CURRENT_TIMESTAMP from giving every row the time of this
-- migration (as V37 and V38 do): the FAQ pages show "Cập nhật <updated_at>" and list the entries by it
UPDATE faq_entries f
JOIN catalog_items c ON c.scope = 'FAQ_TOPIC' AND c.code = f.topic_code
SET f.topic_id = c.id, f.updated_at = f.updated_at;

ALTER TABLE guide_items
    ADD COLUMN topic_id BIGINT NULL AFTER topic_code,
    ADD INDEX idx_guide_topic_id_status (topic_id, published, created_at),
    ADD CONSTRAINT fk_guide_catalog_topic FOREIGN KEY (topic_id) REFERENCES catalog_items (id);

-- updated_at kept for the same reason (guides show and sort by their last change)
UPDATE guide_items g
JOIN catalog_items c ON c.scope = 'GUIDE_TOPIC' AND c.code = g.topic_code
SET g.topic_id = c.id, g.updated_at = g.updated_at;

-- guide_items.stage_code keeps its code; the contract drops fk_gitem_stage with guide_stages, this check stays
ALTER TABLE guide_items
    ADD CONSTRAINT ck_gitem_stage CHECK (stage_code IN ('PRE', 'ARR', 'LEAVE', 'HOME'));

-- ---------------------------------------------------------------- "Chủ đề quan tâm"

-- user_interest_topics.topic_id named blog_topics(id). The new code creates blog topics in catalog_items only, so that
-- foreign key goes now (the code of before reads the rows joined with blog_topics, so a row left by one of its deletes
-- is never shown; the new code deletes the rows of a topic it deletes itself); the contract deletes the rows naming no
-- blog topic and adds the key on catalog_items (ON DELETE CASCADE) once the code of before is gone.
ALTER TABLE user_interest_topics DROP FOREIGN KEY fk_uit_topic;

-- No ANALYZE TABLE here: InnoDB recalculates the statistics of both new tables by itself shortly after the copies,
-- and the locking reads of one list name their index (FORCE INDEX), so their plan never depends on statistics.
