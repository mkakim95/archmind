package kz.kazdream.archmind.source.domain;

import java.time.Instant;
import java.util.Objects;

public record SourceCommit(String sha, Instant authoredAt, Instant committedAt) {

    public SourceCommit {
        sha = SourceValues.commitSha(sha, false, "sha");
        Objects.requireNonNull(committedAt, "committedAt must not be null");
    }
}
