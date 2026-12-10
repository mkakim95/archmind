package kz.kazdream.archmind.chat.application;

import java.time.Duration;

/**
 * Raised when a chat turn is refused before any retrieval or model call is made,
 * because the caller or the deployment has spent its allowance.
 */
public final class ChatRateLimitedException extends RuntimeException {

    private final String code;

    private final Duration retryAfter;

    public ChatRateLimitedException(String code, String message, Duration retryAfter) {
        super(message);
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public String code() {
        return code;
    }

    /** How long the caller must wait before the same request would be admitted. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
