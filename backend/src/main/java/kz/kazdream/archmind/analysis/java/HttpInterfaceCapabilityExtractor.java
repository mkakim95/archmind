package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.methodSymbolKey;
import static kz.kazdream.archmind.analysis.java.JavaRestAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaRestFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.UnsupportedHttpClientCapabilityExtractor.unsupported;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.knowledge.domain.NodeType;

/** A Spring HTTP interface can also be a server contract. Require local proxy evidence. */
final class HttpInterfaceCapabilityExtractor implements JavaRestCapabilityExtractor {
    private static final String ANNOTATIONS = "org.springframework.web.service.annotation.";
    private static final String FACTORY = "org.springframework.web.service.invoker.HttpServiceProxyFactory";
    private static final String REST_ADAPTER = "org.springframework.web.client.support.RestClientAdapter";
    private static final String WEB_ADAPTER = "org.springframework.web.reactive.function.client.support.WebClientAdapter";
    private static final Map<String, String> COMPOSED = Map.of(
            "GetExchange", "GET", "PostExchange", "POST", "PutExchange", "PUT",
            "DeleteExchange", "DELETE", "PatchExchange", "PATCH");

    private final JavaRestOutboundFactEmitter outbound;

    HttpInterfaceCapabilityExtractor(JavaRestOutboundFactEmitter outbound) {
        this.outbound = outbound;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        var ast = input.ast();
        var interfaces = ast.unit().findAll(ClassOrInterfaceDeclaration.class,
                ClassOrInterfaceDeclaration::isInterface);
        if (interfaces.isEmpty()) {
            return;
        }
        var counts = interfaces.stream().collect(Collectors.groupingBy(
                ClassOrInterfaceDeclaration::getNameAsString, Collectors.counting()));
        var factories = ast.unit().findAll(MethodCallExpr.class, call -> call.getNameAsString().equals("createClient")
                && call.getArguments().size() == 1 && call.getArgument(0) instanceof ClassExpr);
        for (var type : interfaces) {
            var group = exchange(input, type);
            List<Proxy> proxies = new ArrayList<>();
            for (var call : factories) {
                String token = call.getArgument(0).asClassExpr().getType().asString();
                if (!token.equals(type.getNameAsString()) || counts.get(token) != 1) {
                    continue;
                }
                Proxy proxy = proxy(input, call);
                if (proxy != null) {
                    proxies.add(proxy);
                }
            }
            for (var method : type.getMethods()) {
                var endpoint = exchange(input, method);
                if (endpoint == null) {
                    continue;
                }
                String verb = endpoint.method() == null && group != null ? group.method() : endpoint.method();
                String path = endpoint.path();
                if (group != null && !RestAnalysisSupport.isAbsoluteUrl(path)) {
                    path = path == null || group.path() == null ? null
                            : path.isEmpty() ? group.path() : RestAnalysisSupport.qualifiedUrl(group.path(), path);
                }
                boolean override = method.getParameters().stream().anyMatch(parameter ->
                        Set.of("HttpMethod", "URI", "UriBuilderFactory", "java.net.URI",
                                "org.springframework.http.HttpMethod", "org.springframework.web.util.UriBuilderFactory")
                                .contains(parameter.getType().asString()));
                if (verb == null || !verb.matches("[A-Z]+") || path == null || override
                        || method.isStatic() || method.isDefault() || method.isPrivate()) {
                    unsupported(input, facts, method, "spring-http-interface", "UNKNOWN_EXCHANGE");
                } else if (proxies.isEmpty()) {
                    contract(input, facts, type, method, verb, path);
                } else {
                    for (Proxy proxy : proxies) {
                        if (proxy.receiver() == null || proxy.receiver().unsupported()) {
                            unsupported(input, facts, proxy.site(), "spring-http-interface", "UNKNOWN_PROXY_CONSTRUCTION");
                        } else {
                            emit(input, facts, type, method, verb, path, proxy, group);
                        }
                    }
                }
            }
        }
    }

    private void emit(JavaRestExtractionInput input, JavaAnalysisCollector facts,
                      ClassOrInterfaceDeclaration type, MethodDeclaration method,
                      String verb, String path, Proxy proxy, Exchange group) {
        var ast = input.ast();
        var binding = proxy.receiver().resolve(path);
        String key = "http-call:" + AnalyzerPipeline.sha256(ast.file().path() + ":HTTP_INTERFACE:"
                + methodSymbolKey(ast.unit(), type, method) + ":" + proxy.site().getRange());
        var inputs = new ArrayList<>(binding.inputs());
        var sites = new ArrayList<>(proxy.sites());
        if (group != null) {
            sites.add(group.annotation());
        }
        var file = ast.file();
        var origins = sites.stream().map(site -> new AnalysisInput.Origin(
                file.repositoryId(), file.commitSha(), file.path(), ast.line(site, true), ast.line(site, false),
                JavaRestFileAnalyzer.ANALYZER_NAME, JavaRestFileAnalyzer.VERSION)).toList();
        inputs.add(new AnalysisInput(HttpBindingResolver.LOCAL, key, AnalysisInput.State.RESOLVED,
                file.contentHash(), origins));
        outbound.add(file, facts, new JavaRestOutboundObservation(
                key, qualifiedMethodName(ast.unit(), type, method), "HTTP_INTERFACE",
                verb, binding.path(), binding.target(), binding.identity(),
                JavaRestAstSupport.requestType(method), method.getType().toString(),
                JavaRestAstSupport.unwrapType(method.getType()), ast.line(method, true), ast.line(method, false),
                binding.resolved(), false, inputs, binding.targetProperty(), binding.targetPath()));
    }

