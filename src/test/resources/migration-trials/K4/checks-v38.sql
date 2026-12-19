-- Block K4 (V38) data-copy test, K4MergeMigrationFlowTest: run right after V38 on the schema seed-v37.sql filled.
-- Each statement answers one row (name, ok); ok must be 1. Compares with the k4_old_* snapshots the seed took, through
-- the readers the K4 code uses. Test-only fixture that names the old tables' snapshots (DECISIONS G8).
-- JSON_TABLE string columns name their character set (a column without one takes the connection's).

-- 1. Held tags: the old user_tags rows without revoked_at are exactly the APPROVED rows, both ways
SELECT 'held set both ways' AS name,
       (SELECT COUNT(*) FROM k4_old_held o WHERE NOT EXISTS (SELECT 1 FROM tag_requests r
          WHERE r.status = 'APPROVED' AND r.user_id = o.user_id AND r.tag_type_id = o.tag_type_id)) = 0
   AND (SELECT COUNT(*) FROM tag_requests r WHERE r.status = 'APPROVED' AND NOT EXISTS (SELECT 1 FROM k4_old_held o
          WHERE r.user_id = o.user_id AND r.tag_type_id = o.tag_type_id)) = 0
   AND (SELECT COUNT(*) FROM k4_old_held) = 7 AS ok;

-- 2. A member's tags in the same order: old granted_at, tag id; new reviewed_at, id (HeldTags.ORDER)
SELECT 'display order' AS name, COUNT(*) = 0 AS ok FROM (
  SELECT ROW_NUMBER() OVER (PARTITION BY o.user_id ORDER BY o.granted_at, o.tag_type_id) AS old_ord,
         ROW_NUMBER() OVER (PARTITION BY r.user_id ORDER BY r.reviewed_at, r.id) AS new_ord
  FROM k4_old_held o
  JOIN tag_requests r ON r.status = 'APPROVED' AND r.user_id = o.user_id AND r.tag_type_id = o.tag_type_id) x
WHERE old_ord <> new_ord;

-- 3. Grants and revokes: every APPROVED row names its granter; REVOKED rows carry their time and nothing else does.
-- One REVOKED row has no granter: 1008 was APPROVED without a reviewer and without a user_tags row (never held)
SELECT 'granted_by and revoked_at' AS name,
       SUM(status = 'APPROVED' AND granted_by IS NULL) = 0
   AND SUM(status = 'REVOKED' AND granted_by IS NULL) = 1
   AND SUM(id = 1008 AND status = 'REVOKED' AND granted_by IS NULL) = 1
   AND SUM(status = 'REVOKED' AND revoked_at IS NULL) = 0
   AND SUM(status <> 'REVOKED' AND revoked_at IS NOT NULL) = 0 AS ok
FROM tag_requests;

-- 4. The rows by name: the held request keeps its granter, a superseded or unheld APPROVED row is REVOKED, the grants
-- without a request of that member and tag became rows of their own (5: 201/Mentor, 201/inactive tag, 203/Giáo viên,
-- 205/JLPT revoked, 206/Kouhai), a PENDING request is untouched
SELECT 'tag rows by name' AS name,
       (SELECT CONCAT(status, '/', granted_by, '/', reviewed_at) FROM tag_requests WHERE id = 1001)
         = 'APPROVED/210/2026-11-01 10:00:00'
   AND (SELECT CONCAT(status, '/', granted_by, '/', revoked_at) FROM tag_requests WHERE id = 1004)
         = 'REVOKED/210/2026-10-11 10:00:00'
   AND (SELECT CONCAT(status, '/', granted_by) FROM tag_requests WHERE id = 1005) = 'APPROVED/211'
   AND (SELECT CONCAT(status, '/', revoked_at) FROM tag_requests WHERE id = 1006) = 'REVOKED/2026-12-01 08:00:00'
   AND (SELECT CONCAT(status, '/', COALESCE(granted_by, '-'), '/', COALESCE(revoked_at, '-')) FROM tag_requests
        WHERE id = 1010) = 'PENDING/-/-'
   AND (SELECT COUNT(*) FROM tag_requests) = 15
   AND (SELECT COUNT(*) FROM tag_requests WHERE id > 1010 AND proof_type_id IS NULL AND proof_media_id IS NULL
          AND reviewed_by = granted_by AND submitted_at = reviewed_at) = 5
   AND (SELECT CONCAT(status, '/', granted_by, '/', revoked_at) FROM tag_requests
        WHERE id > 1010 AND user_id = 205 AND tag_type_id = 4) = 'REVOKED/210/2026-11-04 10:00:00'
   AND (SELECT CONCAT(status, '/', granted_by) FROM tag_requests
        WHERE id > 1010 AND user_id = 201 AND tag_type_id = 2) = 'APPROVED/201' AS ok;

-- 5. Proof types: each tag's JSON list holds the old rows in id order
SELECT 'proof types' AS name,
       (SELECT COUNT(*) FROM k4_old_proofs o
        LEFT JOIN (SELECT t.id AS tag_type_id, j.ord, j.proof_id, j.name FROM tag_types t,
                     JSON_TABLE(t.proof_types, '$[*]' COLUMNS (ord FOR ORDINALITY, proof_id BIGINT PATH '$.id',
                                name VARCHAR(120) CHARACTER SET utf8mb4 PATH '$.name')) j) n
          ON n.tag_type_id = o.tag_type_id AND n.ord = o.ord
        WHERE NOT (n.proof_id <=> o.id AND n.name <=> o.name)) = 0
   AND (SELECT SUM(JSON_LENGTH(proof_types)) FROM tag_types) = (SELECT COUNT(*) FROM k4_old_proofs)
   AND (SELECT COUNT(*) FROM k4_old_proofs) = 10
   AND (SELECT proof_types FROM tag_types WHERE id = 6) = JSON_ARRAY() AS ok;

-- 6. The proof name of each request through the scalar subquery of TagRepository
SELECT 'request proof names' AS name, COUNT(*) = 0 AS ok
FROM k4_old_request_rows o JOIN tag_requests r ON r.id = o.id JOIN tag_types t ON t.id = r.tag_type_id
WHERE NOT ((SELECT p.name FROM JSON_TABLE(t.proof_types, '$[*]' COLUMNS (proof_id BIGINT PATH '$.id',
              name VARCHAR(120) CHARACTER SET utf8mb4 PATH '$.name')) p WHERE p.proof_id = r.proof_type_id LIMIT 1)
           <=> o.proof_name);

-- 7. Report evidence: the reader of ReportCaseRepository gives each case what the old one gave; 2 rows copied
SELECT 'report evidence' AS name,
       (SELECT COUNT(*) FROM k4_old_evidence o
        WHERE NOT (o.evidence <=> (SELECT er.evidence_plaintext FROM reports er WHERE er.case_id = o.case_id
                    AND er.evidence_message_id IS NOT NULL AND er.evidence_plaintext IS NOT NULL
                    ORDER BY er.id LIMIT 1))) = 0
   AND (SELECT COUNT(*) FROM reports WHERE evidence_message_id IS NOT NULL) = 2
   AND (SELECT CONCAT(evidence_message_id, '/', evidence_plaintext) FROM reports WHERE id = 801)
         = '5001/{"text":"Tin bí mật \\" ’ 秘密","files":1}' AS ok;

-- 8. FAQ links: values and order kept (sort_order, id), 27 in all
SELECT 'faq links' AS name,
       (SELECT COUNT(*) FROM k4_old_resources o
        LEFT JOIN (SELECT f.id AS faq_id, j.* FROM faq_entries f,
                     JSON_TABLE(f.resources, '$[*]' COLUMNS (ord FOR ORDINALITY,
                         kind VARCHAR(10) CHARACTER SET utf8mb4 PATH '$.kind', target_id BIGINT PATH '$.targetId',
                         url VARCHAR(2000) CHARACTER SET utf8mb4 PATH '$.url',
                         label VARCHAR(200) CHARACTER SET utf8mb4 PATH '$.label')) j) n
          ON n.faq_id = o.faq_id AND n.ord = o.ord
        WHERE NOT (n.kind <=> o.kind AND n.target_id <=> o.target_id AND n.url <=> o.url AND n.label <=> o.label)) = 0
   AND (SELECT SUM(JSON_LENGTH(resources)) FROM faq_entries) = 27
   AND (SELECT JSON_EXTRACT(resources, '$[*].label') FROM faq_entries WHERE id = 11)
         = JSON_ARRAY('Cẩm nang 日本', 'Cục xuất nhập cảnh', 'Bài "gốc" \\ 1', 'Same order tie A', 'Same order tie B')
   AND (SELECT resources FROM faq_entries WHERE id = 13) = JSON_ARRAY() AS ok;

-- 9. The copy did not move updated_at (the FAQ list is ordered by it)
SELECT 'faq times unchanged' AS name, COUNT(*) = 0 AS ok
FROM faq_entries f JOIN k4_old_faq_times o ON o.id = f.id
WHERE NOT (f.updated_at <=> o.updated_at AND f.created_at <=> o.created_at);

-- 10. Answers: every old faq_answers row is the USED faq_sources row of the same id, and nothing else has content
SELECT 'faq answers' AS name,
       (SELECT COUNT(*) FROM k4_old_answers o LEFT JOIN faq_sources s ON s.id = o.id
        WHERE NOT (s.faq_id <=> o.faq_id AND s.content <=> o.content AND s.question_id <=> o.question_id
                   AND s.answer_id <=> o.answer_id AND s.status = 'USED')) = 0
   AND (SELECT COUNT(*) FROM faq_sources s WHERE s.status = 'USED' AND s.content IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM k4_old_answers o WHERE o.id = s.id)) = 0
   AND (SELECT COUNT(*) FROM k4_old_answers) = 6 AS ok;

