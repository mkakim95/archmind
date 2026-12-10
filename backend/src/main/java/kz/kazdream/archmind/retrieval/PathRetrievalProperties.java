package kz.kazdream.archmind.retrieval;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.retrieval.paths")
public record PathRetrievalProperties(
        boolean enabled,
        int maxInteractions,
        int limit,
        double minimumInteractionConfidence) {

    public PathRetrievalProperties {
        if (maxInteractions < 1 || maxInteractions > 8) {
            throw new IllegalArgumentException(
                    "archmind.retrieval.paths.max-interactions must be between 1 and 8");
        }
        if (limit < 1 || limit > 10) {
            throw new IllegalArgumentException(
                    "archmind.retrieval.paths.limit must be between 1 and 10");
        }
        if (minimumInteractionConfidence < 0 || minimumInteractionConfidence > 1) {
            throw new IllegalArgumentException(
                    "archmind.retrieval.paths.minimum-interaction-confidence must be between 0 and 1");
        }
    }
}
