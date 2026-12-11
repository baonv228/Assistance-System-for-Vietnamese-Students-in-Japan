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
import java.util.Base64;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Trợ lý Senpai"'s language model: one Gemini {@code generateContent} request per call (model
 * {@code app.assistant.gemini.model}), with the caller's system instruction, turns (text and inline photos) and JSON
 * schema ({@code responseMimeType application/json} + {@code responseJsonSchema}, the form {@code GeminiMediaReader}
 * already uses with Flash-Lite). Returns the answer's JSON text, a ```json fence removed; the caller parses it.
 * <p>
 * Outcomes ({@link LlmException.Kind}): BUSY when nothing could be sent (this server's request budget of
 * {@code requests-per-minute} for the whole application is used up for the next {@link #SLOT_WAIT}, or the service
 * failed less than {@link #FAILURE_PAUSE} ago) and when the service itself failed (no answer, timeout, HTTP 429 or
 * 5xx); BLOCKED when Google refused the content ({@code promptFeedback.blockReason}, a safety {@code finishReason});
 * ERROR for everything else (other 4xx, an answer without text, an answer cut by its length). A failure of the service
 * itself, and a configuration problem (403, 404, 400 FAILED_PRECONDITION, an invalid key), start the pause in which
 * nothing is sent, so a broken key or a Google outage costs no waiting per question. Every failure is an
 * {@link LlmRequestException}: {@code sent} is false only when nothing went out (no slot, the pause, the request could
 * not be written), and {@code truncated} marks an answer cut at {@code maxOutputTokens} ({@code finishReason
 * MAX_TOKENS}, an ERROR), which the caller may ask again more briefly.
 * <p>
 * Every request sent, answered or not, is counted in {@code api_usage} under the request's {@code usageService};
 * nothing is counted when nothing was sent. The key travels only in the {@code x-goog-api-key} header and is never
 * logged. On Windows the client also trusts the Windows certificate store ({@link WindowsTrust}).
 * <p>
 * Privacy: on the free tier Google may use what is sent (questions, passages, photos of letters) to improve its
 * products, and its reviewers may read it; the assistant page says so.
 */
public class GeminiAssistantLlm implements AssistantLlm {

    private static final Logger log = LoggerFactory.getLogger(GeminiAssistantLlm.class);

    /** How long a call waits for its turn in the per-minute budget before answering BUSY. */
    static final Duration SLOT_WAIT = Duration.ofSeconds(15);
    /** After a failure of the service itself, nothing is sent for this long (calls answer BUSY at once). */
    static final Duration FAILURE_PAUSE = Duration.ofMinutes(2);
    /** One answer: a chat answer takes a few seconds, a letter with three photos longer. */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(60);
    static final long WINDOW_MS = 60_000;

    private static final String KEY_HEADER = "x-goog-api-key";
    /**
     * {@code finishReason} values that mean Google refused the content (any {@code promptFeedback.blockReason} does
     * too); other values except STOP are errors.
     */
    private static final Set<String> UNSAFE_FINISH_REASONS = Set.of("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII",
            "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT");
    private static final Pattern FENCED = Pattern.compile("^```(?:json)?\\s*(.*?)\\s*```$",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private final String apiKey;
    private final String model;
    private final ObjectMapper json;
    private final ApiUsageCounter usage;
    private final RestClient client;
    private final Pacer pacer;
    private final int requestsPerMinute;
    private final long slotWaitMs;
    private final long failurePauseMs;
    /** {@link #nowMs()} of the last failure of the service; null while there has been none. */
    private volatile Long serviceFailedAtMs;

    /**
     * @param baseUrl e.g. https://generativelanguage.googleapis.com
     * @param usage   counts every request sent ({@code api_usage})
     */
    public GeminiAssistantLlm(String apiKey, String model, String baseUrl, int requestsPerMinute, ObjectMapper json,
                              ApiUsageCounter usage) {
        this(apiKey, model, baseUrl, requestsPerMinute, json, usage, SLOT_WAIT, FAILURE_PAUSE, READ_TIMEOUT);
    }

    GeminiAssistantLlm(String apiKey, String model, String baseUrl, int requestsPerMinute, ObjectMapper json,
                       ApiUsageCounter usage, Duration slotWait, Duration failurePause, Duration readTimeout) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("Gemini API key is empty");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("app.assistant.gemini.model is empty");
        }
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException(
                    "app.assistant.gemini.requests-per-minute must be at least 1, was " + requestsPerMinute);
        }
        this.apiKey = apiKey.strip();
        this.model = model.strip();
        this.json = json;
        this.usage = usage;
        String base = baseUrl.strip().replaceFirst("/+$", "");
        this.client = RestClient.builder()
                .requestFactory(WindowsTrust.requestFactory(5_000, (int) readTimeout.toMillis()))
                .baseUrl(base).build();
        this.requestsPerMinute = requestsPerMinute;
        this.pacer = new Pacer(requestsPerMinute);
        this.slotWaitMs = slotWait.toMillis();
        this.failurePauseMs = failurePause.toMillis();
    }

    @Override
    public boolean aiEnabled() {
        return true;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public LlmAnswer generate(LlmRequest request) {
        byte[] payload;
        try {
            payload = json.writeValueAsBytes(requestBody(request));
        } catch (JsonProcessingException e) {
            throw failure(LlmException.Kind.ERROR, "could not write the request", false);
        }
        String notNow = mayStart();
        if (notNow != null) {
            log.info("Assistant model request not sent: {}", notNow);
            throw failure(LlmException.Kind.BUSY, notNow, false);
        }
        long started = System.nanoTime();
        byte[] answer;
        try {
            answer = client.post().uri("/v1beta/models/{model}:generateContent", model)
                    .header(KEY_HEADER, apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(byte[].class);
        } catch (RestClientResponseException e) {
            throw httpFailure(e);
        } catch (RestClientException e) {
            throw networkFailure(e);
        } finally {
            count(request.usageService());
        }
        long latencyMs = (System.nanoTime() - started) / 1_000_000;
        return answer(answer, latencyMs);
    }

    // ---------------------------------------------------------------- request and answer

    private ObjectNode requestBody(LlmRequest request) {
        ObjectNode body = json.createObjectNode();
        if (request.systemInstruction() != null && !request.systemInstruction().isBlank()) {
            body.putObject("systemInstruction").putArray("parts").addObject()
                    .put("text", request.systemInstruction());
        }
        ArrayNode contents = body.putArray("contents");
        for (Turn turn : request.turns()) {
            ObjectNode content = contents.addObject();
            content.put("role", "model".equals(turn.role()) ? "model" : "user");
            ArrayNode parts = content.putArray("parts");
            for (Part part : turn.parts()) {
                if (part.data() != null) {
                    parts.addObject().putObject("inlineData")
                            .put("mimeType", part.mimeType() == null ? "image/jpeg" : part.mimeType())
                            .put("data", Base64.getEncoder().encodeToString(part.data()));
                } else {
                    parts.addObject().put("text", part.text() == null ? "" : part.text());
                }
            }
        }
        ObjectNode config = body.putObject("generationConfig");
        config.put("responseMimeType", "application/json");
        if (request.responseSchema() != null) {
            config.set("responseJsonSchema", request.responseSchema());
        }
        config.put("temperature", request.temperature());
        if (request.maxOutputTokens() > 0) {
            config.put("maxOutputTokens", request.maxOutputTokens());
        }
        return body;
    }

    private LlmAnswer answer(byte[] body, long latencyMs) {
        JsonNode response = parse(body);
        String version = text(response.path("modelVersion"));
        String usedModel = version == null ? model : cut(version, 100);
        String blockReason = response.path("promptFeedback").path("blockReason").asText("");
        if (!blockReason.isEmpty()) {
            log.info("Gemini refused an assistant request (blockReason {})", cut(blockReason, 50));
            throw failure(LlmException.Kind.BLOCKED, "blockReason " + cut(blockReason, 50), true);
        }
        JsonNode candidates = response.path("candidates");
        if (!candidates.isArray() || candidates.isEmpty()) {
            throw error("answer without candidates");
        }
        JsonNode candidate = candidates.get(0);
        String finish = candidate.path("finishReason").asText("");
        if (UNSAFE_FINISH_REASONS.contains(finish)) {
            log.info("Gemini stopped an assistant answer (finishReason {})", finish);
            throw failure(LlmException.Kind.BLOCKED, "finishReason " + finish, true);
        }
        String text = answerText(candidate).strip();
        if ("MAX_TOKENS".equals(finish)) {
            log.warn("Assistant model answer unusable: cut at maxOutputTokens after {} characters", text.length());
            throw new LlmRequestException(LlmException.Kind.ERROR, "finishReason MAX_TOKENS", true, true);
        }
        boolean stopped = "STOP".equals(finish)
                || (finish.isEmpty() || "FINISH_REASON_UNSPECIFIED".equals(finish)) && !text.isEmpty();
        if (!stopped) {
            throw error("finishReason " + (finish.isEmpty() ? "missing" : cut(finish, 50)));
        }
        if (text.isEmpty()) {
            throw error("answer without text");
        }
        Matcher fenced = FENCED.matcher(text);
        if (fenced.matches()) {
            text = fenced.group(1);
        }
        JsonNode meta = response.path("usageMetadata");
        Integer promptTokens = meta.path("promptTokenCount").isNumber() ? meta.path("promptTokenCount").asInt() : null;
        Integer outputTokens = meta.path("candidatesTokenCount").isNumber()
                ? meta.path("candidatesTokenCount").asInt() : null;
        return new LlmAnswer(text, usedModel, promptTokens, outputTokens, latencyMs);
    }

    /** The answer's text parts in order, without thoughts. */
    private static String answerText(JsonNode candidate) {
        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (part.path("text").isTextual() && !part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asText());
            }
        }
        return text.toString();
    }

    private JsonNode parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw error("empty answer");
        }
        try {
            JsonNode node = json.readTree(body);
            if (node == null || !node.isObject()) {
                throw error("answer is not a JSON object");
            }
            return node;
        } catch (IOException e) {
            throw error("answer is not JSON");
        }
    }

    /** An answer came back but cannot be used: the request was sent. */
    private static LlmException error(String why) {
        log.warn("Assistant model answer unusable: {}", why);
        return failure(LlmException.Kind.ERROR, why, true);
    }

    private static LlmException failure(LlmException.Kind kind, String message, boolean sent) {
        return new LlmRequestException(kind, message, sent, false);
    }

    // ---------------------------------------------------------------- failures

    /** Google's error JSON ({@code error.status}, {@code error.message}, API_KEY_INVALID), or the body itself. */
    private LlmException httpFailure(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String body = e.getResponseBodyAsString(StandardCharsets.UTF_8);
        String googleStatus = null;
        String message = null;
        boolean keyInvalid = false;
        try {
            JsonNode error = json.readTree(body).path("error");
            googleStatus = text(error.path("status"));
            message = text(error.path("message"));
            for (JsonNode detail : error.path("details")) {
                keyInvalid |= "API_KEY_INVALID".equals(detail.path("reason").asText());
            }
        } catch (IOException | RuntimeException ignored) {
            // not Google's error JSON
        }
        if (message == null) {
            String plain = body.replaceAll("\\s+", " ").strip();
            message = plain.isEmpty() ? e.getStatusText() : plain;
        }
        String what = "HTTP " + status + (googleStatus == null ? "" : " " + cut(googleStatus, 100)) + ": "
                + cut(scrub(message), 300);
        boolean severe = status == 403 || status == 404 || keyInvalid
                || status == 400 && "FAILED_PRECONDITION".equals(googleStatus);
        if (severe) {
            serviceFailedAtMs = nowMs();
            log.error("Assistant model request failed, check the key, the model and the Google project: {}", what);
            return failure(LlmException.Kind.ERROR, what, true);
        }
        if (status == 429 || status >= 500) {
            serviceFailedAtMs = nowMs();
            log.warn("Assistant model request failed (paused {} s): {}", failurePauseMs / 1000, what);
            return failure(LlmException.Kind.BUSY, what, true);
        }
        log.warn("Assistant model request refused: {}", what);
        return failure(LlmException.Kind.ERROR, what, true);
    }

    /** No answer at all (connection refused or reset, timeout, DNS): a failure of the service. */
    private LlmException networkFailure(RestClientException e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        serviceFailedAtMs = nowMs();
        String what = root.getClass().getSimpleName() + ": " + cut(scrub(String.valueOf(root.getMessage())), 300);
        log.warn("Assistant model unreachable (paused {} s): {}", failurePauseMs / 1000, what);
        return failure(LlmException.Kind.BUSY, what, true);
    }

    // ---------------------------------------------------------------- pacing and pause after failures

    /** Null when the request may start now (its start reserved, after waiting for its turn), otherwise why not. */
    private String mayStart() {
        String paused = pausedAfterFailure();
        if (paused != null) {
            return paused;
        }
        long wait = pacer.reserve(nowMs(), slotWaitMs);
        if (wait < 0) {
            return "no free request in the next " + slotWaitMs + " ms (" + requestsPerMinute + " a minute)";
        }
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "interrupted while waiting for a free request";
            }
        }
        return pausedAfterFailure();
    }

    private String pausedAfterFailure() {
        Long failedAt = serviceFailedAtMs;
        if (failedAt == null) {
            return null;
        }
        long ago = nowMs() - failedAt;
        if (ago >= failurePauseMs) {
            return null;
        }
        return "Gemini failed " + ago + " ms ago; not asked again before " + (failurePauseMs - ago) + " ms from now";
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    /**
     * Start times of the last requests: a new one starts no earlier than {@link #WINDOW_MS} after the one
     * {@code perMinute} places back (as in {@code GeminiMediaReader}).
     */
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

    /** Counting must never break a call: a failed count is only logged. */
    private void count(String service) {
        try {
            usage.count(service == null || service.isBlank() ? "GEMINI_ASSISTANT" : service);
        } catch (RuntimeException e) {
            log.warn("Could not count a {} request in api_usage: {}", service, e.getMessage());
        }
    }

    private String scrub(String message) {
        return message == null ? "" : message.replace(apiKey, "[key]");
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText().strip() : null;
    }

    static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
