package kz.kazdream.archmind.settings.application.port.out;

import java.time.Duration;

public final class LlmProviderCallException extends RuntimeException {

    private final boolean retryable;
    private final Duration retryAfter;

    public LlmProviderCallException(String message, boolean retryable) {
        this(message, retryable, Duration.ZERO, null);
    }

    public LlmProviderCallException(String message, boolean retryable, Throwable cause) {
        this(message, retryable, Duration.ZERO, cause);
    }

    public LlmProviderCallException(
            String message,
            boolean retryable,
            Duration retryAfter,
            Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
        this.retryAfter = retryAfter == null || retryAfter.isNegative()
                ? Duration.ZERO
                : retryAfter;
    }

    public boolean retryable() {
        return retryable;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
