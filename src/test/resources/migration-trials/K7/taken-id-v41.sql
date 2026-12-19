-- Block K7 migration trial: the code of before gives a blog topic an id another list already uses in catalog_items
-- (blog_topics' AUTO_INCREMENT moved past the reserve), so check 1g of contract/K7.sql must stop the script. Test
-- fixture only (DECISIONS G8): it names an old table, which V41 keeps.
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active)
SELECT MIN(id), 'K7 id trùng', FALSE, 99, TRUE FROM catalog_items WHERE scope <> 'BLOG_TOPIC';
