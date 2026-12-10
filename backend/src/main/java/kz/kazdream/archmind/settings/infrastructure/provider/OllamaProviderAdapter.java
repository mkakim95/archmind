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
public final class OllamaProviderAdapter implements LlmProviderAdapter {

    private final ObjectMapper objectMapper;

    public OllamaProviderAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmApiProtocol protocol() {
        return LlmApiProtocol.OLLAMA_CHAT;
    }

    @Override
    public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client(settings)
                    .post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(settings, prompt))
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null
                    || (response.has("done") && !response.path("done").asBoolean())
                    || response.path("done_reason").asText("").equals("length")) {
                throw new LlmProviderCallException(
                        "The LLM provider did not return a complete response", false);
            }
            if (!response.path("message").path("content").isTextual()) {
                throw new LlmProviderCallException(
                        "The LLM provider returned an empty completion", false);
            }
            return response.path("message").path("content").asText();
        });
    }

    @Override
    public List<String> discoverModels(ResolvedLlmSettings settings) {
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client(settings).get().uri("/api/tags").retrieve().body(JsonNode.class);
            if (response == null) {
                return List.of();
            }
            List<String> models = new ArrayList<>();
            response.path("models").forEach(item -> {
                JsonNode name = item.path("name");
                if (name.isTextual() && !name.asText().isBlank()) {
                    models.add(name.asText());
                }
            });
            return models.stream().distinct().sorted(Comparator.naturalOrder()).limit(1000).toList();
        });
    }

    private RestClient client(ResolvedLlmSettings settings) {
        return ProviderHttpSupport.builder(settings).build();
    }

    private Map<String, Object> request(
            ResolvedLlmSettings settings,
            LlmProviderPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.text("model"));
        body.put("messages", List.of(
                ProviderHttpSupport.message("system", prompt.systemMessage()),
                ProviderHttpSupport.message("user", prompt.userMessage())));
        body.put("stream", false);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", 0);
        options.put("num_ctx", settings.integer("contextWindowTokens"));
        options.put("num_predict", prompt.maxOutputTokens());
        body.put("options", options);
        String outputFormat = settings.text("outputFormat");
        if (outputFormat.equals("JSON_SCHEMA")) {
            body.put(
                    "format",
                    ProviderHttpSupport.parseJsonSchema(objectMapper, prompt.jsonSchema()));
        } else if (outputFormat.equals("JSON_OBJECT")) {
            body.put("format", "json");
        }
        return body;
    }
}
