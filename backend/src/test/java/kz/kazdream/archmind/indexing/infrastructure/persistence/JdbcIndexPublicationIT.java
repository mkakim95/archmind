package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.SingleIndexingWorker;
import kz.kazdream.archmind.indexing.application.SourceTextFileAnalyzer;
import kz.kazdream.archmind.indexing.application.TechnologyDetectionPipeline;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import kz.kazdream.archmind.indexing.application.IndexPublication;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import kz.kazdream.archmind.indexing.application.IndexingCancelledException;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcArchitectureReconciliationQueue;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcServiceCatalogRepository;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;

class JdbcIndexPublicationIT extends IndexDatabase {
    final ObjectMapper mapper = new ObjectMapper();
    final IndexingProperties settings = new IndexingProperties(
            Duration.ofMinutes(2), Duration.ofSeconds(2), Duration.ofSeconds(30), 5, false,
            DataSize.ofMegabytes(1), 4, null, null, "nomic-embed-text:v1.5");
    final JdbcServiceCatalogRepository catalog = new JdbcServiceCatalogRepository(jdbc);
    final ArchitectureReconciliationRequestPort requests = mock(ArchitectureReconciliationRequestPort.class);
    final ServiceCatalogService services = new ServiceCatalogService(
            catalog, null, null, null, null, null, new kz.kazdream.archmind.linking.infrastructure.persistence.JdbcProjectionReadinessQueryAdapter(jdbc), null, requests, Clock.systemUTC());
    final JdbcIndexingFileStore files = spy(fileStore());
    final IndexingJobLifecycle lifecycle = new IndexingJobLifecycle(jobs, services, requests,
            new IndexPublication(stage, files, new JdbcIndexingAnalysisContextStore(jdbc),
                    new JdbcIndexingTechnologySummaryStore(jdbc, mapper),
                    mapper, settings, Clock.systemUTC()), settings);

