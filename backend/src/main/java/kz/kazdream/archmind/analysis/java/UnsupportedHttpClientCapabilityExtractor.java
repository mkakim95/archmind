package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.linkedAttributes;

import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.knowledge.domain.NodeType;

/** Reports recognized HTTP clients that do not yet have a supported extractor. */
final class UnsupportedHttpClientCapabilityExtractor
        implements JavaRestCapabilityExtractor {

    private final HttpClientExtensionRegistry clientRegistry;

    UnsupportedHttpClientCapabilityExtractor(
            HttpClientExtensionRegistry clientRegistry) {
        this.clientRegistry = clientRegistry;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        analyzeUnsupportedClients(input.ast(), facts);
    }

    static void unsupported(JavaRestExtractionInput input, JavaAnalysisCollector facts, Node site,
                            String extension, String reason) {
        var ast = input.ast();
        String key = "unsupported-http-client:" + AnalyzerPipeline.sha256(
                ast.file().path() + ":" + extension + ":" + site.getRange() + ":" + reason);
        facts.addNode(new AnalyzedNode(NodeType.CODE_SYMBOL, key, extension,
                AnalysisJson.object(linkedAttributes(
                        "kind", "UNSUPPORTED_HTTP_CLIENT",
                        "analysisStatus", "UNSUPPORTED",
                        "clientExtension", extension,
                        "unresolvedReason", reason)),
                evidence(ast.file(), ast.line(site, true), ast.line(site, false), 1.0, key)));
    }

    private void analyzeUnsupportedClients(
            JavaAstExtractionContext ast,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        for (ImportDeclaration importDeclaration : ast.unit().getImports()) {
            if (importDeclaration.isStatic()) {
                continue;
            }
            String importedType = importDeclaration.getNameAsString()
                    + (importDeclaration.isAsterisk() ? "." : "");
            clientRegistry.find(importedType)
                    .filter(extension -> !extension.supported())
                    .ifPresent(extension -> {
                        int line = ast.line(importDeclaration, true);
                        AnalyzedEvidence evidence = evidence(
                                file,
                                line,
                                ast.line(importDeclaration, false),
                                1.0,
                                "unsupported-client:" + importedType);
                        facts.addNode(new AnalyzedNode(
                                NodeType.CODE_SYMBOL,
                                "unsupported-http-client:"
                                        + AnalyzerPipeline.sha256(
                                        importedType + ":" + file.path()),
                                RestAnalysisSupport.displayName(importedType),
                                AnalysisJson.object(linkedAttributes(
                                        "kind", "UNSUPPORTED_HTTP_CLIENT",
                                        "analysisStatus", "UNSUPPORTED",
                                        "clientExtension", extension.id(),
                                        "importedType", importedType)),
                                evidence));
                    });
        }
    }
}
