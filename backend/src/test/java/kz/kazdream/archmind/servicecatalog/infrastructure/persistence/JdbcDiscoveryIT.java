package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.source.application.RepositoryDiscoveryClients;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Page;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class JdbcDiscoveryIT {
    @Test
    void incompleteScansCannotReplaceThePreviewOrChangeTheCatalog() {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        Flyway.configure().dataSource(db).load().migrate();
        var jdbc = new JdbcTemplate(db);
        var actor = UUID.randomUUID();
        var namespace = "org-" + actor;
        var access = mock(DiscoveryAccess.class);
        when(access.requireAdmin(anyString(), any())).thenReturn(actor);
        when(access.isAdmin(actor)).thenReturn(true);
        var client = mock(RepositoryDiscoveryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITEA);
        when(client.normalizeNamespace(namespace)).thenReturn(namespace);
        var store = new JdbcDiscoveryStore(jdbc);
        var clients = new RepositoryDiscoveryClients(List.of(client));
        var tx = new DataSourceTransactionManager(db);
        var service = new DiscoveryService(store, clients, access, tx);
        var entries = List.of(entry(1), entry(2), entry(3), entry(4), entry(5), entry(6), entry(7));
        when(client.list(namespace, null, 50)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new Page(entries, null);
        }).thenReturn(new Page(entries, "2"));
        when(client.list(namespace, "2", 50)).thenThrow(
                new SourceClientException(SourceFailureType.ACCESS_DENIED, "secret"));
        var catalog = new JdbcServiceCatalogRepository(JdbcClient.create(db));
        jdbc.update("INSERT INTO access_principal VALUES (?, 'local', ?, true)", actor, namespace);
        try {
            var retired = catalog.create(CatalogServiceConfiguration.register(name(7), "GITEA",
                    entry(1).repositoryUrl(), entry(1).projectId(), "pinned", null, false, Instant.now()));
            var counts = counts(jdbc);
            var subscription = service.subscribe(SourceProvider.GITEA, namespace, null, 6, true);
            var complete = service.scan(subscription);
            assertThat(service.runOnePage()).isTrue();
            var preview = service.preview(complete, 0, 50);
            assertThat(preview.importable()).isTrue();
            assertThat(preview.items()).extracting("decision").containsExactly(
                    "INACTIVE", "NEW", "NEW", "ARCHIVED", "EMPTY", "FORK", "NAME_CONFLICT");
            assertThat(preview.items().getFirst().reasons()).contains("NAME_CHANGED", "BRANCH_CHANGED");
            var incomplete = service.scan(subscription);
            assertThat(service.runOnePage()).isTrue();
            assertThat(service.preview(complete, 0, 50).importable()).isFalse();
            assertThat(new DiscoveryService(store, clients, access, tx).runOnePage()).isTrue();
            assertThat(service.preview(incomplete, 0, 50).failureCode()).isEqualTo("ACCESS_DENIED");
            assertThat(service.subscriptions().stream().filter(s -> subscription.equals(s.id()))
                    .findFirst().orElseThrow().lastCompleteScanId()).isEqualTo(complete);
            assertThat(service.preview(complete, 0, 50).items()).isEqualTo(preview.items());
            assertThat(counts(jdbc)).isEqualTo(counts);
            assertThat(catalog.findById(retired.id()).orElseThrow().indexedBranch()).isEqualTo("pinned");
        } finally {
            jdbc.update("DELETE FROM discovery_subscription WHERE namespace=?", namespace);
            jdbc.update("DELETE FROM registered_service WHERE stable_key=?", name(7));
            jdbc.update("DELETE FROM access_principal WHERE id=?", actor);
        }
    }

    @Test
    void concurrentScanRequestsLeasesAndPageValidationSurviveRestart() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        Flyway.configure().dataSource(db).load().migrate();
        var jdbc = new JdbcTemplate(db);
        UUID actor = UUID.randomUUID();
        String namespace = "team-" + actor;
        var access = mock(DiscoveryAccess.class);
        when(access.requireAdmin(anyString(), any())).thenReturn(actor);
        when(access.isAdmin(actor)).thenReturn(true);
        var client = mock(RepositoryDiscoveryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITEA);
        var store = new JdbcDiscoveryStore(jdbc);
        var tx = new DataSourceTransactionManager(db);
        var service = new DiscoveryService(store, new RepositoryDiscoveryClients(List.of(client)), access, tx);
        jdbc.update("INSERT INTO access_principal VALUES (?, 'local', ?, true)", actor, namespace);
        try {
            UUID subscription = store.create(SourceProvider.GITEA, namespace, null, 6, true, actor);
            var barrier = new CyclicBarrier(2);
            UUID scan;
            try (var threads = Executors.newFixedThreadPool(2)) {
                java.util.concurrent.Callable<UUID> enqueue = () -> {
                    barrier.await();
                    return service.scan(subscription);
                };
                var first = threads.submit(enqueue);
                var second = threads.submit(enqueue);
                scan = first.get();
                assertThat(second.get()).isEqualTo(scan);
            }
            var expired = store.claim();
            assertThat(store.claim()).isNull();
            jdbc.update("UPDATE discovery_scan SET lease_until=now() WHERE id=?", scan);
            when(client.list(namespace, null, 50))
                    .thenThrow(new SourceClientException(SourceFailureType.RATE_LIMITED, "secret",
                            Duration.ofMinutes(5), null))
                    .thenThrow(new SourceClientException(SourceFailureType.ADMISSION_DELAY, "wait",
                            Duration.ofMinutes(20), null))
                    .thenReturn(new Page(List.of(entry(1)), "2", 2L));
            when(client.list(namespace, "2", 50)).thenReturn(new Page(List.of(entry(2)), null, 2L));
            assertThat(service.runOnePage()).isTrue();
            assertThat(service.preview(scan, 0, 1).state()).isEqualTo("RETRYABLE");
            assertThat(jdbc.queryForObject("SELECT retry_at>now()+interval '4 minutes' FROM discovery_scan WHERE id=?",
                    Boolean.class, scan)).isTrue();
            assertThat(service.runOnePage()).isFalse();
            assertThat(jdbc.queryForObject("SELECT failures FROM discovery_scan WHERE id=?", Integer.class, scan))
                    .isOne();
            jdbc.update("UPDATE discovery_scan SET failures=5,retry_at=now() WHERE id=?", scan);
            assertThat(service.runOnePage()).isTrue();
            assertThat(jdbc.queryForObject("""
                    SELECT failures=5 AND state='RETRYABLE' AND retry_at>now()+interval '19 minutes'
                    FROM discovery_scan WHERE id=?
                    """, Boolean.class, scan)).isTrue();
            jdbc.update("UPDATE discovery_scan SET retry_at=now() WHERE id=?", scan);
            service.runOnePage();
            store.commitPage(expired, new Page(List.of(entry(4)), null));
            service.runOnePage();
            assertThat(service.preview(scan, 1, 1).items()).extracting("projectId")
                    .containsExactly(entry(2).projectId());
            var transactions = new TransactionTemplate(tx);
            transactions.executeWithoutResult(status -> store.requireImportable(scan));
            service.enable(subscription, false);
            assertThatThrownBy(() -> service.scan(subscription)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> store.requireImportable(scan)))
                    .isInstanceOf(ResponseStatusException.class);
            service.enable(subscription, true);
            for (var bad : List.of(new Page(List.of(entry(1)), null, 2L),
                    new Page(List.of(entry(2)), null, 3L), new Page(List.of(), null),
                    new Page(List.of(entry(2)), "2"))) {
                var next = service.scan(subscription);
                when(client.list(namespace, "2", 50)).thenReturn(bad);
                service.runOnePage();
                service.runOnePage();
                var preview = service.preview(next, 0, 50);
                assertThat(preview.failureCode()).isEqualTo("MALFORMED_RESPONSE");
                assertThat(preview.total()).isOne();
                assertThat(preview.items()).hasSize(1);
                assertThat(preview.importable()).isFalse();
            }
            jdbc.update("UPDATE discovery_subscription SET next_due_at=now() WHERE id=?", subscription);
            service.scheduleDue();
            when(access.isAdmin(actor)).thenReturn(false);
            assertThat(service.runOnePage()).isTrue();
            assertThat(service.subscriptions().stream().filter(sub -> sub.id().equals(subscription))
                    .findFirst().orElseThrow().failureCode()).isEqualTo("ACCESS_DENIED");
        } finally {
            jdbc.update("DELETE FROM discovery_subscription WHERE namespace=?", namespace);
            jdbc.update("DELETE FROM access_principal WHERE id=?", actor);
        }
    }

    private final long base = UUID.randomUUID().getLeastSignificantBits() & 0x3fffffffffffffffL;

    private String name(int i) {
        return "source-" + (base + i);
    }

    private Entry entry(int i) {
        return new Entry(base + i, "org/" + name(i), "https://example.org/org/" + name(i) + ".git",
                "main", i == 4, i == 5, i == 6);
    }

    private List<Long> counts(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT count(*) FROM registered_service UNION ALL SELECT count(*) FROM indexing_job",
                Long.class);
    }
}
