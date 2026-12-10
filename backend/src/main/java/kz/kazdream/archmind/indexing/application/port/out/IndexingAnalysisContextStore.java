package kz.kazdream.archmind.indexing.application.port.out;

import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

public interface IndexingAnalysisContextStore {

    RepositoryAnalysisContext loadAnalysisContext(UUID repositoryId, Set<String> excludedPaths);
}
