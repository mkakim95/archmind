package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Objects;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;

public record OpenAiCompatibleProviderContribution(
        int order,
        LlmProviderDefinition definition,
        OpenAiCompatibleProviderProfile profile) {

    public OpenAiCompatibleProviderContribution {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(profile, "profile");
        if (definition.protocol() != LlmApiProtocol.OPENAI_CHAT_COMPLETIONS) {
            throw new IllegalArgumentException(
                    "OpenAI-compatible contribution must use OPENAI_CHAT_COMPLETIONS");
        }
        if (!definition.id().equals(profile.providerId())) {
            throw new IllegalArgumentException(
                    "provider definition and compatibility profile ids must match");
        }
    }

    LlmProviderContribution catalogContribution() {
        return new LlmProviderContribution(order, definition);
    }
}
