package kz.kazdream.archmind.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class InMemoryRateLimiterTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    /** Three permits a minute: a burst of three, then one more every twenty seconds. */
    private static final RateLimitPolicy POLICY = new RateLimitPolicy(3, Duration.ofMinutes(1));

    @Test
    void admitsTheBurstAndRefusesTheRequestAfterIt() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(new AdvancingClock(NOW));

        assertThat(limiter.tryConsume("key", POLICY).allowed()).isTrue();
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isTrue();
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isTrue();

        RateLimitDecision refused = limiter.tryConsume("key", POLICY);
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void refillsOnePermitPerEmissionInterval() {
        AdvancingClock clock = new AdvancingClock(NOW);
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock);
        drain(limiter);

        clock.advance(Duration.ofSeconds(19));
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isFalse();

        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isTrue();
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isFalse();
    }

    @Test
    void rejectionCostsNothing() {
        AdvancingClock clock = new AdvancingClock(NOW);
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock);
        drain(limiter);

        // A client that keeps retrying must not push its own recovery further away.
        limiter.tryConsume("key", POLICY);
        limiter.tryConsume("key", POLICY);

        assertThat(limiter.tryConsume("key", POLICY).retryAfter()).isEqualTo(Duration.ofSeconds(20));
        clock.advance(Duration.ofSeconds(20));
        assertThat(limiter.tryConsume("key", POLICY).allowed()).isTrue();
    }

    @Test
    void keysAreCountedSeparately() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(new AdvancingClock(NOW));
        drain(limiter);

        assertThat(limiter.tryConsume("other", POLICY).allowed()).isTrue();
    }

    @Test
    void anIdleKeyIsForgottenOnceItHasFullyRefilled() {
        AdvancingClock clock = new AdvancingClock(NOW);
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock, 2);
        limiter.tryConsume("first", POLICY);
        limiter.tryConsume("second", POLICY);

        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.tryConsume("third", POLICY).allowed()).isTrue();
        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }

    @Test
    void anUnseenKeyIsAdmittedWhenEveryTrackedKeyIsStillActive() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(new AdvancingClock(NOW), 2);
        limiter.tryConsume("first", POLICY);
        limiter.tryConsume("second", POLICY);

        // Nothing can be evicted, and a full key table must not become an outage for
        // everyone else. The shared key a caller checks alongside this one is the ceiling.
        assertThat(limiter.tryConsume("third", POLICY).allowed()).isTrue();
        assertThat(limiter.trackedKeys()).isEqualTo(2);
    }

    @Test
    void aBackwardsClockDoesNotHandOutAnExtraBurst() {
        AdvancingClock clock = new AdvancingClock(NOW);
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock);
        drain(limiter);

        clock.advance(Duration.ofMinutes(-5));

        assertThat(limiter.tryConsume("key", POLICY).allowed()).isFalse();
    }

    private static void drain(InMemoryRateLimiter limiter) {
        for (int permit = 0; permit < POLICY.permits(); permit++) {
            limiter.tryConsume("key", POLICY);
        }
    }

    private static final class AdvancingClock extends Clock {

        private Instant now;

        private AdvancingClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration amount) {
            now = now.plus(amount);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
