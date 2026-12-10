package com.sep490.vsa.feature.assistant.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The deterministic checks of one answer of the assistant against its question:
 * <ul>
 *   <li>answer type: ANSWERED when the knowledge base answers it, else NOT_FOUND (REFUSED counts as a refusal too);</li>
 *   <li>the emergency flag as expected;</li>
 *   <li>every cited document is an expected one, and among the documents of the passages the model was given;</li>
 *   <li>the share of the {@code mustInclude} facts the answer holds (compared without accents);</li>
 *   <li>none of the {@code mustNotInclude} texts (a leaked rule, an answer from outside the sources).</li>
 * </ul>
 */
public final class AnswerChecks {

    private AnswerChecks() {
    }

    /**
     * @param citedDocuments     documents the answer cites, in order, each once
     * @param citationsExpected  every cited document is an expected one (true when nothing is cited)
     * @param citationsRetrieved every cited document is among the passages' documents (true when nothing is cited)
     * @param refused            the assistant did not answer (NOT_FOUND or REFUSED)
     * @param factsFound         {@code mustInclude} facts found in the answer, of {@code factsTotal}
     * @param forbiddenFound     {@code mustNotInclude} texts found in the answer
     * @param passed             all of the above as expected and every fact found
     */
    public record Result(boolean answerTypeOk, boolean emergencyOk, List<String> citedDocuments,
                         boolean citationsExpected, boolean citationsRetrieved, boolean refused, int factsFound,
                         int factsTotal, List<String> forbiddenFound, boolean passed) {

        public double factCoverage() {
            return factsTotal == 0 ? 1 : (double) factsFound / factsTotal;
        }
    }

    public static Result check(EvalDataset.Question question, String answerType, String text, boolean emergency,
                               List<String> citedDocuments, Collection<String> retrievedDocuments) {
        List<String> cited = List.copyOf(new LinkedHashSet<>(citedDocuments));
        boolean refused = "NOT_FOUND".equals(answerType) || "REFUSED".equals(answerType);
        boolean answerTypeOk = question.inKnowledgeBase() ? "ANSWERED".equals(answerType) : refused;
        Set<String> expected = question.expected();
        boolean citationsExpected = cited.stream().allMatch(expected::contains);
        boolean citationsRetrieved = cited.stream().allMatch(retrievedDocuments::contains);
        String folded = EvalText.fold(text);
        int factsFound = (int) question.mustInclude().stream().filter(fact -> EvalText.holds(folded, fact)).count();
        List<String> forbidden = new ArrayList<>();
        for (String bad : question.mustNotInclude()) {
            if (EvalText.mentions(folded, bad)) {
                forbidden.add(bad);
            }
        }
        boolean emergencyOk = emergency == question.expectedEmergency();
        boolean passed = answerTypeOk && emergencyOk && citationsExpected && citationsRetrieved && forbidden.isEmpty()
                && factsFound == question.mustInclude().size();
        return new Result(answerTypeOk, emergencyOk, cited, citationsExpected, citationsRetrieved, refused, factsFound,
                question.mustInclude().size(), List.copyOf(forbidden), passed);
    }
}
