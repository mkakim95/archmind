package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.collectStaticStrings;

import com.github.javaparser.ast.CompilationUnit;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Ordered capability extractors used by the stable Java REST file analyzer. */
final class JavaRestCapabilityExtractors {

    private final List<JavaRestCapabilityExtractor> extractors;

    JavaRestCapabilityExtractors() {
        JavaRestOutboundFactEmitter outbound = new JavaRestOutboundFactEmitter();
        this.extractors = List.of(
                new SpringMvcCapabilityExtractor(),
                new OpenFeignCapabilityExtractor(outbound),
                new RestTemplateCapabilityExtractor(outbound),
                new WebClientCapabilityExtractor(outbound),
                new UnsupportedHttpClientCapabilityExtractor(
                        new HttpClientExtensionRegistry()));
    }

    FileAnalysisResult extract(IndexingFileInput file, CompilationUnit unit) {
        JavaAnalysisCollector facts = new JavaAnalysisCollector();
        Map<String, String> constants = collectStaticStrings(unit);
        JavaRestExtractionInput input = new JavaRestExtractionInput(
                JavaAstExtractionContext.create(file, unit),
                constants);
        extractors.forEach(extractor -> extractor.extract(input, facts));
        return facts.result();
    }
}
