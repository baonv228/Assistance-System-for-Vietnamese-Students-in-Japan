-- Banned keywords get a level, and content holding a suspicious word waits for approval instead of being refused
-- (design: docs/moderation/thiet-ke-tu-nghi-ngo.md).
--
--   BLOCK   the text is refused at once, as every keyword was until now: solicitations, advertisements, gambling sites
--           (the rest of V5) and whatever an Admin adds without choosing.
--   REVIEW  the text is kept, only its author sees it, and a Moderator (or the AI, when the Admin allows it) decides:
--           the words that only name the subject, so a warning, a question or a news item uses them too (the four words
--           of V1, the general words of V6 and the names of games, places and services in V5).
--
-- No new table: a held post, question, comment, answer or review is a moderation_scans row with hold_state set
-- (WAIT_AI, WAIT_MOD, then APPROVED, REFUSED or CLOSED); the rows of the photo and video scans keep it NULL. text_hash
-- is the version of the content that was judged, so an edit asks again and an approved text is never held twice.

ALTER TABLE banned_keywords
  ADD COLUMN level VARCHAR(10) NOT NULL DEFAULT 'BLOCK' AFTER keyword,
  ADD CONSTRAINT ck_keyword_level CHECK (level IN ('BLOCK','REVIEW'));

UPDATE banned_keywords SET level = 'REVIEW' WHERE keyword IN (
  -- V1
  'vay nóng', 'cá độ', 'visa nhanh', 'việc nhẹ lương cao',
  -- V6, gambling
  'cờ bạc', 'đánh bạc', 'bài bạc', 'sòng bạc', 'cá cược', 'đặt cược', 'nhà cái', 'lô đề', 'số đề',
  'đánh đề', 'ghi đề', 'nổ hũ', 'đá gà', 'bầu cua', 'xì dách', 'xì tố',
  'casino', 'gambling', 'betting', 'poker', 'blackjack', 'roulette', 'bookmaker', 'pachinko',
  '賭博', 'ギャンブル', 'カジノ', 'パチンコ', 'パチスロ', '賭け麻雀',
  -- V6, prostitution
  'mại dâm', 'bán dâm', 'mua dâm', 'gái gọi', 'gái bao', 'trai bao', 'gái điếm', 'đi khách',
  'khách làng chơi', 'nhà thổ', 'lầu xanh', 'bao nuôi', 'dịch vụ tình dục',
  'prostitution', 'prostitute', 'brothel', 'hooker',
  '売春', '買春', '風俗', '援交',
  -- V5, the words that name a game, a place or a service without offering it
  'tài xỉu', 'xóc đĩa', 'baccarat', 'chơi lô đề', 'đánh lô đề', 'lô đề online',
  'cá cược bóng đá', 'cá cược online', 'cá cược thể thao', 'casino online', 'sòng bạc online',
  'nhà cái online', 'nhà cái cá cược', 'nhà cái bóng đá', 'đá gà online', 'nổ hũ online',
  'game bài đổi thưởng', 'bắn cá đổi thưởng', 'nổ hũ đổi thưởng',
  'online casino', 'sports betting', 'オンラインカジノ', 'ネットカジノ', '闇カジノ', '裏カジノ', '闇スロ',
  'gái làng chơi', 'sugar baby', 'sugar daddy', 'sugar mommy', 'call girl',
  '援助交際', 'パパ活', 'ママ活', 'デリヘル', 'ソープランド', 'ピンサロ', '立ちんぼ', 'jkビジネス', '裏風俗',
  'papa katsu', 'enjo kosai');

ALTER TABLE moderation_scans
  ADD COLUMN hold_state VARCHAR(10) NULL,
  ADD COLUMN text_hash  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD COLUMN decided_by BIGINT NULL,          -- the Moderator; NULL on a decided row = the AI
  ADD COLUMN decided_at DATETIME NULL,
  -- at most one open hold per content
  ADD COLUMN open_hold  VARCHAR(41) CHARACTER SET ascii COLLATE ascii_bin
    GENERATED ALWAYS AS (CASE WHEN hold_state IN ('WAIT_AI','WAIT_MOD') THEN CONCAT(target_type, ':', target_id) END) VIRTUAL,
  ADD UNIQUE KEY uq_scan_open_hold (open_hold),
  ADD INDEX idx_scan_hold (hold_state, id),
  ADD CONSTRAINT fk_scan_decider FOREIGN KEY (decided_by) REFERENCES users(id),
  ADD CONSTRAINT ck_scan_hold CHECK (hold_state IS NULL OR hold_state IN ('WAIT_AI','WAIT_MOD','APPROVED','REFUSED','CLOSED'));

-- 1: the AI may publish or refuse a held text by itself when it is sure; 0: a Moderator decides every one
INSERT IGNORE INTO system_settings (setting_key, setting_value) VALUES ('keyword_ai_decide', '1');
