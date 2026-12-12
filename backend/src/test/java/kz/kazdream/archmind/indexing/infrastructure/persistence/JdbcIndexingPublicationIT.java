package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import kz.kazdream.archmind.indexing.application.IndexPublication;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IncrementalIndexingScheduler;
import kz.kazdream.archmind.indexing.application.IndexingCancelledException;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.LegacyIndexRecovery;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.infrastructure.JdbcEmbeddingWorkStore;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcServiceCatalogRepository;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.util.unit.DataSize;

class JdbcIndexingPublicationIT {
    private static final String SHA = "a".repeat(40);
    private static final String PREVIOUS = "b".repeat(40);
    private static final IndexingProgress FINAL = new IndexingProgress(10, 6, 2, 2, 0, 6, 3, 3);

    private final DriverManagerDataSource db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
            System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
    private final DataSourceTransactionManager transactions = new DataSourceTransactionManager(db);
    private final JdbcClient jdbc = JdbcClient.create(db);
    private final JdbcEmbeddingWorkStore embeddings = new JdbcEmbeddingWorkStore(jdbc, mock(EmbeddingProperties.class));
    private final JdbcIndexingJobRepository jobs = new JdbcIndexingJobRepository(jdbc);
    private final JdbcServiceCatalogRepository catalog = new JdbcServiceCatalogRepository(jdbc);
    private final JdbcLegacyIndexRecoveryStore recovery = new JdbcLegacyIndexRecoveryStore(jdbc);
    private final IndexingProperties settings = new IndexingProperties(
            Duration.ofMinutes(2), Duration.ofSeconds(2), Duration.ofSeconds(30), 5, false,
            DataSize.ofMegabytes(1), 4, null, null, "nomic-embed-text:v1.5");
    private final ServiceCatalogService services = new ServiceCatalogService(
            catalog, null, null, null, null, null, null, embeddings, kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort.noop(),
                Clock.systemUTC());
    private final IndexingJobLifecycle lifecycle = new IndexingJobLifecycle(
            jobs, services, ArchitectureReconciliationRequestPort.noop(), org.mockito.Mockito.mock(IndexPublication.class), settings);
    private TransactionStatus transaction;
    private UUID service;
    private Instant now;

    @BeforeEach
    void seed() throws Exception {
        transaction = transactions.getTransaction(null);
        jdbc.sql(new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8)).update();
        service = jdbc.sql("SELECT id FROM registered_service WHERE stable_key = 'source-service'")
                .query(UUID.class).single();
        now = Instant.now();
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void claimsEachEmbeddingOnceAndIgnoresLostLeasesAndRetiredFiles() {
        addJob("FULL", "COMPLETED");
        addJob("INCREMENTAL", "COMPLETED");
        UUID first = UUID.randomUUID();
        var claimed = embeddings.claimPending(10, now, now.minusSeconds(120), first);
        assertThat(claimed).singleElement().satisfies(work -> {
            assertThat(work.content()).isEqualTo("resource 2");
            assertThat(work.attemptCount()).isOne();
        });
        UUID id = claimed.getFirst().embeddingId();
        UUID second = UUID.randomUUID();
        assertThat(embeddings.claimPending(10, now, now.minusSeconds(120), second)).isEmpty();
        assertThat(embeddings.claimPending(10, now.plusSeconds(121), now.plusSeconds(1), second))
                .singleElement().satisfies(work -> assertThat(work.attemptCount()).isEqualTo(2));
        assertIgnored(id, first);

        Object beforeRename = transaction.createSavepoint();
        jdbc.sql("UPDATE indexed_file SET status = 'RETIRED', retired_at = now() WHERE service_id = :id")
                .param("id", service).update();
        assertIgnored(id, second);
        transaction.rollbackToSavepoint(beforeRename);
        jdbc.sql("UPDATE chunk_embedding SET source_content_hash = repeat('f', 64) WHERE id = :id")
                .param("id", id).update();
        assertIgnored(id, second);
        assertThat(embeddings.claimPending(10, now.plusSeconds(300), now.plusSeconds(180), first)).isEmpty();
    }

