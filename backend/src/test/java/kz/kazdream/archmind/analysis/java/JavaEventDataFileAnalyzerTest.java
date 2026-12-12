package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.SourceTextFileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class JavaEventDataFileAnalyzerTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID REPOSITORY_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String COMMIT = "c".repeat(40);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void preservesExternalIdentityAndCapabilityResultOrder() throws Exception {
        SpringConfigurationFileAnalyzer configuration = new SpringConfigurationFileAnalyzer();
        JavaEventDataFileAnalyzer analyzer = new JavaEventDataFileAnalyzer();
        IndexingFileInput config = input(
                SERVICE_ID, "src/main/resources/application.yml", fixture("analysis/events/application-analysis.yml"));
        IndexingFileInput database = input(
                SERVICE_ID, "src/main/java/fixtures/DatabaseFixture.java", fixture("analysis/events/DatabaseFixture.java"));
        RepositoryAnalysisContext context = new AnalyzerPipeline(List.of(configuration, analyzer))
                .prepareContext(List.of(config, database));

        assertThat(analyzer.name()).isEqualTo("java-event-data");
        assertThat(analyzer.version()).isEqualTo("2.0.0");
        assertThat(new AnalyzerPipeline(List.of(analyzer)).parserVersion(database))
                .isEqualTo("java-event-data@2.0.0");

        FileAnalysisResult result = analyzer.analyze(database, context);
        assertThat(AnalyzerPipeline.sha256(result.toString()))
                .isEqualTo("b4051dbc3ee5d51306a224e143ccf3c09d38a99094c8ef56f84badb49b6d4a05");

        assertThat(result.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .map(JavaEventDataFileAnalyzerTest::capability)
                .toList())
                .containsExactly(
                        "JPA_ENTITY",
                        "JPA_ENTITY",
                        "JPA_REPOSITORY",
                        "DATABASE_QUERY:JPA_NATIVE_QUERY",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:SPRING_JDBC",
                        "DATABASE_QUERY:CLICKHOUSE_JDBC");
    }

    @Test
    void resolvesKafkaTopicsGroupsEventsAndSuppressesDynamicRelations() throws Exception {
        SpringConfigurationFileAnalyzer configuration = new SpringConfigurationFileAnalyzer();
        JavaEventDataFileAnalyzer java = new JavaEventDataFileAnalyzer();
        List<IndexingFileInput> files = List.of(
                input(SERVICE_ID, "src/main/resources/application.yml", fixture("analysis/events/application-analysis.yml")),
                input(SERVICE_ID, "src/main/java/fixtures/OrderPublisherFixture.java",
                        fixture("analysis/events/OrderPublisherFixture.java")),
                input(OTHER_SERVICE_ID, "src/main/java/fixtures/OrderConsumerFixture.java",
                        fixture("analysis/events/OrderConsumerFixture.java")));
        RepositoryAnalysisContext context = new AnalyzerPipeline(List.of(configuration, java))
                .prepareContext(files);

        FileAnalysisResult publisher = java.analyze(files.get(1), context);
        FileAnalysisResult consumer = java.analyze(files.get(2), context);
        assertThat(AnalyzerPipeline.sha256(publisher.toString()))
                .isEqualTo("01b9c85fbb689c89b8072d173b2ff9dba8a0cf6057470fa1ac512a57a391ab70");
        assertThat(AnalyzerPipeline.sha256(consumer.toString()))
                .isEqualTo("ebcd0472ccd714eea82444a51c68e2906352627c2d1cfee59820339090e9f6c3");

        assertThat(publisher.relations())
                .filteredOn(relation -> relation.type() == RelationType.PRODUCES_EVENT)
                .extracting(relation -> relation.target().stableKey())
                .containsExactlyInAnyOrder(
                        "kafka-topic:orders.created",
                        "kafka-topic:orders.audit",
                        "kafka-topic:orders.default",
                        "kafka-topic:orders.raw");
        assertThat(consumer.relations())
                .filteredOn(relation -> relation.type() == RelationType.CONSUMES_EVENT)
                .singleElement()
                .satisfies(relation -> {
                    assertThat(relation.target().stableKey()).isEqualTo("kafka-topic:orders.created");
                    JsonNode attributes = JSON.readTree(relation.attributesJson());
                    assertThat(attributes.get("consumerGroup").asString()).isEqualTo("order-indexer");
                    assertThat(attributes.get("eventClass").asString()).isEqualTo("OrderCreatedEvent");
                });
        var dynamicProducer = publisher.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .filter(node -> node.attributesJson().contains("dynamicTopic"))
                .findFirst().orElseThrow();
        assertThat(dynamicProducer.evidence().confidence()).isEqualTo(0.55);
        assertThat(publisher.nodes())
                .filteredOn(node -> node.type() == NodeType.KAFKA_EVENT)
                .isNotEmpty();
        var patternConsumer = consumer.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .filter(node -> node.attributesJson().contains("\"topicPattern\":true"))
                .findFirst().orElseThrow();
        JsonNode patternAttributes = JSON.readTree(patternConsumer.attributesJson());
        assertThat(patternAttributes.get("topicResolved").asBoolean()).isFalse();
        assertThat(patternConsumer.evidence().confidence()).isEqualTo(0.55);

        var consumerRelation = consumer.relations().stream()
                .filter(relation -> relation.type() == RelationType.CONSUMES_EVENT)
                .findFirst().orElseThrow();
        assertThat(consumerRelation.evidence().startLine()).isEqualTo(7);
        assertThat(consumerRelation.evidence().endLine()).isEqualTo(10);
    }

    @Test
    void extractsJpaJdbcNativeSqlAndClickHouseReadWriteFacts() throws Exception {
        SpringConfigurationFileAnalyzer configuration = new SpringConfigurationFileAnalyzer();
        JavaEventDataFileAnalyzer java = new JavaEventDataFileAnalyzer();
        IndexingFileInput config = input(
                SERVICE_ID, "src/main/resources/application.yml", fixture("analysis/events/application-analysis.yml"));
        IndexingFileInput database = input(
                SERVICE_ID, "src/main/java/fixtures/DatabaseFixture.java", fixture("analysis/events/DatabaseFixture.java"));
        List<IndexingFileInput> files = List.of(config, database);
        RepositoryAnalysisContext context = new AnalyzerPipeline(List.of(configuration, java))
                .prepareContext(files);

        FileAnalysisResult result = java.analyze(database, context);

        assertThat(result.relations())
                .filteredOn(relation -> relation.type() == RelationType.READS_TABLE)
                .hasSize(5);
        assertThat(result.relations())
                .filteredOn(relation -> relation.type() == RelationType.WRITES_TABLE)
                .hasSize(4);
        assertThat(result.relations().stream()
                .map(relation -> {
                    try {
                        return relation.type() + ":" + JSON.readTree(relation.attributesJson())
                                .path("operation").asString();
                    } catch (Exception exception) {
                        throw new AssertionError(exception);
                    }
                }).toList())
                .contains(
                        "READS_TABLE:SELECT",
                        "WRITES_TABLE:INSERT",
                        "WRITES_TABLE:UPDATE",
                        "WRITES_TABLE:DELETE");
        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.DATABASE_TABLE)
                .anySatisfy(node -> {
                    assertThat(node.attributesJson()).contains("POSTGRESQL", "sales", "orders");
                    JsonNode attributes = JSON.readTree(node.attributesJson());
                    if ("orders".equals(attributes.path("table").asString())
                            && "sales".equals(attributes.path("schema").asString())) {
                        assertThat(attributes.path("schemaQualified").asBoolean()).isTrue();
                        assertThat(attributes.path("databaseNamespace").asText())
                                .matches("[0-9a-f]{64}");
                    }
                })
                .anySatisfy(node -> assertThat(node.attributesJson())
                        .contains("POSTGRESQL", "sales", "report"))
                .anySatisfy(node -> assertThat(node.attributesJson())
                        .contains("CLICKHOUSE", "packet", "calls"));
        var runtimeNamedEntity = result.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .filter(node -> node.attributesJson().contains("RuntimeNamedEntity"))
                .findFirst().orElseThrow();
        JsonNode entityAttributes = JSON.readTree(runtimeNamedEntity.attributesJson());
        assertThat(entityAttributes.get("tableResolved").asBoolean()).isFalse();
        assertThat(entityAttributes.get("unresolvedReason").asString())
                .isEqualTo("RUNTIME_NAMING_STRATEGY");
        var dynamicQuery = result.nodes().stream()
                .filter(node -> node.type() == NodeType.CODE_SYMBOL)
                .filter(node -> node.attributesJson().contains("formatted(table)"))
                .findFirst().orElseThrow();
        assertThat(JSON.readTree(dynamicQuery.attributesJson()).get("sqlResolved").asBoolean()).isFalse();
        assertThat(dynamicQuery.evidence().confidence()).isEqualTo(0.5);
        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.DATABASE)
                .extracting(node -> node.displayName())
                .contains("orders", "packet");
        JsonNode definition = jpaDefinition(result, "fixtures.OrderEntity");
        assertThat(definition.get("authority").asString()).isEqualTo("MAPPED");
        assertThat(definition.get("entity").asString()).isEqualTo("fixtures.OrderEntity");
        assertThat(definition.get("columns").valueStream()
                .map(column -> column.get("name").asString())
                .toList())
                .containsExactly("order_id", "status_code", "externalReference", "customer_id")
                .doesNotContain("lines", "address", "total");
        JsonNode idColumn = definition.get("columns").get(0);
        assertThat(idColumn.get("columnDefinition").asString()).isEqualTo("BIGINT");
        assertThat(idColumn.has("databaseType")).isFalse();
        assertThat(idColumn.get("javaType").asString()).isEqualTo("Long");
        assertThat(idColumn.get("nullable").asBoolean()).isFalse();
        assertThat(idColumn.get("primaryKey").asBoolean()).isTrue();
        assertThat(idColumn.get("generated").asBoolean()).isTrue();
        JsonNode statusColumn = definition.get("columns").get(1);
        assertThat(statusColumn.get("columnDefinition").asString()).isEqualTo("VARCHAR(32)");
        assertThat(statusColumn.has("databaseType")).isFalse();
        JsonNode implicitColumn = definition.get("columns").get(2);
        assertThat(implicitColumn.get("nameResolved").asBoolean()).isFalse();
        assertThat(implicitColumn.has("databaseType")).isFalse();
        assertThat(implicitColumn.has("columnDefinition")).isFalse();
        JsonNode joinColumn = definition.get("columns").get(3);
        assertThat(joinColumn.get("nameResolved").asBoolean()).isTrue();
        assertThat(joinColumn.get("nullable").asBoolean()).isFalse();
        assertThat(joinColumn.has("databaseType")).isFalse();
        assertThat(joinColumn.has("columnDefinition")).isFalse();
    }

    @Test
    void omitsUnsupportedJpaPropertyAccessAndSecondaryTableColumns() throws Exception {
        JavaEventDataFileAnalyzer analyzer = new JavaEventDataFileAnalyzer();
        IndexingFileInput fixture = input(
                SERVICE_ID,
                "src/main/java/fixtures/JpaSchemaSafetyFixture.java",
                fixture("analysis/events/JpaSchemaSafetyFixture.java"));

        FileAnalysisResult result = analyzer.analyze(fixture, RepositoryAnalysisContext.empty());

        assertThat(jpaDefinition(result, "fixtures.SecondaryMappedEntity")
                .get("columns").valueStream()
                .map(column -> column.get("name").asString())
                .toList())
                .containsExactly("id")
                .doesNotContain("description", "owner_id");
        assertThat(jpaDefinition(result, "fixtures.MethodPropertyAccessEntity")
                .get("columns").isEmpty()).isTrue();
        assertThat(jpaDefinition(result, "fixtures.ExplicitPropertyAccessEntity")
                .get("columns").isEmpty()).isTrue();
        assertThat(jpaDefinition(result, "fixtures.InheritedPropertyAccessEntity")
                .get("columns").isEmpty()).isTrue();
        assertThat(jpaDefinition(result, "fixtures.ExplicitInheritedFieldAccessEntity")
                .get("columns").valueStream()
                .map(column -> column.get("name").asString())
                .toList())
                .containsExactly("confirmed_field");
    }

    @Test
    void resolvesEachQueryFromTheScopeThatDeclaresIt() throws Exception {
        JavaEventDataFileAnalyzer java = new JavaEventDataFileAnalyzer();
        IndexingFileInput queries = input(
                SERVICE_ID, "src/main/java/fixtures/ScopedSqlQueries.java",
                fixture("analysis/events/ScopedSqlFixture.java"));
        RepositoryAnalysisContext context = new RepositoryAnalysisContext(
                Map.of("spring.datasource.url", "jdbc:postgresql://localhost:5432/sample"),
                Map.of(),
                Map.of());

        FileAnalysisResult result = java.analyze(queries, context);

        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.CODE_SYMBOL)
                .extracting(JavaEventDataFileAnalyzerTest::queryOperation)
                .containsExactly("insertResource:INSERT", "findResource:SELECT", "purgeAudit:DELETE");
        assertThat(result.relations())
                .extracting(relation -> relation.type() + ":" + relation.target().stableKey())
                .containsExactlyInAnyOrder(
                        "WRITES_TABLE:database-table:POSTGRESQL:sample:app:resource",
                        "READS_TABLE:database-table:POSTGRESQL:sample:app:resource",
                        "WRITES_TABLE:database-table:POSTGRESQL:sample:app:resource_audit");
    }

    @Test
    void pipelineBuildsCrossFileContextBeforeAnalysis() throws Exception {
        AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(
                new SourceTextFileAnalyzer(),
                new SpringConfigurationFileAnalyzer(),
                new JavaEventDataFileAnalyzer()));
        List<IndexingFileInput> files = List.of(
                input(SERVICE_ID, "src/main/resources/application.yml", fixture("analysis/events/application-analysis.yml")),
                input(SERVICE_ID, "src/main/java/fixtures/OrderPublisherFixture.java",
                        fixture("analysis/events/OrderPublisherFixture.java")));

        RepositoryAnalysisContext context = pipeline.prepareContext(files);
        FileAnalysisResult result = pipeline.analyze(files.get(1), context);

        assertThat(result.relations())
                .filteredOn(relation -> relation.type() == RelationType.PRODUCES_EVENT)
                .hasSize(4);
        assertThat(result.nodes())
                .filteredOn(node -> node.type() == NodeType.CODE_SYMBOL)
                .anyMatch(node -> node.attributesJson().contains("CONFIGURATION_PROPERTIES_BINDING"));
        assertThat(pipeline.parserVersion(files.get(1)))
                .contains("java-event-data@2.0.0", "source-text@2.0.0");
    }

    private static IndexingFileInput input(UUID serviceId, String path, String content) {
        return new IndexingFileInput(serviceId, REPOSITORY_ID, "main", path, COMMIT, content);
    }

    private static String capability(AnalyzedNode node) {
        try {
            JsonNode attributes = JSON.readTree(node.attributesJson());
            String kind = attributes.get("kind").asString();
            return attributes.has("access")
                    ? kind + ":" + attributes.get("access").asString()
                    : kind;
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static String queryOperation(AnalyzedNode node) {
        try {
            JsonNode attributes = JSON.readTree(node.attributesJson());
            String qualifiedName = attributes.get("qualifiedName").asString();
            String method = qualifiedName.substring(qualifiedName.indexOf('#') + 1, qualifiedName.indexOf(':'));
            return method + ":" + attributes.get("operation").asString();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static JsonNode json(String value) {
        return JSON.readTree(value);
    }

    private static JsonNode jpaDefinition(FileAnalysisResult result, String entity) {
        return result.nodes().stream()
                .filter(node -> node.type() == NodeType.DATABASE_TABLE)
                .map(AnalyzedNode::attributesJson)
                .map(JavaEventDataFileAnalyzerTest::json)
                .map(attributes -> attributes.get("definition"))
                .filter(candidate -> candidate != null
                        && entity.equals(candidate.path("entity").asString()))
                .findFirst()
                .orElseThrow();
    }

    private static String fixture(String path) throws IOException {
        try (InputStream input = JavaEventDataFileAnalyzerTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing fixture " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
