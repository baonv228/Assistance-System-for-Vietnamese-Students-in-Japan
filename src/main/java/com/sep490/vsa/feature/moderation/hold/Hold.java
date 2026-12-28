package com.sep490.vsa.feature.moderation.hold;

import java.time.Instant;
import java.util.List;

/**
 * One hold: a version of a post, question, comment, answer or review that waits for approval (or waited, once it is
 * decided). Stored as a {@code moderation_scans} row of engine KEYWORD; {@code detail} never holds the text itself.
 *
 * @param type      BLOG, COMMENT or REVIEW ({@link HoldGate})
 * @param state     WAIT_AI, WAIT_MOD, APPROVED, REFUSED or CLOSED
 * @param version   {@code text_hash}: the version of the content this hold is about ({@link HoldGate#version})
 * @param why       WORD, ACROSS_SENTENCES or MEDIA (the word was read in a photo or video)
 * @param files     the photos or videos the word was read in (MEDIA), else empty
 * @param authorId  who wrote it; null on a hold that does not say
 * @param announced the comment was published before, so its first-publication notices went out already
 * @param ai        what the AI thought of this version; null when it was not asked or did not answer
 * @param reason    why it was refused; null unless refused
 * @param decidedBy the Moderator; null on a decided hold = the AI
 */
public record Hold(long id, String type, long targetId, String state, String version, long keywordId, String keyword,
                   String why, List<Long> files, Long authorId, boolean announced, Ai ai, String reason,
                   Long decidedBy, Instant decidedAt, Instant createdAt) {

    static final String WAIT_AI = "WAIT_AI";
    static final String WAIT_MOD = "WAIT_MOD";
    static final String APPROVED = "APPROVED";
    static final String REFUSED = "REFUSED";
    static final String CLOSED = "CLOSED";
    /** {@code why} of a word read in a photo or video. */
    static final String MEDIA = "MEDIA";

    /** @param decision PUBLISH, REFUSE or MODERATOR; {@code note} is for the Moderators only */
    public record Ai(String decision, String note, String model) {
    }

    public boolean waitsForAi() {
        return WAIT_AI.equals(state);
    }

    boolean waitsForModerator() {
        return WAIT_MOD.equals(state);
    }

    boolean open() {
        return waitsForAi() || waitsForModerator();
    }

    boolean inMedia() {
        return MEDIA.equals(why);
    }
}
