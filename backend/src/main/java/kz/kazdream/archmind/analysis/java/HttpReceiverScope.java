package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.stmt.BlockStmt;
import java.util.List;
import java.util.Optional;

/** Lexical lookup for HTTP clients. Stop at unknown factories, mutation or an unproven alias. */
final class HttpReceiverScope {
    private static final String QUALIFIER = "org.springframework.beans.factory.annotation.Qualifier";
    private static final String VALUE = "org.springframework.beans.factory.annotation.Value";
    private final CompilationUnit unit;

    HttpReceiverScope(CompilationUnit unit) {
        this.unit = unit;
    }

    record Source(String base, String qualifier, boolean unsupported) {
        static Source unknown() {
            return new Source(null, null, true);
        }
    }

    boolean matches(String type, String qualified) {
        if (type.equals(qualified)) return true;
        if (!type.equals(qualified.substring(qualified.lastIndexOf('.') + 1))) return false;
        return JavaRestAstSupport.importsType(unit, qualified)
                && unit.getTypes().stream().noneMatch(t -> t.getNameAsString().equals(type))
                && unit.getImports().stream().noneMatch(i -> !i.isAsterisk()
                    && i.getNameAsString().endsWith("." + type) && !i.getNameAsString().equals(qualified));
    }

    String annotation(NodeWithAnnotations<?> node, String type) {
        return node.getAnnotations().stream().filter(a -> matches(a.getNameAsString(), type))
                .findFirst().map(a -> {
                    if (a.isSingleMemberAnnotationExpr()) return a.asSingleMemberAnnotationExpr().getMemberValue();
                    if (a.isNormalAnnotationExpr()) return a.asNormalAnnotationExpr().getPairs().stream()
                            .filter(p -> List.of("value", "name").contains(p.getNameAsString()))
                            .map(p -> p.getValue()).findFirst().orElse(null);
                    return null;
                }).filter(Expression::isStringLiteralExpr).map(e -> e.asStringLiteralExpr().asString()).orElse(null);
    }

    String value(Expression expression) {
        return value(expression, 0);
    }

    private String value(Expression expression, int depth) {
        if (depth >= 20) return null;
        if (expression.isStringLiteralExpr()) return expression.asStringLiteralExpr().asString();
        if (expression.isTextBlockLiteralExpr()) return expression.asTextBlockLiteralExpr().getValue();
        if (expression.isEnclosedExpr()) return value(expression.asEnclosedExpr().getInner(), depth + 1);
        if (expression instanceof BinaryExpr plus && plus.getOperator() == BinaryExpr.Operator.PLUS) {
            String left = value(plus.getLeft(), depth + 1);
            if (left == null) return null;
            String right = value(plus.getRight(), depth + 1);
            return right == null || left.length() + right.length() > 8192 ? null : left + right;
        }
        Node node = declaration(expression);
        if (node instanceof Parameter p) return annotation(p, VALUE);
        if (!(node instanceof VariableDeclarator variable)) return null;
        var parent = variable.getParentNode().orElseThrow();
        if (parent instanceof NodeWithAnnotations<?> annotated) {
            String placeholder = annotation(annotated, VALUE);
            if (placeholder != null) return placeholder;
        }
        if (parent instanceof FieldDeclaration field && !field.isFinal()
                && !JavaAstExtractionContext.ancestorOf(field, ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::isInterface).orElse(false)) return null;
        return initializer(expression).map(e -> value(e, depth + 1)).orElse(null);
    }

    Optional<Expression> initializer(Expression reference) {
        if (!(declaration(reference) instanceof VariableDeclarator variable)) return Optional.empty();
        if (variable.getInitializer().isEmpty() || mutated(variable)) return Optional.empty();
        return variable.getInitializer();
    }

