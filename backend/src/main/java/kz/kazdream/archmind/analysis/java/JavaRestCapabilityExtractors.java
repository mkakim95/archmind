package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import java.util.List;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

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
                new RestClientCapabilityExtractor(outbound),
                new HttpInterfaceCapabilityExtractor(outbound),
                new UnsupportedHttpClientCapabilityExtractor(
                        new HttpClientExtensionRegistry()));
    }

    FileAnalysisResult extract(IndexingFileInput file, CompilationUnit unit,
                               RepositoryAnalysisContext context, boolean selectedEnvironment) {
        JavaAnalysisCollector facts = new JavaAnalysisCollector();
        var ast = JavaAstExtractionContext.create(file, unit);
        var input = new JavaRestExtractionInput(ast, new HttpBindingResolver(ast, context, selectedEnvironment));
        extractors.forEach(extractor -> extractor.extract(input, facts));
        // Local source ranges support citations. Only repository lookups participate in invalidation.
        var result = facts.result();
        var lookups = result.inputs().stream().filter(i -> !i.namespace().equals(HttpBindingResolver.LOCAL)).toList();
        return new FileAnalysisResult(result.nodes(), result.relations(), result.chunks(), lookups, result.contributions());
    }
}
