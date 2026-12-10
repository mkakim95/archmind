package kz.kazdream.archmind.settings.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;

class ProviderHttpSupportTest {

    @Test
    void mapsRetryableHttpFailuresAndCapsRetryAfter() {
        RestClientResponseException cause = responseException(HttpStatus.TOO_MANY_REQUESTS, "9");

        assertThatThrownBy(() -> ProviderHttpSupport.execute(() -> {
                    throw cause;
                }))
                .isInstanceOfSatisfying(LlmProviderCallException.class, exception -> {
                    assertThat(exception)
                            .hasMessage("The LLM provider is temporarily unavailable")
                            .hasCause(cause);
                    assertThat(exception.retryable()).isTrue();
                    assertThat(exception.retryAfter()).isEqualTo(Duration.ofSeconds(5));
                });
    }

    @Test
    void mapsRejectedHttpFailuresWithoutRetrying() {
        RestClientResponseException cause = responseException(HttpStatus.BAD_REQUEST, "3");

        assertThatThrownBy(() -> ProviderHttpSupport.execute(() -> {
                    throw cause;
                }))
                .isInstanceOfSatisfying(LlmProviderCallException.class, exception -> {
                    assertThat(exception)
                            .hasMessage("The LLM provider rejected the configuration")
                            .hasCause(cause);
                    assertThat(exception.retryable()).isFalse();
                    assertThat(exception.retryAfter()).isZero();
                });
    }

    @Test
    void mapsConnectivityAndInvalidResponseFailures() {
        ResourceAccessException connectivityCause =
                new ResourceAccessException("sensitive connectivity detail");
        RestClientException invalidResponseCause =
                new RestClientException("sensitive response detail");

        assertThatThrownBy(() -> ProviderHttpSupport.execute(() -> {
                    throw connectivityCause;
                }))
                .isInstanceOfSatisfying(LlmProviderCallException.class, exception -> {
                    assertThat(exception)
                            .hasMessage("The LLM provider timed out or could not be reached")
                            .hasCause(connectivityCause);
                    assertThat(exception.retryable()).isTrue();
                    assertThat(exception.retryAfter()).isZero();
                });
        assertThatThrownBy(() -> ProviderHttpSupport.execute(() -> {
                    throw invalidResponseCause;
                }))
                .isInstanceOfSatisfying(LlmProviderCallException.class, exception -> {
                    assertThat(exception)
                            .hasMessage("The LLM provider returned an invalid response")
                            .hasCause(invalidResponseCause);
                    assertThat(exception.retryable()).isFalse();
                    assertThat(exception.retryAfter()).isZero();
                });
    }

    @Test
    void parsesJsonSchemaAndPreservesInvalidSchemaFailure() {
        ObjectMapper objectMapper = new ObjectMapper();

        assertThat(ProviderHttpSupport.parseJsonSchema(objectMapper, "{\"type\":\"object\"}")
                        .path("type")
                        .asText())
                .isEqualTo("object");
        assertThatThrownBy(() -> ProviderHttpSupport.parseJsonSchema(objectMapper, "not-json"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("grounded response schema is invalid")
                .hasCauseInstanceOf(Exception.class);
    }

    private RestClientResponseException responseException(HttpStatus status, String retryAfter) {
        RestClientResponseException exception = mock(RestClientResponseException.class);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, retryAfter);
        when(exception.getStatusCode()).thenReturn(status);
        when(exception.getResponseHeaders()).thenReturn(headers);
        return exception;
    }
}
