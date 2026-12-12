package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository.BranchPosition;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort.IndexingStatusUpdate;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogFrontierUpdateOutcome;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IndexingJobLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(IndexingJobLifecycle.class);

    private final IndexingJobRepository jobs;
    private final CatalogIndexingStatusPort catalogStatus;
    private final ArchitectureReconciliationRequestPort reconciliationRequests;
    private final IndexingProperties properties;
    private final Clock clock;
    private final IndexPublication publication;

    @Autowired
    public IndexingJobLifecycle(
            IndexingJobRepository jobs,
            CatalogIndexingStatusPort catalogStatus,
            ArchitectureReconciliationRequestPort reconciliationRequests,
            IndexPublication publication,
            IndexingProperties properties) {
        this(
                jobs,
                catalogStatus,
                reconciliationRequests,
                publication,
                properties,
                Clock.systemUTC());
    }

    IndexingJobLifecycle(
            IndexingJobRepository jobs,
            CatalogIndexingStatusPort catalogStatus,
            ArchitectureReconciliationRequestPort reconciliationRequests,
            IndexPublication publication,
            IndexingProperties properties,
            Clock clock) {
        this.jobs = jobs;
        this.catalogStatus = catalogStatus;
        this.reconciliationRequests = reconciliationRequests;
        this.properties = properties;
        this.publication = publication;
        this.clock = clock;
    }

    public BranchPosition observeBranch(UUID serviceId, String eventTarget) {
        return jobs.observeBranch(serviceId, eventTarget);
    }

    @Transactional
    public Optional<IndexingJobRepository.Acceptance> acceptWebhook(
            IndexingJobRequest request, BranchPosition observed) {
        return jobs.lockIfCurrent(request.serviceId(), observed) ? Optional.of(accept(request)) : Optional.empty();
    }

    @Transactional
    public IndexingJobRepository.Acceptance accept(IndexingJobRequest request) {
        var acceptance = jobs.accept(request, clock.instant());
        if (acceptance.scheduled()) {
            record(acceptance.job(), IndexingStatus.PENDING);
        }
        return acceptance;
    }

    @Transactional
    public Optional<IndexingJob> claimNext() {
        Instant now = clock.instant();
        Optional<IndexingJob> claimed = jobs.claimNext(now, now.minus(properties.leaseDuration()));
        claimed.ifPresent(job -> record(job, IndexingStatus.RUNNING));
        return claimed;
    }

    @Transactional
    public void retryable(
            IndexingJob job,
            IndexingProgress progress,
            Instant availableAt,
            IndexingFailure failure) {
        jobs.markRetryable(job.id(), job.claimToken(), progress, availableAt, failure, clock.instant());
        record(job, IndexingStatus.PENDING);
        OperationsMetrics.GLOBAL.indexFinished(Result.RETRYABLE, job.claimAt(), job.createdAt(), clock.instant());
    }

    @Transactional
    public void failed(IndexingJob job, IndexingProgress progress, IndexingFailure failure) {
        jobs.markFailed(job.id(), job.claimToken(), progress, failure, clock.instant());
        record(job, IndexingStatus.FAILED);
        OperationsMetrics.GLOBAL.indexFinished(Result.FAILED, job.claimAt(), job.createdAt(), clock.instant());
    }

    /** Ends a run that an operator asked to stop, keeping the counters it reached. */
    @Transactional
    public void cancelled(IndexingJob job, IndexingProgress progress) {
        jobs.markCancelled(job.id(), job.claimToken(), progress, clock.instant());
        record(job, IndexingStatus.CANCELLED);
        OperationsMetrics.GLOBAL.indexFinished(Result.CANCELLED, job.claimAt(), job.createdAt(), clock.instant());
        LOGGER.info(
                "Indexing job cancelled service={} job={} branch={} commit={} total={} processed={} skipped={} deleted={} failed={}",
                job.serviceId(), job.id(), job.branch(), job.targetCommitSha(),
                progress.totalFiles(), progress.processedFiles(), progress.skippedFiles(),
                progress.deletedFiles(), progress.failedFiles());
    }

    /**
     * Asks a job to stop on behalf of an operator.
     *
     * <p>A job that has not been claimed stops here and its service is reported as cancelled at
     * once. A run in progress owns a lease and a private stage, so it is only flagged: the
     * worker reads the flag at its next heartbeat and ends the run itself, which is what keeps the
     * counters and the catalog status honest about how far it came.
     */
    @Transactional
    public IndexingCancellation requestCancellation(UUID serviceId, UUID jobId) {
        IndexingJob job = jobs.findById(jobId)
                .filter(candidate -> candidate.serviceId().equals(serviceId))
                .orElseThrow(() -> new IllegalArgumentException("indexing job not found: " + jobId));
        IndexingCancellation outcome = jobs.requestCancellation(jobId, clock.instant());
        if (outcome == IndexingCancellation.CANCELLED) {
            record(job, IndexingStatus.CANCELLED);
        }
        LOGGER.info(
                "Indexing cancellation requested service={} job={} outcome={}",
                serviceId, jobId, outcome);
        return outcome;
    }

    @Transactional
    public void analysisCompleted(IndexingJob job, IndexingProgress progress) {
        if (progress.failedFiles() != 0) {
            throw new IllegalStateException("cannot publish incomplete analysis");
        }
        publication.apply(job);
        Instant completedAt = clock.instant();
        jobs.markCompleted(job.id(), job.claimToken(), progress, completedAt);
        if (record(job, IndexingStatus.SUCCEEDED) != CatalogFrontierUpdateOutcome.APPLIED_TO_FRONTIER) {
            throw new IllegalStateException("catalog rejected indexing publication");
        }
        reconciliationRequests.request(job.serviceId(), job.indexedCommitId(), "INDEXING_SUCCEEDED");
        reconciliationRequests.requestAffectedBy(job.serviceId(), "RELATED_SERVICE_FACTS_CHANGED");
        OperationsMetrics.GLOBAL.indexFinished(Result.COMPLETED, job.claimAt(), job.createdAt(), completedAt);
        long durationMillis = Duration.between(
                        job.startedAt() == null ? job.createdAt() : job.startedAt(), completedAt)
                .toMillis();
        LOGGER.info(
                "Indexing job completed service={} job={} branch={} commit={} total={} processed={} skipped={} deleted={} failed={} attempts={} durationMs={}",
                job.serviceId(), job.id(), job.branch(), job.targetCommitSha(),
                progress.totalFiles(), progress.processedFiles(), progress.skippedFiles(),
                progress.deletedFiles(), progress.failedFiles(), job.attemptCount(), durationMillis);
    }

    public Optional<IndexingJob> find(UUID jobId) {
        return jobs.findById(jobId);
    }

    public List<IndexingJob> recent(UUID serviceId, int limit) {
        return jobs.findRecent(serviceId, limit);
    }

    /** Unfinished jobs across the catalog, so one read answers for every service at once. */
    public List<IndexingJob> active() {
        return jobs.findActive();
    }

    private CatalogFrontierUpdateOutcome record(IndexingJob job, IndexingStatus status) {
        return catalogStatus.record(new IndexingStatusUpdate(
                job.id(),
                job.serviceId(),
                job.branchId(),
                status,
                job.targetCommitSha()));
    }
}
