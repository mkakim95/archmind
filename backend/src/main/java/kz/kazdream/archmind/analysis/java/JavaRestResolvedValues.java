package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.expr.Expression;
import java.util.Optional;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;

final class JavaRestResolvedValues {
    private JavaRestResolvedValues() {}

    static StringValue expressionValue(Expression expression, HttpBindingResolver bindings) {
        return Optional.ofNullable(bindings.value(expression))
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
