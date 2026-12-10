package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.importsType;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.methodSymbolKey;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.requestType;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.unwrapType;
import static kz.kazdream.archmind.analysis.java.JavaRestMappings.annotationValue;
import static kz.kazdream.archmind.analysis.java.JavaRestMappings.mapping;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.analysis.java.JavaRestMappings.Mapping;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Extracts outbound OpenFeign client capabilities. */
final class OpenFeignCapabilityExtractor implements JavaRestCapabilityExtractor {

    private final JavaRestOutboundFactEmitter outbound;

    OpenFeignCapabilityExtractor(JavaRestOutboundFactEmitter outbound) {
        this.outbound = outbound;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        analyzeFeignClients(
                input.ast(),
                input.constants(),
                facts);
    }

    private void analyzeFeignClients(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        boolean feignAvailable =
                importsType(unit, "org.springframework.cloud.openfeign.FeignClient")
                || unit.findAll(AnnotationExpr.class).stream()
                .anyMatch(annotation -> annotation.getNameAsString()
                        .equals("org.springframework.cloud.openfeign.FeignClient"));
        if (!feignAvailable) {
            return;
        }
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            Optional<AnnotationExpr> feignAnnotation =
                    declaration.getAnnotations().stream()
                    .filter(annotation -> annotation.getName()
                            .getIdentifier()
                            .equals("FeignClient"))
                    .findFirst();
            if (feignAnnotation.isEmpty()) {
                continue;
            }
            StringValue declaredName = annotationValue(
                    feignAnnotation.get(),
                    List.of("name", "value"),
                    constants).orElse(StringValue.unresolved("missing-client-name"));
            StringValue declaredUrl = annotationValue(
                    feignAnnotation.get(),
                    List.of("url"),
                    constants).orElse(null);
            List<StringValue> classPaths = mapping(declaration, constants)
                    .map(Mapping::paths)
                    .orElseGet(() -> annotationValue(
                            feignAnnotation.get(),
                            List.of("path"),
                            constants)
                            .map(List::of)
                            .orElse(List.of(StringValue.resolved(""))));
            for (MethodDeclaration method : declaration.getMethods()) {
                Optional<Mapping> methodMapping = mapping(method, constants);
                if (methodMapping.isEmpty()) {
                    continue;
                }
                String symbolKey = methodSymbolKey(unit, declaration, method);
                for (StringValue classPath : classPaths) {
                    for (StringValue methodPath : methodMapping.get().paths()) {
                        for (String httpMethod : methodMapping.get().methods()) {
                            String path = RestAnalysisSupport.combinePaths(
                                    classPath.value(),
                                    methodPath.value());
                            String fullTarget = declaredUrl == null
                                    ? path
                                    : RestAnalysisSupport.qualifiedUrl(
                                    declaredUrl.value(),
                                    path);
                            String identity = declaredUrl != null
                                    ? RestAnalysisSupport.targetIdentity(
                                    declaredUrl.value())
                                    : declaredName.resolved()
                                    ? declaredName.value()
                                    : null;
                            boolean staticTarget = identity != null
                                    && methodPath.resolved()
                                    && classPath.resolved()
                                    && (declaredUrl == null || declaredUrl.resolved())
                                    && !RestAnalysisSupport.containsPlaceholder(path);
                            int start = Math.min(
                                    ast.line(methodMapping.get().annotation(), true),
                                    ast.line(method, true));
                            int end =
                                    JavaRestAstSupport.declarationLine(method);
                            outbound.add(
                                    file,
                                    facts,
                                    new JavaRestOutboundObservation(
                                            symbolKey,
                                            qualifiedMethodName(
                                                    unit,
                                                    declaration,
                                                    method),
                                            "OPENFEIGN",
                                            httpMethod,
                                            path,
                                            fullTarget,
                                            identity,
                                            requestType(method),
                                            method.getType().toString(),
                                            unwrapType(method.getType()),
                                            start,
                                            end,
                                            staticTarget,
                                            methodMapping.get().conditional()));
                        }
                    }
                }
            }
        }
    }
}
