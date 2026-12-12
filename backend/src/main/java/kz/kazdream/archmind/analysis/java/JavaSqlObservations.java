package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaDatabaseFacts.addTableFacts;
import static kz.kazdream.archmind.analysis.java.JavaDatabaseFacts.addTableRelation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts.DatabaseIdentity;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Parses and emits SQL observations for native-query and JDBC capabilities. */
final class JavaSqlObservations {

    static final Set<String> JDBC_READ_METHODS = Set.of(
            "query", "queryForObject", "queryForList", "queryForMap", "queryForRowSet", "queryForStream");
    static final Set<String> JDBC_WRITE_METHODS = Set.of("update", "batchUpdate");
    static final Set<String> JDBC_TYPES = Set.of(
            "JdbcTemplate", "NamedParameterJdbcTemplate", "JdbcOperations", "NamedParameterJdbcOperations");

    private static final Pattern SQL_OPERATION = Pattern.compile(
            "(?is)^\\s*(?:/\\*.*?\\*/\\s*)*(SELECT|INSERT|UPDATE|DELETE)\\b");
    private static final Pattern SELECT_TABLE = Pattern.compile(
            "(?is)\\b(?:FROM|JOIN)\\s+([`\"A-Za-z_][`\"A-Za-z0-9_$.]*)(?!\\s*\\()");
    private static final Pattern INSERT_TABLE = Pattern.compile(
            "(?is)\\bINSERT\\s+INTO\\s+([`\"A-Za-z_][`\"A-Za-z0-9_$.]*)");
    private static final Pattern UPDATE_TABLE = Pattern.compile(
            "(?is)\\bUPDATE\\s+([`\"A-Za-z_][`\"A-Za-z0-9_$.]*)");
    private static final Pattern DELETE_TABLE = Pattern.compile(
            "(?is)\\bDELETE\\s+FROM\\s+([`\"A-Za-z_][`\"A-Za-z0-9_$.]*)");

    private JavaSqlObservations() {
    }

    static void analyzeSqlObservation(
            IndexingFileInput file,
            String symbolKey,
            String displayName,
            String access,
            ResolvedValue sql,
            DatabaseIdentity database,
            RepositoryAnalysisContext context,
            AnalyzedEvidence queryEvidence,
            JavaAnalysisCollector facts) {
        queryEvidence = queryEvidence.withInputs(sql.inputs()).withInputs(database.inputs());
        Optional<SqlStatement> statement = sql.resolved() ? parseSql(sql.value()) : Optional.empty();
        facts.addNode(new AnalyzedNode(
                NodeType.CODE_SYMBOL,
                symbolKey,
                RestAnalysisSupport.displayName(displayName),
                AnalysisJson.object(linkedAttributes(
                        "kind", "DATABASE_QUERY",
                        "qualifiedName", displayName,
                        "access", access,
                        "databaseType", database.type(),
                        "database", database.name(),
                        "sqlResolved", sql.resolved(),
                        "operation", statement.map(SqlStatement::operation).orElse(null),
                        "tables", statement.map(SqlStatement::tables).orElse(List.of()),
                        "unresolvedExpression", sql.resolved() ? null : sql.value(),
                        "owningServiceId", file.serviceId().toString())),
                queryEvidence));
        if (statement.isEmpty()) {
            return;
        }
        for (String identifier : statement.get().tables()) {
            DatabaseTableMapping mapping = DatabaseTableFacts.mapping(database, identifier);
            AnalyzedNode table = addTableFacts(file, mapping, queryEvidence, context, facts);
            RelationType relationType = "SELECT".equals(statement.get().operation())
                    ? RelationType.READS_TABLE
                    : RelationType.WRITES_TABLE;
            addTableRelation(
                    relationType, symbolKey, table, access, statement.get().operation(), queryEvidence, facts);
        }
    }

    static Optional<SqlStatement> parseSql(String sql) {
        if (sql == null || sql.contains("%s") || sql.contains("${") || sql.contains("#{")) {
            return Optional.empty();
        }
        Matcher operationMatcher = SQL_OPERATION.matcher(sql);
        if (!operationMatcher.find()) {
            return Optional.empty();
        }
        String operation = operationMatcher.group(1).toUpperCase(Locale.ROOT);
        Pattern tablePattern = switch (operation) {
            case "SELECT" -> SELECT_TABLE;
            case "INSERT" -> INSERT_TABLE;
            case "UPDATE" -> UPDATE_TABLE;
            case "DELETE" -> DELETE_TABLE;
            default -> throw new IllegalStateException("unsupported SQL operation " + operation);
        };
        LinkedHashSet<String> tables = new LinkedHashSet<>();
        Matcher tableMatcher = tablePattern.matcher(sql);
        while (tableMatcher.find()) {
            String table = DatabaseTableFacts.normalizeIdentifier(tableMatcher.group(1));
            if (DatabaseTableFacts.reliableIdentifier(table)) {
                tables.add(table);
            }
        }
        return tables.isEmpty() ? Optional.empty() : Optional.of(new SqlStatement(operation, List.copyOf(tables)));
    }

    static boolean containsClickHouse(String value) {
        return value != null && value.toLowerCase(Locale.ROOT).contains("clickhouse");
    }

    record SqlStatement(String operation, List<String> tables) {
    }
}
