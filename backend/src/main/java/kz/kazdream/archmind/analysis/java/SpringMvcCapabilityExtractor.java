package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.hasAnyAnnotation;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.isController;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.methodSymbolKey;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.requestType;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.unwrapType;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.JavaRestMappings.mapping;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaRestMappings.Mapping;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Extracts inbound Spring MVC controller capabilities. */
final class SpringMvcCapabilityExtractor implements JavaRestCapabilityExtractor {

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        var ast = input.ast();
        var bindings = input.bindings();
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            if (!isController(unit, declaration)) {
                continue;
            }
            var classMapping = mapping(declaration, bindings);
            List<StringValue> classPaths = classMapping
                    .map(Mapping::paths)
                    .orElse(List.of(StringValue.resolved("")));
            for (MethodDeclaration method : declaration.getMethods()) {
                Optional<Mapping> methodMapping = mapping(method, bindings);
                boolean responseBody = hasAnyAnnotation(method, Set.of("ResponseBody"))
                        || hasAnyAnnotation(
                        declaration,
                        Set.of("RestController", "ResponseBody"));
                if (methodMapping.isEmpty() || !responseBody) {
                    continue;
                }
                String symbolKey = methodSymbolKey(unit, declaration, method);
                String requestType = requestType(method);
                String declaredResponseType = method.getType().toString();
                String responseBodyType = unwrapType(method.getType());
                int symbolStart = ast.line(method, true);
                int symbolEnd = ast.line(method, false);
                AnalyzedEvidence symbolEvidence = evidence(
                        file,
                        symbolStart,
                        symbolEnd,
                        1.0,
                        "controller-symbol:" + symbolKey);
                facts.addNode(new AnalyzedNode(
                        NodeType.CODE_SYMBOL,
                        symbolKey,
                        RestAnalysisSupport.displayName(
                                qualifiedMethodName(unit, declaration, method)),
                        AnalysisJson.object(linkedAttributes(
                                "kind", "REST_CONTROLLER_METHOD",
                                "qualifiedName", qualifiedMethodName(
                                        unit,
                                        declaration,
                                        method),
                                "requestType", requestType,
                                "responseType", declaredResponseType,
                                "responseBodyType", responseBodyType,
                                "owningServiceId", file.serviceId().toString())),
                        symbolEvidence));

                for (StringValue classPath : classPaths) {
                    for (StringValue methodPath : methodMapping.get().paths()) {
                        for (String httpMethod : methodMapping.get().methods()) {
                            String mappingPath = RestAnalysisSupport.combinePaths(
                                    classPath.value(),
                                    methodPath.value());
                            var endpoint = bindings.endpoint(mappingPath);
                            String path = endpoint.path();
                            boolean resolved = endpoint.resolved() && classPath.resolved()
                                    && methodPath.resolved()
                                    && !RestAnalysisSupport.containsPlaceholder(path);
                            boolean conditional = methodMapping.get().conditional();
                            double confidence = resolved
                                    ? conditional ? 0.85 : 1.0
                                    : 0.6;
                            int start = Math.min(
                                    ast.line(methodMapping.get().annotation(), true),
                                    symbolStart);
                            int end = JavaRestAstSupport.declarationLine(method);
                            String endpointKey =
                                    RestAnalysisSupport.endpointKey(httpMethod, path);
                            var inputs = new ArrayList<>(List.of(endpoint.input()));
                            classMapping.ifPresent(m -> inputs.add(bindings.local("controller-path", m.annotation())));
                            AnalyzedEvidence endpointEvidence = evidence(
                                    file,
                                    start,
                                    end,
                                    confidence,
                                    "controller-endpoint:" + endpointKey + ":" + symbolKey)
                                    .withInputs(inputs);
                            facts.addNode(new AnalyzedNode(
                                    NodeType.API_ENDPOINT,
                                    endpointKey,
                                    RestAnalysisSupport.displayName(httpMethod + " " + path),
                                    AnalysisJson.object(linkedAttributes(
                                            "direction", "INBOUND",
                                            "contextPathProperty", HttpBindingResolver.CONTEXT_PATH,
                                            "mappingPath", mappingPath,
                                            "origin", "SPRING_MVC",
                                            "httpMethod", httpMethod,
                                            "path", path,
                                            "pathResolved", resolved,
                                            "conditional", conditional,
                                            "requestType", requestType,
                                            "responseType", declaredResponseType,
                                            "responseBodyType", responseBodyType,
                                            "owningServiceId", file.serviceId().toString())),
                                    endpointEvidence));
                            facts.addRelation(new AnalyzedRelation(
                                    RelationType.EXPOSES_API,
                                    RestAnalysisSupport.boundedKey(
                                            "exposes:",
                                            symbolKey + "->" + endpointKey),
                                    new NodeReference(
                                            NodeType.CODE_SYMBOL,
                                            symbolKey),
                                    new NodeReference(
                                            NodeType.API_ENDPOINT,
                                            endpointKey),
                                    AnalysisJson.object(linkedAttributes(
                                            "httpMethod", httpMethod,
                                            "path", path,
                                            "requestType", requestType,
                                            "responseType", declaredResponseType,
                                            "pathResolved", resolved)),
                                    endpointEvidence));
                        }
                    }
                }
            }
        }
    }
}
