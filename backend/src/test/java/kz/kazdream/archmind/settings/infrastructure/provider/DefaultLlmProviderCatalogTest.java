package kz.kazdream.archmind.settings.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import kz.kazdream.archmind.settings.domain.LlmProviderField;
import org.junit.jupiter.api.Test;

class DefaultLlmProviderCatalogTest {

    private final DefaultLlmProviderCatalog catalog = DefaultLlmProviderCatalog.builtIn();

    @Test
    void builtInCatalogShapeAndFieldOrderRemainStable() {
        assertThat(catalog.providers())
                .extracting(LlmProviderDefinition::id)
                .containsExactly(
                        "ollama",
                        "openai",
                        "anthropic",
                        "deepseek",
                        "kimi",
                        "google-gemini",
                        "mistral",
                        "groq",
                        "xai",
                        "openrouter",
                        "together",
                        "fireworks",
                        "perplexity",
                        "azure-openai",
                        "lm-studio",
                        "vllm",
                        "custom-openai-compatible");
        assertThat(catalog.providers())
                .map(provider -> provider.id() + ":" + provider.capability().fields().stream()
                        .map(LlmProviderField::key)
                        .reduce((left, right) -> left + "," + right)
                        .orElse(""))
                .containsExactly(
                        "ollama:baseUrl,model,externalDataSharingAccepted,outputFormat,"
                                + "contextWindowTokens,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "openai:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "organization,project,tokenLimitParameter,timeoutSeconds,"
                                + "maxAttempts,maxOutputTokens",
                        "anthropic:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "anthropicVersion,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "deepseek:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "thinkingMode,tokenLimitParameter,timeoutSeconds,maxAttempts,"
                                + "maxOutputTokens",
                        "kimi:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "google-gemini:baseUrl,model,apiKey,externalDataSharingAccepted,"
                                + "outputFormat,tokenLimitParameter,timeoutSeconds,maxAttempts,"
                                + "maxOutputTokens",
                        "mistral:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "groq:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "xai:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "openrouter:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "siteUrl,appName,tokenLimitParameter,timeoutSeconds,maxAttempts,"
                                + "maxOutputTokens",
                        "together:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "fireworks:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "perplexity:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "azure-openai:baseUrl,deployment,apiVersion,apiKey,"
                                + "externalDataSharingAccepted,outputFormat,tokenLimitParameter,"
                                + "timeoutSeconds,maxAttempts,maxOutputTokens",
                        "lm-studio:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "vllm:baseUrl,model,apiKey,externalDataSharingAccepted,outputFormat,"
                                + "tokenLimitParameter,timeoutSeconds,maxAttempts,maxOutputTokens",
                        "custom-openai-compatible:baseUrl,model,apiKey,"
                                + "externalDataSharingAccepted,outputFormat,tokenLimitParameter,"
                                + "timeoutSeconds,maxAttempts,maxOutputTokens");
        assertThat(sha256(catalog.providers().toString()))
                .as("full provider definitions, field DSL, and nested option order")
                .isEqualTo("687fa7bdc38c80aa3f023b8fe15af5663c3daa936eeed95facfbd23028685305");
        LlmProviderDefinition anthropic = catalog.find("anthropic").orElseThrow();
        assertThat(anthropic.legacyValueKeys()).containsExactly("tokenLimitParameter");
        assertThat(anthropic.capability().fields())
                .noneMatch(field -> field.key().equals("tokenLimitParameter"));
        assertThat(anthropic.capability().fields().getFirst().hint())
                .isEqualTo("Anthropic API root; ArchMind appends /v1/messages.");
    }

    @Test
    void contributorOrderIsStableRegardlessOfBeanDiscoveryOrder() {
        LlmProviderContributor laterContributor = () -> List.of(
                new LlmProviderContribution(200, definition("provider-b")),
                new LlmProviderContribution(100, definition("provider-z")));
        LlmProviderContributor earlierContributor = () -> List.of(
                new LlmProviderContribution(100, definition("provider-a")));

        DefaultLlmProviderCatalog contributed =
                new DefaultLlmProviderCatalog(List.of(laterContributor, earlierContributor));

        assertThat(contributed.providers())
                .extracting(LlmProviderDefinition::id)
                .containsExactly("provider-a", "provider-z", "provider-b");
    }

    @Test
    void duplicateProviderIdsFailCatalogConstruction() {
        LlmProviderContributor first = () -> List.of(
                new LlmProviderContribution(100, definition("duplicate")));
        LlmProviderContributor second = () -> List.of(
                new LlmProviderContribution(200, definition("duplicate")));

        assertThatThrownBy(() -> new DefaultLlmProviderCatalog(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("multiple LLM provider definitions use id duplicate");
    }

    @Test
    void openAiCompatibleDefinitionsRequireAnAtomicProfile() {
        LlmProviderContributor incomplete = () -> List.of(
                new LlmProviderContribution(100, openAiDefinition("incomplete")));

        assertThatThrownBy(() -> new DefaultLlmProviderCatalog(List.of(incomplete)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "OpenAI-compatible definitions must include an atomic compatibility profile");
    }

    private static LlmProviderDefinition definition(String id) {
        return new LlmProviderDefinition(
                id,
                LlmApiProtocol.OLLAMA_CHAT,
                new LlmProviderCapability(
                        id,
                        id,
                        id,
                        "https://example.com",
                        List.of()));
    }

    private static LlmProviderDefinition openAiDefinition(String id) {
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

    private static String sha256(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
