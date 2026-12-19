-- K9 (docs/database/rut-gon-50-bang/README.md section 4.4): every photo or video belongs to at most one post/question
-- or one review, so `media` takes over `blog_media` and `review_media` (columns blog_id, review_id, sort_order).
-- EXPAND step only: the two old tables stay until no running code reads them; they are dropped by
-- docs/database/rut-gon-50-bang/contract/K9.sql after the new code is deployed. `chat_files` is not touched (plan B).
--
-- Why ON DELETE SET NULL (not the CASCADE of an exclusive arc, DECISIONS K9): deleting a post or review must keep its
-- media rows, as blog_media/review_media did (the link row went, the media row stayed): MediaService.discard marks them
-- deleted and keeps them "so moderation history still points somewhere" (moderation_scans target MEDIA), UC-13 /
-- TC-1.7-02 / TC-1.16-04 expect the rows marked deleted, and EventReviewService.delete deletes the review before it
-- discards the files. Event covers, guide images and tag proofs point at media from their own tables, so a media row
-- may belong to no post and no review (link_count 0): "at most one owner", not "exactly one".
-- Why the virtual column: MySQL refuses a CHECK on a column whose foreign key action is SET NULL (error 3823), so
-- "at most one owner" is checked on link_count, a VIRTUAL column computed from both (MySQL 8.0.46: the CHECK holds on
-- INSERT and UPDATE, error 3819, and SET NULL still works). Code never reads link_count.

ALTER TABLE media
  ADD COLUMN blog_id     BIGINT   NULL AFTER owner_id,
  ADD COLUMN review_id   BIGINT   NULL AFTER blog_id,
  ADD COLUMN sort_order  SMALLINT NOT NULL DEFAULT 0 AFTER review_id,
  ADD COLUMN link_count  TINYINT AS ((blog_id IS NOT NULL) + (review_id IS NOT NULL)) VIRTUAL,
  ADD INDEX idx_media_blog (blog_id, sort_order),
  ADD INDEX idx_media_review (review_id, sort_order),
  ADD CONSTRAINT fk_media_blog   FOREIGN KEY (blog_id)   REFERENCES blogs(id)   ON DELETE SET NULL,
  ADD CONSTRAINT fk_media_review FOREIGN KEY (review_id) REFERENCES reviews(id) ON DELETE SET NULL,
  ADD CONSTRAINT ck_media_link CHECK (link_count <= 1);

-- Copy the post links. blog_media's key was (blog_id, media_id), so one file could sit on several posts; no code does
-- that (every file is uploaded for one post: BlogWriteService), only hand-made test rows did. Such a file keeps the
-- lowest blog_id (a fixed, repeatable choice, DECISIONS K9) and that link's sort_order; the other links are dropped.
-- Links to files already marked deleted (rejected by the scan) are copied too, as blog_media kept them.
UPDATE media m
JOIN (SELECT media_id, MIN(blog_id) AS blog_id FROM blog_media GROUP BY media_id) first_post ON first_post.media_id = m.id
JOIN blog_media l ON l.media_id = first_post.media_id AND l.blog_id = first_post.blog_id
SET m.blog_id = l.blog_id, m.sort_order = l.sort_order
WHERE m.blog_id IS NULL AND m.review_id IS NULL;

-- Copy the review links (place and event reviews). Same rule: a file on several reviews keeps the lowest review id (a
-- fixed, repeatable choice); a file that is on a post and on a review (never made by the code) stays with the post
-- copied above.
UPDATE media m
JOIN (SELECT media_id, MIN(review_id) AS review_id FROM review_media GROUP BY media_id) first_review
  ON first_review.media_id = m.id
JOIN review_media l ON l.media_id = first_review.media_id AND l.review_id = first_review.review_id
SET m.review_id = l.review_id, m.sort_order = l.sort_order
WHERE m.blog_id IS NULL AND m.review_id IS NULL;
