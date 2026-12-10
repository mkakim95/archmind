package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpression;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.imports;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.methodSymbolKey;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedMethodName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.resolve;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.analyzeSqlObservation;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.Expression;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Extracts native SQL declared by Spring Data JPA repositories. */
final class NativeSqlCapabilityExtractor
        implements JavaEventDataCapabilityExtractor {

    @Override
    public void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts) {
        analyzeNativeQueries(
                input.ast(),
                input.ast().stringConstants().fields(),
                input.configuredFields(),
                input.repositoryContext(),
                facts);
    }

    private void analyzeNativeQueries(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            Map<String, ResolvedValue> configuredFields,
            RepositoryAnalysisContext context,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        if (!imports(
                unit,
                "org.springframework.data.jpa.repository.Query")) {
            return;
        }
        for (MethodDeclaration method
                : unit.findAll(MethodDeclaration.class)) {
            annotation(method, "Query").ifPresent(query -> {
                boolean nativeQuery =
                        annotationExpression(query, "nativeQuery")
                                .map(Expression::toString)
                                .map("true"::equals)
                                .orElse(false);
                if (!nativeQuery) {
                    return;
                }
                Optional<Expression> queryExpression =
                        annotationExpression(query, "value", "name");
                if (queryExpression.isEmpty()
                        && query.isSingleMemberAnnotationExpr()) {
                    queryExpression = Optional.of(query
                            .asSingleMemberAnnotationExpr()
                            .getMemberValue());
                }
                ResolvedValue sql = queryExpression
                        .map(expression -> resolve(
                                expression,
                                constants,
                                configuredFields,
                                variableTypes,
                                context))
                        .orElseGet(() ->
                                ResolvedValue.unresolved("<native-query>"));
                String symbolKey =
                        methodSymbolKey(unit, method, "native-query");
                AnalyzedEvidence queryEvidence = evidence(
                        file,
                        ast.line(query, true),
                        ast.line(query, false),
                        sql.resolved() ? 0.95 : 0.5,
                        "native-query:" + symbolKey);
                analyzeSqlObservation(
                        file,
                        symbolKey,
                        qualifiedMethodName(unit, method),
                        "JPA_NATIVE_QUERY",
                        sql,
                        DatabaseTableFacts.primaryIdentity(context),
                        context,
                        queryEvidence,
                        facts);
            });
        }
    }
}
