package com.sep490.vsa.feature.assistant.ai;

/** A request to the assistant's model or embedding service that gave no usable answer. */
public class LlmException extends RuntimeException {

    public enum Kind {
        /** No API key: the stand-in bean. */
        DISABLED,
        /** Pacing, quota (HTTP 429), the service failing or slow: try again later. */
        BUSY,
        /** Google refused the content (safety block, prompt feedback). */
        BLOCKED,
        /** Anything else: bad answer, unreadable JSON, 4xx. */
        ERROR
    }

    private final Kind kind;

    public LlmException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public LlmException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
