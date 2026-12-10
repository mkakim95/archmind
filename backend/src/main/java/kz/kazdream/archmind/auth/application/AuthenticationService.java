package kz.kazdream.archmind.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import kz.kazdream.archmind.auth.AuthProperties;
import kz.kazdream.archmind.auth.application.port.out.SessionStore;
import kz.kazdream.archmind.auth.domain.AuthSession;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitDecision;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitPolicy;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Verifies operator credentials and owns the lifetime of the sessions it issues.
 *
 * <p>Both credential halves are compared as fixed-length digests through {@link
 * MessageDigest#isEqual}, so neither the comparison time nor an early return
 * reveals how much of a guess was correct, and a wrong username costs exactly as
 * much as a wrong password. Failed attempts are throttled per client so the
 * short default password cannot simply be enumerated.
 *
 * <p>Session tokens are 256 bits of {@link SecureRandom} output. They are the
 * only thing the browser holds; nothing about the credential is derivable from
 * them, so rotating the password does not require re-issuing them and a stolen
 * token expires on its own.
 */
@Service
public class AuthenticationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthenticationService.class);

    private static final String LOGIN_ATTEMPT_KEY_PREFIX = "auth:login:";

    private static final int TOKEN_BYTES = 32;

    private final AuthProperties properties;

    private final SessionStore sessions;

    private final RateLimiter limiter;

    private final Clock clock;

    private final SecureRandom random = new SecureRandom();

    private final byte[] expectedUsername;

    private final byte[] expectedPassword;

    public AuthenticationService(
            AuthProperties properties,
            SessionStore sessions,
            RateLimiter limiter,
            Clock clock) {
        this.properties = properties;
        this.sessions = sessions;
        this.limiter = limiter;
        this.clock = clock;
        this.expectedUsername = digest(properties.username());
        this.expectedPassword = digest(properties.password());
        if (properties.enabled() && properties.usesDefaultCredentials()) {
            LOGGER.warn(
                    "ArchMind is running with the default sign-in credentials. Set ARCHMIND_AUTH_USERNAME "
                            + "and ARCHMIND_AUTH_PASSWORD before exposing this instance beyond your machine.");
        }
        if (!properties.enabled()) {
            LOGGER.warn(
                    "ArchMind authentication is disabled (archmind.auth.enabled=false). Every API and "
                            + "actuator endpoint is reachable without a session.");
        }
    }

    /**
     * Exchanges credentials for a session.
     *
     * @param clientKey opaque identifier of the caller, used only to throttle attempts
     */
    public AuthSession login(String username, String password, String clientKey) {
        admitAttempt(clientKey);
        // Both halves are always compared: returning early on an unknown username would
        // turn the response time into a username oracle.
        boolean userMatches = MessageDigest.isEqual(expectedUsername, digest(username));
        boolean passwordMatches = MessageDigest.isEqual(expectedPassword, digest(password));
        if (!(userMatches && passwordMatches)) {
            throw new AuthenticationException(
                    "AUTH_INVALID_CREDENTIALS", 401, "Incorrect username or password");
        }
        Instant now = clock.instant();
        AuthSession session = new AuthSession(
                newToken(), properties.username(), now, now.plus(properties.sessionTtl()));
        sessions.save(session);
        return session;
    }

    /**
     * The live session behind {@code token}, sliding its expiry forward so an
     * operator who keeps working is not signed out mid-task.
     */
    public Optional<AuthSession> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Optional<AuthSession> found = sessions.find(token);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        AuthSession renewed = found.get().renewedUntil(clock.instant().plus(properties.sessionTtl()));
        sessions.save(renewed);
        return Optional.of(renewed);
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessions.delete(token);
        }
    }

    private void admitAttempt(String clientKey) {
        RateLimitDecision decision = limiter.tryConsume(
                LOGIN_ATTEMPT_KEY_PREFIX + (clientKey == null || clientKey.isBlank() ? "unknown" : clientKey),
                new RateLimitPolicy(properties.maxAttemptsPerWindow(), properties.attemptWindow()));
        if (!decision.allowed()) {
            throw new AuthenticationException(
                    "AUTH_TOO_MANY_ATTEMPTS",
                    429,
                    "Too many sign-in attempts from this client",
                    decision.retryAfter());
        }
    }

    private String newToken() {
        byte[] token = new byte[TOKEN_BYTES];
        random.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    /**
     * Fixed-length stand-in for a credential. Digesting before comparing keeps the
     * comparison independent of how long the supplied value was.
     */
    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required to compare credentials", exception);
        }
    }
}
