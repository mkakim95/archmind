package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpression;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.imports;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.kebabCase;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.simpleName;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Constant and configuration value resolution for Java event/data capabilities. */
final class JavaEventDataResolvedValues {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

    private JavaEventDataResolvedValues() {
    }

    static Map<String, ResolvedValue> collectConfiguredFields(
            JavaAstExtractionContext ast,
            RepositoryAnalysisContext context) {
        CompilationUnit unit = ast.unit();
        Map<String, ResolvedValue> values = new LinkedHashMap<>();
        if (!imports(unit, "org.springframework.beans.factory.annotation.Value")) {
            return values;
        }
        for (VariableDeclarator variable : unit.findAll(VariableDeclarator.class)) {
            ast.declarationAnnotations(variable)
                    .flatMap(JavaEventDataResolvedValues::valueExpression)
                    .map(Expression::toString)
                    .map(JavaEventDataResolvedValues::stripJavaString)
                    .map(raw -> resolveConfiguredString(raw, context))
                    .ifPresent(resolved -> values.put(variable.getNameAsString(), resolved));
        }
        unit.findAll(com.github.javaparser.ast.body.Parameter.class).forEach(parameter ->
                valueExpression(parameter)
                        .map(Expression::toString)
                        .map(JavaEventDataResolvedValues::stripJavaString)
                        .map(raw -> resolveConfiguredString(raw, context))
                        .ifPresent(resolved -> values.put(parameter.getNameAsString(), resolved)));
        return values;
    }

    static Optional<Expression> valueExpression(NodeWithAnnotations<?> node) {
        return annotation(node, "Value").flatMap(value -> value.isSingleMemberAnnotationExpr()
                ? Optional.of(value.asSingleMemberAnnotationExpr().getMemberValue())
                : annotationExpression(value, "value"));
    }

    static Map<String, String> collectQualifiers(
            JavaAstExtractionContext ast) {
        CompilationUnit unit = ast.unit();
        Map<String, String> qualifiers = new LinkedHashMap<>();
        if (!imports(unit, "org.springframework.beans.factory.annotation.Qualifier")) {
            return qualifiers;
        }
        for (VariableDeclarator variable : unit.findAll(VariableDeclarator.class)) {
            ast.declarationAnnotations(variable)
                    .flatMap(node -> annotation(node, "Qualifier"))
                    .filter(AnnotationExpr::isSingleMemberAnnotationExpr)
                    .map(annotation -> annotation.asSingleMemberAnnotationExpr().getMemberValue())
                    .filter(Expression::isStringLiteralExpr)
                    .map(expression -> expression.asStringLiteralExpr().asString())
                    .ifPresent(value -> qualifiers.put(variable.getNameAsString(), value));
        }
        unit.findAll(com.github.javaparser.ast.body.Parameter.class).forEach(
                parameter -> annotation(parameter, "Qualifier")
                        .filter(AnnotationExpr::isSingleMemberAnnotationExpr)
                        .map(annotation -> annotation.asSingleMemberAnnotationExpr().getMemberValue())
                        .filter(Expression::isStringLiteralExpr)
                        .map(expression -> expression.asStringLiteralExpr().asString())
                        .ifPresent(value -> qualifiers.put(parameter.getNameAsString(), value)));
        return qualifiers;
    }

    static ResolvedValue resolve(
            Expression expression,
            Map<String, String> constants,
            Map<String, ResolvedValue> configuredFields,
            Map<String, String> variableTypes,
            RepositoryAnalysisContext context) {
        if (expression instanceof StringLiteralExpr literal) {
            return resolveConfiguredString(literal.asString(), context);
        }
        if (expression instanceof TextBlockLiteralExpr literal) {
            return resolveConfiguredString(literal.getValue(), context);
        }
        if (expression instanceof NameExpr name) {
            if (configuredFields.containsKey(name.getNameAsString())) {
                return configuredFields.get(name.getNameAsString());
            }
            String value = constants.get(name.getNameAsString());
            return value == null ? ResolvedValue.unresolved(expression.toString()) : ResolvedValue.resolved(value);
        }
        if (expression instanceof FieldAccessExpr access) {
            String value = constants.get(access.getNameAsString());
            return value == null ? ResolvedValue.unresolved(expression.toString()) : ResolvedValue.resolved(value);
        }
        if (expression instanceof EnclosedExpr enclosed) {
            return resolve(enclosed.getInner(), constants, configuredFields, variableTypes, context);
        }
        if (expression instanceof CastExpr cast) {
            return resolve(cast.getExpression(), constants, configuredFields, variableTypes, context);
        }
        if (expression instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            ResolvedValue left = resolve(binary.getLeft(), constants, configuredFields, variableTypes, context);
            ResolvedValue right = resolve(binary.getRight(), constants, configuredFields, variableTypes, context);
            return (left.resolved() && right.resolved()
                    ? ResolvedValue.resolved(left.value() + right.value())
                    : ResolvedValue.unresolved(expression.toString())).with(left.inputs()).with(right.inputs());
        }
        if (expression instanceof MethodCallExpr call) {
            var inputs = new ArrayList<AnalysisInput>();
            String property = configurationPropertyPath(call, variableTypes, context, inputs);
            if (property != null) {
                return configuredProperty(property, context).with(inputs);
            }
            if (call.getNameAsString().equals("formatted") && call.getScope().isPresent()) {
                ResolvedValue format = resolve(
                        call.getScope().get(), constants, configuredFields, variableTypes, context);
                List<ResolvedValue> arguments = call.getArguments().stream()
                        .map(argument -> resolve(argument, constants, configuredFields, variableTypes, context))
                        .toList();
                inputs.addAll(format.inputs());
                arguments.forEach(argument -> inputs.addAll(argument.inputs()));
                if (format.resolved() && arguments.stream().allMatch(ResolvedValue::resolved)) {
                    try {
                        return ResolvedValue.resolved(format.value().formatted(
                                arguments.stream().map(ResolvedValue::value).toArray())).with(inputs);
                    } catch (RuntimeException ignored) {
                        return ResolvedValue.unresolved(expression.toString()).with(inputs);
                    }
                }
            }
            return ResolvedValue.unresolved(expression.toString()).with(inputs);
        }
        return ResolvedValue.unresolved(expression.toString());
    }

