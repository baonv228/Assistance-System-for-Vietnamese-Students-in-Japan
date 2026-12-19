-- =====================================================================================================================
-- Contract step of block K4 (docs/database/rut-gon-50-bang/README.md, sections 4.2, 4.5, 4.11 and 7.2). NOT a Flyway
-- migration yet and never run by hand on the shared database: once the K4 code runs everywhere, it is copied into the
-- next free db/migration/V<n>__drop_old_report_faq_and_tag_tables.sql and applied with Flyway (after a backup).
--
-- Run it only when ALL of these hold:
--   1. senpaioi.com and every branch or developer that uses the shared database run the K4 code (V38 or later). The
--      code of before still reads and writes chat_report_evidence, faq_resources, faq_answers,
--      faq_skipped_suggestions, tag_proof_types and user_tags.
--   2. Section 1 below ran first, in the same migration: it copies what the code of before wrote into the old tables
--      after V38 (between applying V38 and the last old server stopping).
--   3. Section 1's last query returned no row, or a person compared each FAQ it lists and chose which links to keep.
--   4. GuideFaqSeedTest no longer replays V19 (V19 inserts into faq_resources, which this script drops).
-- =====================================================================================================================

SET SESSION group_concat_max_len = 16777216;

-- ------------------------------------------------------------------- 1. catch up with writes of the code of before

-- Evidence the code of before stored after V38 (its report row has none yet).
UPDATE reports r
JOIN chat_report_evidence e ON e.report_id = r.id
SET r.evidence_message_id = e.message_id, r.evidence_plaintext = e.plaintext
WHERE r.evidence_message_id IS NULL AND r.evidence_plaintext IS NULL;

-- Answers the code of before copied after V38: its faq_sources row (auto id) is still without content.
UPDATE faq_sources s
JOIN faq_answers a ON a.question_id = s.question_id AND a.answer_id = s.answer_id
SET s.content = a.content
WHERE s.status = 'USED' AND s.content IS NULL;
INSERT INTO faq_sources (question_id, answer_id, status, faq_id, content, processed_by, processed_at)
SELECT a.question_id, a.answer_id, 'USED', a.faq_id, a.content, f.updated_by, a.created_at
FROM faq_answers a JOIN faq_entries f ON f.id = a.faq_id
LEFT JOIN faq_sources s ON s.question_id = a.question_id AND s.answer_id = a.answer_id
WHERE s.question_id IS NULL;
-- Suggestions the code of before skipped after V38.
INSERT INTO faq_sources (question_id, answer_id, status, faq_id, content, processed_by, processed_at)
SELECT k.question_id, k.answer_id, 'SKIPPED', NULL, NULL, k.skipped_by, k.skipped_at
FROM faq_skipped_suggestions k
LEFT JOIN faq_sources s ON s.question_id = k.question_id AND s.answer_id = k.answer_id
WHERE s.question_id IS NULL;

-- Tags the code of before approved after V38 (APPROVED without granted_by) …
UPDATE tag_requests r
JOIN user_tags ut ON ut.request_id = r.id AND ut.user_id = r.user_id AND ut.tag_type_id = r.tag_type_id
SET r.granted_by = ut.granted_by
WHERE r.status = 'APPROVED' AND r.granted_by IS NULL;
-- … revoked after V38 ("Xóa tài khoản" of the code of before revoked user_tags only): an APPROVED row granted before
-- that revoke becomes REVOKED. A grant made by the new code after the revoke has a later reviewed_at and stays.
UPDATE tag_requests r
JOIN user_tags ut ON ut.user_id = r.user_id AND ut.tag_type_id = r.tag_type_id
SET r.revoked_at = ut.revoked_at, r.status = 'REVOKED'
WHERE r.status = 'APPROVED' AND ut.revoked_at IS NOT NULL
  AND ut.revoked_at >= COALESCE(r.reviewed_at, r.submitted_at);
-- … or granted without a request after V38 (the sample accounts of DevDataSeeder): only pairs with no grant at all in
-- tag_requests, so a tag the new code revoked is never given back.
INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, submitted_at, expires_at,
                          reviewed_by, reviewed_at, granted_by, revoked_at)
SELECT ut.user_id, ut.tag_type_id, NULL, NULL, 'APPROVED', ut.granted_at, ut.granted_at, ut.granted_by,
       ut.granted_at, ut.granted_by, NULL
FROM user_tags ut
WHERE ut.revoked_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM tag_requests r WHERE r.user_id = ut.user_id AND r.tag_type_id = ut.tag_type_id
                    AND r.status IN ('APPROVED', 'REVOKED'))
ORDER BY ut.granted_at, ut.user_id, ut.tag_type_id;

-- FAQ links: the old code rewrote faq_resources, the new code rewrites faq_entries.resources, and nothing tells which
-- is newer. This lists the entries whose two lists differ; a person decides each one (to take the old list for one
-- entry: the UPDATE of V38 section 2 with "AND f.id = <id>").
SELECT f.id, f.question, f.updated_at, f.resources AS new_list, r.list AS old_list
FROM faq_entries f
LEFT JOIN (SELECT faq_id,
                  CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT('kind', kind, 'targetId', target_id, 'url', url,
                                                            'label', label)
                                                ORDER BY sort_order, id SEPARATOR ','), ']') AS JSON) AS list
           FROM faq_resources GROUP BY faq_id) r ON r.faq_id = f.id
WHERE f.resources <> COALESCE(r.list, JSON_ARRAY());

-- Flyway runs every migration of one run on one pooled connection: the session value goes back before the next one.
SET SESSION group_concat_max_len = DEFAULT;

-- ------------------------------------------------------------------- 2. tighten what the code of before could not meet

-- Every APPROVED row names who granted it (the new code always writes it; section 1 filled the old code's rows).
ALTER TABLE tag_requests
  DROP FOREIGN KEY fk_tagreq_proof,
  DROP INDEX fk_tagreq_proof,
  ADD CONSTRAINT ck_tagreq_granted CHECK (status <> 'APPROVED' OR granted_by IS NOT NULL);

-- ------------------------------------------------------------------- 3. drop the old tables

DROP TABLE user_tags;              -- names tag_requests and tag_types: dropped first
DROP TABLE tag_proof_types;
DROP TABLE faq_answers;
DROP TABLE faq_skipped_suggestions;
DROP TABLE faq_resources;
DROP TABLE chat_report_evidence;
