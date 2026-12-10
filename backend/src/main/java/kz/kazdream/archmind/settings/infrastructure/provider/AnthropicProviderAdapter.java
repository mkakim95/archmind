package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.ArrayList;
import java.util.Comparator;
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
public final class AnthropicProviderAdapter implements LlmProviderAdapter {

    private final ObjectMapper objectMapper;

    public AnthropicProviderAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmApiProtocol protocol() {
        return LlmApiProtocol.ANTHROPIC_MESSAGES;
    }

    @Override
    public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client(settings)
                    .post()
                    .uri("/v1/messages")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(settings, prompt))
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw new LlmProviderCallException(
                        "The LLM provider returned an empty response", false);
            }
            if (response.path("stop_reason").asText("").equals("max_tokens")) {
                throw new LlmProviderCallException(
                        "The LLM provider did not return a complete response", false);
            }
            List<String> texts = new ArrayList<>();
            response.path("content").forEach(item -> {
                if (item.path("type").asText().equals("text") && item.path("text").isTextual()) {
                    texts.add(item.path("text").asText());
                }
            });
            String content = String.join("", texts);
            if (content.isBlank()) {
                throw new LlmProviderCallException(
                        "The LLM provider returned an empty completion", false);
            }
            return content;
        });
    }

    @Override
    public List<String> discoverModels(ResolvedLlmSettings settings) {
        return ProviderHttpSupport.execute(() -> {
            RestClient client = client(settings);
            List<String> models = new ArrayList<>();
            String afterId = null;
            for (int page = 0; page < 20 && models.size() < 1000; page++) {
                String cursor = afterId;
                JsonNode response = client.get()
                        .uri(builder -> {
                            var uri = builder.path("/v1/models").queryParam("limit", 100);
                            if (cursor != null) {
                                uri.queryParam("after_id", cursor);
                            }
                            return uri.build();
                        })
                        .retrieve()
                        .body(JsonNode.class);
                if (response == null) {
                    break;
                }
                response.path("data").forEach(item -> {
                    if (item.path("id").isTextual()) {
                        models.add(item.path("id").asText());
                    }
                });
                if (!response.path("has_more").asBoolean(false)) {
                    break;
                }
                String next = response.path("last_id").asText("");
                if (next.isBlank() || next.equals(afterId)) {
                    break;
                }
                afterId = next;
            }
            return models.stream().distinct().sorted(Comparator.naturalOrder()).limit(1000).toList();
        });
    }

    private RestClient client(ResolvedLlmSettings settings) {
        return ProviderHttpSupport.builder(settings)
                .defaultHeader("x-api-key", settings.secret("apiKey"))
                .defaultHeader("anthropic-version", settings.text("anthropicVersion"))
                .build();
    }

    private Map<String, Object> request(
            ResolvedLlmSettings settings,
            LlmProviderPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.text("model"));
        body.put("max_tokens", prompt.maxOutputTokens());
        body.put("system", prompt.systemMessage());
        body.put("messages", List.of(ProviderHttpSupport.message("user", prompt.userMessage())));
        if (settings.text("outputFormat").equals("JSON_SCHEMA")) {
            body.put("output_config", Map.of("format", Map.of(
                    "type", "json_schema",
                    "schema", ProviderHttpSupport.parseJsonSchema(
                            objectMapper, prompt.jsonSchema()))));
        }
        return body;
    }
}
