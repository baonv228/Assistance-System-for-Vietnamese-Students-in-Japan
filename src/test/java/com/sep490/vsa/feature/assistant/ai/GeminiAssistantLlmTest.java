package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmAnswer;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmRequest;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Part;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Turn;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link GeminiAssistantLlm} against a local stand-in for the Gemini API (no internet, no real key): the request it
 * sends, how it reads answers and refusals, the per-minute budget, the pause after a failure of the service and what is
 * counted in usage_counters. Canned answers follow the generateContent spec.
 */
class GeminiAssistantLlmTest {

    /** The wait before asking an overloaded model again, short in tests. */
    private static final Duration RETRY = Duration.ofMillis(20);

    private static final String KEY = "test-assistant-key-0123456789";
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String PATH = "/v1beta/models/gemini-3.5-flash-lite:generateContent";
    private static final String FALLBACK = "gemini-3.1-flash-lite";
    private static final String FALLBACK_PATH = "/v1beta/models/gemini-3.1-flash-lite:generateContent";
    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3, (byte) 0xFB, (byte) 0xEF};

    private final ObjectMapper json = new ObjectMapper();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<String> counted = new CopyOnWriteArrayList<>();
    /** Answers in order; the last one repeats. */
    private final Deque<Reply> replies = new ConcurrentLinkedDeque<>();
    private volatile long replyDelayMs;
    /** A model answering only after 1.5 s; null for none. */
    private volatile String slowModel;
    private HttpServer server;
    private ExecutorService threads;
    private String base;

    private record Received(String method, String path, String query, String key, String contentType, byte[] body) {
    }

    private record Reply(int status, String body) {
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        threads = Executors.newCachedThreadPool();
        server.setExecutor(threads);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("x-goog-api-key"),
                exchange.getRequestHeaders().getFirst("Content-Type"), body));
        if (slowModel != null && exchange.getRequestURI().getPath().contains(slowModel + ":")) {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (replyDelayMs > 0) {
            try {
                Thread.sleep(replyDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Reply reply = replies.size() > 1 ? replies.poll() : replies.peek();
        if (reply == null) {
            reply = new Reply(200, answer("{\"found\":false}", "STOP"));
        }
        byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(reply.status(), out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            exchange.getResponseBody().write(out);
        }
        exchange.close();
    }

    // ---------------------------------------------------------------- helpers

    private GeminiAssistantLlm llm(int perMinute, Duration slotWait, Duration pause, Duration readTimeout) {
        return new GeminiAssistantLlm(KEY, MODEL, base + "/", perMinute, json, counted::add, slotWait, pause,
                readTimeout, RETRY);
    }

    private GeminiAssistantLlm llm() {
        return llm(60, Duration.ofSeconds(2), Duration.ofMinutes(2), Duration.ofSeconds(5));
    }

    private GeminiAssistantLlm withFallback(Duration pause) {
        return new GeminiAssistantLlm(KEY, MODEL, List.of(" " + FALLBACK + " ", "", MODEL), base + "/", 60, json,
                counted::add, Duration.ofSeconds(2), pause, Duration.ofSeconds(5), RETRY);
    }

    private LlmRequest request(String usage) {
        ObjectNode schema = json.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties").putObject("found").put("type", "boolean");
        return new LlmRequest(usage, "Rules here",
                List.of(Turn.user(Part.text("Câu trước?")), Turn.model("Trả lời trước."),
                        Turn.user(Part.image(PHOTO, "image/jpeg"), Part.text("PASSAGES\n[1] A\nB\n\nQUESTION\nC?"))),
                schema, 0.2, 2048);
    }

    private String answer(String text, String finishReason) {
        ObjectNode root = json.createObjectNode();
        ObjectNode candidate = root.putArray("candidates").addObject();
        ObjectNode content = candidate.putObject("content");
        content.put("role", "model");
        content.putArray("parts").addObject().put("text", text);
        if (finishReason != null) {
            candidate.put("finishReason", finishReason);
        }
        root.put("modelVersion", "gemini-3.5-flash-lite-001");
        root.putObject("usageMetadata").put("promptTokenCount", 812).put("candidatesTokenCount", 95);
        return root.toString();
    }

    private static String googleError(int code, String status, String message) {
        return "{\"error\":{\"code\":" + code + ",\"message\":\"" + message + "\",\"status\":\"" + status + "\"}}";
    }

    private void reply(int status, String body) {
        replies.add(new Reply(status, body));
    }

    private static LlmException.Kind kindOf(Runnable call) {
        try {
            call.run();
        } catch (LlmException e) {
            return e.kind();
        }
        throw new AssertionError("no LlmException");
    }

    private static LlmException failureOf(Runnable call) {
        try {
            call.run();
        } catch (LlmException e) {
            return e;
        }
        throw new AssertionError("no LlmException");
    }

    // ---------------------------------------------------------------- tests

    @Test
    void sendsSystemRulesTurnsPhotosAndSchemaWithTheKeyInTheHeaderOnly() throws Exception {
        reply(200, answer("{\"found\":true,\"answer\":\"Có [1]\"}", "STOP"));
        LlmAnswer result = llm().generate(request("GEMINI_ASSISTANT_CHAT"));

        assertThat(result.text()).isEqualTo("{\"found\":true,\"answer\":\"Có [1]\"}");
        assertThat(result.model()).isEqualTo("gemini-3.5-flash-lite-001");
        assertThat(result.promptTokens()).isEqualTo(812);
        assertThat(result.outputTokens()).isEqualTo(95);
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(received).hasSize(1);
        Received sent = received.get(0);
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.path()).isEqualTo(PATH);
        assertThat(sent.query()).isNull();
        assertThat(sent.key()).isEqualTo(KEY);
        assertThat(sent.contentType()).startsWith("application/json");
        JsonNode body = json.readTree(sent.body());
        assertThat(body.toString()).doesNotContain(KEY);
        assertThat(body.at("/systemInstruction/parts/0/text").asText()).isEqualTo("Rules here");
        assertThat(body.at("/contents/0/role").asText()).isEqualTo("user");
        assertThat(body.at("/contents/0/parts/0/text").asText()).isEqualTo("Câu trước?");
        assertThat(body.at("/contents/1/role").asText()).isEqualTo("model");
        assertThat(body.at("/contents/1/parts/0/text").asText()).isEqualTo("Trả lời trước.");
        assertThat(body.at("/contents/2/role").asText()).isEqualTo("user");
        assertThat(body.at("/contents/2/parts/0/inlineData/mimeType").asText()).isEqualTo("image/jpeg");
        assertThat(Base64.getDecoder().decode(body.at("/contents/2/parts/0/inlineData/data").asText())).isEqualTo(PHOTO);
        assertThat(body.at("/contents/2/parts/1/text").asText()).startsWith("PASSAGES");
        assertThat(body.at("/generationConfig/responseMimeType").asText()).isEqualTo("application/json");
        assertThat(body.at("/generationConfig/responseJsonSchema/properties/found/type").asText()).isEqualTo("boolean");
        assertThat(body.at("/generationConfig/temperature").asDouble()).isEqualTo(0.2);
        assertThat(body.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(2048);
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_CHAT");
    }

    @Test
    void aJsonFenceIsRemovedAndThoughtsAreLeftOut() {
        ObjectNode root = json.createObjectNode();
        ObjectNode candidate = root.putArray("candidates").addObject();
        var parts = candidate.putObject("content").putArray("parts");
        parts.addObject().put("text", "thinking about it").put("thought", true);
        parts.addObject().put("text", "```json\n{\"found\":false}\n```");
        candidate.put("finishReason", "STOP");
        reply(200, root.toString());

        LlmAnswer result = llm().generate(request("GEMINI_ASSISTANT_DOCUMENT"));

        assertThat(result.text()).isEqualTo("{\"found\":false}");
        assertThat(result.model()).isEqualTo(MODEL);
        assertThat(result.promptTokens()).isNull();
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_DOCUMENT");
    }

    @Test
    void anAnswerWithoutAFinishReasonButWithTextIsAccepted() {
        reply(200, answer("{\"found\":true}", null));
        assertThat(llm().generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
    }

    @ParameterizedTest
    @CsvSource({
            "SAFETY, BLOCKED",
            "PROHIBITED_CONTENT, BLOCKED",
            "SPII, BLOCKED",
            "IMAGE_SAFETY, BLOCKED",
            "RECITATION, ERROR",
            "MAX_TOKENS, ERROR",
            "OTHER, ERROR",
    })
    void finishReasonsOtherThanStopAreRefusalsOrErrors(String finishReason, LlmException.Kind kind) {
        reply(200, answer("{\"found\":true}", finishReason));
        GeminiAssistantLlm llm = llm();
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(kind);
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_CHAT");
        // A refusal or a bad answer does not pause the service
        reply(200, answer("{\"found\":true}", "STOP"));
        replies.poll();
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).hasSize(2);
    }

    @Test
    void everyFailureSaysWhetherARequestWentOutAndWhetherTheAnswerWasCut() {
        // An answer cut at maxOutputTokens: an ERROR that went out, marked as cut
        reply(200, answer("{\"found\":tr", "MAX_TOKENS"));
        LlmException cut = failureOf(() -> llm().generate(request("GEMINI_ASSISTANT_DOCUMENT")));
        assertThat(cut).isInstanceOf(LlmRequestException.class);
        assertThat(cut.kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThat(LlmRequestException.wasTruncated(cut)).isTrue();
        assertThat(LlmRequestException.wasSent(cut)).isTrue();

        // Other unusable answers and refusals went out, not cut
        replies.clear();
        reply(200, answer("{\"found\":true}", "OTHER"));
        LlmException other = failureOf(() -> llm().generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(LlmRequestException.wasTruncated(other)).isFalse();
        assertThat(LlmRequestException.wasSent(other)).isTrue();
        replies.clear();
        reply(200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        assertThat(LlmRequestException.wasSent(failureOf(() -> llm().generate(request("GEMINI_ASSISTANT_CHAT")))))
                .isTrue();

        // A rate limit went out; the calls of the pause after it did not
        replies.clear();
        reply(429, googleError(429, "RESOURCE_EXHAUSTED", "Quota exceeded"));
        GeminiAssistantLlm paused = llm();
        LlmException limited = failureOf(() -> paused.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(limited.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(limited)).isTrue();
        LlmException waiting = failureOf(() -> paused.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(waiting.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(waiting)).isFalse();

        // No free request in the minute: nothing went out
        replies.clear();
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm one = llm(1, Duration.ofMillis(50), Duration.ofMinutes(2), Duration.ofSeconds(5));
        one.generate(request("GEMINI_ASSISTANT_CHAT"));
        assertThat(LlmRequestException.wasSent(failureOf(() -> one.generate(request("GEMINI_ASSISTANT_CHAT")))))
                .isFalse();

        // A plain LlmException (another implementation): sent unless BUSY or DISABLED
        assertThat(LlmRequestException.wasSent(new LlmException(LlmException.Kind.ERROR, "x"))).isTrue();
        assertThat(LlmRequestException.wasSent(new LlmException(LlmException.Kind.BLOCKED, "x"))).isTrue();
        assertThat(LlmRequestException.wasSent(new LlmException(LlmException.Kind.BUSY, "x"))).isFalse();
        assertThat(LlmRequestException.wasSent(new LlmException(LlmException.Kind.DISABLED, "x"))).isFalse();
        assertThat(LlmRequestException.wasTruncated(new LlmException(LlmException.Kind.ERROR, "x"))).isFalse();
    }

    @Test
    void aBlockedPromptIsARefusal() {
        reply(200, "{\"promptFeedback\":{\"blockReason\":\"PROHIBITED_CONTENT\"}}");
        assertThat(kindOf(() -> llm().generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BLOCKED);
    }

    @Test
    void unusableAnswersAreErrors() {
        GeminiAssistantLlm llm = llm();
        reply(200, "{\"candidates\":[]}");
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        replies.clear();
        reply(200, answer("   ", "STOP"));
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        replies.clear();
        reply(200, "not json at all");
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        replies.clear();
        reply(200, "");
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        assertThat(received).hasSize(4);
        assertThat(counted).hasSize(4);
    }

    @Test
    void aRateLimitIsBusyAndPausesEveryCallWithoutSendingOrCounting() {
        reply(429, googleError(429, "RESOURCE_EXHAUSTED", "Quota exceeded"));
        GeminiAssistantLlm llm = llm();
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(received).hasSize(1);
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_CHAT");
    }

    @Test
    void anOverloadedModelIsAskedOnceMoreAndAnswers() {
        reply(503, googleError(503, "UNAVAILABLE", "This model is currently experiencing high demand"));
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = llm();
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        // Both requests went out and are counted; no pause after the one that answered
        assertThat(received).hasSize(2);
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_CHAT", "GEMINI_ASSISTANT_CHAT");
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).hasSize(3);
    }

    @Test
    void aServerErrorTwiceIsBusyAndTheServiceIsAskedAgainAfterThePause() throws Exception {
        reply(503, googleError(503, "UNAVAILABLE", "The model is overloaded"));
        reply(500, googleError(500, "INTERNAL", "Internal error"));
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = llm(60, Duration.ofSeconds(2), Duration.ofMillis(300), Duration.ofSeconds(5));
        LlmException busy = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(busy.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(busy)).isTrue();
        assertThat(received).hasSize(2);
        // Paused: nothing sent
        LlmException paused = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(paused.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(paused)).isFalse();
        assertThat(received).hasSize(2);
        Thread.sleep(400);
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).hasSize(3);
        assertThat(counted).hasSize(3);
    }

    @Test
    void anOverloadedModelPausesLessThanARateLimit() {
        reply(503, googleError(503, "UNAVAILABLE", "The model is overloaded"));
        GeminiAssistantLlm llm = llm();
        assertThat(failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT"))).getMessage()).contains("503");
        String paused = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT"))).getMessage();
        // OVERLOAD_PAUSE (20 s), not FAILURE_PAUSE (2 min)
        long left = Long.parseLong(paused.replaceAll(".*before (\\d+) ms from now.*", "$1"));
        assertThat(left).isPositive().isLessThanOrEqualTo(GeminiAssistantLlm.OVERLOAD_PAUSE.toMillis());
        assertThat(received).hasSize(2);
    }

    @Test
    void anOverloadedModelHandsTheQuestionToTheFallbackModelAtOnce() {
        reply(503, googleError(503, "UNAVAILABLE", "This model is currently experiencing high demand"));
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMinutes(2));
        assertThat(llm.model()).isEqualTo(MODEL);
        assertThat(llm.fallbackModels()).containsExactly(FALLBACK);
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).extracting(Received::path).containsExactly(PATH, FALLBACK_PATH);
        assertThat(counted).hasSize(2);
        // The overloaded model rests; the fallback answers meanwhile
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).extracting(Received::path).containsExactly(PATH, FALLBACK_PATH, FALLBACK_PATH);
    }

    @Test
    void aModelOutOfItsQuotaHandsTheQuestionToTheFallbackModel() {
        reply(429, googleError(429, "RESOURCE_EXHAUSTED", "Quota exceeded for metric"));
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMinutes(2));
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received).extracting(Received::path).containsExactly(PATH, FALLBACK_PATH);
    }

    @Test
    void whenTheFallbackIsOverloadedTooItIsAskedOnceMoreThenEveryModelRests() throws Exception {
        reply(503, googleError(503, "UNAVAILABLE", "high demand"));
        reply(503, googleError(503, "UNAVAILABLE", "high demand"));
        reply(503, googleError(503, "UNAVAILABLE", "high demand"));
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMillis(300));
        LlmException busy = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(busy.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(busy)).isTrue();
        assertThat(received).extracting(Received::path).containsExactly(PATH, FALLBACK_PATH, FALLBACK_PATH);
        // Both rest: nothing sent, nothing counted
        LlmException paused = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(LlmRequestException.wasSent(paused)).isFalse();
        assertThat(received).hasSize(3);
        assertThat(counted).hasSize(3);
        // After the pause the model is asked first again
        Thread.sleep(400);
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(received.get(3).path()).isEqualTo(PATH);
    }

    @Test
    void aRequestTheModelRefusesIsNotHandedToTheFallback() {
        reply(400, googleError(400, "INVALID_ARGUMENT", "Request payload size exceeds the limit"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMinutes(2));
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        assertThat(received).extracting(Received::path).containsExactly(PATH);
    }

    @Test
    void aRefusedRequestIsAnErrorWithoutPause() {
        reply(400, googleError(400, "INVALID_ARGUMENT", "Request payload size exceeds the limit"));
        GeminiAssistantLlm llm = llm();
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        assertThat(received).hasSize(2);
    }

    @Test
    void aBadKeyIsAnErrorThatPausesAndTheKeyNeverReachesTheMessage() {
        reply(400, "{\"error\":{\"code\":400,\"message\":\"API key not valid: " + KEY + "\",\"status\":"
                + "\"INVALID_ARGUMENT\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\","
                + "\"reason\":\"API_KEY_INVALID\"}]}}");
        GeminiAssistantLlm llm = llm();
        assertThatThrownBy(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))
                .isInstanceOf(LlmException.class)
                .satisfies(e -> assertThat(((LlmException) e).kind()).isEqualTo(LlmException.Kind.ERROR))
                .hasMessageNotContaining(KEY)
                .hasMessageContaining("[key]");
        // Paused: the next call answers BUSY at once, nothing sent
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(received).hasSize(1);
    }

    @Test
    void aForbiddenProjectPausesToo() {
        reply(403, googleError(403, "PERMISSION_DENIED", "Generative Language API has not been used in project"));
        GeminiAssistantLlm llm = llm();
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.ERROR);
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(received).hasSize(1);
    }

    @Test
    void theBudgetOfTheMinuteAnswersBusyWithoutSendingOrCounting() {
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = llm(1, Duration.ofMillis(50), Duration.ofMinutes(2), Duration.ofSeconds(5));
        assertThat(llm.generate(request("GEMINI_ASSISTANT_CHAT")).text()).isEqualTo("{\"found\":true}");
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(received).hasSize(1);
        assertThat(counted).hasSize(1);
    }

    @Test
    void noAnswerIsBusyCountedAndPaused() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        GeminiAssistantLlm llm = new GeminiAssistantLlm(KEY, MODEL, "http://127.0.0.1:" + closedPort, 60, json,
                counted::add, Duration.ofSeconds(2), Duration.ofMinutes(2), Duration.ofSeconds(5), RETRY);
        LlmException refused = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(refused.kind()).isEqualTo(LlmException.Kind.BUSY);
        // It was tried (counted), so it counts as sent; the calls of the pause after it are not
        assertThat(LlmRequestException.wasSent(refused)).isTrue();
        assertThat(counted).containsExactly("GEMINI_ASSISTANT_CHAT");
        LlmException paused = failureOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")));
        assertThat(paused.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(paused)).isFalse();
        assertThat(counted).hasSize(1);
    }

    @Test
    void aSlowAnswerTimesOutAsBusy() {
        replyDelayMs = 1_500;
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = llm(60, Duration.ofSeconds(2), Duration.ofMinutes(2), Duration.ofMillis(300));
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(counted).hasSize(1);
    }

    private LlmRequest within(Duration limit) {
        LlmRequest request = request("GEMINI_ASSISTANT_CHAT");
        return new LlmRequest(request.usageService(), request.systemInstruction(), request.turns(),
                request.responseSchema(), request.temperature(), request.maxOutputTokens(), limit);
    }

    private long models(String model) {
        return received.stream().filter(r -> r.path().contains(model + ":")).count();
    }

    @Test
    void withATimeLimitAModelThatDoesNotAnswerHandsTheQuestionToTheNextOne() {
        // Retest TC003: the first model hung and the member waited more than 30 s for "đang bận"
        slowModel = MODEL;
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMinutes(2));
        long started = System.nanoTime();
        assertThat(llm.generate(within(Duration.ofMillis(1_200))).text()).isEqualTo("{\"found\":true}");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_400));
        assertThat(counted).hasSize(2);
        assertThat(models(FALLBACK)).isEqualTo(1);
        // The slow model rests: the next question goes straight to the other one
        llm.generate(within(Duration.ofMillis(1_200)));
        assertThat(models(MODEL)).isEqualTo(1);
        assertThat(models(FALLBACK)).isEqualTo(2);
    }

    @Test
    void withATimeLimitTheMemberNeverWaitsMuchLongerThanIt() {
        replyDelayMs = 3_000;
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = withFallback(Duration.ofMinutes(2));
        long started = System.nanoTime();
        LlmException failed = failureOf(() -> llm.generate(within(Duration.ofMillis(800))));
        assertThat(failed.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(failed)).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_600));
    }

    @Test
    void waitingForASlotCountsTowardTheTimeLimit() {
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = llm(1, Duration.ofSeconds(90), Duration.ofMinutes(2), Duration.ofSeconds(5));
        llm.generate(within(Duration.ofSeconds(4)));
        LlmException failed = failureOf(() -> llm.generate(within(Duration.ofSeconds(4))));
        assertThat(failed.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(LlmRequestException.wasSent(failed)).isFalse();
        assertThat(received).hasSize(1);
    }

    @Test
    void withoutATimeLimitATimeoutIsNotHandedOn() {
        slowModel = MODEL;
        reply(200, answer("{\"found\":true}", "STOP"));
        GeminiAssistantLlm llm = new GeminiAssistantLlm(KEY, MODEL, List.of(FALLBACK), base + "/", 60, json,
                counted::add, Duration.ofSeconds(2), Duration.ofMinutes(2), Duration.ofMillis(300), RETRY);
        assertThat(kindOf(() -> llm.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.BUSY);
        assertThat(models(FALLBACK)).isZero();
    }

    @Test
    void withoutAKeyTheConfigurationGivesTheDisabledStandIn() {
        AssistantLlmConfig config = new AssistantLlmConfig();
        AssistantLlm none = config.assistantLlm("  ", MODEL, "", base, 8, json, counted::add);
        assertThat(none.aiEnabled()).isFalse();
        assertThat(none.model()).isEqualTo("none");
        assertThat(kindOf(() -> none.generate(request("GEMINI_ASSISTANT_CHAT")))).isEqualTo(LlmException.Kind.DISABLED);
        assertThat(received).isEmpty();
        assertThat(counted).isEmpty();

        AssistantLlm gemini = config.assistantLlm(" " + KEY + " ", MODEL, " " + FALLBACK + " , ,", base, 8, json,
                counted::add);
        assertThat(gemini).isInstanceOf(GeminiAssistantLlm.class);
        assertThat(gemini.aiEnabled()).isTrue();
        assertThat(gemini.model()).isEqualTo(MODEL);
        assertThat(((GeminiAssistantLlm) gemini).fallbackModels()).containsExactly(FALLBACK);
        assertThat(((GeminiAssistantLlm) config.assistantLlm(KEY, MODEL, "", base, 8, json, counted::add))
                .fallbackModels()).isEmpty();
    }

    @Test
    void badSettingsStopTheStart() {
        assertThatThrownBy(() -> new GeminiAssistantLlm(KEY, MODEL, base, 0, json, counted::add))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiAssistantLlm(KEY, " ", base, 8, json, counted::add))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
