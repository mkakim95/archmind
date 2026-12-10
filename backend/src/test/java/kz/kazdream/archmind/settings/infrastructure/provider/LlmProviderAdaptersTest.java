package kz.kazdream.archmind.settings.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class LlmProviderAdaptersTest {

    private HttpServer server;
    private String baseUrl;
    private final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        baseUrl = "http://localhost:" + server.getAddress().getPort();
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void openAiAdapterSendsBearerAuthSchemaAndDiscoversModels() {
        server.createContext("/v1/chat/completions", exchange -> respond(
                exchange,
                """
                {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                """));
        server.createContext("/v1/models", exchange -> respond(
                exchange,
                """
                {"data":[{"id":"model-b"},{"id":"model-a"}]}
                """));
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
        server.createContext("/chat/completions", exchange -> respond(
                exchange,
                """
                {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                """));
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
        server.createContext("/v1/messages", exchange -> respond(
                exchange,
                """
                {"content":[{"type":"text","text":"{\\"claims\\":[]}"}]}
                """));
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
        server.createContext(
                "/openai/deployments/reasoning/chat/completions",
                exchange -> respond(
                        exchange,
                        """
                        {"choices":[{"message":{"content":"{\\"claims\\":[]}"}}]}
                        """));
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
        server.createContext("/api/chat", exchange -> respond(
                exchange,
                """
                {"message":{"role":"assistant","content":"{\\"claims\\":[]}"},"done":true}
                """));
        server.createContext("/api/tags", exchange -> respond(
                exchange,
                """
                {"models":[{"name":"qwen:latest"},{"name":"gemma3"}]}
                """));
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
        server.createContext("/v1/chat/completions", exchange -> respond(exchange, "not-json"));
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

    private void respond(HttpExchange exchange, String response) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new CapturedRequest(
                exchange.getRequestURI().getPath(),
                body,
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("OpenAI-Organization"),
                exchange.getRequestHeaders().getFirst("x-api-key"),
                exchange.getRequestHeaders().getFirst("api-key"),
                exchange.getRequestHeaders().getFirst("anthropic-version")));
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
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
