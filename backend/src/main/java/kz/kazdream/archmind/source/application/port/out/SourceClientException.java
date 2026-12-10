package kz.kazdream.archmind.source.application.port.out;

import java.time.Duration;
import java.util.Objects;

public final class SourceClientException extends RuntimeException {

    private final SourceFailureType failureType;
    private final Duration retryAfter;

    public SourceClientException(SourceFailureType failureType, String message) {
        this(failureType, message, null, null);
    }

    public SourceClientException(
            SourceFailureType failureType,
            String message,
            Duration retryAfter,
            Throwable cause) {
        super(message, cause);
        this.failureType = Objects.requireNonNull(failureType, "failureType must not be null");
        this.retryAfter = retryAfter;
    }

    public SourceFailureType failureType() {
        return failureType;
    }

    public boolean retryable() {
        return failureType.retryable();
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