    static ResolvedValue resolveConstant(Expression expression, Map<String, String> constants) {
        return JavaAstExtractionContext.constantString(expression, constants)
                .map(ResolvedValue::resolved)
                .orElseGet(() ->
                        ResolvedValue.unresolved(expression.toString()));
    }

    static ResolvedValue resolveConfiguredString(
            String raw,
            RepositoryAnalysisContext context) {
        var inputs = new ArrayList<AnalysisInput>();
        Matcher matcher = PLACEHOLDER.matcher(raw);
        boolean unresolved = false;
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String key = canonicalProperty(matcher.group(1));
            var input = context.input(SpringConfigurationFileAnalyzer.PROPERTY, key);
            inputs.add(input);
            String replacement = context.configurationProperties().get(key);
            if (replacement == null && input.state() == AnalysisInput.State.MISSING) {
                replacement = matcher.group(2);
            }
            String safeReplacement = replacement == null
                    ? null
                    : ConfigurationSecurity.safeValue(key, replacement);
            if (safeReplacement == null) {
                unresolved = true;
                continue;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(safeReplacement));
        }
        matcher.appendTail(result);
        return (unresolved ? ResolvedValue.unresolved(raw) : ResolvedValue.resolved(result.toString())).with(inputs);
    }

    static ResolvedValue configuredProperty(
            String key,
            RepositoryAnalysisContext context) {
        String canonical = canonicalProperty(key);
        String value = context.configurationProperties().get(canonical);
        return (value == null ? ResolvedValue.unresolved("${" + canonical + "}") : ResolvedValue.resolved(value))
                .with(List.of(context.input(SpringConfigurationFileAnalyzer.PROPERTY, canonical)));
    }

    static String configurationPropertyPath(
            MethodCallExpr call,
            Map<String, String> variableTypes,
            RepositoryAnalysisContext context,
            List<AnalysisInput> inputs) {
        if (call.getArguments().isNonEmpty() || call.getScope().isEmpty()) {
            return null;
        }
        Expression scope = call.getScope().get();
        String prefix;
        if (scope instanceof NameExpr || scope instanceof FieldAccessExpr) {
            String type = simpleName(variableTypes.get(
                    JavaAstExtractionContext.scopeVariable(scope)));
            if (!type.isBlank()) {
                inputs.add(context.input(JavaEventDataFileAnalyzer.PREFIX, type));
            }
            prefix = context.configurationPropertyPrefixes().get(type);
        } else if (scope instanceof MethodCallExpr parent) {
            prefix = configurationPropertyPath(parent, variableTypes, context, inputs);
        } else {
            prefix = null;
        }
        if (prefix == null) {
            return null;
        }
        String member = configurationMember(call.getNameAsString());
        return prefix.isBlank() ? member : prefix + "." + member;
    }

    static ResolvedValue annotationValue(
            AnnotationExpr annotation,
            String primary,
            String fallback,
            Map<String, String> constants) {
        Optional<Expression> value = annotationExpression(annotation, primary, fallback);
        if (value.isEmpty() && annotation.isSingleMemberAnnotationExpr()) {
            value = Optional.of(annotation.asSingleMemberAnnotationExpr().getMemberValue());
        }
        return value.map(expression -> resolveConstant(expression, constants))
                .orElseGet(() -> ResolvedValue.unresolved(""));
    }

    static ResolvedValue configurationPrefix(
            AnnotationExpr annotation,
            Map<String, String> constants) {
        boolean declaresPrefix = annotation.isSingleMemberAnnotationExpr()
                || annotationExpression(annotation, "prefix", "value").isPresent();
        return declaresPrefix
                ? annotationValue(annotation, "prefix", "value", constants)
                : ResolvedValue.resolved("");
    }

    static String canonicalProperty(String value) {
        return SpringConfigurationFileAnalyzer.canonicalKey(value);
    }

    static String configurationMember(String methodName) {
        if (methodName.startsWith("get") && methodName.length() > 3) {
            return kebabCase(methodName.substring(3, 4).toLowerCase(java.util.Locale.ROOT) + methodName.substring(4));
        }
        if (methodName.startsWith("is") && methodName.length() > 2) {
            return kebabCase(methodName.substring(2, 3).toLowerCase(java.util.Locale.ROOT) + methodName.substring(3));
        }
        return kebabCase(methodName);
    }

    static String stripJavaString(String value) {
        String stripped = value.strip();
        return stripped.length() >= 2 && stripped.startsWith("\"") && stripped.endsWith("\"")
                ? stripped.substring(1, stripped.length() - 1)
                : stripped;
    }

    record ResolvedValue(String value, boolean resolved, List<AnalysisInput> inputs) {
        ResolvedValue with(List<AnalysisInput> additional) {
            var combined = new ArrayList<>(inputs);
            combined.addAll(additional);
            return new ResolvedValue(value, resolved, List.copyOf(combined));
        }

        static ResolvedValue resolved(String value) {
            return new ResolvedValue(value, true, List.of());
        }

        static ResolvedValue unresolved(String expression) {
            return new ResolvedValue(expression, false, List.of());
        }

        ResolvedValue asUnresolved() {
            return unresolved(value).with(inputs);
        }
    }
}
