package kz.kazdream.archmind.linking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Keeps one claimed reconciliation attempt alive without occupying the scheduling thread. */
final class ArchitectureReconciliationLeaseHeartbeat implements AutoCloseable {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(ArchitectureReconciliationLeaseHeartbeat.class);

    private final ArchitectureReconciliationJobStore jobs;
    private final ArchitectureReconciliationJob job;
    private final Clock clock;
    private final Duration interval;
    private final Duration leaseDuration;
    private final Object lifecycle = new Object();
    private final Thread thread;

    private volatile boolean ownsLease = true;
    private boolean active = true;
    private Instant renewedAt;

    private ArchitectureReconciliationLeaseHeartbeat(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureReconciliationJob job,
            Clock clock,
            Duration interval,
            Duration leaseDuration) {
        this.jobs = jobs;
        this.job = job;
        this.clock = clock;
        this.interval = interval;
        this.leaseDuration = leaseDuration;
        this.renewedAt = clock.instant();
        this.thread = Thread.ofVirtual()
                .name("archmind-linking-heartbeat-" + job.id())
                .unstarted(this::run);
        this.thread.start();
    }

    static ArchitectureReconciliationLeaseHeartbeat start(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureReconciliationJob job,
            Clock clock,
            Duration interval,
            Duration leaseDuration) {
        return new ArchitectureReconciliationLeaseHeartbeat(
                jobs, job, clock, interval, leaseDuration);
    }

    boolean ownsLease() {
        return ownsLease;
    }

    private void run() {
        while (awaitNextHeartbeat() && renew()) {
            // Continue until the worker closes this heartbeat or ownership is lost.
        }
    }

    private boolean awaitNextHeartbeat() {
        try {
            Thread.sleep(interval);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean renew() {
        synchronized (lifecycle) {
            if (!active) {
                return false;
            }
            Instant now = clock.instant();
            try {
                if (jobs.heartbeat(job.id(), job.attemptCount(), now)) {
                    renewedAt = now;
                    return true;
                }
                stop();
                LOGGER.warn(
                        "Architecture reconciliation heartbeat lost ownership service={} job={} generation={} attempt={}",
                        job.serviceId(), job.id(), job.generation(), job.attemptCount());
                return false;
            } catch (RuntimeException failure) {
                // An unreachable store is retried while the last renewal still covers the lease.
                // Once it cannot, another worker may have claimed the job, so ownership is dropped
                // instead of letting this attempt finish work nobody will accept.
                if (now.isBefore(renewedAt.plus(leaseDuration))) {
                    LOGGER.warn(
                            "Architecture reconciliation heartbeat failed service={} job={} generation={} attempt={}",
                            job.serviceId(), job.id(), job.generation(), job.attemptCount(), failure);
                    return true;
                }
                stop();
                LOGGER.warn(
                        "Architecture reconciliation heartbeat outlived its lease service={} job={} generation={} attempt={} renewedAt={}",
                        job.serviceId(), job.id(), job.generation(), job.attemptCount(), renewedAt,
                        failure);
                return false;
            }
        }
    }

    private void stop() {
        ownsLease = false;
        active = false;
    }

    @Override
    public void close() {
        synchronized (lifecycle) {
            active = false;
            thread.interrupt();
        }
    }
}
