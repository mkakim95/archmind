package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.collectConfiguredFields;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.collectQualifiers;

import com.github.javaparser.ast.CompilationUnit;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;

/** Ordered capability extractors used by the stable Java event/data file analyzer. */
final class JavaEventDataCapabilityExtractors {

    private final List<JavaEventDataCapabilityExtractor> extractors = List.of(
            new ConfigurationPropertiesCapabilityExtractor(),
            new JpaCapabilityExtractor(),
            new KafkaCapabilityExtractor(),
            new NativeSqlCapabilityExtractor(),
            new JdbcCapabilityExtractor());

    FileAnalysisResult extract(
            IndexingFileInput file,
            CompilationUnit unit,
            RepositoryAnalysisContext context) {
        JavaAnalysisCollector facts = new JavaAnalysisCollector();
        JavaAstExtractionContext ast =
                JavaAstExtractionContext.create(file, unit);
        Map<String, ResolvedValue> configuredFields =
                collectConfiguredFields(ast, context);
        Map<String, String> qualifiers = collectQualifiers(ast);
        JavaEventDataExtractionInput input = new JavaEventDataExtractionInput(
                ast,
                configuredFields,
                qualifiers,
                context);
        extractors.forEach(extractor -> extractor.extract(input, facts));
        return facts.result();
    }

    void contributeContext(
            CompilationUnit unit,
            Map<String, String> prefixes,
            Map<String, DatabaseTableMapping> entities) {
        JavaEventDataContextInput input = new JavaEventDataContextInput(
                unit,
                JavaStringConstantScopes.create(unit),
                prefixes,
                entities);
        extractors.forEach(extractor -> extractor.contributeContext(input));
    }
}
