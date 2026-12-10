-- "Trợ lý Senpai": answers Members' questions about life and procedures in Japan from the moderated knowledge base
-- (Cẩm nang, FAQ and the Moderators' own documents) with Retrieval-Augmented Generation, and reads photos of
-- Japanese letters. Design: docs/assistant/assistant-design.md.

-- One row per source document. GUIDE and FAQ rows mirror published guides and FAQ entries (KnowledgeIndexService
-- keeps them in step, a row disappears with its source); MANUAL rows are written by Moderators.
CREATE TABLE kb_documents (
  id           BIGINT        AUTO_INCREMENT PRIMARY KEY,
  source_type  VARCHAR(10)   NOT NULL,
  source_id    BIGINT        NULL,
  title        VARCHAR(300)  NOT NULL,
  link         VARCHAR(500)  NULL,
  source_url   VARCHAR(2000) NULL,
  body         MEDIUMTEXT    NULL,
  status       VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',
  content_hash CHAR(64)      NOT NULL,
  created_by   BIGINT        NULL,
  updated_by   BIGINT        NULL,
  created_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_kb_source (source_type, source_id),
  INDEX idx_kb_doc_status (status, source_type),
  CONSTRAINT ck_kb_source_type CHECK (source_type IN ('GUIDE', 'FAQ', 'MANUAL')),
  CONSTRAINT ck_kb_status CHECK (status IN ('ACTIVE', 'HIDDEN')),
  CONSTRAINT ck_kb_manual CHECK ((source_type = 'MANUAL') = (source_id IS NULL)),
  CONSTRAINT fk_kb_doc_creator FOREIGN KEY (created_by) REFERENCES users(id),
  CONSTRAINT fk_kb_doc_updater FOREIGN KEY (updated_by) REFERENCES users(id)
) ENGINE=InnoDB;

-- The passages the assistant retrieves. embedding = float32 little-endian, NULL until the embedding model ran.
CREATE TABLE kb_chunks (
  id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
  document_id     BIGINT       NOT NULL,
  chunk_no        INT          NOT NULL,
  heading         VARCHAR(300) NULL,
  content         TEXT         NOT NULL,
  content_hash    CHAR(64)     NOT NULL,
  embedding       MEDIUMBLOB   NULL,
  embedding_model VARCHAR(100) NULL,
  embedding_dims  INT          NULL,
  updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uq_kb_chunk (document_id, chunk_no),
  CONSTRAINT fk_kb_chunk_doc FOREIGN KEY (document_id) REFERENCES kb_documents(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- A Member's conversations with the assistant; kept assistant_keep_days after the last message, deleted with the
-- account ("Xóa tài khoản").
CREATE TABLE assistant_conversations (
  id         BIGINT       AUTO_INCREMENT PRIMARY KEY,
  user_id    BIGINT       NOT NULL,
  title      VARCHAR(200) NOT NULL,
  created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_asst_conv_user (user_id, updated_at),
  INDEX idx_asst_conv_updated (updated_at),
  CONSTRAINT fk_asst_conv_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- USER rows hold the question (kind DOCUMENT: a short description of the photos, never the photos); ASSISTANT rows
-- the answer, question_id pointing at the USER row it answers. For kind DOCUMENT the answer's content is the JSON of
-- the reading. citations / retrieval are JSON arrays (shapes in the design document).
CREATE TABLE assistant_messages (
  id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
  conversation_id BIGINT       NOT NULL,
  role            VARCHAR(10)  NOT NULL,
  kind            VARCHAR(10)  NOT NULL DEFAULT 'TEXT',
  question_id     BIGINT       NULL,
  content         MEDIUMTEXT   NOT NULL,
  answer_type     VARCHAR(12)  NULL,
  emergency       BOOLEAN      NOT NULL DEFAULT FALSE,
  citations       JSON         NULL,
  retrieval       JSON         NULL,
  model           VARCHAR(100) NULL,
  latency_ms      INT          NULL,
  feedback        TINYINT      NULL,
  feedback_at     DATETIME     NULL,
  reviewed_at     DATETIME     NULL,
  reviewed_by     BIGINT       NULL,
  created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_asst_msg_conv (conversation_id, id),
  INDEX idx_asst_msg_gap (role, answer_type, created_at),
  INDEX idx_asst_msg_feedback (feedback, created_at),
  CONSTRAINT ck_asst_msg_role CHECK (role IN ('USER', 'ASSISTANT')),
  CONSTRAINT ck_asst_msg_kind CHECK (kind IN ('TEXT', 'DOCUMENT')),
  CONSTRAINT ck_asst_msg_answer CHECK (answer_type IS NULL
      OR answer_type IN ('ANSWERED', 'NOT_FOUND', 'REFUSED', 'BUSY', 'ERROR')),
  CONSTRAINT ck_asst_msg_feedback CHECK (feedback IS NULL OR feedback IN (-1, 1)),
  CONSTRAINT fk_asst_msg_conv FOREIGN KEY (conversation_id) REFERENCES assistant_conversations(id) ON DELETE CASCADE,
  CONSTRAINT fk_asst_msg_reviewer FOREIGN KEY (reviewed_by) REFERENCES users(id)
) ENGINE=InnoDB;

-- Questions and document readings per Member and Japan day (limits in system_settings).
CREATE TABLE assistant_daily_usage (
  user_id    BIGINT NOT NULL,
  usage_date DATE   NOT NULL,
  questions  INT    NOT NULL DEFAULT 0,
  documents  INT    NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, usage_date),
  CONSTRAINT fk_asst_usage_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

INSERT INTO system_settings (setting_key, setting_value) VALUES
    ('assistant_questions_per_day', '30'),
    ('assistant_documents_per_day', '5'),
    ('assistant_keep_days', '30');
