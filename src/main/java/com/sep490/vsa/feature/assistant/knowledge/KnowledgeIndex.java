package com.sep490.vsa.feature.assistant.knowledge;

import java.time.Instant;

/**
 * Keeps kb_documents / kb_chunks in step with their sources and the in-memory search index in step with kb_chunks:
 * published Cẩm nang (guide_items + guide_sections), published FAQ entries (faq_entries + faq_answers) and ACTIVE
 * MANUAL documents. Runs at start, on a schedule and after a Moderator's change. Embeds only passages whose text
 * (or the embedding model) changed.
 */
public interface KnowledgeIndex {

    /** Synchronises now (one run at a time; a second caller waits for the run in progress, then runs again). */
    SyncReport syncNow();

    KnowledgeStatus status();

    /**
     * @param embedded passages that have a vector of the current model after the run
     * @param error    null, or why the run (or part of it, e.g. embedding BUSY) failed; the old index stays in use
     */
    record SyncReport(int documents, int chunks, int embedded, int added, int changed, int removed, long millis,
                      String error) {
    }

    /** @param aiEmbeddings false while the offline stand-in embeds (no API key) */
    record KnowledgeStatus(int documents, int chunks, int embeddedChunks, String embeddingModel, boolean aiEmbeddings,
                           Instant lastSyncAt, String lastError) {
    }
}
