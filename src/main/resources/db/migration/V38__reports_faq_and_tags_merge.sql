-- Block K4 of the database slimming (docs/database/rut-gon-50-bang/README.md, sections 4.2, 4.5 and 4.11): the
-- expand step. It only adds columns, widens one CHECK, loosens two foreign keys and copies the old rows; the old tables
-- (chat_report_evidence, faq_resources, faq_answers, faq_skipped_suggestions, tag_proof_types, user_tags) stay, because
-- the code of before this block (senpaioi.com until it is redeployed, branches not yet updated) still reads and writes
-- them. They are dropped later by docs/database/rut-gon-50-bang/contract/K4.sql.
--   * reports.evidence_message_id / evidence_plaintext replace chat_report_evidence (one evidence per report).
--   * faq_entries.resources (JSON, list order kept) replaces faq_resources.
--   * faq_sources takes faq_answers (status USED + content, ids kept: the FAQ API shows them) and
--     faq_skipped_suggestions (status SKIPPED).
--   * tag_types.proof_types (JSON, ids kept: tag_requests.proof_type_id names them) replaces tag_proof_types.
--   * tag_requests takes user_tags: a held tag is the APPROVED row (at most one per member and tag, active_flag),
--     a revoked one REVOKED with revoked_at; a grant without a request becomes a request row of its own.
-- Version 38: V35–V37 and V39+ belong to the other blocks of the slimming.

-- GROUP_CONCAT builds the ordered JSON lists below; its default limit (1024 bytes) would cut a long list. Reset at the
-- end: Flyway runs on a pooled connection that goes back to the application.
SET SESSION group_concat_max_len = 16777216;

-- =============================================================================== 1. report evidence (4.5)

-- SET NULL, not CASCADE: deleting a message must not delete the report. No CHECK may name evidence_message_id
-- (MySQL error 3823), so "both or neither" is kept by the code; readers ignore a plaintext whose message is gone,
-- as the old ON DELETE CASCADE of chat_report_evidence removed it.
ALTER TABLE reports
  ADD COLUMN evidence_message_id BIGINT     NULL AFTER is_false,
  ADD COLUMN evidence_plaintext  MEDIUMTEXT NULL AFTER evidence_message_id,
  ADD CONSTRAINT fk_report_evidence_message FOREIGN KEY (evidence_message_id)
      REFERENCES chat_messages(id) ON DELETE SET NULL;

-- uq_chat_evidence_report(report_id): at most one evidence row per report, so no deduplication is needed.
-- chat_report_evidence.created_at is not kept: no code reads it (the report's own created_at stays).
UPDATE reports r
JOIN chat_report_evidence e ON e.report_id = r.id
SET r.evidence_message_id = e.message_id,
    r.evidence_plaintext  = e.plaintext;

-- =============================================================================== 2. FAQ links (4.11)

ALTER TABLE faq_entries
  ADD COLUMN resources JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER answer,
  ADD CONSTRAINT ck_faq_resources CHECK (JSON_SCHEMA_VALID('{
    "type": "array",
    "items": {
      "type": "object",
      "required": ["kind", "label"],
      "additionalProperties": false,
      "properties": {
        "kind":     {"enum": ["GUIDE", "BLOG", "QUESTION", "EXTERNAL"]},
        "targetId": {"type": ["integer", "null"]},
        "url":      {"type": ["string", "null"], "maxLength": 2000},
        "label":    {"type": "string", "maxLength": 200}
      }
    }
  }', resources));

-- Same order as before (sort_order, id). updated_at = updated_at keeps the column's ON UPDATE CURRENT_TIMESTAMP from
-- moving every entry to "now" (the FAQ list is ordered by it and the API shows it).
UPDATE faq_entries f
JOIN (SELECT faq_id,
             CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT('kind', kind, 'targetId', target_id, 'url', url,
                                                       'label', label)
                                           ORDER BY sort_order, id SEPARATOR ','), ']') AS JSON) AS list
      FROM faq_resources GROUP BY faq_id) r ON r.faq_id = f.id
SET f.resources = r.list,
    f.updated_at = f.updated_at;

-- =============================================================================== 3. FAQ sources (4.11)

