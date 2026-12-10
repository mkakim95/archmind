package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import java.util.Locale;
import java.util.Optional;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.springframework.stereotype.Component;

/** Stable file-analyzer boundary delegating REST analysis to capability extractors. */
@Component
public final class JavaRestFileAnalyzer implements FileAnalyzer {

    static final String ANALYZER_NAME = "java-rest";
    static final String VERSION = "2.0.0";

    private final JavaParser parser;
    private final JavaRestCapabilityExtractors extractors;

    public JavaRestFileAnalyzer() {
        this.extractors = new JavaRestCapabilityExtractors();
        this.parser = new JavaParser(new ParserConfiguration()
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
        Optional<CompilationUnit> parsed = parser.parse(file.content()).getResult();
        return parsed.map(unit -> extractors.extract(file, unit))
                .orElseGet(FileAnalysisResult::empty);
    }
}
