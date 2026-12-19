-- Block K7 (OldTopicCodeMirrorFlowTest): the old topic column of one FAQ entry, then of one guide, by id. Test fixture
-- only (DECISIONS G8): it names the column topic_code, which V41 keeps until the contract step.
SELECT topic_code FROM faq_entries WHERE id = ?;
SELECT topic_code FROM guide_items WHERE id = ?;
