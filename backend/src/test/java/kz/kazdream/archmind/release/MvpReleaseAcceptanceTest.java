package kz.kazdream.archmind.release;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import kz.kazdream.archmind.chat.application.ChatCommand;
import kz.kazdream.archmind.chat.application.GroundedClaim;
import kz.kazdream.archmind.chat.application.GroundedModelRequest;
import kz.kazdream.archmind.chat.application.GroundedModelResponse;
import kz.kazdream.archmind.chat.application.GroundedRelationClaim;
import kz.kazdream.archmind.chat.application.GroundedChatService;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.application.port.out.GroundedChatModelPort;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.source.application.PushWebhookResult;
import kz.kazdream.archmind.source.application.port.in.PushWebhookUseCase;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceProject;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.SingleIndexingWorker;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.EmbeddingBatchWorker;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * Joined release acceptance proof for the two deterministic Spring Boot repositories.
 * External GitLab and model providers are replaced at their ports; every ArchMind
 * application and persistence component between those ports is production code.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "archmind.indexing.poll-interval=24h",
            "archmind.indexing.retry-delay=1ms",
            "archmind.ai.embedding.enabled=true",
            "archmind.ai.embedding.batch-size=100",
            "archmind.ai.embedding.poll-interval=24h",
            "archmind.ai.embedding.retry-delay=1ms",
            "archmind.retrieval.paths.enabled=true",
            "archmind.linking.poll-interval=24h",
            "archmind.ai.chat.enabled=true",
            "archmind.ai.chat.provider=release-fixture",
            "archmind.ai.chat.deployment=release-fixture",
            "archmind.ai.chat.model=release-fixture"
        })
@Testcontainers(disabledWithoutDocker = true)
@Import(MvpReleaseAcceptanceTest.ReleaseFixtureConfiguration.class)
class MvpReleaseAcceptanceTest {

    private static final FixtureGitLabClient FIXTURE_GITLAB = new FixtureGitLabClient();
    private static final long SOURCE_PROJECT = 4101;
    private static final long REPORTING_PROJECT = 4102;
    private static final String SOURCE_REPOSITORY =
            "https://gitlab.example.com/platform/source-service.git";
    private static final String REPORTING_REPOSITORY =
            "https://gitlab.example.com/platform/reporting-service.git";
    private static final String SOURCE_V1 = "1".repeat(40);
    private static final String REPORTING_V1 = "2".repeat(40);
    private static final String REPORTING_V2 = "3".repeat(40);
    private static final String SOURCE_PARSER_FAILURE = "4".repeat(40);
    private static final String SOURCE_PROVIDER_RETRY = "5".repeat(40);
    private static final String SOURCE_KAFKA_V2 = "6".repeat(40);
    private static final String SOURCE_HTTP_V2 = "7".repeat(40);
    private static final String SOURCE_DATABASE_V2 = "8".repeat(40);
    private static final Instant COMMITTED_AT = Instant.parse("2026-07-22T06:00:00Z");

    private static final String REPORTING_CONTROLLER =
            "src/main/java/com/acme/reporting/ReportingController.java";
    private static final String REPORT_EXPORT_CONTROLLER =
            "src/main/java/com/acme/reporting/ReportExportController.java";
    private static final String OLD_REPORT_QUERIES =
            "src/main/java/com/acme/reporting/ReportQueries.java";
    private static final String NEW_REPORT_QUERIES =
            "src/main/java/com/acme/reporting/ReportingQueries.java";
    private static final String LEGACY_REPORT =
            "src/main/java/com/acme/reporting/LegacyReport.java";
    private static final String PARSER_FAILURE_PATH =
            "src/main/java/com/acme/source/ParserFailure.fixturefailure";
    private static final String SOURCE_EVENTS =
            "src/main/java/com/acme/source/ResourceEvents.java";
    private static final String SOURCE_CONTROLLER =
            "src/main/java/com/acme/source/ResourceController.java";
    private static final String SOURCE_PERSISTENCE =
            "src/main/java/com/acme/source/ResourcePersistence.java";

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
    CatalogLookup catalogLookup;

    @Autowired
    ManualFullReindexPort manualReindex;

    @Autowired
    PushWebhookUseCase webhooks;

    @Autowired
    SingleIndexingWorker indexingWorker;

    @Autowired
    EmbeddingBatchWorker embeddingWorker;

    @Autowired
    SingleArchitectureReconciliationWorker linkingWorker;

    @Autowired
    IndexingJobLifecycle jobs;

    @Autowired
    GroundedChatUseCase chat;

    @Autowired
    VerifiedDiagramUseCase diagrams;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ObjectMapper objectMapper;

    @TestBean(
            name = "gitLabClient",
            methodName = "fixtureGitLabClient",
            enforceOverride = true)
    SourceRepositoryClient gitLabClient;

    private final FixtureGitLabClient gitLab = FIXTURE_GITLAB;

    @Autowired
    FixtureEmbeddingModel embeddingModel;

