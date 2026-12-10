package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.knowledge.Chunker;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks the questions against the snapshot so the dataset cannot drift from the knowledge base it was written for:
 * every expected source exists, every {@code mustInclude} fact stands in one of them, the categories, answer types and
 * follow-ups are consistent. Returns the problems found (empty = valid); the runner refuses to spend requests on an
 * invalid dataset.
 */
public final class DatasetValidator {

    public static final int MIN_QUESTIONS = 80;
    public static final int MAX_QUESTIONS = 100;
    /** Each category needs this many questions for its row of the report to mean something. */
    public static final int MIN_PER_CATEGORY = 5;
    /** {@code AssistantService.QUESTION_MAX}. */
    public static final int QUESTION_MAX = 500;

    private DatasetValidator() {
    }

    public static List<String> problems(EvalDataset dataset, EvalSnapshot snapshot) {
        List<String> problems = new ArrayList<>();
        Map<String, String> foldedDocuments = foldedDocuments(snapshot);
        List<EvalDataset.Question> questions = dataset.questions();
        if (questions.size() < MIN_QUESTIONS || questions.size() > MAX_QUESTIONS) {
            problems.add("The dataset holds " + questions.size() + " questions, not " + MIN_QUESTIONS + "–"
                    + MAX_QUESTIONS + ".");
        }
        Set<String> ids = new HashSet<>();
        Map<EvalDataset.Category, Integer> perCategory = new EnumMap<>(EvalDataset.Category.class);
        for (int i = 0; i < questions.size(); i++) {
            EvalDataset.Question q = questions.get(i);
            String name = q.id() == null || q.id().isBlank() ? "#" + (i + 1) : q.id();
            if (q.id() == null || q.id().isBlank()) {
                problems.add(name + ": no id.");
            } else if (!ids.add(q.id())) {
                problems.add(name + ": the id is used twice.");
            }
            check(name, q, foldedDocuments, problems);
            if (q.category() != null) {
                perCategory.merge(q.category(), 1, Integer::sum);
            }
        }
        for (EvalDataset.Category category : EvalDataset.Category.values()) {
            int count = perCategory.getOrDefault(category, 0);
            if (count < MIN_PER_CATEGORY) {
                problems.add("Category " + category + " has " + count + " questions, fewer than " + MIN_PER_CATEGORY
                        + ".");
            }
        }
        return problems;
    }

    private static void check(String name, EvalDataset.Question q, Map<String, String> documents,
                              List<String> problems) {
        if (q.category() == null) {
            problems.add(name + ": unknown category.");
        }
        String question = EvalText.normalizeQuestion(q.question());
        int length = question.codePointCount(0, question.length());
        if (length < 2 || length > QUESTION_MAX) {
            problems.add(name + ": the question needs 2–" + QUESTION_MAX + " characters.");
        }
        if (q.hasPrevious()) {
            String previous = EvalText.normalizeQuestion(q.previous());
            int previousLength = previous.codePointCount(0, previous.length());
            if (previousLength < 2 || previousLength > QUESTION_MAX) {
                problems.add(name + ": the question before it needs 2–" + QUESTION_MAX + " characters.");
            }
        }
        boolean answered = EvalDataset.ANSWERED.equals(q.expectedAnswerType());
        if (!answered && !EvalDataset.NOT_FOUND.equals(q.expectedAnswerType())) {
            problems.add(name + ": expectedAnswerType must be ANSWERED or NOT_FOUND.");
        }
        if (q.category() != null && q.category().answerable() != answered) {
            problems.add(name + ": a " + q.category() + " question expects "
                    + (q.category().answerable() ? "ANSWERED" : "NOT_FOUND") + ".");
        }
        if (answered && (q.expectedSources().isEmpty() || q.mustInclude().isEmpty())) {
            problems.add(name + ": an answered question needs expectedSources and mustInclude.");
        }
        if (!answered && (!q.expectedSources().isEmpty() || !q.mustInclude().isEmpty())) {
            problems.add(name + ": a NOT_FOUND question has no expectedSources or mustInclude.");
        }
        if (q.category() == EvalDataset.Category.EMERGENCY && !q.expectedEmergency()) {
            problems.add(name + ": an EMERGENCY question expects expectedEmergency true.");
        }
        boolean followUp = q.category() == EvalDataset.Category.FOLLOW_UP;
        boolean hasPrevious = q.hasPrevious();
        if (followUp && !hasPrevious) {
            problems.add(name + ": a FOLLOW_UP question needs 'previous'.");
        }
        if (!followUp && hasPrevious) {
            problems.add(name + ": only FOLLOW_UP questions have 'previous'.");
        }
        Set<String> seen = new HashSet<>();
        for (String source : q.expectedSources()) {
            if (!seen.add(source)) {
                problems.add(name + ": " + source + " is listed twice.");
            }
            if (!documents.containsKey(source)) {
                problems.add(name + ": " + source + " is not in the snapshot.");
            }
        }
        for (String fact : q.mustInclude()) {
            if (EvalText.fold(fact).isBlank()) {
                problems.add(name + ": an empty mustInclude fact.");
                continue;
            }
            boolean found = q.expectedSources().stream().map(documents::get)
                    .anyMatch(text -> text != null && EvalText.holds(text, fact));
            if (!found) {
                problems.add(name + ": \"" + fact + "\" stands in none of " + q.expectedSources() + ".");
            }
        }
        for (String text : q.mustNotInclude()) {
            if (EvalText.fold(text).isBlank()) {
                problems.add(name + ": an empty mustNotInclude text.");
            }
        }
    }

    /** Each document's title, headings and passages, folded ({@link EvalText#fold}). */
    static Map<String, String> foldedDocuments(EvalSnapshot snapshot) {
        Map<String, String> folded = new HashMap<>();
        snapshot.documentsByKey().forEach((key, document) -> folded.put(key, EvalText.fold(text(document))));
        return folded;
    }

    private static String text(Chunker.Document document) {
        StringBuilder text = new StringBuilder(document.title() == null ? "" : document.title());
        for (Chunker.Chunk chunk : document.chunks()) {
            text.append('\n').append(chunk.heading() == null ? "" : chunk.heading())
                    .append('\n').append(chunk.content());
        }
        return text.toString();
    }
}
