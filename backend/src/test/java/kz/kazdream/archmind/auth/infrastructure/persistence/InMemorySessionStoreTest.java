package kz.kazdream.archmind.auth.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import kz.kazdream.archmind.auth.domain.AuthSession;
import org.junit.jupiter.api.Test;

class InMemorySessionStoreTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    @Test
    void returnsALiveSessionAndForgetsAnExpiredOneOnTheNextLookup() {
        MutableClock clock = new MutableClock(NOW);
        InMemorySessionStore store = new InMemorySessionStore(clock);
        store.save(session("token-a", NOW.plus(Duration.ofHours(1))));

        assertThat(store.find("token-a")).isPresent();

        clock.advance(Duration.ofHours(2));

        assertThat(store.find("token-a")).isEmpty();
        assertThat(store.size()).as("the expired entry is dropped, not merely hidden").isZero();
    }

    @Test
    void treatsAnUnknownTokenAsNoSession() {
        InMemorySessionStore store = new InMemorySessionStore(Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(store.find("never-issued")).isEmpty();
    }

    @Test
    void removesASessionOnSignOut() {
        InMemorySessionStore store = new InMemorySessionStore(Clock.fixed(NOW, ZoneOffset.UTC));
        store.save(session("token-a", NOW.plus(Duration.ofHours(1))));

        store.delete("token-a");

        assertThat(store.find("token-a")).isEmpty();
    }

    @Test
    void reclaimsExpiredSlotsBeforeRefusingANewSignIn() {
        MutableClock clock = new MutableClock(NOW);
        InMemorySessionStore store = new InMemorySessionStore(clock, 1);
        store.save(session("token-a", NOW.plus(Duration.ofHours(1))));

        assertThatThrownBy(() -> store.save(session("token-b", NOW.plus(Duration.ofHours(1)))))
                .isInstanceOf(IllegalStateException.class);

        clock.advance(Duration.ofHours(2));
        store.save(session("token-b", clock.instant().plus(Duration.ofHours(1))));

        assertThat(store.find("token-b")).isPresent();
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void renewingASessionAlreadyHeldNeverCountsAgainstTheBound() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        InMemorySessionStore store = new InMemorySessionStore(clock, 1);
        AuthSession original = session("token-a", NOW.plus(Duration.ofHours(1)));
        store.save(original);

        store.save(original.renewedUntil(NOW.plus(Duration.ofHours(9))));

        assertThat(store.find("token-a"))
                .hasValueSatisfying(session ->
                        assertThat(session.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(9))));
    }

    private static AuthSession session(String token, Instant expiresAt) {
        return new AuthSession(token, "operator", NOW, expiresAt);
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration amount) {
            instant = instant.plus(amount);
        }

        @Override
        public Instant instant() {
            return instant;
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
