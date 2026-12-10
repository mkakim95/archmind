package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCatalogPort;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import org.springframework.stereotype.Component;

@Component
public final class DefaultLlmProviderCatalog implements LlmProviderCatalogPort {

    private static final Comparator<LlmProviderContribution> CONTRIBUTION_ORDER =
            Comparator.comparingInt(LlmProviderContribution::order)
                    .thenComparing(contribution -> contribution.definition().id());

    private final List<LlmProviderDefinition> providers;
    private final Map<String, LlmProviderDefinition> byId;

    public static DefaultLlmProviderCatalog builtIn() {
        return new DefaultLlmProviderCatalog(List.of(
                new OllamaProviderContributor(),
                new BuiltInOpenAiCompatibleProviderContributor(),
                new AnthropicProviderContributor(),
                new AzureOpenAiProviderContributor()));
    }

    public DefaultLlmProviderCatalog(List<LlmProviderContributor> contributors) {
        List<LlmProviderContribution> contributions = contributors.stream()
                .flatMap(contributor -> validatedContributions(contributor).stream())
                .sorted(CONTRIBUTION_ORDER)
                .toList();
        Map<String, LlmProviderDefinition> indexed = new LinkedHashMap<>();
        for (LlmProviderContribution contribution : contributions) {
            LlmProviderDefinition definition = contribution.definition();
            LlmProviderDefinition existing = indexed.putIfAbsent(definition.id(), definition);
            if (existing != null) {
                throw new IllegalStateException(
                        "multiple LLM provider definitions use id " + definition.id());
            }
        }
        providers = List.copyOf(indexed.values());
        byId = Map.copyOf(indexed);
    }

    @Override
    public List<LlmProviderDefinition> providers() {
        return providers;
    }

    @Override
    public Optional<LlmProviderDefinition> find(String providerId) {
        return Optional.ofNullable(byId.get(providerId));
    }

    private static List<LlmProviderContribution> validatedContributions(
            LlmProviderContributor contributor) {
        if (contributor instanceof OpenAiCompatibleProviderContributor openAiContributor) {
            return openAiContributor.openAiCompatibleContributions().stream()
                    .map(OpenAiCompatibleProviderContribution::catalogContribution)
                    .toList();
        }
        List<LlmProviderContribution> contributions = List.copyOf(contributor.contributions());
        if (contributions.stream().anyMatch(contribution ->
                contribution.definition().protocol()
                        == LlmApiProtocol.OPENAI_CHAT_COMPLETIONS)) {
            throw new IllegalStateException(
                    "OpenAI-compatible definitions must include an atomic compatibility profile");
        }
        return contributions;
    }
}
