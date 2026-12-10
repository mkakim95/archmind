package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public final class OpenAiCompatibleProviderAdapter implements LlmProviderAdapter {

    private final ObjectMapper objectMapper;
    private final OpenAiCompatibleProviderProfileRegistry profiles;

    public OpenAiCompatibleProviderAdapter(
            ObjectMapper objectMapper,
            OpenAiCompatibleProviderProfileRegistry profiles) {
        this.objectMapper = objectMapper;
        this.profiles = profiles;
    }

    @Override
    public LlmApiProtocol protocol() {
        return LlmApiProtocol.OPENAI_CHAT_COMPLETIONS;
    }

    @Override
    public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
        RestClient client = client(settings);
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client.post()
                    .uri("/chat/completions")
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
        return ProviderHttpSupport.execute(() -> {
            JsonNode response = client(settings).get().uri("/models").retrieve().body(JsonNode.class);
            return response == null ? List.of() : ProviderHttpSupport.openAiModels(response);
        });
    }

    private RestClient client(ResolvedLlmSettings settings) {
        RestClient.Builder builder = ProviderHttpSupport.builder(settings);
        String apiKey = settings.secret("apiKey");
        if (!apiKey.isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        profiles.require(settings.provider().id()).headers()
                .forEach(header -> header(builder, header.name(), header.resolve(settings)));
        return builder.build();
    }

    private Map<String, Object> request(
            ResolvedLlmSettings settings,
            LlmProviderPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.text("model"));
        body.put("messages", List.of(
                ProviderHttpSupport.message("system", prompt.systemMessage()),
                ProviderHttpSupport.message("user", prompt.userMessage())));
        addTokenLimit(body, settings, prompt.maxOutputTokens());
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
        profiles.require(settings.provider().id()).parameters()
                .forEach(parameter -> parameter.resolve(settings)
                        .ifPresent(value -> body.put(parameter.name(), value)));
        return body;
    }

    private void addTokenLimit(
            Map<String, Object> body,
            ResolvedLlmSettings settings,
            int maxOutputTokens) {
        String parameter = settings.text("tokenLimitParameter");
        if (parameter.isBlank()) {
            parameter = profiles.require(settings.provider().id())
                    .defaultTokenLimitParameter();
        }
        if (parameter.equals("MAX_COMPLETION_TOKENS")) {
            body.put("max_completion_tokens", maxOutputTokens);
        } else if (parameter.equals("MAX_TOKENS")) {
            body.put("max_tokens", maxOutputTokens);
        }
    }

    private static void header(RestClient.Builder builder, String name, String value) {
        if (!value.isBlank()) {
            builder.defaultHeader(name, value);
        }
    }
}