    private boolean mutated(VariableDeclarator variable) {
        Node owner = variable.getParentNode().orElseThrow() instanceof FieldDeclaration
                ? JavaAstExtractionContext.ancestorOf(variable, ClassOrInterfaceDeclaration.class).orElse(null)
                : JavaAstExtractionContext.ancestorOf(variable, BlockStmt.class).orElse(null);
        String name = variable.getNameAsString();
        return owner == null || owner.findAll(AssignExpr.class).stream().anyMatch(a ->
                a.getTarget().toString().equals(name) || a.getTarget().toString().equals("this." + name));
    }

    String declaredType(Expression reference) {
        Node declared = declaration(reference);
        if (declared instanceof Parameter parameter) return parameter.getTypeAsString();
        return declared instanceof VariableDeclarator variable ? variable.getTypeAsString() : null;
    }

    private Node declaration(Expression ref) {
        boolean fieldOnly = ref instanceof FieldAccessExpr;
        String name;
        if (ref instanceof NameExpr simple) {
            name = simple.getNameAsString();
        } else if (ref instanceof FieldAccessExpr access && access.getScope().isThisExpr()) {
            name = access.getNameAsString();
        } else {
            return null;
        }
        Node child = ref;
        while (child.getParentNode().isPresent()) {
            Node parent = child.getParentNode().get();
            if (parent instanceof ClassOrInterfaceDeclaration owner) {
                return owner.getFieldByName(name).stream().flatMap(f -> f.getVariables().stream())
                        .filter(v -> v.getNameAsString().equals(name)).findFirst().orElse(null);
            }
            if (!fieldOnly) {
                if (parent instanceof BlockStmt block) {
                    for (var statement : block.getStatements()) {
                        if (statement == child) break;
                        if (statement.isExpressionStmt()
                                && statement.asExpressionStmt().getExpression() instanceof VariableDeclarationExpr local) {
                            for (var variable : local.getVariables()) {
                                if (variable.getNameAsString().equals(name)) return variable;
                            }
                        }
                    }
                } else if (parent instanceof CallableDeclaration<?> callable) {
                    var param = callable.getParameterByName(name);
                    if (param.isPresent()) return param.get();
                } else if (parent instanceof LambdaExpr lambda) {
                    for (var parameter : lambda.getParameters()) {
                        if (parameter.getNameAsString().equals(name)) return parameter;
                    }
                }
            }
            child = parent;
        }
        return null;
    }

    Optional<Source> source(Expression expression, String type) {
        return source(expression, type, 0);
    }

