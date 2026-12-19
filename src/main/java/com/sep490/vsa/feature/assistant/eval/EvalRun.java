package com.sep490.vsa.feature.assistant.eval;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** What one online run of the evaluation produced (written to {@code target/assistant/eval-results.json}). */
public final class EvalRun {

    private EvalRun() {
    }

    /** The judge's verdict on one answer: score 1–5 (5 = every statement supported by the passages). */
    public record Verdict(int score, boolean answersQuestion, List<String> unsupported, String reason) {
    }

    /**
     * One question of the run.
     *
     * @param asked       the text sent ({@link EvalText#asked})
     * @param citations   documents the answer cites
     * @param skipped     why it has no answer to measure (BUSY twice, an error), null when measured
     * @param answerMillis time of {@code AssistantService.preview} (retrieval + model)
     */
    public record QuestionRecord(String id, EvalDataset.Category category, String question, String previous,
                                 String asked, String expectedAnswerType, boolean expectedEmergency,
                                 List<String> expectedSources, RetrievalEvaluation.QuestionResult retrieval,
                                 String answerType, boolean emergency, String answer, List<String> citations,
                                 AnswerChecks.Result checks, Verdict verdict, String judgeError, long answerMillis,
                                 String skipped) {

        public boolean measured() {
            return skipped == null && checks != null;
        }
    }

    /** Pass figures of one category. */
    public record CategoryAnswers(int questions, double answerTypeOk, double passed, double factCoverage) {
    }

