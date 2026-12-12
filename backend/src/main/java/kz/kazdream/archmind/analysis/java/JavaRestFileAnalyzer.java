package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import java.util.Locale;
import java.util.function.Supplier;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import org.springframework.stereotype.Component;

/** Stable file-analyzer boundary delegating REST analysis to capability extractors. */
@Component
public final class JavaRestFileAnalyzer implements FileAnalyzer.EvidenceBased {

    static final String ANALYZER_NAME = "java-rest";
    static final String VERSION = "3.1.0";

    private final boolean selectedEnvironment;
    private final Supplier<JavaParser> parserFactory;
    private final JavaRestCapabilityExtractors extractors;

    public JavaRestFileAnalyzer() {
        this(JavaRestFileAnalyzer::newParser);
    }

    JavaRestFileAnalyzer(Supplier<JavaParser> parserFactory) {
        this(false, parserFactory);
    }

    static JavaRestFileAnalyzer forEnvironment() {
        return new JavaRestFileAnalyzer(true, JavaRestFileAnalyzer::newParser);
    }

    private JavaRestFileAnalyzer(boolean selectedEnvironment, Supplier<JavaParser> parserFactory) {
        this.selectedEnvironment = selectedEnvironment;
        this.extractors = new JavaRestCapabilityExtractors();
        this.parserFactory = parserFactory;
    }

    private static JavaParser newParser() {
        return new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
    }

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
        return file.path().toLowerCase(Locale.ROOT).endsWith(".java");
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new HttpBeanCollector();
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file, RepositoryAnalysisContext context) {
        var parsed = parserFactory.get().parse(file.content());
        if (!parsed.isSuccessful()) {
            throw new IllegalArgumentException("Cannot parse Java source for REST analysis");
        }
        return extractors.extract(file, parsed.getResult().orElseThrow(), context, selectedEnvironment);
    }
}