    @Autowired
    FixtureGroundedChatModel chatModel;

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE TABLE registered_service CASCADE").update();
        gitLab.reset();
        embeddingModel.reset();
        chatModel.reset();
    }

    static SourceRepositoryClient fixtureGitLabClient() {
        return FIXTURE_GITLAB;
    }

    @Test
    void verifiesTwoRepositoriesFullAndIncrementalIndexingRetrievalChatAndDiagrams() throws Exception {
        ServiceCatalogView source = register(
                "source-service", SOURCE_REPOSITORY, SOURCE_PROJECT);
        ServiceCatalogView reporting = register(
                "reporting-service", REPORTING_REPOSITORY, REPORTING_PROJECT);

        UUID sourceJobId = requestAndCompleteFullIndex(source.id());
        UUID reportingJobId = requestAndCompleteFullIndex(reporting.id());

        KnowledgeSnapshot initial = snapshot();
        assertThat(initial.services()).isEqualTo(2);
        assertThat(initial.activeFiles()).isEqualTo(11);
        assertThat(initial.chunks()).isEqualTo(9);
        assertThat(initial.readyEmbeddings()).isEqualTo(initial.chunks());
        assertThat(initial.nodeTypes()).containsKeys(
                "API_ENDPOINT", "CODE_SYMBOL", "DATABASE", "DATABASE_TABLE",
                "KAFKA_EVENT", "KAFKA_TOPIC");
        assertThat(initial.relationTypes()).containsKeys(
                "CONSUMES_EVENT", "EXPOSES_API",
                "PRODUCES_EVENT", "READS_TABLE", "WRITES_TABLE");
        assertThat(initial.relationTypes()).doesNotContainKey("CALLS_HTTP");
        assertEveryActiveFactHasEvidence();

        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_V1);
        assertThat(catalog.get(reporting.id()).lastIndexedCommit()).isEqualTo(REPORTING_V1);
        assertThat(catalog.get(source.id()).lastIndexingStatus()).isEqualTo("SUCCEEDED");
        assertThat(catalog.get(source.id()).architectureProjectionStatus()).isEqualTo("READY");
        assertThat(catalog.get(reporting.id()).architectureProjectionStatus()).isEqualTo("READY");

        assertDirectAndExplanatoryQuestions(source.id(), reporting.id());
        assertVerifiedDiagrams(source.id(), reporting.id());

        gitLab.advanceReportingToV2();
        gitLab.clearReads();
        int embeddedBeforeIncremental = embeddingModel.embeddedTexts();
        PushWebhookResult accepted = webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("release-delivery-1", "release-event-1"),
                pushPayload(REPORTING_PROJECT, REPORTING_V1, REPORTING_V2));
        assertThat(accepted.status()).isEqualTo(PushWebhookResult.Status.ACCEPTED);
        assertThat(indexingWorker.runOne()).isTrue();

        IndexingJob incrementalBeforeEmbedding = jobs.recent(reporting.id(), 10).getFirst();
        assertThat(incrementalBeforeEmbedding.status()).isEqualTo(IndexingJobStatus.EMBEDDING_PENDING);
        assertThat(incrementalBeforeEmbedding.totalFiles()).isEqualTo(4);
        assertThat(incrementalBeforeEmbedding.processedFiles()).isEqualTo(3);
        assertThat(incrementalBeforeEmbedding.deletedFiles()).isOne();
        assertThat(incrementalBeforeEmbedding.skippedFiles()).isZero();
        assertThat(gitLab.readsSinceClear()).containsExactlyInAnyOrder(
                REPORTING_CONTROLLER, REPORT_EXPORT_CONTROLLER, NEW_REPORT_QUERIES);
        assertThat(gitLab.readsSinceClear()).doesNotContain(LEGACY_REPORT, OLD_REPORT_QUERIES);

        drainEmbeddings();
        IndexingJob incremental = jobs.find(incrementalBeforeEmbedding.id()).orElseThrow();
        assertThat(incremental.status()).isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(embeddingModel.embeddedTexts() - embeddedBeforeIncremental).isEqualTo(3);
        assertThat(catalog.get(reporting.id()).lastIndexedCommit()).isEqualTo(REPORTING_V2);

        KnowledgeSnapshot afterIncremental = snapshot();
        assertThat(afterIncremental.activeFiles()).isEqualTo(initial.activeFiles());
        assertThat(afterIncremental.chunks()).isEqualTo(initial.chunks());
        assertThat(afterIncremental.readyEmbeddings()).isEqualTo(afterIncremental.chunks());
        assertThat(activePath(LEGACY_REPORT)).isFalse();
        assertThat(activePath(OLD_REPORT_QUERIES)).isFalse();
        assertThat(activePath(NEW_REPORT_QUERIES)).isTrue();
        assertThat(activeChunkContains("obsolete-legacy-report-marker")).isFalse();
        assertThat(activeChunkContains("current-projection-summary")).isTrue();
        assertThat(unchangedReportingFilesStillPinnedToV1()).isPositive();
        assertEveryActiveFactHasEvidence();

        int jobCountBeforeDuplicate = jobCount();
        int readsBeforeDuplicate = gitLab.totalReads();
        PushWebhookResult duplicate = webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("release-delivery-2", "release-event-2"),
                pushPayload(REPORTING_PROJECT, REPORTING_V1, REPORTING_V2));
        assertThat(duplicate.stableIdentity()).isEqualTo(accepted.stableIdentity());
        assertThat(indexingWorker.runOne()).isFalse();
        assertThat(jobCount()).isEqualTo(jobCountBeforeDuplicate);
        assertThat(gitLab.totalReads()).isEqualTo(readsBeforeDuplicate);
        KnowledgeSnapshot afterDuplicate = snapshot();
        assertThat(afterDuplicate).isEqualTo(afterIncremental);

        assertDirectAndExplanatoryQuestions(source.id(), reporting.id());
        assertVerifiedDiagrams(source.id(), reporting.id());
        writeReleaseEvidence(new ReleaseEvidence(
                Instant.now(),
                List.of(
                        new FixtureRepository("source-service", SOURCE_PROJECT, "main", SOURCE_V1),
                        new FixtureRepository("reporting-service", REPORTING_PROJECT, "main", REPORTING_V2)),
                Map.of(
                        "sourceFull", sourceJobId,
                        "reportingFull", reportingJobId,
                        "reportingIncremental", incremental.id()),
                initial,
                afterIncremental,
                afterDuplicate,
                Map.of(
                        "changedFilesRead", gitLab.readsSinceClear(),
                        "duplicateDeliveryCreatedJob", false,
                        "allFactsEvidenceLinked", true,
                        "diagramsEvidenceVerified", true)));
    }

    @Test
    void kafkaSuccessorRemovesOnlyTheOldEventPath() {
        assertIsolatedSourceSuccessor(SourceSuccessor.KAFKA);
    }

    @Test
    void httpSuccessorRemovesOnlyTheOldEndpointPath() {
        assertIsolatedSourceSuccessor(SourceSuccessor.HTTP);
    }

    @Test
    void databaseSuccessorRemovesOnlyTheOldSharedTablePath() {
        assertIsolatedSourceSuccessor(SourceSuccessor.DATABASE);
    }

    private void assertIsolatedSourceSuccessor(SourceSuccessor successor) {
        ServiceCatalogView source = register(
                "source-service", SOURCE_REPOSITORY, SOURCE_PROJECT);
        ServiceCatalogView reporting = register(
                "reporting-service", REPORTING_REPOSITORY, REPORTING_PROJECT);
        requestAndCompleteFullIndex(source.id());
        requestAndCompleteFullIndex(reporting.id());
        assertPathFamilies(true, true, true);

        String successorSha = switch (successor) {
            case KAFKA -> {
                gitLab.advanceSourceKafkaSuccessor();
                yield SOURCE_KAFKA_V2;
            }
            case HTTP -> {
                gitLab.advanceSourceHttpSuccessor();
                yield SOURCE_HTTP_V2;
            }
            case DATABASE -> {
                gitLab.advanceSourceDatabaseSuccessor();
                yield SOURCE_DATABASE_V2;
            }
        };
        webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("successor-" + successor.name().toLowerCase(), null),
                pushPayload(SOURCE_PROJECT, SOURCE_V1, successorSha));
        assertThat(indexingWorker.runOne()).isTrue();
        drainEmbeddings();

        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(successorSha);
        assertThat(catalog.get(source.id()).architectureProjectionStatus()).isEqualTo("READY");
        switch (successor) {
            case KAFKA -> assertPathFamilies(false, true, true);
            case HTTP -> assertPathFamilies(true, false, true);
            case DATABASE -> assertPathFamilies(true, true, false);
        }
    }

    private void assertPathFamilies(boolean kafka, boolean http, boolean database) {
        assertThat(hasConfirmedCrossServicePath(
                        "EVENT_CHANNEL", "resource.changed", "PRODUCES_EVENT", "CONSUMES_EVENT"))
                .isEqualTo(kafka);
        assertThat(hasConfirmedCrossServicePath(
                        "API_ENDPOINT", "GET /api/resources/{id}", "CALLS_HTTP", "EXPOSES_API"))
                .isEqualTo(http);
        assertThat(hasConfirmedCrossServicePath(
                        "DATA_RESOURCE", "application.resources", "WRITES_TABLE", "READS_TABLE"))
                .isEqualTo(database);
    }

    private boolean hasConfirmedCrossServicePath(
            String resourceKind,
            String canonicalKey,
            String firstInteraction,
            String secondInteraction) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM active_service_resource_interaction first_edge
                            JOIN active_service_resource_interaction second_edge
                              ON second_edge.resource_id = first_edge.resource_id
                             AND second_edge.service_id <> first_edge.service_id
                            JOIN canonical_architecture_resource resource
                              ON resource.id = first_edge.resource_id
                            WHERE first_edge.status = 'CONFIRMED'
                              AND second_edge.status = 'CONFIRMED'
                              AND first_edge.interaction_type = :firstInteraction
                              AND second_edge.interaction_type = :secondInteraction
                              AND resource.resource_kind = :resourceKind
                              AND resource.canonical_key = :canonicalKey
                        )
                        """)
                .param("firstInteraction", firstInteraction)
                .param("secondInteraction", secondInteraction)
                .param("resourceKind", resourceKind)
                .param("canonicalKey", canonicalKey)
                .query(Boolean.class)
                .single();
    }

    @Test
    void keepsProviderAndParserFailuresTruthfulSanitizedAndBehindTheSuccessfulCommit() {
        ServiceCatalogView source = register(
                "source-service", SOURCE_REPOSITORY, SOURCE_PROJECT);
        requestAndCompleteFullIndex(source.id());

        gitLab.advanceSourceForProviderRetry();
        webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("provider-retry", null),
                pushPayload(SOURCE_PROJECT, SOURCE_V1, SOURCE_PROVIDER_RETRY));
        assertThat(indexingWorker.runOne()).isTrue();
        embeddingModel.failNextTransiently();
        assertThat(embeddingWorker.processAvailableBatch()).isPositive();
        IndexingJob awaitingRetry = jobs.recent(source.id(), 5).getFirst();
        assertThat(awaitingRetry.status()).isEqualTo(IndexingJobStatus.EMBEDDING_PENDING);
        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_V1);
        drainEmbeddings();
        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_PROVIDER_RETRY);

        gitLab.advanceSourceToParserFailure();
        webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("parser-failure", null),
                pushPayload(SOURCE_PROJECT, SOURCE_PROVIDER_RETRY, SOURCE_PARSER_FAILURE));
        assertThat(indexingWorker.runOne()).isTrue();

        IndexingJob failed = jobs.recent(source.id(), 5).getFirst();
        assertThat(failed.status()).isEqualTo(IndexingJobStatus.FAILED);
        assertThat(failed.failureSummary())
                .isEqualTo("INDEXING_FAILURE:IllegalStateException")
                .doesNotContain("fixture-parser-credential");
        assertThat(failed.failureDetail())
                .startsWith("IllegalStateException: analyzer crashed, password=***")
                .doesNotContain("fixture-parser-credential");
        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_PROVIDER_RETRY);
        assertThat(catalog.get(source.id()).lastIndexingStatus()).isEqualTo("FAILED");
        assertThat(activePath(PARSER_FAILURE_PATH)).isFalse();
    }

    @Test
    void recoversTheSameDurableFullJobAfterAStaleWorkerLease() {
        ServiceCatalogView source = register(
                "source-service", SOURCE_REPOSITORY, SOURCE_PROJECT);
        ManualFullReindexPort.ReindexReceipt receipt = manualReindex.request(reference(source.id()));
        IndexingJob abandoned = jobs.claimNext().orElseThrow();
        assertThat(abandoned.id()).isEqualTo(receipt.requestId());
        assertThat(abandoned.attemptCount()).isOne();

        jdbc.sql("""
                        UPDATE indexing_job
                        SET heartbeat_at = CURRENT_TIMESTAMP - INTERVAL '10 minutes'
                        WHERE id = :jobId
                        """)
                .param("jobId", abandoned.id())
                .update();

        assertThat(indexingWorker.runOne()).isTrue();
        drainEmbeddings();
        IndexingJob recovered = jobs.find(abandoned.id()).orElseThrow();
        assertThat(recovered.status()).isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(recovered.attemptCount()).isEqualTo(2);
        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_V1);
        assertThat(snapshot().readyEmbeddings()).isEqualTo(snapshot().chunks());
    }

    @Test
    void reportsUnavailableGitLabWithRedactedProviderDetailAndWithoutAdvancingSuccess() {
        ServiceCatalogView source = register(
                "source-service", SOURCE_REPOSITORY, SOURCE_PROJECT);
        requestAndCompleteFullIndex(source.id());
        gitLab.advanceSourceForProviderRetry();
        gitLab.failNextCompare(new SourceClientException(
                SourceFailureType.TRANSIENT_FAILURE,
                "upstream response carried access_token=fixture-access-token"));

        webhooks.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("gitlab-unavailable", null),
                pushPayload(SOURCE_PROJECT, SOURCE_V1, SOURCE_PROVIDER_RETRY));
        assertThat(indexingWorker.runOne()).isTrue();

        IndexingJob retryable = jobs.recent(source.id(), 5).getFirst();
        assertThat(retryable.status()).isEqualTo(IndexingJobStatus.RETRYABLE);
        assertThat(retryable.failureSummary())
                .isEqualTo("SOURCE_TRANSIENT_FAILURE")
                .doesNotContain("access_token");
        assertThat(retryable.failureDetail())
                .startsWith("SourceClientException: upstream response carried access_token=***")
                .doesNotContain("fixture-access-token");
        assertThat(catalog.get(source.id()).lastIndexedCommit()).isEqualTo(SOURCE_V1);
    }

    private ServiceCatalogView register(String name, String repository, long projectId) {
        return catalog.register(new RegisterServiceCommand(
                name, "GITLAB", repository, projectId, "main", null, true));
    }

    private UUID requestAndCompleteFullIndex(UUID serviceId) {
        ManualFullReindexPort.ReindexReceipt receipt = manualReindex.request(reference(serviceId));
        assertThat(receipt.accepted()).isTrue();
        assertThat(indexingWorker.runOne()).isTrue();
        drainEmbeddings();
        IndexingJob completed = jobs.find(receipt.requestId()).orElseThrow();
        assertThat(completed.status()).isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(completed.totalFiles()).isPositive();
        assertThat(completed.processedFiles()).isEqualTo(completed.totalFiles());
        return completed.id();
    }

    private CatalogServiceReference reference(UUID serviceId) {
        return catalogLookup.findService(serviceId).orElseThrow();
    }

    private void drainEmbeddings() {
        for (int attempt = 0; attempt < 50; attempt++) {
            int processed = embeddingWorker.processAvailableBatch();
            int pending = jdbc.sql("SELECT COUNT(*) FROM chunk_embedding WHERE status = 'PENDING'")
                    .query(Integer.class)
                    .single();
            if (processed == 0 && pending == 0) {
                drainLinking();
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("embedding work did not quiesce");
    }

    private void drainLinking() {
        for (int attempt = 0; attempt < 50; attempt++) {
            if (!linkingWorker.runOne()) {
                int pending = jdbc.sql("""
                                SELECT COUNT(*)
                                FROM architecture_reconciliation_job
                                WHERE status IN ('PENDING', 'RUNNING', 'RETRY')
                                """)
                        .query(Integer.class)
                        .single();
                if (pending == 0) {
                    return;
                }
            }
        }
        throw new AssertionError("architecture reconciliation did not quiesce");
    }

    private void assertDirectAndExplanatoryQuestions(UUID source, UUID reporting) {
        var direct = chat.ask(new ChatCommand(
                null, "Who consumes `resource.changed`?", Set.of(source, reporting)));
        assertThat(direct.mode()).isEqualTo(ChatResponseMode.DIRECT);
        assertThat(direct.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(direct.answer()).contains("reporting-service", "resource.changed");
        assertThat(direct.evidence()).isNotEmpty().allSatisfy(evidence -> {
            assertThat(evidence.commitSha()).matches("[0-9a-f]{40}");
            assertThat(evidence.startLine()).isPositive();
            assertThat(evidence.endLine()).isGreaterThanOrEqualTo(evidence.startLine());
            assertThat(evidence.url())
                    .contains("/-/blob/" + evidence.commitSha() + "/")
                    .contains(evidence.filePath());
        });

        var scoped = chat.ask(new ChatCommand(
                null, "Who consumes `resource.changed`?", Set.of(source)));
        assertThat(scoped.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);

        var unknown = chat.ask(new ChatCommand(
                null, "Who consumes `unknown.fixture.topic`?", Set.of(source, reporting)));
        assertThat(unknown.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(unknown.status()).isEqualTo(ChatAnswerStatus.INSUFFICIENT_DATA);

        var httpCaller = chat.ask(new ChatCommand(
                null,
                "Which service calls endpoint `/api/resources/{id}`?",
                Set.of(source, reporting)));
        assertThat(httpCaller.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(httpCaller.answer()).contains("reporting-service", "/api/resources/{id}");
        assertThat(httpCaller.projectionAvailability())
                .isEqualTo(kz.kazdream.archmind.linking.domain.ProjectionAvailability.READY);

        var explanation = chat.ask(new ChatCommand(
                null,
                "Explain the flow of `resource.changed` through the selected services",
                Set.of(source, reporting)));
        assertThat(explanation.mode()).isEqualTo(ChatResponseMode.LLM);
        assertThat(explanation.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(explanation.evidence()).isNotEmpty();
        assertThat(explanation.pathAvailability())
                .isEqualTo(kz.kazdream.archmind.linking.domain.PathAvailability.READY);
        assertThat(explanation.diagram()).isNotNull();
        assertThat(explanation.diagram().edges()).hasSize(2);

        chatModel.rejectNextAnswer();
        var rejected = chat.ask(new ChatCommand(
                null, "Explain the resource architecture", Set.of(source, reporting)));
        assertThat(rejected.answer()).isEqualTo(GroundedChatService.INSUFFICIENT_DATA);
        assertThat(rejected.evidence()).isEmpty();
    }

    private void assertVerifiedDiagrams(UUID source, UUID reporting) {
        for (DiagramType type : List.of(
                DiagramType.REST, DiagramType.KAFKA, DiagramType.DATA, DiagramType.COMBINED)) {
            var diagram = diagrams.generate(new DiagramCommand(
                            "release verification", Set.of(source, reporting), type, Set.of(), Set.of()))
                    .orElseThrow();
            assertThat(diagram.mermaid()).startsWith("flowchart LR");
            assertThat(diagram.edges()).isNotEmpty();
            assertThat(diagram.evidence()).isNotEmpty();
            diagram.edges().forEach(edge -> {
                UUID relationId = UUID.fromString(edge.id().substring("relation:".length()));
                int storedRelation = jdbc.sql("""
                                SELECT COUNT(*)
                                FROM supported_architecture_relation
                                WHERE id = :id
                                """)
                        .param("id", relationId)
                        .query(Integer.class)
                        .single();
                int projectedInteraction = jdbc.sql("""
                                SELECT COUNT(*)
                                FROM active_service_resource_interaction
                                WHERE id = :id
                                """)
                        .param("id", relationId)
                        .query(Integer.class)
                        .single();
                assertThat(storedRelation + projectedInteraction).isOne();
                assertThat(edge.evidenceIds()).isNotEmpty().allSatisfy(evidenceId -> {
                    int relationEvidence = jdbc.sql("""
                                    SELECT COUNT(*)
                                    FROM architecture_relation_evidence link
                                    JOIN active_evidence evidence ON evidence.id = link.evidence_id
                                    WHERE link.relation_id = :relationId
                                      AND link.evidence_id = :evidenceId
                                    """)
                            .param("relationId", relationId)
                            .param("evidenceId", evidenceId)
                            .query(Integer.class)
                            .single();
                    int interactionEvidence = jdbc.sql("""
                                    SELECT COUNT(*)
                                    FROM service_resource_interaction_evidence link
                                    JOIN active_evidence evidence ON evidence.id = link.evidence_id
                                    WHERE link.interaction_id = :relationId
                                      AND link.evidence_id = :evidenceId
                                    """)
                            .param("relationId", relationId)
                            .param("evidenceId", evidenceId)
                            .query(Integer.class)
                            .single();
                    assertThat(relationEvidence + interactionEvidence).isOne();
                });
            });
        }
    }

    private void assertEveryActiveFactHasEvidence() {
        int nodesWithoutEvidence = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM supported_architecture_node node
                        WHERE NOT EXISTS (
                            SELECT 1
                            FROM architecture_node_evidence link
                            JOIN active_evidence evidence ON evidence.id = link.evidence_id
                            WHERE link.node_id = node.id
                        )
                        """).query(Integer.class).single();
        int relationsWithoutEvidence = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM supported_architecture_relation relation
                        WHERE NOT EXISTS (
                            SELECT 1
                            FROM architecture_relation_evidence link
                            JOIN active_evidence evidence ON evidence.id = link.evidence_id
                            WHERE link.relation_id = relation.id
                        )
                        """).query(Integer.class).single();
        int chunksWithoutEvidence = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM active_code_chunk chunk
                        WHERE NOT EXISTS (
                            SELECT 1
                            FROM code_chunk_evidence link
                            JOIN active_evidence evidence ON evidence.id = link.evidence_id
                            WHERE link.chunk_id = chunk.id
                        )
                        """).query(Integer.class).single();
        int invalidEvidence = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM active_evidence
                        WHERE commit_sha !~ '^[0-9a-f]{40}([0-9a-f]{24})?$'
                           OR start_line < 1
                           OR end_line < start_line
                           OR analyzer_name = ''
                           OR confidence < 0
                           OR confidence > 1
                        """).query(Integer.class).single();

        assertThat(nodesWithoutEvidence).isZero();
        assertThat(relationsWithoutEvidence).isZero();
        assertThat(chunksWithoutEvidence).isZero();
        assertThat(invalidEvidence).isZero();
    }

    private KnowledgeSnapshot snapshot() {
        return new KnowledgeSnapshot(
                jdbc.sql("SELECT COUNT(*) FROM registered_service")
                        .query(Integer.class).single(),
                jdbc.sql("SELECT COUNT(*) FROM indexed_file WHERE retired_at IS NULL")
                        .query(Integer.class).single(),
                groupedCounts("supported_architecture_node", "node_type"),
                groupedCounts("supported_architecture_relation", "relation_type"),
                jdbc.sql("SELECT COUNT(*) FROM active_evidence")
                        .query(Integer.class).single(),
                jdbc.sql("SELECT COUNT(*) FROM active_code_chunk")
                        .query(Integer.class).single(),
                jdbc.sql("""
                                SELECT COUNT(*)
                                FROM chunk_embedding embedding
                                JOIN active_code_chunk chunk ON chunk.id = embedding.chunk_id
                                WHERE embedding.status = 'READY'
                                  AND embedding.embedding IS NOT NULL
                                  AND vector_dims(embedding.embedding) = :dimensions
                                """)
                        .param("dimensions", EmbeddingProperties.APPROVED_DIMENSIONS)
                        .query(Integer.class).single());
    }

    private Map<String, Integer> groupedCounts(String table, String typeColumn) {
        if (!(table.equals("supported_architecture_node") && typeColumn.equals("node_type"))
                && !(table.equals("supported_architecture_relation") && typeColumn.equals("relation_type"))) {
            throw new IllegalArgumentException("unsupported release count query");
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.sql("SELECT " + typeColumn + ", COUNT(*) FROM " + table
                        + " GROUP BY " + typeColumn + " ORDER BY " + typeColumn)
                .query((rs, row) -> Map.entry(rs.getString(1), rs.getInt(2)))
                .list()
                .forEach(entry -> counts.put(entry.getKey(), entry.getValue()));
        return Map.copyOf(counts);
    }

    private boolean activePath(String path) {
        return jdbc.sql("SELECT COUNT(*) FROM indexed_file WHERE path = :path AND retired_at IS NULL")
                .param("path", path)
                .query(Integer.class)
                .single() > 0;
    }

    private boolean activeChunkContains(String marker) {
        return jdbc.sql("SELECT COUNT(*) FROM active_code_chunk WHERE content LIKE :marker")
                .param("marker", "%" + marker + "%")
                .query(Integer.class)
                .single() > 0;
    }

    private int unchangedReportingFilesStillPinnedToV1() {
        return jdbc.sql("""
                        SELECT COUNT(*)
                        FROM indexed_file file
                        JOIN source_repository repository ON repository.id = file.repository_id
                        WHERE repository.remote_uri = :repository
                          AND file.retired_at IS NULL
                          AND file.commit_sha = :commit
                        """)
                .param("repository", REPORTING_REPOSITORY)
                .param("commit", REPORTING_V1)
                .query(Integer.class)
                .single();
    }

    private int jobCount() {
        return jdbc.sql("SELECT COUNT(*) FROM indexing_job").query(Integer.class).single();
    }

    private void writeReleaseEvidence(ReleaseEvidence evidence) throws IOException {
        Path directory = Path.of(System.getProperty("user.dir"), "target", "release-verification");
        Files.createDirectories(directory);
        Files.writeString(
                directory.resolve("mvp-acceptance-evidence.json"),
                objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(evidence),
                StandardCharsets.UTF_8);
    }

    private static String pushPayload(long projectId, String before, String after) {
        return """
                {
                  "object_kind": "push",
                  "project": {"id": %d},
                  "ref": "refs/heads/main",
                  "before": "%s",
                  "after": "%s"
                }
                """.formatted(projectId, before, after);
    }

    private record KnowledgeSnapshot(
            int services,
            int activeFiles,
            Map<String, Integer> nodeTypes,
            Map<String, Integer> relationTypes,
            int evidence,
            int chunks,
            int readyEmbeddings) {}

    private record FixtureRepository(
            String name, long projectId, String branch, String commitSha) {}

    private record ReleaseEvidence(
            Instant capturedAt,
            List<FixtureRepository> repositories,
            Map<String, UUID> jobIds,
            KnowledgeSnapshot afterInitialFullIndex,
            KnowledgeSnapshot afterIncremental,
            KnowledgeSnapshot afterDuplicateDelivery,
            Map<String, Object> checks) {}

    private enum SourceSuccessor {
        KAFKA,
        HTTP,
        DATABASE
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ReleaseFixtureConfiguration {

        @Bean
        @Primary
        FixtureEmbeddingModel fixtureEmbeddingModel() {
            return new FixtureEmbeddingModel();
        }

        @Bean
        @Primary
        FixtureGroundedChatModel fixtureGroundedChatModel() {
            return new FixtureGroundedChatModel();
        }

        @Bean
        FileAnalyzer parserFailureFixtureAnalyzer() {
            return new FileAnalyzer() {
                @Override
                public String name() {
                    return "release-parser-failure";
                }

                @Override
                public String version() {
                    return "1.0.0";
                }

                @Override
                public boolean supports(IndexingFileInput file) {
                    return file.path().endsWith(".fixturefailure");
                }

                @Override
                public FileAnalysisResult analyze(IndexingFileInput file) {
                    throw new IllegalStateException(
                            "analyzer crashed, password=fixture-parser-credential");
                }
            };
        }
    }

    static final class FixtureEmbeddingModel implements EmbeddingModelPort {

        private final AtomicInteger embeddedTexts = new AtomicInteger();
        private final AtomicBoolean failNext = new AtomicBoolean();

        @Override
        public List<float[]> embed(List<String> texts) {
            if (failNext.compareAndSet(true, false)) {
                throw new EmbeddingModelException("fixture provider timeout with secret", true);
            }
            embeddedTexts.addAndGet(texts.size());
            return texts.stream().map(FixtureEmbeddingModel::vector).toList();
        }

        void failNextTransiently() {
            failNext.set(true);
        }

        int embeddedTexts() {
            return embeddedTexts.get();
        }

        void reset() {
            embeddedTexts.set(0);
            failNext.set(false);
        }

        private static float[] vector(String text) {
            float[] vector = new float[EmbeddingProperties.APPROVED_DIMENSIONS];
            int first = Math.floorMod(text.hashCode(), vector.length);
            vector[first] = 1.0f;
            vector[(first + 1) % vector.length] = 0.25f;
            return vector;
        }
    }

    static final class FixtureGroundedChatModel implements GroundedChatModelPort {

        private final AtomicBoolean rejectNext = new AtomicBoolean();

        @Override
        public GroundedModelResponse answer(GroundedModelRequest request) {
            if (rejectNext.compareAndSet(true, false)) {
                return new GroundedModelResponse(List.of(new GroundedClaim(
                        "Invented fixture relation",
                        List.of(UUID.randomUUID().toString()),
                        null)));
            }
            if (!request.paths().isEmpty()) {
                var path = request.paths().getFirst();
                Map<String, kz.kazdream.archmind.chat.application.GroundingItem> byRelation =
                        request.context().stream()
                                .filter(item -> item.relation() != null)
                                .collect(java.util.stream.Collectors.toMap(
                                        item -> item.relation().id(),
                                        java.util.function.Function.identity(),
                                        (left, right) -> left,
                                        LinkedHashMap::new));
                List<GroundedClaim> claims = path.orderedStepIds().stream()
                        .map(byRelation::get)
                        .map(item -> new GroundedClaim(
                                "Verified step " + item.relation().source()
                                        + " to " + item.relation().target(),
                                item.evidenceIds(),
                                new GroundedRelationClaim(
                                        item.relation().id(),
                                        item.relation().type(),
                                        item.relation().source(),
                                        item.relation().target()),
                                path.id()))
                        .toList();
                return new GroundedModelResponse(claims);
            }
            List<String> evidenceIds = request.context().stream()
                    .flatMap(item -> item.evidenceIds().stream())
                    .distinct()
                    .toList();
            return new GroundedModelResponse(List.of(new GroundedClaim(
                    "Stored evidence confirms the selected resource architecture",
                    evidenceIds,
                    null)));
        }

        void rejectNextAnswer() {
            rejectNext.set(true);
        }

        void reset() {
            rejectNext.set(false);
        }
    }

    static final class FixtureGitLabClient implements SourceRepositoryClient {

        @Override
        public SourceProvider provider() {
            return SourceProvider.GITLAB;
        }

        private final Map<Long, RepositoryState> repositories = new LinkedHashMap<>();
        private final List<String> reads = new CopyOnWriteArrayList<>();
        private final AtomicInteger clearReadOffset = new AtomicInteger();
        private volatile SourceClientException nextCompareFailure;

        void reset() {
            repositories.clear();
            reads.clear();
            clearReadOffset.set(0);
            nextCompareFailure = null;
            install(
                    SOURCE_PROJECT,
                    "source-service",
                    SOURCE_REPOSITORY,
                    SOURCE_V1,
                    repository("acceptance/source-service"));
            install(
                    REPORTING_PROJECT,
                    "reporting-service",
                    REPORTING_REPOSITORY,
                    REPORTING_V1,
                    repository("acceptance/reporting-service"));
        }

        void advanceReportingToV2() {
            RepositoryState state = required(REPORTING_PROJECT);
            Map<String, String> next = new LinkedHashMap<>(state.commits().get(REPORTING_V1));
            next.remove(LEGACY_REPORT);
            next.remove(OLD_REPORT_QUERIES);
            next.put(REPORTING_CONTROLLER, resource(
                    "acceptance/reporting-service-v2/" + REPORTING_CONTROLLER));
            next.put(REPORT_EXPORT_CONTROLLER, resource(
                    "acceptance/reporting-service-v2/" + REPORT_EXPORT_CONTROLLER));
            next.put(NEW_REPORT_QUERIES, resource(
                    "acceptance/reporting-service-v2/" + NEW_REPORT_QUERIES));
            state.commits().put(REPORTING_V2, Map.copyOf(next));
            state.changes().put(REPORTING_V1 + ":" + REPORTING_V2, List.of(
                    new SourceFileChange(SourceChangeType.ADDED,
                            REPORT_EXPORT_CONTROLLER, REPORT_EXPORT_CONTROLLER),
                    new SourceFileChange(SourceChangeType.MODIFIED,
                            REPORTING_CONTROLLER, REPORTING_CONTROLLER),
                    new SourceFileChange(SourceChangeType.DELETED,
                            LEGACY_REPORT, LEGACY_REPORT),
                    new SourceFileChange(SourceChangeType.RENAMED,
                            OLD_REPORT_QUERIES, NEW_REPORT_QUERIES)));
            state.head(REPORTING_V2);
        }

        void advanceSourceKafkaSuccessor() {
            advanceSourceSingleFile(
                    SOURCE_KAFKA_V2,
                    SOURCE_EVENTS,
                    "acceptance/source-service-kafka-successor/" + SOURCE_EVENTS);
        }

        void advanceSourceHttpSuccessor() {
            advanceSourceSingleFile(
                    SOURCE_HTTP_V2,
                    SOURCE_CONTROLLER,
                    "acceptance/source-service-http-successor/" + SOURCE_CONTROLLER);
        }

        void advanceSourceDatabaseSuccessor() {
            advanceSourceSingleFile(
                    SOURCE_DATABASE_V2,
                    SOURCE_PERSISTENCE,
                    "acceptance/source-service-database-successor/" + SOURCE_PERSISTENCE);
        }

        private void advanceSourceSingleFile(
                String successorSha, String path, String fixtureResource) {
            RepositoryState state = required(SOURCE_PROJECT);
            Map<String, String> next = new LinkedHashMap<>(state.commits().get(SOURCE_V1));
            next.put(path, resource(fixtureResource));
            state.commits().put(successorSha, Map.copyOf(next));
            state.changes().put(SOURCE_V1 + ":" + successorSha, List.of(
                    new SourceFileChange(SourceChangeType.MODIFIED, path, path)));
            state.head(successorSha);
        }

        void advanceSourceForProviderRetry() {
            RepositoryState state = required(SOURCE_PROJECT);
            String controller = "src/main/java/com/acme/source/ResourceController.java";
            Map<String, String> next = new LinkedHashMap<>(state.commits().get(SOURCE_V1));
            next.put(controller, next.get(controller).replace("ACTIVE", "ARCHIVED"));
            state.commits().put(SOURCE_PROVIDER_RETRY, Map.copyOf(next));
            state.changes().put(SOURCE_V1 + ":" + SOURCE_PROVIDER_RETRY, List.of(
                    new SourceFileChange(SourceChangeType.MODIFIED, controller, controller)));
            state.head(SOURCE_PROVIDER_RETRY);
        }

        void advanceSourceToParserFailure() {
            RepositoryState state = required(SOURCE_PROJECT);
            Map<String, String> next = new LinkedHashMap<>(state.commits().get(SOURCE_PROVIDER_RETRY));
            next.put(PARSER_FAILURE_PATH, resource("acceptance/failures/ParserFailure.fixturefailure"));
            state.commits().put(SOURCE_PARSER_FAILURE, Map.copyOf(next));
            state.changes().put(SOURCE_PROVIDER_RETRY + ":" + SOURCE_PARSER_FAILURE, List.of(
                    new SourceFileChange(SourceChangeType.ADDED,
                            PARSER_FAILURE_PATH, PARSER_FAILURE_PATH)));
            state.head(SOURCE_PARSER_FAILURE);
        }

        void failNextCompare(SourceClientException failure) {
            nextCompareFailure = failure;
        }

        void clearReads() {
            clearReadOffset.set(reads.size());
        }

        List<String> readsSinceClear() {
            return List.copyOf(reads.subList(clearReadOffset.get(), reads.size()));
        }

        int totalReads() {
            return reads.size();
        }

        @Override
        public SourceProject getProject(RepositoryCoordinates repository) {
            long projectId = projectId(repository);
            RepositoryState state = required(projectId);
            String web = state.repositoryUrl().substring(0, state.repositoryUrl().length() - 4);
            String projectPath = web.substring(web.indexOf("/platform/") + 1);
            return new SourceProject(
                    projectId,
                    web,
                    state.repositoryUrl(),
                    "git@gitlab.example.com:" + projectPath + ".git");
        }

        @Override
        public SourceBranch getBranch(RepositoryCoordinates repository, String branch) {
            assertThat(branch).isEqualTo("main");
            return new SourceBranch("main", required(projectId(repository)).head());
        }

        @Override
        public SourceCommit getCommit(RepositoryCoordinates repository, String commitSha) {
            RepositoryState state = required(projectId(repository));
            if (!state.commits().containsKey(commitSha)) {
                throw new SourceClientException(SourceFailureType.INVALID_REQUEST, "unknown fixture commit");
            }
            return new SourceCommit(commitSha, COMMITTED_AT, COMMITTED_AT);
        }

        @Override
        public List<SourceFileChange> compare(
                RepositoryCoordinates repository, String beforeSha, String afterSha) {
            SourceClientException failure = nextCompareFailure;
            if (failure != null) {
                nextCompareFailure = null;
                throw failure;
            }
            RepositoryState state = required(projectId(repository));
            List<SourceFileChange> changes = state.changes().get(beforeSha + ":" + afterSha);
            if (changes == null) {
                throw new SourceClientException(
                        SourceFailureType.INVALID_REQUEST,
                        "missing fixture comparison " + beforeSha + ":" + afterSha);
            }
            return changes;
        }

        @Override
        public List<String> listFiles(RepositoryCoordinates repository, String commitSha) {
            return required(projectId(repository)).commits().get(commitSha).keySet().stream().sorted().toList();
        }

        @Override
        public String readFile(RepositoryCoordinates repository, String path, String commitSha) {
            reads.add(path);
            String content = required(projectId(repository)).commits().get(commitSha).get(path);
            if (content == null) {
                throw new SourceClientException(SourceFailureType.FILE_NOT_FOUND, "fixture file not found");
            }
            return content;
        }

        private void install(
                long projectId,
                String name,
                String repositoryUrl,
                String head,
                Map<String, String> files) {
            Map<String, Map<String, String>> commits = new LinkedHashMap<>();
            commits.put(head, Map.copyOf(files));
            repositories.put(projectId, new RepositoryState(
                    name, repositoryUrl, head, commits, new LinkedHashMap<>()));
        }

        private long projectId(RepositoryCoordinates repository) {
            if (repository.resolved()) {
                return repository.projectId();
            }
            return repositories.entrySet().stream()
                    .filter(entry -> entry.getValue().repositoryUrl().equals(repository.repositoryUrl()))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElseThrow(() -> new SourceClientException(
                            SourceFailureType.PROJECT_NOT_FOUND, "fixture project not found"));
        }

        private RepositoryState required(long projectId) {
            RepositoryState state = repositories.get(projectId);
            if (state == null) {
                throw new SourceClientException(SourceFailureType.PROJECT_NOT_FOUND, "fixture project not found");
            }
            return state;
        }

        private static Map<String, String> repository(String root) {
            Map<String, String> files = new LinkedHashMap<>();
            resource(root + "/files.txt").lines()
                    .map(String::strip)
                    .filter(line -> !line.isBlank())
                    .forEach(path -> files.put(path, resource(root + "/" + path)));
            return Map.copyOf(files);
        }

        private static String resource(String path) {
            try (InputStream input = MvpReleaseAcceptanceTest.class
                    .getClassLoader().getResourceAsStream(path)) {
                if (input == null) {
                    throw new IllegalArgumentException("missing release fixture " + path);
                }
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new IllegalStateException("cannot read release fixture " + path, exception);
            }
        }

        private static final class RepositoryState {
            private final String name;
            private final String repositoryUrl;
            private String head;
            private final Map<String, Map<String, String>> commits;
            private final Map<String, List<SourceFileChange>> changes;

            private RepositoryState(
                    String name,
                    String repositoryUrl,
                    String head,
                    Map<String, Map<String, String>> commits,
                    Map<String, List<SourceFileChange>> changes) {
                this.name = name;
                this.repositoryUrl = repositoryUrl;
                this.head = head;
                this.commits = commits;
                this.changes = changes;
            }

            String name() {
                return name;
            }

            String repositoryUrl() {
                return repositoryUrl;
            }

            String head() {
                return head;
            }

            void head(String head) {
                this.head = head;
            }

            Map<String, Map<String, String>> commits() {
                return commits;
            }

            Map<String, List<SourceFileChange>> changes() {
                return changes;
            }
        }
    }
}
