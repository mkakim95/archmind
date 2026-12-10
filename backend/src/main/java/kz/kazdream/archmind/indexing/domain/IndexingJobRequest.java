package kz.kazdream.archmind.indexing.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.source.domain.SourceProvider;

public record IndexingJobRequest(
        UUID serviceId,
        SourceProvider provider,
        long projectId,
        String branch,
        String beforeCommitSha,
        String targetCommitSha,
        IndexingJobType type,
        IndexingTrigger trigger,
        Instant authoredAt,
        Instant committedAt) {

    public IndexingJobRequest {
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(provider, "provider");
        if (projectId <= 0) {
            throw new IllegalArgumentException("projectId must be positive");
        }
        if (branch == null || branch.isBlank()) {
            throw new IllegalArgumentException("branch must not be blank");
        }
        if (targetCommitSha == null || !targetCommitSha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException("targetCommitSha must be a lowercase Git SHA");
        }
        if (beforeCommitSha != null && !beforeCommitSha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException("beforeCommitSha must be a lowercase Git SHA");
        }
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(trigger, "trigger");
    }

    /**
     * For a manual full reindex, the predecessor is the branch frontier observed
     * before the remote HEAD lookup. It fences a delayed request from newer work.
     */
    public String expectedBranchHeadSha() {
        return type == IndexingJobType.FULL && trigger == IndexingTrigger.MANUAL
                ? beforeCommitSha
                : null;
    }
}
