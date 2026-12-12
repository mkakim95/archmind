package kz.kazdream.archmind.indexing.domain;

public enum IndexingJobStatus {
    ACCEPTED,
    RUNNING,
    COMPLETED,
    RETRYABLE,
    FAILED,
    SUPERSEDED,
    CANCELLED;

    public boolean canTransitionTo(IndexingJobStatus next) {
        return switch (this) {
            case ACCEPTED, RETRYABLE -> next == RUNNING || next == SUPERSEDED || next == CANCELLED;
            case RUNNING -> next == COMPLETED || next == RETRYABLE || next == FAILED
                    || next == CANCELLED || next == SUPERSEDED;
            case COMPLETED, FAILED, SUPERSEDED, CANCELLED -> false;
        };
    }

    /** Whether the job still has work ahead of it, so its progress is worth reading live. */
    public boolean isActive() {
        return this == ACCEPTED || this == RUNNING || this == RETRYABLE;
    }
}
