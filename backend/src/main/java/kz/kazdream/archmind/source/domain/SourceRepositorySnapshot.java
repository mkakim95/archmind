package kz.kazdream.archmind.source.domain;

import java.util.List;

/**
 * Commit-pinned view of a repository tree whose file contents are read one at a time.
 *
 * <p>A snapshot enumerates a whole repository, so it must never be materialized: the text of a
 * large repository is far bigger than the heap an ArchMind instance runs with. Callers therefore
 * iterate {@link #paths()} and read the file they are about to process, keeping one file on the
 * heap at a time.
 */
public interface SourceRepositorySnapshot {

    SourceCommit targetCommit();

    /** Every file path of the pinned commit, ordered by path so passes are reproducible. */
    List<String> paths();

    /** Reads one file of the pinned commit. */
    String content(String path);

    /**
     * Builds a snapshot over an already enumerated tree. Paths are validated and ordered once;
     * {@code contents} is called on every {@link #content(String)} and is expected to fetch a
     * single file from the provider.
     */
    static SourceRepositorySnapshot streamed(
            SourceCommit targetCommit, List<String> paths, ContentReader contents) {
        return new StreamedRepositorySnapshot(targetCommit, paths, contents);
    }

    /** Reads the body of one commit-pinned file. */
    @FunctionalInterface
    interface ContentReader {

        String read(String path);
    }
}
