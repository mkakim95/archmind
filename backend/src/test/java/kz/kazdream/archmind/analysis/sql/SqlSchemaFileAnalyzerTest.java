package kz.kazdream.archmind.analysis.sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SqlSchemaFileAnalyzerTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID REPOSITORY_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String COMMIT = "c".repeat(40);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SqlSchemaFileAnalyzer analyzer = new SqlSchemaFileAnalyzer();

    @Test
    void selectsSchemaFilesOnly() {
        assertThat(analyzer.name()).isEqualTo("sql-schema");
        assertThat(analyzer.version()).isEqualTo("1.2.0");
        assertThat(analyzer.supports(input("src/main/resources/db/migration/V1__init.sql"))).isTrue();
        assertThat(analyzer.supports(input("src/main/java/fixtures/Resource.java"))).isFalse();
    }

    @Test
    void readsDeclaredTablesAndForeignKeysWithTheIdentityQueryAnalyzersUse() throws Exception {
        FileAnalysisResult result = analyzer.analyze(schemaFile(), postgresContext());

        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.DATABASE_TABLE)
                .extracting(node -> node.stableKey())
                .containsExactlyInAnyOrder(
                        "database-table:POSTGRESQL:sample:app:resource",
                        "database-table:POSTGRESQL:sample:app:resource_item",
                        "database-table:POSTGRESQL:sample:app:resource_audit");
        assertThat(result.relations())
                .allMatch(relation -> relation.type() == RelationType.REFERENCES_TABLE)
                .extracting(relation -> relation.source().stableKey() + "->" + relation.target().stableKey())
                .containsExactlyInAnyOrder(
                        "database-table:POSTGRESQL:sample:app:resource_item"
                                + "->database-table:POSTGRESQL:sample:app:resource",
                        "database-table:POSTGRESQL:sample:app:resource_audit"
                                + "->database-table:POSTGRESQL:sample:app:resource",
                        "database-table:POSTGRESQL:sample:app:resource_item"
                                + "->database-table:POSTGRESQL:sample:app:resource_audit");
    }

    @Test
    void recordsColumnsPrimaryKeysAndConstraintNames() throws Exception {
        FileAnalysisResult result = analyzer.analyze(schemaFile(), postgresContext());

        JsonNode resource = attributes(result, "database-table:POSTGRESQL:sample:app:resource");
        assertThat(columns(resource.get("columns"))).containsExactly("id", "reference", "status");
        assertThat(columns(resource.get("primaryKey"))).containsExactly("id");
        assertThat(resource.get("origin").asString()).isEqualTo("SQL_SCHEMA");
        JsonNode definition = resource.get("definition");
        assertThat(definition.get("source").asString()).isEqualTo("SQL_DDL");
        assertThat(definition.get("authority").asString()).isEqualTo("DECLARED");
        assertThat(definition.get("ddl").asString())
                .startsWith("CREATE TABLE IF NOT EXISTS app.resource")
                .contains("status        VARCHAR(16) NOT NULL DEFAULT 'NEW'")
                .endsWith(";");
        assertThat(definition.get("columns").valueStream()
                .map(column -> column.get("databaseType").asString())
                .toList())
                .containsExactly("BIGSERIAL", "VARCHAR(64)", "VARCHAR(16)");
        JsonNode id = definition.get("columns").get(0);
        assertThat(id.get("name").asString()).isEqualTo("id");
        assertThat(id.get("nameResolved").asBoolean()).isTrue();
        assertThat(id.get("nullable").asBoolean()).isFalse();
        assertThat(id.get("primaryKey").asBoolean()).isTrue();
        assertThat(id.get("generated").asBoolean()).isTrue();
        assertThat(definition.get("columns").get(1).get("nullable").asBoolean()).isFalse();

        JsonNode resourceItem = attributes(result, "database-table:POSTGRESQL:sample:app:resource_item");
        assertThat(columns(resourceItem.get("primaryKey"))).containsExactly("id");

        var foreignKey = result.relations().stream()
                .filter(relation -> relation.source().stableKey().endsWith("resource_item"))
                .filter(relation -> relation.target().stableKey().endsWith(":resource"))
                .findFirst().orElseThrow();
        JsonNode relationAttributes = JSON.readTree(foreignKey.attributesJson());
        assertThat(columns(relationAttributes.get("columns"))).containsExactly("resource_id");
        assertThat(columns(relationAttributes.get("referencedColumns"))).containsExactly("id");
        assertThat(columns(relationAttributes.get("constraints"))).containsExactly("fk_resource_item_resource");
    }

    @Test
    void keepsTablesUnqualifiedWhenNoDatabaseIsConfigured() {
        FileAnalysisResult result = analyzer.analyze(new IndexingFileInput(
                SERVICE_ID, REPOSITORY_ID, "main", "schema.sql", COMMIT,
                "CREATE TABLE audit_log (id BIGINT PRIMARY KEY);"));

        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.DATABASE_TABLE)
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.stableKey()).isEqualTo("database-table:UNRESOLVED:::audit_log");
                    assertThat(node.displayName()).isEqualTo("audit_log");
                });
        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.DATABASE)
                .isEmpty();
    }

    @Test
    void preservesMultiWordAndParameterizedDatabaseTypesWithoutDefaultExpressions() {
        FileAnalysisResult result = analyzer.analyze(new IndexingFileInput(
                SERVICE_ID,
                REPOSITORY_ID,
                "main",
                "schema.sql",
                COMMIT,
                """
                        CREATE TABLE app.measurement (
                            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                            amount NUMERIC(19, 4) NULL,
                            recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
                        );
                        """),
                postgresContext());

        JsonNode definition = attributes(
                result, "database-table:POSTGRESQL:sample:app:measurement").get("definition");
        assertThat(definition.get("columns").valueStream()
                .map(column -> column.get("databaseType").asString())
                .toList())
                .containsExactly("UUID", "NUMERIC(19, 4)", "TIMESTAMP WITH TIME ZONE");
        assertThat(definition.get("ddl").asString())
                .contains("DEFAULT gen_random_uuid()")
                .doesNotContain("gen_random_uuid() UUID");
    }

    @Test
    void omitsOversizedExactDdlWithoutTruncatingStructuredColumns() {
        String prefix = "CREATE TABLE app.bounded (id BIGINT)";
        String atLimit = prefix
                + " ".repeat(SqlSchemaFileAnalyzer.MAX_EXACT_DDL_CHARACTERS - prefix.length() - 1)
                + ";";
        String overLimit = prefix
                + " ".repeat(SqlSchemaFileAnalyzer.MAX_EXACT_DDL_CHARACTERS - prefix.length())
                + ";";

        JsonNode bounded = attributes(
                analyzer.analyze(input("bounded.sql", atLimit), postgresContext()),
                "database-table:POSTGRESQL:sample:app:bounded")
                .get("definition");
        assertThat(bounded.get("ddl").asString()).hasSize(SqlSchemaFileAnalyzer.MAX_EXACT_DDL_CHARACTERS);
        assertThat(bounded.has("ddlOmitted")).isFalse();

        JsonNode omitted = attributes(
                analyzer.analyze(input("oversized.sql", overLimit), postgresContext()),
                "database-table:POSTGRESQL:sample:app:bounded")
                .get("definition");
        assertThat(omitted.has("ddl")).isFalse();
        assertThat(omitted.get("ddlOmitted").asBoolean()).isTrue();
        assertThat(omitted.get("columns").valueStream()
                .map(column -> column.get("name").asString() + ":" + column.get("databaseType").asString())
                .toList())
                .containsExactly("id:BIGINT");
    }

    private static JsonNode attributes(FileAnalysisResult result, String stableKey) {
        return JSON.readTree(result.nodes().stream()
                .filter(node -> node.stableKey().equals(stableKey))
                .findFirst().orElseThrow()
                .attributesJson());
    }

    private static List<String> columns(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    private static RepositoryAnalysisContext postgresContext() {
        return new RepositoryAnalysisContext(
                Map.of("spring.datasource.url", "jdbc:postgresql://localhost:5432/sample"),
                Map.of(),
                Map.of());
    }

    private static IndexingFileInput schemaFile() throws IOException {
        return new IndexingFileInput(
                SERVICE_ID, REPOSITORY_ID, "main",
                "src/main/resources/db/migration/V1__resources.sql", COMMIT,
                fixture("analysis/schema/resource-schema.sql"));
    }

    private static IndexingFileInput input(String path) {
        return new IndexingFileInput(SERVICE_ID, REPOSITORY_ID, "main", path, COMMIT, "");
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(SERVICE_ID, REPOSITORY_ID, "main", path, COMMIT, content);
    }

    private static String fixture(String path) throws IOException {
        try (InputStream input = SqlSchemaFileAnalyzerTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing fixture " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
