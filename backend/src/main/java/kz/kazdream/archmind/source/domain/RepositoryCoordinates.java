package kz.kazdream.archmind.source.domain;

import java.util.Objects;

/**
 * Provider-qualified identity of one remote repository. The numeric project id
 * is the provider's own identifier and may be unresolved while a repository is
 * being registered from its URL alone.
 */
public record RepositoryCoordinates(SourceProvider provider, long projectId, String repositoryUrl) {

    public RepositoryCoordinates {
        Objects.requireNonNull(provider, "provider must not be null");
        if (projectId < 0) {
            throw new IllegalArgumentException("projectId must not be negative");
        }
        repositoryUrl = SourceValues.required(repositoryUrl, "repositoryUrl");
    }

    public static RepositoryCoordinates unresolved(SourceProvider provider, String repositoryUrl) {
        return new RepositoryCoordinates(provider, 0L, repositoryUrl);
    }

    public boolean resolved() {
        return projectId > 0;
    }

    public long requireProjectId() {
        if (!resolved()) {
            throw new IllegalStateException("repository project id is not resolved yet");
        }
        return projectId;
    }
}