    @Test
    void recoversThroughThePinnedManualPathAcrossOutageRestartAndRetry() {
        UUID full = addJob("FULL", "COMPLETED");
        UUID old = addJob("INCREMENTAL", "EMBEDDING_PENDING");
        prepareLegacyBranch();
        var client = mock(SourceRepositoryClient.class);
        var repo = new RepositoryCoordinates(SourceProvider.GITHUB, 1, "https://github.example/team/source-service");
        when(client.provider()).thenReturn(SourceProvider.GITHUB);
        when(client.getBranch(repo, "main")).thenThrow(new IllegalStateException("offline"))
                .thenReturn(new SourceBranch("main", SHA));
        when(client.getCommit(repo, SHA)).thenReturn(new SourceCommit(SHA, now, now));
        var scheduler = new IncrementalIndexingScheduler(
                lifecycle, new SourceRepositoryClients(List.of(client)), recovery);
        var upgrade = new LegacyIndexRecovery(recovery, scheduler, settings, Clock.systemUTC());
        upgrade.afterSingletonsInstantiated();
        upgrade.retry();
        assertThat(jobs.findById(old).orElseThrow().status()).isEqualTo(IndexingJobStatus.FAILED);
        assertThat(jobs.findById(old).orElseThrow().failureSummary()).isEqualTo("LEGACY_REINDEX_REQUIRED");
        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isNull();
        assertThat(embeddings.claimPending(1, now, now, UUID.randomUUID())).isEmpty();
        assertThat(jobs.findActive()).isEmpty();
        upgrade.retry();
        assertThat(jobs.findActive()).isEmpty();

        var restarted = new LegacyIndexRecovery(recovery, scheduler, settings,
                Clock.offset(Clock.systemUTC(), Duration.ofMinutes(1)));
        restarted.afterSingletonsInstantiated();
        restarted.retry();
        assertThat(jobs.findRecent(service, 10)).hasSize(2);
        var claimed = lifecycle.claimNext().orElseThrow();
        assertThat(claimed.id()).isEqualTo(full);
        assertThat(claimed.type()).isEqualTo(IndexingJobType.FULL);
        assertThat(claimed.beforeCommitSha()).isEqualTo(PREVIOUS);
        assertThat(claimed.requiresFullRefresh()).isTrue();
        lifecycle.retryable(claimed, FINAL, now, IndexingFailure.of("SOURCE_TIMEOUT"));
        restarted.retry();
        var retried = lifecycle.claimNext().orElseThrow();
        assertThat(retried.attemptCount()).isEqualTo(2);
        assertThat(retried.requiresFullRefresh()).isTrue();
        lifecycle.analysisCompleted(retried, FINAL);
        var completed = jobs.findById(full).orElseThrow();
        assertThat(completed.status()).isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(completed.failureSummary()).isNull();
        assertThat(new IndexingProgress(completed.totalFiles(), completed.processedFiles(),
                completed.skippedFiles(), completed.deletedFiles(), completed.failedFiles(),
                completed.excludedFiles(), completed.contextTotalFiles(), completed.contextReadFiles()))
                .isEqualTo(FINAL);
        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isEqualTo(SHA);
        assertThat(head()).isEqualTo(SHA);
        assertThat(recovery.claimDue(now.plusSeconds(600), now.plusSeconds(630))).isEmpty();
    }

