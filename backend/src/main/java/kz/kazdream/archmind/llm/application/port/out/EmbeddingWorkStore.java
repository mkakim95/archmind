package kz.kazdream.archmind.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EmbeddingWorkStore {

    List<EmbeddingWork> claimPending(int limit, Instant claimedAt, Instant staleBefore, UUID claimToken);

    boolean markReady(UUID embeddingId, UUID claimToken, float[] vector, Instant readyAt);

    boolean releaseForRetry(UUID embeddingId, UUID claimToken, Instant availableAt, String failureCode);

    boolean markFailed(UUID embeddingId, UUID claimToken, String failureCode, Instant failedAt);

    List<UUID> findCompletableJobs(int limit);

    record EmbeddingWork(
            UUID embeddingId,
            UUID jobId,
            UUID chunkId,
            String content,
            String contentHash,
            String modelIdentifier,
            String modelVersion,
            int dimensions,
            String distanceMetric,
            int attemptCount) {}
}