-- Key stays (question_id, answer_id). id = the old faq_answers.id where there was an answer (the API shows it as
-- answers[].id and lists answers by it); content = the copied answer. faq_id is empty for a SKIPPED row.
-- The foreign keys to blogs and comments go: a copied answer must outlive its community question, as faq_answers
-- (which had none) did, and the assistant's evaluation writes made-up negative ids. The entry's key becomes
-- ON DELETE CASCADE: deleting an FAQ deletes its rows, as faq_answers did.
ALTER TABLE faq_sources
  ADD COLUMN id      BIGINT      NULL FIRST,
  ADD COLUMN status  VARCHAR(10) NOT NULL DEFAULT 'USED' AFTER answer_id,
  ADD COLUMN content MEDIUMTEXT  NULL AFTER faq_id,
  MODIFY faq_id BIGINT NULL,
  DROP FOREIGN KEY fk_faq_source_question,
  DROP FOREIGN KEY fk_faq_source_answer,
  DROP FOREIGN KEY fk_faq_source_entry;

ALTER TABLE faq_sources
  ADD CONSTRAINT fk_faq_source_entry FOREIGN KEY (faq_id) REFERENCES faq_entries(id) ON DELETE CASCADE;

-- a) Sources that kept an answer. Both rows were written in one transaction with the same FAQ; should they ever
--    differ, the answer's FAQ wins (it is the FAQ that shows the text).
UPDATE faq_sources s
JOIN faq_answers a ON a.question_id = s.question_id AND a.answer_id = s.answer_id
SET s.id = a.id, s.content = a.content, s.faq_id = a.faq_id;

-- b) Answers whose source row is gone (its question or answer was deleted: the old keys cascaded) or never existed
--    (evaluation data). The old schema kept no processor for them: the FAQ's last editor stands in.
INSERT INTO faq_sources (id, question_id, answer_id, status, faq_id, content, processed_by, processed_at)
SELECT a.id, a.question_id, a.answer_id, 'USED', a.faq_id, a.content, f.updated_by, a.created_at
FROM faq_answers a
JOIN faq_entries f ON f.id = a.faq_id
LEFT JOIN faq_sources s ON s.question_id = a.question_id AND s.answer_id = a.answer_id
WHERE s.question_id IS NULL;

-- c) Skipped suggestions. A pair both used and skipped (the old code deleted the skip when it used one) stays USED.
INSERT INTO faq_sources (question_id, answer_id, status, faq_id, content, processed_by, processed_at)
SELECT k.question_id, k.answer_id, 'SKIPPED', NULL, NULL, k.skipped_by, k.skipped_at
FROM faq_skipped_suggestions k
LEFT JOIN faq_sources s ON s.question_id = k.question_id AND s.answer_id = k.answer_id
WHERE s.question_id IS NULL;

-- d) Every other row (sources from before V26, which kept no answer text, and the skipped ones) gets an id above
--    every answer id, oldest first.
UPDATE faq_sources s
JOIN (SELECT question_id, answer_id,
             (SELECT COALESCE(MAX(id), 0) FROM faq_answers)
               + ROW_NUMBER() OVER (ORDER BY processed_at, question_id, answer_id) AS new_id
      FROM faq_sources WHERE id IS NULL) n ON n.question_id = s.question_id AND n.answer_id = s.answer_id
SET s.id = n.new_id;

-- content stays optional for USED: rows from before V26 have none (their text is already in faq_entries.answer).
ALTER TABLE faq_sources
  MODIFY id BIGINT NOT NULL AUTO_INCREMENT,
  ADD UNIQUE KEY uq_faq_source_id (id),
  ADD CONSTRAINT ck_faq_source_status  CHECK (status IN ('USED', 'SKIPPED')),
  ADD CONSTRAINT ck_faq_source_entry   CHECK ((status = 'USED') = (faq_id IS NOT NULL)),
  ADD CONSTRAINT ck_faq_source_content CHECK (status = 'USED' OR content IS NULL);

-- =============================================================================== 4. tag proof types (4.2)

