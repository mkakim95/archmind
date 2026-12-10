package kz.kazdream.archmind.indexing.domain;

public enum IndexingJobStatus {
    ACCEPTED,
    RUNNING,
    EMBEDDING_PENDING,
    COMPLETED,
    RETRYABLE,
    FAILED,
    SUPERSEDED,
    CANCELLED;

    public boolean canTransitionTo(IndexingJobStatus next) {
        return switch (this) {
            case ACCEPTED, RETRYABLE -> next == RUNNING || next == SUPERSEDED || next == CANCELLED;
            case RUNNING -> next == EMBEDDING_PENDING || next == RETRYABLE || next == FAILED
                    || next == CANCELLED;
            case EMBEDDING_PENDING -> next == COMPLETED || next == RETRYABLE || next == FAILED;
            case COMPLETED, FAILED, SUPERSEDED, CANCELLED -> false;
        };
    }

    /** Whether the job still has work ahead of it, so its progress is worth reading live. */
    public boolean isActive() {
        return this == ACCEPTED || this == RUNNING || this == EMBEDDING_PENDING || this == RETRYABLE;
    }
}
