package kz.kazdream.archmind.indexing.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;

public interface IndexingJobRepository {

    /** Capture publication and queued work before a provider head lookup. */
    record BranchPosition(UUID branchId, String head, String pending, long generation,
                          String eventTarget, boolean knownTarget) {
        public String tip() {
            return pending == null ? head : pending;
        }
    }

    BranchPosition observeBranch(UUID serviceId, String eventTarget);

    boolean lockIfCurrent(UUID serviceId, BranchPosition observed);

    Acceptance accept(IndexingJobRequest request, Instant acceptedAt);

    Optional<IndexingJob> claimNext(Instant claimedAt, Instant staleBefore);

    void updateCommitMetadata(UUID jobId, UUID claimToken, Instant authoredAt, Instant committedAt);

    /**
     * Publishes progress and reports back whether the run has been asked to stop.
     *
     * <p>The answer rides on the heartbeat rather than a poll of its own: a run already writes one
     * per throttling window, and nothing else in the loop is allowed to cost a query per file.
     *
     * @return whether an operator asked this job to stop
     */
    boolean heartbeat(UUID jobId, UUID claimToken, IndexingProgress progress, Instant heartbeatAt);

    void markRetryable(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            Instant availableAt,
            IndexingFailure failure,
            Instant transitionedAt);

    void markFailed(
            UUID jobId, UUID claimToken, IndexingProgress progress, IndexingFailure failure, Instant transitionedAt);

    void markCompleted(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt);

    void markCancelled(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt);

    /** Stops a queued job outright, or asks a running one to stop at its next file boundary. */
    IndexingCancellation requestCancellation(UUID jobId, Instant requestedAt);

    boolean isLatestJob(UUID jobId);

    Optional<IndexingJob> findById(UUID jobId);

    List<IndexingJob> findRecent(UUID serviceId, int limit);

    /** Every job across the catalog that has not reached a terminal status, newest first. */
    List<IndexingJob> findActive();

    record Acceptance(IndexingJob job, boolean scheduled) {}
}
