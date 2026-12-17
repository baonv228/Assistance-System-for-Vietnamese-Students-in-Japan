package com.sep490.vsa.feature.blog;

import com.sep490.vsa.feature.blog.BlogDetailRepository.CommentRow;

import java.time.Instant;
import java.util.Comparator;
import java.util.function.ToIntFunction;

/**
 * The order of the comments of a post and the answers of a question (BR-CR-05..07, decision of 11/12/2026,
 * {@code docs/contribution/xep-hang-binh-luan.md}), the only place comments are sorted:
 * <ul>
 *   <li>Top level (posts and questions alike): the best answer first, then more "helpful" ratings
 *       ({@link Ratings#helpfulForOrder}), then oldest first, then lowest id.</li>
 *   <li>Replies at every depth: oldest first, then lowest id; never by ratings.</li>
 * </ul>
 * The author's rank or points and the likes never count, and every viewer gets the same order.
 */
final class CommentOrder {

    /** Oldest first (a missing time last), then lowest id: replies, and the tie-break of the top level. */
    static final Comparator<CommentRow> REPLIES = Comparator.comparing(CommentRow::createdAt,
            Comparator.nullsLast(Comparator.<Instant>naturalOrder())).thenComparing(CommentRow::id);

    private CommentOrder() {
    }

    /**
     * @param bestCommentId the best answer while it is shown (null: none, or a post)
     * @param helpful       ratings of 4–5 stars that count for the order (0 for a placeholder or below the minimum)
     */
    static Comparator<CommentRow> topLevel(Long bestCommentId, ToIntFunction<CommentRow> helpful) {
        return Comparator.comparingInt((CommentRow r) -> r.id().equals(bestCommentId) ? 0 : 1)
                .thenComparing(Comparator.comparingInt(helpful).reversed())
                .thenComparing(REPLIES);
    }
}
