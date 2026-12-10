package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.EmbeddingReadinessStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogFrontierUpdateOutcome;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort.IndexingStatusUpdate;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class IndexingJobLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Test
    void reportsSuccessfulFrontierWithoutASeparateLatestJobCheck() {
        IndexingJobRepository jobs = mock(IndexingJobRepository.class);
        EmbeddingReadinessStore embeddingReadiness = mock(EmbeddingReadinessStore.class);
        CatalogIndexingStatusPort catalog = mock(CatalogIndexingStatusPort.class);
        ArchitectureReconciliationRequestPort reconciliation =
                mock(ArchitectureReconciliationRequestPort.class);
        IndexingJob job = embeddingPendingJob();
        when(jobs.findById(job.id())).thenReturn(Optional.of(job));
        when(embeddingReadiness.hasUnreadyEmbeddings(job.id())).thenReturn(false);
        when(catalog.record(new IndexingStatusUpdate(
                        job.id(),
                        job.serviceId(),
                        job.branchId(),
                        IndexingStatus.SUCCEEDED,
                        job.targetCommitSha())))
                .thenReturn(CatalogFrontierUpdateOutcome.APPLIED_TO_FRONTIER);
        IndexingJobLifecycle lifecycle = new IndexingJobLifecycle(
                jobs,
                embeddingReadiness,
                catalog,
                reconciliation,
                new IndexingProperties(
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        true,
                        DataSize.ofMegabytes(16),
                        4,
                        IndexingProperties.Exclusions.none(),
                        IndexingProperties.FileFailureTolerance.none(),
                        EmbeddingProperties.APPROVED_MODEL),
                Clock.fixed(NOW, ZoneOffset.UTC));

        lifecycle.complete(job.id());

        verify(jobs).markCompleted(job.id(), NOW);
        verify(catalog).record(new IndexingStatusUpdate(
                job.id(),
                job.serviceId(),
                job.branchId(),
                IndexingStatus.SUCCEEDED,
                job.targetCommitSha()));
        verify(reconciliation).request(
                job.serviceId(), job.indexedCommitId(), "INDEXING_SUCCEEDED");
        verify(reconciliation).requestAffectedBy(
                job.serviceId(), "RELATED_SERVICE_FACTS_CHANGED");
    }

    @Test
    void doesNotReconcileACompletionIgnoredByTheCatalogStaleGuard() {
        IndexingJobRepository jobs = mock(IndexingJobRepository.class);
        EmbeddingReadinessStore embeddingReadiness = mock(EmbeddingReadinessStore.class);
        CatalogIndexingStatusPort catalog = mock(CatalogIndexingStatusPort.class);
        ArchitectureReconciliationRequestPort reconciliation =
                mock(ArchitectureReconciliationRequestPort.class);
        IndexingJob job = embeddingPendingJob();
        when(jobs.findById(job.id())).thenReturn(Optional.of(job));
        when(embeddingReadiness.hasUnreadyEmbeddings(job.id())).thenReturn(false);
        when(catalog.record(any(IndexingStatusUpdate.class)))
                .thenReturn(CatalogFrontierUpdateOutcome.IGNORED_AS_STALE);
        IndexingJobLifecycle lifecycle = new IndexingJobLifecycle(
                jobs,
                embeddingReadiness,
                catalog,
                reconciliation,
                new IndexingProperties(
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        true,
                        DataSize.ofMegabytes(16),
                        4,
                        IndexingProperties.Exclusions.none(),
                        IndexingProperties.FileFailureTolerance.none(),
                        EmbeddingProperties.APPROVED_MODEL),
                Clock.fixed(NOW, ZoneOffset.UTC));

        lifecycle.complete(job.id());

        verify(jobs).markCompleted(job.id(), NOW);
        verify(reconciliation, never()).request(any(), any(), any());
        verify(reconciliation, never()).requestAffectedBy(any(), any());
    }

    @Test
    void reportsAQueuedJobStoppedBeforeItRanAsCancelledToTheCatalog() {
        IndexingJobRepository jobs = mock(IndexingJobRepository.class);
        CatalogIndexingStatusPort catalog = mock(CatalogIndexingStatusPort.class);
        IndexingJob job = queuedJob();
        when(jobs.findById(job.id())).thenReturn(Optional.of(job));
        when(jobs.requestCancellation(job.id(), NOW)).thenReturn(IndexingCancellation.CANCELLED);

        IndexingCancellation outcome =
                lifecycle(jobs, catalog).requestCancellation(job.serviceId(), job.id());

        assertThat(outcome).isEqualTo(IndexingCancellation.CANCELLED);
        verify(catalog).record(new IndexingStatusUpdate(
                job.id(),
                job.serviceId(),
                job.branchId(),
                IndexingStatus.CANCELLED,
                job.targetCommitSha()));
    }

    @Test
    void leavesTheCatalogAloneWhileARunningJobIsStillWindingDown() {
        IndexingJobRepository jobs = mock(IndexingJobRepository.class);
        CatalogIndexingStatusPort catalog = mock(CatalogIndexingStatusPort.class);
        IndexingJob job = queuedJob();
        when(jobs.findById(job.id())).thenReturn(Optional.of(job));
        when(jobs.requestCancellation(job.id(), NOW))
                .thenReturn(IndexingCancellation.CANCELLATION_REQUESTED);

        IndexingCancellation outcome =
                lifecycle(jobs, catalog).requestCancellation(job.serviceId(), job.id());

        // The run is still indexing until it reaches its next file, and the service has to keep
        // saying so: the worker reports the cancellation once it has actually stopped.
        assertThat(outcome).isEqualTo(IndexingCancellation.CANCELLATION_REQUESTED);
        verify(catalog, never()).record(any(IndexingStatusUpdate.class));
    }

    @Test
    void refusesToCancelAJobBelongingToAnotherService() {
        IndexingJobRepository jobs = mock(IndexingJobRepository.class);
        CatalogIndexingStatusPort catalog = mock(CatalogIndexingStatusPort.class);
        IndexingJob job = queuedJob();
        when(jobs.findById(job.id())).thenReturn(Optional.of(job));
        IndexingJobLifecycle lifecycle = lifecycle(jobs, catalog);
        UUID otherService = UUID.randomUUID();

        assertThatThrownBy(() -> lifecycle.requestCancellation(otherService, job.id()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(jobs, never()).requestCancellation(any(), any());
    }

    private static IndexingJobLifecycle lifecycle(
            IndexingJobRepository jobs, CatalogIndexingStatusPort catalog) {
        return new IndexingJobLifecycle(
                jobs,
                mock(EmbeddingReadinessStore.class),
                catalog,
                mock(ArchitectureReconciliationRequestPort.class),
                new IndexingProperties(
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        true,
                        DataSize.ofMegabytes(16),
                        4,
                        IndexingProperties.Exclusions.none(),
                        IndexingProperties.FileFailureTolerance.none(),
                        EmbeddingProperties.APPROVED_MODEL),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static IndexingJob queuedJob() {
        IndexingJob job = embeddingPendingJob();
        return new IndexingJob(
                job.id(),
                job.indexedCommitId(),
                job.serviceId(),
                job.repositoryId(),
                job.branchId(),
                job.provider(),
                job.projectId(),
                job.repositoryUrl(),
                job.branch(),
                job.targetCommitSha(),
                job.beforeCommitSha(),
                job.idempotencyKey(),
                job.type(),
                job.trigger(),
                IndexingJobStatus.ACCEPTED,
                job.attemptCount(),
                job.totalFiles(),
                job.processedFiles(),
                job.skippedFiles(),
                job.deletedFiles(),
                job.failedFiles(),
                job.excludedFiles(),
                job.contextTotalFiles(),
                job.contextReadFiles(),
                job.createdAt(),
                null,
                null,
                null,
                null,
                job.availableAt(),
                null,
                null,
                null);
    }

    private static IndexingJob embeddingPendingJob() {
        UUID repositoryId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        String commit = "a".repeat(40);
        return new IndexingJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                repositoryId,
                branchId,
                SourceProvider.GITLAB,
                101,
                "https://gitlab.example.com/team/orders.git",
                "main",
                commit,
                null,
                IndexingJob.idempotencyKey(repositoryId, branchId, commit),
                IndexingJobType.INCREMENTAL,
                IndexingTrigger.WEBHOOK,
                IndexingJobStatus.EMBEDDING_PENDING,
                1,
                1,
                1,
                0,
                0,
                0,
                0,
                0,
                0,
                NOW.minusSeconds(60),
                NOW.minusSeconds(50),
                null,
                NOW.minusSeconds(50),
                NOW.minusSeconds(10),
                NOW.minusSeconds(60),
                null,
                null,
                null);
    }
}
