package kz.kazdream.archmind.analysis.java;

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
import java.util.ArrayList;
import java.util.List;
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
        var ast = input.ast();
        var bindings = input.bindings();
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        var scope = new HttpReceiverScope(unit);
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            Optional<AnnotationExpr> feignAnnotation =
                    declaration.getAnnotations().stream()
                    .filter(annotation -> scope.matches(annotation.getNameAsString(),
                            "org.springframework.cloud.openfeign.FeignClient"))
                    .findFirst();
            if (!declaration.isInterface() || feignAnnotation.isEmpty()) {
                continue;
            }
            StringValue declaredName = annotationValue(
                    feignAnnotation.get(),
                    List.of("name", "value"),
                    bindings).orElse(StringValue.unresolved(""));
            StringValue declaredUrl = annotationValue(
                    feignAnnotation.get(),
                    List.of("url"),
                    bindings).orElse(null);
            var mapping = mapping(declaration, bindings);
            List<StringValue> classPaths = mapping
                    .map(Mapping::paths)
                    .orElseGet(() -> annotationValue(
                            feignAnnotation.get(),
                            List.of("path"),
                            bindings)
                            .map(List::of)
                            .orElse(List.of(StringValue.resolved(""))));
            for (MethodDeclaration method : declaration.getMethods()) {
                Optional<Mapping> methodMapping = mapping(method, bindings);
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
                            var binding = bindings.feign(declaredName.value(),
                                    declaredUrl == null ? null : declaredUrl.value(), path);
                            var inputs = new ArrayList<>(binding.inputs());
                            inputs.add(bindings.local("feign-client", feignAnnotation.get()));
                            mapping.ifPresent(m -> inputs.add(bindings.local("feign-path", m.annotation())));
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
                                            binding.path(),
                                            binding.target(),
                                            binding.identity(),
                                            requestType(method),
                                            method.getType().toString(),
                                            unwrapType(method.getType()),
                                            start,
                                            end,
                                            binding.resolved(),
                                            methodMapping.get().conditional(),
                                            inputs,
                                            binding.targetProperty(),
                                            binding.targetPath()));
                        }
                    }
                }
            }
        }
    }
}