-- Ids kept: tag_requests.proof_type_id names them. Ids are unique over all tags, as before.
ALTER TABLE tag_types
  ADD COLUMN proof_types JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER selfie_only,
  ADD CONSTRAINT ck_tag_proof_types CHECK (JSON_SCHEMA_VALID('{
    "type": "array",
    "items": {
      "type": "object",
      "required": ["id", "name"],
      "additionalProperties": false,
      "properties": {
        "id":   {"type": "integer", "minimum": 1},
        "name": {"type": "string", "minLength": 1, "maxLength": 120}
      }
    }
  }', proof_types));

UPDATE tag_types t
JOIN (SELECT tag_type_id,
             CAST(CONCAT('[', GROUP_CONCAT(JSON_OBJECT('id', id, 'name', name) ORDER BY id SEPARATOR ','), ']')
                  AS JSON) AS list
      FROM tag_proof_types GROUP BY tag_type_id) p ON p.tag_type_id = t.id
SET t.proof_types = p.list;

-- =============================================================================== 5. held tags (4.2)

-- The status CHECK is dropped and added again in two statements (as V14 widened ck_case_target), so the widening does
-- not depend on how a server orders a DROP CHECK and an ADD CONSTRAINT of the same name inside one ALTER.
ALTER TABLE tag_requests DROP CHECK ck_tagreq_status;

-- proof_type_id becomes optional (a grant without a request has no proof); its foreign key to tag_proof_types stays
-- until the contract step, so the code of before keeps writing valid ids.
ALTER TABLE tag_requests
  MODIFY proof_type_id BIGINT NULL,
  ADD COLUMN granted_by  BIGINT   NULL AFTER reviewed_at,
  ADD COLUMN revoked_at  DATETIME NULL AFTER granted_by,
  ADD COLUMN active_flag TINYINT AS (CASE WHEN status = 'APPROVED' THEN 1 END) STORED,
  ADD CONSTRAINT ck_tagreq_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED', 'REVOKED')),
  ADD CONSTRAINT fk_tagreq_granter FOREIGN KEY (granted_by) REFERENCES users(id);

-- a) user_tags names the request (same member and tag): the grant's granter; still held → APPROVED stays,
--    revoked → REVOKED with its time. reviewed_at is the grant time already (approve wrote both with one instant).
UPDATE tag_requests r
JOIN user_tags ut ON ut.request_id = r.id AND ut.user_id = r.user_id AND ut.tag_type_id = r.tag_type_id
SET r.granted_by  = ut.granted_by,
    r.reviewed_at = COALESCE(r.reviewed_at, ut.granted_at),
    r.revoked_at  = ut.revoked_at,
    r.status      = CASE WHEN ut.revoked_at IS NULL THEN r.status ELSE 'REVOKED' END
WHERE r.status = 'APPROVED';

-- b) Every other APPROVED row (a later request was granted instead, or user_tags has no row: rows written straight
--    into the table) did not count as a held tag before, so it must not count now: REVOKED. The old schema kept no
--    revoke time for it: its approval time stands in.
UPDATE tag_requests r
LEFT JOIN user_tags ut ON ut.request_id = r.id AND ut.user_id = r.user_id AND ut.tag_type_id = r.tag_type_id
SET r.granted_by = r.reviewed_by,
    r.revoked_at = COALESCE(r.reviewed_at, r.submitted_at),
    r.status     = 'REVOKED'
WHERE r.status = 'APPROVED' AND ut.user_id IS NULL;

-- c) A user_tags row that names no request of that member and tag (the sample accounts' tags, rows written straight
--    into the table, a request in another state) becomes a request row of its own, granted and reviewed by its
--    granter at its grant time, without proof. Revoked ones are kept as REVOKED history.
INSERT INTO tag_requests (user_id, tag_type_id, proof_type_id, proof_media_id, status, reject_reason, submitted_at,
                          expires_at, reviewed_by, reviewed_at, granted_by, revoked_at)
SELECT ut.user_id, ut.tag_type_id, NULL, NULL,
       CASE WHEN ut.revoked_at IS NULL THEN 'APPROVED' ELSE 'REVOKED' END, NULL,
       ut.granted_at, ut.granted_at, ut.granted_by, ut.granted_at, ut.granted_by, ut.revoked_at
FROM user_tags ut
LEFT JOIN tag_requests r ON r.id = ut.request_id AND r.user_id = ut.user_id AND r.tag_type_id = ut.tag_type_id
                         AND r.status IN ('APPROVED', 'REVOKED')
WHERE r.id IS NULL
ORDER BY ut.granted_at, ut.user_id, ut.tag_type_id;

-- Now every held tag (user_tags without revoked_at) is exactly one APPROVED row, so the key can be added. A revoke
-- time goes with REVOKED only (the code of before never writes either). "APPROVED needs granted_by" waits for the
-- contract step: the code of before approves without it.
ALTER TABLE tag_requests
  ADD UNIQUE KEY uq_tagreq_active (user_id, tag_type_id, active_flag),
  ADD CONSTRAINT ck_tagreq_revoked CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL));

SET SESSION group_concat_max_len = DEFAULT;
