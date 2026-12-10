package kz.kazdream.archmind.infrastructure.ratelimit;

/**
 * Admission control for expensive work. Implementations are shared technical
 * infrastructure: they never interpret the key, so any module may namespace its
 * own keys and choose its own policy.
 */
public interface RateLimiter {

    /**
     * Charges one permit against {@code key} under {@code policy}.
     *
     * <p>A denied decision consumes nothing, so a rejected caller does not push
     * its own recovery further away by retrying.
     */
    RateLimitDecision tryConsume(String key, RateLimitPolicy policy);
}
