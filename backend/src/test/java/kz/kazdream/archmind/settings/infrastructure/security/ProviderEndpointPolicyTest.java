package kz.kazdream.archmind.settings.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.infrastructure.provider.DefaultLlmProviderCatalog;
import org.junit.jupiter.api.Test;

class ProviderEndpointPolicyTest {

    private final DefaultLlmProviderCatalog catalog = DefaultLlmProviderCatalog.builtIn();

    @Test
    void permitsBuiltInOriginsAndLiteralLoopbackButNotLoopbackResolvingHostnames() {
        ProviderEndpointPolicy policy = policy("");

        assertThat(policy.validate(provider("openai"), "https://api.openai.com/v1").toString())
                .isEqualTo("https://api.openai.com/v1");
        assertThat(policy.validate(provider("ollama"), "http://127.0.0.1:11434").toString())
                .isEqualTo("http://127.0.0.1:11434");

        assertThatThrownBy(() -> policy.validate(
                        provider("custom-openai-compatible"),
                        "http://service-that-may-resolve-to-loopback.example:8080/v1"))
                .isInstanceOf(LlmSettingsException.class)
                .satisfies(error -> assertThat(((LlmSettingsException) error).fieldErrors())
                        .containsKey("baseUrl"));
    }

    @Test
    void rejectsMetadataEndpointsAndUnapprovedCustomOrigins() {
        ProviderEndpointPolicy policy = policy("");

        assertThatThrownBy(() -> policy.validate(
                        provider("custom-openai-compatible"),
                        "http://169.254.169.254/latest"))
                .isInstanceOf(LlmSettingsException.class)
                .hasMessage("The LLM configuration is invalid");
        assertThatThrownBy(() -> policy.validate(
                        provider("custom-openai-compatible"),
                        "https://unapproved.example/v1"))
                .isInstanceOf(LlmSettingsException.class);
    }

    @Test
    void permitsOnlyTheConfiguredCustomOrigin() {
        ProviderEndpointPolicy policy = policy("https://gateway.example:8443");

        assertThat(policy.validate(
                                provider("custom-openai-compatible"),
                                "https://gateway.example:8443/llm/v1")
                        .toString())
                .isEqualTo("https://gateway.example:8443/llm/v1");
        assertThatThrownBy(() -> policy.validate(
                        provider("custom-openai-compatible"),
                        "https://gateway.example/llm/v1"))
                .isInstanceOf(LlmSettingsException.class);
    }

    @Test
    void cleartextNonLoopbackIsLimitedToExplicitLocalModelServers() {
        ProviderEndpointPolicy policy =
                policy("http://ollama:11434,http://gateway.example:8080");

        assertThat(policy.validate(provider("ollama"), "http://ollama:11434").toString())
                .isEqualTo("http://ollama:11434");
        assertThatThrownBy(() -> policy.validate(
                        provider("custom-openai-compatible"),
                        "http://gateway.example:8080/v1"))
                .isInstanceOf(LlmSettingsException.class);
    }

    private ProviderEndpointPolicy policy(String allowedOrigins) {
        return new ProviderEndpointPolicy(
                new LlmSettingsSecurityProperties("", "", allowedOrigins, false));
    }

    private kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition provider(
            String id) {
        return catalog.find(id).orElseThrow();
    }
}
