package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.apache.lucene.codecs.KnnVectorsFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The knowledge base's embedding model: {@link GeminiEmbeddingClient} when {@code app.assistant.gemini.api-key} is set
 * (the assistant's key, by default the photo scan's), else {@link DevEmbeddingClient} (hashed words, offline). Switching
 * between them changes {@link EmbeddingClient#model()}, so the next synchronisation embeds every passage again.
 * {@code app.assistant.gemini.embedding-dimensions} (768, both clients) must be within
 * {@link #MIN_DIMENSIONS}–{@link #MAX_DIMENSIONS}, else the application does not start.
 */
@Configuration
public class EmbeddingConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingConfig.class);

    /** Fewest dimensions of an embedding. */
    public static final int MIN_DIMENSIONS = 8;
    /**
     * Most dimensions of an embedding: the longest vector Lucene's HNSW index takes (1024 in Lucene 9.12). Gemini
     * offers up to 3072, but with 1536 or 3072 every synchronisation failed while building the index and every
     * question went unanswered.
     */
    public static final int MAX_DIMENSIONS = KnnVectorsFormat.DEFAULT_MAX_DIMENSIONS;

    /** {@code dimensions} when within {@link #MIN_DIMENSIONS}–{@link #MAX_DIMENSIONS}; else it throws. */
    public static int checkDimensions(int dimensions) {
        if (dimensions < MIN_DIMENSIONS || dimensions > MAX_DIMENSIONS) {
            throw new IllegalArgumentException("app.assistant.gemini.embedding-dimensions must be within "
                    + MIN_DIMENSIONS + "–" + MAX_DIMENSIONS + " (the longest vectors Lucene's index takes), was "
                    + dimensions);
        }
        return dimensions;
    }

    @Bean
    EmbeddingClient embeddingClient(@Value("${app.assistant.gemini.api-key:}") String apiKey,
                                    @Value("${app.assistant.gemini.embedding-model:gemini-embedding-001}") String model,
                                    @Value("${app.assistant.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
                                    @Value("${app.assistant.gemini.embedding-dimensions:768}") int dimensions,
                                    @Value("${app.assistant.gemini.embed-requests-per-minute:20}") int requestsPerMinute,
                                    @Value("${app.assistant.gemini.embed-texts-per-minute:90}") int textsPerMinute,
                                    ObjectMapper json,
                                    ApiUsageCounter usage) {
        checkDimensions(dimensions);
        if (apiKey != null && !apiKey.isBlank()) {
            log.info("Trợ lý Senpai embeds its knowledge base with Gemini ({}, {} dimensions, at most {} requests and {}"
                    + " texts a minute).", model.strip(), dimensions, requestsPerMinute, textsPerMinute);
            return new GeminiEmbeddingClient(apiKey.strip(), model, baseUrl, dimensions, requestsPerMinute,
                    textsPerMinute, json, usage);
        }
        log.warn("Trợ lý Senpai has no Gemini key (app.assistant.gemini.api-key): its knowledge base is embedded with"
                + " hashed words (dev-hash), the search finds wording, not meaning.");
        return new DevEmbeddingClient(dimensions);
    }
}
