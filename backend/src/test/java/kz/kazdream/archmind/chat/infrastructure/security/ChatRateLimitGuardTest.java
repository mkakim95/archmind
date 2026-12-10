package kz.kazdream.archmind.chat.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import kz.kazdream.archmind.chat.application.ChatRateLimitedException;
import kz.kazdream.archmind.infrastructure.ratelimit.InMemoryRateLimiter;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ChatRateLimitGuardTest {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private static final RateLimitPolicy PER_CLIENT = new RateLimitPolicy(2, Duration.ofMinutes(1));

    private static final RateLimitPolicy GLOBAL = new RateLimitPolicy(3, Duration.ofMinutes(1));

    @Test
    void refusesTheTurnThatWouldExceedTheClientLimit() {
        ChatRateLimitGuard guard = guard(true);

        guard.admit(from("203.0.113.10"));
        guard.admit(from("203.0.113.10"));

        assertThatThrownBy(() -> guard.admit(from("203.0.113.10")))
                .isInstanceOfSatisfying(ChatRateLimitedException.class, limited -> {
                    assertThat(limited.code()).isEqualTo("CHAT_RATE_LIMITED");
                    assertThat(limited.retryAfter()).isEqualTo(Duration.ofSeconds(30));
                });
    }

    @Test
    void oneNoisyClientDoesNotConsumeAnotherClientsAllowance() {
        ChatRateLimitGuard guard = guard(true);

        guard.admit(from("203.0.113.10"));
        guard.admit(from("203.0.113.10"));
        assertThatThrownBy(() -> guard.admit(from("203.0.113.10")))
                .isInstanceOf(ChatRateLimitedException.class);

        assertThatCode(() -> guard.admit(from("198.51.100.7"))).doesNotThrowAnyException();
    }

    @Test
    void stopsSpendingOnceTheDeploymentQuotaIsExhausted() {
        ChatRateLimitGuard guard = guard(true);

        guard.admit(from("203.0.113.1"));
        guard.admit(from("203.0.113.2"));
        guard.admit(from("203.0.113.3"));

        // A client the limiter has never seen is still refused: the deployment quota is the
        // ceiling that holds when the client key is shared, forged, or rotated.
        assertThatThrownBy(() -> guard.admit(from("203.0.113.4")))
                .isInstanceOfSatisfying(
                        ChatRateLimitedException.class,
                        limited -> assertThat(limited.code()).isEqualTo("CHAT_QUOTA_EXCEEDED"));
    }

    @Test
    void aClientOverItsOwnLimitDoesNotDrainTheDeploymentQuota() {
        ChatRateLimitGuard guard = guard(true);

        guard.admit(from("203.0.113.10"));
        guard.admit(from("203.0.113.10"));
        for (int refused = 0; refused < 20; refused++) {
            assertThatThrownBy(() -> guard.admit(from("203.0.113.10")))
                    .isInstanceOf(ChatRateLimitedException.class);
        }

        // Two of the three deployment permits went to the admitted turns; the refused ones
        // never reached the shared quota.
        assertThatCode(() -> guard.admit(from("198.51.100.7"))).doesNotThrowAnyException();
    }

    @Test
    void admitsEveryTurnWhileTheLimitIsDisabled() {
        ChatRateLimitGuard guard = guard(false);

        assertThatCode(() -> {
                    for (int turn = 0; turn < 50; turn++) {
                        guard.admit(from("203.0.113.10"));
                    }
                })
                .doesNotThrowAnyException();
    }

    @Test
    void anEnabledLimitWithoutBoundsFailsAtStartup() {
        assertThatThrownBy(() -> new ChatRateLimitProperties(true, null, GLOBAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("archmind.ai.chat.rate-limit.per-client");
    }

    private static ChatRateLimitGuard guard(boolean enabled) {
        return new ChatRateLimitGuard(
                new InMemoryRateLimiter(CLOCK),
                enabled
                        ? new ChatRateLimitProperties(true, PER_CLIENT, GLOBAL)
                        : new ChatRateLimitProperties(false, null, null));
    }

    private static MockHttpServletRequest from(String address) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/chat/messages");
        request.setRemoteAddr(address);
        return request;
    }
}
