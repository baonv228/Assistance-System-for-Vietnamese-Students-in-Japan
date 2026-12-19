-- Block K7 migration trial: run after V41 on the rows of seed-v40.sql (and on a fresh V40 schema). Every statement
-- answers one row (name, ok) and ok must be 1. Test fixture only (DECISIONS G8): it names the old tables and columns,
-- which V41 keeps.

SELECT 'blog topics: same id, name, sort, shown, other, no code or icon' AS name,
       (SELECT COUNT(*) FROM catalog_items WHERE scope = 'BLOG_TOPIC') = (SELECT COUNT(*) FROM blog_topics)
       AND NOT EXISTS (SELECT 1 FROM blog_topics b WHERE NOT EXISTS (
           SELECT 1 FROM catalog_items c WHERE c.id = b.id AND c.scope = 'BLOG_TOPIC' AND BINARY c.name = BINARY b.name
             AND c.sort_order = b.sort_order AND c.is_active = b.is_active AND c.is_other = b.is_other
             AND c.code IS NULL AND c.icon IS NULL)) AS ok;
SELECT 'learning topics: code = old id as written, name, icon' AS name,
       (SELECT COUNT(*) FROM catalog_items WHERE scope = 'LEARNING_TOPIC') = (SELECT COUNT(*) FROM learning_topics)
       AND NOT EXISTS (SELECT 1 FROM learning_topics l WHERE NOT EXISTS (
           SELECT 1 FROM catalog_items c WHERE c.scope = 'LEARNING_TOPIC' AND BINARY c.code = BINARY l.id
             AND BINARY c.name = BINARY l.name AND BINARY c.icon = BINARY l.icon AND c.sort_order = 0 AND c.is_active
             AND NOT c.is_other)) AS ok;
SELECT 'FAQ topics: code, name = title, sort, no icon' AS name,
       (SELECT COUNT(*) FROM catalog_items WHERE scope = 'FAQ_TOPIC') = (SELECT COUNT(*) FROM faq_topics)
       AND NOT EXISTS (SELECT 1 FROM faq_topics f WHERE NOT EXISTS (
           SELECT 1 FROM catalog_items c WHERE c.scope = 'FAQ_TOPIC' AND BINARY c.code = BINARY f.code
             AND BINARY c.name = BINARY f.title AND c.sort_order = f.sort_order AND c.icon IS NULL)) AS ok;
SELECT 'guide topics: code, name = title, sort, no icon' AS name,
       (SELECT COUNT(*) FROM catalog_items WHERE scope = 'GUIDE_TOPIC') = (SELECT COUNT(*) FROM guide_topics)
       AND NOT EXISTS (SELECT 1 FROM guide_topics f WHERE NOT EXISTS (
           SELECT 1 FROM catalog_items c WHERE c.scope = 'GUIDE_TOPIC' AND BINARY c.code = BINARY f.code
             AND BINARY c.name = BINARY f.title AND c.sort_order = f.sort_order AND c.icon IS NULL)) AS ok;
SELECT 'guide stages: code, name = title, icon, sort' AS name,
       (SELECT COUNT(*) FROM catalog_items WHERE scope = 'GUIDE_STAGE') = (SELECT COUNT(*) FROM guide_stages)
       AND NOT EXISTS (SELECT 1 FROM guide_stages f WHERE NOT EXISTS (
           SELECT 1 FROM catalog_items c WHERE c.scope = 'GUIDE_STAGE' AND BINARY c.code = BINARY f.code
             AND BINARY c.name = BINARY f.title AND c.sort_order = f.sort_order AND BINARY c.icon = BINARY f.icon)) AS ok;
SELECT 'blog topic links pair by pair' AS name,
       (SELECT COUNT(*) FROM content_links WHERE blog_id IS NOT NULL AND topic_id IS NOT NULL)
         = (SELECT COUNT(*) FROM blog_topic_links)
       AND NOT EXISTS (SELECT 1 FROM blog_topic_links o WHERE NOT EXISTS (
           SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.topic_id = o.topic_id
             AND n.phrase_id IS NULL AND n.place_id IS NULL)) AS ok;
SELECT 'blog place links pair by pair' AS name,
       (SELECT COUNT(*) FROM content_links WHERE blog_id IS NOT NULL AND place_id IS NOT NULL)
         = (SELECT COUNT(*) FROM blog_place_links)
       AND NOT EXISTS (SELECT 1 FROM blog_place_links o WHERE NOT EXISTS (
           SELECT 1 FROM content_links n WHERE n.blog_id = o.blog_id AND n.place_id = o.place_id
             AND n.phrase_id IS NULL AND n.topic_id IS NULL)) AS ok;
SELECT 'phrase topic links pair by pair (a code in another case finds its topic)' AS name,
       (SELECT COUNT(*) FROM content_links WHERE phrase_id IS NOT NULL) = (SELECT COUNT(*) FROM phrase_topic_links)
       AND NOT EXISTS (SELECT 1 FROM phrase_topic_links o WHERE NOT EXISTS (
           SELECT 1 FROM content_links n JOIN catalog_items c ON c.id = n.topic_id AND c.scope = 'LEARNING_TOPIC'
           WHERE n.phrase_id = o.phrase_id AND c.code = o.topic_id AND n.blog_id IS NULL AND n.place_id IS NULL)) AS ok;
SELECT 'content_links = the three old link tables' AS name,
       (SELECT COUNT(*) FROM content_links) = (SELECT COUNT(*) FROM blog_topic_links)
         + (SELECT COUNT(*) FROM blog_place_links) + (SELECT COUNT(*) FROM phrase_topic_links) AS ok;
SELECT 'FAQ entries: topic_id = the topic of topic_code' AS name, NOT EXISTS (
       SELECT 1 FROM faq_entries f WHERE f.topic_id IS NULL OR f.topic_id <> (
           SELECT c.id FROM catalog_items c WHERE c.scope = 'FAQ_TOPIC' AND c.code = f.topic_code)) AS ok;
SELECT 'guides: topic_id = the topic of topic_code, NULL without one' AS name, NOT EXISTS (
       SELECT 1 FROM guide_items g WHERE NOT (g.topic_id <=> (
           SELECT c.id FROM catalog_items c WHERE c.scope = 'GUIDE_TOPIC' AND c.code = g.topic_code))) AS ok;
SELECT 'every non-blog id after the reserve' AS name,
       (SELECT MIN(id) FROM catalog_items WHERE scope <> 'BLOG_TOPIC') >= 1000 + GREATEST(
           (SELECT MAX(id) FROM blog_topics),
           (SELECT COALESCE(MAX(target_id), 0) FROM activity_logs WHERE target_type = 'BLOG_TOPIC')) AS ok;
SELECT 'fk_uit_topic gone, the other foreign keys of the old tables kept' AS name,
       (SELECT COUNT(*) FROM information_schema.referential_constraints WHERE constraint_schema = DATABASE()
          AND constraint_name = 'fk_uit_topic') = 0
       AND (SELECT COUNT(*) FROM information_schema.referential_constraints WHERE constraint_schema = DATABASE()
          AND referenced_table_name IN ('blog_topics', 'learning_topics', 'faq_topics', 'guide_topics',
                                        'guide_stages')) > 0 AS ok;
SELECT 'old tables and columns still there' AS name,
       (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
          AND table_name IN ('blog_topics', 'learning_topics', 'faq_topics', 'guide_topics', 'guide_stages',
                             'blog_topic_links', 'blog_place_links', 'phrase_topic_links')) = 8
       AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
          AND column_name = 'topic_code' AND table_name IN ('faq_entries', 'guide_items')) = 2 AS ok;
