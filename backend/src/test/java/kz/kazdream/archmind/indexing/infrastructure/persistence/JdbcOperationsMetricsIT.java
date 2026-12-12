package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.linking.infrastructure.persistence.ProjectionFixture;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcArchitectureReconciliationQueue;
import kz.kazdream.archmind.operations.infrastructure.OperationsSampler;
import org.junit.jupiter.api.Test;

class JdbcOperationsMetricsIT extends IndexDatabase {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationsSampler sampler = new OperationsSampler(registry, jdbc, true);

    @Test
    void samplesOnlyClaimableWorkAndNeverQueriesOnScrape() {
        tx.execute(s -> jobs.accept(incremental(A, B), Instant.now().minusSeconds(310)));
        tx.execute(s -> jobs.accept(incremental(B, "c".repeat(40)), Instant.now()));
        assertThat(gauge("operations.sample.age.seconds")).isInfinite();
        assertThat(gauge("index.queue.depth")).isNaN();
        sampler.sample();
        assertThat(gauge("index.queue.depth")).isOne();
        assertThat(gauge("index.queue.oldest.seconds")).isGreaterThan(300);
        assertThat(gauge("vector.backlog")).isEqualTo(3);
        assertThat(gauge("head.unavailable")).isOne();
        claim();
        assertThat(gauge("index.queue.depth")).isOne();
        jdbc.sql("UPDATE indexing_job SET heartbeat_at = now() - interval '1 hour' WHERE status = 'RUNNING'").update();
        sampler.sample();
        assertThat(gauge("index.queue.depth")).isZero();
        assertThat(gauge("index.leases.expired")).isOne();
        var sampled = gauge("operations.sample.timestamp.seconds");
        jdbc.sql("ALTER TABLE branch_head_check RENAME COLUMN observed_at TO unavailable_time").update();
        sampler.sample();
        assertThat(gauge("operations.sample.timestamp.seconds")).isEqualTo(sampled);
        assertThat(gauge("index.leases.expired")).isOne();
    }

    @Test
    void oneAndOneHundredServicesHaveIdenticalSeries() {
        sampler.sample();
        var before = registry.getMeters().stream().map(m -> m.getId()).toList();
        jdbc.sql("""
                DO $$
                DECLARE
                    s uuid; repo uuid; branch uuid; label text;
                BEGIN
                    FOR n IN 2..100 LOOP
                        s := gen_random_uuid(); repo := gen_random_uuid(); branch := gen_random_uuid();
                        label := 'service-' || n;
                        INSERT INTO registered_service(id, stable_key, display_name) VALUES (s, label, label);
                        INSERT INTO source_repository(id, service_id, stable_key, display_name, provider, remote_uri)
                            VALUES (repo, s, label, label, 'GITHUB', 'https://github.example/team/' || label);
                        INSERT INTO repository_branch(id, repository_id, name) VALUES (branch, repo, 'main');
                        INSERT INTO service_catalog_entry(service_id, repository_id, indexed_branch_id, provider,
                            provider_project_id) VALUES (s, repo, branch, 'GITHUB', n);
                    END LOOP;
                END $$;
                """).update();
        sampler.sample();
        assertThat(gauge("head.unavailable")).isEqualTo(100);
        assertThat(registry.getMeters()).extracting(m -> m.getId()).containsExactlyInAnyOrderElementsOf(before);
        assertThat(before).allMatch(id -> id.getTags().isEmpty());
    }

    @Test
    void projectionLatencyCountsFirstReadinessAfterEachPublicationIncludingSameSha() {
        var queue = new JdbcArchitectureReconciliationQueue(jdbc);
        var projections = ProjectionFixture.store(db);
        var commit = jdbc.sql("SELECT id FROM indexed_commit").query(UUID.class).single();
        var contract = jdbc.sql("SELECT * FROM architecture_projection_contract").query().singleRow();
        Metrics.addRegistry(registry);
        try {
            for (int generation = 1; generation <= 3; generation++) {
                if (generation == 3) {
                    jdbc.sql("UPDATE service_catalog_entry SET publication_generation = publication_generation + 1").update();
                    jdbc.sql("UPDATE indexed_commit SET completed_at = now()").update();
                }
                int current = generation;
                tx.executeWithoutResult(s -> queue.request(service, commit, "test"));
                tx.executeWithoutResult(s -> assertThat(projections.replace(service, commit, current,
                        (Integer) contract.get("analysis_contract_version"),
                        (String) contract.get("resolver_set_version"), List.of())).isTrue());
                assertThat(registry.get("archmind.projection.ready").timer().count()).isEqualTo(current == 3 ? 2 : 1);
            }
        } finally {
            Metrics.removeRegistry(registry);
        }
    }

    private double gauge(String suffix) {
        return registry.get("archmind." + suffix).gauge().value();
    }
}
