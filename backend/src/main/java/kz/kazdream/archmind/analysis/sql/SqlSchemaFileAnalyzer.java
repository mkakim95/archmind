package kz.kazdream.archmind.analysis.sql;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.support.AnalysisEvidence;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.AnalysisKeys;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts.DatabaseIdentity;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import kz.kazdream.archmind.indexing.domain.analysis.SemanticChunkCandidate;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.springframework.stereotype.Component;

/**
 * Reads table declarations and the foreign keys between them from SQL schema
 * files. Tables carry the same identity the query analyzers produce, so a table
 * a service reads and the same table a migration declares are one node.
 */
@Component
public final class SqlSchemaFileAnalyzer implements FileAnalyzer.EvidenceBased {

    static final String ANALYZER_NAME = "sql-schema";
    static final String VERSION = "1.2.0";
    static final int MAX_EXACT_DDL_CHARACTERS = 32_000;

    private static final String IDENTIFIER = "[A-Za-z_\"`][A-Za-z0-9_$.\"`]*";
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?is)\\bCREATE\\s+(?:(?:GLOBAL|LOCAL)\\s+)?(?:(?:TEMP|TEMPORARY|UNLOGGED)\\s+)?TABLE\\s+"
                    + "(?:IF\\s+NOT\\s+EXISTS\\s+)?(" + IDENTIFIER + ")\\s*\\(");
    private static final Pattern ALTER_TABLE_FOREIGN_KEY = Pattern.compile(
            "(?is)\\bALTER\\s+TABLE\\s+(?:(?:ONLY|IF\\s+EXISTS)\\s+)?(" + IDENTIFIER + ")\\s+ADD\\s+"
                    + "(?:CONSTRAINT\\s+(" + IDENTIFIER + ")\\s+)?FOREIGN\\s+KEY\\s*\\(([^)]*)\\)\\s*"
                    + "REFERENCES\\s+(" + IDENTIFIER + ")\\s*(?:\\(([^)]*)\\))?");
    private static final Pattern TABLE_FOREIGN_KEY = Pattern.compile(
            "(?is)^\\s*(?:CONSTRAINT\\s+(" + IDENTIFIER + ")\\s+)?FOREIGN\\s+KEY\\s*\\(([^)]*)\\)\\s*"
                    + "REFERENCES\\s+(" + IDENTIFIER + ")\\s*(?:\\(([^)]*)\\))?");
    private static final Pattern COLUMN_REFERENCES = Pattern.compile(
            "(?is)^\\s*(" + IDENTIFIER + ")\\s+.*?\\bREFERENCES\\s+(" + IDENTIFIER + ")\\s*"
                    + "(?:\\(([^)]*)\\))?");
    private static final Pattern COLUMN_DEFINITION = Pattern.compile(
            "(?is)^\\s*(" + IDENTIFIER + ")\\s+(.+?)\\s*$");
    private static final Pattern PRIMARY_KEY = Pattern.compile(
            "(?is)^\\s*(?:CONSTRAINT\\s+" + IDENTIFIER + "\\s+)?PRIMARY\\s+KEY\\s*\\(([^)]*)\\)");
    private static final Pattern INLINE_PRIMARY_KEY = Pattern.compile("(?is)\\bPRIMARY\\s+KEY\\b");
    private static final Pattern NOT_NULL = Pattern.compile("(?is)\\bNOT\\s+NULL\\b");
    private static final Pattern EXPLICIT_NULL = Pattern.compile("(?is)\\bNULL\\b");
    private static final Pattern GENERATED = Pattern.compile("(?is)\\b(?:GENERATED|IDENTITY)\\b");
    private static final Set<String> CONSTRAINT_KEYWORDS = Set.of(
            "CONSTRAINT", "PRIMARY", "FOREIGN", "UNIQUE", "CHECK", "EXCLUDE", "LIKE");
    private static final List<String> COLUMN_MODIFIERS = List.of(
            "NOT NULL",
            "PRIMARY KEY",
            "CONSTRAINT",
            "DEFAULT",
            "UNIQUE",
            "REFERENCES",
            "CHECK",
            "COLLATE",
            "GENERATED",
            "IDENTITY",
            "COMMENT",
            "CODEC",
            "TTL",
            "MATERIALIZED",
            "ALIAS",
            "NULL");

    @Override
    public String name() {
        return ANALYZER_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        return file.path().toLowerCase(Locale.ROOT).endsWith(".sql");
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        return analyze(file, RepositoryAnalysisContext.empty());
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file, RepositoryAnalysisContext context) {
        DatabaseIdentity database = DatabaseTableFacts.primaryIdentity(context);
        SchemaFacts facts = new SchemaFacts();
        for (SqlScript.Statement statement : SqlScript.statements(file.content())) {
            readCreateTable(file, database, statement, facts);
            readAlterTable(file, database, statement, facts);
        }
        return facts.result();
    }

    private void readCreateTable(
            IndexingFileInput file,
            DatabaseIdentity database,
            SqlScript.Statement statement,
            SchemaFacts facts) {
        Matcher matcher = CREATE_TABLE.matcher(statement.text());
        if (!matcher.find()) {
            return;
        }
        String identifier = DatabaseTableFacts.normalizeIdentifier(matcher.group(1));
        if (!DatabaseTableFacts.reliableIdentifier(identifier)) {
            return;
        }
        String body = SqlScript.parenthesizedBody(statement.text(), matcher.end() - 1);
        if (body == null) {
            return;
        }
        String sourceBody = statement.sourceText()
                .substring(matcher.end(), matcher.end() + body.length());
        int declarationLine = SqlScript.lineOf(statement.text(), matcher.start(), statement.startLine());
        AnalyzedEvidence evidence = evidence(
                file, declarationLine, statement.endLine(), 1.0, "create-table:" + identifier)
                .withInputs(database.inputs());
        List<ColumnDefinition> columnDefinitions = new ArrayList<>();
        List<String> primaryKey = new ArrayList<>();
        List<ForeignKey> foreignKeys = new ArrayList<>();
        for (SqlScript.Item item : SqlScript.topLevelItems(body, sourceBody)) {
            readColumn(item, columnDefinitions, primaryKey);
            readPrimaryKey(item.text(), primaryKey);
            readForeignKey(item.text(), database, foreignKeys);
        }
        List<String> columns = columnDefinitions.stream().map(ColumnDefinition::name).toList();
        List<Map<String, Object>> structuredColumns = columnDefinitions.stream()
                .map(column -> column.attributes(primaryKey.contains(column.name())))
                .toList();
        Map<String, Object> definition = new LinkedHashMap<>();
        definition.put("source", "SQL_DDL");
        definition.put("authority", "DECLARED");
        definition.put("columns", structuredColumns);
        String exactDdl = statement.sourceText().substring(matcher.start()).strip();
        if (exactDdl.length() <= MAX_EXACT_DDL_CHARACTERS) {
            definition.put("ddl", exactDdl);
        } else {
            definition.put("ddlOmitted", true);
        }
        DatabaseTableMapping mapping = DatabaseTableFacts.mapping(database, identifier);
        Map<String, Object> tableAttributes = new LinkedHashMap<>();
        tableAttributes.put("origin", "SQL_SCHEMA");
        String tableNamespace = database.namespaceKey();
        tableAttributes.put("databaseNamespace", tableNamespace);
        tableAttributes.put("columns", List.copyOf(columns));
        tableAttributes.put("primaryKey", List.copyOf(primaryKey));
        tableAttributes.put("definition", definition);
        facts.addTable(
                DatabaseTableFacts.tableNode(
                        file.serviceId(),
                        mapping,
                        tableAttributes,
                        evidence),
                file,
                mapping,
                evidence);
        for (ForeignKey foreignKey : foreignKeys) {
            facts.addForeignKey(file, mapping, foreignKey, tableNamespace, evidence);
        }
    }

    private void readAlterTable(
            IndexingFileInput file,
            DatabaseIdentity database,
            SqlScript.Statement statement,
            SchemaFacts facts) {
        Matcher matcher = ALTER_TABLE_FOREIGN_KEY.matcher(statement.text());
        while (matcher.find()) {
            String identifier = DatabaseTableFacts.normalizeIdentifier(matcher.group(1));
            String target = DatabaseTableFacts.normalizeIdentifier(matcher.group(4));
            if (!DatabaseTableFacts.reliableIdentifier(identifier)
                    || !DatabaseTableFacts.reliableIdentifier(target)) {
                continue;
            }
            int line = SqlScript.lineOf(statement.text(), matcher.start(), statement.startLine());
            AnalyzedEvidence evidence = evidence(
                    file, line, statement.endLine(), 1.0, "alter-table-foreign-key:" + identifier + "->" + target)
                    .withInputs(database.inputs());
            DatabaseTableMapping mapping = DatabaseTableFacts.mapping(database, identifier);
            facts.addTable(
                    DatabaseTableFacts.tableNode(
                            file.serviceId(), mapping,
                            attributes("origin", "SQL_SCHEMA", database.namespaceKey()), evidence),
                    file,
                    mapping,
                    evidence);
            facts.addForeignKey(
                    file,
                    mapping,
                    new ForeignKey(
                            normalizeConstraint(matcher.group(2)),
                            columnList(matcher.group(3)),
                            DatabaseTableFacts.mapping(database, target),
                            columnList(matcher.group(5))),
                    database.namespaceKey(),
                    evidence);
        }
    }

    private void readColumn(
            SqlScript.Item item,
            List<ColumnDefinition> columns,
            List<String> primaryKey) {
        Matcher definition = COLUMN_DEFINITION.matcher(item.text());
        if (!definition.find()) {
            return;
        }
        String column = DatabaseTableFacts.normalizeIdentifier(definition.group(1));
        if (CONSTRAINT_KEYWORDS.contains(column.toUpperCase(Locale.ROOT))) {
            return;
        }
        String scrubbedRemainder = definition.group(2);
        String sourceRemainder = item.sourceText()
                .substring(definition.start(2), definition.end(2));
        String databaseType = databaseType(scrubbedRemainder, sourceRemainder);
        if (databaseType.isBlank()) {
            return;
        }
        boolean inlinePrimaryKey = INLINE_PRIMARY_KEY.matcher(item.text()).find();
        if (inlinePrimaryKey) {
            primaryKey.add(column);
        }
        Boolean nullable = NOT_NULL.matcher(item.text()).find()
                ? Boolean.FALSE
                : EXPLICIT_NULL.matcher(item.text()).find() ? Boolean.TRUE : null;
        boolean generated = GENERATED.matcher(item.text()).find()
                || databaseType.toUpperCase(Locale.ROOT).matches(".*\\b(?:BIG|SMALL)?SERIAL\\b.*");
        columns.add(new ColumnDefinition(
                column, databaseType, nullable, inlinePrimaryKey, generated));
    }

    private static String databaseType(String scrubbed, String source) {
        int depth = 0;
        char quote = '\0';
        for (int index = 0; index < scrubbed.length(); index++) {
            char current = scrubbed.charAt(index);
            if (quote != '\0') {
                if (current == quote) {
                    quote = '\0';
                }
                continue;
            }
            if (current == '"' || current == '`') {
                quote = current;
                continue;
            }
            if (current == '(') {
                depth++;
                continue;
            }
            if (current == ')') {
                depth--;
                continue;
            }
            if (depth != 0 || index > 0 && !Character.isWhitespace(scrubbed.charAt(index - 1))) {
                continue;
            }
            for (String modifier : COLUMN_MODIFIERS) {
                if (startsWithKeyword(scrubbed, index, modifier)) {
                    return source.substring(0, index).strip();
                }
            }
        }
        return source.strip();
    }

    private static boolean startsWithKeyword(String value, int offset, String keyword) {
        if (!value.regionMatches(true, offset, keyword, 0, keyword.length())) {
            return false;
        }
        int after = offset + keyword.length();
        return after >= value.length()
                || !Character.isLetterOrDigit(value.charAt(after))
                        && value.charAt(after) != '_';
    }

    private void readPrimaryKey(String item, List<String> primaryKey) {
        Matcher matcher = PRIMARY_KEY.matcher(item);
        if (matcher.find()) {
            primaryKey.addAll(columnList(matcher.group(1)));
        }
    }

    private void readForeignKey(String item, DatabaseIdentity database, List<ForeignKey> foreignKeys) {
        Matcher tableConstraint = TABLE_FOREIGN_KEY.matcher(item);
        if (tableConstraint.find()) {
            String target = DatabaseTableFacts.normalizeIdentifier(tableConstraint.group(3));
            if (DatabaseTableFacts.reliableIdentifier(target)) {
                foreignKeys.add(new ForeignKey(
                        normalizeConstraint(tableConstraint.group(1)),
                        columnList(tableConstraint.group(2)),
                        DatabaseTableFacts.mapping(database, target),
                        columnList(tableConstraint.group(4))));
            }
            return;
        }
        Matcher columnConstraint = COLUMN_REFERENCES.matcher(item);
        if (!columnConstraint.find()) {
            return;
        }
        String column = DatabaseTableFacts.normalizeIdentifier(columnConstraint.group(1));
        String target = DatabaseTableFacts.normalizeIdentifier(columnConstraint.group(2));
        if (CONSTRAINT_KEYWORDS.contains(column.toUpperCase(Locale.ROOT))
                || !DatabaseTableFacts.reliableIdentifier(target)) {
            return;
        }
        foreignKeys.add(new ForeignKey(
                null,
                List.of(column),
                DatabaseTableFacts.mapping(database, target),
                columnList(columnConstraint.group(3))));
    }

    private static String normalizeConstraint(String value) {
        return value == null ? null : DatabaseTableFacts.normalizeIdentifier(value);
    }

    private static List<String> columnList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(DatabaseTableFacts::normalizeIdentifier)
                .filter(column -> !column.isBlank())
                .toList();
    }

    private static AnalyzedEvidence evidence(
            IndexingFileInput file,
            int startLine,
            int endLine,
            double confidence,
            String discriminator) {
        int firstLine = Math.max(1, startLine);
        return AnalysisEvidence.forFile(
                ANALYZER_NAME,
                VERSION,
                file.path(),
                firstLine,
                Math.max(firstLine, endLine),
                confidence,
                discriminator);
    }

    private record ForeignKey(
            String constraint,
            List<String> columns,
            DatabaseTableMapping target,
            List<String> referencedColumns) {}

    private record ColumnDefinition(
            String name,
            String databaseType,
            Boolean nullable,
            boolean primaryKey,
            boolean generated) {

        Map<String, Object> attributes(boolean tablePrimaryKey) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("name", name);
            attributes.put("nameResolved", true);
            attributes.put("databaseType", databaseType);
            if (nullable != null) {
                attributes.put("nullable", tablePrimaryKey ? false : nullable);
            } else if (tablePrimaryKey) {
                attributes.put("nullable", false);
            }
            attributes.put("primaryKey", primaryKey || tablePrimaryKey);
            attributes.put("generated", generated);
            return attributes;
        }
    }

    /**
     * Collects one node per table and one relation per referencing table pair.
     * A pair collapses because the knowledge store keeps a single edge for each
     * source, target and relation type.
     */
    private static final class SchemaFacts {

        private final Map<String, AnalyzedNode> nodes = new LinkedHashMap<>();
        private final Map<String, AnalyzedRelation> relations = new LinkedHashMap<>();
        private final Map<String, LinkedHashSet<String>> referenceColumns = new LinkedHashMap<>();
        private final Map<String, LinkedHashSet<String>> referenceConstraints = new LinkedHashMap<>();

        void addTable(
                AnalyzedNode table,
                IndexingFileInput file,
                DatabaseTableMapping mapping,
                AnalyzedEvidence evidence) {
            nodes.merge(table.stableKey(), table, SchemaFacts::richer);
            AnalyzedNode database = DatabaseTableFacts.databaseNode(file.serviceId(), mapping, evidence);
            if (database != null) {
                nodes.putIfAbsent(database.stableKey(), database);
            }
        }

        void addForeignKey(
                IndexingFileInput file,
                DatabaseTableMapping source,
                ForeignKey foreignKey,
                String databaseNamespace,
                AnalyzedEvidence evidence) {
            AnalyzedNode target = DatabaseTableFacts.tableNode(
                    file.serviceId(),
                    foreignKey.target(),
                    attributes("origin", "SQL_SCHEMA", databaseNamespace),
                    evidence);
            nodes.merge(target.stableKey(), target, SchemaFacts::richer);
            String sourceKey = DatabaseTableFacts.tableKey(source);
            String pair = sourceKey + "->" + target.stableKey();
            referenceColumns.computeIfAbsent(pair, key -> new LinkedHashSet<>())
                    .addAll(foreignKey.columns());
            if (foreignKey.constraint() != null) {
                referenceConstraints.computeIfAbsent(pair, key -> new LinkedHashSet<>())
                        .add(foreignKey.constraint());
            }
            relations.put(pair, new AnalyzedRelation(
                    RelationType.REFERENCES_TABLE,
                    AnalysisKeys.boundedKey("references:", pair),
                    new NodeReference(NodeType.DATABASE_TABLE, sourceKey),
                    target.reference(),
                    AnalysisJson.object(Map.of(
                            "columns", List.copyOf(referenceColumns.get(pair)),
                            "referencedColumns", foreignKey.referencedColumns(),
                            "constraints", List.copyOf(
                                    referenceConstraints.getOrDefault(pair, new LinkedHashSet<>())),
                            "origin", "SQL_SCHEMA",
                            "verified", true)),
                    evidence));
        }

        FileAnalysisResult result() {
            return new FileAnalysisResult(
                    List.copyOf(nodes.values()),
                    List.copyOf(relations.values()),
                    List.<SemanticChunkCandidate>of());
        }

        /** A declaration that listed columns beats a mention that only named the table. */
        private static AnalyzedNode richer(AnalyzedNode existing, AnalyzedNode candidate) {
            return Objects.toString(existing.attributesJson(), "").contains("\"columns\"")
                    ? existing
                    : candidate;
        }
    }

    private static Map<String, Object> attributes(
            String key, String value, String databaseNamespace) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(key, value);
        attributes.put("databaseNamespace", databaseNamespace);
        return attributes;
    }
}
