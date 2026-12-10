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

    /** Folds one accepted file into the facts collected so far. */
    void add(IndexingFileInput file);

    /** Returns everything collected. Called once, after the last file. */
    RepositoryAnalysisContext build();

    /** Collector for analyzers that derive no repository-wide facts. */
    static RepositoryContextCollector none() {
        return new RepositoryContextCollector() {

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