    private JdbcIndexingFileStore fileStore() {
        try (var beans = new AnnotationConfigApplicationContext()) {
            beans.registerBean(JdbcClient.class, () -> jdbc);
            beans.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(db));
            beans.scan("kz.kazdream.archmind.knowledge.infrastructure.persistence");
            beans.refresh();
            return new JdbcIndexingFileStore(jdbc, mapper, beans.getBean(KnowledgeWriteOperations.class));
        }
    }

    @Test
    void deploymentRoleChangeQuarantinesPublishedChunksAndRebuildsOnlyMetadataAtSameSha() {
        var properties = new EnvironmentProperties(false,
                List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 1)), List.of());
        var policy = new JdbcDeploymentPolicy(jdbc, jobs, properties);
        tx.executeWithoutResult(status -> policy.afterSingletonsInstantiated());
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk").query(Integer.class).single()).isZero();
        assertThat(catalog.publishedCommitId(service)).isEmpty();

        var contexts = new JdbcIndexingAnalysisContextStore(jdbc);
        var publisher = new IndexPublication(stage, files, contexts, new JdbcIndexingTechnologySummaryStore(jdbc, mapper),
                mapper, settings, Clock.systemUTC());
        var actualLifecycle = new IndexingJobLifecycle(jobs, services, new JdbcArchitectureReconciliationQueue(jdbc),
                publisher, settings);
        var worker = new SingleIndexingWorker(actualLifecycle, jobs, files, contexts,
                stage, mapper, null, (repository, sha) -> SourceRepositorySnapshot.streamed(
                        new SourceCommit(sha, null, Instant.now()), List.of("src/example.txt", "application.properties"),
                        path -> "resource.url=https://synthetic-private-value.example"),
                new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer(), new SpringConfigurationFileAnalyzer())),
                new TechnologyDetectionPipeline(List.of()), List.of(), settings);
        tx.executeWithoutResult(status -> assertThat(worker.runOne()).isTrue());
        var deploymentCommit = catalog.publishedCommitId(service).orElseThrow();
        tx.executeWithoutResult(status -> new JdbcArchitectureReconciliationQueue(jdbc)
                .request(service, deploymentCommit, "SOURCE_REACTIVATED"));
        assertThat(jdbc.sql("SELECT count(*) FROM architecture_reconciliation_job").query(Integer.class).single()).isZero();
        assertThat(visible()).containsExactly(A + ":SUCCEEDED:application.properties:" + A,
                A + ":SUCCEEDED:src/example.txt:" + A);
        assertThat(jdbc.sql("SELECT count(*) FROM published_application_revision").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM code_chunk WHERE retired_at IS NULL").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM analysis_context WHERE declarations <> '[]'::jsonb")
                .query(Integer.class).single()).isZero();

        tx.executeWithoutResult(status -> policy.afterSingletonsInstantiated());
        assertThat(worker.runOne()).isFalse();
        var ordinary = new JdbcDeploymentPolicy(jdbc, jobs, new EnvironmentProperties(false, List.of(), List.of()));
        tx.executeWithoutResult(status -> ordinary.afterSingletonsInstantiated());
        tx.executeWithoutResult(status -> assertThat(worker.runOne()).isTrue());
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk").query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM architecture_reconciliation_job").query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM published_application_revision").query(Integer.class).single()).isOne();
    }

    private List<String> visible() {
        return CompletableFuture.supplyAsync(() -> jdbc.sql("""
                SELECT c.last_indexed_commit || ':' || c.last_indexing_status || ':' || f.path || ':' || f.commit_sha
                FROM service_catalog_entry c JOIN indexed_file f ON f.repository_id = c.repository_id
                WHERE f.retired_at IS NULL ORDER BY f.path
                """).query(String.class).list()).join();
    }

    @Test
    void readersKeepAThroughStagingAndReplayRollbackThenSeeBWithCQueued() {
        jdbc.sql("""
                INSERT INTO indexed_file(id, indexed_commit_id, service_id, repository_id, commit_sha,
                        path, content_hash, indexed_at)
                SELECT gen_random_uuid(), indexed_commit_id, service_id, repository_id, commit_sha,
                        'other.txt', content_hash, now() FROM indexed_file
                """).update();
        var prior = visible();
        assertThat(prior).hasSize(2);
        tx.executeWithoutResult(s -> lifecycle.accept(incremental(A, B)));
        var job = tx.execute(s -> lifecycle.claimNext().orElseThrow());
        stage.tryDelete(job.id(), job.claimToken(), "src/example.txt");
        var input = new IndexingFileInput(service, job.repositoryId(), "main", "other.txt", B, "new");
        var change = StagedReplacement.of(input, "parser", FileAnalysisResult.empty(),
                FileTechnologyDetection.empty(input.path()));
        stage.tryReplace(job.id(), job.claimToken(), input.path(), mapper.writeValueAsString(change));
        assertThat(visible()).isEqualTo(prior);
        tx.executeWithoutResult(s -> lifecycle.accept(incremental(B, "c".repeat(40))));
        doAnswer(call -> {
            assertThat(visible()).isEqualTo(prior);
            assertThat(CompletableFuture.supplyAsync(() -> jdbc.sql("SELECT count(*) FROM fact_search_evidence")
                    .query(Integer.class).single()).join()).isEqualTo(4);
            throw new IllegalStateException("interrupted replay");
        }).doCallRealMethod().when(files).replay(eq(job), any(), any(), any());
        var progress = new IndexingProgress(2, 1, 0, 1, 0);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> lifecycle.analysisCompleted(job, progress)))
                .hasMessage("interrupted replay");
        assertThat(visible()).isEqualTo(prior);
        tx.executeWithoutResult(s -> lifecycle.analysisCompleted(job, progress));
        assertThat(visible()).containsExactly(B + ":SUCCEEDED:other.txt:" + B);
        assertThat(jdbc.sql("SELECT count(*) FROM fact_search_evidence").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM index_stage").query(Integer.class).single()).isZero();
        verify(requests).requestAffectedBy(service, "RELATED_SERVICE_FACTS_CHANGED");
        assertThat(claim().targetCommitSha()).isEqualTo("c".repeat(40));
    }

    @Test
    void onlyCommittedRefreshIsTimedAndReclaimStartsANewAttempt() {
        var request = new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", A, A,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, Instant.EPOCH, Instant.EPOCH);
        tx.execute(s -> jobs.accept(request, Instant.now().minusSeconds(600)));
        var firstClaim = Instant.now().minusSeconds(300);
        tx.execute(s -> jobs.claimNext(firstClaim, firstClaim.minusSeconds(120)).orElseThrow());
        var recovered = claim();
        var registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        try {
            tx.executeWithoutResult(s -> {
                lifecycle.analysisCompleted(recovered, IndexingProgress.started(0));
                s.setRollbackOnly();
            });
            assertThat(registry.find("archmind.index.publication").timers()).allMatch(timer -> timer.count() == 0);
            tx.executeWithoutResult(s -> lifecycle.analysisCompleted(recovered, IndexingProgress.started(0)));
            var publication = registry.get("archmind.index.publication").timer();
            var attempt = registry.get("archmind.index.attempt").tag("result", "completed").timer();
            assertThat(publication.count()).isOne();
            assertThat(attempt.count()).isOne();
            assertThat(publication.totalTime(java.util.concurrent.TimeUnit.SECONDS)).isBetween(600.0, 720.0);
            assertThat(attempt.totalTime(java.util.concurrent.TimeUnit.SECONDS)).isLessThan(120.0);
        } finally {
            Metrics.removeRegistry(registry);
        }
    }

    @Test
    void failedSameShaRefreshAndLostLeaseNeverChangePublication() {
        var request = new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", A, A,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, Instant.now(), Instant.now());
        var prior = visible();
        tx.executeWithoutResult(s -> lifecycle.accept(request));
        var stale = claim();
        jdbc.sql("UPDATE indexing_job SET heartbeat_at = now() - interval '1 hour'").update();
        var owner = claim();
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                lifecycle.analysisCompleted(stale, IndexingProgress.started(0))))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(files);
        tx.executeWithoutResult(s -> lifecycle.failed(owner, IndexingProgress.started(0),
                IndexingFailure.of("SOURCE_FAILURE")));
        assertThat(visible()).isEqualTo(prior);
        assertThat(catalog.latestAttempt(service).orElseThrow().status()).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk").query(Integer.class).single()).isEqualTo(4);
    }

    @Test
    void disablingAndReactivatingInvalidatesPeerAndLocalProjections() {
        tx.executeWithoutResult(s -> services.changeActivation(service, false));
        verify(requests).requestAffectedBy(service, "SOURCE_AVAILABILITY_CHANGED");
        assertThat(jdbc.sql("SELECT count(*) FROM active_evidence").query(Integer.class).single()).isZero();
        tx.executeWithoutResult(s -> services.changeActivation(service, true));
        verify(requests).request(eq(service), any(), eq("SOURCE_REACTIVATED"));
        verify(requests, times(2)).requestAffectedBy(service, "SOURCE_AVAILABILITY_CHANGED");
    }

    @Test
    void sameShaRefreshRetainsPublicationAndCancellationCannotPublish() {
        var request = new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", A, A,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, Instant.now(), Instant.now());
        var prior = visible();
        tx.executeWithoutResult(s -> lifecycle.accept(request));
        var job = tx.execute(s -> lifecycle.claimNext().orElseThrow());
        assertThat(visible()).isEqualTo(prior);
        assertThat(jdbc.sql("SELECT status FROM indexed_commit").query(String.class).single()).isEqualTo("SUCCEEDED");
        lifecycle.requestCancellation(service, job.id());
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                lifecycle.analysisCompleted(job, IndexingProgress.started(0))))
                .isInstanceOf(IndexingCancelledException.class);
        tx.executeWithoutResult(s -> lifecycle.cancelled(job, IndexingProgress.started(0)));
        assertThat(visible()).isEqualTo(prior);
        assertThat(jdbc.sql("SELECT status FROM indexed_commit").query(String.class).single()).isEqualTo("SUCCEEDED");
        tx.executeWithoutResult(s -> lifecycle.accept(request));
        var next = tx.execute(s -> lifecycle.claimNext().orElseThrow());
        tx.executeWithoutResult(s -> lifecycle.analysisCompleted(next, IndexingProgress.started(0)));
        assertThat(jdbc.sql("SELECT publication_generation FROM service_catalog_entry").query(Long.class).single())
                .isOne();
    }
}
