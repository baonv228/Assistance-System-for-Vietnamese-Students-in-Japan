package com.sep490.vsa.feature.assistant.moderation;

import com.sep490.vsa.feature.assistant.AssistantDtos.Message;

import java.time.Instant;
import java.util.List;

/**
 * JSON of the Moderators' "Kho tri thức Trợ lý" ({@code /api/moderator/knowledge/**}, page {@code /moderator/knowledge}).
 * Design: docs/assistant/assistant-design.md, sections 6 and 8.
 */
public final class ModeratorKnowledgeDtos {

    private ModeratorKnowledgeDtos() {
    }

    // ---------------------------------------------------------------- status

    /**
     * The knowledge base as the assistant uses it now.
     *
     * @param documents      ACTIVE documents (every source type)
     * @param chunks         passages in the search index (identical passages counted once)
     * @param embeddedChunks passages of the index that have a vector of {@code embeddingModel}
     * @param aiEmbeddings   false while the offline stand-in ("dev-hash") makes the vectors
     * @param lastSyncAt     end of the last synchronisation, null before the first one
     * @param lastError      why the last synchronisation (or a part of it) failed; null when it went well
     * @param syncing        a synchronisation started by a Moderator's change is waiting or running
     * @param aiAnswers      false without an API key: the assistant then quotes the passages it finds
     * @param types          documents and passages per source type, GUIDE, FAQ, MANUAL in that order
     */
    public record Status(int documents, int chunks, int embeddedChunks, String embeddingModel, boolean aiEmbeddings,
                         Instant lastSyncAt, String lastError, boolean syncing, boolean aiAnswers,
                         String answerModel, List<TypeCount> types, Previews previews) {
    }

    /** @param active documents the assistant reads; {@code chunks} = passages stored for this type (any status) */
    public record TypeCount(String sourceType, String label, int documents, int active, int hidden, int chunks) {
    }

    /** "Sinh câu trả lời" of "Thử hỏi": what this Moderator used of the day's limit (Japan day). */
    public record Previews(int used, int limit, int left) {
    }

    // ---------------------------------------------------------------- documents

    /**
     * One document of the list.
     *
     * @param sourceId  guide or FAQ entry id; null for MANUAL
     * @param editable  true for MANUAL (the Moderators' own); GUIDE / FAQ are edited on their own pages
     * @param manageHref the Moderator page where a GUIDE / FAQ source is edited; null for MANUAL
     * @param chunks    passages stored for the document
     * @param indexed   passages of it in the search index now (0 while HIDDEN; less than {@code chunks} when a passage
     *                  repeats another one, or before the next synchronisation)
     * @param embedded  passages of it in the index that have a vector
     * @param updatedBy display name of the Moderator who last changed a MANUAL document; null for mirrors
     */
    public record DocumentRow(long id, String sourceType, Long sourceId, String title, String sourceUrl, String status,
                              boolean editable, String manageHref, int chunks, int indexed, int embedded,
                              Integer bodyLength, String updatedBy, Instant createdAt, Instant updatedAt) {
    }

    public record DocumentPage(List<DocumentRow> items, int page, int size, long total, String type, String status,
                               String q) {
    }

    /** One passage of a document. {@code indexed} / {@code embedded}: as in {@link DocumentRow}, for this passage. */
    public record PassageRow(long id, int chunkNo, String heading, String content, int length, boolean indexed,
                             boolean embedded) {
    }

    /**
     * A document with its passages. {@code body} only for MANUAL (the edit form). {@code limits} = the field rules the
     * form shows.
     */
    public record DocumentDetail(DocumentRow document, String body, List<PassageRow> passages, Limits limits) {
    }

    public record Limits(int titleMax, int sourceUrlMax, int bodyMin, int bodyMax) {
    }

    /** POST / PUT body of a MANUAL document. */
    public record DocumentRequest(String title, String sourceUrl, String body) {
    }

    public record StatusRequest(Boolean active) {
    }

    /** @param changed false when the request changed nothing (nothing written, nothing logged) */
    public record Saved(DocumentRow document, boolean changed) {
    }

    public record Deleted(long id, String title) {
    }

    // ---------------------------------------------------------------- "Thử hỏi"

    public record TryRequest(String question, Boolean generate) {
    }

    /**
     * One passage found, ranked as the assistant would read it.
     *
     * @param score       fused score (Reciprocal Rank Fusion)
     * @param cosine      cosine similarity of the question's vector; null when the vector search did not run
     * @param coverage    weighted share of the question's content words the passage holds (0–1)
     * @param vectorRank  rank in the vector search (from 1), null when it did not find the passage
     * @param keywordRank rank in the keyword search (from 1), null when it did not find the passage
     * @param phrase      the passage holds a pair of the question's neighbouring words, so its coverage counts
     */
    public record TryHit(int rank, long chunkId, long documentId, String sourceType, String title, String heading,
                         String excerpt, String sourceUrl, double score, Double cosine, double coverage,
                         Integer vectorRank, Integer keywordRank, boolean phrase) {
    }

    /**
     * @param confident  the assistant would answer from these passages (else it says it found nothing)
     * @param mode       HYBRID (vector + keywords), KEYWORD (keywords only) or EMPTY (nothing indexed)
     * @param thresholds the values {@code confident} is decided with
     * @param preview    the answer the assistant would give (only with "Sinh câu trả lời"; saved and counted nowhere)
     */
    public record TryResult(String question, List<TryHit> hits, boolean confident, String mode, double bestCosine,
                            double bestCoverage, Thresholds thresholds, long latencyMs, Message preview,
                            Long previewMs, Previews previews) {
    }

    public record Thresholds(double minVectorScore, double minKeywordCoverage) {
    }

    // ---------------------------------------------------------------- "Câu chưa trả lời được"

    /**
     * An answer the assistant could not give, or one a Member disliked. Never who asked: no user, name, email or
     * conversation.
     *
     * @param question    the Member's question (personal numbers masked), null when it is gone
     * @param excerpt     the first 300 characters of the answer (masked the same way)
     * @param citedTitles titles of the sources the answer cited, in their order
     */
    public record Gap(long messageId, String question, String answerType, Integer feedback, String excerpt,
                      List<String> citedTitles, Instant createdAt, boolean reviewed, Instant reviewedAt) {
    }

    /** @param waiting counts of the last {@code days} days not handled yet, per kind */
    public record GapPage(List<Gap> items, int page, int size, long total, String kind, String reviewed, int days,
                          GapCounts waiting) {
    }

    /** @param all answers waiting of either kind (one that found nothing and was disliked counts once) */
    public record GapCounts(long all, long notFound, long disliked) {
    }

    public record ReviewRequest(Boolean reviewed) {
    }

    public record Reviewed(long messageId, boolean reviewed, Instant reviewedAt, boolean changed) {
    }
}
