package kz.kazdream.archmind.llm.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OpenAiCompatibleEmbeddingClientTest {

    private static final String BASE_URL = "http://embedding.internal/v1";

    private MockRestServiceServer server;
    private OpenAiCompatibleEmbeddingClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new OpenAiCompatibleEmbeddingClient(builder.build(), properties());
    }

    @Test
    void sendsThePinnedModelContractAndOrdersBatchVectorsByIndex() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andExpect(content().string(containsString("\"model\":\"nomic-embed-text:v1.5\"")))
                .andExpect(content().string(containsString("\"dimensions\":768")))
                .andRespond(withSuccess("""
                        {"data":[
                          {"index":1,"embedding":%s},
                          {"index":0,"embedding":%s}
                        ]}
                        """.formatted(vectorJson(2), vectorJson(1)), MediaType.APPLICATION_JSON));

        List<float[]> result = client.embed(List.of("first", "second"));

        assertThat(result).hasSize(2);
        assertThat(result.get(0)[0]).isEqualTo(1);
        assertThat(result.get(1)[0]).isEqualTo(2);
        server.verify();
    }

    @Test
    void classifiesRetryableAndPermanentProviderFailures() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> client.embed(List.of("retry")))
                .isInstanceOfSatisfying(EmbeddingModelException.class, exception ->
                        assertThat(exception.retryable()).isTrue());

        server.reset();
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> client.embed(List.of("reject")))
                .isInstanceOfSatisfying(EmbeddingModelException.class, exception ->
                        assertThat(exception.retryable()).isFalse());
    }

    private static String vectorJson(int firstValue) {
        StringBuilder result = new StringBuilder("[").append(firstValue);
        for (int index = 1; index < 768; index++) {
            result.append(",0");
        }
        return result.append(']').toString();
    }

    private static EmbeddingProperties properties() {
        return new EmbeddingProperties(
                true,
                "openai-compatible",
                URI.create(BASE_URL),
                "nomic-embed-text:v1.5",
                "1.5.0",
                768,
                "COSINE",
                "",
                "COMPANY_NETWORK_ONLY",
                16,
                5,
                Duration.ofSeconds(1),
                Duration.ofSeconds(30),
                Duration.ofMinutes(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(30));
    }
}
