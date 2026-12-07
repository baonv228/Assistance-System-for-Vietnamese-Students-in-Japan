-- =====================================================================================================================
-- ASVSJ "Senpai ơi": database rút gọn, 59 bảng + 1 view (MySQL 8.0.16+, utf8mb4).
-- Sinh từ database V1–V26 sau khi chạy migrate-87-to-59.sql, nên khớp từng cột, khóa và ràng buộc với script đó.
-- Chỉ có cấu trúc; dữ liệu danh mục (tỉnh, khu vực, chủ đề, lý do, cài đặt…) lấy từ database hiện có khi chuyển đổi.
-- Đề xuất, CHƯA áp dụng vào repo (xem README.md cùng thư mục).
--
-- Phân loại: 20 thực thể chính, 7 danh mục, 10 thực thể phụ thuộc, 15 bảng liên kết, 7 nhật ký/bộ đếm.
-- =====================================================================================================================

SET FOREIGN_KEY_CHECKS = 0;

-- =====================================================================================================================
-- 1. Tài khoản
-- =====================================================================================================================

-- [CHÍNH] Tài khoản (thành viên, Moderator, BTV tiếng Nhật, Admin); nay giữ cả google_id, facebook_id và cài đặt thông báo tin nhắn.
CREATE TABLE `users` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `email` varchar(255) NOT NULL,
  `password_hash` varchar(255) DEFAULT NULL,
  `google_id` varchar(255) DEFAULT NULL,
  `facebook_id` varchar(255) DEFAULT NULL,
  `email_verified_at` datetime DEFAULT NULL,
  `failed_login_count` tinyint NOT NULL DEFAULT '0',
  `locked_until` datetime DEFAULT NULL,
  `display_name` varchar(60) NOT NULL,
  `avatar_url` varchar(500) DEFAULT NULL,
  `role` varchar(20) NOT NULL DEFAULT 'USER',
  `status` varchar(20) NOT NULL DEFAULT 'ACTIVE',
  `is_adult_confirmed` tinyint(1) NOT NULL,
  `area_id` bigint DEFAULT NULL,
  `stage` varchar(10) DEFAULT NULL,
  `event_window_days` smallint NOT NULL DEFAULT '30',
  `points` int NOT NULL DEFAULT '0',
  `coins` int NOT NULL DEFAULT '0',
  `false_report_count` int NOT NULL DEFAULT '0',
  `report_muted_until` datetime DEFAULT NULL,
  `chat_email_enabled` tinyint(1) NOT NULL DEFAULT '1',
  `chat_push_enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `last_login_at` datetime DEFAULT NULL,
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `email` (`email`),
  UNIQUE KEY `uq_users_google` (`google_id`),
  UNIQUE KEY `uq_users_facebook` (`facebook_id`),
  KEY `fk_users_area` (`area_id`),
  CONSTRAINT `fk_users_area` FOREIGN KEY (`area_id`) REFERENCES `areas` (`id`),
  CONSTRAINT `ck_users_coins` CHECK ((`coins` >= 0)),
  CONSTRAINT `ck_users_role` CHECK ((`role` in ('USER','MODERATOR','ACADEMIC_MANAGER','ADMIN'))),
  CONSTRAINT `ck_users_stage` CHECK ((`stage` in ('PRE','ARR','LEAVE','HOME'))),
  CONSTRAINT `ck_users_status` CHECK ((`status` in ('ACTIVE','LOCKED','DELETED'))),
  CONSTRAINT `ck_users_window` CHECK ((`event_window_days` in (15,30)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Mã đăng ký (theo email) và link xác thực / đặt lại mật khẩu (theo user_id); chỉ lưu SHA-256.
CREATE TABLE `verification_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `purpose` varchar(20) NOT NULL,
  `email` varchar(255) DEFAULT NULL,
  `user_id` bigint DEFAULT NULL,
  `secret_hash` char(64) NOT NULL,
  `attempts` tinyint NOT NULL DEFAULT '0',
  `expires_at` datetime NOT NULL,
  `verified_at` datetime DEFAULT NULL,
  `ticket_hash` char(64) DEFAULT NULL,
  `ticket_expires_at` datetime DEFAULT NULL,
  `used_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_token_ticket` (`ticket_hash`),
  KEY `ix_token_email` (`email`,`purpose`,`created_at`),
  KEY `ix_token_user` (`user_id`,`purpose`),
  KEY `ix_token_secret` (`secret_hash`),
  CONSTRAINT `fk_token_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_token_owner` CHECK ((((`email` is not null) + (`user_id` is not null)) = 1)),
  CONSTRAINT `ck_token_purpose` CHECK ((`purpose` in ('REGISTER','VERIFY_EMAIL','RESET_PASSWORD')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Điều khoản, Chính sách quyền riêng tư, Quy tắc cộng đồng, theo phiên bản.
CREATE TABLE `legal_documents` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `doc_type` varchar(20) NOT NULL,
  `version` varchar(20) NOT NULL,
  `content` mediumtext NOT NULL,
  `effective_at` datetime NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_doc_version` (`doc_type`,`version`),
  CONSTRAINT `ck_doc_type` CHECK ((`doc_type` in ('TOS','PRIVACY','COMMUNITY')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Thành viên đã đồng ý phiên bản văn bản nào, lúc nào.
CREATE TABLE `user_consents` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `document_id` bigint NOT NULL,
  `accepted_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_consent_user` (`user_id`),
  KEY `fk_consent_doc` (`document_id`),
  CONSTRAINT `fk_consent_doc` FOREIGN KEY (`document_id`) REFERENCES `legal_documents` (`id`),
  CONSTRAINT `fk_consent_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Đếm bài, ghim, video trong ngày (giới hạn tài khoản mới).
CREATE TABLE `user_daily_usage` (
  `user_id` bigint NOT NULL,
  `usage_date` date NOT NULL,
  `posts` smallint NOT NULL DEFAULT '0',
  `pins` smallint NOT NULL DEFAULT '0',
  `videos` smallint NOT NULL DEFAULT '0',
  PRIMARY KEY (`user_id`,`usage_date`),
  CONSTRAINT `fk_usage_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 2. Khu vực
-- =====================================================================================================================

-- [DANH MỤC] 47 tỉnh của Nhật.
CREATE TABLE `prefectures` (
  `code` char(2) NOT NULL,
  `name_ja` varchar(10) NOT NULL,
  `name_kana` varchar(20) NOT NULL,
  `name_en` varchar(20) NOT NULL,
  `lat` decimal(9,6) NOT NULL,
  `lng` decimal(9,6) NOT NULL,
  PRIMARY KEY (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Thành phố / quận (1.892), nơi thành viên sống và địa điểm nằm.
CREATE TABLE `areas` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `code` char(6) DEFAULT NULL,
  `prefecture_code` char(2) DEFAULT NULL,
  `ward` varchar(80) NOT NULL,
  `station` varchar(80) DEFAULT NULL,
  `display_name` varchar(160) NOT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `is_active` tinyint(1) NOT NULL DEFAULT '1',
  `name_ja` varchar(40) DEFAULT NULL,
  `name_kana` varchar(80) DEFAULT NULL,
  `name_en` varchar(80) DEFAULT NULL,
  `lat` decimal(9,6) DEFAULT NULL,
  `lng` decimal(9,6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `display_name` (`display_name`),
  UNIQUE KEY `uq_areas_code` (`code`),
  KEY `idx_areas_prefecture` (`prefecture_code`,`sort_order`),
  CONSTRAINT `fk_areas_prefecture` FOREIGN KEY (`prefecture_code`) REFERENCES `prefectures` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 3. Tag định danh, hạng, điểm và xu
-- =====================================================================================================================

-- [CHÍNH] Loại tag định danh (Kouhai, Mentor…).
CREATE TABLE `tag_types` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(60) NOT NULL,
  `description` varchar(255) NOT NULL,
  `color` varchar(20) NOT NULL,
  `selfie_only` tinyint(1) NOT NULL DEFAULT '0',
  `is_active` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `name` (`name`),
  KEY `fk_tagtype_creator` (`created_by`),
  CONSTRAINT `fk_tagtype_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Loại minh chứng chấp nhận cho từng tag.
CREATE TABLE `tag_proof_types` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tag_type_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_proof_tag` (`tag_type_id`),
  CONSTRAINT `fk_proof_tag` FOREIGN KEY (`tag_type_id`) REFERENCES `tag_types` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Yêu cầu cấp tag kèm ảnh minh chứng, Moderator duyệt.
CREATE TABLE `tag_requests` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `tag_type_id` bigint NOT NULL,
  `proof_type_id` bigint NOT NULL,
  `proof_media_id` bigint DEFAULT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `reject_reason` varchar(255) DEFAULT NULL,
  `submitted_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` datetime NOT NULL,
  `reviewed_by` bigint DEFAULT NULL,
  `reviewed_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_tagreq_user` (`user_id`),
  KEY `fk_tagreq_tag` (`tag_type_id`),
  KEY `fk_tagreq_proof` (`proof_type_id`),
  KEY `fk_tagreq_media` (`proof_media_id`),
  KEY `fk_tagreq_mod` (`reviewed_by`),
  CONSTRAINT `fk_tagreq_media` FOREIGN KEY (`proof_media_id`) REFERENCES `media` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_tagreq_mod` FOREIGN KEY (`reviewed_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_tagreq_proof` FOREIGN KEY (`proof_type_id`) REFERENCES `tag_proof_types` (`id`),
  CONSTRAINT `fk_tagreq_tag` FOREIGN KEY (`tag_type_id`) REFERENCES `tag_types` (`id`),
  CONSTRAINT `fk_tagreq_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_tagreq_status` CHECK ((`status` in ('PENDING','APPROVED','REJECTED','EXPIRED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Tag thành viên đang có.
CREATE TABLE `user_tags` (
  `user_id` bigint NOT NULL,
  `tag_type_id` bigint NOT NULL,
  `request_id` bigint DEFAULT NULL,
  `granted_by` bigint NOT NULL,
  `granted_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_at` datetime DEFAULT NULL,
  PRIMARY KEY (`user_id`,`tag_type_id`),
  KEY `fk_usertag_tag` (`tag_type_id`),
  KEY `fk_usertag_request` (`request_id`),
  KEY `fk_usertag_granter` (`granted_by`),
  CONSTRAINT `fk_usertag_granter` FOREIGN KEY (`granted_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_usertag_request` FOREIGN KEY (`request_id`) REFERENCES `tag_requests` (`id`),
  CONSTRAINT `fk_usertag_tag` FOREIGN KEY (`tag_type_id`) REFERENCES `tag_types` (`id`),
  CONSTRAINT `fk_usertag_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [DANH MỤC] Hạng theo điểm (Người mới, Người chỉ đường, Senpai tin cậy).
CREATE TABLE `ranks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(60) NOT NULL,
  `min_points` int NOT NULL,
  `featured_bonus` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `name` (`name`),
  UNIQUE KEY `min_points` (`min_points`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Lịch sử cộng / trừ điểm hạng.
CREATE TABLE `point_transactions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `delta` int NOT NULL,
  `reason` varchar(40) NOT NULL,
  `ref_type` varchar(20) DEFAULT NULL,
  `ref_id` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_points_user` (`user_id`,`created_at`),
  CONSTRAINT `fk_points_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Lịch sử xu (nhiệm vụ, đổi xu lấy điểm).
CREATE TABLE `coin_transactions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `delta` int NOT NULL,
  `reason` varchar(30) NOT NULL,
  `title` varchar(160) NOT NULL,
  `ref_type` varchar(20) DEFAULT NULL,
  `ref_id` bigint DEFAULT NULL,
  `quest_date` date DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_coin_ref` (`user_id`,`reason`,`ref_type`,`ref_id`),
  KEY `idx_coin_user` (`user_id`,`created_at`),
  KEY `idx_coin_user_day` (`user_id`,`quest_date`),
  CONSTRAINT `fk_coin_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 4. Ảnh/video, kiểm duyệt, báo cáo
-- =====================================================================================================================

-- [CHÍNH] Ảnh/video người dùng tải lên (đã quét).
CREATE TABLE `media` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `owner_id` bigint NOT NULL,
  `media_type` varchar(10) NOT NULL,
  `storage_key` varchar(500) NOT NULL,
  `mime_type` varchar(50) NOT NULL,
  `size_bytes` bigint NOT NULL,
  `duration_sec` smallint DEFAULT NULL,
  `width` int DEFAULT NULL,
  `height` int DEFAULT NULL,
  `scan_status` varchar(20) NOT NULL DEFAULT 'PROCESSING',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `storage_key` (`storage_key`),
  KEY `fk_media_owner` (`owner_id`),
  CONSTRAINT `fk_media_owner` FOREIGN KEY (`owner_id`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_media_duration` CHECK ((`duration_sec` <= 30)),
  CONSTRAINT `ck_media_scan` CHECK ((`scan_status` in ('PROCESSING','PASSED','REJECTED'))),
  CONSTRAINT `ck_media_type` CHECK ((`media_type` in ('IMAGE','VIDEO')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Ảnh/video gắn vào bài viết hoặc review (thay blog_media, review_media).
CREATE TABLE `content_media` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `blog_id` bigint DEFAULT NULL,
  `review_id` bigint DEFAULT NULL,
  `media_id` bigint NOT NULL,
  `sort_order` smallint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_cmedia_blog` (`blog_id`,`media_id`),
  UNIQUE KEY `uq_cmedia_review` (`review_id`,`media_id`),
  KEY `ix_cmedia_media` (`media_id`),
  CONSTRAINT `fk_cmedia_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_cmedia_media` FOREIGN KEY (`media_id`) REFERENCES `media` (`id`),
  CONSTRAINT `fk_cmedia_review` FOREIGN KEY (`review_id`) REFERENCES `reviews` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_cmedia_owner` CHECK ((((`blog_id` is not null) + (`review_id` is not null)) = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Kết quả quét từ khóa, OpenAI, Gemini.
CREATE TABLE `moderation_scans` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `target_type` varchar(20) NOT NULL,
  `target_id` bigint NOT NULL,
  `engine` varchar(20) NOT NULL,
  `result` varchar(10) NOT NULL,
  `detail` json DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_scans_target` (`target_type`,`target_id`),
  CONSTRAINT `ck_scan_engine` CHECK ((`engine` in ('KEYWORD','OPENAI','GEMINI'))),
  CONSTRAINT `ck_scan_result` CHECK ((`result` in ('PASS','FLAG','ERROR'))),
  CONSTRAINT `ck_scan_target` CHECK ((`target_type` in ('REVIEW','BLOG','COMMENT','MEDIA')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [DANH MỤC] Từ khóa cấm.
CREATE TABLE `banned_keywords` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `keyword` varchar(100) NOT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `keyword` (`keyword`),
  KEY `fk_kw_creator` (`created_by`),
  CONSTRAINT `fk_kw_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [DANH MỤC] Lý do báo cáo, từ chối ghim, gỡ địa điểm, báo cáo địa điểm.
CREATE TABLE `reason_options` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `scope` varchar(20) NOT NULL,
  `label` varchar(120) NOT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `is_active` tinyint(1) NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_reason` (`scope`,`label`),
  CONSTRAINT `ck_reason_scope` CHECK ((`scope` in ('REPORT','ACADEMIC_REPORT','PIN_REJECT','PLACE_REMOVE','PLACE_REPORT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Hồ sơ báo cáo của một đối tượng (bài, bình luận, review, mẫu câu, tin nhắn, địa điểm).
CREATE TABLE `report_cases` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `target_type` varchar(20) NOT NULL,
  `target_id` bigint NOT NULL,
  `handler_role` varchar(20) NOT NULL,
  `report_count` int NOT NULL DEFAULT '0',
  `priority` varchar(10) NOT NULL DEFAULT 'NORMAL',
  `status` varchar(20) NOT NULL DEFAULT 'OPEN',
  `decision` varchar(20) DEFAULT NULL,
  `decision_note` varchar(500) DEFAULT NULL,
  `handled_by` bigint DEFAULT NULL,
  `handled_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `open_flag` tinyint GENERATED ALWAYS AS ((case when (`status` = 'OPEN') then 1 end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_open_case` (`target_type`,`target_id`,`open_flag`),
  KEY `fk_case_handler` (`handled_by`),
  CONSTRAINT `fk_case_handler` FOREIGN KEY (`handled_by`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_case_decision` CHECK ((`decision` in ('KEEP','REMOVE','CORRECTED'))),
  CONSTRAINT `ck_case_handler` CHECK ((`handler_role` in ('MODERATOR','ACADEMIC_MANAGER'))),
  CONSTRAINT `ck_case_priority` CHECK ((`priority` in ('NORMAL','URGENT'))),
  CONSTRAINT `ck_case_status` CHECK ((`status` in ('OPEN','RESOLVED'))),
  CONSTRAINT `ck_case_target` CHECK ((`target_type` in ('REVIEW','BLOG','COMMENT','PHRASE','MESSAGE','PLACE_CLOSED','PLACE_INFO')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Từng lượt báo cáo của thành viên; giữ cả chứng cứ tin nhắn mã hóa.
CREATE TABLE `reports` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `case_id` bigint NOT NULL,
  `reporter_id` bigint NOT NULL,
  `reason_id` bigint NOT NULL,
  `note` varchar(500) DEFAULT NULL,
  `is_false` tinyint(1) DEFAULT NULL,
  `evidence_message_id` bigint DEFAULT NULL,
  `evidence_plaintext` mediumtext,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_report_once` (`case_id`,`reporter_id`),
  KEY `fk_report_reporter` (`reporter_id`),
  KEY `fk_report_reason` (`reason_id`),
  KEY `fk_report_evidence` (`evidence_message_id`),
  CONSTRAINT `fk_report_case` FOREIGN KEY (`case_id`) REFERENCES `report_cases` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_report_evidence` FOREIGN KEY (`evidence_message_id`) REFERENCES `chat_messages` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_report_reason` FOREIGN KEY (`reason_id`) REFERENCES `reason_options` (`id`),
  CONSTRAINT `fk_report_reporter` FOREIGN KEY (`reporter_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 5. Bản đồ, review, sự kiện
-- =====================================================================================================================

-- [DANH MỤC] Danh mục địa điểm; osm_tags = các thẻ OpenStreetMap rơi vào danh mục.
CREATE TABLE `place_categories` (
  `id` varchar(20) NOT NULL,
  `name_vi` varchar(80) NOT NULL,
  `icon` varchar(50) NOT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `osm_tags` json DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Địa điểm (OSM, nhóm, Moderator, ghim của thành viên).
CREATE TABLE `places` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `google_place_id` varchar(255) DEFAULT NULL,
  `osm_id` varchar(30) DEFAULT NULL,
  `name_vi` varchar(160) NOT NULL,
  `name_ja` varchar(160) DEFAULT NULL,
  `name_en` varchar(160) DEFAULT NULL,
  `category_id` varchar(20) NOT NULL,
  `area_id` bigint DEFAULT NULL,
  `address` varchar(255) DEFAULT NULL,
  `lat` decimal(9,6) DEFAULT NULL,
  `lng` decimal(9,6) DEFAULT NULL,
  `source` varchar(20) NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `is_closed` tinyint(1) NOT NULL DEFAULT '0',
  `closed_at` datetime DEFAULT NULL,
  `reject_reason` varchar(255) DEFAULT NULL,
  `removed_reason` varchar(255) DEFAULT NULL,
  `merged_into_id` bigint DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `reviewed_by` bigint DEFAULT NULL,
  `reviewed_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `google_place_id` (`google_place_id`),
  UNIQUE KEY `uq_places_osm` (`osm_id`),
  KEY `idx_places_status_cat` (`status`,`category_id`),
  KEY `fk_places_cat` (`category_id`),
  KEY `fk_places_area` (`area_id`),
  KEY `fk_places_merged` (`merged_into_id`),
  KEY `fk_places_creator` (`created_by`),
  KEY `fk_places_reviewer` (`reviewed_by`),
  CONSTRAINT `fk_places_area` FOREIGN KEY (`area_id`) REFERENCES `areas` (`id`),
  CONSTRAINT `fk_places_cat` FOREIGN KEY (`category_id`) REFERENCES `place_categories` (`id`),
  CONSTRAINT `fk_places_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_places_merged` FOREIGN KEY (`merged_into_id`) REFERENCES `places` (`id`),
  CONSTRAINT `fk_places_reviewer` FOREIGN KEY (`reviewed_by`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_places_merged` CHECK (((`status` = 'MERGED') = (`merged_into_id` is not null))),
  CONSTRAINT `ck_places_position` CHECK (((`google_place_id` is not null) or ((`lat` is not null) and (`lng` is not null)))),
  CONSTRAINT `ck_places_source` CHECK ((`source` in ('GOOGLE','OSM','TEAM','USER','MODERATOR'))),
  CONSTRAINT `ck_places_status` CHECK ((`status` in ('PENDING','ACTIVE','REJECTED','REMOVED','MERGED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Lịch sử địa điểm: tạo, duyệt, sửa, gộp, đánh dấu không trùng…
CREATE TABLE `place_history` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `place_id` bigint NOT NULL,
  `action` varchar(30) NOT NULL,
  `actor_id` bigint NOT NULL,
  `detail` json DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_phist_place` (`place_id`),
  KEY `fk_phist_actor` (`actor_id`),
  CONSTRAINT `fk_phist_actor` FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_phist_place` FOREIGN KEY (`place_id`) REFERENCES `places` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_phist_action` CHECK ((`action` in ('CREATED','APPROVED','REJECTED','EDITED','CLOSED','REOPENED','REMOVED','RESTORED','MERGED','REPORTS_HANDLED','NOT_DUPLICATE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Review địa điểm hoặc sự kiện.
CREATE TABLE `reviews` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `author_id` bigint NOT NULL,
  `place_id` bigint DEFAULT NULL,
  `event_id` bigint DEFAULT NULL,
  `event_year` smallint DEFAULT NULL,
  `rating` tinyint NOT NULL,
  `content` varchar(2000) NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PROCESSING',
  `is_edited` tinyint(1) NOT NULL DEFAULT '0',
  `removed_reason` varchar(255) DEFAULT NULL,
  `removed_at` datetime DEFAULT NULL,
  `purge_at` datetime DEFAULT NULL,
  `like_count` int NOT NULL DEFAULT '0',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_review_place` (`author_id`,`place_id`),
  UNIQUE KEY `uq_review_event` (`author_id`,`event_id`,`event_year`),
  KEY `idx_reviews_place` (`place_id`,`status`),
  KEY `idx_reviews_event` (`event_id`,`event_year`),
  KEY `idx_reviews_purge` (`purge_at`),
  CONSTRAINT `fk_reviews_author` FOREIGN KEY (`author_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_reviews_event` FOREIGN KEY (`event_id`) REFERENCES `events` (`id`),
  CONSTRAINT `fk_reviews_place` FOREIGN KEY (`place_id`) REFERENCES `places` (`id`),
  CONSTRAINT `ck_reviews_rating` CHECK ((`rating` between 1 and 5)),
  CONSTRAINT `ck_reviews_status` CHECK ((`status` in ('PROCESSING','PUBLISHED','REJECTED','HIDDEN','REMOVED'))),
  CONSTRAINT `ck_reviews_target` CHECK (((`place_id` is null) <> (`event_id` is null))),
  CONSTRAINT `ck_reviews_year` CHECK (((`event_id` is null) or (`event_year` is not null)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Lễ hội và sự kiện do Moderator đăng.
CREATE TABLE `events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(160) NOT NULL,
  `cover_media_id` bigint DEFAULT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `location_name` varchar(160) NOT NULL,
  `lat` decimal(9,6) DEFAULT NULL,
  `lng` decimal(9,6) DEFAULT NULL,
  `cost_note` varchar(120) DEFAULT NULL,
  `tip` varchar(500) DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_events_dates` (`start_date`,`end_date`),
  KEY `fk_events_cover` (`cover_media_id`),
  KEY `fk_events_creator` (`created_by`),
  CONSTRAINT `fk_events_cover` FOREIGN KEY (`cover_media_id`) REFERENCES `media` (`id`),
  CONSTRAINT `fk_events_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_events_dates` CHECK ((`end_date` >= `start_date`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 6. Cộng đồng: Blog, Hỏi-Đáp
-- =====================================================================================================================

-- [DANH MỤC] Mọi danh mục chủ đề: BLOG, LEARN (Nhật ngữ), FAQ, GUIDE (Cẩm nang), STAGE (4 giai đoạn).
CREATE TABLE `topics` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `scope` varchar(10) NOT NULL,
  `code` varchar(30) DEFAULT NULL,
  `name` varchar(120) NOT NULL,
  `icon` varchar(50) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `is_active` tinyint(1) NOT NULL DEFAULT '1',
  `is_other` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_topic_name` (`scope`,`name`),
  UNIQUE KEY `uq_topic_code` (`scope`,`code`),
  CONSTRAINT `ck_topic_code` CHECK (((`scope` = 'BLOG') or (`code` is not null))),
  CONSTRAINT `ck_topic_scope` CHECK ((`scope` in ('BLOG','LEARN','FAQ','GUIDE','STAGE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Chủ đề của bài viết / câu hỏi và của mẫu câu.
CREATE TABLE `topic_links` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `topic_id` bigint NOT NULL,
  `blog_id` bigint DEFAULT NULL,
  `phrase_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_tlink_blog` (`blog_id`,`topic_id`),
  UNIQUE KEY `uq_tlink_phrase` (`phrase_id`,`topic_id`),
  KEY `ix_tlink_topic` (`topic_id`),
  CONSTRAINT `fk_tlink_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_tlink_phrase` FOREIGN KEY (`phrase_id`) REFERENCES `phrases` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_tlink_topic` FOREIGN KEY (`topic_id`) REFERENCES `topics` (`id`),
  CONSTRAINT `ck_tlink_target` CHECK ((((`blog_id` is not null) + (`phrase_id` is not null)) = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Bài viết (POST) và câu hỏi (QA).
CREATE TABLE `blogs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `author_id` bigint NOT NULL,
  `blog_type` varchar(10) NOT NULL DEFAULT 'POST',
  `title` varchar(200) NOT NULL,
  `content` mediumtext NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PROCESSING',
  `is_pinned` tinyint(1) NOT NULL DEFAULT '0',
  `best_comment_id` bigint DEFAULT NULL,
  `is_edited` tinyint(1) NOT NULL DEFAULT '0',
  `removed_reason` varchar(255) DEFAULT NULL,
  `removed_at` datetime DEFAULT NULL,
  `purge_at` datetime DEFAULT NULL,
  `like_count` int NOT NULL DEFAULT '0',
  `comment_count` int NOT NULL DEFAULT '0',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_blogs_status_created` (`status`,`created_at`),
  KEY `idx_blogs_purge` (`purge_at`),
  KEY `fk_blogs_author` (`author_id`),
  KEY `fk_blogs_best_comment` (`best_comment_id`),
  FULLTEXT KEY `ft_blogs_search` (`title`,`content`) /*!50100 WITH PARSER `ngram` */ ,
  CONSTRAINT `fk_blogs_author` FOREIGN KEY (`author_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_blogs_best_comment` FOREIGN KEY (`best_comment_id`) REFERENCES `comments` (`id`) ON DELETE SET NULL,
  CONSTRAINT `ck_blogs_status` CHECK ((`status` in ('PROCESSING','PUBLISHED','REJECTED','HIDDEN','REMOVED'))),
  CONSTRAINT `ck_blogs_type` CHECK ((`blog_type` in ('POST','QA')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Bình luận, câu trả lời và trả lời lồng nhau.
CREATE TABLE `comments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `blog_id` bigint NOT NULL,
  `author_id` bigint NOT NULL,
  `parent_id` bigint DEFAULT NULL,
  `content` varchar(2000) NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PROCESSING',
  `is_edited` tinyint(1) NOT NULL DEFAULT '0',
  `removed_at` datetime DEFAULT NULL,
  `purge_at` datetime DEFAULT NULL,
  `like_count` int NOT NULL DEFAULT '0',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_comments_blog` (`blog_id`,`created_at`),
  KEY `idx_comments_purge` (`purge_at`),
  KEY `fk_comments_author` (`author_id`),
  KEY `fk_comments_parent` (`parent_id`),
  CONSTRAINT `fk_comments_author` FOREIGN KEY (`author_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_comments_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_comments_parent` FOREIGN KEY (`parent_id`) REFERENCES `comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_comments_status` CHECK ((`status` in ('PROCESSING','PUBLISHED','REJECTED','HIDDEN','REMOVED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Địa điểm liên quan của bài viết / câu hỏi.
CREATE TABLE `blog_place_links` (
  `blog_id` bigint NOT NULL,
  `place_id` bigint NOT NULL,
  PRIMARY KEY (`blog_id`,`place_id`),
  KEY `fk_bplace_place` (`place_id`),
  CONSTRAINT `fk_bplace_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_bplace_place` FOREIGN KEY (`place_id`) REFERENCES `places` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Lượt thích bài viết, bình luận, review.
CREATE TABLE `likes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `blog_id` bigint DEFAULT NULL,
  `comment_id` bigint DEFAULT NULL,
  `review_id` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_like_blog` (`user_id`,`blog_id`),
  UNIQUE KEY `uq_like_comment` (`user_id`,`comment_id`),
  UNIQUE KEY `uq_like_review` (`user_id`,`review_id`),
  KEY `ix_like_blog` (`blog_id`),
  KEY `ix_like_comment` (`comment_id`),
  KEY `ix_like_review` (`review_id`),
  CONSTRAINT `fk_like_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_like_comment` FOREIGN KEY (`comment_id`) REFERENCES `comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_like_review` FOREIGN KEY (`review_id`) REFERENCES `reviews` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_like_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_like_target` CHECK (((((`blog_id` is not null) + (`comment_id` is not null)) + (`review_id` is not null)) = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] "Đã lưu": địa điểm, bài viết / câu hỏi, cẩm nang, mẫu câu.
CREATE TABLE `saved_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `place_id` bigint DEFAULT NULL,
  `blog_id` bigint DEFAULT NULL,
  `guide_id` bigint DEFAULT NULL,
  `phrase_id` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_saved_place` (`user_id`,`place_id`),
  UNIQUE KEY `uq_saved_blog` (`user_id`,`blog_id`),
  UNIQUE KEY `uq_saved_guide` (`user_id`,`guide_id`),
  UNIQUE KEY `uq_saved_phrase` (`user_id`,`phrase_id`),
  KEY `ix_saved_user` (`user_id`,`created_at`),
  KEY `ix_saved_place` (`place_id`),
  KEY `ix_saved_blog` (`blog_id`),
  KEY `ix_saved_guide` (`guide_id`),
  KEY `ix_saved_phrase` (`phrase_id`),
  CONSTRAINT `fk_saved_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_saved_guide` FOREIGN KEY (`guide_id`) REFERENCES `guide_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_saved_phrase` FOREIGN KEY (`phrase_id`) REFERENCES `phrases` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_saved_place` FOREIGN KEY (`place_id`) REFERENCES `places` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_saved_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_saved_target` CHECK ((((((`place_id` is not null) + (`blog_id` is not null)) + (`guide_id` is not null)) + (`phrase_id` is not null)) = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] "Chủ đề quan tâm" (chủ đề BLOG).
CREATE TABLE `user_interest_topics` (
  `user_id` bigint NOT NULL,
  `topic_id` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`,`topic_id`),
  KEY `idx_uit_topic` (`topic_id`),
  CONSTRAINT `fk_uit_topic` FOREIGN KEY (`topic_id`) REFERENCES `topics` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_uit_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 7. Nhật ngữ và nhiệm vụ hằng ngày
-- =====================================================================================================================

-- [CHÍNH] Mẫu câu và từ vựng.
CREATE TABLE `phrases` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `category_id` varchar(20) NOT NULL,
  `kind` varchar(10) NOT NULL,
  `japanese` varchar(200) NOT NULL,
  `romaji` varchar(200) NOT NULL,
  `meaning_vi` varchar(300) NOT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_phrases_cat` (`category_id`),
  KEY `fk_phrases_creator` (`created_by`),
  CONSTRAINT `fk_phrases_cat` FOREIGN KEY (`category_id`) REFERENCES `place_categories` (`id`),
  CONSTRAINT `fk_phrases_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_phrases_kind` CHECK ((`kind` in ('PHRASE','VOCAB')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Thẻ ghi nhớ: Chưa thuộc / Đã thuộc, lần trả lời gần nhất.
CREATE TABLE `user_phrase_marks` (
  `user_id` bigint NOT NULL,
  `phrase_id` bigint NOT NULL,
  `is_learned` tinyint(1) NOT NULL DEFAULT '0',
  `is_learning` tinyint(1) NOT NULL DEFAULT '0',
  `answered_at` datetime(3) DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`,`phrase_id`),
  KEY `fk_mark_phrase` (`phrase_id`),
  KEY `ix_mark_answered` (`user_id`,`answered_at`),
  CONSTRAINT `fk_mark_phrase` FOREIGN KEY (`phrase_id`) REFERENCES `phrases` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_mark_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_mark_card` CHECK (((0 = `is_learned`) or (0 = `is_learning`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Nhiệm vụ của một thành viên trong một ngày.
CREATE TABLE `user_daily_quests` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `quest_date` date NOT NULL,
  `code` varchar(30) NOT NULL,
  `sort_order` tinyint NOT NULL,
  `params` json DEFAULT NULL,
  `title` varchar(160) NOT NULL,
  `target` int NOT NULL,
  `progress` int NOT NULL DEFAULT '0',
  `coins` int NOT NULL DEFAULT '0',
  `completed_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_udq_user_day_code` (`user_id`,`quest_date`,`code`),
  CONSTRAINT `fk_udq_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_udq_progress` CHECK (((`progress` >= 0) and (`progress` <= `target`))),
  CONSTRAINT `ck_udq_target` CHECK ((`target` >= 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Mục đã được tính cho một nhiệm vụ (mỗi mục một lần).
CREATE TABLE `user_quest_items` (
  `user_daily_quest_id` bigint NOT NULL,
  `phrase_id` bigint NOT NULL,
  `counted_at` datetime NOT NULL,
  PRIMARY KEY (`user_daily_quest_id`,`phrase_id`),
  KEY `idx_uqi_phrase` (`phrase_id`),
  CONSTRAINT `fk_uqi_phrase` FOREIGN KEY (`phrase_id`) REFERENCES `phrases` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_uqi_quest` FOREIGN KEY (`user_daily_quest_id`) REFERENCES `user_daily_quests` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Ngày làm xong mọi nhiệm vụ và chuỗi ngày liên tiếp.
CREATE TABLE `user_quest_days` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `quest_date` date NOT NULL,
  `all_done_at` datetime DEFAULT NULL,
  `streak` int DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_uqd_user_day` (`user_id`,`quest_date`),
  CONSTRAINT `fk_uqd_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 8. Cẩm nang
-- =====================================================================================================================

-- [CHÍNH] Bài cẩm nang theo giai đoạn và chủ đề.
CREATE TABLE `guide_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `stage_code` varchar(10) DEFAULT NULL,
  `topic_id` bigint DEFAULT NULL,
  `title` varchar(255) NOT NULL,
  `due_note` varchar(80) DEFAULT NULL,
  `place_id` bigint DEFAULT NULL,
  `blog_id` bigint DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `created_by` bigint DEFAULT NULL,
  `updated_by` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `summary` text,
  `published` tinyint(1) NOT NULL DEFAULT '1',
  `source_url` varchar(2000) DEFAULT NULL,
  `cover_media_id` bigint DEFAULT NULL,
  `deleted_at` datetime DEFAULT NULL,
  `preparation_enabled` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `fk_gitem_place` (`place_id`),
  KEY `fk_gitem_blog` (`blog_id`),
  KEY `fk_gitem_creator` (`created_by`),
  KEY `fk_gitem_updater` (`updated_by`),
  KEY `idx_guide_topic_created` (`stage_code`,`published`,`created_at`),
  KEY `fk_guide_cover` (`cover_media_id`),
  KEY `idx_guide_deleted_published` (`deleted_at`,`published`,`created_at`),
  KEY `idx_guide_topic_status` (`topic_id`,`published`,`created_at`),
  CONSTRAINT `fk_gitem_blog` FOREIGN KEY (`blog_id`) REFERENCES `blogs` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_gitem_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_gitem_place` FOREIGN KEY (`place_id`) REFERENCES `places` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_gitem_updater` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_guide_cover` FOREIGN KEY (`cover_media_id`) REFERENCES `media` (`id`),
  CONSTRAINT `fk_guide_topic` FOREIGN KEY (`topic_id`) REFERENCES `topics` (`id`),
  CONSTRAINT `ck_gitem_stage` CHECK ((`stage_code` in ('PRE','ARR','LEAVE','HOME')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Các mục nội dung của một cẩm nang.
CREATE TABLE `guide_sections` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `guide_id` bigint NOT NULL,
  `sort_order` int NOT NULL,
  `heading` varchar(200) NOT NULL,
  `content` mediumtext NOT NULL,
  `image_url` varchar(2000) DEFAULT NULL,
  `reference_url` varchar(2000) DEFAULT NULL,
  `media_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_guide_section_order` (`guide_id`,`sort_order`),
  KEY `fk_guide_section_media` (`media_id`),
  CONSTRAINT `fk_guide_section` FOREIGN KEY (`guide_id`) REFERENCES `guide_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_guide_section_media` FOREIGN KEY (`media_id`) REFERENCES `media` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Việc của checklist "Hướng dẫn chuẩn bị".
CREATE TABLE `guide_preparation_tasks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `guide_id` bigint NOT NULL,
  `title` varchar(255) NOT NULL,
  `notes` varchar(2000) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_preparation_guide_order` (`guide_id`,`sort_order`),
  CONSTRAINT `fk_preparation_guide` FOREIGN KEY (`guide_id`) REFERENCES `guide_items` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Tiến độ: cẩm nang đã xong hoặc việc đã tick.
CREATE TABLE `guide_progress` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `guide_id` bigint DEFAULT NULL,
  `task_id` bigint DEFAULT NULL,
  `done_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_gp_guide` (`user_id`,`guide_id`),
  UNIQUE KEY `uq_gp_task` (`user_id`,`task_id`),
  KEY `ix_gp_guide` (`guide_id`),
  KEY `ix_gp_task` (`task_id`),
  CONSTRAINT `fk_gp_guide` FOREIGN KEY (`guide_id`) REFERENCES `guide_items` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_gp_task` FOREIGN KEY (`task_id`) REFERENCES `guide_preparation_tasks` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_gp_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_gp_target` CHECK ((((`guide_id` is not null) + (`task_id` is not null)) = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 9. Câu hỏi thường gặp (FAQ)
-- =====================================================================================================================

-- [CHÍNH] Mục FAQ do Moderator viết.
CREATE TABLE `faq_entries` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `question` varchar(300) NOT NULL,
  `answer` mediumtext NOT NULL,
  `topic_id` bigint NOT NULL,
  `published` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `updated_by` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_faq_creator` (`created_by`),
  KEY `fk_faq_updater` (`updated_by`),
  KEY `idx_faq_public_topic` (`published`,`topic_id`,`updated_at`),
  KEY `fk_faq_topic` (`topic_id`),
  CONSTRAINT `fk_faq_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_faq_topic` FOREIGN KEY (`topic_id`) REFERENCES `topics` (`id`),
  CONSTRAINT `fk_faq_updater` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Liên kết, tài liệu đi kèm một mục FAQ.
CREATE TABLE `faq_resources` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `faq_id` bigint NOT NULL,
  `kind` varchar(10) NOT NULL,
  `target_id` bigint DEFAULT NULL,
  `url` varchar(2000) DEFAULT NULL,
  `label` varchar(200) NOT NULL,
  `sort_order` int NOT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_faq_resource` (`faq_id`),
  CONSTRAINT `fk_faq_resource` FOREIGN KEY (`faq_id`) REFERENCES `faq_entries` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_faq_resource` CHECK ((`kind` in ('GUIDE','BLOG','QUESTION','EXTERNAL')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Câu trả lời hay nhất đã dùng cho FAQ (USED, kèm nội dung chép) hoặc đã bỏ qua (SKIPPED).
CREATE TABLE `faq_sources` (
  `question_id` bigint NOT NULL,
  `answer_id` bigint NOT NULL,
  `status` varchar(10) NOT NULL,
  `faq_id` bigint DEFAULT NULL,
  `content` mediumtext,
  `processed_by` bigint NOT NULL,
  `processed_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`question_id`,`answer_id`),
  KEY `ix_fsrc_entry` (`faq_id`),
  KEY `ix_fsrc_answer` (`answer_id`),
  KEY `fk_fsrc_user` (`processed_by`),
  CONSTRAINT `fk_fsrc_answer` FOREIGN KEY (`answer_id`) REFERENCES `comments` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_fsrc_entry` FOREIGN KEY (`faq_id`) REFERENCES `faq_entries` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_fsrc_question` FOREIGN KEY (`question_id`) REFERENCES `blogs` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_fsrc_user` FOREIGN KEY (`processed_by`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_fsrc_entry` CHECK (((`status` = 'USED') = (`faq_id` is not null))),
  CONSTRAINT `ck_fsrc_status` CHECK ((`status` in ('USED','SKIPPED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 10. Tin nhắn
-- =====================================================================================================================

-- [PHỤ THUỘC] Khóa định danh mã hóa đầu cuối của thành viên.
CREATE TABLE `chat_keys` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `public_key` varchar(120) NOT NULL,
  `wrapped_private_key` varchar(1000) NOT NULL,
  `wrap_salt` varchar(64) NOT NULL,
  `wrap_iv` varchar(32) NOT NULL,
  `wrap_iterations` int NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_chat_keys_user` (`user_id`,`revoked_at`),
  CONSTRAINT `fk_chat_key_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Cuộc trò chuyện một-một.
CREATE TABLE `chat_conversations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_low_id` bigint NOT NULL,
  `user_high_id` bigint NOT NULL,
  `started_by` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_chat_pair` (`user_low_id`,`user_high_id`),
  KEY `idx_chat_started` (`started_by`,`created_at`),
  KEY `fk_chat_high` (`user_high_id`),
  CONSTRAINT `fk_chat_high` FOREIGN KEY (`user_high_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_low` FOREIGN KEY (`user_low_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_starter` FOREIGN KEY (`started_by`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_chat_pair` CHECK ((`user_low_id` < `user_high_id`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Trạng thái của từng người trong cuộc trò chuyện (lời mời, đã đọc…).
CREATE TABLE `chat_members` (
  `conversation_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `state` varchar(10) NOT NULL,
  `last_read_id` bigint NOT NULL DEFAULT '0',
  `cleared_id` bigint NOT NULL DEFAULT '0',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `notified_up_to_id` bigint NOT NULL DEFAULT '0',
  `emailed_at` datetime DEFAULT NULL,
  `pushed_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`conversation_id`,`user_id`),
  KEY `idx_chat_members_user` (`user_id`,`state`),
  CONSTRAINT `fk_chat_member_conv` FOREIGN KEY (`conversation_id`) REFERENCES `chat_conversations` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_member_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_chat_member_state` CHECK ((`state` in ('REQUEST','ACCEPTED','DECLINED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [CHÍNH] Tin nhắn (rõ hoặc mã hóa).
CREATE TABLE `chat_messages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `conversation_id` bigint NOT NULL,
  `sender_id` bigint NOT NULL,
  `content` varchar(2000) DEFAULT NULL,
  `ciphertext` mediumtext,
  `iv` varchar(32) DEFAULT NULL,
  `sender_key_id` bigint DEFAULT NULL,
  `recipient_key_id` bigint DEFAULT NULL,
  `franking_tag` char(64) DEFAULT NULL,
  `reply_to_id` bigint DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `edited_at` datetime DEFAULT NULL,
  `recalled_at` datetime DEFAULT NULL,
  `changed_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_chat_messages_conv` (`conversation_id`,`id`),
  KEY `idx_chat_messages_sender` (`sender_id`,`created_at`),
  KEY `idx_chat_messages_changed` (`conversation_id`,`changed_at`),
  KEY `fk_chat_message_reply` (`reply_to_id`),
  KEY `fk_chat_message_sender_key` (`sender_key_id`),
  KEY `fk_chat_message_recipient_key` (`recipient_key_id`),
  CONSTRAINT `fk_chat_message_conv` FOREIGN KEY (`conversation_id`) REFERENCES `chat_conversations` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_message_recipient_key` FOREIGN KEY (`recipient_key_id`) REFERENCES `chat_keys` (`id`),
  CONSTRAINT `fk_chat_message_reply` FOREIGN KEY (`reply_to_id`) REFERENCES `chat_messages` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_chat_message_sender` FOREIGN KEY (`sender_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_message_sender_key` FOREIGN KEY (`sender_key_id`) REFERENCES `chat_keys` (`id`),
  CONSTRAINT `ck_chat_message_body` CHECK (((`content` is not null) or (`ciphertext` is not null) or (`recalled_at` is not null)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Bản cũ của tin nhắn đã sửa.
CREATE TABLE `chat_message_edits` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `message_id` bigint NOT NULL,
  `content` varchar(2000) DEFAULT NULL,
  `ciphertext` mediumtext,
  `iv` varchar(32) DEFAULT NULL,
  `franking_tag` char(64) DEFAULT NULL,
  `replaced_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_chat_edits_message` (`message_id`),
  CONSTRAINT `fk_chat_edit_message` FOREIGN KEY (`message_id`) REFERENCES `chat_messages` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Cảm xúc trên tin nhắn.
CREATE TABLE `chat_reactions` (
  `message_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `emoji` varchar(16) NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`message_id`,`user_id`),
  KEY `fk_chat_reaction_user` (`user_id`),
  CONSTRAINT `fk_chat_reaction_message` FOREIGN KEY (`message_id`) REFERENCES `chat_messages` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_reaction_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Ảnh, video, ghi âm đã mã hóa của tin nhắn.
CREATE TABLE `chat_files` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `conversation_id` bigint NOT NULL,
  `uploader_id` bigint NOT NULL,
  `message_id` bigint DEFAULT NULL,
  `kind` varchar(10) NOT NULL,
  `storage_key` varchar(500) NOT NULL,
  `size_bytes` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `storage_key` (`storage_key`),
  KEY `idx_chat_files_message` (`message_id`),
  KEY `idx_chat_files_uploader` (`uploader_id`,`created_at`),
  KEY `fk_chat_file_conv` (`conversation_id`),
  CONSTRAINT `fk_chat_file_conv` FOREIGN KEY (`conversation_id`) REFERENCES `chat_conversations` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_file_message` FOREIGN KEY (`message_id`) REFERENCES `chat_messages` (`id`) ON DELETE SET NULL,
  CONSTRAINT `fk_chat_file_uploader` FOREIGN KEY (`uploader_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_chat_file_kind` CHECK ((`kind` in ('IMAGE','VIDEO','AUDIO')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [LIÊN KẾT] Thành viên chặn thành viên.
CREATE TABLE `chat_blocks` (
  `blocker_id` bigint NOT NULL,
  `blocked_id` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`blocker_id`,`blocked_id`),
  KEY `idx_chat_blocks_blocked` (`blocked_id`),
  CONSTRAINT `fk_chat_blocked` FOREIGN KEY (`blocked_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_chat_blocker` FOREIGN KEY (`blocker_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_chat_block_self` CHECK ((`blocker_id` <> `blocked_id`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =====================================================================================================================
-- 11. Thông báo và hệ thống
-- =====================================================================================================================

-- [CHÍNH] Thông báo trong ứng dụng.
CREATE TABLE `notifications` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `type` varchar(30) NOT NULL,
  `content` varchar(500) NOT NULL,
  `ref_type` varchar(20) DEFAULT NULL,
  `ref_id` bigint DEFAULT NULL,
  `is_read` tinyint(1) NOT NULL DEFAULT '0',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_notif_user` (`user_id`,`is_read`,`created_at`),
  CONSTRAINT `fk_notif_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [PHỤ THUỘC] Đăng ký Web Push của từng trình duyệt.
CREATE TABLE `push_subscriptions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `endpoint` varchar(1000) NOT NULL,
  `endpoint_hash` char(64) NOT NULL,
  `p256dh` varchar(120) NOT NULL,
  `auth` varchar(48) NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `last_used_at` datetime DEFAULT NULL,
  `failure_count` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `endpoint_hash` (`endpoint_hash`),
  KEY `idx_push_user` (`user_id`),
  CONSTRAINT `fk_push_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [DANH MỤC] Cài đặt hệ thống (Admin).
CREATE TABLE `system_settings` (
  `setting_key` varchar(50) NOT NULL,
  `setting_value` varchar(255) NOT NULL,
  `updated_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`setting_key`),
  KEY `fk_setting_user` (`updated_by`),
  CONSTRAINT `fk_setting_user` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Nhật ký thao tác của nhân viên.
CREATE TABLE `activity_logs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_id` bigint DEFAULT NULL,
  `action` varchar(50) NOT NULL,
  `target_type` varchar(20) DEFAULT NULL,
  `target_id` bigint DEFAULT NULL,
  `old_value` json DEFAULT NULL,
  `new_value` json DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_logs_created` (`created_at`),
  KEY `idx_logs_actor` (`actor_id`),
  KEY `idx_logs_target` (`target_type`,`target_id`),
  CONSTRAINT `fk_log_actor` FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- [NHẬT KÝ] Số lần gọi dịch vụ ngoài mỗi ngày (OSM, Gemini, GSI).
CREATE TABLE `api_usage` (
  `service` varchar(40) NOT NULL,
  `usage_date` date NOT NULL,
  `amount` decimal(12,2) NOT NULL DEFAULT '0.00',
  PRIMARY KEY (`service`,`usage_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET FOREIGN_KEY_CHECKS = 1;

-- Điểm trung bình và số review hiển thị của mỗi địa điểm
CREATE OR REPLACE VIEW v_place_rating AS
SELECT p.id                    AS place_id,
       COUNT(r.id)             AS review_count,
       ROUND(AVG(r.rating), 1) AS avg_rating
FROM places p
LEFT JOIN reviews r ON r.place_id = p.id AND r.status = 'PUBLISHED'
GROUP BY p.id;
