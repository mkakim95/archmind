package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcIndexingJobRepository implements IndexingJobRepository {

    /**
     * How many unfinished jobs one live-status read may return. A catalog has far fewer runs in
     * flight than this, and the cap keeps a stuck queue from turning a polled endpoint into a
     * full table read.
     */
    private static final int ACTIVE_JOB_LIMIT = 200;

    private final JdbcIndexingJobAcceptance acceptance;
    private final JdbcIndexingJobLeasing leasing;
    private final JdbcIndexingJobLifecycleStore lifecycle;
    private final JdbcIndexingJobReader jobs;

    public JdbcIndexingJobRepository(JdbcClient jdbc) {
        this.jobs = new JdbcIndexingJobReader(jdbc);
        JdbcIndexingCatalogReconciler catalog = new JdbcIndexingCatalogReconciler(jdbc);
        JdbcIndexingJobSupersession supersession =
                new JdbcIndexingJobSupersession(jdbc, catalog);
        this.acceptance = new JdbcIndexingJobAcceptance(jdbc, jobs, supersession);
        this.leasing = new JdbcIndexingJobLeasing(jdbc, jobs, supersession);
        this.lifecycle = new JdbcIndexingJobLifecycleStore(
                jdbc, new JdbcIndexingBranchFrontier(jdbc));
    }

    @Override
    public BranchPosition observeBranch(UUID serviceId, String eventTarget) {
        return jobs.observeBranch(serviceId, eventTarget);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean lockIfCurrent(UUID serviceId, BranchPosition observed) {
        return jobs.lockIfCurrent(serviceId, observed);
    }

    @Override
    @Transactional
    public Acceptance accept(IndexingJobRequest request, Instant acceptedAt) {
        return acceptance.accept(request, acceptedAt);
    }

    @Override
    @Transactional
    public Optional<IndexingJob> claimNext(Instant claimedAt, Instant staleBefore) {
        return leasing.claimNext(claimedAt, staleBefore);
    }

    @Override
    public void updateCommitMetadata(UUID jobId, UUID claimToken, Instant authoredAt, Instant committedAt) {
        lifecycle.updateCommitMetadata(jobId, claimToken, authoredAt, committedAt);
    }

    @Override
    public boolean heartbeat(UUID jobId, UUID claimToken, IndexingProgress progress, Instant heartbeatAt) {
        return lifecycle.heartbeat(jobId, claimToken, progress, heartbeatAt);
    }

    @Override
    @Transactional
    public void markRetryable(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            Instant availableAt,
            IndexingFailure failure,
            Instant transitionedAt) {
        lifecycle.markRetryable(jobId, claimToken, progress, availableAt, failure, transitionedAt);
    }

    @Override
    @Transactional
    public void markFailed(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            IndexingFailure failure,
            Instant transitionedAt) {
        lifecycle.markFailed(jobId, claimToken, progress, failure, transitionedAt);
    }

    @Override
    @Transactional
    public void markCompleted(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt) {
        lifecycle.markCompleted(jobId, claimToken, progress, transitionedAt);
    }

    @Override
    @Transactional
    public void markCancelled(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt) {
        lifecycle.markCancelled(jobId, claimToken, progress, transitionedAt);
    }

    @Override
    @Transactional
    public IndexingCancellation requestCancellation(UUID jobId, Instant requestedAt) {
        return lifecycle.requestCancellation(jobId, requestedAt);
    }

    @Override
    public boolean isLatestJob(UUID jobId) {
        return jobs.isLatestJob(jobId);
    }

    @Override
    public Optional<IndexingJob> findById(UUID jobId) {
        return jobs.findById(jobId);
    }

    @Override
    public List<IndexingJob> findRecent(UUID serviceId, int limit) {
        return jobs.findRecent(serviceId, limit);
    }

    @Override
    public List<IndexingJob> findActive() {
        return jobs.findActive(ACTIVE_JOB_LIMIT);
    }
}
