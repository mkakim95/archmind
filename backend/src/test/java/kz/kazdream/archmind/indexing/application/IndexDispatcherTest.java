package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import kz.kazdream.archmind.indexing.infrastructure.IndexWorkerProperties;
import org.junit.jupiter.api.Test;

class IndexDispatcherTest {
    private final SingleIndexingWorker worker = mock(SingleIndexingWorker.class);

    @Test
    void waitsForProjectionStartupBeforeFirstClaim() {
        var ready = new AtomicBoolean();
        var limits = new IndexWorkerProperties(1, Duration.ofSeconds(5));
        try (var dispatcher = new IndexDispatcher(worker, limits, ready::get)) {
            dispatcher.poll();
            verify(worker, after(100).never()).runOne();
            ready.set(true);
            dispatcher.poll();
            verify(worker, timeout(5000)).runOne();
        }
    }

    @Test
    void rejectsUnsafeLimits() {
        for (int cap : new int[] {0, 5}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new IndexWorkerProperties(cap, Duration.ZERO));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new IndexWorkerProperties(1, Duration.ofSeconds(-1)));
    }

    @Test
    void rejectsExcessWithoutQueueingAndDrainsOnClose() throws Exception {
        var started = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        var completed = new AtomicInteger();
        when(worker.runOne()).thenAnswer(call -> {
            started.countDown();
            if (release.await(5, TimeUnit.SECONDS)) completed.incrementAndGet();
            return true;
        });
        var dispatcher = new IndexDispatcher(worker, new IndexWorkerProperties(4, Duration.ofSeconds(5)));
        try (dispatcher) {
            dispatcher.poll();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 10; i++) dispatcher.poll();
            release.countDown();
        }
        dispatcher.poll();
        verify(worker, times(4)).runOne();
        assertThat(completed.get()).isEqualTo(4);
    }

    @Test
    void releasesAfterFailureAndNoWorkAndInterruptsOnlyAfterGrace() throws Exception {
        var calls = new AtomicInteger();
        var interrupted = new CountDownLatch(1);
        when(worker.runOne()).thenAnswer(call -> {
            switch (calls.incrementAndGet()) {
                case 1 -> throw new IllegalStateException("claim failed");
                case 2 -> { return false; }
                default -> {
                    try {
                        new CountDownLatch(1).await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException stop) {
                        interrupted.countDown();
                    }
                    return true;
                }
            }
        });
        try (var dispatcher = new IndexDispatcher(worker, new IndexWorkerProperties(1, Duration.ZERO))) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (calls.get() < 3 && System.nanoTime() < deadline) {
                dispatcher.poll();
                Thread.sleep(5);
            }
            assertThat(calls.get()).isEqualTo(3);
        }
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        verify(worker).abandonAttempts();
    }
}
