package kz.kazdream.archmind.indexing.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceProvider;

public record IndexingJob(
        UUID id,
        UUID indexedCommitId,
        UUID serviceId,
        UUID repositoryId,
        UUID branchId,
        SourceProvider provider,
        long projectId,
        String repositoryUrl,
        String branch,
        String targetCommitSha,
        String beforeCommitSha,
        String idempotencyKey,
        IndexingJobType type,
        IndexingTrigger trigger,
        IndexingJobStatus status,
        int attemptCount,
        int totalFiles,
        int processedFiles,
        int skippedFiles,
        int deletedFiles,
        int failedFiles,
        int excludedFiles,
        int contextTotalFiles,
        int contextReadFiles,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Instant claimAt,
        Instant heartbeatAt,
        Instant availableAt,
        /** When an operator asked this run to stop, or {@code null} while nobody has. */
        Instant cancelRequestedAt,
        String failureSummary,
        String failureDetail,
        UUID claimToken) {

    public IndexingJob {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(indexedCommitId, "indexedCommitId");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(repositoryId, "repositoryId");
        Objects.requireNonNull(branchId, "branchId");
        Objects.requireNonNull(provider, "provider");
        if (projectId <= 0) {
            throw new IllegalArgumentException("projectId must be positive");
        }
        requireText(repositoryUrl, "repositoryUrl");
        requireText(branch, "branch");
        requireSha(targetCommitSha, "targetCommitSha");
        if (beforeCommitSha != null) {
            requireSha(beforeCommitSha, "beforeCommitSha");
        }
        requireText(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(availableAt, "availableAt");
        if (attemptCount < 0 || totalFiles < 0 || processedFiles < 0 || skippedFiles < 0
                || deletedFiles < 0 || failedFiles < 0 || excludedFiles < 0
                || contextTotalFiles < 0 || contextReadFiles < 0) {
            throw new IllegalArgumentException("job counts must not be negative");
        }
    }

    public static final String LEGACY_REINDEX_REQUIRED = "LEGACY_REINDEX_REQUIRED";

    public boolean requiresFullRefresh() {
        return type == IndexingJobType.FULL && LEGACY_REINDEX_REQUIRED.equals(failureSummary);
    }

    /** Provider-qualified identity of the repository this job reads from. */
    public RepositoryCoordinates repository() {
        return new RepositoryCoordinates(provider, projectId, repositoryUrl);
    }

    public static String idempotencyKey(UUID repositoryId, UUID branchId, String targetCommitSha) {
        Objects.requireNonNull(repositoryId, "repositoryId");
        Objects.requireNonNull(branchId, "branchId");
        requireSha(targetCommitSha, "targetCommitSha");
        return repositoryId + ":" + branchId + ":" + targetCommitSha;
    }

    private static void requireSha(String value, String field) {
        if (value == null || !value.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException(field + " must be a lowercase Git SHA");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
