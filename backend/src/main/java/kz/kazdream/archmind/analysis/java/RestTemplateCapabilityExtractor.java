package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.importsType;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.rootName;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.variablesOfType;
import static kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.expressionValue;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.REST_TEMPLATE_METHODS;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateHttpMethod;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateRequestType;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateResponseType;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Extracts outbound RestTemplate call capabilities. */
final class RestTemplateCapabilityExtractor implements JavaRestCapabilityExtractor {

    private final JavaRestOutboundFactEmitter outbound;

    RestTemplateCapabilityExtractor(JavaRestOutboundFactEmitter outbound) {
        this.outbound = outbound;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        analyzeRestTemplateCalls(
                input.ast(),
                input.constants(),
                facts);
    }

    private void analyzeRestTemplateCalls(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        Set<String> restTemplateVariables =
                variablesOfType(variableTypes, "RestTemplate");
        if (!importsType(unit, "org.springframework.web.client.RestTemplate")
                && variableTypes.values().stream()
                .noneMatch(type -> type.equals(
                        "org.springframework.web.client.RestTemplate"))) {
            return;
        }
        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if (!REST_TEMPLATE_METHODS.contains(call.getNameAsString())
                    || call.getScope().isEmpty()
                    || !restTemplateVariables.contains(
                    rootName(call.getScope().get()))) {
                continue;
            }
            StringValue url = call.getArguments().isEmpty()
                    ? StringValue.unresolved("missing-url")
                    : expressionValue(call.getArgument(0), constants);
            String method = restTemplateHttpMethod(call);
            String path = RestAnalysisSupport.pathFromTarget(url.value());
            String identity = url.resolved()
                    ? RestAnalysisSupport.targetIdentity(url.value())
                    : null;
            MethodDeclaration owner =
                    ast.ancestor(call, MethodDeclaration.class).orElse(null);
            ClassOrInterfaceDeclaration type =
                    ast.ancestor(
                            call,
                            ClassOrInterfaceDeclaration.class).orElse(null);
            String ownerName = owner == null || type == null
                    ? file.path() + "#<initializer>"
                    : qualifiedMethodName(unit, type, owner);
            String callKey = "http-call:" + AnalyzerPipeline.sha256(
                    file.path() + ":" + ast.line(call, true)
                            + ":REST_TEMPLATE:" + method + ":" + url.value());
            outbound.add(
                    file,
                    facts,
                    new JavaRestOutboundObservation(
                            callKey,
                            ownerName + ":" + ast.line(call, true),
                            "REST_TEMPLATE",
                            method,
                            path,
                            url.value(),
                            identity,
                            restTemplateRequestType(call, variableTypes),
                            restTemplateResponseType(call),
                            restTemplateResponseType(call),
                            ast.line(call, true),
                            ast.line(call, false),
                            url.resolved()
                                    && identity != null
                                    && !RestAnalysisSupport.containsPlaceholder(path),
                            false));
        }
    }
}