    private static void contract(JavaRestExtractionInput input, JavaAnalysisCollector facts,
                                 ClassOrInterfaceDeclaration type, MethodDeclaration method, String verb, String path) {
        var ast = input.ast();
        var binding = input.bindings().resolve(null, path);
        var key = RestAnalysisSupport.boundedKey("http-contract:", methodSymbolKey(ast.unit(), type, method));
        facts.addNode(new AnalyzedNode(NodeType.CODE_SYMBOL, key,
                RestAnalysisSupport.displayName(qualifiedMethodName(ast.unit(), type, method)),
                AnalysisJson.object(linkedAttributes("kind", "HTTP_INTERFACE_CONTRACT",
                        "httpMethod", verb, "path", binding.path(), "analysisStatus", "UNBOUND")),
                evidence(ast.file(), ast.line(method, true), ast.line(method, false), 1.0, key)
                        .withInputs(binding.inputs())));
    }

    private static Proxy proxy(JavaRestExtractionInput input, MethodCallExpr site) {
        var ast = input.ast();
        var unsupported = new Proxy(site, null, List.of());
        var factory = site.getScope().map(scope -> construction(input, scope)).orElse(null);
        if (factory == null || !factory.getNameAsString().equals("build")
                || !(factory.getScope().orElse(null) instanceof MethodCallExpr builder)) {
            var types = new HttpReceiverScope(ast.unit());
            return site.getScope().map(types::declaredType).filter(name -> types.matches(name, FACTORY))
                    .isPresent() ? unsupported : null;
        }
        if (!staticCall(ast, builder, FACTORY, "builderFor")) {
            return factory.findAll(MethodCallExpr.class).stream()
                    .anyMatch(call -> staticCall(ast, call, FACTORY, "builderFor")) ? unsupported : null;
        }
        var adapter = construction(input, builder.getArgument(0));
        if (adapter == null) {
            return unsupported;
        }
        String client;
        if (staticCall(ast, adapter, REST_ADAPTER, "create")) {
            client = HttpBindingResolver.REST_CLIENT;
        } else if (staticCall(ast, adapter, WEB_ADAPTER, "create")) {
            client = HttpBindingResolver.WEB_CLIENT;
        } else {
            return unsupported;
        }
        var receiver = input.bindings().receiver(adapter.getArgument(0), client);
        return new Proxy(site, receiver.orElse(null), List.of(site, factory, adapter));
    }

    private static MethodCallExpr construction(JavaRestExtractionInput input, Expression expression) {
        Expression value = expression.isMethodCallExpr() ? expression
                : input.bindings().initializer(expression).orElse(null);
        return value instanceof MethodCallExpr call ? call : null;
    }

    private static boolean staticCall(JavaAstExtractionContext ast, MethodCallExpr call, String type, String method) {
        return call.getNameAsString().equals(method) && call.getArguments().size() == 1
                && call.getScope().filter(scope -> springType(ast, scope.toString(), type)
                        && new HttpReceiverScope(ast.unit()).declaredType(scope) == null).isPresent();
    }

    private static boolean springType(JavaAstExtractionContext ast, String name, String qualified) {
        return new HttpReceiverScope(ast.unit()).matches(name, qualified);
    }

    private static Exchange exchange(JavaRestExtractionInput input, NodeWithAnnotations<?> declaration) {
        for (var annotation : declaration.getAnnotations()) {
            String name = annotation.getName().getIdentifier();
            if (!(name.equals("HttpExchange") || COMPOSED.containsKey(name))
                    || !springType(input.ast(), annotation.getNameAsString(), ANNOTATIONS + name)) {
                continue;
            }
            String verb = COMPOSED.get(name);
            String path = "";
            if (annotation.isSingleMemberAnnotationExpr()) {
                path = input.bindings().value(annotation.asSingleMemberAnnotationExpr().getMemberValue());
            } else if (annotation.isNormalAnnotationExpr()) {
                for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                    switch (pair.getNameAsString()) {
                        case "method" -> {
                            verb = input.bindings().value(pair.getValue());
                            if (verb == null) verb = "";
                        }
                        case "value", "url" -> path = input.bindings().value(pair.getValue());
                    }
                }
            }
            return new Exchange(annotation, verb, path);
        }
        return null;
    }

    private record Exchange(AnnotationExpr annotation, String method, String path) {}
    private record Proxy(MethodCallExpr site, HttpBindingResolver.Receiver receiver, List<Node> sites) {}
}
