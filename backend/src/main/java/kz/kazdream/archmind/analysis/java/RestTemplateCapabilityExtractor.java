package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.REST_TEMPLATE_METHODS;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateHttpMethod;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateRequestType;
import static kz.kazdream.archmind.analysis.java.JavaRestTemplateSupport.restTemplateResponseType;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Map;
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
        var ast = input.ast();
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if (!REST_TEMPLATE_METHODS.contains(call.getNameAsString())
                    || call.getScope().isEmpty()) {
                continue;
            }
            var receiver = input.bindings().receiver(call.getScope().get(), HttpBindingResolver.REST_TEMPLATE);
            if (receiver.isEmpty()) {
                continue;
            }
            String url = call.getArguments().isEmpty() ? null : input.bindings().value(call.getArgument(0));
            String method = restTemplateHttpMethod(call);
            var binding = receiver.get().resolve(url);
            MethodDeclaration owner =
                    ast.ancestor(call, MethodDeclaration.class).orElse(null);
            ClassOrInterfaceDeclaration type =
                    ast.ancestor(
                            call,
                            ClassOrInterfaceDeclaration.class).orElse(null);
            String ownerName = owner == null || type == null
                    ? file.path() + "#<initializer>"
                    : qualifiedMethodName(unit, type, owner);
            // Preserve established literal identities. Configured and dynamic calls are anchored
            // to the source site so deployment changes cannot rename the observation.
            String identity = binding.resolved() && binding.targetProperty() == null
                    ? binding.target() : call.getRange().toString();
            String callKey = "http-call:" + AnalyzerPipeline.sha256(
                    file.path() + ":" + ast.line(call, true)
                            + ":REST_TEMPLATE:" + method + ":" + identity);
            outbound.add(
                    file,
                    facts,
                    new JavaRestOutboundObservation(
                            callKey,
                            ownerName + ":" + ast.line(call, true),
                            "REST_TEMPLATE",
                            method,
                            binding.path(),
                            binding.target(),
                            binding.identity(),
                            restTemplateRequestType(call, variableTypes),
                            restTemplateResponseType(call),
                            restTemplateResponseType(call),
                            ast.line(call, true),
                            ast.line(call, false),
                            binding.resolved(),
                            false,
                            binding.inputs(),
                            binding.targetProperty(),
                            binding.targetPath()));
        }
    }
}
