package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient.EmbeddingInput;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;
import com.sep490.vsa.feature.assistant.knowledge.Passage;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.lucene.codecs.lucene99.Lucene99HnswVectorsFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.within;

/**
 * The real HTTP client against a local stand-in for the Gemini embedding API (no internet, no key): what it sends, how
 * it reads and normalises the vectors, the batches of 50, the request budget, the pause after a failure of the service
 * and the key kept out of every message. Answers follow the API's shapes ({@code embeddings[].values}).
 */
class GeminiEmbeddingClientTest {

    private static final String KEY = "test-gemini-key-0123456789";
    private static final String MODEL = "gemini-embedding-001";
    private static final String BATCH_PATH = "/v1beta/models/gemini-embedding-001:batchEmbedContents";
    private static final String QUERY_PATH = "/v1beta/models/gemini-embedding-001:embedContent";
    private static final int DIMS = 8;
    private static final Pattern NUMBERED = Pattern.compile("t(\\d+)");

    private final ObjectMapper json = new ObjectMapper();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<String> counted = new CopyOnWriteArrayList<>();
    /** Answers for the next requests, in order; when empty, a good answer built from the request. */
    private final Deque<Reply> replies = new ConcurrentLinkedDeque<>();
    private HttpServer server;
    private ExecutorService serverThreads;
    private String base;

    private record Request(String method, String path, String query, Map<String, List<String>> headers,
                           JsonNode body) {

        String header(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    private record Reply(int status, String body) {
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] raw = exchange.getRequestBody().readAllBytes();
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(exchange.getRequestHeaders());
        JsonNode body = raw.length == 0 ? null : json.readTree(raw);
        Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(), headers, body);
        requests.add(request);
        Reply reply = replies.poll();
        if (reply == null) {
            reply = good(request);
        }
        byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(reply.status(), out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            exchange.getResponseBody().write(out);
        }
        exchange.close();
    }

    /**
     * A good answer: for a text "t{n}" the vector [1, n, 0, …] (12 values, the last four 100, which the client must cut
     * off), so the order of the vectors can be checked; [3, 4, 0, …] for a question.
     */
    private Reply good(Request request) {
        if (request.path().equals(BATCH_PATH)) {
            ObjectNode root = json.createObjectNode();
            ArrayNode embeddings = root.putArray("embeddings");
            for (JsonNode item : request.body().path("requests")) {
                Matcher m = NUMBERED.matcher(item.path("content").path("parts").path(0).path("text").asText());
                embeddings.addObject().set("values", values(1, m.matches() ? Integer.parseInt(m.group(1)) : 0));
            }
            return new Reply(200, root.toString());
        }
        if (request.path().equals(QUERY_PATH)) {
            ObjectNode root = json.createObjectNode();
            root.putObject("embedding").set("values", values(3, 4));
            return new Reply(200, root.toString());
        }
        return new Reply(404, googleError(404, "NOT_FOUND", "Not found: " + request.path()));
    }

    private ArrayNode values(double first, double second) {
        ArrayNode values = json.createArrayNode();
        values.add(first).add(second);
        for (int i = 2; i < DIMS; i++) {
            values.add(0.0);
        }
        for (int i = 0; i < 4; i++) {
            values.add(100.0);
        }
        return values;
    }

    private static String googleError(int code, String status, String message) {
        return """
                {"error": {"code": %d, "message": "%s", "status": "%s"}}""".formatted(code, message, status);
    }

    private GeminiEmbeddingClient client() {
        return client(100, Duration.ofSeconds(30));
    }

    private GeminiEmbeddingClient client(int perMinute, Duration failurePause) {
        return client(base, perMinute, failurePause);
    }

    private GeminiEmbeddingClient client(String baseUrl, int perMinute, Duration failurePause) {
        return new GeminiEmbeddingClient(KEY, MODEL, baseUrl, DIMS, perMinute, json, counted::add,
                Duration.ofMillis(200), Duration.ofMillis(200), failurePause);
    }

