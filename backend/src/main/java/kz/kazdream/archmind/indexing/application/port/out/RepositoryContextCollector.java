package kz.kazdream.archmind.indexing.application.port.out;

import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/**
 * Accumulates repository-wide facts from files handed over one at a time.
 *
 * <p>A full index streams the repository instead of materializing it, so an analyzer is never
 * given the file list: the caller holds one file at a time and the collector retains only the
 * facts it derives. Files arrive in path order, and {@link #accepts(String)} is asked before a
 * file is read, so paths that no analyzer wants are never fetched from the provider.
 */
public interface RepositoryContextCollector {

    /**
     * Path-only prefilter. It may accept more than the collector ends up using, because a
     * decision that needs the file body can only be taken in {@link #add(IndexingFileInput)}.
     */
    boolean accepts(String path);

    /** Opt in only when declarations or the pinned companion pass fully cover cross-file dependencies. */
    default boolean supportsIncremental() {
        return false;
    }

    /** Whether a change at this path can affect facts owned by other files. */
    default boolean acceptsCompanion(String path) {
        return false;
    }

    /** Whether the files collected so far declare a root that can depend on another file. */
    default boolean hasSnapshotRoots() {
        return false;
    }

    /** Offers an unchanged snapshot file only to collectors that resolve cross-file dependencies. */
    default void addCompanion(IndexingFileInput file) {
        if (acceptsCompanion(file.path())) {
            add(file);
        }
    }

    /** Folds one accepted file into the facts collected so far. */
    void add(IndexingFileInput file);

    /** Returns everything collected. Called once, after the last file. */
    RepositoryAnalysisContext build();

    /** Resolve declarations after combining surviving and changed sources. Must be deterministic. */
    default RepositoryAnalysisContext resolve(RepositoryAnalysisContext declarations) {
        return declarations;
    }

    /** Collector for analyzers that derive no repository-wide facts. */
    static RepositoryContextCollector none() {
        return new RepositoryContextCollector() {

            @Override
            public boolean supportsIncremental() {
                return true;
            }

            @Override
            public boolean accepts(String path) {
                return false;
            }

            @Override
            public void add(IndexingFileInput file) {
                // No repository-wide facts to collect.
            }

            @Override
            public RepositoryAnalysisContext build() {
                return RepositoryAnalysisContext.empty();
            }
        };
    }
}
