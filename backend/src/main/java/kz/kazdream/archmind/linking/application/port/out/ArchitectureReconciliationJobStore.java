package kz.kazdream.archmind.linking.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;

public interface ArchitectureReconciliationJobStore {

    Optional<ArchitectureReconciliationJob> claimNext(Instant claimedAt, Instant staleBefore);

    /** Returns false when this attempt no longer owns the running job. */
    boolean heartbeat(UUID jobId, int attemptCount, Instant heartbeatAt);

    /** Returns false when this attempt no longer owns the running job. */
    boolean markCompleted(UUID jobId, int attemptCount, Instant completedAt);

    /** Returns false when this attempt no longer owns the running job. */
    boolean markSuperseded(UUID jobId, int attemptCount, String reason, Instant completedAt);

    /** Returns false when this attempt no longer owns the running job. */
    boolean markRetryable(
            UUID jobId,
            int attemptCount,
            String error,
            Instant availableAt,
            Instant transitionedAt);

    /** Returns false when this attempt no longer owns the running job. */
    boolean markFailed(UUID jobId, int attemptCount, String error, Instant transitionedAt);

    int recoverLostRequests(Instant requestedAt);

    List<RefreshCandidate> findResolverRefreshCandidates(
            int analysisContractVersion, String resolverSetVersion);

    record RefreshCandidate(UUID serviceId, UUID indexedCommitId) {}
}
