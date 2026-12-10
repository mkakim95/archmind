package kz.kazdream.archmind.settings.application.port.out;

import java.util.List;
import java.util.Optional;

public interface LlmProviderCatalogPort {

    List<LlmProviderDefinition> providers();

    Optional<LlmProviderDefinition> find(String providerId);
}