    private Optional<Source> source(Expression expression, String type, int depth) {
        if (depth > 16) return Optional.empty();
        if (expression instanceof MethodCallExpr call) {
            if (!type.equals(HttpBindingResolver.REST_TEMPLATE) && call.getNameAsString().equals("create") && factory(call, type)) {
                return Optional.of(new Source(call.getArguments().size() == 1 ? value(call.getArgument(0)) : null,
                        null, call.getArguments().size() > 1));
            }
            if (call.getNameAsString().equals("build") && call.getScope().isPresent()) {
                var builder = builderInitializer(call, type).orElse(call.getScope().get());
                String base = null;
                if (builder instanceof MethodCallExpr setting
                        && setting.getNameAsString().equals(type.equals(HttpBindingResolver.REST_TEMPLATE)
                                ? "rootUri" : "baseUrl")
                        && setting.getArguments().size() == 1 && setting.getScope().isPresent()) {
                    base = value(setting.getArgument(0));
                    builder = setting.getScope().get();
                }
                if (builder instanceof MethodCallExpr root && root.getNameAsString().equals("builder")
                        && root.getArguments().isEmpty() && factory(root, type)) {
                    return Optional.of(new Source(base, null, false));
                }
                if (type.equals(HttpBindingResolver.REST_CLIENT) && restBuilder(builder)) {
                    return Optional.of(Source.unknown());
                }
                if (type.equals(HttpBindingResolver.REST_TEMPLATE)
                        && builder.isObjectCreationExpr() && templateBuilder(builder.asObjectCreationExpr().getTypeAsString())) {
                    return Optional.of(new Source(base, null, false));
                }
            }
            return Optional.empty();
        }
        Node declared = declaration(expression);
        if (declared == null) return Optional.empty();
        String actual = declared instanceof Parameter p ? p.getTypeAsString()
                : ((VariableDeclarator) declared).getTypeAsString();
        boolean typed = matches(actual, type);
        if (!typed && !"var".equals(actual)) return Optional.empty();
        var init = initializer(expression);
        if (init.isPresent()) {
            var built = source(init.get(), type, depth + 1);
            return built.isPresent() || !typed ? built : Optional.of(Source.unknown());
        }
        if (!typed) return Optional.empty();
        if (declared instanceof VariableDeclarator variable && variable.getInitializer().isPresent()) {
            return Optional.of(Source.unknown());
        }
        if (declared instanceof VariableDeclarator field && field.getParentNode().orElseThrow() instanceof FieldDeclaration
                && mutated(field)) {
            var owner = JavaAstExtractionContext.ancestorOf(field, ClassOrInterfaceDeclaration.class).orElseThrow();
            var writes = owner.findAll(AssignExpr.class).stream().filter(a -> a.getTarget().toString()
                    .equals("this." + field.getNameAsString())).toList();
            if (owner.getConstructors().size() != 1 || writes.size() != 1
                    || !owner.getConstructors().getFirst().getBody().getStatements().stream()
                    .anyMatch(stmt -> stmt.isExpressionStmt() && stmt.asExpressionStmt().getExpression() == writes.getFirst())) {
                return Optional.of(Source.unknown());
            }
            return source(writes.getFirst().getValue(), type, depth + 1);
        }
        Node annotations = declared instanceof Parameter ? declared : declared.getParentNode().orElseThrow();
        String qualifier = annotations instanceof NodeWithAnnotations<?> annotated ? annotation(annotated, QUALIFIER) : null;
        if (qualifier != null && !qualifier.matches("[A-Za-z0-9._-]+")) return Optional.of(Source.unknown());
        return Optional.of(new Source(null, qualifier, false));
    }

    /** Spring builders are mutable. Only follow a local builder that has never escaped. */
    Optional<Expression> builderInitializer(Expression expression, String type) {
        if (type.equals(HttpBindingResolver.REST_TEMPLATE) || !(expression instanceof MethodCallExpr call)
                || !call.getNameAsString().equals("build")
                || !(call.getScope().orElse(null) instanceof NameExpr name)
                || !(declaration(name) instanceof VariableDeclarator local)
                || !(local.getParentNode().orElse(null) instanceof VariableDeclarationExpr)) {
            return Optional.empty();
        }
        String declared = local.getTypeAsString();
        if (!declared.equals("var") && !(declared.endsWith(".Builder")
                && matches(declared.substring(0, declared.length() - ".Builder".length()), type))) {
            return Optional.empty();
        }
        var block = JavaAstExtractionContext.ancestorOf(local, BlockStmt.class);
        if (block.isEmpty() || block.get().findAll(NameExpr.class).stream()
                .anyMatch(ref -> ref != name && ref.getNameAsString().equals(name.getNameAsString()))) {
            return Optional.empty();
        }
        return initializer(name);
    }

    private boolean restBuilder(Expression builder) {
        while (builder instanceof MethodCallExpr call && call.getScope().isPresent()) {
            if (call.getNameAsString().equals("builder") && factory(call, HttpBindingResolver.REST_CLIENT)) {
                return true;
            }
            builder = call.getScope().get();
        }
        var declared = declaredType(builder);
        return declared != null && declared.endsWith(".Builder")
                && matches(declared.substring(0, declared.length() - ".Builder".length()), HttpBindingResolver.REST_CLIENT);
    }

    private boolean templateBuilder(String type) {
        return matches(type, "org.springframework.boot.web.client.RestTemplateBuilder")
                || matches(type, "org.springframework.boot.restclient.RestTemplateBuilder");
    }

    private boolean factory(MethodCallExpr call, String type) {
        return call.getScope().filter(s -> matches(s.toString(), type) && declaration(s) == null).isPresent();
    }
}
