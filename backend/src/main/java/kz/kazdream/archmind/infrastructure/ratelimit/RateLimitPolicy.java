package kz.kazdream.archmind.infrastructure.ratelimit;

import java.time.Duration;

/**
 * Sustained request rate allowed for a single rate-limit key: {@code permits}
 * requests per {@code window}. An idle key accumulates allowance up to a burst
 * of {@code permits}, after which requests are spaced by the emission interval.
 *
 * <p>The policy carries no knowledge of what is being limited. Callers name the
 * key and choose the numbers.
 */
public record RateLimitPolicy(int permits, Duration window) {

    public RateLimitPolicy {
        if (permits < 1) {
            throw new IllegalArgumentException("rate limit permits must be at least 1");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("rate limit window must be positive");
        }
        if (window.dividedBy(permits).isZero()) {
            throw new IllegalArgumentException(
                    "rate limit window " + window + " is too short to space " + permits + " permits");
        }
    }

    /** Shortest spacing between two consecutive requests once the burst is spent. */
    Duration emissionInterval() {
        return window.dividedBy(permits);
    }

    /** How far ahead of the current instant a key may reserve capacity. */
    Duration burstTolerance() {
        return emissionInterval().multipliedBy(permits);
    }
}
