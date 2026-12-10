package kz.kazdream.archmind.source.infrastructure.gitlab;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.source.gitlab")
public record GitLabProperties(
        URI apiBaseUrl,
        String accessToken,
        String webhookSecret,
        Duration connectTimeout,
        Duration readTimeout) {

    public GitLabProperties {
        Objects.requireNonNull(apiBaseUrl, "archmind.source.gitlab.api-base-url must be configured");
        accessToken = accessToken == null ? "" : accessToken;
        webhookSecret = webhookSecret == null ? "" : webhookSecret;
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(readTimeout, "read-timeout");
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("archmind.source.gitlab." + property + " must be positive");
        }
    }
}
