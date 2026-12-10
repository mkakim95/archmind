package kz.kazdream.archmind.llm;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.ai.embedding")
public record EmbeddingProperties(
        boolean enabled,
        String provider,
        URI baseUrl,
        String model,
        String modelVersion,
        int dimensions,
        String distanceMetric,
        String apiKey,
        String sourceContentPolicy,
        int batchSize,
        int maxAttempts,
        Duration pollInterval,
        Duration retryDelay,
        Duration claimLease,
        Duration connectTimeout,
        Duration readTimeout) {

    public static final String APPROVED_PROVIDER = "openai-compatible";
    public static final String APPROVED_MODEL = "nomic-embed-text:v1.5";
    public static final String APPROVED_MODEL_VERSION = "1.5.0";
    public static final int APPROVED_DIMENSIONS = 768;
    public static final String APPROVED_DISTANCE_METRIC = "COSINE";
    public static final String APPROVED_CONTENT_POLICY = "COMPANY_NETWORK_ONLY";

    public EmbeddingProperties {
        requireText(provider, "provider");
        Objects.requireNonNull(baseUrl, "archmind.ai.embedding.base-url must be configured");
        requireText(model, "model");
        requireText(modelVersion, "model-version");
        requireText(distanceMetric, "distance-metric");
        requireText(sourceContentPolicy, "source-content-policy");
        apiKey = apiKey == null ? "" : apiKey;
        if (!APPROVED_PROVIDER.equals(provider)
                || !APPROVED_MODEL.equals(model)
                || !APPROVED_MODEL_VERSION.equals(modelVersion)
                || dimensions != APPROVED_DIMENSIONS
                || !APPROVED_DISTANCE_METRIC.equals(distanceMetric)
                || !APPROVED_CONTENT_POLICY.equals(sourceContentPolicy)) {
            throw new IllegalArgumentException(
                    "archmind.ai.embedding must match the approved MVP model and data-boundary contract");
        }
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("archmind.ai.embedding.batch-size must be between 1 and 100");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("archmind.ai.embedding.max-attempts must be positive");
        }
        requirePositive(pollInterval, "poll-interval");
        requirePositive(retryDelay, "retry-delay");
        requirePositive(claimLease, "claim-lease");
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(readTimeout, "read-timeout");
    }

    public String modelIdentifier() {
        return model;
    }

    private static void requireText(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("archmind.ai.embedding." + property + " must not be blank");
        }
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("archmind.ai.embedding." + property + " must be positive");
        }
    }
}