-- 11. The search text of each entry (FaqService.ANSWERS_TEXT) is the old one
SELECT 'faq search text' AS name, COUNT(*) = 0 AS ok FROM k4_old_search o
WHERE o.answers <> COALESCE((SELECT GROUP_CONCAT(fa.content ORDER BY fa.id SEPARATOR ' ') FROM faq_sources fa
                             WHERE fa.faq_id = o.id AND fa.content IS NOT NULL), '');

-- 12. Suggestions: as the Moderator page saw them, except the pair that was both used and skipped (3002/3102), which
-- the old page hid from both lists and the new one shows as processed (USED wins)
SELECT 'suggestions' AS name,
       (SELECT COUNT(*) FROM k4_old_suggestions o
        LEFT JOIN faq_sources fs ON fs.question_id = o.question_id AND fs.answer_id = o.answer_id
        WHERE NOT ((fs.status <=> 'SKIPPED') = o.skipped
                   AND (CASE WHEN fs.status = 'USED' THEN fs.faq_id END) <=> o.faq_id)) = 1
   AND (SELECT CONCAT(status, '/', faq_id) FROM faq_sources WHERE question_id = 3002) = 'USED/12'
   AND (SELECT CONCAT(status, '/', processed_by, '/', processed_at, '/', faq_id IS NULL, '/', content IS NULL)
        FROM faq_sources WHERE question_id = 3003) = 'SKIPPED/211/2026-11-14 10:00:00/1/1' AS ok;

