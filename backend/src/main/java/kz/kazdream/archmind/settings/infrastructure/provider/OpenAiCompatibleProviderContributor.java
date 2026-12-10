package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.List;

@FunctionalInterface
public interface OpenAiCompatibleProviderContributor extends LlmProviderContributor {

    List<OpenAiCompatibleProviderContribution> openAiCompatibleContributions();

    @Override
    default List<LlmProviderContribution> contributions() {
        return openAiCompatibleContributions().stream()
                .map(OpenAiCompatibleProviderContribution::catalogContribution)
                .toList();
    }
}
