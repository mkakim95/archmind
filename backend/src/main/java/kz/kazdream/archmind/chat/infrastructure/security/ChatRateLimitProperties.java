package kz.kazdream.archmind.chat.infrastructure.security;

import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Admission bounds for chat turns. Every turn spends retrieval, embedding, and
 * chat-model budget on a runtime-configured provider, so the endpoint is capped
 * twice: once per calling client, and once for the deployment as a whole.
 */
@ConfigurationProperties(prefix = "archmind.ai.chat.rate-limit")
public record ChatRateLimitProperties(
        boolean enabled,
        RateLimitPolicy perClient,
        RateLimitPolicy global) {

    public ChatRateLimitProperties {
        if (enabled) {
            require(perClient, "per-client");
            require(global, "global");
        }
    }

    private static void require(RateLimitPolicy policy, String name) {
        if (policy == null) {
            throw new IllegalArgumentException(
                    "archmind.ai.chat.rate-limit." + name
                            + " must declare permits and window while chat rate limiting is enabled");
        }
    }
}
