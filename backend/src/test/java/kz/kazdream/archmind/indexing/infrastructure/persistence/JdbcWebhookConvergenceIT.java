package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import kz.kazdream.archmind.indexing.application.IncrementalIndexingScheduler;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort.Observation;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import org.springframework.jdbc.core.JdbcTemplate;
import kz.kazdream.archmind.source.application.PushWebhookService;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup.ActiveSourceRepository;
import kz.kazdream.archmind.source.infrastructure.github.GitHubPushEventParser;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcWebhookConvergenceIT extends IndexDatabase {
    private static final String C = "c".repeat(40);
    private static final RepositoryCoordinates REPO = new RepositoryCoordinates(
            SourceProvider.GITHUB, 1, "https://github.example/team/source-service");
    private final AtomicReference<String> head = new AtomicReference<>();
    private IncrementalIndexingScheduler scheduler;

    @BeforeEach
    void configure() {
        var provider = mock(SourceRepositoryClient.class);
        when(provider.provider()).thenReturn(REPO.provider());
        when(provider.getBranch(REPO, "main")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new SourceBranch("main", head.get());
        });
        var lifecycle = new IndexingJobLifecycle(jobs, mock(CatalogIndexingStatusPort.class), null, null, null);
        var factory = new ProxyFactory(lifecycle);
        factory.addAdvice(new TransactionInterceptor(tx.getTransactionManager(),
                new AnnotationTransactionAttributeSource()));
        scheduler = new IncrementalIndexingScheduler((IndexingJobLifecycle) factory.getProxy(),
                new SourceRepositoryClients(List.of(provider)), null);
    }

    @Test
    void explicitForcePushRequiresSnapshotEvenWithMatchingBeforeSha() {
        var webhook = new PushWebhookService(List.of(new GitHubPushEventParser(new tools.jackson.databind.ObjectMapper())),
                (provider, id, branch) -> java.util.Optional.of(new ActiveSourceRepository(service, REPO.repositoryUrl())),
                scheduler);
        head.set(B);
        webhook.receive(REPO.provider(), "push", new SourceDeliveryContext(null, null), """
                {"repository":{"id":1},"ref":"refs/heads/main","before":"%s","after":"%s","forced":true}
                """.formatted(A, B));
        var job = claim();
        assertThat(job.type()).isEqualTo(IndexingJobType.FULL);
        assertThat(job.beforeCommitSha()).isEqualTo(A);
        assertThat(job.targetCommitSha()).isEqualTo(B);
    }

    @Test
    void missingDeliveryAndLateDuplicateConvergeAtThePinnedProviderHead() {
        head.set(C);
        deliver(B, C);
        deliver(A, B);
        deliver(B, C);
        assertThat(jobs.findActive()).hasSize(1);
        var full = claim();
        assertThat(full.type()).isEqualTo(IndexingJobType.FULL);
        assertThat(full.trigger()).isEqualTo(IndexingTrigger.WEBHOOK);
        assertThat(full.beforeCommitSha()).isEqualTo(A);
        assertThat(full.targetCommitSha()).isEqualTo(C);
        complete(full);
        deliver(A, B);
        assertThat(jobs.findActive()).isEmpty();
    }

    @Test
    void rejectsAnObservationOvertakenByAnotherAdmissionWithoutPublishingLateWork() {
        var observed = jobs.observeBranch(service, B);
        head.set(C);
        deliver(B, C);
        assertThat(tx.execute(status -> jobs.lockIfCurrent(service, observed)).booleanValue()).isFalse();
        assertThat(jobs.findActive()).extracting(IndexingJob::targetCommitSha).containsExactly(C);
    }

    @Test
    void preservesRunningPredecessorAndRequeuesAnAlreadyPublishedTargetOnRewrite() {
        head.set(B);
        deliver(A, B);
        var first = claim();
        head.set(C);
        deliver(B, C);
        complete(first);
        var next = claim();
        assertThat(next.type()).isEqualTo(IndexingJobType.INCREMENTAL);
        assertThat(next.beforeCommitSha()).isEqualTo(B);
        complete(next);

        head.set(B);
        deliver(C, B);
        var rewritten = claim();
        assertThat(rewritten.type()).isEqualTo(IndexingJobType.FULL);
        assertThat(rewritten.beforeCommitSha()).isEqualTo(C);
        assertThat(rewritten.targetCommitSha()).isEqualTo(B);
        complete(rewritten);
        deliver(C, B);
        assertThat(jobs.findActive()).isEmpty();
    }

    @Test
    void redeliveryAfterPredecessorCancellationReplacesUnreachableIncrementWithFullJob() {
        head.set(B);
        deliver(A, B);
        var predecessor = jobs.findActive().getFirst();
        head.set(C);
        deliver(B, C);
        tx.executeWithoutResult(status -> jobs.requestCancellation(predecessor.id(), Instant.now()));
        deliver(B, C);
        var recovered = claim();
        assertThat(recovered.type()).isEqualTo(IndexingJobType.FULL);
        assertThat(recovered.beforeCommitSha()).isEqualTo(A);
        assertThat(recovered.targetCommitSha()).isEqualTo(C);
        complete(recovered);
    }

    @Test
    void aSecondRewriteCanRestoreTheInFlightShaWithoutWaitingForTheOldWorker() {
        head.set(B);
        deliver(A, B);
        var stale = claim();
        assertThat(stage.tryDelete(stale.id(), stale.claimToken(), "src/example.txt")).isTrue();
        head.set(C);
        deliver(A, C);
        head.set(B);
        deliver(C, B);

        var restored = claim();
        assertThat(restored.targetCommitSha()).isEqualTo(B);
        assertThat(restored.claimToken()).isNotEqualTo(stale.claimToken());
        assertThat(stage.tryDelete(stale.id(), stale.claimToken(), "src/example.txt")).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM index_stage").query(Integer.class).single()).isZero();
        complete(restored);
    }

    @Test
    void rewriteBackToPublishedHeadFencesAnUnrelatedRunningAttempt() {
        head.set(B);
        deliver(A, B);
        var stale = claim();
        head.set(A);
        deliver(B, A);
        assertThat(stage.tryDelete(stale.id(), stale.claimToken(), "src/example.txt")).isFalse();
        assertThat(jdbc.sql("SELECT head_commit_sha FROM repository_branch").query(String.class).single())
                .isEqualTo(A);
    }

    @Test
    void scheduledCheckRecoversMissingDeliveryAndSubsequentRewrite() {
        var repositoryId = jdbc.sql("SELECT repository_id FROM service_catalog_entry").query(UUID.class).single();
        var branchId = jdbc.sql("SELECT indexed_branch_id FROM service_catalog_entry").query(UUID.class).single();
        var reference = new CatalogServiceReference(service, "source-service", REPO.provider(),
                REPO.repositoryUrl(), REPO.requireProjectId(), "main", true, A, repositoryId, branchId);
        head.set(A);
        var observation = scheduler.reconcile(reference);
        assertThat(observation.sha()).isEqualTo(A);
        assertThat(observation.repositoryId()).isEqualTo(repositoryId);
        assertThat(observation.branchId()).isEqualTo(branchId);
        assertThat(jobs.findActive()).isEmpty();
        head.set(B);
        assertThat(scheduler.reconcile(reference).sha()).isEqualTo(B);
        var first = claim();
        scheduler.reconcile(reference);
        assertThat(jobs.findActive()).extracting(IndexingJob::id).containsExactly(first.id());
        complete(first);
        head.set(C);
        scheduler.reconcile(reference);
        complete(claim());
        head.set(B);
        scheduler.reconcile(reference);
        var restored = claim();
        assertThat(restored.targetCommitSha()).isEqualTo(B);
        assertThat(restored.type()).isEqualTo(IndexingJobType.FULL);
        complete(restored);
    }

    @Test
    void onlyNewSamplesForTheCurrentBindingAndPollCanReplaceHistory() {
        var store = new JdbcImportStore(new JdbcTemplate(db));
        var check = store.nextBranch(900).orElseThrow();
        var repository = jdbc.sql("SELECT repository_id FROM service_catalog_entry").query(UUID.class).single();
        var branch = jdbc.sql("SELECT indexed_branch_id FROM service_catalog_entry").query(UUID.class).single();
        var now = Instant.now();
        store.branchResult(check, new Observation(repository, branch, A, now));
        store.branchResult(check, new Observation(repository, branch, B, now.minusSeconds(1)));
        store.branchResult(check, new Observation(repository, UUID.randomUUID(), B, now.plusSeconds(1)));
        jdbc.sql("UPDATE branch_head_check SET due_at=now()").update();
        var next = store.nextBranch(900).orElseThrow();
        store.branchFailure(next, "ACCESS_DENIED");
        store.branchResult(check, new Observation(repository, branch, B, now.plusSeconds(2)));
        assertThat(jdbc.sql("SELECT observed_sha FROM branch_head_check").query(String.class).single()).isEqualTo(A);
        assertThat(jdbc.sql("SELECT error_code FROM branch_head_check").query(String.class).single())
                .isEqualTo("ACCESS_DENIED");
    }

    private void deliver(String before, String after) {
        scheduler.accept(new SourceChangeEvent(service, REPO, "main", before, after,
                SourceChangeEvent.identity(REPO, "main", after), new SourceDeliveryContext(null, null), Instant.now()));
    }

    private void complete(IndexingJob job) {
        tx.executeWithoutResult(status -> {
            stage.lockForPublication(job);
            jobs.markCompleted(job.id(), job.claimToken(), IndexingProgress.started(0), Instant.now());
        });
        assertThat(jdbc.sql("SELECT head_commit_sha FROM repository_branch").query(String.class).single())
                .isEqualTo(job.targetCommitSha());
    }
}
