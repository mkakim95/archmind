package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.expressionValue;

import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaRestResolvedValues.StringValue;

/** Spring MVC and OpenFeign mapping annotation parsing. */
final class JavaRestMappings {

    private static final Set<String> CONDITIONAL_MAPPING_MEMBERS =
            Set.of("params", "headers", "consumes", "produces");
    private static final Map<String, String> COMPOSED_MAPPINGS = Map.of(
            "GetMapping", "GET",
            "PostMapping", "POST",
            "PutMapping", "PUT",
            "DeleteMapping", "DELETE",
            "PatchMapping", "PATCH");

    private JavaRestMappings() {
    }

    static Optional<Mapping> mapping(
            NodeWithAnnotations<?> declaration,
            Map<String, String> constants) {
        for (AnnotationExpr annotation : declaration.getAnnotations()) {
            String name = annotation.getName().getIdentifier();
            String composedMethod = COMPOSED_MAPPINGS.get(name);
            if (composedMethod != null) {
                return Optional.of(new Mapping(
                        annotationValues(annotation, List.of("path", "value"), constants),
                        List.of(composedMethod),
                        hasConditionalMembers(annotation),
                        annotation));
            }
            if (name.equals("RequestMapping")) {
                List<String> methods = annotationExpressions(annotation, "method").stream()
                        .map(JavaRestMappings::requestMethodName)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                return Optional.of(new Mapping(
                        annotationValues(annotation, List.of("path", "value"), constants),
                        methods.isEmpty() ? List.of("ANY") : methods,
                        methods.isEmpty() || hasConditionalMembers(annotation),
                        annotation));
            }
        }
        return Optional.empty();
    }

    private static boolean hasConditionalMembers(AnnotationExpr annotation) {
        if (!annotation.isNormalAnnotationExpr()) {
            return false;
        }
        return annotation.asNormalAnnotationExpr().getPairs().stream()
                .anyMatch(pair -> CONDITIONAL_MAPPING_MEMBERS.contains(pair.getNameAsString()));
    }

    private static List<StringValue> annotationValues(
            AnnotationExpr annotation,
            List<String> names,
            Map<String, String> constants) {
        for (String name : names) {
            List<Expression> values = annotationExpressions(annotation, name);
            if (!values.isEmpty()) {
                return values.stream().map(value -> expressionValue(value, constants)).toList();
            }
        }
        if (annotation.isSingleMemberAnnotationExpr() && names.contains("value")) {
            Expression member = annotation.asSingleMemberAnnotationExpr().getMemberValue();
            return flatten(member).stream().map(value -> expressionValue(value, constants)).toList();
        }
        return List.of(StringValue.resolved(""));
    }

    static Optional<StringValue> annotationValue(
            AnnotationExpr annotation,
            List<String> names,
            Map<String, String> constants) {
        for (String name : names) {
            List<Expression> values = annotationExpressions(annotation, name);
            if (!values.isEmpty()) {
                return Optional.of(expressionValue(values.getFirst(), constants));
            }
        }
        if (annotation.isSingleMemberAnnotationExpr() && names.contains("value")) {
            return Optional.of(expressionValue(
                    annotation.asSingleMemberAnnotationExpr().getMemberValue(), constants));
        }
        return Optional.empty();
    }

    private static List<Expression> annotationExpressions(AnnotationExpr annotation, String memberName) {
        if (!annotation.isNormalAnnotationExpr()) {
            return List.of();
        }
        return annotation.asNormalAnnotationExpr().getPairs().stream()
                .filter(pair -> pair.getNameAsString().equals(memberName))
                .findFirst()
                .map(pair -> flatten(pair.getValue()))
                .orElse(List.of());
    }

    private static List<Expression> flatten(Expression expression) {
        if (expression instanceof ArrayInitializerExpr array) {
            return List.copyOf(array.getValues());
        }
        return List.of(expression);
    }

    static String requestMethodName(Expression expression) {
        String value = expression.toString();
        int separator = value.lastIndexOf('.');
        String method = separator >= 0 ? value.substring(separator + 1) : value;
        return method.matches("[A-Z]+") ? method : null;
    }

    record Mapping(
            List<StringValue> paths,
            List<String> methods,
            boolean conditional,
            AnnotationExpr annotation) {
    }
}
