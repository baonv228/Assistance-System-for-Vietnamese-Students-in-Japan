-- Block K7 migration trial (review F4): the code of before gives a blog topic the id of a blog topic the K7 code added
-- after the reserve of V41 (both are BLOG_TOPIC rows, so a check on "another list" alone misses it); check 1g of
-- contract/K7.sql must stop the script. K7MigrationFlowTest runs the two statements one at a time: the second takes
-- the row away again. Test fixture only (DECISIONS G8): it names an old table, which V41 keeps.
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active)
SELECT MAX(id), 'K7 id của chủ đề mới', FALSE, 98, TRUE FROM catalog_items WHERE scope = 'BLOG_TOPIC';
DELETE FROM blog_topics WHERE name = 'K7 id của chủ đề mới';
