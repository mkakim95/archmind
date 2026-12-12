package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import kz.kazdream.archmind.servicecatalog.application.*;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.RepositoryDiscoveryClients;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.*;
import kz.kazdream.archmind.indexing.application.IncrementalIndexingScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(properties = {
    "spring.datasource.url=${FACT_TEST_DB_URL}", "spring.datasource.username=${FACT_TEST_DB_USER}",
    "spring.datasource.password=${FACT_TEST_DB_PASSWORD}", "archmind.indexing.initial-delay=1h",
    "archmind.linking.initial-delay=1h", "archmind.ai.embedding.initial-delay=1h"
})
class JdbcDiscoveryImportIT {
    @Autowired DiscoveryImportService imports;
    @Autowired IncrementalIndexingScheduler scheduler;
    @Autowired JdbcImportStore store;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean DiscoveryAccess access;
    @MockitoBean RepositoryDiscoveryClients discovery;
    @MockitoBean SourceRepositoryClients sources;
    @MockitoBean SourceRepositoryValidationPort validation;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void registrationSurvivesRestartAndRevocationWithoutDuplicatingInitialWork(boolean webhook) {
        UUID actor = UUID.randomUUID();
        UUID scan = UUID.randomUUID();
        UUID subscription = UUID.randomUUID();
        long project = UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
        String name = "source-" + scan;
        var entry = new Entry(project, "team/" + name, "https://example.org/team/" + name + ".git",
                "main", false, false, false);
        var inventory = mock(RepositoryDiscoveryClient.class);
        when(discovery.forProvider(SourceProvider.GITEA)).thenReturn(inventory);
        when(inventory.refresh(entry)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return entry;
        });
        when(access.requireAdmin(anyString(), any())).thenReturn(actor);
        when(access.isAdmin(actor)).thenReturn(true);
        when(validation.validate(any())).thenReturn(
                SourceRepositoryValidationPort.RepositoryValidationResult.success("source"));
        String sha = "c".repeat(40);
        var source = mock(SourceRepositoryClient.class);
        when(sources.forRepository(any())).thenReturn(source);
        when(source.getBranch(any(), eq("main"))).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new SourceBranch("main", sha);
        });
        when(source.getCommit(any(), eq(sha))).thenReturn(new SourceCommit(sha, null, Instant.now()));
        seed(actor, subscription, scan, entry);
        try {
            var selected = Map.of(project, name);
            jdbc.update("UPDATE discovery_subscription SET enabled=false WHERE id=?", subscription);
            assertThatThrownBy(() -> imports.submit(scan, selected, "batch-01"))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            jdbc.update("UPDATE discovery_subscription SET enabled=true WHERE id=?", subscription);
            UUID id = imports.submit(scan, selected, "batch-01");
            assertThat(imports.submit(scan, selected, "batch-01")).isEqualTo(id);
            assertThatThrownBy(() -> imports.submit(scan, Map.of(project, "changed"), "batch-01"))
                    .isInstanceOf(CatalogConflictException.class);
            assertThat(imports.runOneItem()).isTrue();
            var item = imports.get(id).items().getFirst();
            assertThat(item.state()).isEqualTo("REGISTERED");
            assertThat(item.jobId()).isNull();
            when(access.isAdmin(actor)).thenReturn(false);
            assertThat(imports.runOneItem()).isTrue();
            assertThat(imports.get(id).items().getFirst().state()).isEqualTo("FAILED");
            verifyNoInteractions(source);
            when(access.isAdmin(actor)).thenReturn(true);
            assertThat(store.nextBranch(900)).isPresent();
            if (webhook) {
                var coordinates = new RepositoryCoordinates(SourceProvider.GITEA, project, entry.repositoryUrl());
                var event = new SourceChangeEvent(item.serviceId(), coordinates, "main", null, sha,
                        SourceChangeEvent.identity(coordinates, "main", sha),
                        new SourceDeliveryContext(null, null), Instant.now());
                scheduler.accept(event);
                scheduler.accept(event);
                // A newer inventory cannot recover an already registered entry by importing it again.
                jdbc.update("""
                        INSERT INTO discovery_scan(id,subscription_id,actor,state)
                        VALUES (gen_random_uuid(),?,?,'COMPLETE')
                        """, subscription, actor);
            }
            imports.retry(id);
            assertThat(imports.runOneItem()).isTrue();
            var queued = imports.get(id).items().getFirst();
            assertThat(queued.serviceId()).isEqualTo(item.serviceId());
            assertThat(queued.state()).isEqualTo("QUEUED");
            assertThat(queued.jobId()).isNotNull();
            jdbc.update("UPDATE indexing_job SET status='COMPLETED',finished_at=now() WHERE id=?", queued.jobId());
            jdbc.update("""
                    UPDATE repository_branch SET head_commit_sha=? WHERE id=(
                        SELECT indexed_branch_id FROM service_catalog_entry WHERE service_id=?)
                    """, sha, item.serviceId());
            // Simulate an interrupted client after job acceptance and a later explicit retry.
            imports.retry(id);
            assertThat(imports.get(id).items().getFirst().jobStatus()).isEqualTo("COMPLETED");
            assertThat(imports.submit(scan, selected, "batch-01")).isEqualTo(id);
            assertThat(imports.runOneItem()).isFalse();
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM indexing_job j JOIN indexed_commit c ON c.id=j.indexed_commit_id
                    WHERE c.service_id=? AND j.job_type='FULL' AND c.commit_sha=?
                    """, Integer.class, item.serviceId(), sha)).isOne();
            if (webhook) {
                assertThatThrownBy(() -> imports.submit(scan, selected, "batch-02"))
                        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
                return;
            }
            UUID duplicate = imports.submit(scan, Map.of(project, "another-name"), "batch-02");
            assertThat(imports.runOneItem()).isTrue();
            var conflict = imports.get(duplicate).items().getFirst();
            assertThat(conflict.errorCode()).isEqualTo("DUPLICATE_SOURCE_PROJECT");
            assertThat(conflict.serviceId()).isNull();
            assertThat(conflict.jobId()).isNull();
        } finally {
            jdbc.update("DELETE FROM discovery_import WHERE scan_id=?", scan);
            jdbc.update("DELETE FROM registered_service WHERE stable_key=?", name);
            jdbc.update("DELETE FROM discovery_entry WHERE scan_id=?", scan);
            jdbc.update("DELETE FROM discovery_scan WHERE subscription_id=?", subscription);
            jdbc.update("DELETE FROM discovery_subscription WHERE id=?", subscription);
            jdbc.update("DELETE FROM access_principal WHERE id=?", actor);
        }
    }

    private void seed(UUID actor, UUID subscription, UUID scan, Entry entry) {
        jdbc.update("INSERT INTO access_principal VALUES (?, 'local', ?, true)", actor, actor.toString());
        jdbc.update("INSERT INTO discovery_subscription(id,provider,namespace,actor) VALUES (?, 'GITEA', ?, ?)",
                subscription, subscription.toString(), actor);
        jdbc.update("INSERT INTO discovery_scan(id,subscription_id,actor,state) VALUES (?,?,?,'COMPLETE')",
                scan, subscription, actor);
        jdbc.update("""
                INSERT INTO discovery_entry(scan_id,project_id,full_name,repository_url,default_branch,archived,empty,fork,decision)
                VALUES (?,?,?,?,'main',false,false,false,'NEW')
                """, scan, entry.projectId(), entry.fullName(), entry.repositoryUrl());
    }
}
