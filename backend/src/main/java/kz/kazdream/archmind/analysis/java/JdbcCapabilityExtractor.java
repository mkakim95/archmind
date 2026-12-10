package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.callSiteKey;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.enclosingTypeName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.importsPrefix;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedCallName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.simpleName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.resolve;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.JDBC_READ_METHODS;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.JDBC_TYPES;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.JDBC_WRITE_METHODS;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.analyzeSqlObservation;
import static kz.kazdream.archmind.analysis.java.JavaSqlObservations.containsClickHouse;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.util.Map;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts.DatabaseIdentity;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Extracts Spring JDBC and ClickHouse JDBC query capabilities. */
final class JdbcCapabilityExtractor
        implements JavaEventDataCapabilityExtractor {

    @Override
    public void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts) {
        analyzeJdbcCalls(
                input.ast(),
                input.configuredFields(),
                input.qualifiers(),
                input.repositoryContext(),
                facts);
    }

    private void analyzeJdbcCalls(
            JavaAstExtractionContext ast,
            Map<String, ResolvedValue> configuredFields,
            Map<String, String> qualifiers,
            RepositoryAnalysisContext context,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        Map<String, String> variableTypes = ast.variableTypes();
        if (!importsPrefix(unit, "org.springframework.jdbc.")) {
            return;
        }
        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            String method = call.getNameAsString();
            if (!JDBC_READ_METHODS.contains(method)
                    && !JDBC_WRITE_METHODS.contains(method)
                    && !method.equals("execute")) {
                continue;
            }
            String receiver = call.getScope()
                    .map(JavaAstExtractionContext::scopeVariable)
                    .orElse("");
            String receiverType = variableTypes.get(receiver);
            if (receiverType == null
                    || !JDBC_TYPES.contains(simpleName(receiverType))) {
                continue;
            }
            ResolvedValue sql = call.getArguments().isEmpty()
                    ? ResolvedValue.unresolved("<missing-sql>")
                    : resolve(
                    call.getArgument(0),
                    ast.stringConstants().at(call),
                    configuredFields,
                    variableTypes,
                    context);
            String symbolKey =
                    callSiteKey(unit, call, "jdbc-query");
            AnalyzedEvidence queryEvidence = evidence(
                    file,
                    ast.line(call, true),
                    ast.line(call, false),
                    sql.resolved() ? 0.95 : 0.5,
                    "jdbc-query:" + symbolKey);
            boolean clickHouse = containsClickHouse(receiver)
                    || containsClickHouse(qualifiers.get(receiver))
                    || containsClickHouse(enclosingTypeName(call));
            DatabaseIdentity database = clickHouse
                    ? DatabaseTableFacts.configuredIdentity(
                    context,
                    "CLICKHOUSE",
                    "clickhouse")
                    : DatabaseTableFacts.primaryIdentity(context);
            analyzeSqlObservation(
                    file,
                    symbolKey,
                    qualifiedCallName(unit, call),
                    clickHouse ? "CLICKHOUSE_JDBC" : "SPRING_JDBC",
                    sql,
                    database,
                    context,
                    queryEvidence,
                    facts);
        }
    }
}
