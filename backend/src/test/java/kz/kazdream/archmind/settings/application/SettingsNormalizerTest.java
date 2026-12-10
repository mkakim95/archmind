package kz.kazdream.archmind.settings.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.infrastructure.provider.DefaultLlmProviderCatalog;
import kz.kazdream.archmind.settings.infrastructure.security.LlmSettingsSecurityProperties;
import kz.kazdream.archmind.settings.infrastructure.security.ProviderEndpointPolicy;
import org.junit.jupiter.api.Test;

class SettingsNormalizerTest {

    private final DefaultLlmProviderCatalog catalog = DefaultLlmProviderCatalog.builtIn();
    private final SettingsNormalizer normalizer = new SettingsNormalizer(
            new ProviderEndpointPolicy(
                    new LlmSettingsSecurityProperties("", "admin", "", false)));

    @Test
    void normalizesSupportedValuesAndAppliesProviderDefaults() {
        Map<String, Object> normalized = normalizer.normalize(
                provider("openai"),
                Map.of(
                        "baseUrl", " https://api.openai.com/v1/// ",
                        "model", " gpt-test ",
                        "externalDataSharingAccepted", "true",
                        "maxOutputTokens", "1024"),
                true);

        assertThat(normalized)
                .containsEntry("baseUrl", "https://api.openai.com/v1")
                .containsEntry("model", "gpt-test")
                .containsEntry("externalDataSharingAccepted", true)
                .containsEntry("maxOutputTokens", 1024)
                .containsEntry("timeoutSeconds", 30);
    }

    @Test
    void allowsOnlyExplicitlyExemptedRequiredFieldsToBeMissing() {
        Map<String, Object> values = Map.of(
                "baseUrl", "https://api.openai.com/v1",
                "externalDataSharingAccepted", true);

        assertThat(normalizer.normalize(provider("openai"), values, true, Set.of("model")))
                .containsEntry("model", "");
        assertThatThrownBy(() -> normalizer.normalize(provider("openai"), values, true))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsEntry("model", "This field is required"));
    }

    @Test
    void rejectsSecretAndUnknownKeysFromTheNonSecretValueMap() {
        assertThatThrownBy(() -> normalizer.normalize(
                        provider("openai"),
                        Map.of(
                                "baseUrl", "https://api.openai.com/v1",
                                "model", "gpt-test",
                                "externalDataSharingAccepted", true,
                                "apiKey", "must-not-be-accepted-as-a-value",
                                "unsupported", "value"),
                        true))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsKeys("apiKey", "unsupported"));
    }

    @Test
    void dropsKnownLegacyValuesWithoutAllowingOtherUnknownKeys() {
        Map<String, Object> normalized = normalizer.normalize(
                provider("anthropic"),
                Map.of(
                        "baseUrl", "https://api.anthropic.com",
                        "model", "claude-test",
                        "externalDataSharingAccepted", true,
                        "tokenLimitParameter", "MAX_TOKENS"),
                true);

        assertThat(normalized)
                .doesNotContainKey("tokenLimitParameter")
                .containsEntry("anthropicVersion", "2023-06-01");
        assertThatThrownBy(() -> normalizer.normalize(
                        provider("anthropic"),
                        Map.of(
                                "baseUrl", "https://api.anthropic.com",
                                "model", "claude-test",
                                "externalDataSharingAccepted", true,
                                "unsupported", "value"),
                        true))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsKey("unsupported"));
    }

    private LlmProviderDefinition provider(String id) {
        return catalog.find(id).orElseThrow();
    }
}
