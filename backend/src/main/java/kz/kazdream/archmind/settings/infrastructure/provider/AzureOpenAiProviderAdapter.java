package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public final class AzureOpenAiProviderAdapter implements LlmProviderAdapter {

    private final ObjectMapper objectMapper;

    public AzureOpenAiProviderAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmApiProtocol protocol() {
        return LlmApiProtocol.AZURE_OPENAI_CHAT_COMPLETIONS;
    }

    @Override
    public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client(settings)
                    .post()
                    .uri(builder -> builder
                            .path("/openai/deployments/{deployment}/chat/completions")
                            .queryParam("api-version", settings.text("apiVersion"))
                            .build(settings.text("deployment")))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(settings, prompt))
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw new LlmProviderCallException(
                        "The LLM provider returned an empty response", false);
            }
            return ProviderHttpSupport.openAiContent(response);
        });
    }

    @Override
    public List<String> discoverModels(ResolvedLlmSettings settings) {
        return List.of(settings.text("deployment"));
    }

    private RestClient client(ResolvedLlmSettings settings) {
        return ProviderHttpSupport.builder(settings)
                .defaultHeader("api-key", settings.secret("apiKey"))
                .build();
    }

    private Map<String, Object> request(
            ResolvedLlmSettings settings,
            LlmProviderPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messages", List.of(
                ProviderHttpSupport.message("system", prompt.systemMessage()),
                ProviderHttpSupport.message("user", prompt.userMessage())));
        String tokenParameter = settings.text("tokenLimitParameter");
        if (tokenParameter.equals("MAX_COMPLETION_TOKENS")) {
            body.put("max_completion_tokens", prompt.maxOutputTokens());
        } else if (tokenParameter.equals("MAX_TOKENS")) {
            body.put("max_tokens", prompt.maxOutputTokens());
        }
        body.put("stream", false);
        String outputFormat = settings.text("outputFormat");
        if (outputFormat.equals("JSON_SCHEMA")) {
            body.put("response_format", Map.of(
                    "type", "json_schema",
                    "json_schema", Map.of(
                            "name", "grounded_architecture_claims",
                            "strict", true,
                            "schema", ProviderHttpSupport.parseJsonSchema(
                                    objectMapper, prompt.jsonSchema()))));
        } else if (outputFormat.equals("JSON_OBJECT")) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        return body;
    }
}