    private static List<EmbeddingInput> numbered(int count) {
        List<EmbeddingInput> inputs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            inputs.add(new EmbeddingInput("Tiêu đề " + i, "t" + i));
        }
        return inputs;
    }

    // ---------------------------------------------------------------- what is sent and read

    @Test
    void describesTheModelWithItsDimensions() {
        assertThat(client().model()).isEqualTo("gemini-embedding-001@8");
        assertThat(client().dimensions()).isEqualTo(DIMS);
        assertThat(client().aiEnabled()).isTrue();
        GeminiEmbeddingClient prefixed = new GeminiEmbeddingClient(KEY, " models/" + MODEL + " ", base, 768, 20, json,
                ApiUsageCounter.NONE);
        assertThat(prefixed.model()).isEqualTo("gemini-embedding-001@768");
    }

    @Test
    void refusesASettingThatCannotWork() {
        assertThatThrownBy(() -> new GeminiEmbeddingClient(" ", MODEL, base, DIMS, 20, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, "", base, DIMS, 20, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, MODEL, base, 4, 20, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, MODEL, base, 4000, 20, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, MODEL, base, DIMS, 0, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Gemini offers 1536 and 3072, but Lucene's vector index takes at most 1024: such a setting stops the start. */
    @ParameterizedTest
    @ValueSource(ints = {1025, 1536, 3072})
    void dimensionsLuceneCannotIndexAreRefusedWithTheSettingsName(int dimensions) {
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, MODEL, base, dimensions, 20, json,
                ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.assistant.gemini.embedding-dimensions")
                .hasMessageContaining("8–1024")
                .hasMessageContaining("was " + dimensions);
    }

    @Test
    void theLimitIsLucenesAndAVectorOfThatLengthIsIndexedAndFound() {
        assertThat(EmbeddingConfig.MAX_DIMENSIONS).isEqualTo(1024)
                .isEqualTo(new Lucene99HnswVectorsFormat().getMaxDimensions("vec"));
        GeminiEmbeddingClient widest = new GeminiEmbeddingClient(KEY, MODEL, base, 1024, 20, json,
                ApiUsageCounter.NONE);
        assertThat(widest.dimensions()).isEqualTo(1024);
        assertThat(widest.model()).isEqualTo("gemini-embedding-001@1024");

        // 1024: built and searched by its vector; 1025: Lucene refuses it (what every run did with 1536 / 3072)
        float[] vector = new float[1024];
        vector[3] = 1f;
        KnowledgeSearchEngine engine = KnowledgeSearchEngine.build(List.of(new Passage(1, 1, "MANUAL", null,
                "Tiêu đề", null, "nội dung bất kỳ", null, null, vector)), widest.model());
        assertThat(engine.vectorCount()).isEqualTo(1);
        assertThat(engine.dimensions()).isEqualTo(1024);
        KnowledgeSearchEngine.Outcome outcome = engine.search("zzz", vector, 5,
                KnowledgeSearchEngine.Settings.defaultsFor(widest.model()));
        assertThat(outcome.mode()).isEqualTo("HYBRID");
        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.bestCosine()).isCloseTo(1.0, within(1e-6));
        float[] tooLong = new float[1025];
        tooLong[3] = 1f;
        assertThatThrownBy(() -> KnowledgeSearchEngine.build(List.of(new Passage(1, 1, "MANUAL", null, "Tiêu đề",
                null, "nội dung bất kỳ", null, null, tooLong)), "x@1025"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theApplicationDoesNotStartWithDimensionsLuceneCannotIndex() {
        EmbeddingConfig config = new EmbeddingConfig();
        // Both branches: with a key (Gemini) and without (the offline stand-in uses the same setting)
        assertThatThrownBy(() -> config.embeddingClient(KEY, MODEL, base, 1536, 20, 90, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.assistant.gemini.embedding-dimensions must be within 8–1024");
        assertThatThrownBy(() -> config.embeddingClient("", MODEL, base, 3072, 20, 90, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("was 3072");
        assertThatThrownBy(() -> config.embeddingClient("", MODEL, base, 4, 20, 90, json, ApiUsageCounter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(config.embeddingClient("", MODEL, base, 1024, 20, 90, json, ApiUsageCounter.NONE))
                .isInstanceOf(DevEmbeddingClient.class)
                .extracting(EmbeddingClient::dimensions).isEqualTo(1024);
        assertThat(config.embeddingClient(KEY, MODEL, base, 768, 20, 90, json, ApiUsageCounter.NONE))
                .isInstanceOf(GeminiEmbeddingClient.class)
                .extracting(EmbeddingClient::model).isEqualTo("gemini-embedding-001@768");
    }

    @Test
    void passagesGoAsOneBatchWithTitleTaskAndDimensions() {
        List<float[]> vectors = client().embedDocuments(List.of(new EmbeddingInput("Thẻ cư trú › Khi bị mất", "t7"),
                new EmbeddingInput(null, "  ")));
        assertThat(requests).hasSize(1);
        Request request = requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(BATCH_PATH);
        assertThat(request.query()).isNull();
        assertThat(request.header("x-goog-api-key")).isEqualTo(KEY);
        assertThat(request.header("Content-Type")).startsWith("application/json");
        JsonNode first = request.body().path("requests").path(0);
        assertThat(first.path("model").asText()).isEqualTo("models/gemini-embedding-001");
        assertThat(first.path("content").path("parts").path(0).path("text").asText()).isEqualTo("t7");
        assertThat(first.path("taskType").asText()).isEqualTo("RETRIEVAL_DOCUMENT");
        assertThat(first.path("title").asText()).isEqualTo("Thẻ cư trú › Khi bị mất");
        assertThat(first.path("outputDimensionality").asInt()).isEqualTo(DIMS);
        JsonNode second = request.body().path("requests").path(1);
        assertThat(second.has("title")).isFalse();
        // A blank passage is sent as "-" (Google refuses an empty part)
        assertThat(second.path("content").path("parts").path(0).path("text").asText()).isEqualTo("-");

        assertThat(vectors).hasSize(2);
        // [1, 7, 0 …] cut to 8 values and normalised: the four 100s of the answer are not part of it
        double n = Math.sqrt(1 + 49);
        assertThat(vectors.get(0)).hasSize(DIMS);
        assertThat(vectors.get(0)[0]).isCloseTo((float) (1 / n), within(1e-6f));
        assertThat(vectors.get(0)[1]).isCloseTo((float) (7 / n), within(1e-6f));
        assertThat(vectors.get(1)[0]).isCloseTo(1f, within(1e-6f));
        assertThat(counted).containsExactly(GeminiEmbeddingClient.USAGE);
    }

    @Test
    void manyPassagesGoInBatchesOfFiftyAndKeepTheirOrder() {
        List<float[]> vectors = client().embedDocuments(numbered(120));
        assertThat(requests).extracting(r -> r.body().path("requests").size()).containsExactly(50, 50, 20);
        assertThat(counted).hasSize(3).containsOnly("GEMINI_EMBED");
        assertThat(vectors).hasSize(120);
        for (int i = 0; i < 120; i++) {
            float[] v = vectors.get(i);
            assertThat((double) v[1] / v[0]).as("vector %d", i).isCloseTo(i, within(1e-3));
            assertThat(norm(v)).isCloseTo(1.0, within(1e-5));
        }
        assertThat(client().embedDocuments(List.of())).isEmpty();
        assertThat(requests).hasSize(3);
    }

    @Test
    void aLongTextIsCutBeforeSending() {
        String longText = "a".repeat(GeminiEmbeddingClient.TEXT_MAX + 500);
        client().embedDocuments(List.of(new EmbeddingInput("x".repeat(400), longText)));
        JsonNode sent = requests.get(0).body().path("requests").path(0);
        assertThat(sent.path("content").path("parts").path(0).path("text").asText())
                .hasSize(GeminiEmbeddingClient.TEXT_MAX);
        assertThat(sent.path("title").asText()).hasSize(300);
    }

    @Test
    void aQuestionGoesToEmbedContentWithTheQueryTask() {
        float[] vector = client().embedQuery("Làm mất thẻ cư trú thì sao?");
        Request request = requests.get(0);
        assertThat(request.path()).isEqualTo(QUERY_PATH);
        assertThat(request.header("x-goog-api-key")).isEqualTo(KEY);
        JsonNode body = request.body();
        assertThat(body.path("model").asText()).isEqualTo("models/gemini-embedding-001");
        assertThat(body.path("content").path("parts").path(0).path("text").asText())
                .isEqualTo("Làm mất thẻ cư trú thì sao?");
        assertThat(body.path("taskType").asText()).isEqualTo("RETRIEVAL_QUERY");
        assertThat(body.path("outputDimensionality").asInt()).isEqualTo(DIMS);
        assertThat(body.has("title")).isFalse();
        assertThat(vector).hasSize(DIMS);
        assertThat(vector[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(vector[1]).isCloseTo(0.8f, within(1e-6f));
        assertThat(counted).containsExactly("GEMINI_EMBED");
    }

    @Test
    void anEmptyQuestionIsNotSent() {
        LlmException e = catchThrowableOfType(() -> client().embedQuery("  "), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThat(requests).isEmpty();
        assertThat(counted).isEmpty();
    }

    // ---------------------------------------------------------------- answers that are not vectors

    @Test
    void anAnswerWithTooFewVectorsIsAnError() {
        replies.add(new Reply(200, "{\"embeddings\": [{\"values\": [1,0,0,0,0,0,0,0]}]}"));
        GeminiEmbeddingClient client = client();
        LlmException e = catchThrowableOfType(() -> client.embedDocuments(numbered(2)), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        // Not the service failing: the next call is sent
        client.embedQuery("thẻ cư trú");
        assertThat(requests).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"embedding\": {\"values\": [1, 2, 3]}}",
            "{\"embedding\": {\"values\": [1, \"x\", 0, 0, 0, 0, 0, 0]}}",
            "{\"embedding\": {\"values\": [0, 0, 0, 0, 0, 0, 0, 0, 5]}}",
            "{\"embedding\": {}}",
            "[1, 2]",
            "not json"})
    void aVectorThatCannotBeUsedIsAnError(String answer) {
        replies.add(new Reply(200, answer));
        LlmException e = catchThrowableOfType(() -> client().embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThat(counted).containsExactly("GEMINI_EMBED");
    }

    // ---------------------------------------------------------------- failures and the pause

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void aBusyOrFailingServiceIsBusyAndNotAskedAgainForAWhile(int status) {
        replies.add(new Reply(status, googleError(status, status == 429 ? "RESOURCE_EXHAUSTED" : "UNAVAILABLE",
                "Try again later")));
        GeminiEmbeddingClient client = client();
        LlmException first = catchThrowableOfType(() -> client.embedDocuments(numbered(3)), LlmException.class);
        assertThat(first.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(first.getMessage()).contains("HTTP " + status);
        LlmException second = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(second.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(requests).hasSize(1);
        assertThat(counted).hasSize(1);
    }

    @Test
    void theServiceIsAskedAgainOnceThePauseIsOver() throws InterruptedException {
        replies.add(new Reply(503, googleError(503, "UNAVAILABLE", "overloaded")));
        GeminiEmbeddingClient client = client(100, Duration.ofMillis(300));
        assertThatThrownBy(() -> client.embedQuery("thẻ cư trú")).isInstanceOf(LlmException.class);
        assertThatThrownBy(() -> client.embedQuery("thẻ cư trú")).isInstanceOf(LlmException.class);
        assertThat(requests).hasSize(1);
        Thread.sleep(400);
        assertThat(client.embedQuery("thẻ cư trú")).hasSize(DIMS);
        assertThat(requests).hasSize(2);
    }

    @Test
    void aRequestGoogleRefusesIsAnErrorOfThatRequestOnly() {
        replies.add(new Reply(400, googleError(400, "INVALID_ARGUMENT", "Request contains an invalid argument.")));
        GeminiEmbeddingClient client = client();
        LlmException e = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThat(e.getMessage()).contains("HTTP 400 INVALID_ARGUMENT");
        assertThat(client.embedQuery("thẻ cư trú")).hasSize(DIMS);
        assertThat(requests).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404})
    void aRefusedKeyOrModelIsAnErrorAndPausesTheCalls(int status) {
        replies.add(new Reply(status, googleError(status, status == 403 ? "PERMISSION_DENIED" : "NOT_FOUND",
                "refused")));
        GeminiEmbeddingClient client = client();
        LlmException e = catchThrowableOfType(() -> client.embedDocuments(numbered(1)), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        LlmException next = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(next.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(requests).hasSize(1);
    }

    @Test
    void anInvalidKeyIsAnErrorAndPausesTheCalls() {
        replies.add(new Reply(400, """
                {"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.",
                  "status": "INVALID_ARGUMENT",
                  "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo", "reason": "API_KEY_INVALID",
                               "domain": "googleapis.com"}]}}"""));
        GeminiEmbeddingClient client = client();
        LlmException e = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.ERROR);
        assertThat(catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class).kind())
                .isEqualTo(LlmException.Kind.BUSY);
        assertThat(requests).hasSize(1);
    }

    @Test
    void noAnswerAtAllIsBusyAndCounted() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        GeminiEmbeddingClient client = client("http://127.0.0.1:" + closedPort, 100, Duration.ofSeconds(30));
        LlmException e = catchThrowableOfType(() -> client.embedDocuments(numbered(2)), LlmException.class);
        assertThat(e.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(e.getMessage()).contains("got no answer");
        assertThat(counted).containsExactly("GEMINI_EMBED");
    }

    @Test
    void theKeyNeverReachesAMessage() {
        replies.add(new Reply(400, googleError(400, "INVALID_ARGUMENT", "Bad request for key " + KEY)));
        LlmException e = catchThrowableOfType(() -> client().embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(e.getMessage()).doesNotContain(KEY).contains("[key]");
    }

    @Test
    void requestsBeyondTheMinuteBudgetAreBusyWithoutBeingSent() {
        GeminiEmbeddingClient client = client(1, Duration.ofSeconds(30));
        assertThat(client.embedQuery("thẻ cư trú")).hasSize(DIMS);
        LlmException query = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(query.kind()).isEqualTo(LlmException.Kind.BUSY);
        LlmException documents = catchThrowableOfType(() -> client.embedDocuments(numbered(1)), LlmException.class);
        assertThat(documents.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(requests).hasSize(1);
        assertThat(counted).hasSize(1);
    }

    @Test
    void everyTextOfABatchCountsInTheBudgetOfTexts() {
        GeminiEmbeddingClient client = new GeminiEmbeddingClient(KEY, MODEL, base, DIMS, 20, 60, json, counted::add,
                Duration.ofMillis(200), Duration.ofMillis(200), Duration.ofSeconds(30));
        assertThat(client.embedDocuments(numbered(40))).hasSize(40);
        // Passages use 80 % of the 60 texts: 40 + 9 would pass 48 in the minute, not sent
        LlmException batch = catchThrowableOfType(() -> client.embedDocuments(numbered(9)), LlmException.class);
        assertThat(batch.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(batch.getMessage()).contains("9 texts");
        assertThat(client.embedDocuments(numbered(8))).hasSize(8);
        // The rest stays for questions: 12 more, then none
        for (int i = 0; i < 12; i++) {
            assertThat(client.embedQuery("thẻ cư trú " + i)).hasSize(DIMS);
        }
        LlmException query = catchThrowableOfType(() -> client.embedQuery("thẻ cư trú"), LlmException.class);
        assertThat(query.kind()).isEqualTo(LlmException.Kind.BUSY);
        assertThat(requests).hasSize(14);
        assertThatThrownBy(() -> new GeminiEmbeddingClient(KEY, MODEL, base, DIMS, 20, -1, json, counted::add))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("embed-texts-per-minute");
    }

    @Test
    void thePacerReservesTheTextsOfABatchTogether() {
        GeminiEmbeddingClient.Pacer pacer = new GeminiEmbeddingClient.Pacer(5);
        assertThat(pacer.reserve(0, 0, 3, 5)).isZero();
        // 3 + 3 > 5: the first start must be a minute old
        assertThat(pacer.reserve(10, 1_000, 3, 5)).isEqualTo(-1);
        assertThat(pacer.reserve(10, 60_000, 3, 5)).isEqualTo(59_990);
        // A single start fits beside them only after the second of the first three is a minute old
        assertThat(pacer.reserve(20, 120_000, 1, 5)).isEqualTo(59_980);
        // More than the budget is reserved as the whole budget
        assertThat(pacer.reserve(200_000, 0, 9, 5)).isZero();

        // A smaller limit leaves room for the others
        GeminiEmbeddingClient.Pacer shared = new GeminiEmbeddingClient.Pacer(5);
        assertThat(shared.reserve(0, 0, 4, 4)).isZero();
        assertThat(shared.reserve(0, 0, 1, 4)).isEqualTo(-1);
        assertThat(shared.reserve(0, 0, 1, 5)).isZero();
    }

    @Test
    void thePacerKeepsEverySixtySecondWindowWithinTheBudget() {
        GeminiEmbeddingClient.Pacer pacer = new GeminiEmbeddingClient.Pacer(2);
        assertThat(pacer.reserve(0, 0)).isZero();
        assertThat(pacer.reserve(10, 0)).isZero();
        // Third start: not before the first + 60 s
        assertThat(pacer.reserve(20, 1_000)).isEqualTo(-1);
        assertThat(pacer.reserve(20, 60_000)).isEqualTo(59_980);
        assertThat(pacer.reserve(70_000, 0)).isZero();
    }

    private static double norm(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        return Math.sqrt(sum);
    }
}
