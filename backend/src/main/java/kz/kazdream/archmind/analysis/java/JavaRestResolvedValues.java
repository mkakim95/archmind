package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import java.util.LinkedHashMap;
import java.util.Map;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;

/** Static string collection and unresolved-value identity for Java REST capabilities. */
final class JavaRestResolvedValues {

    private JavaRestResolvedValues() {
    }

    static Map<String, String> collectStaticStrings(CompilationUnit unit) {
        Map<String, String> constants = new LinkedHashMap<>();
        boolean changed;
        do {
            changed = false;
            for (VariableDeclarator variable : unit.findAll(VariableDeclarator.class)) {
                if (variable.getInitializer().isEmpty()
                        || !isFinalVariable(variable)
                        || constants.containsKey(variable.getNameAsString())) {
                    continue;
                }
                StringValue value = expressionValue(variable.getInitializer().get(), constants);
                if (value.resolved()) {
                    constants.put(variable.getNameAsString(), value.value());
                    changed = true;
                }
            }
        } while (changed);
        return Map.copyOf(constants);
    }

    private static boolean isFinalVariable(VariableDeclarator variable) {
        Node declaration = variable.getParentNode().orElse(null);
        if (declaration instanceof FieldDeclaration field) {
            return field.isFinal()
                    || JavaAstExtractionContext.ancestorOf(
                            field,
                            ClassOrInterfaceDeclaration.class)
                    .map(ClassOrInterfaceDeclaration::isInterface)
                    .orElse(false);
        }
        return declaration instanceof VariableDeclarationExpr local && local.isFinal();
    }

    static StringValue expressionValue(Expression expression, Map<String, String> constants) {
        return JavaAstExtractionContext.constantString(expression, constants)
                .map(StringValue::ofLiteral)
                .orElseGet(() -> {
                    String raw = expression.toString();
                    return StringValue.unresolved(
                            "{unresolved:"
                                    + AnalyzerPipeline.sha256(raw)
                                    .substring(0, 12)
                                    + "}");
                });
    }

    record StringValue(String value, boolean resolved) {

        static StringValue ofLiteral(String value) {
            return new StringValue(value, !RestAnalysisSupport.containsPlaceholder(value));
        }

        static StringValue resolved(String value) {
            return new StringValue(value, true);
        }

        static StringValue unresolved(String value) {
            return new StringValue(value, false);
        }
    }
}
