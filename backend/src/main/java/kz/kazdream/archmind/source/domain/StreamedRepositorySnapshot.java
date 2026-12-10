package kz.kazdream.archmind.source.domain;

import java.util.List;
import java.util.Objects;

/**
 * Snapshot that validates the enumerated tree once and defers every file read to the provider.
 * Only the path list is held; file bodies live no longer than the caller keeps them.
 */
final class StreamedRepositorySnapshot implements SourceRepositorySnapshot {

    private final SourceCommit targetCommit;
    private final List<String> paths;
    private final ContentReader contents;

    StreamedRepositorySnapshot(SourceCommit targetCommit, List<String> paths, ContentReader contents) {
        this.targetCommit = Objects.requireNonNull(targetCommit, "targetCommit");
        this.contents = Objects.requireNonNull(contents, "contents");
        this.paths = paths.stream()
                .map(path -> SourceValues.repositoryPath(path, "path"))
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    public SourceCommit targetCommit() {
        return targetCommit;
    }

    @Override
    public List<String> paths() {
        return paths;
    }

    @Override
    public String content(String path) {
        String content = contents.read(SourceValues.repositoryPath(path, "path"));
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        return content;
    }
}
