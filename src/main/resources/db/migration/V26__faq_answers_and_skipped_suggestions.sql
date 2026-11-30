CREATE TABLE IF NOT EXISTS faq_answers (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 faq_id BIGINT NOT NULL,
 question_id BIGINT NOT NULL,
 answer_id BIGINT NOT NULL,
 content MEDIUMTEXT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uq_faq_answer_source(question_id,answer_id),
 CONSTRAINT fk_faq_answer_entry FOREIGN KEY(faq_id) REFERENCES faq_entries(id) ON DELETE CASCADE
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS faq_skipped_suggestions (
 question_id BIGINT NOT NULL,
 answer_id BIGINT NOT NULL,
 skipped_by BIGINT NOT NULL,
 skipped_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(question_id,answer_id),
 CONSTRAINT fk_faq_skip_question FOREIGN KEY(question_id) REFERENCES blogs(id) ON DELETE CASCADE,
 CONSTRAINT fk_faq_skip_answer FOREIGN KEY(answer_id) REFERENCES comments(id) ON DELETE CASCADE,
 CONSTRAINT fk_faq_skip_user FOREIGN KEY(skipped_by) REFERENCES users(id)
) ENGINE=InnoDB;