    @Test
    void keepsTheMarkerWhenTheOriginalFullJobIsReopenedAndFencesLateCancellation() {
        UUID full = addJob("FULL", "EMBEDDING_PENDING");
        prepareLegacyBranch();
        recovery.quarantine(now);
        var source = recovery.claimDue(now, now.plusSeconds(30)).getFirst();
        lifecycle.accept(new IndexingJobRequest(service, source.provider(),
                source.providerProjectId(), source.indexedBranch(), source.lastIndexedCommit(), SHA,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, now, now));
        var claimed = lifecycle.claimNext().orElseThrow();
        assertThat(claimed.id()).isEqualTo(full);
        assertThat(claimed.requiresFullRefresh()).isTrue();
        lifecycle.requestCancellation(service, full);
        assertThatThrownBy(() -> lifecycle.analysisCompleted(claimed, FINAL))
                .isInstanceOf(IndexingCancelledException.class);
        lifecycle.cancelled(claimed, FINAL);
        assertThat(head()).isEqualTo(PREVIOUS);
        assertThat(jobs.findById(full).orElseThrow().status()).isEqualTo(IndexingJobStatus.CANCELLED);
        assertThat(recovery.claimDue(now.plusSeconds(600), now.plusSeconds(630))).isEmpty();

        // Operators can still request a new pinned rebuild even though no SHA is published.
        var client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITHUB);
        when(client.getBranch(claimed.repository(), "main")).thenReturn(new SourceBranch("main", SHA));
        when(client.getCommit(claimed.repository(), SHA)).thenReturn(new SourceCommit(SHA, now, now));
        var manual = new IncrementalIndexingScheduler(
                lifecycle, new SourceRepositoryClients(List.of(client)), recovery);
        assertThat(manual.request(services.findService(service).orElseThrow()).accepted()).isTrue();
        var resumed = lifecycle.claimNext().orElseThrow();
        assertThat(resumed.beforeCommitSha()).isEqualTo(PREVIOUS);
        assertThat(resumed.requiresFullRefresh()).isTrue();
    }

    @Test
    void terminalRebuildFailureKeepsItsCauseAndRequiresExplicitRetry() {
        UUID full = addJob("FULL", "EMBEDDING_PENDING");
        prepareLegacyBranch();
        recovery.quarantine(now);
        var request = new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", PREVIOUS, SHA,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, now, now);
        lifecycle.accept(request);
        var claimed = lifecycle.claimNext().orElseThrow();
        lifecycle.failed(claimed, FINAL, IndexingFailure.of("INDEXING_FILE_FAILURE_LIMIT"));
        assertThat(recovery.claimDue(now.plusSeconds(600), now.plusSeconds(630))).isEmpty();
        assertThat(jobs.findById(full).orElseThrow().failureSummary()).isEqualTo("INDEXING_FILE_FAILURE_LIMIT");
        assertThat(lifecycle.accept(request).scheduled()).isTrue();
        assertThat(lifecycle.claimNext().orElseThrow().requiresFullRefresh()).isTrue();
    }

    @Test
    void queuedIncrementalCannotBypassQuarantineOrRemainActiveAtTheRebuiltSha() {
        UUID full = addJob("FULL", "EMBEDDING_PENDING");
        UUID queued = addJob("INCREMENTAL", "ACCEPTED");
        jdbc.sql("UPDATE indexing_job SET before_commit_sha = :sha WHERE id = :id")
                .param("id", queued).param("sha", PREVIOUS).update();
        prepareLegacyBranch();
        recovery.quarantine(now);
        assertThat(lifecycle.claimNext()).isEmpty();

        lifecycle.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", PREVIOUS, SHA,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, now, now));
        var claimed = lifecycle.claimNext().orElseThrow();
        assertThat(claimed.id()).isEqualTo(full);
        lifecycle.analysisCompleted(claimed, FINAL);
        assertThat(jobs.findById(queued).orElseThrow().status()).isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jobs.findActive()).isEmpty();
        assertThat(head()).isEqualTo(SHA);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void manualRetryUsesPublishedHeadWhenTheQueuedSuccessorFails(boolean cancel) {
        addJob("FULL", "EMBEDDING_PENDING");
        prepareLegacyBranch();
        recovery.quarantine(now);
        lifecycle.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", PREVIOUS, SHA,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, now, now));
        var full = lifecycle.claimNext().orElseThrow();
        assertThat(full.requiresFullRefresh()).isTrue();

        String next = "c".repeat(40);
        lifecycle.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", SHA, next,
                IndexingJobType.INCREMENTAL, IndexingTrigger.WEBHOOK, now, now));
        lifecycle.analysisCompleted(full, FINAL);
        assertThat(head()).isEqualTo(SHA);
        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isEqualTo(SHA);
        var descendant = lifecycle.claimNext().orElseThrow();
        assertThat(descendant.targetCommitSha()).isEqualTo(next);
        if (cancel) {
            lifecycle.requestCancellation(service, descendant.id());
            lifecycle.cancelled(descendant, FINAL);
        } else {
            lifecycle.failed(descendant, FINAL, IndexingFailure.of("SOURCE_FAILURE"));
        }
        var client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITHUB);
        when(client.getBranch(full.repository(), "main")).thenReturn(new SourceBranch("main", next));
        when(client.getCommit(full.repository(), next)).thenReturn(new SourceCommit(next, now, now));
        var manual = new IncrementalIndexingScheduler(
                lifecycle, new SourceRepositoryClients(List.of(client)), recovery);
        assertThat(manual.request(services.findService(service).orElseThrow()).accepted()).isTrue();
        var retry = lifecycle.claimNext().orElseThrow();
        assertThat(retry.beforeCommitSha()).isEqualTo(SHA);
        lifecycle.analysisCompleted(retry, FINAL);
        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isEqualTo(next);
        assertThat(recovery.claimDue(now.plusSeconds(600), now.plusSeconds(630))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void earlierWebhookThatWroteLastCannotBeCoveredByItsPredecessor(int minutesAfterSuccess) {
        UUID completed = addJob("FULL", "COMPLETED");
        jdbc.sql("UPDATE indexing_job SET created_at = now() - interval '2 hours' WHERE id = :id")
                .param("id", completed).update();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha WHERE repository_id IN "
                + "(SELECT repository_id FROM service_catalog_entry WHERE service_id = :id)")
                .param("id", service).param("sha", SHA).update();
        var pending = lifecycle.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main",
                SHA, "c".repeat(40), IndexingJobType.INCREMENTAL, IndexingTrigger.WEBHOOK, now, now)).job();
        jdbc.sql("""
                UPDATE indexing_job SET status = 'EMBEDDING_PENDING', created_at = now() - interval '3 hours',
                    updated_at = now() - interval '1 hour' + :minutes * interval '1 minute'
                WHERE id = :id
                """).param("id", pending.id()).param("minutes", minutesAfterSuccess).update();
        jdbc.sql("UPDATE indexed_commit SET status = 'EMBEDDING_PENDING' WHERE id = :id")
                .param("id", pending.indexedCommitId()).update();
        jdbc.sql("UPDATE service_catalog_entry SET last_indexing_status = 'SUCCEEDED' WHERE service_id = :id")
                .param("id", service).update();

        recovery.quarantine(now);

        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isNull();
        assertThat(recovery.claimDue(now, now.plusSeconds(30))).singleElement()
                .satisfies(source -> assertThat(source.lastIndexedCommit()).isEqualTo(SHA));
    }

    @Test
    void stalePendingJobCannotHideANewerSuccessfulPublication() {
        UUID pending = addJob("INCREMENTAL", "EMBEDDING_PENDING");
        jdbc.sql("UPDATE indexing_job SET updated_at = now() - interval '3 hours' WHERE id = :id")
                .param("id", pending).update();
        UUID full = addJob("FULL", "COMPLETED");
        // A later publication is authoritative even when its webhook was accepted first.
        jdbc.sql("""
                UPDATE indexing_job SET created_at = now() - interval '2 days',
                    finished_at = now() - interval '1 hour' WHERE id = :id
                """).param("id", full).update();
        jdbc.sql("UPDATE indexed_commit SET completed_at = now() - interval '1 hour' WHERE service_id = :id")
                .param("id", service).update();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha WHERE repository_id IN "
                + "(SELECT repository_id FROM service_catalog_entry WHERE service_id = :id)")
                .param("id", service).param("sha", SHA).update();
        recovery.quarantine(now);
        assertThat(recovery.claimDue(now, now.plusSeconds(30))).isEmpty();
        assertThat(catalog.findById(service).orElseThrow().lastIndexedCommit()).isEqualTo(SHA);
        assertThat(embeddings.claimPending(1, now, now, UUID.randomUUID())).hasSize(1);
    }

    private void prepareLegacyBranch() {
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha WHERE repository_id IN "
                + "(SELECT repository_id FROM service_catalog_entry WHERE service_id = :id)")
                .param("id", service).param("sha", PREVIOUS).update();
        jdbc.sql("UPDATE indexed_commit SET status = 'EMBEDDING_PENDING', completed_at = NULL WHERE service_id = :id")
                .param("id", service).update();
    }

    private String head() {
        return jdbc.sql("SELECT head_commit_sha FROM repository_branch b JOIN service_catalog_entry c "
                        + "ON c.indexed_branch_id = b.id WHERE c.service_id = :id")
                .param("id", service).query(String.class).single();
    }

    private void assertIgnored(UUID id, UUID token) {
        float[] vector = new float[768];
        vector[0] = 1;
        assertThat(embeddings.markReady(id, token, vector, now)).isFalse();
        assertThat(embeddings.releaseForRetry(id, token, now, "TRANSIENT")).isFalse();
        assertThat(embeddings.markFailed(id, token, "PERMANENT", now)).isFalse();
    }

    private UUID addJob(String type, String status) {
        return jdbc.sql("""
                INSERT INTO indexing_job(id, indexed_commit_id, job_type, trigger_type, status,
                        idempotency_key, provider, provider_project_id, repository_url, branch_name,
                        created_at, finished_at)
                SELECT gen_random_uuid(), ic.id, :type, 'WEBHOOK', :status,
                       CASE WHEN :type = 'FULL' THEN 'prior-full'
                            ELSE ic.repository_id || ':' || ic.branch_id || ':' || ic.commit_sha END,
                       'GITHUB', 1, r.remote_uri, 'main', now() - interval '1 day',
                       CASE WHEN :status = 'COMPLETED' THEN now() - interval '1 hour' END
                FROM indexed_commit ic JOIN source_repository r ON r.id = ic.repository_id
                WHERE ic.service_id = :id RETURNING id
                """).param("type", type).param("status", status).param("id", service)
                .query(UUID.class).single();
    }
}
