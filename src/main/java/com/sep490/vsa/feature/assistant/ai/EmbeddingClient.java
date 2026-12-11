package com.sep490.vsa.feature.assistant.ai;

import java.util.List;

/**
 * Turns text into vectors for the knowledge base's vector search. With an API key: Gemini's embedding model
 * ({@code app.assistant.gemini.embedding-model}); without one: {@code DevEmbeddingClient} (hashed words, so the search
 * still works offline, in tests and on the browser-check instance). Vectors are L2-normalised and all of
 * {@link #dimensions()} long. A change of {@link #model()} makes the index embed every passage again.
 */
public interface EmbeddingClient {

    /** False for the offline stand-in. */
    boolean aiEnabled();

    /** Stored in kb_chunks.embedding_model, e.g. "gemini-embedding-001@768" or "dev-hash@768". */
    String model();

    int dimensions();

    /**
     * Embeds passages (Gemini task RETRIEVAL_DOCUMENT), in the order given; batched by the implementation.
     *
     * @throws LlmException BUSY / ERROR / DISABLED as for {@link AssistantLlm}
     */
    List<float[]> embedDocuments(List<EmbeddingInput> inputs);

    /**
     * Embeds a question (Gemini task RETRIEVAL_QUERY).
     *
     * @throws LlmException BUSY / ERROR / DISABLED
     */
    float[] embedQuery(String text);

    /** @param title the document's title (Gemini uses it with RETRIEVAL_DOCUMENT), may be null */
    record EmbeddingInput(String title, String text) {
    }
}
