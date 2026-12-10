package kz.kazdream.archmind.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Operator credentials and session lifetime.
 *
 * <p>The defaults are the documented first-run credentials. They are meant to be
 * replaced through the environment before the application is reachable by anyone
 * else, which is what {@link #usesDefaultCredentials()} reports at startup.
 *
 * <p>{@code enabled} exists for automated environments that front the
 * application with their own gateway. Turning it off leaves every endpoint open,
 * so it defaults to on.
 */
@ConfigurationProperties(prefix = "archmind.auth")
public record AuthProperties(
        boolean enabled,
        String username,
        String password,
        Duration sessionTtl,
        int maxAttemptsPerWindow,
        Duration attemptWindow) {

    /** First-run identity. Documented in application.yml and in the README. */
    public static final String DEFAULT_USERNAME = "admin";

    /** First-run secret. Documented in application.yml and in the README. */
    public static final String DEFAULT_PASSWORD = "123";

    private static final Duration DEFAULT_SESSION_TTL = Duration.ofHours(12);

    private static final int DEFAULT_MAX_ATTEMPTS = 10;

    private static final Duration DEFAULT_ATTEMPT_WINDOW = Duration.ofMinutes(5);

    public AuthProperties {
        username = orDefault(username, DEFAULT_USERNAME);
        password = password == null || password.isEmpty() ? DEFAULT_PASSWORD : password;
        sessionTtl = positiveOrDefault(sessionTtl, DEFAULT_SESSION_TTL);
        maxAttemptsPerWindow = maxAttemptsPerWindow < 1 ? DEFAULT_MAX_ATTEMPTS : maxAttemptsPerWindow;
        attemptWindow = positiveOrDefault(attemptWindow, DEFAULT_ATTEMPT_WINDOW);
    }

    /** True while either credential is still the shipped default. */
    public boolean usesDefaultCredentials() {
        return DEFAULT_USERNAME.equals(username) || DEFAULT_PASSWORD.equals(password);
    }

    private static String orDefault(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String cleaned = value.strip();
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static Duration positiveOrDefault(Duration value, Duration fallback) {
        return value == null || value.isZero() || value.isNegative() ? fallback : value;
    }

    @Override
    public String toString() {
        return "AuthProperties[enabled=" + enabled
                + ", username=" + username
                + ", password=<redacted>"
                + ", sessionTtl=" + sessionTtl
                + ", maxAttemptsPerWindow=" + maxAttemptsPerWindow
                + ", attemptWindow=" + attemptWindow + "]";
    }
}
