package com.sep490.vsa.feature.assistant.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The measures of the evaluation, without Spring or a database:
 * <ul>
 *   <li>rank = 1-based position of the first passage that belongs to an expected document (0 = none in the list);</li>
 *   <li>hit@k = share of questions whose rank is 1…k; MRR = mean of 1 / rank (0 when not found);</li>
 *   <li>the sweep of the vector threshold: for each value, how many questions the knowledge base answers would be
 *       answered (confident) and how many it does not answer would be answered anyway.</li>
 * </ul>
 */
public final class RetrievalMetrics {

    private RetrievalMetrics() {
    }

    /** 1-based rank of the first key in {@code expected}, 0 when none of {@code ranked} is. */
    public static int firstRelevantRank(List<String> ranked, Collection<String> expected) {
        for (int i = 0; i < ranked.size(); i++) {
            if (expected.contains(ranked.get(i))) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Share of ranks within 1…k (0 for an empty list). */
    public static double hitRate(List<Integer> ranks, int k) {
        if (ranks.isEmpty()) {
            return 0;
        }
        long hits = ranks.stream().filter(r -> r != null && r >= 1 && r <= k).count();
        return (double) hits / ranks.size();
    }

    /** Mean reciprocal rank (0 for an empty list; a rank of 0 counts 0). */
    public static double meanReciprocalRank(List<Integer> ranks) {
        if (ranks.isEmpty()) {
            return 0;
        }
        double sum = 0;
        for (Integer rank : ranks) {
            if (rank != null && rank >= 1) {
                sum += 1.0 / rank;
            }
        }
        return sum / ranks.size();
    }

    /** Nearest-rank percentile ({@code p} in 0–100) of the values; 0 for an empty list. */
    public static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(null);
        int rank = (int) Math.ceil(Math.max(0, Math.min(100, p)) / 100.0 * sorted.size());
        return sorted.get(Math.max(0, rank - 1));
    }

    /** Threshold values from {@code from} to {@code to} (inclusive) by {@code step}, rounded to 2 decimals. */
    public static List<Double> thresholds(double from, double to, double step) {
        List<Double> values = new ArrayList<>();
        int steps = (int) Math.round((to - from) / step);
        for (int i = 0; i <= steps; i++) {
            values.add(Math.round((from + i * step) * 100) / 100.0);
        }
        return values;
    }

    /**
     * One question of the sweep, as the assistant's own search (top 5) saw it.
     *
     * @param inKnowledgeBase the knowledge base answers it
     * @param vectorSearch    the vector search ran (mode HYBRID)
     * @param bestCosine      best cosine similarity of the 5 passages
     * @param bestCoverage    best keyword coverage of the 5 passages (with a word pair of the question)
     * @param relevantInTop5  an expected document is among the 5 passages
     */
    public record SweepInput(boolean inKnowledgeBase, boolean vectorSearch, double bestCosine, double bestCoverage,
                             boolean relevantInTop5) {
    }

    /**
     * One threshold: {@code inKbConfident} of {@code inKb} answerable questions would be answered ({@code inKbUseful}
     * of them with an expected document among the passages), {@code outKbConfident} of {@code outKb} unanswerable
     * ones would be answered anyway.
     */
    public record SweepRow(double threshold, int inKb, int inKbConfident, int inKbUseful, int outKb,
                           int outKbConfident) {

        public double recall() {
            return inKb == 0 ? 0 : (double) inKbConfident / inKb;
        }

        public double usefulRecall() {
            return inKb == 0 ? 0 : (double) inKbUseful / inKb;
        }

        public double falseConfidentRate() {
            return outKb == 0 ? 0 : (double) outKbConfident / outKb;
        }

        /** Youden's J: useful recall minus the false-confident rate. */
        public double score() {
            return usefulRecall() - falseConfidentRate();
        }
    }

    /**
     * The confident rule of {@code KnowledgeSearchEngine} for each threshold: best cosine ≥ threshold (when the vector
     * search ran) or best keyword coverage ≥ {@code minKeywordCoverage}.
     */
    public static List<SweepRow> sweep(List<SweepInput> inputs, double minKeywordCoverage, List<Double> thresholds) {
        List<SweepRow> rows = new ArrayList<>();
        for (double threshold : thresholds) {
            int inKb = 0;
            int inKbConfident = 0;
            int inKbUseful = 0;
            int outKb = 0;
            int outKbConfident = 0;
            for (SweepInput input : inputs) {
                boolean confident = input.vectorSearch() && input.bestCosine() >= threshold
                        || input.bestCoverage() >= minKeywordCoverage;
                if (input.inKnowledgeBase()) {
                    inKb++;
                    if (confident) {
                        inKbConfident++;
                        if (input.relevantInTop5()) {
                            inKbUseful++;
                        }
                    }
                } else {
                    outKb++;
                    if (confident) {
                        outKbConfident++;
                    }
                }
            }
            rows.add(new SweepRow(threshold, inKb, inKbConfident, inKbUseful, outKb, outKbConfident));
        }
        return rows;
    }

    /**
     * The row with the best {@link SweepRow#score()}; on a tie the higher threshold (fewer answers outside the
     * knowledge base for the same recall). Null for no rows.
     */
    public static SweepRow recommend(List<SweepRow> rows) {
        SweepRow best = null;
        for (SweepRow row : rows) {
            if (best == null || row.score() > best.score() + 1e-9
                    || Math.abs(row.score() - best.score()) <= 1e-9 && row.threshold() > best.threshold()) {
                best = row;
            }
        }
        return best;
    }
}
