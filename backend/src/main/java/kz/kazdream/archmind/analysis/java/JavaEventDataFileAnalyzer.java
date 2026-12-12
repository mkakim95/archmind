package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Stable file-analyzer boundary delegating event/data analysis to capability extractors. */
@Component
public final class JavaEventDataFileAnalyzer implements FileAnalyzer.EvidenceBased {

    static final String ANALYZER_NAME = "java-event-data";
    static final String VERSION = "2.0.0";

    static final String PREFIX = "spring-configuration-binding";
    static final String ENTITY = "java-entity-table";
    static final ObjectMapper JSON = new ObjectMapper();
    private final JavaEventDataCapabilityExtractors extractors =
            new JavaEventDataCapabilityExtractors();

    @Override
    public String name() {
        return ANALYZER_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        return isJavaSource(file.path());
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    @Override
    public FileAnalysisResult analyze(
            IndexingFileInput file,
            RepositoryAnalysisContext context) {
        return extractors.extract(file, parse(file), context);
    }

    private static CompilationUnit parse(IndexingFileInput file) {
        var parsed = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE)).parse(file.content());
        if (!parsed.isSuccessful()) {
            throw new IllegalArgumentException("Cannot parse Java source for repository context");
        }
        return parsed.getResult().orElseThrow();
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new RepositoryContextCollector() {

            private final List<AnalysisContribution> declarations = new ArrayList<>();

            @Override
            public boolean supportsIncremental() {
                return true;
            }

            @Override
            public boolean accepts(String path) {
                return isJavaSource(path);
            }

            @Override
            public void add(IndexingFileInput file) {
                extractors.contributeContext(parse(file), file, declarations);
            }

            @Override
            public RepositoryAnalysisContext build() {
                return RepositoryAnalysisContext.declarations(declarations);
            }

            @Override
            public RepositoryAnalysisContext resolve(RepositoryAnalysisContext context) {
                Map<AnalysisInput.Key, AnalysisInput> bindings = new LinkedHashMap<>(context.bindings());
                var prefixes = ContextDeclarations.unique(context, PREFIX, bindings);
                Map<String, DatabaseTableMapping> entities = new LinkedHashMap<>();
                ContextDeclarations.unique(context, ENTITY, bindings).forEach((name, json) ->
                        entities.put(name, JSON.readValue(json, DatabaseTableMapping.class)));
                return new RepositoryAnalysisContext(context.configurationProperties(), prefixes, entities,
                        context.snapshotNodesByFile(), context.contributionsByPath(), bindings);
            }
        };
    }

    private static boolean isJavaSource(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".java");
    }
}
