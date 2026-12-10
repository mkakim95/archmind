package kz.kazdream.archmind.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Retrieval and grounding bounds applied to every chat turn. The chat-model
 * deployment itself is configured at runtime through database-backed LLM
 * settings, so no provider, credential, or transport value belongs here.
 */
@ConfigurationProperties(prefix = "archmind.ai.chat")
public record ChatProperties(
        int retrievalLimit,
        int maxContextCharacters,
        double minimumEvidenceConfidence) {

    public ChatProperties {
        if (retrievalLimit < 1 || retrievalLimit > 100) {
            throw new IllegalArgumentException("archmind.ai.chat.retrieval-limit must be between 1 and 100");
        }
        if (maxContextCharacters < 256 || maxContextCharacters > 100_000) {
            throw new IllegalArgumentException(
                    "archmind.ai.chat.max-context-characters must be between 256 and 100000");
        }
        if (minimumEvidenceConfidence < 0 || minimumEvidenceConfidence > 1) {
            throw new IllegalArgumentException(
                    "archmind.ai.chat.minimum-evidence-confidence must be between 0 and 1");
        }
    }
}
