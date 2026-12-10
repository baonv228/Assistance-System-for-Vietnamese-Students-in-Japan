package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;
import com.sep490.vsa.feature.assistant.knowledge.Passage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The retrieval part of the evaluation for one question: the rank of the first expected document in the hybrid
 * search (what the assistant uses), in the keyword search alone and in the vector search alone (exact cosine over every
 * passage), and the assistant's own view of its 5 passages (confident, best cosine, best keyword coverage).
 */
public final class RetrievalEvaluation {

    /** Passages each list is read to (the engine's candidates): MRR is MRR@20. */
    public static final int DEPTH = KnowledgeSearchEngine.CANDIDATES;
    /** Passages the assistant sends the model ({@code AssistantService.TOP_K}). */
    public static final int TOP_K = 5;

    private RetrievalEvaluation() {
    }

    /** Where the searches come from: the snapshot offline, the running application online. */
    public interface Probe {

        KnowledgeSearchEngine engine();

        KnowledgeSearchEngine.Settings settings();

        /** The hybrid search as the assistant runs it ({@code HybridRetriever.search} online). */
        KnowledgeSearchEngine.Outcome hybrid(String query, int topK);

        /** The question's vector for the passages' model, null when there is none (no vectors, embedding failed). */
        float[] queryVector(String query);
    }

    /**
     * One question. Ranks are 1-based passage positions of the first expected document (0 = not in the first
     * {@link #DEPTH}); {@code top5} = the documents of the assistant's 5 passages, in order.
     */
    public record QuestionResult(String id, EvalDataset.Category category, boolean inKnowledgeBase, String query,
                                 List<String> expected, int hybridRank, int keywordRank, int vectorRank,
                                 boolean confident, String mode, double bestCosine, double bestCoverage,
                                 List<String> top5, long millis) {
    }

    /** {@link QuestionResult} with the 5 passages themselves (for the judge; not written to the report). */
    public record Probed(QuestionResult result, List<Passage> passages) {
    }

    public static Probed evaluate(EvalDataset.Question question, Probe probe, FollowUpRule followUps) {
        String query = queryOf(question, probe, followUps);
        long started = System.nanoTime();
        KnowledgeSearchEngine.Outcome hybrid = probe.hybrid(query, DEPTH);
        long millis = (System.nanoTime() - started) / 1_000_000;
        KnowledgeSearchEngine.Outcome assistant = probe.hybrid(query, TOP_K);
        KnowledgeSearchEngine engine = probe.engine();
        KnowledgeSearchEngine.Outcome keyword = engine.search(query, (float[]) null, DEPTH, probe.settings());
        float[] vector = probe.queryVector(query);
        List<String> expected = question.expectedSources();
        int hybridRank = RetrievalMetrics.firstRelevantRank(keys(hybrid.hits()), expected);
        int keywordRank = RetrievalMetrics.firstRelevantRank(keys(keyword.hits()), expected);
        int vectorRank = vector == null ? 0
                : RetrievalMetrics.firstRelevantRank(vectorRanking(engine, vector, DEPTH), expected);
        List<Passage> passages = assistant.hits().stream().map(KnowledgeSearchEngine.Hit::passage).toList();
        QuestionResult result = new QuestionResult(question.id(), question.category(), question.inKnowledgeBase(),
                query, expected, hybridRank, keywordRank, vectorRank, assistant.confident(), assistant.mode(),
                assistant.bestCosine(), assistant.bestCoverage(), keys(assistant.hits()), millis);
        return new Probed(result, passages);
    }

    /**
     * The text the assistant searches for this question ({@code AssistantService.passagesFor}, the public rule
     * {@code FollowUpSearch}): for a question asked after another one, the question alone or the two together.
     */
    static String queryOf(EvalDataset.Question question, Probe probe, FollowUpRule followUps) {
        return followUps.query(question, probe);
    }

    /** The documents of the passages, in order (one key per passage). */
    public static List<String> keys(List<KnowledgeSearchEngine.Hit> hits) {
        return hits.stream().map(h -> EvalText.docKey(h.passage().sourceType(), h.passage().sourceId())).toList();
    }

    /** The documents of the {@code depth} passages most similar to the vector (exact cosine, best first). */
    static List<String> vectorRanking(KnowledgeSearchEngine engine, float[] vector, int depth) {
        record Scored(Passage passage, double cosine) {
        }
        List<Scored> scored = new ArrayList<>();
        for (Passage passage : engine.passages()) {
            float[] v = passage.vector();
            if (v != null && v.length == vector.length) {
                scored.add(new Scored(passage, cosine(vector, v)));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::cosine).reversed()
                .thenComparingLong(s -> s.passage().chunkId()));
        return scored.stream().limit(depth)
                .map(s -> EvalText.docKey(s.passage().sourceType(), s.passage().sourceId())).toList();
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
    }

