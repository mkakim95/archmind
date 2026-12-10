package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.List;

@FunctionalInterface
public interface LlmProviderContributor {

    List<LlmProviderContribution> contributions();
}
