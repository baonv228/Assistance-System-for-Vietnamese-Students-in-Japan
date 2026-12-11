package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.FollowUpSearch;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;

/**
 * How the assistant searches a question asked after another one: the evaluation calls the assistant's own public rule
 * ({@link FollowUpSearch}, also used by {@code AssistantService}), so the two can never disagree. {@link #exact()} is
 * always true; it stays for the report, which said whether the rule could be read when it was found by reflection.
 */
public final class FollowUpRule {

    private static final FollowUpRule ASSISTANTS = new FollowUpRule();

    private FollowUpRule() {
    }

    public static FollowUpRule assistants() {
        return ASSISTANTS;
    }

    /** The rule used is the assistant's own (always, since it is called directly). */
    public boolean exact() {
        return true;
    }

    /** {@link FollowUpSearch#looksLikeFollowUp}. */
    public boolean followUp(String question) {
        return FollowUpSearch.looksLikeFollowUp(question);
    }

    /**
     * The text the assistant searches for this question ({@link FollowUpSearch#search}, with the probe's hybrid search
     * of {@link RetrievalEvaluation#TOP_K} passages): the question as stored, the previous one as stored.
     */
    public String query(EvalDataset.Question question, RetrievalEvaluation.Probe probe) {
        String previous = question.hasPrevious() ? EvalText.normalizeQuestion(question.previous()) : null;
        return FollowUpSearch.search(question.asked(), previous,
                text -> probe.hybrid(text, RetrievalEvaluation.TOP_K), FollowUpRule::found).query();
    }

    /** A search as the rule reads it (sure as the assistant's {@code sure}: confident with passages). */
    static FollowUpSearch.Found found(KnowledgeSearchEngine.Outcome outcome) {
        return new FollowUpSearch.Found(outcome.confident() && !outcome.hits().isEmpty(),
                RetrievalEvaluation.keys(outcome.hits()));
    }
}
