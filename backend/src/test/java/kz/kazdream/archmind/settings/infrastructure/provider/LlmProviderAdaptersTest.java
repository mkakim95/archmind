package kz.kazdream.archmind.settings.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

class LlmProviderAdaptersTest {

    private final String baseUrl = "https://provider.invalid";
    private final Map<String, String> responses = new HashMap<>();
    private final List<CapturedRequest> requests = new ArrayList<>();
    private MockedStatic<ProviderHttpSupport> transport;

    @BeforeEach
    void useInMemoryTransport() {
        transport = Mockito.mockStatic(ProviderHttpSupport.class, invocation -> {
            if (!invocation.getMethod().getName().equals("builder")) return invocation.callRealMethod();
            ResolvedLlmSettings settings = invocation.getArgument(0);
            return RestClient.builder().baseUrl(settings.text("baseUrl"))
                    .requestInterceptor((request, body, execution) -> {
                        String path = request.getURI().getPath();
                        var headers = request.getHeaders();
                        requests.add(new CapturedRequest(path, new String(body, StandardCharsets.UTF_8),
                                headers.getFirst("Authorization"), headers.getFirst("OpenAI-Organization"),
                                headers.getFirst("x-api-key"), headers.getFirst("api-key"),
                                headers.getFirst("anthropic-version")));
                        assertThat(responses).containsKey(path);
                        var reply = new MockClientHttpResponse(
                                responses.get(path).getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
                        reply.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                        return reply;
                    });
        });
    }

    @AfterEach
    void releaseTransport() {
        transport.close();
    }

    @Test
    void openAiAdapterSendsBearerAuthSchemaAndDiscoversModels() {
        responses.put("/v1/chat/completions", """
                {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                """);
        responses.put("/v1/models", """
                {"data":[{"id":"model-b"},{"id":"model-a"}]}
                """);
        ResolvedLlmSettings settings = settings(
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                "openai",
                Map.of(
                        "baseUrl", baseUrl + "/v1",
                        "model", "model-a",
                        "outputFormat", "JSON_SCHEMA",
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512,
                        "organization", "org-1",
                        "project", "project-1"),
                Map.of("apiKey", "unmistakable-provider-secret"));
        OpenAiCompatibleProviderAdapter adapter =
                new OpenAiCompatibleProviderAdapter(
                        new ObjectMapper(),
                        OpenAiCompatibleProviderProfileRegistry.builtIn());

        assertThat(adapter.complete(settings, prompt())).isEqualTo("{\"claims\":[]}");
        assertThat(adapter.discoverModels(settings)).containsExactly("model-a", "model-b");

        CapturedRequest completion = requests.getFirst();
        assertThat(completion.path()).isEqualTo("/v1/chat/completions");
        assertThat(completion.authorization()).isEqualTo("Bearer unmistakable-provider-secret");
        assertThat(completion.body())
                .contains("\"response_format\"", "\"json_schema\"", "\"max_completion_tokens\":512")
                .doesNotContain("unmistakable-provider-secret", "\"temperature\"");
        assertThat(completion.organization()).isEqualTo("org-1");
    }

    @Test
    void profileParametersTranslateSelectedSettingsIntoProviderBodyMembers() {
        responses.put("/chat/completions", """
                {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                """);
        OpenAiCompatibleProviderAdapter adapter = new OpenAiCompatibleProviderAdapter(
                new ObjectMapper(),
                OpenAiCompatibleProviderProfileRegistry.builtIn());

        assertThat(adapter.complete(deepSeekSettings("DISABLED"), prompt()))
                .isEqualTo("{\"claims\":[]}");
        assertThat(requests.getFirst().body())
                .contains("\"thinking\":{\"type\":\"disabled\"}", "\"max_tokens\":512")
                .doesNotContain("\"reasoning_effort\"");

        adapter.complete(deepSeekSettings("LOW"), prompt());
        assertThat(requests.get(1).body())
                .contains("\"thinking\":{\"type\":\"enabled\",\"reasoning_effort\":\"low\"}");

        adapter.complete(deepSeekSettings("PROVIDER_DEFAULT"), prompt());
        assertThat(requests.get(2).body()).doesNotContain("\"thinking\"");
    }

    @Test
    void anthropicAdapterUsesNativeHeadersAndMessageShape() {
        responses.put("/v1/messages", """
                {"content":[{"type":"text","text":"{\\"claims\\":[]}"}]}
                """);
        ResolvedLlmSettings settings = settings(
                LlmApiProtocol.ANTHROPIC_MESSAGES,
                "anthropic",
                Map.of(
                        "baseUrl", baseUrl,
                        "model", "claude-test",
                        "anthropicVersion", "2023-06-01",
                        "outputFormat", "PROMPT_ONLY",
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512),
                Map.of("apiKey", "unmistakable-provider-secret"));
        AnthropicProviderAdapter adapter = new AnthropicProviderAdapter(new ObjectMapper());

        assertThat(adapter.complete(settings, prompt())).isEqualTo("{\"claims\":[]}");

        CapturedRequest request = requests.getFirst();
        assertThat(request.path()).isEqualTo("/v1/messages");
        assertThat(request.apiKey()).isEqualTo("unmistakable-provider-secret");
        assertThat(request.anthropicVersion()).isEqualTo("2023-06-01");
        assertThat(request.body())
                .contains("\"model\":\"claude-test\"", "\"max_tokens\":512")
                .doesNotContain("unmistakable-provider-secret");
    }

    @Test
    void azureReasoningProfileUsesCompletionTokenLimitWithoutSamplingParameters() {
        responses.put("/openai/deployments/reasoning/chat/completions", """
                        {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                        """);
        ResolvedLlmSettings settings = settings(
                LlmApiProtocol.AZURE_OPENAI_CHAT_COMPLETIONS,
                "azure-openai",
                Map.of(
                        "baseUrl", baseUrl,
                        "deployment", "reasoning",
                        "apiVersion", "2024-10-21",
                        "outputFormat", "PROMPT_ONLY",
                        "tokenLimitParameter", "MAX_COMPLETION_TOKENS",
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512),
                Map.of("apiKey", "unmistakable-provider-secret"));

        assertThat(new AzureOpenAiProviderAdapter(new ObjectMapper()).complete(settings, prompt()))
                .isEqualTo("{\"claims\":[]}");
        CapturedRequest request = requests.getFirst();
        assertThat(request.path())
                .isEqualTo("/openai/deployments/reasoning/chat/completions");
        assertThat(request.azureApiKey()).isEqualTo("unmistakable-provider-secret");
        assertThat(request.body())
                .contains("\"max_completion_tokens\":512")
                .doesNotContain("\"max_tokens\"", "\"temperature\"");
    }

    @Test
    void ollamaAdapterUsesNativeSchemaAndInstalledModelDiscovery() {
        responses.put("/api/chat", """
                {"message":{"role":"assistant","content":"{\\"claims\\":[]}"},"done":true}
                """);
        responses.put("/api/tags", """
                {"models":[{"name":"qwen:latest"},{"name":"gemma3"}]}
                """);
        ResolvedLlmSettings settings = settings(
                LlmApiProtocol.OLLAMA_CHAT,
                "ollama",
                Map.of(
                        "baseUrl", baseUrl,
                        "model", "gemma3",
                        "outputFormat", "JSON_SCHEMA",
                        "contextWindowTokens", 32768,
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512),
                Map.of());
        OllamaProviderAdapter adapter = new OllamaProviderAdapter(new ObjectMapper());

        assertThat(adapter.complete(settings, prompt())).isEqualTo("{\"claims\":[]}");
        assertThat(adapter.discoverModels(settings)).containsExactly("gemma3", "qwen:latest");

        CapturedRequest request = requests.getFirst();
        assertThat(request.path()).isEqualTo("/api/chat");
        assertThat(request.body())
                .contains(
                        "\"stream\":false",
                        "\"format\":{",
                        "\"num_ctx\":32768",
                        "\"num_predict\":512");
    }

    @Test
    void malformedSuccessfulJsonIsClassifiedAsASanitizedProviderFailure() {
        responses.put("/v1/chat/completions", "not-json");
        ResolvedLlmSettings settings = settings(
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                "openai",
                Map.of(
                        "baseUrl", baseUrl + "/v1",
                        "model", "model-a",
                        "outputFormat", "JSON_SCHEMA",
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512),
                Map.of("apiKey", "unmistakable-provider-secret"));

        assertThatThrownBy(() -> new OpenAiCompatibleProviderAdapter(
                                new ObjectMapper(),
                                OpenAiCompatibleProviderProfileRegistry.builtIn())
                        .complete(settings, prompt()))
                .isInstanceOf(LlmProviderCallException.class)
                .hasMessage("The LLM provider returned an invalid response")
                .satisfies(error -> assertThat(((LlmProviderCallException) error).retryable())
                        .isFalse())
                .hasMessageNotContaining("unmistakable-provider-secret");
    }

    private ResolvedLlmSettings deepSeekSettings(String thinkingMode) {
        return settings(
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                "deepseek",
                Map.of(
                        "baseUrl", baseUrl,
                        "model", "deepseek-v4-flash",
                        "outputFormat", "JSON_OBJECT",
                        "thinkingMode", thinkingMode,
                        "tokenLimitParameter", "MAX_TOKENS",
                        "timeoutSeconds", 2,
                        "maxAttempts", 1,
                        "maxOutputTokens", 512),
                Map.of("apiKey", "unmistakable-provider-secret"));
    }

    private ResolvedLlmSettings settings(
            LlmApiProtocol protocol,
            String providerId,
            Map<String, Object> values,
            Map<String, String> secrets) {
        return new ResolvedLlmSettings(
                new LlmProviderDefinition(
                        providerId,
                        protocol,
                        new LlmProviderCapability(
                                providerId, providerId, providerId, "https://example.com", List.of())),
                values,
                secrets);
    }

    private LlmProviderPrompt prompt() {
        return new LlmProviderPrompt(
                "Return JSON.",
                "Question and context.",
                """
                {"type":"object","properties":{"claims":{"type":"array"}},"required":["claims"]}
                """,
                512);
    }

    private record CapturedRequest(
            String path,
            String body,
            String authorization,
            String organization,
            String apiKey,
            String azureApiKey,
            String anthropicVersion) {}
}