    // ================================================================ summary

    /** hit@1, hit@3, hit@5 and MRR@20 of one search method over the answerable questions. */
    public record Metrics(int questions, double hit1, double hit3, double hit5, double mrr) {

        static Metrics of(List<Integer> ranks) {
            return new Metrics(ranks.size(), round(RetrievalMetrics.hitRate(ranks, 1)),
                    round(RetrievalMetrics.hitRate(ranks, 3)), round(RetrievalMetrics.hitRate(ranks, 5)),
                    round(RetrievalMetrics.meanReciprocalRank(ranks)));
        }
    }

    /**
     * Everything the report shows about retrieval.
     *
     * @param methods            HYBRID, KEYWORD, VECTOR → metrics over the answerable questions
     * @param byCategory         category → hybrid metrics of its answerable questions
     * @param confidentInKb      share of answerable questions the assistant would answer (current thresholds)
     * @param confidentOutKb     share of the others it would answer anyway
     * @param recommended        the sweep's best threshold (null without vectors)
     */
    public record Summary(String embeddingModel, int questions, int answerable, Map<String, Metrics> methods,
                          Map<EvalDataset.Category, Metrics> byCategory, double minVectorScore,
                          double minKeywordCoverage, double confidentInKb, double confidentOutKb,
                          List<RetrievalMetrics.SweepRow> sweep, RetrievalMetrics.SweepRow recommended,
                          long p50Millis, long p95Millis) {
    }

    public static Summary summarize(String embeddingModel, List<QuestionResult> results,
                                    KnowledgeSearchEngine.Settings settings, List<Double> thresholds) {
        List<QuestionResult> answerable = results.stream().filter(QuestionResult::inKnowledgeBase).toList();
        Map<String, Metrics> methods = new LinkedHashMap<>();
        methods.put("KEYWORD", Metrics.of(answerable.stream().map(QuestionResult::keywordRank).toList()));
        methods.put("VECTOR", Metrics.of(answerable.stream().map(QuestionResult::vectorRank).toList()));
        methods.put("HYBRID", Metrics.of(answerable.stream().map(QuestionResult::hybridRank).toList()));
        Map<EvalDataset.Category, Metrics> byCategory = new EnumMap<>(EvalDataset.Category.class);
        for (EvalDataset.Category category : EvalDataset.Category.values()) {
            List<Integer> ranks = answerable.stream().filter(r -> r.category() == category)
                    .map(QuestionResult::hybridRank).toList();
            if (!ranks.isEmpty()) {
                byCategory.put(category, Metrics.of(ranks));
            }
        }
        long inKb = answerable.size();
        long outKb = results.size() - inKb;
        double confidentIn = inKb == 0 ? 0
                : (double) answerable.stream().filter(QuestionResult::confident).count() / inKb;
        double confidentOut = outKb == 0 ? 0 : (double) results.stream()
                .filter(r -> !r.inKnowledgeBase() && r.confident()).count() / outKb;
        boolean vectors = results.stream().anyMatch(r -> "HYBRID".equals(r.mode()));
        List<RetrievalMetrics.SweepRow> sweep = List.of();
        RetrievalMetrics.SweepRow recommended = null;
        if (vectors) {
            List<RetrievalMetrics.SweepInput> inputs = results.stream()
                    .map(r -> new RetrievalMetrics.SweepInput(r.inKnowledgeBase(), "HYBRID".equals(r.mode()),
                            r.bestCosine(), r.bestCoverage(),
                            r.top5().stream().anyMatch(r.expected()::contains)))
                    .toList();
            sweep = RetrievalMetrics.sweep(inputs, settings.minKeywordCoverage(), thresholds);
            recommended = RetrievalMetrics.recommend(sweep);
        }
        List<Long> millis = results.stream().map(QuestionResult::millis).toList();
        return new Summary(embeddingModel, results.size(), answerable.size(), methods, byCategory,
                settings.minVectorScore(), settings.minKeywordCoverage(), round(confidentIn), round(confidentOut),
                sweep, recommended, RetrievalMetrics.percentile(millis, 50), RetrievalMetrics.percentile(millis, 95));
    }

    static double round(double value) {
        return Math.round(value * 10_000) / 10_000.0;
    }
}
