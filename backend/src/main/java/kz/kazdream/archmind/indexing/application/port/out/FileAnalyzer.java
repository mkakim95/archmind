package kz.kazdream.archmind.indexing.application.port.out;

import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/**
 * Extension contract for source analyzers. REST, messaging, and persistence
 * analyzers can be added without changing indexing orchestration.
 */
public interface FileAnalyzer {

    String name();

    String version();

    /** False for analyzers which exclusively produce chunks or other non-architecture output. */
    default boolean contributesArchitectureFacts() {
        return true;
    }

    boolean supports(IndexingFileInput file);

    /** A declaration may use evidence from other files in the prepared repository context. */
    default boolean supports(IndexingFileInput file, RepositoryAnalysisContext context) {
        return supports(file);
    }

    FileAnalysisResult analyze(IndexingFileInput file);

    default FileAnalysisResult analyze(
            IndexingFileInput file,
            RepositoryAnalysisContext context) {
        return analyze(file);
    }

    /**
     * Opens a collector for the repository-wide facts this analyzer needs. One collector serves
     * one indexing pass and is fed file by file, so an analyzer must not expect to see the whole
     * repository at once.
     */
    default RepositoryContextCollector contextCollector() {
        return RepositoryContextCollector.none();
    }
}
