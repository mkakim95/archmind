package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Objects;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;

public record LlmProviderContribution(int order, LlmProviderDefinition definition) {

    public LlmProviderContribution {
        Objects.requireNonNull(definition, "definition");
    }
}
