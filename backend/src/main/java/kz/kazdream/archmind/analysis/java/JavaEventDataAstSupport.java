package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** AST annotation, import, and stable-name helpers for Java event/data capabilities. */
final class JavaEventDataAstSupport {

    private JavaEventDataAstSupport() {
    }

    static Optional<AnnotationExpr> annotation(NodeWithAnnotations<?> node, String name) {
        return node.getAnnotations().stream()
                .filter(annotation -> simpleName(annotation.getNameAsString()).equals(name))
                .findFirst();
    }

    static List<Expression> annotationExpressions(AnnotationExpr annotation, String... names) {
        for (String name : names) {
            Optional<Expression> expression = annotationExpression(annotation, name);
            if (expression.isPresent()) {
                Expression value = expression.get();
                return value instanceof ArrayInitializerExpr array
                        ? List.copyOf(array.getValues())
                        : List.of(value);
            }
        }
        if (annotation.isSingleMemberAnnotationExpr()) {
            Expression value = annotation.asSingleMemberAnnotationExpr().getMemberValue();
            return value instanceof ArrayInitializerExpr array ? List.copyOf(array.getValues()) : List.of(value);
        }
        return List.of();
    }

    static Optional<Expression> annotationExpression(AnnotationExpr annotation, String... names) {
        if (!annotation.isNormalAnnotationExpr()) {
            return Optional.empty();
        }
        Set<String> requested = new LinkedHashSet<>(List.of(names));
        return annotation.asNormalAnnotationExpr().getPairs().stream()
                .filter(pair -> requested.contains(pair.getNameAsString()))
                .map(pair -> pair.getValue())
                .findFirst();
    }

    static boolean imports(CompilationUnit unit, String qualifiedName) {
        return unit.getImports().stream()
                .anyMatch(imported -> imported.getNameAsString().equals(qualifiedName)
                        || imported.isAsterisk()
                        && qualifiedName.startsWith(imported.getNameAsString() + "."));
    }

    static boolean importsPrefix(CompilationUnit unit, String prefix) {
        return unit.getImports().stream()
                .anyMatch(imported -> imported.getNameAsString().startsWith(prefix)
                        || imported.isAsterisk()
                        && prefix.startsWith(imported.getNameAsString() + "."));
    }

    static boolean importsPersistence(CompilationUnit unit) {
        return importsPrefix(unit, "jakarta.persistence.") || importsPrefix(unit, "javax.persistence.");
    }

    static List<TypeDeclaration<?>> topLevelAndNestedTypes(CompilationUnit unit) {
        List<TypeDeclaration<?>> types = new ArrayList<>();
        unit.findAll(TypeDeclaration.class).forEach(types::add);
        return List.copyOf(types);
    }

    static List<String> boundMembers(TypeDeclaration<?> declaration) {
        if (declaration instanceof RecordDeclaration record) {
            return record.getParameters().stream().map(parameter -> kebabCase(parameter.getNameAsString())).toList();
        }
        return declaration.getFields().stream()
                .flatMap(field -> field.getVariables().stream())
                .map(variable -> kebabCase(variable.getNameAsString()))
                .toList();
    }

    static String qualifiedTypeName(CompilationUnit unit, TypeDeclaration<?> declaration) {
        String packageName = unit.getPackageDeclaration().map(value -> value.getNameAsString() + ".").orElse("");
        return packageName + declaration.getNameAsString();
    }

    static String qualifiedMethodName(CompilationUnit unit, MethodDeclaration method) {
        String owner = JavaAstExtractionContext.ancestorOf(
                        method,
                        TypeDeclaration.class)
                .map(TypeDeclaration::getNameAsString)
                .orElse("<unknown>");
        String packageName = unit.getPackageDeclaration().map(value -> value.getNameAsString() + ".").orElse("");
        return packageName + owner + "#" + method.getNameAsString();
    }

    static String qualifiedCallName(CompilationUnit unit, MethodCallExpr call) {
        return JavaAstExtractionContext.ancestorOf(
                        call,
                        MethodDeclaration.class)
                .map(method -> qualifiedMethodName(unit, method) + ":" + call.getNameAsString())
                .orElseGet(() -> enclosingTypeName(call) + ":" + call.getNameAsString());
    }

    static String methodSymbolKey(CompilationUnit unit, MethodDeclaration method, String prefix) {
        return RestAnalysisSupport.boundedKey(prefix + ":", qualifiedMethodName(unit, method));
    }

    static String callSiteKey(CompilationUnit unit, MethodCallExpr call, String prefix) {
        return RestAnalysisSupport.boundedKey(
                prefix + ":",
                qualifiedCallName(unit, call) + ":"
                        + JavaAstExtractionContext.lineOf(call, true));
    }

    static String enclosingTypeName(Node node) {
        return JavaAstExtractionContext.ancestorOf(node, TypeDeclaration.class)
                .map(TypeDeclaration::getNameAsString)
                .orElse("");
    }

    static String simpleName(String value) {
        if (value == null) {
            return "";
        }
        String withoutGeneric = value.split("<", 2)[0];
        int separator = Math.max(withoutGeneric.lastIndexOf('.'), withoutGeneric.lastIndexOf('$'));
        return separator < 0 ? withoutGeneric : withoutGeneric.substring(separator + 1);
    }

    static String kebabCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }
}
