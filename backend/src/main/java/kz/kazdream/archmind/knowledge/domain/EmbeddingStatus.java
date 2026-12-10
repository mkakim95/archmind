package kz.kazdream.archmind.knowledge.domain;

/**
 * Provider-neutral embedding lifecycle. The vector value and its dimension are
 * intentionally not part of the step-1 model.
 */
public enum EmbeddingStatus {
    PENDING,
    READY,
    FAILED,
    DELETED;

    public boolean canTransitionTo(EmbeddingStatus next) {
        if (this == next) {
            return true;
        }
        return switch (this) {
            case PENDING -> next == READY || next == FAILED || next == DELETED;
            case READY -> next == PENDING || next == DELETED;
            case FAILED -> next == PENDING || next == DELETED;
            case DELETED -> false;
        };
    }
}
