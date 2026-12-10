package com.sep490.vsa.feature.assistant.ai;

/**
 * An {@link LlmException} that also says whether the request went out to the service and whether the answer was cut
 * by its length ({@code finishReason MAX_TOKENS}). {@link GeminiAssistantLlm} throws only this kind, so the assistant
 * can give a Member's question back only when nothing was sent, and ask once more, shorter, for a letter whose
 * reading was too long. A plain {@link LlmException} (another implementation, a test double) counts as sent unless it
 * is BUSY or DISABLED ({@link #wasSent}).
 */
public class LlmRequestException extends LlmException {

    private final boolean sent;
    private final boolean truncated;

    public LlmRequestException(Kind kind, String message, boolean sent, boolean truncated) {
        super(kind, message);
        this.sent = sent;
        this.truncated = truncated;
    }

    /** True when the request reached the service (or may have: a timeout after sending), so it cost a request. */
    public boolean sent() {
        return sent;
    }

    /** True when the service answered but the answer was cut at {@code maxOutputTokens}. */
    public boolean truncated() {
        return truncated;
    }

    /** Whether a request went out for this failure: as said by this class, else every kind but BUSY and DISABLED. */
    public static boolean wasSent(LlmException e) {
        if (e instanceof LlmRequestException request) {
            return request.sent();
        }
        return e.kind() != Kind.BUSY && e.kind() != Kind.DISABLED;
    }

    /** Whether this failure is an answer cut by its length. */
    public static boolean wasTruncated(LlmException e) {
        return e instanceof LlmRequestException request && request.truncated();
    }
}
