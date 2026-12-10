package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import org.springframework.stereotype.Component;

/** Stable file-analyzer boundary delegating event/data analysis to capability extractors. */
@Component
public final class JavaEventDataFileAnalyzer implements FileAnalyzer {

    static final String ANALYZER_NAME = "java-event-data";
    static final String VERSION = "2.0.0";

    private final JavaParser parser = new JavaParser(new ParserConfiguration()
            .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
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
        Optional<CompilationUnit> parsed = parser.parse(file.content()).getResult();
        return parsed.map(unit -> extractors.extract(file, unit, context))
                .orElseGet(FileAnalysisResult::empty);
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new RepositoryContextCollector() {

            private final Map<String, String> prefixes = new LinkedHashMap<>();
            private final Map<String, DatabaseTableMapping> entities = new LinkedHashMap<>();

            @Override
            public boolean accepts(String path) {
                return isJavaSource(path);
            }

            @Override
            public void add(IndexingFileInput file) {
                parser.parse(file.content()).getResult()
                        .ifPresent(unit -> extractors.contributeContext(unit, prefixes, entities));
            }

            @Override
            public RepositoryAnalysisContext build() {
                return new RepositoryAnalysisContext(Map.of(), prefixes, entities);
            }
        };
    }

    private static boolean isJavaSource(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".java");
    }
}
