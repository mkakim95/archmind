package kz.kazdream.archmind.indexing.infrastructure.web;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJob;

public record IndexingJobView(
        UUID id,
        UUID serviceId,
        String branch,
        String targetCommit,
        String type,
        String trigger,
        String status,
        int attemptCount,
        int totalFiles,
        int processedFiles,
        int skippedFiles,
        int deletedFiles,
        int failedFiles,
        int excludedFiles,
        int contextTotalFiles,
        int contextReadFiles,
        Instant acceptedAt,
        Instant startedAt,
        Instant finishedAt,
        Instant claimAt,
        Instant heartbeatAt,
        Instant availableAt,
        Long durationMillis,
        /** True while a stop has been asked for but the run has not reached its next file yet. */
        boolean cancellationRequested,
        String failureSummary,
        String failureDetail) {

    static IndexingJobView from(IndexingJob job) {
        return new IndexingJobView(
                job.id(),
                job.serviceId(),
                job.branch(),
                job.targetCommitSha(),
                job.type().name(),
                job.trigger().name(),
                job.status().name(),
                job.attemptCount(),
                job.totalFiles(),
                job.processedFiles(),
                job.skippedFiles(),
                job.deletedFiles(),
                job.failedFiles(),
                job.excludedFiles(),
                job.contextTotalFiles(),
                job.contextReadFiles(),
                job.createdAt(),
                job.startedAt(),
                job.finishedAt(),
                job.claimAt(),
                job.heartbeatAt(),
                job.availableAt(),
                durationMillis(job),
                job.cancelRequestedAt() != null && job.status().isActive(),
                job.failureSummary(),
                job.failureDetail());
    }

    private static Long durationMillis(IndexingJob job) {
        if (job.startedAt() == null || job.finishedAt() == null) {
            return null;
        }
        return Duration.between(job.startedAt(), job.finishedAt()).toMillis();
    }
}
