-- Block K7 migration trial: run on a fresh V41 schema after the K7 code wrote an FAQ entry on a topic both codes know
-- and one on a topic only the catalogue holds (K7MigrationFlowTest.constraintsHold). Every statement answers one row
-- (name, ok) and ok must be 1. Test fixture only (DECISIONS G8): it names the old column topic_code.

SELECT 'FAQ entry on a topic both codes know: its code copied into topic_code' AS name,
       (SELECT topic_code FROM faq_entries WHERE question = 'Câu hỏi K7 mới?') = 'LIVING' AS ok;
SELECT 'FAQ entry on a topic the code of before does not know: topic_code left empty' AS name,
       (SELECT topic_code IS NULL AND topic_id IS NOT NULL FROM faq_entries
        WHERE question = 'Câu hỏi K7 chủ đề mới?') AS ok;
