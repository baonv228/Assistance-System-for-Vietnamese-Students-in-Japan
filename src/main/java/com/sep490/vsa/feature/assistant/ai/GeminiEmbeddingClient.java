package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.common.http.WindowsTrust;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Gemini's embedding model (default {@code gemini-embedding-001}) over its REST API (v1beta, no SDK), as
 * {@code GeminiMediaReader} talks to Gemini:
 * <ul>
 *   <li>passages: {@code models/{m}:batchEmbedContents}, at most {@link #BATCH} texts a request, task
 *       RETRIEVAL_DOCUMENT with the passage's title; a question: {@code models/{m}:embedContent}, task RETRIEVAL_QUERY;
 *       both ask {@code outputDimensionality} (768: the model's Matryoshka training keeps the first dimensions
 *       meaningful; at most {@link EmbeddingConfig#MAX_DIMENSIONS}, the longest vectors Lucene's index takes) and every
 *       vector is L2-normalised here, since Google normalises only the full 3,072;</li>
 *   <li>at most {@code app.assistant.gemini.embed-requests-per-minute} requests a minute for the whole server (a
 *       synchronisation waits up to {@link #DOCUMENT_SLOT_WAIT} for its turn, a question {@link #QUERY_SLOT_WAIT},
 *       else BUSY);</li>
 *   <li>after a failure of the service (429, 5xx, no answer, 403/404 = key or model refused) nothing is sent for
 *       {@link #FAILURE_PAUSE}: calls answer BUSY at once (the knowledge index keeps its passages keyword-searchable and
 *       tries again at its next run, a question is searched by its words);</li>
 *   <li>every request sent counts in {@code api_usage} as {@link #USAGE} (answered or not); the key travels in the
 *       {@code x-goog-api-key} header only and never reaches a log line.</li>
 * </ul>
 */
public final class GeminiEmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiEmbeddingClient.class);

    public static final String USAGE = "GEMINI_EMBED";
    /** Texts per batchEmbedContents request (Google's limit is 100; the design keeps 50). */
    public static final int BATCH = 50;
    static final Duration DOCUMENT_SLOT_WAIT = Duration.ofSeconds(90);
    static final Duration QUERY_SLOT_WAIT = Duration.ofSeconds(3);
    static final Duration FAILURE_PAUSE = Duration.ofMinutes(2);
    static final long WINDOW_MS = 60_000;
    /** Characters of one text sent at most (the model reads 2,048 tokens; a passage is ≤ ~1,500 characters). */
    static final int TEXT_MAX = 8_000;
    private static final String KEY_HEADER = "x-goog-api-key";

    private final String apiKey;
    private final String model;
    private final int dims;
    private final ObjectMapper json;
    private final ApiUsageCounter usage;
    private final RestClient documents;
    private final RestClient queries;
    private final Pacer pacer;
    private final int requestsPerMinute;
    private final long documentSlotWaitMs;
    private final long querySlotWaitMs;
    private final long failurePauseMs;
    /** Time ({@link #nowMs()}) of the last failure of the service; null while there has been none. */
    private volatile Long serviceFailedAtMs;

    public GeminiEmbeddingClient(String apiKey, String model, String baseUrl, int dimensions, int requestsPerMinute,
                                 ObjectMapper json, ApiUsageCounter usage) {
        this(apiKey, model, baseUrl, dimensions, requestsPerMinute, json, usage, DOCUMENT_SLOT_WAIT, QUERY_SLOT_WAIT,
                FAILURE_PAUSE);
    }

    GeminiEmbeddingClient(String apiKey, String model, String baseUrl, int dimensions, int requestsPerMinute,
                          ObjectMapper json, ApiUsageCounter usage, Duration documentSlotWait,
                          Duration querySlotWait, Duration failurePause) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("Gemini API key is empty");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("app.assistant.gemini.embedding-model is empty");
        }
        EmbeddingConfig.checkDimensions(dimensions);
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException(
                    "app.assistant.gemini.embed-requests-per-minute must be at least 1, was " + requestsPerMinute);
        }
        this.apiKey = apiKey.strip();
        this.model = model.strip().replaceFirst("^models/", "");
        this.dims = dimensions;
        this.json = json;
        this.usage = usage;
        String base = baseUrl.strip().replaceFirst("/+$", "");
        this.documents = RestClient.builder().requestFactory(WindowsTrust.requestFactory(5_000, 60_000)).baseUrl(base)
                .build();
        this.queries = RestClient.builder().requestFactory(WindowsTrust.requestFactory(5_000, 10_000)).baseUrl(base)
                .build();
        this.requestsPerMinute = requestsPerMinute;
        this.pacer = new Pacer(requestsPerMinute);
        this.documentSlotWaitMs = documentSlotWait.toMillis();
        this.querySlotWaitMs = querySlotWait.toMillis();
        this.failurePauseMs = failurePause.toMillis();
    }

    @Override
    public boolean aiEnabled() {
        return true;
    }

    @Override
    public String model() {
        return model + "@" + dims;
    }

    @Override
    public int dimensions() {
        return dims;
    }

    @Override
    public List<float[]> embedDocuments(List<EmbeddingInput> inputs) {
        List<float[]> vectors = new ArrayList<>(inputs.size());
        for (int from = 0; from < inputs.size(); from += BATCH) {
            vectors.addAll(batch(inputs.subList(from, Math.min(inputs.size(), from + BATCH))));
        }
        return vectors;
    }

    @Override
    public float[] embedQuery(String text) {
        if (text == null || text.isBlank()) {
            throw new LlmException(LlmException.Kind.ERROR, "empty question");
        }
        mayStart(querySlotWaitMs);
        ObjectNode body = json.createObjectNode();
        body.put("model", "models/" + model);
        body.set("content", content(text));
        body.put("taskType", "RETRIEVAL_QUERY");
        body.put("outputDimensionality", dims);
        JsonNode answer = post(queries, ":embedContent", body);
        return vector(answer.path("embedding").path("values"));
    }

    private List<float[]> batch(List<EmbeddingInput> inputs) {
        mayStart(documentSlotWaitMs);
        ObjectNode body = json.createObjectNode();
        ArrayNode requests = body.putArray("requests");
        for (EmbeddingInput input : inputs) {
            ObjectNode request = requests.addObject();
            request.put("model", "models/" + model);
            String text = input.text() == null || input.text().isBlank() ? "-" : input.text();
            request.set("content", content(text));
            request.put("taskType", "RETRIEVAL_DOCUMENT");
            if (input.title() != null && !input.title().isBlank()) {
                request.put("title", cut(input.title().strip(), 300));
            }
            request.put("outputDimensionality", dims);
        }
        JsonNode answer = post(documents, ":batchEmbedContents", body);
        JsonNode embeddings = answer.path("embeddings");
        if (!embeddings.isArray() || embeddings.size() != inputs.size()) {
            throw failure(LlmException.Kind.ERROR, "batchEmbedContents answered " + embeddings.size()
                    + " vectors for " + inputs.size() + " texts", false);
        }
        List<float[]> vectors = new ArrayList<>(inputs.size());
        for (JsonNode embedding : embeddings) {
            vectors.add(vector(embedding.path("values")));
        }
        return vectors;
    }

    private ObjectNode content(String text) {
        ObjectNode content = json.createObjectNode();
        content.putArray("parts").addObject().put("text", cut(text, TEXT_MAX));
        return content;
    }

    /** One request; counted whether answered or not. */
    private JsonNode post(RestClient client, String method, ObjectNode body) {
        byte[] payload;
        try {
            payload = json.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw failure(LlmException.Kind.ERROR, "could not write the request", false);
        }
        byte[] answer;
        try {
            answer = client.post().uri("/v1beta/models/{model}" + method, model)
                    .header(KEY_HEADER, apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(byte[].class);
        } catch (RestClientResponseException e) {
            throw httpFailure(method, e);
        } catch (RestClientException e) {
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            throw failure(LlmException.Kind.BUSY, method + " got no answer: " + root.getClass().getSimpleName()
                    + ": " + root.getMessage(), true);
        } finally {
            count();
        }
        if (answer == null || answer.length == 0) {
            throw failure(LlmException.Kind.ERROR, method + " answered nothing", false);
        }
        try {
            JsonNode node = json.readTree(answer);
            if (node == null || !node.isObject()) {
                throw failure(LlmException.Kind.ERROR, method + " answer is not a JSON object", false);
            }
            return node;
        } catch (IOException e) {
            throw failure(LlmException.Kind.ERROR, method + " answer is not JSON", false);
        }
    }

    /** The first {@link #dims} values, L2-normalised; anything else is an ERROR. */
    private float[] vector(JsonNode values) {
        if (!values.isArray() || values.size() < dims) {
            throw failure(LlmException.Kind.ERROR, "vector of " + values.size() + " values, " + dims + " expected",
                    false);
        }
        float[] vector = new float[dims];
        double norm = 0;
        for (int i = 0; i < dims; i++) {
            JsonNode value = values.get(i);
            if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
                throw failure(LlmException.Kind.ERROR, "vector holds a value that is not a number", false);
            }
            vector[i] = (float) value.asDouble();
            norm += (double) vector[i] * vector[i];
        }
        if (norm == 0) {
            throw failure(LlmException.Kind.ERROR, "vector is all zero", false);
        }
        double scale = 1 / Math.sqrt(norm);
        for (int i = 0; i < dims; i++) {
            vector[i] = (float) (vector[i] * scale);
        }
        return vector;
    }

    // ---------------------------------------------------------------- failures

    /**
     * 429 and 5xx: BUSY and a pause; 403 / 404 (key blocked, model id wrong or retired) and API_KEY_INVALID: ERROR and a
     * pause (every call would fail alike); other 400s: ERROR about this request only.
     */
    private LlmException httpFailure(String method, RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String googleStatus = null;
        String message = null;
        boolean keyInvalid = false;
        try {
            JsonNode error = json.readTree(e.getResponseBodyAsString(StandardCharsets.UTF_8)).path("error");
            googleStatus = text(error.path("status"));
            message = text(error.path("message"));
            for (JsonNode detail : error.path("details")) {
                keyInvalid |= "API_KEY_INVALID".equals(detail.path("reason").asText());
            }
        } catch (IOException | RuntimeException ignored) {
            // not Google's error JSON
        }
        String what = method + " HTTP " + status + (googleStatus == null ? "" : " " + googleStatus)
                + (message == null ? "" : ": " + message);
        if (status == 429 || status >= 500) {
            return failure(LlmException.Kind.BUSY, what, true);
        }
        boolean severe = status == 403 || status == 404 || keyInvalid;
        if (severe) {
            log.error("Gemini embeddings refused, check the key, the model ({}) and the Google project: {}", model,
                    cut(scrub(what), 300));
        }
        return failure(LlmException.Kind.ERROR, what, severe);
    }

    /** A failure as LlmException (message without the key); {@code serviceDown} starts the pause. */
    private LlmException failure(LlmException.Kind kind, String why, boolean serviceDown) {
        String message = cut(scrub(why), 400);
        if (serviceDown) {
            serviceFailedAtMs = nowMs();
            log.warn("Gemini embeddings failed, nothing sent for the next {} s: {}", failurePauseMs / 1000, message);
        } else {
            log.warn("Gemini embeddings failed: {}", message);
        }
        return new LlmException(kind, "Gemini embeddings: " + message);
    }

    // ---------------------------------------------------------------- pacing

    /** Returns when a request may start; throws BUSY while paused after a failure or when no turn comes in time. */
    private void mayStart(long maxWaitMs) {
        throwIfPaused();
        long wait = pacer.reserve(nowMs(), maxWaitMs);
        if (wait < 0) {
            throw new LlmException(LlmException.Kind.BUSY, "Gemini embeddings: no free request in the next "
                    + maxWaitMs + " ms (" + requestsPerMinute + " a minute)");
        }
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmException(LlmException.Kind.BUSY, "Gemini embeddings: interrupted while waiting");
            }
        }
        // The service may have failed while this call waited for its turn
        throwIfPaused();
    }

    private void throwIfPaused() {
        Long failedAt = serviceFailedAtMs;
        if (failedAt == null) {
            return;
        }
        long ago = nowMs() - failedAt;
        if (ago < failurePauseMs) {
            throw new LlmException(LlmException.Kind.BUSY, "Gemini embeddings failed " + ago
                    + " ms ago; not asked again before " + (failurePauseMs - ago) + " ms from now");
        }
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    /** The last {@code perMinute} request starts: no 60-second window holds more than {@code perMinute}. */
    static final class Pacer {

        private final int perMinute;
        private final ArrayDeque<Long> starts = new ArrayDeque<>();

        Pacer(int perMinute) {
            this.perMinute = perMinute;
        }

        /** Reserves the earliest start; returns the wait in ms, or -1 (nothing reserved) when over {@code maxWaitMs}. */
        synchronized long reserve(long now, long maxWaitMs) {
            long start = starts.size() < perMinute ? now : Math.max(now, starts.peekFirst() + WINDOW_MS);
            if (start - now > maxWaitMs) {
                return -1;
            }
            starts.addLast(start);
            if (starts.size() > perMinute) {
                starts.removeFirst();
            }
            return start - now;
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Counting must never break a call. */
    private void count() {
        try {
            usage.count(USAGE);
        } catch (RuntimeException e) {
            log.warn("Could not count a {} request in api_usage: {}", USAGE, e.getMessage());
        }
    }

    private String scrub(String message) {
        return message == null ? "" : message.replace(apiKey, "[key]");
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText().strip() : null;
    }

    private static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
