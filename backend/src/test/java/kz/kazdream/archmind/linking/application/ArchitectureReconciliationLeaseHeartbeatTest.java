package kz.kazdream.archmind.linking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import kz.kazdream.archmind.linking.domain.ReconciliationJobStatus;
import org.junit.jupiter.api.Test;

class ArchitectureReconciliationLeaseHeartbeatTest {

    private static final Instant NOW = Instant.parse("2026-08-05T10:00:00Z");

    @Test
    void renewsTheClaimWhileReconciliationIsRunning() throws InterruptedException {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureReconciliationJob job = new ArchitectureReconciliationJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                ReconciliationJobStatus.RUNNING,
                2);
        CountDownLatch renewed = new CountDownLatch(1);
        when(jobs.heartbeat(job.id(), job.attemptCount(), NOW)).thenAnswer(invocation -> {
            renewed.countDown();
            return true;
        });

        try (ArchitectureReconciliationLeaseHeartbeat ignored =
                ArchitectureReconciliationLeaseHeartbeat.start(
                        jobs,
                        job,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        Duration.ofMillis(1),
                        Duration.ofMinutes(2))) {
            assertThat(renewed.await(1, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void dropsOwnershipWhenAnUnreachableStoreOutlivesTheLease() throws InterruptedException {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureReconciliationJob job = new ArchitectureReconciliationJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                ReconciliationJobStatus.RUNNING,
                2);
        AtomicInteger attempts = new AtomicInteger();
        when(jobs.heartbeat(any(), anyInt(), any())).thenAnswer(invocation -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("store unavailable");
        });

        try (ArchitectureReconciliationLeaseHeartbeat heartbeat =
                ArchitectureReconciliationLeaseHeartbeat.start(
                        jobs,
                        job,
                        steppingClock(Duration.ofSeconds(20)),
                        Duration.ofMillis(1),
                        Duration.ofSeconds(30))) {
            assertThat(awaitLostOwnership(heartbeat)).isTrue();
            // The first failure still fell inside the lease the last renewal bought.
            assertThat(attempts).hasValueGreaterThan(1);
        }
    }

    private static boolean awaitLostOwnership(ArchitectureReconciliationLeaseHeartbeat heartbeat)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (System.nanoTime() < deadline) {
            if (!heartbeat.ownsLease()) {
                return true;
            }
            Thread.sleep(5);
        }
        return false;
    }

    /** Advances by {@code step} on every read, so the lease expires after a fixed retry count. */
    private static Clock steppingClock(Duration step) {
        AtomicInteger reads = new AtomicInteger();
        return new Clock() {

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return NOW.plus(step.multipliedBy(reads.getAndIncrement()));
            }
        };
    }
}
