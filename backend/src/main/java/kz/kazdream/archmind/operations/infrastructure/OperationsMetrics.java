package kz.kazdream.archmind.operations.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Boot attaches the application registry to Micrometer's composite, including for non-bean adapters. */
public final class OperationsMetrics {

    public static final OperationsMetrics GLOBAL = new OperationsMetrics(Metrics.globalRegistry);
    private static final Logger LOGGER = LoggerFactory.getLogger(OperationsMetrics.class);

    public enum Result {
        COMPLETED, RETRYABLE, FAILED, CANCELLED, SUPERSEDED, LEASE_LOST, THROTTLED;

        String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final MeterRegistry registry;

    public OperationsMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordAttempt(String result, Duration elapsed) {
        Result outcome = Result.valueOf(result.toUpperCase(Locale.ROOT));
        afterCommit(() -> timer("archmind.index.attempt", elapsed, "result", outcome.tag()));
    }

    public void indexFinished(Result result, Instant claimed, Instant accepted, Instant finished) {
        if (claimed != null) {
            recordAttempt(result.tag(), Duration.between(claimed, finished));
        }
        if (result == Result.COMPLETED) {
            afterCommit(() -> timer("archmind.index.publication", Duration.between(accepted, finished)));
        }
    }

    public void projectionReady(Duration elapsed) {
        afterCommit(() -> timer("archmind.projection.ready", elapsed));
    }

    public void projectionAttempt(Result result, Duration elapsed) {
        afterCommit(() -> timer("archmind.projection.attempt", elapsed, "result", result.tag()));
    }

    public void vector(Result result) {
        afterCommit(() -> registry.counter("archmind.vector.work", "result", result.tag()).increment());
    }

    public void request(SourceProvider provider, Result result, Duration elapsed) {
        safely(() -> timer("archmind.source.request", elapsed, "provider", provider.identifier(), "result", result.tag()));
    }

    private void timer(String name, Duration elapsed, String... tags) {
        Timer.builder(name).tags(tags).publishPercentileHistogram()
                .maximumExpectedValue(Duration.ofHours(1))
                .register(registry).record(elapsed);
    }

    private static void afterCommit(Runnable record) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safely(record);
                }
            });
        } else {
            safely(record);
        }
    }

    // A meter failure after a successful commit must never trigger a worker retry.
    private static void safely(Runnable record) {
        try {
            record.run();
        } catch (RuntimeException failure) {
            LOGGER.warn("Could not record operational metric ({})", failure.getClass().getSimpleName());
        }
    }
}
