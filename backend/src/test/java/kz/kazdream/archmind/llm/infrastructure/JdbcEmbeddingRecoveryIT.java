package kz.kazdream.archmind.llm.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import kz.kazdream.archmind.indexing.application.IndexPublication;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.SourceTextFileAnalyzer;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.indexing.infrastructure.persistence.JdbcIndexingFileStore;
import kz.kazdream.archmind.indexing.infrastructure.persistence.JdbcIndexingJobRepository;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcProjectionReadinessQueryAdapter;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.EmbeddingBatchWorker;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore.Coverage;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.retrieval.infrastructure.persistence.JdbcRetrievalQueryAdapter;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcServiceCatalogRepository;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;

class JdbcEmbeddingRecoveryIT {
    private static final String A = "a".repeat(40);
    private static final String B = "b".repeat(40);
    private static final String C = "c".repeat(40);

    private final DriverManagerDataSource db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
            System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
    private final DataSourceTransactionManager transactions = new DataSourceTransactionManager(db);
    private final JdbcClient jdbc = JdbcClient.create(db);
    private final JdbcEmbeddingWorkStore store = new JdbcEmbeddingWorkStore(jdbc, properties(true));
    private final JdbcServiceCatalogRepository catalog = new JdbcServiceCatalogRepository(jdbc);
    private final JdbcIndexingJobRepository jobs = new JdbcIndexingJobRepository(jdbc);
    private final JdbcRetrievalQueryAdapter search = new JdbcRetrievalQueryAdapter(jdbc);
    private final ServiceCatalogService services = new ServiceCatalogService(
            catalog, null, null, null, null, null, new JdbcProjectionReadinessQueryAdapter(jdbc), store, kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort.noop(),
                Clock.systemUTC());
    private final IndexingJobLifecycle lifecycle = new IndexingJobLifecycle(
            jobs, services, ArchitectureReconciliationRequestPort.noop(), org.mockito.Mockito.mock(IndexPublication.class), new IndexingProperties(
                    Duration.ofMinutes(2), Duration.ofSeconds(2), Duration.ofSeconds(30), 5, false,
                    DataSize.ofMegabytes(1), 4, null, null, EmbeddingProperties.APPROVED_MODEL));

    private TransactionStatus transaction;

    @BeforeEach
    void begin() {
        transaction = transactions.getTransaction(null);
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void publishesWithoutVectorsAndRecoversOnlyLiveChunksAfterProviderFailures() {
        try (var beans = new AnnotationConfigApplicationContext()) {
            beans.registerBean(JdbcClient.class, () -> jdbc);
            beans.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(db));
            beans.scan("kz.kazdream.archmind.knowledge.infrastructure.persistence");
            beans.refresh();
            var files = new JdbcIndexingFileStore(jdbc, new ObjectMapper(), beans.getBean(KnowledgeWriteOperations.class));
            UUID id = catalog.create(CatalogServiceConfiguration.register("source-service", "GITHUB",
                    "https://github.example/team/source-service", 1, "main", null, true, Instant.now())).id();
            assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 0, 0, 0, 0));
            var disabled = new JdbcEmbeddingWorkStore(jdbc, properties(false));
            var dormant = new EmbeddingBatchWorker(properties(false), disabled, texts -> {
                throw new AssertionError("disabled worker called the provider");
            });
            publish(files, id, null, A, "resource original");
            assertThat(dormant.processAvailableBatch()).isZero();
            publish(files, id, A, B, "resource changed");
            assertThat(dormant.processAvailableBatch()).isZero();
            assertThat(disabled.coverage(id)).isEqualTo(new Coverage(false, 2, 0, 2, 0));
            var published = services.getIndexingStatus(id);
            assertThat(published.lastIndexedCommit()).isEqualTo(B);
            assertThat(published.lastIndexingStatus()).isEqualTo("SUCCEEDED");
            assertThat(published.embeddingCoverage()).isEqualTo(new Coverage(true, 2, 0, 2, 0));

