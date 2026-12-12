package kz.kazdream.archmind.operations.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;

class OperationsMetricsTest {
    private final ProviderRequestBudget budget = new ProviderRequestBudget(
            java.time.Clock.systemUTC(), 4, 1000, java.time.Duration.ofSeconds(2));

    @Test
    void recordsOnlyCommittedAttemptsWithBoundedResults() throws Exception {
        var registry = new SimpleMeterRegistry();
        var metrics = new OperationsMetrics(registry);
        var dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(mock(Connection.class));
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        tx.executeWithoutResult(status -> {
            metrics.recordAttempt("completed", Duration.ofSeconds(9));
            status.setRollbackOnly();
        });
        assertThat(registry.find("archmind.index.attempt").timer()).isNull();

        tx.executeWithoutResult(status -> {
            metrics.recordAttempt("completed", Duration.ofSeconds(3));
            assertThat(registry.find("archmind.index.attempt").timer()).isNull();
        });
        var timer = registry.get("archmind.index.attempt").tag("result", "completed").timer();
        assertThat(timer.count()).isOne();
        assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(3);
        assertThat(timer.getId().getTags()).hasSize(1);
        assertThatThrownBy(() -> metrics.recordAttempt("private-service", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exportsDocumentedPrometheusHistogramsAndCommittedVectorTransitions() {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            var metrics = new OperationsMetrics(registry);
            metrics.indexFinished(Result.COMPLETED, Instant.EPOCH.plusSeconds(4), Instant.EPOCH,
                    Instant.EPOCH.plusSeconds(6));
            metrics.projectionReady(Duration.ofSeconds(2));
            metrics.projectionAttempt(Result.RETRYABLE, Duration.ofSeconds(1));
            metrics.request(SourceProvider.GITHUB, Result.THROTTLED, Duration.ofMillis(250));
            metrics.vector(Result.FAILED);
            assertThat(registry.scrape()).contains(
                    "archmind_index_attempt_seconds_bucket",
                    "archmind_index_publication_seconds_count 1",
                    "archmind_projection_ready_seconds_count 1",
                    "archmind_projection_attempt_seconds_count{result=\"retryable\"} 1",
                    "archmind_source_request_seconds_count{provider=\"github\",result=\"throttled\"} 1",
                    "archmind_vector_work_total{result=\"failed\"} 1");
        } finally {
            registry.close();
        }
    }

    @Test
    void unrecognizedDisplayNameCannotBreakTheTransportOrCreateNewLabels() {
        var registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        try {
            var exchange = new SourceProviderHttpExchange("Custom Adapter", java.net.URI.create("https://git.example"), budget);
            assertThat(exchange.body(() -> "response", SourceFailureType.INVALID_REQUEST,
                    "read", "failed", "empty")).isEqualTo("response");
            assertThat(registry.find("archmind.source.request").timers()).allMatch(timer -> timer.count() == 0);
        } finally {
            Metrics.removeRegistry(registry);
        }
    }

    @Test
    void throttlingIsCountedByProviderWithoutOperationOrUrl() {
        var registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        try {
            var exchange = new SourceProviderHttpExchange("GitHub", java.net.URI.create("https://git.example"), budget);
            assertThatThrownBy(() -> exchange.request(() -> {
                throw new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS);
            }, SourceFailureType.INVALID_REQUEST, "/private/path")).isInstanceOf(SourceClientException.class);
            var timer = registry.get("archmind.source.request").tags("provider", "github", "result", "throttled").timer();
            assertThat(timer.count()).isOne();
            assertThat(timer.getId().getTags()).hasSize(2);
        } finally {
            Metrics.removeRegistry(registry);
        }
    }
}
