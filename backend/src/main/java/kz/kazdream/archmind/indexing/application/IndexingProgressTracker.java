package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;

/**
 * Holds the file counters of one running indexing job and publishes them as job heartbeats.
 *
 * <p>A heartbeat is a single-row {@code UPDATE indexing_job}, so writing one per file would leave
 * one dead tuple per file: a repository with 10k files would produce 10k row versions and keep
 * autovacuum under pressure for the whole run. Per-file outcomes are therefore accumulated in
 * memory and written at most once per throttling interval, which stays far below the claim lease
 * so a healthy job is never mistaken for a stale one.
 *
 * <p>The final counters are not written here. Every run ends in a terminal transition
 * (completed, retryable, cancelled, or failed) that persists the progress it is handed, so the last
 * outcome always reaches the database even when it falls inside a throttling window.
 */
final class IndexingProgressTracker {

    private final IndexingJobRepository jobs;
    private final UUID jobId;
    private final UUID claimToken;
    private final Clock clock;
    private final Duration interval;

    private BooleanSupplier abandoned = () -> false;
    private volatile RuntimeException heartbeatFailure;
    private volatile IndexingProgress progress = IndexingProgress.started(0);
    private Instant writtenAt;

    IndexingProgressTracker(
            IndexingJobRepository jobs, UUID jobId, UUID claimToken, Clock clock, Duration interval) {
        this.jobs = jobs;
        this.jobId = jobId;
        this.claimToken = claimToken;
        this.clock = clock;
        this.interval = interval;
        this.writtenAt = clock.instant();
    }

    IndexingProgress current() {
        return progress;
    }

    /** Provider pagination and individual file reads can outlast the lease without a progress tick. */
    ScheduledExecutorService renewDuringAnalysis(BooleanSupplier abandoned) {
        this.abandoned = abandoned;
        var timer = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("indexing-heartbeat-" + jobId).factory());
        timer.scheduleWithFixedDelay(() -> {
            try {
                tick();
            } catch (RuntimeException failure) {
                heartbeatFailure = failure;
            }
        }, interval.toNanos(), interval.toNanos(), TimeUnit.NANOSECONDS);
        return timer;
    }

    void checkLease() {
        if (abandoned.getAsBoolean()) {
            throw new IndexingLeaseLostException(jobId);
        }
        if (heartbeatFailure != null) {
            throw heartbeatFailure;
        }
    }

    /** Publishes the discovered file count and opens a fresh throttling window. */
    void start(int totalFiles) {
        progress = IndexingProgress.started(totalFiles);
        write(clock.instant());
    }

    /** Applies one file outcome, writing at most once per throttling interval. */
    void advance(UnaryOperator<IndexingProgress> outcome) {
        progress = outcome.apply(progress);
        tick();
    }

    /** Records files an exclusion rule kept out of the run. */
    void exclude(int count) {
        if (count <= 0) {
            return;
        }
        progress = progress.excluded(count);
        tick();
    }

    /**
     * Publishes the size of the repository-wide context pass and opens a fresh throttling window.
     *
     * <p>The pass moves no file counter, so without this the job reports the same zero for as long
     * as it lasts and cannot be told apart from one that is stuck.
     */
    void startContext(int contextTotalFiles) {
        progress = progress.contextStarted(contextTotalFiles);
        if (contextTotalFiles > 0) {
            write(clock.instant());
        }
    }

    /** Applies one context file, writing at most once per throttling interval. */
    void advanceContext() {
        progress = progress.contextRead();
        tick();
    }

    /**
     * Reports that the job is still working without changing a counter.
     *
     * <p>A full index spends its first pass reading context files, which moves no counter and can
     * outlast the claim lease on a large repository. The job would then look stale to the claim
     * query and be handed to another worker while this one is still reading it. Ticking keeps the
     * lease honest during work that has nothing to report yet.
     */
    synchronized void tick() {
        checkLease();
        Instant now = clock.instant();
        if (!now.isBefore(writtenAt.plus(interval))) {
            write(now);
        }
    }

    /**
     * Publishes the counters and ends the run if an operator asked it to stop.
     *
     * <p>The heartbeat is the only place the run touches its own row, so it is also where a
     * cancellation is noticed. A stop therefore takes effect within one throttling window, at a
     * file boundary, with the counters reached so far already written.
     */
    private synchronized void write(Instant at) {
        checkLease();
        boolean cancelRequested = jobs.heartbeat(jobId, claimToken, progress, at);
        writtenAt = at;
        if (cancelRequested) {
            throw new IndexingCancelledException("indexing job " + jobId + " was cancelled");
        }
    }
}
