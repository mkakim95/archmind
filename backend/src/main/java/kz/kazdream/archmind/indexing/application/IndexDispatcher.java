package kz.kazdream.archmind.indexing.application;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import kz.kazdream.archmind.indexing.infrastructure.IndexWorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class IndexDispatcher implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(IndexDispatcher.class);
    private final SingleIndexingWorker worker;
    private final IndexWorkerProperties properties;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("indexing-attempt-", 0).factory());

    public IndexDispatcher(SingleIndexingWorker worker, IndexWorkerProperties properties) {
        this.worker = worker;
        this.properties = properties;
        slots = new Semaphore(properties.workers());
    }

    @Scheduled(
            fixedDelayString = "${archmind.indexing.poll-interval:1s}",
            initialDelayString = "${archmind.indexing.initial-delay:0s}")
    public void poll() {
        // Bound submissions even when empty claims return before the next iteration.
        for (int i = 0; i < properties.workers() && slots.tryAcquire(); i++) {
            try {
                executor.execute(this::attempt);
            } catch (RejectedExecutionException stopped) {
                slots.release();
                break;
            }
        }
    }

    private void attempt() {
        try {
            if (!executor.isShutdown()) {
                worker.runOne();
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Indexing attempt failed outside the job lifecycle ({})", failure.getClass().getSimpleName());
        } finally {
            slots.release();
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (executor.awaitTermination(properties.shutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        worker.abandonAttempts();
        executor.shutdownNow();
    }
}
