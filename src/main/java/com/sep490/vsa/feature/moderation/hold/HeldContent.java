package com.sep490.vsa.feature.moderation.hold;

import java.util.Optional;

/**
 * One sort of content that can be held: how to read it, publish it and refuse it. Each feature brings its own
 * (posts and questions, comments and answers, place reviews, event reviews).
 */
public interface HeldContent {

    /** BLOG, COMMENT or REVIEW ({@link HoldGate}); place and event reviews share REVIEW. */
    String type();

    /**
     * The content as it is now, in any status; empty when it is gone or not of this sort.
     *
     * @param lock its row (a comment: its post, then the comment) stays locked until the transaction ends
     */
    Optional<HeldItem> find(long id, boolean lock);

    /**
     * Makes waiting content public: status, points of a first publication, notifications. Its rows are locked and its
     * hold is settled already.
     *
     * @param announced it was published before: only its author is told, not the people a first publication concerns
     */
    void publish(HeldItem item, boolean announced);

    /**
     * Refuses waiting content and tells its author.
     *
     * @param why what stands after "chưa được đăng", up to its full stop: " vì …." or {@link RefusalText#why}
     */
    void refuse(HeldItem item, String why);
}
