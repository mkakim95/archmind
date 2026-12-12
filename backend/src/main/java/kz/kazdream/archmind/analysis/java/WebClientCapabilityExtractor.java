package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientChain;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientRequestType;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientResponseType;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.analysis.java.JavaWebClientSupport.WebClientChain;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Extracts outbound WebClient call capabilities. */
final class WebClientCapabilityExtractor implements JavaRestCapabilityExtractor {

    private final JavaRestOutboundFactEmitter outbound;

    WebClientCapabilityExtractor(JavaRestOutboundFactEmitter outbound) {
        this.outbound = outbound;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        var ast = input.ast();
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        for (MethodCallExpr uriCall : unit.findAll(MethodCallExpr.class)) {
            if (!uriCall.getNameAsString().equals("uri")
                    || uriCall.getScope().isEmpty()) {
                continue;
            }
            Optional<WebClientChain> chain =
                    webClientChain(uriCall.getScope().get());
            if (chain.isEmpty() || chain.get().verbCall().getScope().isEmpty()) {
                continue;
            }
            var receiver = input.bindings().receiver(
                    chain.get().verbCall().getScope().get(), HttpBindingResolver.WEB_CLIENT);
            if (receiver.isEmpty()) {
                continue;
            }
            String uri = uriCall.getArguments().isEmpty() || uriCall.getArguments().stream().anyMatch(e -> e.isLambdaExpr())
                    ? null : input.bindings().value(uriCall.getArgument(0));
            var binding = receiver.get().resolve(uri);
            MethodDeclaration owner =
                    ast.ancestor(
                            uriCall,
                            MethodDeclaration.class).orElse(null);
            ClassOrInterfaceDeclaration type =
                    ast.ancestor(
                            uriCall,
                            ClassOrInterfaceDeclaration.class)
                            .orElse(null);
            String ownerName = owner == null || type == null
                    ? file.path() + "#<initializer>"
                    : qualifiedMethodName(unit, type, owner);
            // Preserve established literal identities. Configured and dynamic calls are anchored
            // to the source site so deployment changes cannot rename the observation.
            String identity = binding.resolved() && binding.targetProperty() == null
                    ? binding.target() : uriCall.getRange().toString();
            String callKey = "http-call:" + AnalyzerPipeline.sha256(
                    file.path() + ":" + ast.line(uriCall, true)
                            + ":WEBCLIENT:" + chain.get().httpMethod()
                            + ":" + identity);
            outbound.add(
                    file,
                    facts,
                    new JavaRestOutboundObservation(
                            callKey,
                            ownerName + ":" + ast.line(uriCall, true),
                            "WEBCLIENT",
                            chain.get().httpMethod(),
                            binding.path(),
                            binding.target(),
                            binding.identity(),
                            webClientRequestType(uriCall, variableTypes),
                            webClientResponseType(uriCall),
                            webClientResponseType(uriCall),
                            ast.line(chain.get().verbCall(), true),
                            ast.line(uriCall, false),
                            binding.resolved(),
                            false,
                            binding.inputs(),
                            binding.targetProperty(),
                            binding.targetPath()));
        }
    }
}
