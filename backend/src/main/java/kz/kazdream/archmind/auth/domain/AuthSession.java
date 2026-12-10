package kz.kazdream.archmind.auth.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A live sign-in. The token is the bearer credential handed to the browser, so
 * it is never logged and never returned in a response body; only {@link
 * #username()} and the expiry are safe to show.
 *
 * <p>{@code expiresAt} is an absolute deadline rather than a duration so that a
 * session survives neither a clock the caller controls nor a request that never
 * arrives.
 */
public record AuthSession(String token, String username, Instant createdAt, Instant expiresAt) {

    public AuthSession {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (token.isBlank()) {
            throw new IllegalArgumentException("session token must not be blank");
        }
        if (username.isBlank()) {
            throw new IllegalArgumentException("session username must not be blank");
        }
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("session must expire after it was created");
        }
    }

    public boolean expiredAt(Instant instant) {
        return !instant.isBefore(expiresAt);
    }

    /** Same session, renewed to {@code expiresAt}. Used to slide an idle timeout forward. */
    public AuthSession renewedUntil(Instant renewedExpiry) {
        return new AuthSession(token, username, createdAt, renewedExpiry);
    }

    /** Keeps the bearer token out of logs and diagnostics. */
    @Override
    public String toString() {
        return "AuthSession[token=<redacted>, username=" + username
                + ", createdAt=" + createdAt + ", expiresAt=" + expiresAt + "]";
    }
}
