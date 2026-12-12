package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.LegacyIndexRecoveryStore;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository.Acceptance;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository.BranchPosition;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IncrementalIndexingSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");
    private static final String BEFORE_SHA = "a".repeat(40);
    private static final String AFTER_SHA = "b".repeat(40);
    private static final RepositoryCoordinates ORDERS = new RepositoryCoordinates(
            SourceProvider.GITLAB, 101, "https://gitlab.example.com/team/orders.git");

    @Test
    void convertsAnInitialNullBeforeWebhookToAFullSnapshotJob() {
        IndexingJobLifecycle lifecycle = mock(IndexingJobLifecycle.class);
        var position = new BranchPosition(UUID.randomUUID(), null, null, 0L, AFTER_SHA, false);
        when(lifecycle.observeBranch(any(), any())).thenReturn(position);
        when(lifecycle.acceptWebhook(any(), any())).thenReturn(Optional.of(new Acceptance(job(IndexingJobType.FULL), true)));
        var client = mock(SourceRepositoryClient.class);
        when(client.getBranch(ORDERS, "main")).thenReturn(new SourceBranch("main", AFTER_SHA));
        var scheduler = new IncrementalIndexingScheduler(lifecycle, clients(client), mock(LegacyIndexRecoveryStore.class));
        ArgumentCaptor<IndexingJobRequest> request = ArgumentCaptor.forClass(IndexingJobRequest.class);

        scheduler.accept(event(null));

        org.mockito.Mockito.verify(lifecycle).acceptWebhook(request.capture(), any());
        assertThat(request.getValue().type()).isEqualTo(IndexingJobType.FULL);
        assertThat(request.getValue().trigger()).isEqualTo(IndexingTrigger.WEBHOOK);
        assertThat(request.getValue().beforeCommitSha()).isNull();
    }

    @Test
    void keepsAWebhookWithAPredecessorIncremental() {
        IndexingJobLifecycle lifecycle = mock(IndexingJobLifecycle.class);
        var position = new BranchPosition(UUID.randomUUID(), BEFORE_SHA, null, 0L, AFTER_SHA, false);
        when(lifecycle.observeBranch(any(), any())).thenReturn(position);
        when(lifecycle.acceptWebhook(any(), any())).thenReturn(Optional.of(new Acceptance(job(IndexingJobType.INCREMENTAL), true)));
        var client = mock(SourceRepositoryClient.class);
        when(client.getBranch(ORDERS, "main")).thenReturn(new SourceBranch("main", AFTER_SHA));
        var scheduler = new IncrementalIndexingScheduler(lifecycle, clients(client), mock(LegacyIndexRecoveryStore.class));
        ArgumentCaptor<IndexingJobRequest> request = ArgumentCaptor.forClass(IndexingJobRequest.class);

        scheduler.accept(event(BEFORE_SHA));

        org.mockito.Mockito.verify(lifecycle).acceptWebhook(request.capture(), any());
        assertThat(request.getValue().type()).isEqualTo(IndexingJobType.INCREMENTAL);
        assertThat(request.getValue().beforeCommitSha()).isEqualTo(BEFORE_SHA);
    }

    @Test
    void rechecksTheProviderIfAnotherRequestOvertookTheHeadLookup() {
        var lifecycle = mock(IndexingJobLifecycle.class);
        var position = new BranchPosition(UUID.randomUUID(), BEFORE_SHA, null, 0L, AFTER_SHA, false);
        when(lifecycle.observeBranch(any(), any())).thenReturn(position);
        when(lifecycle.acceptWebhook(any(), any())).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new Acceptance(job(IndexingJobType.FULL), true)));
        var client = mock(SourceRepositoryClient.class);
        String latest = "c".repeat(40);
        when(client.getBranch(ORDERS, "main")).thenReturn(
                new SourceBranch("main", AFTER_SHA), new SourceBranch("main", latest));
        var scheduler = new IncrementalIndexingScheduler(lifecycle, clients(client), mock(LegacyIndexRecoveryStore.class));

        scheduler.accept(event(BEFORE_SHA));

        var request = ArgumentCaptor.forClass(IndexingJobRequest.class);
        org.mockito.Mockito.verify(lifecycle, org.mockito.Mockito.times(2)).acceptWebhook(request.capture(), any());
        assertThat(request.getValue().targetCommitSha()).isEqualTo(latest);
        assertThat(request.getValue().type()).isEqualTo(IndexingJobType.FULL);
    }

    @Test
    void carriesTheObservedCatalogFrontierIntoAManualFullRequest() {
        IndexingJobLifecycle lifecycle = mock(IndexingJobLifecycle.class);
        when(lifecycle.accept(any())).thenReturn(new Acceptance(job(IndexingJobType.FULL), true));
        SourceRepositoryClient gitLab = mock(SourceRepositoryClient.class);
        when(gitLab.provider()).thenReturn(SourceProvider.GITLAB);
        when(gitLab.getBranch(ORDERS, "main")).thenReturn(new SourceBranch("main", AFTER_SHA));
        when(gitLab.getCommit(ORDERS, AFTER_SHA))
                .thenReturn(new SourceCommit(AFTER_SHA, NOW.minusSeconds(1), NOW));
        var scheduler = new IncrementalIndexingScheduler(
                lifecycle, clients(gitLab), mock(LegacyIndexRecoveryStore.class));
        ArgumentCaptor<IndexingJobRequest> request = ArgumentCaptor.forClass(IndexingJobRequest.class);

        scheduler.request(new CatalogServiceReference(
                UUID.randomUUID(),
                "orders",
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/orders.git",
                101,
                "main",
                true,
                BEFORE_SHA));

        org.mockito.Mockito.verify(lifecycle).accept(request.capture());
        assertThat(request.getValue().type()).isEqualTo(IndexingJobType.FULL);
        assertThat(request.getValue().trigger()).isEqualTo(IndexingTrigger.MANUAL);
        assertThat(request.getValue().beforeCommitSha()).isEqualTo(BEFORE_SHA);
        assertThat(request.getValue().targetCommitSha()).isEqualTo(AFTER_SHA);
    }

    private static SourceRepositoryClients clients(SourceRepositoryClient client) {
        when(client.provider()).thenReturn(SourceProvider.GITLAB);
        return new SourceRepositoryClients(List.of(client));
    }

    private static SourceChangeEvent event(String beforeSha) {
        return new SourceChangeEvent(
                UUID.randomUUID(),
                ORDERS,
                "main",
                beforeSha,
                AFTER_SHA,
                SourceChangeEvent.identity(ORDERS, "main", AFTER_SHA),
                new SourceDeliveryContext(null, null),
                NOW);
    }

    private static IndexingJob job(IndexingJobType type) {
        UUID repositoryId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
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
                AFTER_SHA,
                type == IndexingJobType.INCREMENTAL ? BEFORE_SHA : null,
                IndexingJob.idempotencyKey(repositoryId, branchId, AFTER_SHA),
                type,
                IndexingTrigger.WEBHOOK,
                IndexingJobStatus.ACCEPTED,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                NOW,
                null,
                null,
                null,
                null,
                NOW,
                null,
                null,
                null, UUID.randomUUID());
    }
}
