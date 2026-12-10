package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable string-constant lookup preserving Java field and callable scopes.
 */
final class JavaStringConstantScopes {

    private final Map<String, String> fields;
    private final Map<CallableDeclaration<?>, Map<String, String>> byCallable;

    private JavaStringConstantScopes(
            Map<String, String> fields,
            Map<CallableDeclaration<?>, Map<String, String>> byCallable) {
        this.fields = Map.copyOf(fields);
        this.byCallable = Collections.unmodifiableMap(byCallable);
    }

    static JavaStringConstantScopes create(CompilationUnit unit) {
        Map<String, String> fields = collectConstants(
                unit.findAll(FieldDeclaration.class).stream()
                        .flatMap(field -> field.getVariables().stream())
                        .toList(),
                Map.of());
        Map<CallableDeclaration<?>, Map<String, String>> byCallable =
                new IdentityHashMap<>();
        for (CallableDeclaration<?> callable
                : unit.findAll(CallableDeclaration.class)) {
            Map<String, String> scoped = new LinkedHashMap<>(fields);
            scoped.putAll(collectConstants(
                    callable.findAll(VariableDeclarator.class),
                    fields));
            byCallable.put(callable, Map.copyOf(scoped));
        }
        return new JavaStringConstantScopes(fields, byCallable);
    }

    Map<String, String> fields() {
        return fields;
    }

    Map<String, String> at(Node node) {
        return JavaAstExtractionContext.ancestorOf(
                        node,
                        CallableDeclaration.class)
                .map(callable -> (CallableDeclaration<?>) callable)
                .map(byCallable::get)
                .orElse(fields);
    }

    private static Map<String, String> collectConstants(
            List<VariableDeclarator> declarations,
            Map<String, String> inherited) {
        Map<String, String> constants = new LinkedHashMap<>(inherited);
        Map<String, String> declared = new LinkedHashMap<>();
        boolean changed;
        do {
            changed = false;
            for (VariableDeclarator variable : declarations) {
                if (variable.getInitializer().isEmpty()
                        || !variable.getType().asString().equals("String")) {
                    continue;
                }
                Optional<String> value = JavaAstExtractionContext.constantString(
                        variable.getInitializer().get(),
                        constants).filter(candidate ->
                        !candidate.contains("${"));
                if (value.isPresent()
                        && !declared.containsKey(variable.getNameAsString())) {
                    declared.put(
                            variable.getNameAsString(),
                            value.get());
                    constants.put(
                            variable.getNameAsString(),
                            value.get());
                    changed = true;
                }
            }
        } while (changed);
        return Map.copyOf(declared);
    }
}
