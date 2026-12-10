package kz.kazdream.archmind.source.domain;

import java.util.List;
import java.util.Objects;

public record SourceChangeSet(
        SourceChangeEvent event,
        SourceCommit targetCommit,
        List<SourceChangedFileContent> files) {

    public SourceChangeSet {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(targetCommit, "targetCommit must not be null");
        files = List.copyOf(files);
        if (!event.afterSha().equals(targetCommit.sha())) {
            throw new IllegalArgumentException("target commit must match the event after SHA");
        }
    }
}
