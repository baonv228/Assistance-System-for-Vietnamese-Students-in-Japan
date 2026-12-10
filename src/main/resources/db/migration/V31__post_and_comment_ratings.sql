-- "Đánh giá độ tin cậy" (user decision 09/12/2026): Members give 1–5 stars to a post, question, comment, answer or
-- reply of someone else; pages show the average and the number of ratings so readers can judge how far to trust it.
-- One rating per member per item, changed in place ("Đánh giá lại") or removed ("Bỏ đánh giá"). The average is never
-- stored: it is read from these rows, counting only raters whose account is ACTIVE (feature/blog Ratings), so a locked
-- account's ratings stop counting and come back when it is unlocked. Deleting the post or comment deletes its ratings.
-- Version 31: V28 is the banned keywords' collation, V29 the emergency contacts and V30 the assistant.
CREATE TABLE blog_ratings (
  blog_id     BIGINT   NOT NULL,
  user_id     BIGINT   NOT NULL,
  stars       TINYINT  NOT NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (blog_id, user_id),
  KEY idx_brating_user (user_id),
  CONSTRAINT fk_brating_blog FOREIGN KEY (blog_id) REFERENCES blogs(id) ON DELETE CASCADE,
  CONSTRAINT fk_brating_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT ck_brating_stars CHECK (stars BETWEEN 1 AND 5)
) ENGINE=InnoDB;

CREATE TABLE comment_ratings (
  comment_id  BIGINT   NOT NULL,
  user_id     BIGINT   NOT NULL,
  stars       TINYINT  NOT NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (comment_id, user_id),
  KEY idx_crating_user (user_id),
  CONSTRAINT fk_crating_comment FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE,
  CONSTRAINT fk_crating_user    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT ck_crating_stars CHECK (stars BETWEEN 1 AND 5)
) ENGINE=InnoDB;

-- The average shows once an item has this many ratings (Admin "Cài đặt hệ thống", 1–20; "cần chốt")
INSERT INTO system_settings (setting_key, setting_value) VALUES ('rating_min_count', '3')
ON DUPLICATE KEY UPDATE setting_key = setting_key;
