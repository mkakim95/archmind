package kz.kazdream.archmind.llm.infrastructure;

import java.util.Comparator;
import java.util.List;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

public final class OpenAiCompatibleEmbeddingClient implements EmbeddingModelPort {

    private final RestClient restClient;
    private final EmbeddingProperties properties;

    public OpenAiCompatibleEmbeddingClient(RestClient restClient, EmbeddingProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            throw new IllegalArgumentException("texts must not be empty");
        }
        try {
            Response response = restClient.post()
                    .uri("/embeddings")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new Request(properties.model(), List.copyOf(texts), properties.dimensions()))
                    .retrieve()
                    .body(Response.class);
            if (response == null || response.data() == null || response.data().size() != texts.size()) {
                throw new EmbeddingModelException("Embedding response has an unexpected item count", false);
            }
            List<float[]> vectors = response.data().stream()
                    .sorted(Comparator.comparingInt(Item::index))
                    .map(Item::embedding)
                    .toList();
            if (vectors.stream().anyMatch(vector -> vector == null || vector.length != properties.dimensions())) {
                throw new EmbeddingModelException("Embedding response has an incompatible vector dimension", false);
            }
            return vectors;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            boolean retryable = status == 408 || status == 429 || status >= 500;
            throw new EmbeddingModelException(
                    retryable ? "Embedding provider is temporarily unavailable" : "Embedding provider rejected the request",
                    retryable,
                    exception);
        } catch (ResourceAccessException exception) {
            throw new EmbeddingModelException("Embedding provider timed out or could not connect", true, exception);
        }
    }

    private record Request(String model, List<String> input, int dimensions) {}

    private record Response(List<Item> data) {}

    private record Item(int index, float[] embedding) {}
}

