package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.type.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** AST annotation, type, and stable-name helpers for Java REST capabilities. */
final class JavaRestAstSupport {

    private static final Set<String> CONTROLLER_ANNOTATIONS = Set.of("RestController", "Controller");

    private JavaRestAstSupport() {
    }

    static boolean isController(
            CompilationUnit unit,
            ClassOrInterfaceDeclaration declaration) {
        if (!hasAnyAnnotation(declaration, CONTROLLER_ANNOTATIONS)) {
            return false;
        }
        return importsType(unit, "org.springframework.web.bind.annotation.RestController")
                || importsType(unit, "org.springframework.stereotype.Controller")
                || declaration.getAnnotations().stream()
                .map(annotation -> annotation.getNameAsString())
                .anyMatch(name -> name.equals("org.springframework.web.bind.annotation.RestController")
                        || name.equals("org.springframework.stereotype.Controller"));
    }

    static boolean importsType(CompilationUnit unit, String qualifiedType) {
        int separator = qualifiedType.lastIndexOf('.');
        String packageName = qualifiedType.substring(0, separator);
        return unit.getImports().stream()
                .filter(importDeclaration -> !importDeclaration.isStatic())
                .anyMatch(importDeclaration -> importDeclaration.getNameAsString().equals(qualifiedType)
                        || importDeclaration.isAsterisk()
                        && importDeclaration.getNameAsString().equals(packageName));
    }

    static boolean hasAnyAnnotation(
            NodeWithAnnotations<?> declaration,
            Collection<String> annotationNames) {
        return declaration.getAnnotations().stream()
                .map(annotation -> annotation.getName().getIdentifier())
                .anyMatch(annotationNames::contains);
    }

    static Set<String> variablesOfType(Map<String, String> variableTypes, String simpleType) {
        Set<String> variables = new LinkedHashSet<>();
        variableTypes.forEach((name, type) -> {
            if (type.equals(simpleType) || type.endsWith("." + simpleType)) {
                variables.add(name);
            }
        });
        return Set.copyOf(variables);
    }

    static String requestType(MethodDeclaration method) {
        return method.getParameters().stream()
                .filter(parameter -> hasAnyAnnotation(parameter, Set.of("RequestBody")))
                .map(parameter -> parameter.getType().toString())
                .findFirst()
                .orElse("none");
    }

    static String unwrapType(Type type) {
        if (!type.isClassOrInterfaceType()) {
            return type.toString();
        }
        var classType = type.asClassOrInterfaceType();
        if (classType.getTypeArguments().isPresent()
                && Set.of("ResponseEntity", "HttpEntity", "Mono", "Flux", "CompletionStage", "CompletableFuture")
                .contains(classType.getNameAsString())) {
            return classType.getTypeArguments().get().get(0).toString();
        }
        return type.toString();
    }

    static String methodSymbolKey(
            CompilationUnit unit,
            ClassOrInterfaceDeclaration declaration,
            MethodDeclaration method) {
        String parameters = method.getParameters().stream()
                .map(parameter -> parameter.getType().toString())
                .reduce((left, right) -> left + "," + right)
                .orElse("");
        return RestAnalysisSupport.boundedKey(
                "code:",
                qualifiedTypeName(unit, declaration) + "#" + method.getNameAsString()
                        + "(" + parameters + ")");
    }

    static String qualifiedMethodName(
            CompilationUnit unit,
            ClassOrInterfaceDeclaration declaration,
            MethodDeclaration method) {
        return qualifiedTypeName(unit, declaration) + "#" + method.getNameAsString();
    }

    private static String qualifiedTypeName(
            CompilationUnit unit,
            ClassOrInterfaceDeclaration declaration) {
        String packageName = unit.getPackageDeclaration()
                .map(packageDeclaration -> packageDeclaration.getNameAsString() + ".")
                .orElse("");
        List<String> names = new ArrayList<>();
        Node current = declaration;
        while (current instanceof ClassOrInterfaceDeclaration type) {
            names.addFirst(type.getNameAsString());
            current = type.getParentNode().orElse(null);
        }
        return packageName + String.join("$", names);
    }

    static int declarationLine(MethodDeclaration method) {
        return method.getName().getRange()
                .map(range -> range.end.line)
                .orElseGet(() ->
                        JavaAstExtractionContext.lineOf(method, true));
    }

    static String rootName(Expression expression) {
        if (expression instanceof NameExpr name) {
            return name.getNameAsString();
        }
        if (expression instanceof FieldAccessExpr field) {
            return field.getNameAsString();
        }
        if (expression instanceof MethodCallExpr call && call.getScope().isPresent()) {
            return rootName(call.getScope().get());
        }
        return "";
    }
}
