package kz.kazdream.archmind.auth.application;

import java.time.Duration;

/**
 * A sign-in or session check that must not proceed. The {@code code} is the
 * stable, machine-readable reason the interface localizes; the message is for
 * operators and never repeats the credential that was supplied.
 */
public final class AuthenticationException extends RuntimeException {

    private final String code;

    private final int status;

    private final Duration retryAfter;

    public AuthenticationException(String code, int status, String message) {
        this(code, status, message, null);
    }

    public AuthenticationException(String code, int status, String message, Duration retryAfter) {
        super(message);
        this.code = code;
        this.status = status;
        this.retryAfter = retryAfter;
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }

    /** How long the caller must wait, when the refusal is a throttle rather than a verdict. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
