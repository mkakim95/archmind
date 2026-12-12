package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import kz.kazdream.archmind.indexing.application.*;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.indexing.infrastructure.IndexWorkerProperties;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcArchitectureReconciliationQueue;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcServiceCatalogRepository;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;

class JdbcParallelIndexIT extends IndexDatabase {
    private static final String C = "c".repeat(40);
    private UUID peer;

    @BeforeEach
    void addPeer() throws Exception {
        jdbc.sql(new ClassPathResource("retrieval/chunk-availability.sql").getContentAsString(StandardCharsets.UTF_8)
                .replace("source-service", "consumer-service").replace("'GITHUB', 1,", "'GITHUB', 2,")).update();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha").param("sha", A).update();
        peer = jdbc.sql("SELECT service_id FROM service_catalog_entry WHERE provider_project_id = 2")
                .query(UUID.class).single();
    }

    @Test
    void olderIncrementalPrecedesNewerManualWork() {
        enqueue(incremental(A, B));
        enqueue(refreshPeer());
        assertThat(claim().serviceId()).isEqualTo(service);
    }

    @Test
    void simultaneousClaimsForMatchingPredecessorsHaveOnlyOneWinner() throws Exception {
        enqueue(incremental(A, B));
        enqueue(incremental(A, C));
        var start = new CyclicBarrier(4);
        Callable<Boolean> attempt = () -> {
            start.await(5, TimeUnit.SECONDS);
            return tx.execute(status -> jobs.claimNext(Instant.now(), Instant.EPOCH).isPresent());
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            int claimed = 0;
            for (var result : pool.invokeAll(List.of(attempt, attempt, attempt, attempt), 10, TimeUnit.SECONDS)) {
                if (result.get()) claimed++;
            }
            assertThat(claimed).isOne();
        }
        assertThat(jobs.findActive()).extracting(IndexingJob::status)
                .containsExactlyInAnyOrder(IndexingJobStatus.RUNNING, IndexingJobStatus.ACCEPTED);
    }

    @Test
    void independentBranchesRenewAndPublishTogetherWhileSuccessorWaits() throws Exception {
        enqueue(incremental(A, B));
        enqueue(incremental(B, C));
        enqueue(incremental(A, B));
        enqueue(refreshPeer());
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var worker = worker((repo, sha) -> {
            started.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("provider timeout");
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return snapshot(sha);
        });
        try (var dispatcher = new IndexDispatcher(worker, new IndexWorkerProperties(2, Duration.ofSeconds(10)))) {
            dispatcher.poll();
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(jobs.findActive().stream().filter(j -> j.status() == IndexingJobStatus.RUNNING))
                        .extracting(IndexingJob::serviceId).containsExactlyInAnyOrder(service, peer);
                assertThat(worker.runOne()).isFalse();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                while (renewals() < 2 && System.nanoTime() < deadline) Thread.sleep(20);
                assertThat(renewals()).isEqualTo(2);
            } finally {
                release.countDown();
            }
        }
        assertThat(jobs.findActive()).extracting(IndexingJob::targetCommitSha).containsExactly(C);
        assertThat(jdbc.sql("SELECT count(*) FROM architecture_reconciliation_job WHERE status = 'PENDING'")
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(claim().targetCommitSha()).isEqualTo(C);
    }

    private int renewals() {
        return jdbc.sql("SELECT count(*) FROM indexing_job WHERE heartbeat_at > claim_at")
                .query(Integer.class).single();
    }

    @Test
    void failedAttemptDoesNotPreventPeerPublication() throws Exception {
        enqueue(incremental(A, B));
        enqueue(refreshPeer());
        var started = new CountDownLatch(2);
        var worker = worker((repo, sha) -> {
            started.countDown();
            if (repo.projectId() == 1) throw new IllegalStateException("synthetic failure");
            return snapshot(sha);
        });
        try (var dispatcher = new IndexDispatcher(worker, new IndexWorkerProperties(2, Duration.ofSeconds(10)))) {
            dispatcher.poll();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.sql("SELECT status FROM indexing_job ORDER BY provider_project_id").query(String.class).list())
                .containsExactly("FAILED", "COMPLETED");
    }

