-- Block K7 migration trial (review K7-review-2, m2): after V41 the code of before adds two blog topics, checking only
-- its own table. "du lich k7" is the name of a topic the K7 code added meanwhile ("Du lịch K7"), accents and case
-- aside, so check 1a of contract/K7.sql flags it (name_taken) and section 2 cannot copy it (error 1062 on
-- uq_catalog_blog_topic_name); "Đi lại  " (two trailing spaces) is another name than "Đi lại" under NO PAD and is
-- copied as it is. The second statement resolves the flagged row as the contract's header item 4 says, the third
-- takes both rows away again. K7MigrationFlowTest runs them one at a time. Test fixture only (DECISIONS G8): it names
-- an old table, which V41 keeps.
INSERT INTO blog_topics (id, name, is_other, sort_order, is_active)
VALUES (650, 'du lich k7', FALSE, 31, TRUE), (651, 'Đi lại  ', FALSE, 32, TRUE);
UPDATE blog_topics SET name = CONCAT(name, ' (2)') WHERE id = 650;
DELETE FROM blog_topics WHERE id IN (650, 651);