-- 13. faq_sources rows by name: a source from before V26 keeps no content; an answer whose question was deleted since
-- and the evaluation answers became rows of their own; the rows without an answer are numbered after every answer id,
-- oldest first (3004 processed 05/11, then the skip of 3003), and new rows after them
SELECT 'faq sources by name' AS name,
       (SELECT CONCAT(status, '/', faq_id, '/', content IS NULL) FROM faq_sources WHERE question_id = 3004)
         = 'USED/14/1'
   AND (SELECT CONCAT(id, '/', status, '/', faq_id, '/', content) FROM faq_sources WHERE question_id = 3005)
         = '44/USED/12/A5 copied, question deleted since'
   AND (SELECT GROUP_CONCAT(id ORDER BY id) FROM faq_sources WHERE faq_id = 13) = '45,46'
   AND (SELECT GROUP_CONCAT(id ORDER BY id) FROM faq_sources WHERE faq_id = 12) = '43,44,47'
   AND (SELECT GROUP_CONCAT(id ORDER BY id) FROM faq_sources WHERE id > 47) = '48,49'
   AND (SELECT COUNT(*) FROM faq_sources) = 8
   AND (SELECT AUTO_INCREMENT FROM information_schema.tables WHERE table_schema = DATABASE()
          AND table_name = 'faq_sources') > (SELECT MAX(id) FROM faq_sources) AS ok;
