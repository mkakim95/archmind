package kz.kazdream.archmind.indexing.application.port.out;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

public interface IndexingAnalysisContextStore {

    RepositoryAnalysisContext loadAnalysisContext(UUID repositoryId, Set<String> excludedPaths);

    boolean deploymentOnly(UUID repositoryId);

    boolean requiresReconstruction(UUID repositoryId, String signature);

    Set<String> dependents(UUID repositoryId, Set<String> affectedPaths, RepositoryAnalysisContext merged);

    void replace(UUID indexedFileId, UUID repositoryId, FileAnalysisResult analysis, String signature);

    /** Run after all files are live within the publication transaction. */
    void linkOrigins(UUID repositoryId, Instant at);
}
