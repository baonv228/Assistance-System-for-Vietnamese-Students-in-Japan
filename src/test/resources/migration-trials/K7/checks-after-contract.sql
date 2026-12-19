-- Block K7 migration trial: run after the drops of contract/K7.sql. Every statement answers one row (name, ok) and ok
-- must be 1. Test fixture only (DECISIONS G8): it names the old tables and columns.

SELECT 'old tables gone' AS name,
       (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
          AND table_name IN ('blog_topics', 'learning_topics', 'faq_topics', 'guide_topics', 'guide_stages',
                             'blog_topic_links', 'blog_place_links', 'phrase_topic_links')) = 0 AS ok;
SELECT 'topic_code columns gone, faq_entries.topic_id required' AS name,
       (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
          AND table_name IN ('faq_entries', 'guide_items') AND column_name = 'topic_code') = 0
       AND (SELECT is_nullable FROM information_schema.columns WHERE table_schema = DATABASE()
          AND table_name = 'faq_entries' AND column_name = 'topic_id') = 'NO' AS ok;
SELECT 'fk_uit_topic back on catalog_items with its cascade' AS name,
       (SELECT CONCAT(referenced_table_name, ' ', delete_rule) FROM information_schema.referential_constraints
        WHERE constraint_schema = DATABASE() AND constraint_name = 'fk_uit_topic') = 'catalog_items CASCADE' AS ok;
SELECT 'ck_gitem_stage kept without fk_gitem_stage' AS name,
       (SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema = DATABASE()
          AND table_name = 'guide_items' AND constraint_name IN ('ck_gitem_stage', 'fk_gitem_stage')) = 1
       AND EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE table_schema = DATABASE()
          AND table_name = 'guide_items' AND constraint_name = 'ck_gitem_stage') AS ok;
