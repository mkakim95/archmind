package kz.kazdream.archmind.source.domain;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** A metadata-only comparison with deferred, commit-pinned reads for accepted paths. */
public record SourceChangeSet(
        SourceChangeEvent event,
        SourceCommit targetCommit,
        List<SourceFileChange> changes,
        boolean complete,
        SourceRepositorySnapshot.ContentReader contents) {

    public SourceChangeSet {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(targetCommit, "targetCommit must not be null");
        changes = List.copyOf(changes);
        Objects.requireNonNull(contents, "contents must not be null");
        if (!event.afterSha().equals(targetCommit.sha())) {
            throw new IllegalArgumentException("target commit must match the event after SHA");
        }
    }

    public SourceChangeSet(SourceChangeEvent event, SourceCommit targetCommit, List<SourceChangedFileContent> files) {
        this(event, targetCommit, files.stream().map(SourceChangedFileContent::change).toList(), true,
                files.stream().filter(file -> file.change().requiresTargetContent())
                        .collect(Collectors.toMap(file -> file.change().newPath(), SourceChangedFileContent::content))
                        ::get);
    }

    public String content(String path) {
        if (!complete) {
            throw new IllegalStateException("An incomplete comparison requires a snapshot");
        }
        return Objects.requireNonNull(contents.read(SourceValues.repositoryPath(path, "path")),
                "target content must not be null");
    }
}
