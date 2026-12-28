package com.sep490.vsa.feature.moderation.hold;

import java.time.Instant;
import java.util.List;

/** Request and response bodies of the Moderators' "Chờ duyệt" page ({@code /api/moderator/held}). */
public final class HeldDtos {

    private HeldDtos() {
    }

    /** What the AI thought: PUBLISH, REFUSE or MODERATOR, with one sentence. */
    public record AiHint(String decision, String note) {
    }

    /**
     * @param kind      POST, QA, ANSWER, COMMENT, REVIEW (of a place) or EVENT_REVIEW
     * @param title     the post's or question's title (of the one a comment stands under), or the place's or event's name
     * @param excerpt   the start of the text; empty once the content has changed since it was decided
     * @param why       WORD, ACROSS_SENTENCES or MEDIA
     * @param files     photos and videos attached
     * @param result    null while it waits, then APPROVED or REFUSED
     * @param decidedBy "AI" or the Moderator's name
     */
    public record Item(long id, String kind, String title, String excerpt, String keyword, String why,
                       String authorName, Instant heldAt, int files, boolean edited, AiHint ai, String result,
                       String decidedBy, Instant decidedAt, String reason) {
    }

    /**
     * @param ready        false on a database without V46: nothing is ever held there
     * @param waitingCount everything waiting, whatever kind is shown
     */
    public record HeldPage(boolean ready, List<Item> items, int page, int size, long total, long waitingCount) {
    }

    /** @param type IMAGE or VIDEO */
    public record File(long id, String type, String url) {
    }

    /** @param refusedBefore this member's contents refused before because of a suspicious word */
    public record Author(long id, String name, Instant joinedAt, int refusedBefore) {
    }

    /**
     * {@link Item} with the whole text.
     *
     * @param context the comment being answered; null when there is none
     * @param version what the decision is about; sent back with it
     */
    public record Detail(long id, String kind, String title, String excerpt, String keyword, String why,
                         String authorName, Instant heldAt, int files, boolean edited, AiHint ai, String result,
                         String decidedBy, Instant decidedAt, String reason, String text, String context,
                         List<File> media, Author author, List<String> refuseReasons, String version) {
    }

    public record ApproveRequest(String version) {
    }

    /** @param reason one of {@code refuseReasons}; {@code note} is optional */
    public record RefuseRequest(String version, String reason, String note) {
    }
}
