package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/**
 * Immutable per-file AST snapshot shared by Java capability extractors.
 *
 * <p>The parsed tree is treated as read-only. Derived lookup maps are copied so
 * individual extractors cannot change the view observed by later extractors.
 */
record JavaAstExtractionContext(
        IndexingFileInput file,
        CompilationUnit unit,
        Map<String, String> variableTypes,
        JavaStringConstantScopes stringConstants) {

    JavaAstExtractionContext {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(unit, "unit");
        variableTypes = Map.copyOf(variableTypes);
        Objects.requireNonNull(stringConstants, "stringConstants");
    }

    static JavaAstExtractionContext create(
            IndexingFileInput file,
            CompilationUnit unit) {
        Map<String, String> types = new LinkedHashMap<>();
        unit.findAll(VariableDeclarator.class)
                .forEach(variable -> types.put(
                        variable.getNameAsString(),
                        variable.getType().asString()));
        unit.findAll(Parameter.class)
                .forEach(parameter -> types.put(
                        parameter.getNameAsString(),
                        parameter.getType().asString()));
        return new JavaAstExtractionContext(
                file,
                unit,
                types,
                JavaStringConstantScopes.create(unit));
    }

    int line(Node node, boolean start) {
        return lineOf(node, start);
    }

    static int lineOf(Node node, boolean start) {
        return node.getRange()
                .map(range -> start ? range.begin.line : range.end.line)
                .orElse(1);
    }

    <T extends Node> Optional<T> ancestor(Node node, Class<T> type) {
        return ancestorOf(node, type);
    }

    static <T extends Node> Optional<T> ancestorOf(
            Node node,
            Class<T> type) {
        Node current = node.getParentNode().orElse(null);
        while (current != null) {
            if (type.isInstance(current)) {
                return Optional.of(type.cast(current));
            }
            current = current.getParentNode().orElse(null);
        }
        return Optional.empty();
    }

    Optional<NodeWithAnnotations<?>> declarationAnnotations(VariableDeclarator variable) {
        Node declaration = variable.getParentNode().orElse(null);
        if (declaration instanceof FieldDeclaration field) {
            return Optional.of(field);
        }
        if (declaration instanceof VariableDeclarationExpr local) {
            return Optional.of(local);
        }
        return Optional.empty();
    }

    static String scopeVariable(Expression scope) {
        return scope instanceof FieldAccessExpr access
                ? access.getNameAsString()
                : scope.toString();
    }

    static Optional<String> constantString(
            Expression expression,
            Map<String, String> constants) {
        if (expression instanceof StringLiteralExpr literal) {
            return Optional.of(literal.asString());
        }
        if (expression instanceof TextBlockLiteralExpr literal) {
            return Optional.of(literal.getValue());
        }
        if (expression instanceof NameExpr name) {
            return Optional.ofNullable(constants.get(name.getNameAsString()));
        }
        if (expression instanceof FieldAccessExpr access) {
            return Optional.ofNullable(constants.get(access.getNameAsString()));
        }
        if (expression instanceof BinaryExpr binary
                && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            Optional<String> left = constantString(
                    binary.getLeft(),
                    constants);
            Optional<String> right = constantString(
                    binary.getRight(),
                    constants);
            if (left.isPresent() && right.isPresent()) {
                return Optional.of(left.get() + right.get());
            }
        }
        return Optional.empty();
    }
}
