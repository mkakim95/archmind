package kz.kazdream.archmind.source.infrastructure.gitea;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.source.gitea")
public record GiteaProperties(
        URI apiBaseUrl,
        String accessToken,
        String webhookSecret,
        Duration connectTimeout,
        Duration readTimeout) {

    public GiteaProperties {
        Objects.requireNonNull(apiBaseUrl, "archmind.source.gitea.api-base-url must be configured");
        accessToken = accessToken == null ? "" : accessToken;
        webhookSecret = webhookSecret == null ? "" : webhookSecret;
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(readTimeout, "read-timeout");
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("archmind.source.gitea." + property + " must be positive");
        }
    }
}
