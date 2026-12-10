package kz.kazdream.archmind.infrastructure.ratelimit;

import java.time.Duration;

/**
 * Outcome of a single rate-limit check. A denied decision reports how long the
 * caller must wait before the same request would be admitted.
 */
public record RateLimitDecision(boolean allowed, Duration retryAfter) {

    private static final RateLimitDecision ALLOWED = new RateLimitDecision(true, Duration.ZERO);

    public static RateLimitDecision allow() {
        return ALLOWED;
    }

    public static RateLimitDecision deny(Duration retryAfter) {
        return new RateLimitDecision(false, retryAfter);
    }
}
