package kz.kazdream.archmind.llm.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore.EmbeddingWork;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class EmbeddingBatchWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmbeddingBatchWorker.class);

    private final EmbeddingProperties properties;
    private final EmbeddingWorkStore workStore;
    private final EmbeddingModelPort model;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public EmbeddingBatchWorker(
            EmbeddingProperties properties,
            EmbeddingWorkStore workStore,
            EmbeddingModelPort model) {
        this(properties, workStore, model, Clock.systemUTC());
    }

    EmbeddingBatchWorker(
            EmbeddingProperties properties,
            EmbeddingWorkStore workStore,
            EmbeddingModelPort model,
            Clock clock) {
        this.properties = properties;
        this.workStore = workStore;
        this.model = model;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${archmind.ai.embedding.poll-interval:1s}",
            initialDelayString = "${archmind.ai.embedding.initial-delay:0s}")
    public void poll() {
        if (!properties.enabled() || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            processAvailableBatch();
        } finally {
            running.set(false);
        }
    }

    public int processAvailableBatch() {
        if (!properties.enabled()) {
            return 0;
        }
        Instant now = clock.instant();
        UUID claimToken = UUID.randomUUID();
        List<EmbeddingWork> work = workStore.claimPending(
                properties.batchSize(), now, now.minus(properties.claimLease()), claimToken);
        if (work.isEmpty()) {
            return 0;
        }
        validateContracts(work);
        try {
            List<float[]> vectors = model.embed(work.stream().map(EmbeddingWork::content).toList());
            for (int index = 0; index < work.size(); index++) {
                if (workStore.markReady(work.get(index).embeddingId(), claimToken, vectors.get(index), now)) {
                    OperationsMetrics.GLOBAL.vector(Result.COMPLETED);
                }
            }
        } catch (EmbeddingModelException exception) {
            handleProviderFailure(work, claimToken, now, exception.retryable());
        } catch (RuntimeException exception) {
            handleProviderFailure(work, claimToken, now, false);
        }
        return work.size();
    }

    private void handleProviderFailure(
            List<EmbeddingWork> work, UUID claimToken, Instant now, boolean retryable) {
        for (EmbeddingWork item : work) {
            if (retryable && item.attemptCount() < properties.maxAttempts()) {
                if (workStore.releaseForRetry(
                        item.embeddingId(), claimToken, now.plus(properties.retryDelay()), "EMBEDDING_PROVIDER_TRANSIENT")) {
                    OperationsMetrics.GLOBAL.vector(Result.RETRYABLE);
                }
            } else {
                String failure = retryable ? "EMBEDDING_RETRY_EXHAUSTED" : "EMBEDDING_PROVIDER_PERMANENT";
                if (workStore.markFailed(item.embeddingId(), claimToken, failure, now)) {
                    OperationsMetrics.GLOBAL.vector(Result.FAILED);
                }
            }
        }
        LOGGER.warn("Embedding batch failed retryable={} items={}", retryable, work.size());
    }

    private void validateContracts(List<EmbeddingWork> work) {
        boolean incompatible = work.stream().anyMatch(item ->
                !properties.modelIdentifier().equals(item.modelIdentifier()));
        if (incompatible) {
            throw new IllegalStateException("claimed embedding work does not match the approved model contract");
        }
    }
}
