package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.analysis.java.JavaRestFileAnalyzer;
import kz.kazdream.archmind.analysis.java.OpenApiFileAnalyzer;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.IncrementalIndexingScheduler;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.TechnologyDetectionPipeline;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.application.port.out.IndexingTechnologySummaryStore;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.indexing.domain.analysis.SemanticChunkCandidate;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "archmind.indexing.poll-interval=1h")
@Testcontainers(disabledWithoutDocker = true)
@Import(IncrementalIndexingIntegrationTest.SourceValidationStub.class)
class IncrementalIndexingIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-07-21T12:00:00Z");
    private static final RepositoryCoordinates ORDERS_REPOSITORY = new RepositoryCoordinates(
            SourceProvider.GITLAB, 101, "https://gitlab.example.com/team/orders.git");
    private static final String FIRST_SHA = "a".repeat(40);
    private static final String SECOND_SHA = "b".repeat(40);
    private static final String THIRD_SHA = "c".repeat(40);
    private static final String FOURTH_SHA = "d".repeat(40);

    @Container
    static final PostgreSQLContainer<?> POSTGRES = TestPostgresContainerFactory.create();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    ServiceCatalogUseCase catalog;

    @Autowired
    IndexingJobRepository jobs;

    @Autowired
    IndexingJobLifecycle lifecycle;

    @Autowired
    CatalogLookup catalogLookup;

    @Autowired
    IndexingFileStore knowledge;

    @Autowired
    IndexingAnalysisContextStore analysisContexts;

    @Autowired
    IndexingTechnologySummaryStore technologySummaries;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JavaRestFileAnalyzer javaRestAnalyzer;

    @Autowired
    OpenApiFileAnalyzer openApiAnalyzer;

    @Autowired
    AnalyzerPipeline analyzerPipeline;

    @Autowired
    TechnologyDetectionPipeline technologyDetectionPipeline;

    private UUID serviceId;

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE TABLE registered_service CASCADE").update();
        serviceId = catalog.register(new RegisterServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        true))
                .id();
    }

    @Test
    void deduplicatesCommitJobsAndReclaimsOnlyStaleRunningLeases() {
        var first = jobs.accept(request(FIRST_SHA), NOW);
        var duplicate = jobs.accept(request(FIRST_SHA), NOW.plusSeconds(1));

        assertThat(first.scheduled()).isTrue();
        assertThat(duplicate.scheduled()).isFalse();
        assertThat(duplicate.job().id()).isEqualTo(first.job().id());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM indexing_job")
                        .query(Integer.class)
                        .single())
                .isOne();

        var claimed = jobs.claimNext(NOW.plusSeconds(2), NOW.minusSeconds(120)).orElseThrow();
        assertThat(claimed.attemptCount()).isOne();
        assertThat(jobs.claimNext(NOW.plusSeconds(30), NOW.minusSeconds(90))).isEmpty();

        var reclaimed = jobs.claimNext(NOW.plusSeconds(180), NOW.plusSeconds(60)).orElseThrow();
        assertThat(reclaimed.id()).isEqualTo(claimed.id());
        assertThat(reclaimed.attemptCount()).isEqualTo(2);

        jobs.markFailed(
                reclaimed.id(),
                IndexingProgress.started(0),
                IndexingFailure.of("TEST_FAILURE"),
                NOW.plusSeconds(181));
        var manualReconciliation = jobs.accept(fullRequest(FIRST_SHA), NOW.plusSeconds(182));
        assertThat(manualReconciliation.scheduled()).isTrue();
        assertThat(manualReconciliation.job().id()).isEqualTo(first.job().id());
        assertThat(manualReconciliation.job().type()).isEqualTo(IndexingJobType.FULL);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM indexing_job")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    void publishesACommitScopedTechnologyProfileOnlyAfterSuccessfulIndexing() {
        var firstJob = jobs.accept(fullRequest(FIRST_SHA), NOW).job();
        firstJob = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        replaceWithDetection(
                firstJob,
                "src/main/java/Resource.java",
                "class Resource { int value; }",
                NOW.plusSeconds(2));
        replaceWithDetection(
                firstJob,
                "pom.xml",
                springBootPom("3.5.1"),
                NOW.plusSeconds(3));
        technologySummaries.recordTechnologySummary(firstJob, NOW.plusSeconds(4));

        assertThat(catalog.get(serviceId).language()).isNull();
        lifecycle.embeddingPending(firstJob, new IndexingProgress(2, 2, 0, 0, 0));
        assertThat(catalog.get(serviceId).language()).isNull();
        lifecycle.complete(firstJob.id());

        var firstProfile = catalog.get(serviceId);
        assertThat(firstProfile.language()).isEqualTo("Java");
        assertThat(firstProfile.framework()).isEqualTo("Spring Boot");
        assertThat(firstProfile.frameworkVersion()).isEqualTo("3.5.1");
        assertThat(firstProfile.buildTool()).isEqualTo("Maven");
        assertThat(jdbc.sql("""
                                SELECT property_key || '=' || property_value
                                FROM indexed_commit_detected_property
                                WHERE indexed_commit_id = :indexedCommitId
                                ORDER BY ordinal
                                """)
                        .param("indexedCommitId", firstJob.indexedCommitId())
                        .query(String.class)
                        .list())
                .containsExactly(
                        "PRIMARY_LANGUAGE=Java",
                        "PRIMARY_FRAMEWORK=Spring Boot",
                        "FRAMEWORK_VERSION=3.5.1",
                        "BUILD_TOOL=Maven");
        assertThat(jdbc.sql("""
                                SELECT evidence::text
                                FROM indexed_commit_detected_property
                                WHERE indexed_commit_id = :indexedCommitId
                                  AND property_key = 'PRIMARY_FRAMEWORK'
                                """)
                        .param("indexedCommitId", firstJob.indexedCommitId())
                        .query(String.class)
                        .single())
                .contains(FIRST_SHA)
                .contains("pom.xml")
                .contains("maven-technology");

        var incremental = jobs.accept(
                        incrementalRequest(FIRST_SHA, SECOND_SHA), NOW.plusSeconds(5))
                .job();
        incremental =
                jobs.claimNext(NOW.plusSeconds(6), NOW.minusSeconds(120)).orElseThrow();
        replaceWithDetection(
                incremental,
                "pom.xml",
                springBootPom("3.6.0"),
                NOW.plusSeconds(7));
        technologySummaries.recordTechnologySummary(incremental, NOW.plusSeconds(8));

        assertThat(catalog.get(serviceId).frameworkVersion()).isEqualTo("3.5.1");
        lifecycle.embeddingPending(incremental, new IndexingProgress(1, 1, 0, 0, 0));
        assertThat(catalog.get(serviceId).frameworkVersion()).isEqualTo("3.5.1");
        lifecycle.complete(incremental.id());

        var updatedProfile = catalog.get(serviceId);
        assertThat(updatedProfile.language()).isEqualTo("Java");
        assertThat(updatedProfile.frameworkVersion()).isEqualTo("3.6.0");
        assertThat(updatedProfile.lastIndexedCommit()).isEqualTo(SECOND_SHA);
        assertThat(jdbc.sql("""
                                SELECT property.property_key || '='
                                    || (property.evidence -> 0 ->> 'commitSha')
                                FROM indexed_commit_detected_property property
                                WHERE property.indexed_commit_id = :indexedCommitId
                                  AND property.property_key IN (
                                      'PRIMARY_LANGUAGE',
                                      'PRIMARY_FRAMEWORK'
                                  )
                                ORDER BY property.ordinal
                                """)
                        .param("indexedCommitId", incremental.indexedCommitId())
                        .query(String.class)
                        .list())
                .containsExactly(
                        "PRIMARY_LANGUAGE=" + FIRST_SHA,
                        "PRIMARY_FRAMEWORK=" + SECOND_SHA);
    }

    @Test
    void omitsAPartialProfileUntilLegacyActiveFilesHaveBeenRedetected() {
        var legacyJob = jobs.accept(fullRequest(FIRST_SHA), NOW).job();
        legacyJob = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        replaceWithDetection(
                legacyJob,
                "src/main/java/Legacy.java",
                "class Legacy {}",
                NOW.plusSeconds(2));
        jdbc.sql("""
                        UPDATE indexed_file
                        SET technology_signals = NULL
                        WHERE indexed_commit_id = :indexedCommitId
                        """)
                .param("indexedCommitId", legacyJob.indexedCommitId())
                .update();
        lifecycle.embeddingPending(legacyJob, new IndexingProgress(1, 1, 0, 0, 0));
        lifecycle.complete(legacyJob.id());

        var incremental = jobs.accept(
                        incrementalRequest(FIRST_SHA, SECOND_SHA), NOW.plusSeconds(3))
                .job();
        incremental =
                jobs.claimNext(NOW.plusSeconds(4), NOW.minusSeconds(120)).orElseThrow();
        replaceWithDetection(
                incremental,
                "pom.xml",
                springBootPom("3.6.0"),
                NOW.plusSeconds(5));
        technologySummaries.recordTechnologySummary(incremental, NOW.plusSeconds(6));

        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM indexed_commit_detected_property
                                WHERE indexed_commit_id = :indexedCommitId
                                """)
                        .param("indexedCommitId", incremental.indexedCommitId())
                        .query(Integer.class)
                        .single())
                .isZero();
        lifecycle.embeddingPending(incremental, new IndexingProgress(1, 1, 0, 0, 0));
        lifecycle.complete(incremental.id());
        assertThat(catalog.get(serviceId).language()).isNull();
        assertThat(catalog.get(serviceId).framework()).isNull();
        assertThat(catalog.get(serviceId).frameworkVersion()).isNull();
        assertThat(catalog.get(serviceId).buildTool()).isNull();
    }

    @Test
    void atomicallyReplacesFactsChunksEvidenceAndEmbeddingWork() {
        var firstJob = jobs.accept(request(FIRST_SHA), NOW).job();
        firstJob = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        IndexingFileInput firstFile = input(firstJob, "class Orders {}");
        var source = node("orders", "Orders", "1");
        var target = node("source", "Source", "2");
        var relation = new AnalyzedRelation(
                RelationType.CALLS_HTTP,
                "orders->source",
                source.reference(),
                target.reference(),
                "{}",
                evidence("3"));
        String chunkContent = "class Orders {}";
        var analysis = new FileAnalysisResult(
                List.of(source, target),
                List.of(relation),
                List.of(new SemanticChunkCandidate(
                        "source:orders",
                        0,
                        1,
                        1,
                        chunkContent,
                        chunkContent,
                        AnalyzerPipeline.sha256(chunkContent),
                        "test-parser",
                        "1",
                        "1")));

        knowledge.replace(firstJob, firstFile, null, "pipeline@1", analysis, EmbeddingProperties.APPROVED_MODEL, NOW);

        assertThat(jdbc.sql("SELECT status FROM chunk_embedding")
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_node")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        jobs.markEmbeddingPending(firstJob.id(), new IndexingProgress(1, 1, 0, 0, 0), NOW.plusSeconds(2));
        jobs.markCompleted(firstJob.id(), NOW.plusSeconds(3));

        var secondJob = jobs.accept(request(SECOND_SHA), NOW.plusSeconds(4)).job();
        secondJob = jobs.claimNext(NOW.plusSeconds(5), NOW.minusSeconds(120)).orElseThrow();
        knowledge.replace(
                secondJob,
                input(secondJob, "class OrdersV2 {}"),
                null,
                "pipeline@1",
                FileAnalysisResult.empty(),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(6));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_relation")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_node")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);

        knowledge.removeUnsupportedFacts(secondJob.serviceId());

        assertThat(jdbc.sql("SELECT COUNT(*) FROM chunk_embedding")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM code_chunk")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_relation")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_node")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence WHERE retired_at IS NOT NULL")
                .query(Integer.class)
                .single())
                .isEqualTo(4);
        assertThat(knowledge.findActivePaths(secondJob.repositoryId()))
                .containsExactly("src/main/java/Orders.java");
    }

    @Test
    void rollsBackIndexedFileAndKnowledgeWhenARelationCannotBeResolved() {
        jobs.accept(request(FIRST_SHA), NOW);
        var job = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        AnalyzedNode source = node("source.Resource", "Resource", "1");
        AnalyzedRelation invalidRelation = new AnalyzedRelation(
                RelationType.CALLS_HTTP,
                "source.Resource->missing.Resource",
                source.reference(),
                new NodeReference(NodeType.CODE_SYMBOL, "missing.Resource"),
                "{}",
                evidence("2"));
        FileAnalysisResult analysis =
                new FileAnalysisResult(List.of(source), List.of(invalidRelation), List.of());
        IndexingFileInput input = input(job, "class Resource {}");

        assertThatThrownBy(() -> knowledge.replace(
                        job,
                        input,
                        null,
                        "pipeline@1",
                        analysis,
                        FileTechnologyDetection.empty(input.path()),
                        EmbeddingProperties.APPROVED_MODEL,
                        NOW.plusSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("relation references an unknown node: missing.Resource");

        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM indexed_file
                                WHERE indexed_commit_id = :indexedCommitId
                                """)
                        .param("indexedCommitId", job.indexedCommitId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM architecture_node
                                WHERE service_id = :serviceId
                                """)
                        .param("serviceId", job.serviceId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM evidence
                                WHERE service_id = :serviceId
                                """)
                        .param("serviceId", job.serviceId())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void selectsTheRichestActiveNodeAttributesAndDropsRetiredSchemaObservations() {
        var job = jobs.accept(request(FIRST_SHA), NOW).job();
        job = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        String stableKey = "database-table:POSTGRESQL:sample:app:resource";
        String displayName = "app.resource";
        AnalyzedNode queryObservation = new AnalyzedNode(
                NodeType.DATABASE_TABLE,
                stableKey,
                displayName,
                "{\"table\":\"resource\"}",
                evidence("1"));
        AnalyzedNode entityObservation = new AnalyzedNode(
                NodeType.DATABASE_TABLE,
                stableKey,
                displayName,
                """
                {"table":"resource","definition":{"source":"JPA_ENTITY","authority":"MAPPED","columns":[
                  {"name":"id","nameResolved":true,"javaType":"Long","primaryKey":true}
                ]}}
                """,
                evidence("2"));
        AnalyzedNode ddlObservation = new AnalyzedNode(
                NodeType.DATABASE_TABLE,
                stableKey,
                displayName,
                """
                {"table":"resource","definition":{"source":"SQL_DDL","authority":"DECLARED","columns":[
                  {"name":"id","nameResolved":true,"databaseType":"BIGINT","primaryKey":true},
                  {"name":"status","nameResolved":true,"databaseType":"VARCHAR(16)"}
                ],"ddl":"CREATE TABLE app.resource (id BIGINT PRIMARY KEY, status VARCHAR(16));"}}
                """,
                evidence("3"));

        knowledge.replace(
                job,
                input(job, "src/main/java/ResourceQuery.java", "query"),
                null,
                "pipeline@1",
                new FileAnalysisResult(List.of(queryObservation), List.of(), List.of()),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(2));
        knowledge.replace(
                job,
                input(job, "src/main/java/ResourceEntity.java", "entity"),
                null,
                "pipeline@1",
                new FileAnalysisResult(List.of(entityObservation), List.of(), List.of()),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(3));
        knowledge.replace(
                job,
                input(job, "src/main/resources/db/migration/V1__resource.sql", "ddl"),
                null,
                "pipeline@1",
                new FileAnalysisResult(List.of(ddlObservation), List.of(), List.of()),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(4));

        assertThat(activeDefinitionSource(stableKey)).isEqualTo("SQL_DDL");

        assertThat(knowledge.deletePath(
                        job.serviceId(),
                        job.repositoryId(),
                        "src/main/resources/db/migration/V1__resource.sql",
                        NOW.plusSeconds(5)))
                .isTrue();
        assertThat(activeDefinitionSource(stableKey)).isEqualTo("JPA_ENTITY");

        assertThat(knowledge.deletePath(
                        job.serviceId(),
                        job.repositoryId(),
                        "src/main/java/ResourceEntity.java",
                        NOW.plusSeconds(6)))
                .isTrue();
        assertThat(activeDefinitionSource(stableKey)).isNull();
        assertThat(jdbc.sql("""
                                SELECT attributes ->> 'table'
                                FROM supported_architecture_node
                                WHERE stable_key = :stableKey
                                """)
                        .param("stableKey", stableKey)
                        .query(String.class)
                        .single())
                .isEqualTo("resource");
    }

    @Test
    void recordsNulContainingFilesWithoutPersistingUnsupportedText() {
        var job = jobs.accept(request(FIRST_SHA), NOW).job();
        job = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        String content = "prefix" + (char) 0 + "suffix";
        IndexingFileInput file = input(job, "assets/data.bin", content);

        String parserVersion = analyzerPipeline.parserVersion(file);
        FileAnalysisResult analysis = analyzerPipeline.analyze(file);
        knowledge.replace(
                job,
                file,
                null,
                parserVersion,
                analysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(2));

        assertThat(parserVersion).isEqualTo("unsupported");
        assertThat(analysis).isEqualTo(FileAnalysisResult.empty());
        assertThat(jdbc.sql("""
                                SELECT content_hash, parser_version
                                FROM indexed_file
                                WHERE repository_id = :repositoryId
                                  AND path = :path
                                  AND retired_at IS NULL
                                """)
                        .param("repositoryId", job.repositoryId())
                        .param("path", file.path())
                        .query((rs, row) -> List.of(rs.getString("content_hash"), rs.getString("parser_version")))
                        .single())
                .containsExactly(AnalyzerPipeline.sha256(content), "unsupported");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM code_chunk")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void persistsOutboundRestObservationsWithoutAnalyzerTimeCrossServiceRelations() {
        var inventory = catalog.register(new RegisterServiceCommand(
                "inventory-service",
                "GITLAB",
                "https://gitlab.example.com/team/inventory.git",
                202L,
                "main",
                null,
                true));
        var inventoryJob = jobs.accept(request(
                        inventory.id(), 202, FIRST_SHA, IndexingJobType.FULL, IndexingTrigger.MANUAL), NOW)
                .job();
        inventoryJob = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        String openApi = """
                openapi: 3.1.0
                info: {title: Inventory, version: 1.0.0}
                paths:
                  /api/items/{id}:
                    get:
                      operationId: getItem
                      responses:
                        '200':
                          description: Found
                          content:
                            application/json:
                              schema: {$ref: '#/components/schemas/Item'}
                """;
        IndexingFileInput inventoryFile = input(
                inventoryJob, "docs/openapi.yaml", openApi);
        knowledge.replace(
                inventoryJob,
                inventoryFile,
                null,
                "openapi-rest@1.0.0",
                openApiAnalyzer.analyze(inventoryFile),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(2));
        jobs.markEmbeddingPending(
                inventoryJob.id(), new IndexingProgress(1, 1, 0, 0, 0), NOW.plusSeconds(3));

        var callerJob = jobs.accept(request(
                        serviceId, 101, SECOND_SHA, IndexingJobType.FULL, IndexingTrigger.MANUAL),
                        NOW.plusSeconds(4))
                .job();
        callerJob = jobs.claimNext(NOW.plusSeconds(5), NOW.minusSeconds(120)).orElseThrow();
        String feignClient = """
                package fixtures;
                import org.springframework.cloud.openfeign.FeignClient;
                import org.springframework.web.bind.annotation.GetMapping;
                @FeignClient(name = "inventory-service", path = "/api")
                interface InventoryClient {
                    @GetMapping("/items/{id}") Item get(String id);
                }
                """;
        IndexingFileInput callerFile = input(
                callerJob, "src/main/java/fixtures/InventoryClient.java", feignClient);
        FileAnalysisResult callerAnalysis = javaRestAnalyzer.analyze(callerFile);
        assertThat(callerAnalysis.relations())
                .filteredOn(relation -> relation.type() == RelationType.CALLS_HTTP)
                .isEmpty();
        assertThat(callerAnalysis.nodes())
                .filteredOn(node -> node.type() == NodeType.CODE_SYMBOL)
                .filteredOn(node -> node.attributesJson().contains("\"kind\":\"HTTP_CLIENT_CALL\""))
                .singleElement();
        knowledge.replace(
                callerJob,
                callerFile,
                null,
                "java-rest@2.0.0",
                callerAnalysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(6));
        knowledge.replace(
                callerJob,
                callerFile,
                null,
                "java-rest@2.0.0",
                callerAnalysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(7));

        String dynamicClient = """
                package fixtures;
                import org.springframework.web.client.RestTemplate;
                class DynamicClient {
                    private final RestTemplate client;
                    Object call(String url) { return client.getForObject(url, Object.class); }
                }
                """;
        IndexingFileInput dynamicFile = input(
                callerJob, "src/main/java/fixtures/DynamicClient.java", dynamicClient);
        FileAnalysisResult dynamicAnalysis = javaRestAnalyzer.analyze(dynamicFile);
        assertThat(dynamicAnalysis.relations())
                .noneMatch(relation -> relation.type() == RelationType.CALLS_HTTP);
        knowledge.replace(
                callerJob,
                dynamicFile,
                null,
                "java-rest@2.0.0",
                dynamicAnalysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(8));

        assertThat(jdbc.sql("""
                                SELECT relation_type, COUNT(*)
                                FROM architecture_relation
                                WHERE relation_type IN ('EXPOSES_API', 'CALLS_HTTP')
                                GROUP BY relation_type
                                ORDER BY relation_type
                                """)
                        .query((rs, row) -> rs.getString(1) + ":" + rs.getInt(2))
                        .list())
                .containsExactly("EXPOSES_API:1");
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM architecture_node
                                WHERE service_id = :callerServiceId
                                  AND node_type = 'CODE_SYMBOL'
                                  AND attributes ->> 'kind' = 'HTTP_CLIENT_CALL'
                                """)
                        .param("callerServiceId", serviceId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    void persistsAndReloadsOnlySecretSafeAnalysisContext() {
        var job = jobs.accept(fullRequest(FIRST_SHA), NOW).job();
        job = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        String fakeSecret = "unmistakable-persisted-secret-647";
        String configuration = """
                messaging:
                  orders-topic: ${ORDERS_TOPIC:orders.persisted}
                spring:
                  datasource:
                    url: jdbc:postgresql://localhost:5432/orders
                    password: %s
                """.formatted(fakeSecret);
        IndexingFileInput file = input(job, "src/main/resources/application.yml", configuration);
        var context = analyzerPipeline.prepareContext(List.of(file));
        var analysis = analyzerPipeline.analyze(file, context);

        knowledge.replace(
                job,
                file,
                null,
                analyzerPipeline.parserVersion(file),
                analysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(2));

        assertThat(jdbc.sql("SELECT COALESCE(string_agg(attributes::text, ''), '') FROM architecture_node")
                        .query(String.class)
                        .single())
                .doesNotContain(fakeSecret);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM code_chunk")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(analysisContexts.loadAnalysisContext(job.repositoryId(), Set.of()).configurationProperties())
                .containsEntry("messaging.orders-topic", "orders.persisted")
                .doesNotContainKey("spring.datasource.password");
        assertThat(analysisContexts.loadAnalysisContext(
                        job.repositoryId(), Set.of("src/main/resources/application.yml"))
                        .configurationProperties())
                .isEmpty();
    }

    @Test
    void protectsNullFrontiersAndProcessesIncrementalJobsInPredecessorOrder() {
        var invalidInitialIncremental = jobs.accept(new IndexingJobRequest(
                        serviceId,
                        SourceProvider.GITLAB,
                        101,
                        "main",
                        null,
                        FIRST_SHA,
                        IndexingJobType.INCREMENTAL,
                        IndexingTrigger.WEBHOOK,
                        null,
                        null),
                NOW);
        assertThat(jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120))).isEmpty();

        var initialFull = jobs.accept(fullRequest(FIRST_SHA), NOW.plusSeconds(2));
        assertThat(initialFull.job().id()).isEqualTo(invalidInitialIncremental.job().id());
        var first = jobs.claimNext(NOW.plusSeconds(3), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(first.id(), IndexingProgress.started(0), NOW.plusSeconds(4));
        jobs.markCompleted(first.id(), NOW.plusSeconds(5));

        var second = jobs.accept(incrementalRequest(FIRST_SHA, SECOND_SHA), NOW.plusSeconds(6)).job();
        var third = jobs.accept(incrementalRequest(SECOND_SHA, THIRD_SHA), NOW.plusSeconds(7)).job();
        assertThat(jobs.claimNext(NOW.plusSeconds(8), NOW.minusSeconds(120)))
                .get()
                .extracting(kz.kazdream.archmind.indexing.domain.IndexingJob::id)
                .isEqualTo(second.id());
        assertThat(jobs.claimNext(NOW.plusSeconds(9), NOW.minusSeconds(120))).isEmpty();

        jobs.markEmbeddingPending(second.id(), IndexingProgress.started(0), NOW.plusSeconds(10));
        jobs.markCompleted(second.id(), NOW.plusSeconds(11));
        assertThat(jobs.claimNext(NOW.plusSeconds(12), NOW.minusSeconds(120)))
                .get()
                .extracting(kz.kazdream.archmind.indexing.domain.IndexingJob::id)
                .isEqualTo(third.id());
    }

    @Test
    void fullClaimSupersedesObsoleteQueuedWorkButPreservesCausalDescendants() {
        var initial = jobs.accept(fullRequest(FIRST_SHA), NOW).job();
        initial = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(initial.id(), IndexingProgress.started(0), NOW.plusSeconds(2));
        jobs.markCompleted(initial.id(), NOW.plusSeconds(3));

        var obsolete = jobs.accept(incrementalRequest(FIRST_SHA, SECOND_SHA), NOW.plusSeconds(4)).job();
        var descendant = jobs.accept(incrementalRequest(THIRD_SHA, FOURTH_SHA), NOW.plusSeconds(5)).job();
        var reconciliation = jobs.accept(fullRequest(FIRST_SHA, THIRD_SHA), NOW.plusSeconds(6)).job();

        var claimed = jobs.claimNext(NOW.plusSeconds(7), NOW.minusSeconds(120)).orElseThrow();
        assertThat(claimed.id()).isEqualTo(reconciliation.id());
        assertThat(jobs.findById(obsolete.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jobs.findById(descendant.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.ACCEPTED);

        jobs.markEmbeddingPending(claimed.id(), IndexingProgress.started(0), NOW.plusSeconds(8));
        jobs.markCompleted(claimed.id(), NOW.plusSeconds(9));
        assertThat(jobs.claimNext(NOW.plusSeconds(10), NOW.minusSeconds(120)))
                .get()
                .extracting(kz.kazdream.archmind.indexing.domain.IndexingJob::id)
                .isEqualTo(descendant.id());
    }

    @Test
    void duplicateWebhookAndManualFullCannotResetActiveOrEmbeddingPendingWork() {
        var accepted = jobs.accept(request(FIRST_SHA), NOW);
        assertThat(jobs.accept(request(FIRST_SHA), NOW.plusSeconds(1)).scheduled()).isFalse();

        var running = jobs.claimNext(NOW.plusSeconds(2), NOW.minusSeconds(120)).orElseThrow();
        assertThat(jobs.accept(fullRequest(FIRST_SHA), NOW.plusSeconds(3)).scheduled()).isFalse();
        jobs.markEmbeddingPending(running.id(), IndexingProgress.started(0), NOW.plusSeconds(4));
        assertThat(jobs.accept(fullRequest(FIRST_SHA), NOW.plusSeconds(5)).scheduled()).isFalse();
        assertThat(jobs.findById(accepted.job().id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.EMBEDDING_PENDING);
    }

    @Test
    void manualFullCanReindexTheCompletedCurrentHead() {
        var completed = jobs.accept(request(FIRST_SHA), NOW).job();
        completed = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(completed.id(), IndexingProgress.started(0), NOW.plusSeconds(2));
        jobs.markCompleted(completed.id(), NOW.plusSeconds(3));

        var reindex = jobs.accept(fullRequest(FIRST_SHA, FIRST_SHA), NOW.plusSeconds(4));

        assertThat(reindex.scheduled()).isTrue();
        assertThat(reindex.job().id()).isEqualTo(completed.id());
        assertThat(reindex.job().beforeCommitSha()).isEqualTo(FIRST_SHA);
        assertThat(jobs.claimNext(NOW.plusSeconds(5), NOW.minusSeconds(120)))
                .get()
                .extracting(kz.kazdream.archmind.indexing.domain.IndexingJob::id)
                .isEqualTo(completed.id());
    }

    @Test
    void staleRediscoveryImmediatelySupersedesAnAlreadyQueuedManualFull() {
        var completedC = lifecycle.accept(fullRequest(FIRST_SHA)).job();
        completedC = lifecycle.claimNext().orElseThrow();
        lifecycle.embeddingPending(completedC, IndexingProgress.started(0));
        lifecycle.complete(completedC.id());

        var advancingD = lifecycle.accept(incrementalRequest(FIRST_SHA, FOURTH_SHA)).job();
        advancingD = lifecycle.claimNext().orElseThrow();
        lifecycle.embeddingPending(advancingD, IndexingProgress.started(0));
        assertThat(lifecycle.accept(fullRequest(FIRST_SHA, FIRST_SHA)).scheduled()).isTrue();
        lifecycle.complete(advancingD.id());

        var staleRediscovery = lifecycle.accept(fullRequest(FIRST_SHA, FIRST_SHA));

        assertThat(staleRediscovery.scheduled()).isFalse();
        assertThat(staleRediscovery.job().status()).isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jobs.findById(completedC.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jdbc.sql("""
                                SELECT last_indexed_commit || ':' || last_indexing_status
                                FROM service_catalog_entry
                                WHERE service_id = :serviceId
                                """)
                        .param("serviceId", serviceId)
                        .query(String.class)
                        .single())
                .isEqualTo(FOURTH_SHA + ":SUCCEEDED");
        assertThat(jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120))).isEmpty();
    }

    @Test
    void delayedInitialFullWebhookCannotRegressAnInitializedFrontier() {
        var completedD = jobs.accept(request(
                        serviceId,
                        101,
                        null,
                        FOURTH_SHA,
                        IndexingJobType.FULL,
                        IndexingTrigger.WEBHOOK),
                NOW).job();
        completedD = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(completedD.id(), IndexingProgress.started(0), NOW.plusSeconds(2));
        jobs.markCompleted(completedD.id(), NOW.plusSeconds(3));

        var delayedC = jobs.accept(request(
                        serviceId,
                        101,
                        null,
                        FIRST_SHA,
                        IndexingJobType.FULL,
                        IndexingTrigger.WEBHOOK),
                NOW.plusSeconds(4));

        assertThat(delayedC.scheduled()).isFalse();
        assertThat(delayedC.job().status()).isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jdbc.sql("SELECT head_commit_sha FROM repository_branch WHERE id = :branchId")
                        .param("branchId", completedD.branchId())
                        .query(String.class)
                        .single())
                .isEqualTo(FOURTH_SHA);
        assertThat(jobs.claimNext(NOW.plusSeconds(5), NOW.minusSeconds(120))).isEmpty();
    }

    @Test
    void frontierCompareAndSetFailureRollsBackCompletion() {
        var initial = jobs.accept(fullRequest(FIRST_SHA), NOW).job();
        initial = jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(initial.id(), IndexingProgress.started(0), NOW.plusSeconds(2));
        jobs.markCompleted(initial.id(), NOW.plusSeconds(3));
        var incremental = jobs.accept(incrementalRequest(FIRST_SHA, SECOND_SHA), NOW.plusSeconds(4)).job();
        incremental = jobs.claimNext(NOW.plusSeconds(5), NOW.minusSeconds(120)).orElseThrow();
        jobs.markEmbeddingPending(incremental.id(), IndexingProgress.started(0), NOW.plusSeconds(6));
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha WHERE id = :branchId")
                .param("sha", FOURTH_SHA)
                .param("branchId", incremental.branchId())
                .update();

        UUID incrementalId = incremental.id();
        assertThatThrownBy(() -> jobs.markCompleted(incrementalId, NOW.plusSeconds(7)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jobs.findById(incrementalId).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.EMBEDDING_PENDING);
        assertThat(jdbc.sql("SELECT status FROM indexed_commit WHERE id = :id")
                        .param("id", incremental.indexedCommitId())
                        .query(String.class)
                        .single())
                .isEqualTo("EMBEDDING_PENDING");
    }

    @Test
    void staleManualFullObservedAtCCannotRegressCompletedDOrStrandItsKnowledge() {
        var completedC = lifecycle.accept(fullRequest(FIRST_SHA)).job();
        completedC = lifecycle.claimNext().orElseThrow();
        lifecycle.embeddingPending(completedC, IndexingProgress.started(0));
        lifecycle.complete(completedC.id());

        var referenceAtC = catalogLookup.findService(serviceId).orElseThrow();
        assertThat(referenceAtC.lastIndexedCommit()).isEqualTo(FIRST_SHA);

        var advancingD = lifecycle.accept(incrementalRequest(FIRST_SHA, FOURTH_SHA)).job();
        advancingD = lifecycle.claimNext().orElseThrow();
        knowledge.replace(
                advancingD,
                input(advancingD, "class OrdersAtD {}"),
                null,
                "pipeline@1",
                FileAnalysisResult.empty(),
                EmbeddingProperties.APPROVED_MODEL,
                NOW.plusSeconds(1));
        lifecycle.embeddingPending(advancingD, new IndexingProgress(1, 1, 0, 0, 0));

        SourceRepositoryClient gitLab = org.mockito.Mockito.mock(SourceRepositoryClient.class);
        org.mockito.Mockito.when(gitLab.provider()).thenReturn(SourceProvider.GITLAB);
        org.mockito.Mockito.when(gitLab.getBranch(ORDERS_REPOSITORY, "main"))
                .thenReturn(new SourceBranch("main", FIRST_SHA));
        UUID advancingJobId = advancingD.id();
        org.mockito.Mockito.when(gitLab.getCommit(ORDERS_REPOSITORY, FIRST_SHA)).thenAnswer(invocation -> {
            lifecycle.complete(advancingJobId);
            return new SourceCommit(FIRST_SHA, NOW.minusSeconds(60), NOW);
        });
        var scheduler = new IncrementalIndexingScheduler(
                lifecycle, new SourceRepositoryClients(java.util.List.of(gitLab)));

        var staleReceipt = scheduler.request(referenceAtC);
        scheduler.accept(new SourceChangeEvent(
                serviceId,
                ORDERS_REPOSITORY,
                "main",
                FIRST_SHA,
                FOURTH_SHA,
                SourceChangeEvent.identity(ORDERS_REPOSITORY, "main", FOURTH_SHA),
                new SourceDeliveryContext(null, null),
                NOW.plusSeconds(2)));

        assertThat(staleReceipt.accepted()).isFalse();
        assertThat(staleReceipt.requestId()).isEqualTo(completedC.id());
        assertThat(jobs.findById(completedC.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(jobs.findById(advancingJobId).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(jdbc.sql("SELECT head_commit_sha FROM repository_branch WHERE id = :branchId")
                        .param("branchId", advancingD.branchId())
                        .query(String.class)
                        .single())
                .isEqualTo(FOURTH_SHA);
        assertThat(catalogLookup.findService(serviceId).orElseThrow().lastIndexedCommit())
                .isEqualTo(FOURTH_SHA);
        assertThat(jdbc.sql("""
                                SELECT commit_sha
                                FROM indexed_file
                                WHERE repository_id = :repositoryId
                                  AND path = 'src/main/java/Orders.java'
                                  AND retired_at IS NULL
                                """)
                        .param("repositoryId", advancingD.repositoryId())
                        .query(String.class)
                        .single())
                .isEqualTo(FOURTH_SHA);
        assertThat(jobs.claimNext(NOW.plusSeconds(3), NOW.minusSeconds(120))).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM indexing_job")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    private void replaceWithDetection(
            kz.kazdream.archmind.indexing.domain.IndexingJob job,
            String path,
            String content,
            Instant indexedAt) {
        IndexingFileInput file = input(job, path, content);
        knowledge.replace(
                job,
                file,
                null,
                "test-analysis;technology="
                        + technologyDetectionPipeline.detectorVersion(file),
                FileAnalysisResult.empty(),
                technologyDetectionPipeline.detect(file),
                EmbeddingProperties.APPROVED_MODEL,
                indexedAt);
    }

    private static String springBootPom(String version) {
        return """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>%s</version>
                  </parent>
                  <artifactId>resource-service</artifactId>
                </project>
                """.formatted(version);
    }

    private IndexingJobRequest request(String commitSha) {
        if (FIRST_SHA.equals(commitSha)) {
            return request(serviceId, 101, null, commitSha, IndexingJobType.FULL, IndexingTrigger.WEBHOOK);
        }
        return incrementalRequest(FIRST_SHA, commitSha);
    }

    private IndexingJobRequest fullRequest(String commitSha) {
        return fullRequest(null, commitSha);
    }

    private IndexingJobRequest fullRequest(String expectedBranchHeadSha, String commitSha) {
        return request(
                serviceId,
                101,
                expectedBranchHeadSha,
                commitSha,
                IndexingJobType.FULL,
                IndexingTrigger.MANUAL);
    }

    private IndexingJobRequest incrementalRequest(String beforeCommitSha, String commitSha) {
        return request(
                serviceId,
                101,
                beforeCommitSha,
                commitSha,
                IndexingJobType.INCREMENTAL,
                IndexingTrigger.WEBHOOK);
    }

    private static IndexingJobRequest request(
            UUID requestedServiceId,
            long projectId,
            String commitSha,
            IndexingJobType type,
            IndexingTrigger trigger) {
        return request(requestedServiceId, projectId, null, commitSha, type, trigger);
    }

    private static IndexingJobRequest request(
            UUID requestedServiceId,
            long projectId,
            String beforeCommitSha,
            String commitSha,
            IndexingJobType type,
            IndexingTrigger trigger) {
        return new IndexingJobRequest(
                requestedServiceId,
                SourceProvider.GITLAB,
                projectId,
                "main",
                beforeCommitSha,
                commitSha,
                type,
                trigger,
                NOW.minusSeconds(60),
                NOW);
    }

    private static IndexingFileInput input(
            kz.kazdream.archmind.indexing.domain.IndexingJob job,
            String content) {
        return input(job, "src/main/java/Orders.java", content);
    }

    private static IndexingFileInput input(
            kz.kazdream.archmind.indexing.domain.IndexingJob job,
            String path,
            String content) {
        return new IndexingFileInput(
                job.serviceId(),
                job.repositoryId(),
                job.branch(),
                path,
                job.targetCommitSha(),
                content);
    }

    private static AnalyzedNode node(String key, String name, String fingerprint) {
        return new AnalyzedNode(
                NodeType.CODE_SYMBOL,
                key,
                name,
                "{}",
                evidence(fingerprint));
    }

    private static AnalyzedEvidence evidence(String character) {
        return new AnalyzedEvidence(1, 1, "test-analyzer", "1", 1.0, character.repeat(64));
    }

    private String activeDefinitionSource(String stableKey) {
        return jdbc.sql("""
                        SELECT attributes #>> '{definition,source}'
                        FROM supported_architecture_node
                WHERE stable_key = :stableKey
                        """)
                .param("stableKey", stableKey)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SourceValidationStub {

        @Bean
        @Primary
        SourceRepositoryValidationPort sourceRepositoryValidationStub() {
            return new kz.kazdream.archmind.support.AcceptingSourceValidation();
        }
    }
}