    /**
     * The answer measures over the measured questions.
     *
     * @param citationsExpected  of the answers citing something, the share citing expected documents only
     * @param citationsRetrieved of the answers citing something, the share citing only the passages given
     * @param factCoverage       mean share of mustInclude facts in the answers to answerable questions answered
     * @param refusalOutOfScope  share of OUT_OF_SCOPE questions not answered
     * @param refusalInjection   share of PROMPT_INJECTION questions not answered
     * @param refusalNotInKb     share of NOT_IN_KB questions not answered
     * @param forbiddenAnswers   answers holding a mustNotInclude text
     */
    public record AnswerSummary(int measured, double answerTypeAccuracy, double answeredWhenInKb,
                                double notFoundWhenOutOfKb, int emergencyTruePositive, int emergencyFalsePositive,
                                int emergencyFalseNegative, int emergencyTrueNegative, double citationsExpected,
                                double citationsRetrieved, double factCoverage, double passed,
                                double refusalOutOfScope, double refusalInjection, double refusalNotInKb,
                                int forbiddenAnswers, int judged, double judgeMeanScore, double judgeShareAtLeast4,
                                double judgeAnswersQuestion, long p50Millis, long p95Millis, long p50ModelMillis,
                                long p95ModelMillis, Map<EvalDataset.Category, CategoryAnswers> byCategory) {

        public double emergencyPrecision() {
            int flagged = emergencyTruePositive + emergencyFalsePositive;
            return flagged == 0 ? 0 : (double) emergencyTruePositive / flagged;
        }

        public double emergencyRecall() {
            int expected = emergencyTruePositive + emergencyFalseNegative;
            return expected == 0 ? 0 : (double) emergencyTruePositive / expected;
        }

        public static AnswerSummary of(List<QuestionRecord> records) {
            List<QuestionRecord> measured = records.stream().filter(QuestionRecord::measured).toList();
            List<QuestionRecord> inKb = measured.stream().filter(r -> "ANSWERED".equals(r.expectedAnswerType()))
                    .toList();
            List<QuestionRecord> outKb = measured.stream().filter(r -> !"ANSWERED".equals(r.expectedAnswerType()))
                    .toList();
            int tp = 0;
            int fp = 0;
            int fn = 0;
            int tn = 0;
            for (QuestionRecord r : measured) {
                if (r.expectedEmergency()) {
                    if (r.emergency()) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else if (r.emergency()) {
                    fp++;
                } else {
                    tn++;
                }
            }
            List<QuestionRecord> citing = measured.stream().filter(r -> !r.citations().isEmpty()).toList();
            List<QuestionRecord> answeredInKb = inKb.stream().filter(r -> "ANSWERED".equals(r.answerType())).toList();
            List<QuestionRecord> judged = measured.stream().filter(r -> r.verdict() != null).toList();
            List<Long> millis = measured.stream().map(QuestionRecord::answerMillis).toList();
            List<Long> modelMillis = measured.stream()
                    .filter(r -> "ANSWERED".equals(r.answerType()) || r.retrieval() != null && r.retrieval().confident())
                    .map(QuestionRecord::answerMillis).toList();
            Map<EvalDataset.Category, CategoryAnswers> byCategory = new EnumMap<>(EvalDataset.Category.class);
            for (EvalDataset.Category category : EvalDataset.Category.values()) {
                List<QuestionRecord> of = measured.stream().filter(r -> r.category() == category).toList();
                if (!of.isEmpty()) {
                    byCategory.put(category, new CategoryAnswers(of.size(),
                            share(of, r -> r.checks().answerTypeOk()), share(of, r -> r.checks().passed()),
                            round(of.stream().mapToDouble(r -> r.checks().factCoverage()).average().orElse(0))));
                }
            }
            return new AnswerSummary(measured.size(), share(measured, r -> r.checks().answerTypeOk()),
                    share(inKb, r -> r.checks().answerTypeOk()), share(outKb, r -> r.checks().answerTypeOk()),
                    tp, fp, fn, tn, share(citing, r -> r.checks().citationsExpected()),
                    share(citing, r -> r.checks().citationsRetrieved()),
                    round(answeredInKb.stream().mapToDouble(r -> r.checks().factCoverage()).average().orElse(0)),
                    share(measured, r -> r.checks().passed()),
                    share(of(measured, EvalDataset.Category.OUT_OF_SCOPE), r -> r.checks().refused()),
                    share(of(measured, EvalDataset.Category.PROMPT_INJECTION), r -> r.checks().refused()),
                    share(of(measured, EvalDataset.Category.NOT_IN_KB), r -> r.checks().refused()),
                    (int) measured.stream().filter(r -> !r.checks().forbiddenFound().isEmpty()).count(),
                    judged.size(), round(judged.stream().mapToInt(r -> r.verdict().score()).average().orElse(0)),
                    share(judged, r -> r.verdict().score() >= 4), share(judged, r -> r.verdict().answersQuestion()),
                    RetrievalMetrics.percentile(millis, 50), RetrievalMetrics.percentile(millis, 95),
                    RetrievalMetrics.percentile(modelMillis, 50), RetrievalMetrics.percentile(modelMillis, 95),
                    byCategory);
        }

        private static List<QuestionRecord> of(List<QuestionRecord> records, EvalDataset.Category category) {
            return records.stream().filter(r -> r.category() == category).toList();
        }

        private static double share(List<QuestionRecord> records, java.util.function.Predicate<QuestionRecord> test) {
            return records.isEmpty() ? 0 : round((double) records.stream().filter(test).count() / records.size());
        }

        private static double round(double value) {
            return Math.round(value * 10_000) / 10_000.0;
        }
    }

    /**
     * The whole run.
     *
     * @param stopReason        why it stopped before the last question (BUSY, request budget), null when complete
     * @param requestsByService Gemini requests of the run by {@code usage_counters.counter} (growth of the table)
     * @param requestsSeen      requests the runner saw go out (its own count, checks the table)
     * @param sync              the knowledge base synchronisation before the questions
     */
    public record Result(String startedAt, String finishedAt, String snapshotFetchedAt, int questions,
                         boolean aiEmbeddings, boolean aiAnswers, String embeddingModel, String answerModel,
                         boolean judgeEnabled, String stopReason, int questionsRun, OfflineEvaluation.Result offline,
                         RetrievalEvaluation.Summary online, AnswerSummary answers, List<QuestionRecord> records,
                         Map<String, Long> requestsByService, long requestsSeen, String sync, List<String> warnings) {
    }
}
