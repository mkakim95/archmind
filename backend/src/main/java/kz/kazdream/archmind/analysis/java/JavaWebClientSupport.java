package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestMappings.requestMethodName;
import static kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.expressionValue;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;

/** WebClient-specific chain, base URL, and payload type recognition. */
final class JavaWebClientSupport {

    private static final Set<String> WEBCLIENT_BODY_METHODS =
            Set.of("bodyToMono", "bodyToFlux", "toEntity", "toEntityList");

    private JavaWebClientSupport() {
    }

    static Map<String, StringValue> webClientBaseUrls(
            CompilationUnit unit,
            Map<String, String> constants,
            Set<String> webClientVariables) {
        Map<String, StringValue> baseUrls = new LinkedHashMap<>();
        for (VariableDeclarator variable : unit.findAll(VariableDeclarator.class)) {
            if (!webClientVariables.contains(variable.getNameAsString()) || variable.getInitializer().isEmpty()) {
                continue;
            }
            for (MethodCallExpr call : variable.getInitializer().get().findAll(MethodCallExpr.class)) {
                if ((call.getNameAsString().equals("baseUrl") || call.getNameAsString().equals("create"))
                        && !call.getArguments().isEmpty()) {
                    baseUrls.put(variable.getNameAsString(), expressionValue(call.getArgument(0), constants));
                }
            }
        }
        return Map.copyOf(baseUrls);
    }

    static Optional<WebClientChain> webClientChain(Expression expression) {
        Expression current = expression;
        while (current instanceof MethodCallExpr call) {
            String name = call.getNameAsString();
            if (Set.of("get", "post", "put", "delete", "patch", "options", "head").contains(name)) {
                String root = call.getScope().map(JavaRestAstSupport::rootName).orElse("");
                return Optional.of(new WebClientChain(root, name.toUpperCase(Locale.ROOT), call));
            }
            if (name.equals("method") && !call.getArguments().isEmpty()) {
                String method = requestMethodName(call.getArgument(0));
                String root = call.getScope().map(JavaRestAstSupport::rootName).orElse("");
                return method == null ? Optional.empty() : Optional.of(new WebClientChain(root, method, call));
            }
            if (call.getScope().isEmpty()) {
                break;
            }
            current = call.getScope().get();
        }
        return Optional.empty();
    }

    static String webClientRequestType(
            MethodCallExpr uriCall,
            Map<String, String> variableTypes) {
        return chainedCalls(uriCall).stream()
                .filter(call -> Set.of("bodyValue", "body", "syncBody").contains(call.getNameAsString()))
                .filter(call -> !call.getArguments().isEmpty())
                .map(call -> expressionType(call.getArgument(0), variableTypes))
                .findFirst()
                .orElse("none");
    }

    static String webClientResponseType(MethodCallExpr uriCall) {
        return chainedCalls(uriCall).stream()
                .filter(call -> WEBCLIENT_BODY_METHODS.contains(call.getNameAsString()))
                .flatMap(call -> call.getArguments().stream())
                .filter(ClassExpr.class::isInstance)
                .map(ClassExpr.class::cast)
                .map(classExpression -> classExpression.getType().toString())
                .findFirst()
                .orElse("unknown");
    }

    private static List<MethodCallExpr> chainedCalls(MethodCallExpr start) {
        List<MethodCallExpr> calls = new ArrayList<>();
        Node current = start;
        while (current.getParentNode().orElse(null) instanceof MethodCallExpr parent) {
            if (parent.getScope().orElse(null) != current) {
                break;
            }
            calls.add(parent);
            current = parent;
        }
        return calls;
    }

    private static String expressionType(Expression expression, Map<String, String> variableTypes) {
        if (expression instanceof NameExpr name) {
            return variableTypes.getOrDefault(name.getNameAsString(), "unknown");
        }
        if (expression.isObjectCreationExpr()) {
            return expression.asObjectCreationExpr().getType().toString();
        }
        if (expression instanceof ClassExpr classExpression) {
            return classExpression.getType().toString();
        }
        return "unknown";
    }

    record WebClientChain(String rootVariable, String httpMethod, MethodCallExpr verbCall) {
    }
}
