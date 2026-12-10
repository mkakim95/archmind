package kz.kazdream.archmind.settings.infrastructure.provider;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class ProviderHttpSupport {

    private static final ConcurrentMap<Duration, HttpClient> HTTP_CLIENTS =
            new ConcurrentHashMap<>();

    private ProviderHttpSupport() {}

    static RestClient.Builder builder(ResolvedLlmSettings settings) {
        HttpClient httpClient = HTTP_CLIENTS.computeIfAbsent(
                settings.timeout(),
                timeout -> HttpClient.newBuilder()
                        .connectTimeout(timeout)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build());
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(settings.timeout());
        return RestClient.builder()
                .baseUrl(settings.text("baseUrl"))
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/json");
    }

    static String openAiContent(JsonNode response) {
        String finishReason = response.path("choices").path(0).path("finish_reason").asText("");
        if (finishReason.equals("length") || finishReason.equals("content_filter")) {
            throw new LlmProviderCallException(
                    "The LLM provider did not return a complete response", false);
        }
        JsonNode content = response.path("choices").path(0).path("message").path("content");
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            List<String> texts = new ArrayList<>();
            content.forEach(item -> {
                JsonNode text = item.path("text");
                if (text.isTextual()) {
                    texts.add(text.asText());
                }
            });
            return String.join("", texts);
        }
        throw new LlmProviderCallException(
                "The LLM provider returned an empty completion", false);
    }

    static List<String> openAiModels(JsonNode response) {
        List<String> models = new ArrayList<>();
        JsonNode data = response.path("data");
        if (data.isArray()) {
            data.forEach(item -> {
                JsonNode id = item.path("id");
                if (id.isTextual() && !id.asText().isBlank()) {
                    models.add(id.asText());
                }
            });
        }
        return models.stream().distinct().sorted(Comparator.naturalOrder()).limit(1000).toList();
    }

    static <T> T execute(Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException exception) {
            throw failure(exception);
        } catch (ResourceAccessException exception) {
            throw failure(exception);
        } catch (RestClientException exception) {
            throw failure(exception);
        }
    }

    static JsonNode parseJsonSchema(ObjectMapper objectMapper, String schema) {
        try {
            return objectMapper.readTree(schema);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("grounded response schema is invalid", exception);
        }
    }

    static LlmProviderCallException failure(RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        boolean retryable = status == 408 || status == 429 || status >= 500;
        return new LlmProviderCallException(
                retryable
                        ? "The LLM provider is temporarily unavailable"
                        : "The LLM provider rejected the configuration",
                retryable,
                retryable ? retryAfter(exception) : Duration.ZERO,
                exception);
    }

    static LlmProviderCallException failure(ResourceAccessException exception) {
        return new LlmProviderCallException(
                "The LLM provider timed out or could not be reached", true, exception);
    }

    static LlmProviderCallException failure(RestClientException exception) {
        return new LlmProviderCallException(
                "The LLM provider returned an invalid response", false, exception);
    }

    static Map<String, Object> message(String role, String content) {
        return Map.of("role", role, "content", content);
    }

    private static Duration retryAfter(RestClientResponseException exception) {
        String value = exception.getResponseHeaders() == null
                ? null
                : exception.getResponseHeaders().getFirst("Retry-After");
        if (value == null || value.isBlank()) {
            return Duration.ZERO;
        }
        try {
            return capRetryAfter(Duration.ofSeconds(Long.parseLong(value.strip())));
        } catch (NumberFormatException ignored) {
            try {
                Instant retryAt = ZonedDateTime.parse(
                                value.strip(), DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant();
                return capRetryAfter(Duration.between(Instant.now(), retryAt));
            } catch (DateTimeParseException ignoredDate) {
                return Duration.ZERO;
            }
        }
    }

    private static Duration capRetryAfter(Duration value) {
        if (value.isNegative() || value.isZero()) {
            return Duration.ZERO;
        }
        return value.compareTo(Duration.ofSeconds(5)) > 0
                ? Duration.ofSeconds(5)
                : value;
    }
}
