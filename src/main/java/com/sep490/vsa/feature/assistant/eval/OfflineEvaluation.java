package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.ai.DevEmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;

import java.util.List;

/**
 * The retrieval evaluation without any network: the snapshot cut by {@code Chunker}, indexed by
 * {@code KnowledgeSearchEngine} with the offline hash vectors ({@link DevEmbeddingClient}, the configuration of a server
 * without a Gemini key) and the engine's default thresholds for them. Used by the regression test
 * ({@code AssistantRetrievalEvalTest}) and by the online runner, whose report always shows these numbers too.
 */
public final class OfflineEvaluation {

    private OfflineEvaluation() {
    }

    /**
     * @param passages   passages indexed (identical passages once)
     * @param duplicates passages left out because another one had the same content
     * @param exactFollowUps the assistant's own follow-up rule was used ({@link FollowUpRule#exact()})
     */
    public record Result(int documents, int passages, int duplicates, List<RetrievalEvaluation.QuestionResult> results,
                         RetrievalEvaluation.Summary summary, boolean exactFollowUps) {
    }

    public static Result run(EvalDataset dataset, EvalSnapshot snapshot) {
        DevEmbeddingClient embeddings = new DevEmbeddingClient();
        var documents = snapshot.documents();
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.index(documents, embeddings);
        KnowledgeSearchEngine.Settings settings = KnowledgeSearchEngine.Settings.defaultsFor(embeddings.model());
        RetrievalEvaluation.Probe probe = probe(engine, embeddings, settings);
        FollowUpRule followUps = FollowUpRule.assistants();
        List<RetrievalEvaluation.QuestionResult> results = dataset.questions().stream()
                .map(q -> RetrievalEvaluation.evaluate(q, probe, followUps).result()).toList();
        RetrievalEvaluation.Summary summary = RetrievalEvaluation.summarize(embeddings.model(), results, settings,
                thresholdsFor(embeddings.model()));
        return new Result(documents.size(), engine.size(), engine.duplicates(), results, summary, followUps.exact());
    }

    /** A probe over an engine built in memory: the hybrid search embeds the question with {@code embeddings}. */
    static RetrievalEvaluation.Probe probe(KnowledgeSearchEngine engine, EmbeddingClient embeddings,
                                           KnowledgeSearchEngine.Settings settings) {
        return new RetrievalEvaluation.Probe() {
            @Override
            public KnowledgeSearchEngine engine() {
                return engine;
            }

            @Override
            public KnowledgeSearchEngine.Settings settings() {
                return settings;
            }

            @Override
            public KnowledgeSearchEngine.Outcome hybrid(String query, int topK) {
                return engine.search(query, embeddings, topK, settings);
            }

            @Override
            public float[] queryVector(String query) {
                return engine.acceptsQueryVectorsOf(embeddings.model()) ? embeddings.embedQuery(query) : null;
            }
        };
    }

    /**
     * Values of the vector threshold swept: 0.50–0.85 for Gemini's embeddings (two Vietnamese texts about life in
     * Japan already score about 0.5), 0.20–0.60 for the hash vectors (default 0.40).
     */
    public static List<Double> thresholdsFor(String embeddingModel) {
        boolean dev = embeddingModel == null || embeddingModel.startsWith("dev-hash");
        return dev ? RetrievalMetrics.thresholds(0.20, 0.60, 0.05) : RetrievalMetrics.thresholds(0.50, 0.85, 0.05);
    }
}
