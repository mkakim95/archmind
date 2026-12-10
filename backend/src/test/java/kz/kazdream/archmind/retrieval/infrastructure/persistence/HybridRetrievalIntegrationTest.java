package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.sql.DataSource;
import kz.kazdream.archmind.chat.application.ChatCommand;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.SemanticChunkCandidate;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.retrieval.application.HybridRetrievalService;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.support.AcceptingSourceValidation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "archmind.indexing.poll-interval=1h",
            "archmind.ai.embedding.poll-interval=1h"
        })
@Testcontainers(disabledWithoutDocker = true)
@Import(HybridRetrievalIntegrationTest.SourceValidationStub.class)
class HybridRetrievalIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-07-22T04:00:00Z");
    private static final String FIRST_SHA = "a".repeat(40);
    private static final String SECOND_SHA = "b".repeat(40);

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
    IndexingFileStore knowledge;

    @Autowired
    EmbeddingWorkStore embeddingWork;

    @Autowired
    IndexingJobLifecycle lifecycle;

    @Autowired
    HybridRetrievalService retrieval;

    @Autowired
    JdbcRetrievalQueryAdapter retrievalQueries;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    GroundedChatUseCase chat;

    private UUID ordersService;
    private UUID auditService;

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE TABLE registered_service CASCADE").update();
        ordersService = register("orders", 701);
        auditService = register("audit", 702);
    }

    @Test
    void retrievesExactTextAndVectorsWithoutCrossServiceLeakageAndRemovesStaleContent() {
        indexConsumer(ordersService, 701, FIRST_SHA, "OrdersConsumer", unitVector(0));
        indexConsumer(auditService, 702, FIRST_SHA, "AuditConsumer", unitVector(1));

        var exact = retrieval.retrieve(RetrievalRequest.defaults(
                "Who consumes `resource.changed`?", Set.of(ordersService)));
        assertThat(exact.directStructuredAnswer()).isTrue();
        assertThat(exact.results())
                .singleElement()
                .satisfies(result -> {
                    assertThat(result.serviceId()).isEqualTo(ordersService);
                    assertThat(result.content()).contains("orders", "resource.changed");
                    assertThat(result.evidence()).singleElement()
                            .satisfies(evidence -> assertThat(evidence.commitSha()).isEqualTo(FIRST_SHA));
                });

        var text = retrieval.retrieve(new RetrievalRequest(
                "resource.changed", Set.of(ordersService), 10, 4_000));
        assertThat(text.results())
                .allSatisfy(result -> assertThat(result.serviceId()).isEqualTo(ordersService))
                .anySatisfy(result -> assertThat(result.content()).contains("OrdersConsumer"));

        var semantic = retrievalQueries.searchSemantic(
                unitVector(0), Set.of(ordersService), 10);
        assertThat(semantic)
                .singleElement()
                .satisfies(result -> assertThat(result.serviceId()).isEqualTo(ordersService));

        replaceOrdersWithUnrelatedContent(unitVector(2));

        var stale = retrieval.retrieve(new RetrievalRequest(
                "resource.changed", Set.of(ordersService), 10, 4_000));
        assertThat(stale.results()).isEmpty();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM code_chunk chunk
                                JOIN indexed_file file ON file.id = chunk.indexed_file_id
                                WHERE file.service_id = :serviceId
                                  AND chunk.searchable_text LIKE '%resource.changed%'
                                """)
                        .param("serviceId", ordersService)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void rejectsAStoredVectorWithTheWrongDimension() {
        indexConsumer(ordersService, 701, FIRST_SHA, "OrdersConsumer", unitVector(0));

        assertThatThrownBy(() -> jdbc.sql("""
                                UPDATE chunk_embedding
                                SET embedding = CAST('[1,2]' AS vector)
                                WHERE status = 'READY'
                                """).update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void batchesEvidenceQueriesForMultipleCandidates() {
        indexConsumer(ordersService, 701, FIRST_SHA, "OrdersConsumer", unitVector(0));
        indexConsumer(auditService, 702, FIRST_SHA, "AuditConsumer", unitVector(1));

        AtomicInteger statements = new AtomicInteger();
        JdbcRetrievalQueryAdapter queries = new JdbcRetrievalQueryAdapter(
                JdbcClient.create(new CountingDataSource(dataSource, statements)));
        Set<UUID> serviceIds = Set.of(ordersService, auditService);

        assertBatchedEvidence(statements, () -> queries.findExactFacts(
                new StructuredFactIntent(
                        StructuredFactIntent.Kind.KAFKA_CONSUMER, "resource.changed"),
                serviceIds,
                10));
        assertBatchedEvidence(
                statements, () -> queries.findRelations("CONSUMES_EVENT", serviceIds, 10));
        assertBatchedEvidence(
                statements, () -> queries.findNodes("KAFKA_TOPIC", serviceIds, 10));
        assertBatchedEvidence(
                statements, () -> queries.searchText(
                        "OrdersConsumer AuditConsumer", serviceIds, 10));
        assertBatchedEvidence(
                statements, () -> queries.searchSemantic(unitVector(0), serviceIds, 10));
    }

    @Test
    void persistsMultiServiceDirectChatHistoryWithCommitPinnedCitations() {
        indexConsumer(ordersService, 701, FIRST_SHA, "OrdersConsumer", unitVector(0));
        indexConsumer(auditService, 702, FIRST_SHA, "AuditConsumer", unitVector(1));

        var answer = chat.ask(new ChatCommand(
                null,
                "Who consumes `resource.changed`?",
                Set.of(ordersService, auditService)));

        assertThat(answer.mode()).isEqualTo(ChatResponseMode.DIRECT);
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.answer()).contains("orders", "audit", "resource.changed");
        assertThat(answer.evidence()).hasSize(2).allSatisfy(evidence -> {
            assertThat(evidence.commitSha()).isEqualTo(FIRST_SHA);
            assertThat(evidence.url())
                    .contains("/-/blob/" + FIRST_SHA + "/src/main/java/Consumer.java#L1");
        });

        var persisted = chat.history(answer.sessionId());
        assertThat(persisted.selectedServiceIds())
                .containsExactlyInAnyOrder(ordersService, auditService);
        assertThat(persisted.messages()).hasSize(2);
        assertThat(persisted.messages().getFirst().selectedServiceIds())
                .containsExactlyInAnyOrder(ordersService, auditService);
        assertThat(persisted.messages().getLast().mode()).isEqualTo(ChatResponseMode.DIRECT);
        assertThat(persisted.messages().getLast().evidence()).hasSize(2);
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM chat_message_evidence citation
                                JOIN chat_message message ON message.id = citation.message_id
                                WHERE message.session_id = :sessionId
                                """)
                        .param("sessionId", answer.sessionId())
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    private void indexConsumer(
            UUID serviceId, long projectId, String commit, String className, float[] vector) {
        IndexingJob job = acceptAndClaim(serviceId, projectId, commit);
        String content = "class " + className + " { String topic = \"resource.changed\"; }";
        AnalyzedNode source = node(NodeType.CODE_SYMBOL, "consumer:" + className, className, "{}", "1");
        AnalyzedNode topic = node(
                NodeType.KAFKA_TOPIC,
                "kafka-topic:resource.changed",
                "resource.changed",
                "{\"topic\":\"resource.changed\"}",
                "2");
        AnalyzedRelation relation = new AnalyzedRelation(
                RelationType.CONSUMES_EVENT,
                "consumer:" + className + "->resource.changed",
                source.reference(),
                topic.reference(),
                "{}",
                evidence("3"));
        replace(job, content, new FileAnalysisResult(
                List.of(source, topic), List.of(relation), List.of(chunk(content))));
        finishEmbedding(job, vector);
    }

    private void replaceOrdersWithUnrelatedContent(float[] vector) {
        IndexingJob job = acceptAndClaim(ordersService, 701, SECOND_SHA);
        String content = "class Replacement { String topic = \"inventory.updated\"; }";
        replace(job, content, new FileAnalysisResult(List.of(), List.of(), List.of(chunk(content))));
        finishEmbedding(job, vector);
    }

    private void replace(IndexingJob job, String content, FileAnalysisResult analysis) {
        knowledge.replace(
                job,
                new IndexingFileInput(
                        job.serviceId(), job.repositoryId(), job.branch(),
                        "src/main/java/Consumer.java", job.targetCommitSha(), content),
                null,
                "test-pipeline@1",
                analysis,
                EmbeddingProperties.APPROVED_MODEL,
                NOW);
        jobs.markEmbeddingPending(job.id(), new IndexingProgress(1, 1, 0, 0, 0), NOW);
    }

    private void finishEmbedding(IndexingJob job, float[] vector) {
        UUID claimToken = UUID.randomUUID();
        var work = embeddingWork.claimPending(10, NOW.plusSeconds(1), NOW.minusSeconds(60), claimToken);
        assertThat(work).singleElement();
        assertThat(embeddingWork.markReady(
                work.getFirst().embeddingId(), claimToken, vector, NOW.plusSeconds(2))).isTrue();
        lifecycle.complete(job.id());
    }

    private IndexingJob acceptAndClaim(UUID serviceId, long projectId, String commit) {
        boolean initialCommit = FIRST_SHA.equals(commit);
        jobs.accept(new IndexingJobRequest(
                serviceId,
                SourceProvider.GITLAB,
                projectId,
                "main",
                initialCommit ? null : FIRST_SHA,
                commit,
                initialCommit ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL,
                IndexingTrigger.WEBHOOK,
                NOW.minusSeconds(60),
                NOW), NOW);
        return jobs.claimNext(NOW, NOW.minusSeconds(120)).orElseThrow();
    }

    private UUID register(String name, long projectId) {
        return catalog.register(new RegisterServiceCommand(
                        name,
                        "GITLAB",
                        "https://gitlab.example.com/team/" + name + ".git",
                        projectId,
                        "main",
                        null,
                        true))
                .id();
    }

    private static AnalyzedNode node(
            NodeType type, String key, String name, String attributes, String fingerprint) {
        return new AnalyzedNode(type, key, name, attributes, evidence(fingerprint));
    }

    private static AnalyzedEvidence evidence(String character) {
        return new AnalyzedEvidence(1, 1, "test-analyzer", "1", 1, character.repeat(64));
    }

    private static SemanticChunkCandidate chunk(String content) {
        return new SemanticChunkCandidate(
                "source:" + AnalyzerPipeline.sha256(content),
                0,
                1,
                1,
                content,
                content,
                AnalyzerPipeline.sha256(content),
                "test-parser",
                "1",
                "1");
    }

    private static float[] unitVector(int index) {
        float[] vector = new float[768];
        vector[index] = 1;
        return vector;
    }

    private static void assertBatchedEvidence(
            AtomicInteger statements, Supplier<List<RetrievalCandidate>> query) {
        statements.set(0);
        assertThat(query.get())
                .hasSize(2)
                .allSatisfy(candidate -> assertThat(candidate.evidence()).singleElement());
        assertThat(statements).hasValue(2);
    }

    private static Connection countingConnection(
            Connection connection, AtomicInteger statements) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("prepareStatement")) {
                        statements.incrementAndGet();
                    }
                    try {
                        return method.invoke(connection, arguments);
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                });
    }

    private static final class CountingDataSource extends DelegatingDataSource {

        private final AtomicInteger statements;

        private CountingDataSource(DataSource dataSource, AtomicInteger statements) {
            super(dataSource);
            this.statements = statements;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return countingConnection(super.getConnection(), statements);
        }

        @Override
        public Connection getConnection(String username, String password)
                throws SQLException {
            return countingConnection(super.getConnection(username, password), statements);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SourceValidationStub {

        @Bean
        @Primary
        SourceRepositoryValidationPort sourceRepositoryValidationStub() {
            return new AcceptingSourceValidation();
        }
    }
}
