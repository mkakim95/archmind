package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.UnsupportedHttpClientCapabilityExtractor.unsupported;

import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Locale;
import java.util.Set;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;

/** Recognizes request chains rooted at a Spring RestClient. */
final class RestClientCapabilityExtractor implements JavaRestCapabilityExtractor {
    private static final String HTTP_METHOD = "org.springframework.http.HttpMethod";
    private static final Set<String> VERBS = Set.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS");

    private final JavaRestOutboundFactEmitter outbound;

    RestClientCapabilityExtractor(JavaRestOutboundFactEmitter outbound) {
        this.outbound = outbound;
    }

    @Override
    public void extract(JavaRestExtractionInput input, JavaAnalysisCollector facts) {
        var ast = input.ast();
        var scope = new HttpReceiverScope(ast.unit());
        for (MethodCallExpr uri : ast.unit().findAll(MethodCallExpr.class)) {
            if (!uri.getNameAsString().equals("uri")
                    || !(uri.getScope().orElse(null) instanceof MethodCallExpr verb)
                    || verb.getScope().isEmpty()) {
                continue;
            }
            var client = input.bindings().receiver(verb.getScope().get(), HttpBindingResolver.REST_CLIENT).orElse(null);
            if (client == null) {
                continue;
            }
            String method = method(scope, verb);
            if (method == null || uri.getArguments().isEmpty() || client.unsupported()) {
                unsupported(input, facts, uri, "spring-restclient",
                        client.unsupported() ? "UNKNOWN_CLIENT_CONSTRUCTION" : "UNKNOWN_REQUEST");
                continue;
            }
            String path = input.bindings().value(uri.getArgument(0));
            if (uri.getArguments().stream().anyMatch(arg -> arg.isLambdaExpr() || arg.isMethodReferenceExpr())) {
                path = null;
            }
            var binding = client.resolve(path);
            var owner = ast.ancestor(uri, MethodDeclaration.class).orElse(null);
            var type = ast.ancestor(uri, ClassOrInterfaceDeclaration.class).orElse(null);
            String name = owner == null || type == null ? ast.file().path() + "#<initializer>"
                    : JavaRestAstSupport.qualifiedMethodName(ast.unit(), type, owner);
            String key = "http-call:" + AnalyzerPipeline.sha256(
                    ast.file().path() + ":REST_CLIENT:" + uri.getRange() + ":" + method);
            Payload payload = payload(uri, scope);
            outbound.add(ast.file(), facts, new JavaRestOutboundObservation(
                    key, name + ":" + ast.line(uri, true), "REST_CLIENT", method,
                    binding.path(), binding.target(), binding.identity(),
                    payload.request(), payload.response(), payload.body(),
                    ast.line(verb, true), ast.line(payload.last(), false),
                    binding.resolved(), false, binding.inputs(), binding.targetProperty(), binding.targetPath()));
        }
    }

    private static String method(HttpReceiverScope types, MethodCallExpr verb) {
        String name = verb.getNameAsString();
        if (verb.getArguments().isEmpty() && name.equals(name.toLowerCase(Locale.ROOT))) {
            String method = name.toUpperCase(Locale.ROOT);
            return VERBS.contains(method) ? method : null;
        }
        if (!name.equals("method") || verb.getArguments().size() != 1
                || !verb.getArgument(0).isFieldAccessExpr()) {
            return null;
        }
        var argument = verb.getArgument(0).asFieldAccessExpr();
        String scope = argument.getScope().toString();
        String method = argument.getNameAsString();
        boolean typed = types.matches(scope, HTTP_METHOD) && types.declaredType(argument.getScope()) == null;
        return typed && (VERBS.contains(method) || method.equals("TRACE")) ? method : null;
    }

    private static Payload payload(MethodCallExpr uri, HttpReceiverScope types) {
        String request = "none";
        String response = "unknown";
        String body = "unknown";
        boolean retrieved = false;
        MethodCallExpr current = uri;
        while (current.getParentNode().orElse(null) instanceof MethodCallExpr next
                && next.getScope().orElse(null) == current) {
            current = next;
            String operation = next.getNameAsString();
            if (operation.equals("retrieve")) {
                retrieved = true;
            } else if (!retrieved && operation.equals("body") && !next.getArguments().isEmpty()) {
                Expression value = next.getArgument(0);
                request = value.isObjectCreationExpr() ? value.asObjectCreationExpr().getType().asString()
                        : types.declaredType(value);
                if (request == null || request.equals("var")) request = "unknown";
            } else if (retrieved && (operation.equals("body") || operation.equals("toEntity"))) {
                if (!next.getArguments().isEmpty() && next.getArgument(0) instanceof ClassExpr token) {
                    body = token.getType().asString();
                    response = operation.equals("body") ? body : "ResponseEntity<" + body + ">";
                }
                break;
            } else if (retrieved && operation.equals("toBodilessEntity")) {
                response = "ResponseEntity<Void>";
                body = "Void";
                break;
            }
        }
        return new Payload(request, response, body, current);
    }

    private record Payload(String request, String response, String body, MethodCallExpr last) {}
}
