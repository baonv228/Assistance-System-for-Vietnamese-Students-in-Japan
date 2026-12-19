package com.sep490.vsa.feature.tag;

/**
 * "The identity tags a member holds", written once (like {@code feature/blog/ActiveAuthors}): a held tag is the
 * APPROVED {@code tag_requests} row, at most one per member and tag ({@code uq_tagreq_active}, V38). A grant that ended
 * ("Xóa tài khoản", a later grant of the same tag) is REVOKED and never counts.
 * <p>
 * Readers: the author tags on Blog, Hỏi-Đáp, Map, events, chat, Home, {@code /reviews}, public profiles and Tôi, the
 * Admin user list and BR-22 ({@code ContentFilter.hasIdentityTag}).
 */
public final class HeldTags {

    /**
     * Held tag rows {@code tr} with their type {@code t}. Callers add {@code AND t.is_active} where the tag's type must
     * still be on (every public place; the member's own profile shows switched-off types too, as before).
     */
    public static final String FROM =
            "tag_requests tr JOIN tag_types t ON t.id = tr.tag_type_id AND tr.status = 'APPROVED'";

    /** A member's tags, oldest grant first (approve writes {@code reviewed_at}, the grant time). */
    public static final String ORDER = "tr.reviewed_at, tr.id";

    private HeldTags() {
    }
}
