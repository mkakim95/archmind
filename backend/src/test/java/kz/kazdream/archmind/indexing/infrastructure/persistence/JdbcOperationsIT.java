package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcProjectionReadinessQueryAdapter;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore.Coverage;
import kz.kazdream.archmind.operations.application.OperationsQuery;
import kz.kazdream.archmind.operations.application.OperationsQuery.HeadStatus;
import kz.kazdream.archmind.operations.infrastructure.persistence.JdbcOperationsQuery;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcOperationsIT extends IndexDatabase {
    private JdbcOperationsQuery query(boolean enabled) {
        var settings = mock(EmbeddingProperties.class);
        when(settings.enabled()).thenReturn(enabled);
        return new JdbcOperationsQuery(jdbc, new JdbcProjectionReadinessQueryAdapter(jdbc), settings);
    }

    @Test
    void concurrentPublicationDoesNotSplitThePageAcrossTwoSnapshots() {
        var writer = new TransactionTemplate(tx.getTransactionManager());
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var projections = new JdbcProjectionReadinessQueryAdapter(jdbc) {
            @Override
            public Map<UUID, ProjectionStatus> statuses(Set<UUID> ids) {
                writer.executeWithoutResult(s -> jdbc.sql("""
                        UPDATE service_catalog_entry SET publication_generation = 1
                        """).update());
                return super.statuses(ids);
            }
        };
        var proxy = new ProxyFactory(new JdbcOperationsQuery(jdbc, projections, mock(EmbeddingProperties.class)));
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        var reader = (OperationsQuery) proxy.getProxy();

        assertThat(reader.read(0, 1, Instant.now()).items().getFirst().publicationGeneration()).isZero();
        assertThat(reader.read(0, 1, Instant.now()).items().getFirst().publicationGeneration()).isOne();
    }

    @Test
    void deferredAdmissionRefundsBothClaimCounters() {
        tx.execute(s -> jobs.accept(incremental(A, B), Instant.now()));
        var job = claim();
        var now = Instant.now();
        tx.executeWithoutResult(s -> jobs.markRetryable(job.id(), job.claimToken(), IndexingProgress.started(0),
                now, IndexingFailure.deferred("SOURCE_ADMISSION_DELAY"), now));
        assertThat(jdbc.sql("""
                SELECT j.attempt_count = 0 AND ic.attempt_count = 0
                FROM indexing_job j JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
                WHERE j.id = :id
                """).param("id", job.id()).query(Boolean.class).single()).isTrue();
        assertThat(claim().attemptCount()).isOne();
    }

    @Test
    void expiredLeaseDoesNotReplacePublicationOrHideIndependentFailures() {
        tx.execute(s -> jobs.accept(incremental(A, B), Instant.now()));
        var job = claim();
        var now = job.heartbeatAt().plusSeconds(121);
        var page = query(true).read(0, 50, now);
        assertThat(page.asOf()).isEqualTo(now);
        var row = page.items().getFirst();
        assertThat(row.publishedSha()).isEqualTo(A);
        assertThat(row.latestAttemptCommit()).isEqualTo(B);
        assertThat(row.latestAttemptStatus()).isEqualTo("RUNNING");
        assertThat(row.lastHeartbeatAt()).isEqualTo(job.heartbeatAt());
        assertThat(row.embeddingCoverage()).isEqualTo(new Coverage(true, 4, 1, 1, 1));
        assertThat(row.reasons()).containsExactlyInAnyOrder("LEASE_EXPIRED", "HEAD_UNKNOWN",
                "PROJECTION_INCOMPLETE", "VECTOR_FAILED", "VECTOR_PENDING");
    }

    @Test
    void latestAttemptWaitingAndRunningWorkHaveIndependentClocks() {
        String next = "c".repeat(40);
        tx.execute(s -> jobs.accept(incremental(A, B), Instant.now()));
        var running = claim();
        tx.execute(s -> jobs.accept(incremental(B, next), Instant.now()));
        var now = running.heartbeatAt().plusSeconds(1);
        observe(next, now);
        var operations = query(true);
        var row = operations.read(0, 1, now).items().getFirst();
        assertThat(row.latestAttemptCommit()).isEqualTo(next);
        assertThat(row.latestAttemptStatus()).isEqualTo("ACCEPTED");
        assertThat(row.oldestWaitingAt()).isNotNull();
        assertThat(row.nextRetryAt()).isNull();
        assertThat(row.lastHeartbeatAt()).isEqualTo(running.heartbeatAt());
        assertThat(row.reasons()).contains("CATCHING_UP", "BLOCKED_PREDECESSOR").doesNotContain("LEASE_EXPIRED");

        var retry = now.plusSeconds(30);
        tx.executeWithoutResult(s -> jobs.markRetryable(running.id(), running.claimToken(),
                IndexingProgress.started(0), retry, IndexingFailure.of("retry"), now));
        var waiting = operations.read(0, 1, now).items().getFirst();
        assertThat(waiting.latestAttemptCommit()).isEqualTo(next);
        assertThat(waiting.nextRetryAt()).isEqualTo(retry);
        assertThat(waiting.oldestWaitingAt()).isEqualTo(running.createdAt());
        assertThat(waiting.lastHeartbeatAt()).isNull();
        tx.executeWithoutResult(s -> jobs.requestCancellation(running.id(), now));
        assertThat(operations.read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.DRIFTED);
    }

    @Test
    void providerFailureAndStaleOrMismatchedObservationsCannotEstablishDrift() {
        tx.execute(s -> jobs.accept(incremental(A, B), Instant.now()));
        var running = claim();
        var now = running.heartbeatAt().plusSeconds(1);
        tx.executeWithoutResult(s -> jobs.markFailed(running.id(), running.claimToken(),
                IndexingProgress.started(0), new IndexingFailure("failed", "private detail"), now));
        observe(B, now);
        var operations = query(false);
        var row = operations.read(0, 1, now).items().getFirst();
        assertThat(row.reasons()).contains("ATTEMPT_FAILED", "HEAD_DRIFTED", "EMBEDDINGS_DISABLED")
                .doesNotContain("VECTOR_FAILED", "VECTOR_PENDING");
        assertThat(row.publishedSha()).isEqualTo(A);
        assertThat(row.toString()).doesNotContain("private detail", running.claimToken().toString());
        assertThat(operations.read(0, 1, now.plusSeconds(60)).items().getFirst().headStatus())
                .isEqualTo(HeadStatus.UNKNOWN);
        jdbc.sql("UPDATE branch_head_check SET error_code = 'PROVIDER_UNAVAILABLE'").update();
        assertThat(operations.read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.UNKNOWN);
        jdbc.sql("UPDATE branch_head_check SET error_code = NULL, checked_at = NULL").update();
        assertThat(operations.read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.UNKNOWN);
        jdbc.sql("UPDATE branch_head_check SET checked_at = observed_at, observed_branch_id = gen_random_uuid()").update();
        assertThat(operations.read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.UNKNOWN);
    }

    @Test
    void aNewPendingTipInvalidatesAnOlderMatchingHeadCheck() {
        var now = Instant.now();
        observe(A, now.minusSeconds(20));
        tx.execute(s -> jobs.accept(incremental(A, B), now));
        assertThat(query(false).read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.UNKNOWN);
    }

    @Test
    void anEarlierObservationCannotEstablishDriftFromANewerPublication() {
        var now = Instant.now();
        observe(B, now.minusSeconds(20));
        assertThat(query(false).read(0, 1, now).items().getFirst().headStatus()).isEqualTo(HeadStatus.UNKNOWN);
    }

    @Test
    void sameShaRefreshInvalidatesProjectionAndAMissingVectorStillCounts() {
        var now = Instant.parse("2026-01-01T00:00:00Z");
        observe(A, now);
        jdbc.sql("""
                INSERT INTO architecture_projection_frontier(service_id, indexed_commit_id, publication_generation,
                    status, analysis_contract_version, resolver_set_version, completed_at)
                SELECT p.service_id, p.indexed_commit_id, p.publication_generation, 'READY',
                       c.analysis_contract_version, c.resolver_set_version, now()
                FROM published_service_revision p CROSS JOIN architecture_projection_contract c
                """).update();
        jdbc.sql("DELETE FROM chunk_embedding WHERE status IN ('FAILED', 'PENDING')").update();
        var operations = query(true);
        var row = operations.read(0, 1, now).items().getFirst();
        assertThat(row.headStatus()).isEqualTo(HeadStatus.CURRENT);
        assertThat(row.projectionStatus()).isEqualTo(ProjectionAvailability.READY);
        assertThat(row.reasons()).containsExactly("VECTOR_PENDING");
        jdbc.sql("UPDATE service_catalog_entry SET publication_generation = publication_generation + 1").update();
        var refreshed = operations.read(0, 1, now).items().getFirst();
        assertThat(refreshed.publicationGeneration()).isEqualTo(row.publicationGeneration() + 1);
        assertThat(refreshed.projectionStatus()).isEqualTo(ProjectionAvailability.PENDING);
        assertThat(refreshed.headStatus()).isEqualTo(HeadStatus.CURRENT);
    }

    @Test
    void pagesOnlyActiveServicesIncludingUnpublishedOnes() {
        jdbc.sql("""
                DO $$
                DECLARE s uuid := gen_random_uuid(); repo uuid := gen_random_uuid(); branch uuid := gen_random_uuid();
                BEGIN
                    INSERT INTO registered_service(id, stable_key, display_name)
                        VALUES (s, 'consumer-service', 'consumer-service');
                    INSERT INTO source_repository(id, service_id, stable_key, display_name, provider, remote_uri)
                        VALUES (repo, s, 'consumer-service', 'consumer-service', 'GITHUB', 'https://github.example/team/consumer-service');
                    INSERT INTO repository_branch(id, repository_id, name) VALUES (branch, repo, 'main');
                    INSERT INTO service_catalog_entry(service_id, repository_id, indexed_branch_id, provider, provider_project_id)
                        VALUES (s, repo, branch, 'GITHUB', 2);
                END $$;
                """).update();
        var operations = query(false);
        var now = Instant.now();
        var first = operations.read(0, 1, now);
        assertThat(first.hasMore()).isTrue();
        var row = first.items().getFirst();
        assertThat(row.serviceName()).isEqualTo("consumer-service");
        assertThat(row.publicationGeneration()).isNull();
        assertThat(row.reasons()).contains("NEVER_INDEXED");
        assertThat(operations.read(1, 1, now).items().getFirst().serviceId()).isEqualTo(service);
        jdbc.sql("UPDATE registered_service SET status = 'DISABLED' WHERE id = :id").param("id", service).update();
        assertThat(operations.read(0, 1, now).hasMore()).isFalse();
        assertThat(operations.read(1, 1, now).items()).isEmpty();
    }

    private void observe(String sha, Instant now) {
        jdbc.sql("""
                INSERT INTO branch_head_check(service_id, due_at, checked_at, observed_at,
                       observed_repository_id, observed_branch_id, observed_sha)
                SELECT service_id, :due, :now, :now, repository_id, indexed_branch_id, :sha
                FROM service_catalog_entry
                """).param("now", now.atOffset(ZoneOffset.UTC)).param("due", now.plusSeconds(60).atOffset(ZoneOffset.UTC))
                .param("sha", sha).update();
    }
}
