package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import java.util.Map;
import java.util.Set;

/** RestTemplate-specific call shape and payload type recognition. */
final class JavaRestTemplateSupport {

    static final Set<String> REST_TEMPLATE_METHODS = Set.of(
            "getForObject", "getForEntity", "postForObject", "postForEntity",
            "put", "delete", "exchange", "execute", "headForHeaders", "optionsForAllow");

    private JavaRestTemplateSupport() {
    }

    static String restTemplateHttpMethod(MethodCallExpr call) {
        return switch (call.getNameAsString()) {
            case "getForObject", "getForEntity", "headForHeaders" -> "GET";
            case "postForObject", "postForEntity" -> "POST";
            case "put" -> "PUT";
            case "delete" -> "DELETE";
            case "optionsForAllow" -> "OPTIONS";
            case "exchange", "execute" -> call.getArguments().stream()
                    .map(Expression::toString)
                    .filter(value -> value.matches("(HttpMethod\\.)?[A-Z]+"))
                    .map(value -> value.substring(value.lastIndexOf('.') + 1))
                    .findFirst()
                    .orElse("ANY");
            default -> "ANY";
        };
    }

    static String restTemplateRequestType(
            MethodCallExpr call,
            Map<String, String> variableTypes) {
        if (!Set.of("postForObject", "postForEntity", "put").contains(call.getNameAsString())
                || call.getArguments().size() < 2) {
            return "none";
        }
        return expressionType(call.getArgument(1), variableTypes);
    }

    static String restTemplateResponseType(MethodCallExpr call) {
        return call.getArguments().stream()
                .filter(ClassExpr.class::isInstance)
                .map(ClassExpr.class::cast)
                .map(classExpression -> classExpression.getType().toString())
                .reduce((left, right) -> right)
                .orElse("unknown");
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
}
