package com.sep490.vsa.feature.assistant.knowledge;

/**
 * One passage the search engine holds: a kb_chunks row (or, in the evaluation, a chunk of a snapshot) with what a
 * citation needs. {@code vector} = its L2-normalised embedding, null when it has none yet (then only the keyword search
 * finds it).
 */
public record Passage(long chunkId, long documentId, String sourceType, Long sourceId, String title, String heading,
                      String content, String link, String sourceUrl, float[] vector) {

    /** The same passage with another vector. */
    public Passage withVector(float[] newVector) {
        return new Passage(chunkId, documentId, sourceType, sourceId, title, heading, content, link, sourceUrl,
                newVector);
    }

    /** What the embedding model reads as the passage's title: "document title › heading". */
    public String embeddingTitle() {
        return heading == null || heading.isBlank() ? title : title + " › " + heading;
    }
}
