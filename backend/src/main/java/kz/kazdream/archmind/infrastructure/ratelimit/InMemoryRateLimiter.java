package kz.kazdream.archmind.infrastructure.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Process-local token bucket kept as a virtual schedule: every key stores the
 * instant its next permit becomes free, so one immutable {@link Instant} holds
 * the whole bucket state and refill needs no background thread.
 *
 * <p>Counters live in this instance only. A deployment running several replicas
 * therefore admits up to <em>replicas × permits</em> in total, which is the
 * accepted trade for a limiter that needs no shared store. Replacing this bean
 * with a database- or Redis-backed {@link RateLimiter} is the way to make a
 * limit cluster-wide.
 *
 * <p>Idle keys are purged rather than accumulated: a key whose next permit is
 * already free carries no state and is indistinguishable from an unseen one. If
 * a flood of distinct keys still fills the table, new keys are admitted instead
 * of rejected — a key table cannot be turned into an outage for everyone else —
 * and callers that need a hard ceiling combine a per-client key with a single
 * shared one, which is never evicted while it is in use.
 */
@Component
public final class InMemoryRateLimiter implements RateLimiter {

    private static final Logger LOGGER = LoggerFactory.getLogger(InMemoryRateLimiter.class);

    private static final int DEFAULT_MAX_TRACKED_KEYS = 100_000;

    private static final Duration SATURATION_LOG_INTERVAL = Duration.ofMinutes(5);

    private final ConcurrentMap<String, Instant> nextFreeSlots = new ConcurrentHashMap<>();

    private final AtomicReference<Instant> lastSaturationLog = new AtomicReference<>(Instant.EPOCH);

    private final Clock clock;

    private final int maxTrackedKeys;

    @Autowired
    public InMemoryRateLimiter(Clock clock) {
        this(clock, DEFAULT_MAX_TRACKED_KEYS);
    }

    /** Visible for tests that need to reach the key bound without a hundred thousand keys. */
    InMemoryRateLimiter(Clock clock, int maxTrackedKeys) {
        if (maxTrackedKeys < 1) {
            throw new IllegalArgumentException("rate limiter must track at least one key");
        }
        this.clock = clock;
        this.maxTrackedKeys = maxTrackedKeys;
    }

    @Override
    public RateLimitDecision tryConsume(String key, RateLimitPolicy policy) {
        Instant now = clock.instant();
        if (!hasCapacityFor(key, now)) {
            return RateLimitDecision.allow();
        }
        Duration emission = policy.emissionInterval();
        Instant deadline = now.plus(policy.burstTolerance());
        RateLimitDecision[] decision = new RateLimitDecision[1];
        nextFreeSlots.compute(key, (ignored, reserved) -> {
            // A reservation in the past means the bucket refilled while the key was idle, so the
            // schedule restarts from now. Reservations are absolute instants, so a wall clock that
            // jumps backwards only delays permits; it never hands out a burst beyond the policy.
            Instant free = reserved == null || reserved.isBefore(now) ? now : reserved;
            Instant next = free.plus(emission);
            if (next.isAfter(deadline)) {
                decision[0] = RateLimitDecision.deny(Duration.between(deadline, next));
                return reserved;
            }
            decision[0] = RateLimitDecision.allow();
            return next;
        });
        return decision[0];
    }

    /** Number of keys currently holding state. Visible for tests. */
    int trackedKeys() {
        return nextFreeSlots.size();
    }

    private boolean hasCapacityFor(String key, Instant now) {
        if (nextFreeSlots.size() < maxTrackedKeys || nextFreeSlots.containsKey(key)) {
            return true;
        }
        purgeRefilled(now);
        if (nextFreeSlots.size() < maxTrackedKeys) {
            return true;
        }
        logSaturation(now);
        return false;
    }

    private void purgeRefilled(Instant now) {
        nextFreeSlots.forEach((key, reserved) -> {
            if (!reserved.isAfter(now)) {
                // Conditional removal: a key that was charged again between the read and the
                // remove keeps the newer reservation instead of losing it.
                nextFreeSlots.remove(key, reserved);
            }
        });
    }

    private void logSaturation(Instant now) {
        Instant last = lastSaturationLog.get();
        if (Duration.between(last, now).compareTo(SATURATION_LOG_INTERVAL) >= 0
                && lastSaturationLog.compareAndSet(last, now)) {
            LOGGER.warn(
                    "Rate limiter is tracking {} keys and cannot admit new ones; "
                            + "requests from unseen clients pass until active keys refill",
                    maxTrackedKeys);
        }
    }
}
