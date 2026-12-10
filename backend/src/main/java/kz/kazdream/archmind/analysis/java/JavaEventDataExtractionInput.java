package kz.kazdream.archmind.analysis.java;

import java.util.Map;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

record JavaEventDataExtractionInput(
        JavaAstExtractionContext ast,
        Map<String, ResolvedValue> configuredFields,
        Map<String, String> qualifiers,
        RepositoryAnalysisContext repositoryContext) {

    JavaEventDataExtractionInput {
        configuredFields = Map.copyOf(configuredFields);
        qualifiers = Map.copyOf(qualifiers);
    }
}
