package kz.kazdream.archmind.source.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

public final class SourceProviderHttpExchange {

    private final URI origin;
    private final ProviderRequestBudget budget;
    private final String providerName;
    private final SourceProvider provider;
    private final ProviderErrorClassifier providerErrorClassifier;
    private final Function<RestClientResponseException, Duration> retryAfter;

    public SourceProviderHttpExchange(String providerName, URI origin, ProviderRequestBudget budget) {
        this(providerName, origin, budget, exception -> Optional.empty(), SourceProviderHttpExchange::standardRetryAfter);
    }

    public SourceProviderHttpExchange(
            String providerName, URI origin, ProviderRequestBudget budget,
            ProviderErrorClassifier providerErrorClassifier,
            Function<RestClientResponseException, Duration> retryAfter) {
        this.origin = Objects.requireNonNull(origin);
        this.budget = Objects.requireNonNull(budget);
        this.providerName = Objects.requireNonNull(providerName, "providerName");
        this.provider = Arrays.stream(SourceProvider.values())
                .filter(candidate -> candidate.displayName().equalsIgnoreCase(providerName))
                .findFirst().orElse(null);
        this.providerErrorClassifier =
                Objects.requireNonNull(providerErrorClassifier, "providerErrorClassifier");
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    public JsonNode json(
            Supplier<ResponseEntity<JsonNode>> call,
            SourceFailureType notFoundType,
            String operation) {
        return requiredBody(
                request(call, notFoundType, operation),
                providerName + " response is empty");
    }

    public <T> ResponseEntity<T> request(
            Supplier<ResponseEntity<T>> call,
            SourceFailureType notFoundType,
            String operation) {
        return exchange(
                call,
                notFoundType,
                operation,
                providerName + " " + operation + " timed out or could not connect");
    }

    public <T> T body(
            Supplier<T> call,
            SourceFailureType notFoundType,
            String operation,
            String transientFailureMessage,
            String emptyBodyMessage) {
        return requiredBody(
                exchange(call, notFoundType, operation, transientFailureMessage),
                emptyBodyMessage);
    }

    public static <T> T requiredBody(T body, String message) {
        if (body == null) {
            throw malformed(message, null);
        }
        return body;
    }

    public static <T> T requiredBody(ResponseEntity<T> response, String message) {
        return requiredBody(response.getBody(), message);
    }

    public static SourceClientException malformed(String message, Throwable cause) {
        return new SourceClientException(SourceFailureType.MALFORMED_RESPONSE, message, null, cause);
    }

    public static Duration standardRetryAfter(RestClientResponseException exception) {
        String value = exception.getResponseHeaders() == null
                ? null
                : exception.getResponseHeaders().getFirst("Retry-After");
        if (value == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private <T> T exchange(
            Supplier<T> call,
            SourceFailureType notFoundType,
            String operation,
            String transientFailureMessage) {
        return budget.execute(origin, () -> send(call, notFoundType, operation, transientFailureMessage));
    }

    private <T> T send(Supplier<T> call, SourceFailureType notFoundType,
            String operation, String transientFailureMessage) {
        long started = System.nanoTime();
        Result result = Result.FAILED;
        try {
            T response = call.get();
            result = Result.COMPLETED;
            return response;
        } catch (RestClientResponseException exception) {
            var failure = classify(exception, notFoundType, operation);
            if (failure.failureType() == SourceFailureType.RATE_LIMITED) {
                result = Result.THROTTLED;
            }
            throw failure;
        } catch (ResourceAccessException exception) {
            throw transientFailure(transientFailureMessage, exception);
        } finally {
            if (provider != null) {
                OperationsMetrics.GLOBAL.request(provider, result, Duration.ofNanos(System.nanoTime() - started));
            }
        }
    }

    private SourceClientException classify(
            RestClientResponseException exception,
            SourceFailureType notFoundType,
            String operation) {
        Optional<SourceClientException> providerFailure =
                providerErrorClassifier.classify(exception);
        if (providerFailure.isPresent()) {
            return providerFailure.get();
        }

        int status = exception.getStatusCode().value();
        if (status == 401 || status == 403) {
            return new SourceClientException(
                    SourceFailureType.ACCESS_DENIED,
                    providerName + " access was denied");
        }
        if (status == 404) {
            return new SourceClientException(
                    notFoundType,
                    providerName + " resource was not found while attempting to " + operation);
        }
        if (status == 429) {
            return new SourceClientException(
                    SourceFailureType.RATE_LIMITED,
                    providerName + " rate limit was reached",
                    retryAfter.apply(exception),
                    null);
        }
        if (status >= 500) {
            return new SourceClientException(SourceFailureType.TRANSIENT_FAILURE,
                    providerName + " failed while attempting to " + operation, standardRetryAfter(exception), exception);
        }
        return new SourceClientException(
                SourceFailureType.INVALID_REQUEST,
                providerName + " rejected the request while attempting to " + operation);
    }

    private static SourceClientException transientFailure(String message, Throwable cause) {
        return new SourceClientException(SourceFailureType.TRANSIENT_FAILURE, message, null, cause);
    }

    @FunctionalInterface
    public interface ProviderErrorClassifier {

        Optional<SourceClientException> classify(RestClientResponseException exception);
    }
}
