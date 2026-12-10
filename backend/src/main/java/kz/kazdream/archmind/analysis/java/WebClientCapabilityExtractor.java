package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.importsType;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.variablesOfType;
import static kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.expressionValue;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientBaseUrls;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientChain;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientRequestType;
import static kz.kazdream.archmind.analysis.java.JavaWebClientSupport.webClientResponseType;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;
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
        analyzeWebClientCalls(
                input.ast(),
                input.constants(),
                facts);
    }

    private void analyzeWebClientCalls(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        Set<String> webClientVariables = variablesOfType(variableTypes, "WebClient");
        if (!importsType(
                unit,
                "org.springframework.web.reactive.function.client.WebClient")
                && variableTypes.values().stream()
                .noneMatch(type -> type.equals(
                        "org.springframework.web.reactive.function.client.WebClient"))) {
            return;
        }
        Map<String, StringValue> baseUrls =
                webClientBaseUrls(unit, constants, webClientVariables);
        for (MethodCallExpr uriCall : unit.findAll(MethodCallExpr.class)) {
            if (!uriCall.getNameAsString().equals("uri")
                    || uriCall.getScope().isEmpty()) {
                continue;
            }
            Optional<WebClientChain> chain =
                    webClientChain(uriCall.getScope().get());
            if (chain.isEmpty()
                    || !webClientVariables.contains(chain.get().rootVariable())) {
                continue;
            }
            StringValue uri = uriCall.getArguments().isEmpty()
                    ? StringValue.unresolved("missing-uri")
                    : expressionValue(uriCall.getArgument(0), constants);
            StringValue baseUrl = baseUrls.get(chain.get().rootVariable());
            String target = RestAnalysisSupport.qualifiedUrl(
                    baseUrl == null ? null : baseUrl.value(),
                    uri.value());
            boolean targetResolved = uri.resolved()
                    && (RestAnalysisSupport.isAbsoluteUrl(uri.value())
                    || baseUrl != null && baseUrl.resolved());
            String identity = targetResolved
                    ? RestAnalysisSupport.targetIdentity(target)
                    : null;
            String path = RestAnalysisSupport.pathFromTarget(target);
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
            String callKey = "http-call:" + AnalyzerPipeline.sha256(
                    file.path() + ":" + ast.line(uriCall, true)
                            + ":WEBCLIENT:" + chain.get().httpMethod()
                            + ":" + target);
            outbound.add(
                    file,
                    facts,
                    new JavaRestOutboundObservation(
                            callKey,
                            ownerName + ":" + ast.line(uriCall, true),
                            "WEBCLIENT",
                            chain.get().httpMethod(),
                            path,
                            target,
                            identity,
                            webClientRequestType(uriCall, variableTypes),
                            webClientResponseType(uriCall),
                            webClientResponseType(uriCall),
                            ast.line(chain.get().verbCall(), true),
                            ast.line(uriCall, false),
                            targetResolved
                                    && identity != null
                                    && !RestAnalysisSupport.containsPlaceholder(path),
                            false));
        }
    }
}
