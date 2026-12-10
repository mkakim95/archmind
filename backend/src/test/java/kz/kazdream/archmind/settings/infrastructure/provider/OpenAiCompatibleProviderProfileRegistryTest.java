package kz.kazdream.archmind.settings.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleProviderProfileRegistryTest {

    @Test
    void builtInOpenAiCompatibleDefinitionsHaveProfiles() {
        DefaultLlmProviderCatalog catalog = DefaultLlmProviderCatalog.builtIn();
        OpenAiCompatibleProviderProfileRegistry registry =
                OpenAiCompatibleProviderProfileRegistry.builtIn();

        catalog.providers().stream()
                .filter(provider -> provider.protocol() == LlmApiProtocol.OPENAI_CHAT_COMPLETIONS)
                .forEach(provider -> assertThat(registry.require(provider.id()).providerId())
                        .isEqualTo(provider.id()));
    }

    @Test
    void builtInCompatibilityOverridesRemainStable() {
        OpenAiCompatibleProviderProfileRegistry registry =
                OpenAiCompatibleProviderProfileRegistry.builtIn();

        assertThat(registry.require("openai"))
                .isEqualTo(new OpenAiCompatibleProviderProfile(
                        "openai",
                        "MAX_COMPLETION_TOKENS",
                        List.of(
                                OpenAiCompatibleRequestHeader.fromSetting(
                                        "OpenAI-Organization",
                                        "organization"),
                                OpenAiCompatibleRequestHeader.fromSetting(
                                        "OpenAI-Project",
                                        "project"))));
        assertThat(registry.require("openrouter").headers())
                .containsExactly(
                        OpenAiCompatibleRequestHeader.fromSetting(
                                "HTTP-Referer",
                                "siteUrl"),
                        OpenAiCompatibleRequestHeader.fromSetting(
                                "X-OpenRouter-Title",
                                "appName"));
        assertThat(registry.require("google-gemini").headers())
                .containsExactly(OpenAiCompatibleRequestHeader.fixed(
                        "x-goog-api-client",
                        "archmind/0.1"));
        assertThat(registry.require("deepseek").headers()).isEmpty();
        assertThat(registry.require("deepseek").defaultTokenLimitParameter())
                .isEqualTo("MAX_TOKENS");
        assertThat(registry.require("deepseek").parameters())
                .containsExactly(OpenAiCompatibleRequestParameter.fromSetting(
                        "thinking",
                        "thinkingMode",
                        Map.of(
                                "DISABLED", Map.of("type", "disabled"),
                                "LOW", thinking("low"),
                                "HIGH", thinking("high"),
                                "MAX", thinking("max"))));
        assertThat(registry.require("openai").parameters()).isEmpty();
    }

    @Test
    void duplicateProfileIdsFailRegistryConstruction() {
        OpenAiCompatibleProviderProfile profile =
                new OpenAiCompatibleProviderProfile("duplicate", "MAX_TOKENS", List.of());
        OpenAiCompatibleProviderContribution contribution =
                new OpenAiCompatibleProviderContribution(
                        100,
                        definition("duplicate"),
                        profile);
        OpenAiCompatibleProviderContributor first = () -> List.of(contribution);
        OpenAiCompatibleProviderContributor second = () -> List.of(contribution);

        assertThatThrownBy(() ->
                        new OpenAiCompatibleProviderProfileRegistry(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "multiple OpenAI-compatible profiles use provider id duplicate");
    }

    @Test
    void atomicContributionRejectsMismatchedDefinitionAndProfileIds() {
        assertThatThrownBy(() -> new OpenAiCompatibleProviderContribution(
                        100,
                        definition("definition-id"),
                        new OpenAiCompatibleProviderProfile(
                                "profile-id",
                                "MAX_TOKENS",
                                List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("provider definition and compatibility profile ids must match");
    }

    private static Map<String, Object> thinking(String reasoningEffort) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("type", "enabled");
        value.put("reasoning_effort", reasoningEffort);
        return value;
    }

    private static LlmProviderDefinition definition(String id) {
        return new LlmProviderDefinition(
                id,
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                new LlmProviderCapability(
                        id,
                        id,
                        id,
                        "https://example.com",
                        List.of()));
    }
}
