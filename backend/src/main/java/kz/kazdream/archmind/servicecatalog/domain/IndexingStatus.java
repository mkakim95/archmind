package kz.kazdream.archmind.servicecatalog.domain;

public enum IndexingStatus {
    NOT_INDEXED,
    PENDING,
    RUNNING,
    EMBEDDING_PENDING,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