            var timeout = new EmbeddingBatchWorker(properties(true), store, texts -> {
                throw new EmbeddingModelException("timeout", true);
            });
            assertThat(timeout.processAvailableBatch()).isEqualTo(2);
            assertThat(services.getIndexingStatus(id)).isEqualTo(published);
            assertThat(timeout.processAvailableBatch()).isZero();
            // Advance only the delayed work, without sleeping for a retry interval.
            assertThat(jdbc.sql("""
                    UPDATE chunk_embedding SET available_at = now()
                    WHERE chunk_id IN (SELECT id FROM active_code_chunk WHERE service_id = :id)
                      AND last_error = 'EMBEDDING_PROVIDER_TRANSIENT' AND attempt_count = 1
                    """).param("id", id).update()).isEqualTo(2);
            var failed = new EmbeddingBatchWorker(properties(true), store, texts -> {
                throw new EmbeddingModelException("permanent", false);
            });
            assertThat(failed.processAvailableBatch()).isEqualTo(2);
            assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 2, 0, 0, 2));
            assertThat(search.searchText("resource", Set.of(id), 10)).extracting(row -> row.content())
                    .containsExactlyInAnyOrder("resource unchanged", "resource changed");
            assertThat(store.requeueFailed(UUID.randomUUID())).isZero();
            assertThat(store.requeueFailed(id)).isEqualTo(2);
            assertThat(store.requeueFailed(id)).isZero();
            assertThat(services.getIndexingStatus(id)).isEqualTo(published);
            assertThat(jobs.findRecent(id, 10)).hasSize(2)
                    .allSatisfy(job -> assertThat(job.status()).isEqualTo(IndexingJobStatus.COMPLETED));
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM chunk_embedding
                    WHERE chunk_id IN (SELECT id FROM active_code_chunk WHERE service_id = :id)
                      AND attempt_count = 0 AND failed_at IS NULL AND last_error IS NULL
                      AND claim_token IS NULL AND claim_at IS NULL AND requested_at = available_at
                    """).param("id", id).query(Long.class).single()).isEqualTo(2);

            UUID token = UUID.randomUUID();
            Instant now = Instant.now();
            var claimed = store.claimPending(10, now, now.minusSeconds(120), token);
            assertThat(claimed).hasSize(2);
            publish(files, id, B, C, "resource replacement");
            float[] vector = new float[768];
            vector[0] = 1;
            for (var item : claimed) {
                assertThat(item.attemptCount()).isOne();
                assertThat(store.markReady(item.embeddingId(), token, vector, Instant.now()))
                        .isEqualTo(item.content().equals("resource unchanged"));
            }
            assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 2, 1, 1, 0));
            assertThat(search.searchSemantic(vector, Set.of(id), 10)).singleElement()
                    .satisfies(row -> assertThat(row.content()).isEqualTo("resource unchanged"));
            var recovered = new EmbeddingBatchWorker(properties(true), store,
                    texts -> texts.stream().map(text -> vector).toList());
            assertThat(recovered.processAvailableBatch()).isOne();
            assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 2, 2, 0, 0));
            assertThat(search.searchSemantic(vector, Set.of(id), 10)).hasSize(2)
                    .allSatisfy(row -> assertThat(row.evidence()).singleElement().satisfies(source -> {
                        assertThat(source.commitSha()).isEqualTo(row.content().equals("resource unchanged") ? A : C);
                        assertThat(source.startLine()).isOne();
                        assertThat(source.endLine()).isOne();
                    })).extracting(row -> row.content()).containsExactlyInAnyOrder("resource unchanged", "resource replacement");
        }
    }

    @Test
    void countsUncoveredChunksButNeverRetriesStaleOrInactiveRows() throws Exception {
        jdbc.sql(new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8)).update();
        UUID id = jdbc.sql("SELECT id FROM registered_service WHERE stable_key = 'source-service'")
                .query(UUID.class).single();
        assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 4, 1, 1, 1));
        Object current = transaction.createSavepoint();
        jdbc.sql("""
                UPDATE chunk_embedding SET source_content_hash = repeat('f', 64)
                WHERE chunk_id IN (SELECT id FROM active_code_chunk WHERE service_id = :id)
                """).param("id", id).update();
        assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 4, 0, 0, 0));
        assertThat(store.requeueFailed(id)).isZero();
        transaction.rollbackToSavepoint(current);
        jdbc.sql("""
                UPDATE chunk_embedding SET model_identifier = 'another-model'
                WHERE chunk_id IN (SELECT id FROM active_code_chunk WHERE service_id = :id)
                """).param("id", id).update();
        assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 4, 0, 0, 0));
        assertThat(store.requeueFailed(id)).isZero();
        transaction.rollbackToSavepoint(current);
        jdbc.sql("UPDATE registered_service SET status = 'DISABLED' WHERE id = :id").param("id", id).update();
        assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 0, 0, 0, 0));
        assertThat(store.requeueFailed(id)).isZero();
        transaction.rollbackToSavepoint(current);
        jdbc.sql("UPDATE indexed_file SET status = 'RETIRED', retired_at = now() WHERE service_id = :id")
                .param("id", id).update();
        assertThat(store.coverage(id)).isEqualTo(new Coverage(true, 0, 0, 0, 0));
        assertThat(store.requeueFailed(id)).isZero();
    }

    private void publish(JdbcIndexingFileStore files, UUID id, String before, String sha, String content) {
        Instant now = Instant.now();
        lifecycle.accept(new IndexingJobRequest(id, SourceProvider.GITHUB, 1, "main", before, sha,
                before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL,
                before == null ? IndexingTrigger.MANUAL : IndexingTrigger.WEBHOOK, now, now));
        var job = lifecycle.claimNext().orElseThrow();
        assertThat(job.targetCommitSha()).isEqualTo(sha);
        if (before == null) write(files, job, "stable.txt", "resource unchanged");
        write(files, job, "example.txt", content);
        int count = before == null ? 2 : 1;
        lifecycle.analysisCompleted(job, new IndexingProgress(count, count, 0, 0, 0));
    }

    private static void write(JdbcIndexingFileStore files, IndexingJob job, String path, String text) {
        var input = new IndexingFileInput(job.serviceId(), job.repositoryId(), job.branch(), path, job.targetCommitSha(), text);
        var analyzer = new SourceTextFileAnalyzer();
        files.replace(job, input, null, analyzer.version(), analyzer.analyze(input), FileTechnologyDetection.empty(path),
                EmbeddingProperties.APPROVED_MODEL, Instant.now());
    }

    private static EmbeddingProperties properties(boolean enabled) {
        return new EmbeddingProperties(enabled, "openai-compatible", URI.create("http://localhost:11434/v1"),
                "nomic-embed-text:v1.5", "1.5.0", 768, "COSINE", "", "COMPANY_NETWORK_ONLY", 16, 5,
                Duration.ofSeconds(1), Duration.ofSeconds(30), Duration.ofMinutes(2),
                Duration.ofSeconds(3), Duration.ofSeconds(30));
    }
}