    @Test
    void supersessionSkipsBusyCatalogAndLeavesOtherBranchesClaimable() throws Exception {
        enqueue(new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", A, B,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, null, Instant.now()));
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha WHERE id IN "
                + "(SELECT indexed_branch_id FROM service_catalog_entry WHERE service_id = :service)")
                .param("sha", C).param("service", service).update();
        enqueue(refreshPeer());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            tx.executeWithoutResult(status -> {
                jdbc.sql("SELECT service_id FROM service_catalog_entry WHERE service_id = :service FOR UPDATE")
                        .param("service", service).query(UUID.class).single();
                var other = pool.submit(this::claim);
                assertThatCode(() -> assertThat(other.get(5, TimeUnit.SECONDS).serviceId()).isEqualTo(peer))
                        .doesNotThrowAnyException();
                assertThat(jobs.findActive()).hasSize(2);
            });
        }
        tx.executeWithoutResult(status -> assertThat(jobs.claimNext(Instant.now(), Instant.EPOCH)).isEmpty());
        assertThat(jobs.findActive()).extracting(IndexingJob::serviceId).containsExactly(peer);
    }

    @Test
    void forcedShutdownLeavesAttemptRecoverableEvenIfProviderSwallowsInterrupt() throws Exception {
        enqueue(incremental(A, B));
        var started = new CountDownLatch(1);
        var thread = new AtomicReference<Thread>();
        var worker = worker((repo, sha) -> {
            thread.set(Thread.currentThread());
            started.countDown();
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException ignored) {
                // Simulate a provider returning a late result after shutdown.
            }
            return snapshot(sha);
        });
        try (var dispatcher = new IndexDispatcher(worker, new IndexWorkerProperties(1, Duration.ZERO))) {
            dispatcher.poll();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(thread.get().join(Duration.ofSeconds(5))).isTrue();
        var abandoned = jobs.findActive().getFirst();
        assertThat(abandoned.status()).isEqualTo(IndexingJobStatus.RUNNING);
        enqueue(refreshPeer());
        jdbc.sql("UPDATE indexing_job SET heartbeat_at = now() - interval '1 hour' WHERE status = 'RUNNING'").update();
        var recovered = claim();
        assertThat(recovered.id()).isEqualTo(abandoned.id());
        assertThat(recovered.claimToken()).isNotEqualTo(abandoned.claimToken());
    }

    private SourceRepositorySnapshot snapshot(String sha) {
        return SourceRepositorySnapshot.streamed(new SourceCommit(sha, null, Instant.now()),
                List.of(), path -> { throw new AssertionError(path); });
    }

    private IndexingJobRequest refreshPeer() {
        return new IndexingJobRequest(peer, SourceProvider.GITHUB, 2, "main", A, A,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, null, Instant.now());
    }

    private void enqueue(IndexingJobRequest request) {
        tx.executeWithoutResult(status -> jobs.accept(request, Instant.now()));
    }

    private SingleIndexingWorker worker(SourceSnapshotDataPort snapshots) {
        var mapper = new ObjectMapper();
        var settings = new IndexingProperties(Duration.ofSeconds(10), Duration.ofMillis(100),
                Duration.ofSeconds(30), 1, false, DataSize.ofMegabytes(1), 1, null, null, "fixture");
        var queue = new JdbcArchitectureReconciliationQueue(jdbc);
        var services = new ServiceCatalogService(new JdbcServiceCatalogRepository(jdbc),
                null, null, null, null, null, null, null, queue, Clock.systemUTC());
        var files = mock(IndexingFileStore.class);
        var contexts = new JdbcIndexingAnalysisContextStore(jdbc);
        var publisher = new IndexPublication(stage, files, contexts, new JdbcIndexingTechnologySummaryStore(jdbc, mapper),
                mapper, settings, Clock.systemUTC());
        var factory = new ProxyFactory(new IndexingJobLifecycle(jobs, services, queue, publisher, settings));
        factory.addAdvice(new TransactionInterceptor(tx.getTransactionManager(), new AnnotationTransactionAttributeSource()));
        return new SingleIndexingWorker((IndexingJobLifecycle) factory.getProxy(), jobs, files, contexts, stage,
                mapper, null, snapshots, new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer())),
                new TechnologyDetectionPipeline(List.of()), List.of(), settings);
    }
}
