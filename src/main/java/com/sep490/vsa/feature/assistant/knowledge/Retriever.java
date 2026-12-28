package com.sep490.vsa.feature.assistant.knowledge;

import java.util.List;

/**
 * Finds the knowledge-base passages that answer a question: hybrid search (vectors + keywords, fused by Reciprocal
 * Rank Fusion) over the published Cẩm nang sections, FAQ entries and the Moderators' documents. Never calls the
 * language model. Design: docs/assistant/assistant-design.md.
 */
public interface Retriever {

    /** {@link RetrievalResult#mode}: the index has not been filled since the server started ({@link RetrievalResult}). */
    String STARTING = "STARTING";

    /**
     * @param query the Member's question as typed (accents optional)
     * @param topK  at most this many passages, best first
     */
    RetrievalResult retrieve(String query, int topK);

    /**
     * One passage found.
     *
     * @param sourceType  GUIDE, FAQ or MANUAL
     * @param sourceId    guide_items.id / faq_entries.id, null for MANUAL
     * @param link        page of Senpai ơi ("/guides/12", "/qa?tab=faq&id=9"), null for MANUAL
     * @param sourceUrl   official source the document names (may be null)
     * @param score       fused score, higher is better (comparable within one result only)
     * @param vectorRank  1-based rank in the vector search, null when not among its hits
     * @param keywordRank 1-based rank in the keyword search, null when not among its hits
     * @param cosine      cosine of the question's vector and the passage's, null when the vector search did not run
     *                    or the passage has no vector
     * @param coverage    weighted share of the question's words of a subject the passage holds (0–1), null when not
     *                    worked out
     */
    record RetrievedChunk(long chunkId, long documentId, String sourceType, Long sourceId, String title,
                          String heading, String content, String link, String sourceUrl, double score,
                          Integer vectorRank, Integer keywordRank, Double cosine, Double coverage) {

        /** A passage without its measures (tests, the reading of a letter given as a passage). */
        public RetrievedChunk(long chunkId, long documentId, String sourceType, Long sourceId, String title,
                              String heading, String content, String link, String sourceUrl, double score,
                              Integer vectorRank, Integer keywordRank) {
            this(chunkId, documentId, sourceType, sourceId, title, heading, content, link, sourceUrl, score,
                    vectorRank, keywordRank, null, null);
        }
    }

    /**
     * @param confident true when the best passages are good enough to answer from (thresholds in
     *                  {@code app.assistant.retrieval.*}); false = answer "chưa có thông tin" without the model
     * @param plausible true when confident, or when the passages come close (the best cosine a little under the
     *                  threshold and a passage holding part of the question's words): worth asking the model, which
     *                  may still find no answer; never quoted without it
     * @param mode      HYBRID, KEYWORD (the question could not be embedded: no vector part), EMPTY (nothing indexed) or
     *                  {@link #STARTING} (nothing indexed yet: that nothing was found says nothing, ask again shortly)
     */
    record RetrievalResult(List<RetrievedChunk> chunks, boolean confident, boolean plausible, String mode,
                           long latencyMs) {

        public RetrievalResult {
            plausible = plausible || confident;
        }

        /** A result whose passages are plausible exactly when confident. */
        public RetrievalResult(List<RetrievedChunk> chunks, boolean confident, String mode, long latencyMs) {
            this(chunks, confident, confident, mode, latencyMs);
        }

        public static RetrievalResult empty() {
            return new RetrievalResult(List.of(), false, "EMPTY", 0);
        }
    }
}
