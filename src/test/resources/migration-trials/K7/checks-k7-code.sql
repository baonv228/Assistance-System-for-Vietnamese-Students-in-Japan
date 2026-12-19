-- Block K7 migration trial: run after what the K7 code writes in K7MigrationFlowTest step (e), before after-v41.sql.
-- Every statement answers one row (name, ok) and ok must be 1. Test fixture only (DECISIONS G8): it names the old
-- column topic_code, which V41 keeps and common/db/OldTopicCodeMirror writes until the contract step.

SELECT 'guide whose topic the K7 code cleared: both topic columns empty' AS name,
       (SELECT topic_id IS NULL AND topic_code IS NULL FROM guide_items WHERE id = 851) AS ok;
SELECT 'guide the K7 code gave a topic: the code of that topic copied' AS name,
       (SELECT c.code = 'STUDY' AND BINARY g.topic_code = BINARY c.code
        FROM guide_items g JOIN catalog_items c ON c.id = g.topic_id WHERE g.id = 852) AS ok;
SELECT 'FAQ entry the K7 code moved: the code of its new topic copied' AS name,
       (SELECT c.code = 'LIVING' AND BINARY f.topic_code = BINARY c.code
        FROM faq_entries f JOIN catalog_items c ON c.id = f.topic_id WHERE f.id = 841) AS ok;
