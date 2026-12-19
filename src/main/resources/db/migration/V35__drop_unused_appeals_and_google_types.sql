-- Database slimming, block K1 (docs/database/rut-gon-50-bang/README.md, sections 4.14 and 7): drop the two tables that
-- no code reads or writes any more (checked with git grep at HEAD 8773bdb, 17/12/2026: only comments and V1/V3/V18 name
-- them).
--   appeals                 "Khiếu nại" was dropped by a user decision (CLAUDE.md: no appeals); nothing ever wrote it.
--   category_google_types   Google types → category, used only while places came from Google Maps; OpenStreetMap
--                           places map their tags through category_osm_tags (V4) since then.
-- The other three tables of K1 (featured_snapshots, daily_phrases, web_push_keys) are still read by the code running on
-- senpaioi.com, so they are dropped only by docs/database/rut-gon-50-bang/contract/K1.sql after the new code is
-- deployed (expand → contract).
-- No foreign key, view or trigger points at these two tables; their own foreign keys (fk_appeal_user,
-- fk_appeal_decider, fk_gtype_cat) go with them. IF EXISTS: a database where they are already gone migrates too.
DROP TABLE IF EXISTS appeals;
DROP TABLE IF EXISTS category_google_types;
