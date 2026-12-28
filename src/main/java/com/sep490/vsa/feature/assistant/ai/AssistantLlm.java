package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;

/**
 * The language model behind "Trợ lý Senpai" (chat answers, reading photos of Japanese letters, the evaluation's
 * judge). One call = one Gemini {@code generateContent} request with a JSON answer that follows
 * {@link LlmRequest#responseSchema()}. Without an API key the bean is a stand-in whose {@link #aiEnabled()} is false
 * and whose {@link #generate} throws {@link LlmException} ({@link LlmException.Kind#DISABLED}); the callers then
 * answer without a model (quoted passages) or say the feature needs AI. Design: docs/assistant/assistant-design.md.
 */
public interface AssistantLlm {

    /** False for the stand-in used without an API key. */
    boolean aiEnabled();

    /** The model id answers are stored with (assistant_messages.model), e.g. "gemini-3.5-flash-lite". */
    String model();

    /**
     * Sends one request and returns the model's JSON text (not parsed). Never returns null.
     *
     * @throws LlmException BUSY (pacing / quota / the service failing, try later), BLOCKED (Google refused the
     *                      content), ERROR (anything else), DISABLED (no key)
     */
    LlmAnswer generate(LlmRequest request);

    /**
     * @param usageService    {@code usage_counters.counter} this request is counted under, e.g. "GEMINI_ASSISTANT_CHAT"
     * @param responseSchema  Gemini {@code responseSchema} (OpenAPI subset); the answer is {@code application/json}
     * @param maxOutputTokens upper bound of the answer
     * @param answerWithin    the longest the caller waits for the answer, every model asked included; null for the
     *                        client's own timeout per request (letters and long texts)
     */
    record LlmRequest(String usageService, String systemInstruction, List<Turn> turns, JsonNode responseSchema,
                      double temperature, int maxOutputTokens, Duration answerWithin) {

        /** A request without a time limit of its own. */
        public LlmRequest(String usageService, String systemInstruction, List<Turn> turns, JsonNode responseSchema,
                          double temperature, int maxOutputTokens) {
            this(usageService, systemInstruction, turns, responseSchema, temperature, maxOutputTokens, null);
        }
    }

    /** @param role "user" or "model" (Gemini's names) */
    record Turn(String role, List<Part> parts) {

        public static Turn user(Part... parts) {
            return new Turn("user", List.of(parts));
        }

        public static Turn model(String text) {
            return new Turn("model", List.of(Part.text(text)));
        }
    }

    /** Either text, or inline bytes with their MIME type (a photo). */
    record Part(String text, byte[] data, String mimeType) {

        public static Part text(String text) {
            return new Part(text, null, null);
        }

        public static Part image(byte[] data, String mimeType) {
            return new Part(null, data, mimeType);
        }
    }

    /** @param text the JSON text the model wrote; tokens null when Google did not say */
    record LlmAnswer(String text, String model, Integer promptTokens, Integer outputTokens, long latencyMs) {
    }
}
