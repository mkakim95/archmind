package kz.kazdream.archmind.linking.domain;

import java.util.UUID;

public record ArchitectureReconciliationJob(
        UUID id,
        UUID serviceId,
        UUID indexedCommitId,
        long generation,
        ReconciliationJobStatus status,
        int attemptCount) {

    public ArchitectureReconciliationJob {
        if (id == null || serviceId == null || indexedCommitId == null || status == null
                || generation < 1 || attemptCount < 0) {
            throw new IllegalArgumentException("architecture reconciliation job is invalid");
        }
    }
}
