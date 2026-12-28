package com.sep490.vsa.feature.moderation.judge;

/**
 * Reads a text that holds a suspicious word and says whether it advertises, offers or teaches the banned thing, or only
 * warns, asks or talks about something else. An opinion only: {@code feature/moderation/hold} decides what to do with it.
 */
public interface TextJudge {

    /** What the judge thinks. {@link #UNAVAILABLE}: no answer (no key, no quota left, an error), so a person decides. */
    enum Decision { PUBLISH, REFUSE, MODERATOR, UNAVAILABLE }

    /**
     * @param kind    POST, QA, ANSWER, COMMENT, REVIEW or EVENT_REVIEW
     * @param title   the title of the post or question; null for the others
     * @param text    what the member wrote
     * @param context what it was written under (the title of the post, the name of the place or event); null when none
     * @param keyword the suspicious word, as the Admin wrote it
     */
    record Question(String kind, String title, String text, String context, String keyword) {
    }

    /**
     * @param note  one short Vietnamese sentence for the Moderator (never shown to the author); null when unavailable
     * @param model the model that answered; null when unavailable
     */
    record Opinion(Decision decision, String note, String model) {

        public static final Opinion UNAVAILABLE = new Opinion(Decision.UNAVAILABLE, null, null);
    }

    /** False without a key: held content then waits for a Moderator at once. */
    boolean available();

    /** Asks outside any transaction. Never throws and never waits long: whatever goes wrong is UNAVAILABLE. */
    Opinion judge(Question question);
}
