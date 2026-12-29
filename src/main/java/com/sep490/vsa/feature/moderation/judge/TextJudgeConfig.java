package com.sep490.vsa.feature.moderation.judge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Chooses the {@link TextJudge}: Gemini with the photo reader's key, or none (a Moderator reads every held text). */
@Configuration
public class TextJudgeConfig {

    private static final Logger log = LoggerFactory.getLogger(TextJudgeConfig.class);

    /** Without a key or switched off. */
    static final TextJudge NONE = new TextJudge() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public Opinion judge(Question question) {
            return Opinion.UNAVAILABLE;
        }
    };

    @Bean
    public TextJudge textJudge(@Value("${app.moderation.judge.enabled:true}") boolean enabled,
                               @Value("${app.moderation.judge.requests-per-minute:10}") int requestsPerMinute,
                               @Value("${app.moderation.gemini.api-key:}") String apiKey,
                               @Value("${app.moderation.gemini.model:gemini-3.5-flash-lite}") String model,
                               @Value("${app.moderation.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
                               ObjectMapper json,
                               ApiUsageCounter usage) {
        if (!enabled || apiKey == null || apiKey.isBlank()) {
            log.info("Texts with a suspicious word are not read by AI ({}): a Moderator reads every one.",
                    enabled ? "app.moderation.gemini.api-key is not set" : "app.moderation.judge.enabled=false");
            return NONE;
        }
        log.info("Texts with a suspicious word are read by Gemini ({}, at most {} requests a minute).", model.strip(),
                requestsPerMinute);
        return new GeminiTextJudge(apiKey, model, baseUrl, requestsPerMinute, json, usage);
    }
}
