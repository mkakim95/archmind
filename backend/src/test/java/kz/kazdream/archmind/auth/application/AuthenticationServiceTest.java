package kz.kazdream.archmind.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.auth.infrastructure.persistence.InMemorySessionStore;
import kz.kazdream.archmind.infrastructure.ratelimit.InMemoryRateLimiter;
import org.junit.jupiter.api.Test;

class AuthenticationServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private static final String CLIENT = "203.0.113.10";

    @Test
    void issuesASessionForTheConfiguredCredentialsAndRejectsEveryOtherPair() {
        AuthenticationService service = service(properties("operator", "correct-horse"), NOW);

        AuthSession session = service.login("operator", "correct-horse", CLIENT);

        assertThat(session.username()).isEqualTo("operator");
        assertThat(session.token()).isNotBlank();
        assertThat(session.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));

        assertThatThrownBy(() -> service.login("operator", "wrong", CLIENT))
                .isInstanceOfSatisfying(AuthenticationException.class, failure -> {
                    assertThat(failure.code()).isEqualTo("AUTH_INVALID_CREDENTIALS");
                    assertThat(failure.status()).isEqualTo(401);
                });
        assertThatThrownBy(() -> service.login("intruder", "correct-horse", CLIENT))
                .isInstanceOf(AuthenticationException.class);
    }

    @Test
    void refusesTheDefaultPasswordOnceTheDeploymentConfiguresItsOwn() {
        AuthenticationService service = service(properties("admin", "deployment-secret"), NOW);

        assertThatThrownBy(() -> service.login("admin", AuthProperties.DEFAULT_PASSWORD, CLIENT))
                .isInstanceOf(AuthenticationException.class);
    }

    @Test
    void signsInWithTheShippedDefaultsWhenNothingIsConfigured() {
        AuthenticationService service = service(
                new AuthProperties(true, null, null, null, 0, null), NOW);

        AuthSession session = service.login(
                AuthProperties.DEFAULT_USERNAME, AuthProperties.DEFAULT_PASSWORD, CLIENT);

        assertThat(session.username()).isEqualTo("admin");
    }

    @Test
    void throttlesRepeatedGuessesFromOneClientWithoutBlockingAnother() {
        AuthProperties properties = new AuthProperties(
                true, "operator", "correct-horse", Duration.ofHours(12), 2, Duration.ofMinutes(1));
        AuthenticationService service = service(properties, NOW);

        assertThatThrownBy(() -> service.login("operator", "guess-one", CLIENT))
                .isInstanceOf(AuthenticationException.class);
        assertThatThrownBy(() -> service.login("operator", "guess-two", CLIENT))
                .isInstanceOf(AuthenticationException.class);

        assertThatThrownBy(() -> service.login("operator", "correct-horse", CLIENT))
                .as("a throttled client is refused before its credentials are even compared")
                .isInstanceOfSatisfying(AuthenticationException.class, failure -> {
                    assertThat(failure.code()).isEqualTo("AUTH_TOO_MANY_ATTEMPTS");
                    assertThat(failure.status()).isEqualTo(429);
                    assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(30));
                });

        assertThat(service.login("operator", "correct-horse", "198.51.100.7")).isNotNull();
    }

    @Test
    void resolvesALiveSessionAndSlidesItsExpiryForward() {
        MutableClock clock = new MutableClock(NOW);
        AuthenticationService service = service(properties("operator", "correct-horse"), clock);
        String token = service.login("operator", "correct-horse", CLIENT).token();

        clock.advance(Duration.ofHours(6));

        assertThat(service.resolve(token))
                .hasValueSatisfying(session ->
                        assertThat(session.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(18))));
    }

    @Test
    void forgetsASessionOnceItsIdleLifetimeHasPassed() {
        MutableClock clock = new MutableClock(NOW);
        AuthenticationService service = service(properties("operator", "correct-horse"), clock);
        String token = service.login("operator", "correct-horse", CLIENT).token();

        clock.advance(Duration.ofHours(13));

        assertThat(service.resolve(token)).isEmpty();
    }

    @Test
    void treatsAnUnknownOrMissingTokenAsNoSession() {
        AuthenticationService service = service(properties("operator", "correct-horse"), NOW);

        assertThat(service.resolve(null)).isEmpty();
        assertThat(service.resolve("  ")).isEmpty();
        assertThat(service.resolve("not-a-token")).isEmpty();
    }

    @Test
    void endsTheSessionOnSignOut() {
        AuthenticationService service = service(properties("operator", "correct-horse"), NOW);
        String token = service.login("operator", "correct-horse", CLIENT).token();

        service.logout(token);

        assertThat(service.resolve(token)).isEmpty();
    }

    @Test
    void issuesADistinctUnguessableTokenPerSignIn() {
        AuthenticationService service = service(properties("operator", "correct-horse"), NOW);

        String first = service.login("operator", "correct-horse", CLIENT).token();
        String second = service.login("operator", "correct-horse", CLIENT).token();

        assertThat(first).isNotEqualTo(second);
        // 32 random bytes in unpadded base64url.
        assertThat(first).hasSize(43).matches("[A-Za-z0-9_-]+").doesNotContain("correct-horse");
    }

    private static AuthProperties properties(String username, String password) {
        return new AuthProperties(
                true, username, password, Duration.ofHours(12), 10, Duration.ofMinutes(5));
    }

    private static AuthenticationService service(AuthProperties properties, Instant instant) {
        return service(properties, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static AuthenticationService service(AuthProperties properties, Clock clock) {
        return new AuthenticationService(
                properties,
                new InMemorySessionStore(clock),
                new InMemoryRateLimiter(clock),
                clock);
    }

    /** A clock the test moves by hand, so idle expiry is exercised without waiting. */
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
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
