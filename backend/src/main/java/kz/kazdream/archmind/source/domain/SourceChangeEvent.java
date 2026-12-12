package kz.kazdream.archmind.source.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record SourceChangeEvent(
        UUID serviceId,
        RepositoryCoordinates repository,
        String branch,
        String beforeSha,
        String afterSha,
        String stableIdentity,
        SourceDeliveryContext delivery,
        Instant receivedAt,
        boolean forced) {

    public SourceChangeEvent(UUID serviceId, RepositoryCoordinates repository, String branch,
            String beforeSha, String afterSha, String stableIdentity, SourceDeliveryContext delivery, Instant receivedAt) {
        this(serviceId, repository, branch, beforeSha, afterSha, stableIdentity, delivery, receivedAt, false);
    }

    public SourceChangeEvent {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        Objects.requireNonNull(repository, "repository must not be null");
        if (!repository.resolved()) {
            throw new IllegalArgumentException("projectId must be greater than zero");
        }
        branch = SourceValues.branch(branch);
        beforeSha = SourceValues.commitSha(beforeSha, true, "beforeSha");
        afterSha = SourceValues.commitSha(afterSha, false, "afterSha");
        stableIdentity = SourceValues.required(stableIdentity, "stableIdentity");
        Objects.requireNonNull(delivery, "delivery must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
    }

    public SourceProvider provider() {
        return repository.provider();
    }

    public long projectId() {
        return repository.projectId();
    }

    public String repositoryUrl() {
        return repository.repositoryUrl();
    }

    public static String identity(RepositoryCoordinates repository, String branch, String afterSha) {
        Objects.requireNonNull(repository, "repository must not be null");
        return repository.provider().identifier() + ":" + repository.requireProjectId() + ":"
                + SourceValues.branch(branch) + ":"
                + SourceValues.commitSha(afterSha, false, "afterSha");
    }
}
