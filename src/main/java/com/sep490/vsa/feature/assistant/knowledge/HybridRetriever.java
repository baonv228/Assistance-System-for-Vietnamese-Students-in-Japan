package com.sep490.vsa.feature.assistant.knowledge;

import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The assistant's retrieval: the question embedded with the knowledge base's model (when the index holds vectors of
 * that model; a failure such as BUSY falls back to mode KEYWORD), searched in the index {@link KnowledgeIndexService}
 * keeps ({@link KnowledgeSearchEngine}: BM25 + HNSW, Reciprocal Rank Fusion). Thresholds of {@code confident}:
 * {@code app.assistant.retrieval.min-vector-score} (blank = {@link KnowledgeSearchEngine.Settings#defaultsFor} the
 * model in use: 0.70 for Gemini, 0.30 for the offline hash vectors) and
 * {@code app.assistant.retrieval.min-keyword-coverage} (0.6).
 * <p>
 * The index is rebuilt every 10 minutes, and nothing tells it when a guide or a FAQ entry is unpublished or deleted
 * (their services belong to other features). So every search checks its candidates' sources with one query by primary
 * key ({@link KnowledgeRepository#stillShown}: the rules the synchronisation reads them with; MANUAL documents ACTIVE),
 * leaves out the passages of the sources no longer shown, takes the first {@code topK} of the rest and works out
 * {@code confident} over them; a passage left out asks the index for a run ({@link KnowledgeIndexService#requestSync},
 * asynchronous, once per index built). When that query fails the hits are kept (logged): the index is at most one
 * synchronisation old.
 */
@Service
public class HybridRetriever implements Retriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);
    /** Passages one call returns at most. */
    public static final int MAX_TOP_K = 20;

    private final KnowledgeIndexService index;
    private final KnowledgeRepository repository;
    private final EmbeddingClient embeddings;
    private final int candidates;
    private final int rrfK;
    private final Double minVectorScore;
    private final double minKeywordCoverage;
    /** The index for which a run was last asked because it held a source no longer shown. */
    private final AtomicReference<KnowledgeSearchEngine> syncAskedFor = new AtomicReference<>();

    public HybridRetriever(KnowledgeIndexService index, KnowledgeRepository repository, EmbeddingClient embeddings,
                           @Value("${app.assistant.retrieval.candidates:20}") int candidates,
                           @Value("${app.assistant.retrieval.rrf-k:60}") int rrfK,
                           @Value("${app.assistant.retrieval.min-vector-score:}") String minVectorScore,
                           @Value("${app.assistant.retrieval.min-keyword-coverage:0.6}") double minKeywordCoverage) {
        this.index = index;
        this.repository = repository;
        this.embeddings = embeddings;
        this.candidates = candidates;
        this.rrfK = rrfK;
        this.minVectorScore = minVectorScore == null || minVectorScore.isBlank() ? null
                : Double.valueOf(minVectorScore.strip());
        this.minKeywordCoverage = minKeywordCoverage;
    }

    @Override
    public RetrievalResult retrieve(String query, int topK) {
        long started = System.nanoTime();
        boolean starting = index.starting(); // before the search: the index may be filled meanwhile
        KnowledgeSearchEngine.Outcome outcome = search(query, topK);
        String mode = starting && "EMPTY".equals(outcome.mode()) ? STARTING : outcome.mode();
        List<RetrievedChunk> chunks = outcome.hits().stream().map(hit -> {
            Passage p = hit.passage();
            return new RetrievedChunk(p.chunkId(), p.documentId(), p.sourceType(), p.sourceId(), p.title(),
                    p.heading(), p.content(), p.link(), p.sourceUrl(), hit.score(), hit.vectorRank(),
                    hit.keywordRank(), hit.cosine(), hit.coverage());
        }).toList();
        long millis = (System.nanoTime() - started) / 1_000_000;
        if (log.isDebugEnabled()) {
            log.debug("Retrieval {} in {} ms: {} passages, confident {}, plausible {}, best cosine {}, best coverage {}",
                    mode, millis, chunks.size(), outcome.confident(), outcome.plausible(),
                    String.format("%.3f", outcome.bestCosine()), String.format("%.2f", outcome.bestCoverage()));
        }
        return new RetrievalResult(chunks, outcome.confident(), outcome.plausible(), mode, millis);
    }

    /**
     * The search with its measures (best cosine, best keyword coverage, each hit's cosine and coverage): for the
     * Moderators' "Thử hỏi" and the evaluation. topK kept within 1–{@link #MAX_TOP_K}. Passages of sources no longer
     * shown are left out (see the class comment).
     */
    public KnowledgeSearchEngine.Outcome search(String query, int topK) {
        KnowledgeSearchEngine engine = index.engine();
        int k = Math.max(1, Math.min(topK, MAX_TOP_K));
        KnowledgeSearchEngine.Settings settings = settings(engine);
        // Every fused candidate (≤ 2 × candidates), so the top k can be taken from what is left
        KnowledgeSearchEngine.Outcome all = engine.search(query == null ? "" : query, embeddings, Integer.MAX_VALUE,
                settings);
        Set<String> gone = notShown(all.hits());
        if (!gone.isEmpty() && syncAskedFor.getAndSet(engine) != engine) {
            log.info("Knowledge base: {} left out of an answer (no longer shown); a synchronisation is asked for",
                    gone);
            index.requestSync();
        }
        return KnowledgeSearchEngine.narrow(all, hit -> !gone.contains(sourceKey(hit.passage())), k, settings);
    }

    /** The thresholds in use for this engine's vectors. */
    public KnowledgeSearchEngine.Settings settings(KnowledgeSearchEngine engine) {
        String model = engine.vectorModel() != null ? engine.vectorModel() : embeddings.model();
        KnowledgeSearchEngine.Settings standard = KnowledgeSearchEngine.Settings.defaultsFor(model);
        return new KnowledgeSearchEngine.Settings(candidates, rrfK,
                minVectorScore != null ? minVectorScore : standard.minVectorScore(), minKeywordCoverage);
    }

    /** Sources of these hits the public pages no longer show ("GUIDE:12", "FAQ:3", "MANUAL:40"). */
    private Set<String> notShown(List<KnowledgeSearchEngine.Hit> hits) {
        Set<Long> guides = new LinkedHashSet<>();
        Set<Long> faqs = new LinkedHashSet<>();
        Set<Long> manuals = new LinkedHashSet<>();
        for (KnowledgeSearchEngine.Hit hit : hits) {
            Passage p = hit.passage();
            switch (p.sourceType() == null ? "" : p.sourceType()) {
                case "GUIDE" -> {
                    if (p.sourceId() != null) {
                        guides.add(p.sourceId());
                    }
                }
                case "FAQ" -> {
                    if (p.sourceId() != null) {
                        faqs.add(p.sourceId());
                    }
                }
                case "MANUAL" -> manuals.add(p.documentId());
                default -> {
                    // a passage of another kind (the evaluation's snapshot): nothing to check
                }
            }
        }
        if (guides.isEmpty() && faqs.isEmpty() && manuals.isEmpty()) {
            return Set.of();
        }
        Set<String> shown;
        try {
            shown = repository.stillShown(guides, faqs, manuals);
        } catch (DataAccessException e) {
            log.warn("Knowledge base: could not check whether the sources found are still shown, the hits are kept:"
                    + " {}", e.getMostSpecificCause().getMessage());
            return Set.of();
        }
        Set<String> gone = new HashSet<>();
        guides.forEach(id -> addIfGone("GUIDE:" + id, shown, gone));
        faqs.forEach(id -> addIfGone("FAQ:" + id, shown, gone));
        manuals.forEach(id -> addIfGone("MANUAL:" + id, shown, gone));
        return gone;
    }

    private static void addIfGone(String key, Set<String> shown, Set<String> gone) {
        if (!shown.contains(key)) {
            gone.add(key);
        }
    }

    /** The key {@link KnowledgeRepository#stillShown} answers for a passage's source. */
    static String sourceKey(Passage p) {
        return "MANUAL".equals(p.sourceType()) ? "MANUAL:" + p.documentId() : p.sourceType() + ":" + p.sourceId();
    }
}
