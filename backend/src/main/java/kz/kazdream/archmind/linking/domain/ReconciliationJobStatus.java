package kz.kazdream.archmind.linking.domain;

public enum ReconciliationJobStatus {
    PENDING,
    RUNNING,
    RETRY,
    COMPLETED,
    SUPERSEDED,
    FAILED
}
