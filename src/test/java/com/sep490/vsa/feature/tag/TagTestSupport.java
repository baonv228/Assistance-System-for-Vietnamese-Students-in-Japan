package com.sep490.vsa.feature.tag;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Test helpers for identity tags since V38: a held tag is an APPROVED {@code tag_requests} row ({@link HeldTags}), so
 * tests that used to write a grant row straight into the old grants table write such a row instead (no proof, granted
 * and reviewed by {@code granter}). The granter is a foreign key of the row, so a test that deletes the granting
 * account first calls {@link #deleteTagRows}.
 */
public final class TagTestSupport {

    private TagTestSupport() {
    }

    /** Gives {@code userId} the tag named {@code tagName} (held, APPROVED). */
    public static void grant(JdbcTemplate jdbc, long userId, String tagName, long granter) {
        Long tagId = jdbc.queryForObject("SELECT id FROM tag_types WHERE name = ?", Long.class, tagName);
        grant(jdbc, userId, tagId, granter);
    }

    /** Gives {@code userId} the tag {@code tagId} (held, APPROVED). */
    public static void grant(JdbcTemplate jdbc, long userId, long tagId, long granter) {
        jdbc.update("""
                INSERT INTO tag_requests (user_id, tag_type_id, status, submitted_at, expires_at, reviewed_by,
                                          reviewed_at, granted_by)
                VALUES (?, ?, 'APPROVED', NOW(), NOW(), ?, NOW(), ?)""", userId, tagId, granter, granter);
    }

    /** A grant that ended: a REVOKED row, which never counts as a held tag. */
    public static void grantRevoked(JdbcTemplate jdbc, long userId, long tagId, long granter) {
        jdbc.update("""
                INSERT INTO tag_requests (user_id, tag_type_id, status, submitted_at, expires_at, reviewed_by,
                                          reviewed_at, granted_by, revoked_at)
                VALUES (?, ?, 'REVOKED', NOW(), NOW(), ?, NOW(), ?, NOW())""", userId, tagId, granter, granter);
    }

    /** The first proof type of a tag, from its {@code proof_types} list. */
    public static long firstProofTypeId(JdbcTemplate jdbc, long tagId) {
        Long id = jdbc.queryForObject(
                "SELECT CAST(JSON_EXTRACT(proof_types, '$[0].id') AS UNSIGNED) FROM tag_types WHERE id = ?",
                Long.class, tagId);
        if (id == null) {
            throw new IllegalStateException("Tag " + tagId + " has no proof type");
        }
        return id;
    }

    /** Every tag row of an account: its own requests and grants and the rows it reviewed or granted. */
    public static void deleteTagRows(JdbcTemplate jdbc, long userId) {
        jdbc.update("DELETE FROM tag_requests WHERE user_id = ? OR granted_by = ? OR reviewed_by = ?",
                userId, userId, userId);
    }
}
