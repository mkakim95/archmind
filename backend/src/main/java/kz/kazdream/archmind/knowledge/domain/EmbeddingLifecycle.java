package kz.kazdream.archmind.knowledge.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EmbeddingLifecycle(
        UUID id,
        UUID chunkId,
        String modelIdentifier,
        EmbeddingStatus status,
        String sourceContentHash,
        int attemptCount,
        Instant requestedAt,
        Instant readyAt,
        Instant failedAt,
        Instant deletedAt,
        String lastError,
        Instant createdAt,
        Instant updatedAt) {

    public EmbeddingLifecycle {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(chunkId, "chunkId");
        modelIdentifier = DomainValidation.requiredText(modelIdentifier, "modelIdentifier");
        Objects.requireNonNull(status, "status");
        sourceContentHash = DomainValidation.sha256(sourceContentHash, "sourceContentHash");
        if (attemptCount < 0) {
            throw new IllegalArgumentException("attemptCount must not be negative");
        }
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (status == EmbeddingStatus.READY && readyAt == null) {
            throw new IllegalArgumentException("READY embeddings require readyAt");
        }
        if (status == EmbeddingStatus.FAILED
                && (failedAt == null || lastError == null || lastError.isBlank())) {
            throw new IllegalArgumentException("FAILED embeddings require failedAt and lastError");
        }
        if (status == EmbeddingStatus.DELETED && deletedAt == null) {
            throw new IllegalArgumentException("DELETED embeddings require deletedAt");
        }
    }
}
