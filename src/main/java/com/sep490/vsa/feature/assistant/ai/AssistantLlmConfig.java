package com.sep490.vsa.feature.assistant.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.List;

/**
 * The assistant's model: {@link GeminiAssistantLlm} when {@code app.assistant.gemini.api-key} is set (by default
 * {@code ASSISTANT_GEMINI_API_KEY}, else the photo scan's key), otherwise {@link Disabled}: the assistant then answers
 * by quoting the passages it found and cannot read letters. {@code app.assistant.gemini.fallback-models} (comma
 * separated, env {@code ASSISTANT_GEMINI_FALLBACK_MODELS}, blank = none) are asked when the model is overloaded.
 */
@Configuration
public class AssistantLlmConfig {

    private static final Logger log = LoggerFactory.getLogger(AssistantLlmConfig.class);

    @Bean
    AssistantLlm assistantLlm(@Value("${app.assistant.gemini.api-key:}") String apiKey,
                              @Value("${app.assistant.gemini.model:gemini-3.5-flash-lite}") String model,
                              @Value("${app.assistant.gemini.fallback-models:}") String fallbackModels,
                              @Value("${app.assistant.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
                              @Value("${app.assistant.gemini.requests-per-minute:8}") int requestsPerMinute,
                              ObjectMapper json,
                              ApiUsageCounter usage) {
        if (apiKey != null && !apiKey.isBlank()) {
            List<String> fallbacks = Arrays.stream(fallbackModels == null ? new String[0] : fallbackModels.split(","))
                    .map(String::strip).filter(name -> !name.isEmpty()).toList();
            GeminiAssistantLlm llm = new GeminiAssistantLlm(apiKey.strip(), model, fallbacks, baseUrl,
                    requestsPerMinute, json, usage);
            log.info("Trợ lý Senpai answers with Gemini ({}{}, at most {} requests a minute).", llm.model(),
                    llm.fallbackModels().isEmpty() ? "" : "; when it is overloaded " + String.join(", ",
                            llm.fallbackModels()), requestsPerMinute);
            return llm;
        }
        log.warn("Trợ lý Senpai has no Gemini key (app.assistant.gemini.api-key): it quotes the passages it finds and"
                + " cannot read letters.");
        return new Disabled();
    }

    /** Without a key: {@link #aiEnabled()} false, every call refused with {@link LlmException.Kind#DISABLED}. */
    public static final class Disabled implements AssistantLlm {

        @Override
        public boolean aiEnabled() {
            return false;
        }

        @Override
        public String model() {
            return "none";
        }

        @Override
        public LlmAnswer generate(LlmRequest request) {
            throw new LlmException(LlmException.Kind.DISABLED, "No API key for the assistant");
        }
    }
}
