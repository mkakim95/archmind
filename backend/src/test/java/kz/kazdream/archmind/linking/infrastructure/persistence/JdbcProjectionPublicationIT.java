package kz.kazdream.archmind.linking.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class JdbcProjectionPublicationIT {
    private final DriverManagerDataSource db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
            System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
    private final JdbcClient jdbc = JdbcClient.create(db);
    private final JdbcArchitectureReconciliationQueue queue = new JdbcArchitectureReconciliationQueue(jdbc);
    private final JdbcArchitectureReconciliationJobStore jobs = new JdbcArchitectureReconciliationJobStore(jdbc);
    private final JdbcProjectionReadinessQueryAdapter readiness = new JdbcProjectionReadinessQueryAdapter(jdbc);
    private final JdbcArchitectureProjectionStore projections = new JdbcArchitectureProjectionStore(
            jdbc, new JdbcTemplate(db), new ObjectMapper(), new CanonicalResourceOrphanCleaner(jdbc));

    @Test
    void sameCommitRepublicationInvalidatesReadyAndInFlightProjection() throws Exception {
        inFixture(() -> {
            var source = service("source-service");
            queue.request(source.id(), source.commit(), "initial");
            assertThat(publish(claim())).isTrue();
            assertThat(readiness.aggregate(Set.of(source.id()))).isEqualTo(ProjectionAvailability.READY);

            advance(source);
            assertThat(readiness.aggregate(Set.of(source.id()))).isEqualTo(ProjectionAvailability.PENDING);
            queue.request(source.id(), source.commit(), "refresh");
            var stale = claim();
            advance(source);
            queue.request(source.id(), source.commit(), "refresh again");
            assertThat(publish(stale)).isFalse();
            var current = claim();
            assertThat(current.generation()).isGreaterThan(stale.generation());
            assertThat(publish(current)).isTrue();
            assertThat(readiness.aggregate(Set.of(source.id()))).isEqualTo(ProjectionAvailability.READY);
        });
    }

    @Test
    void unclaimedPeerRequestAlreadySeesTheNextPublication() throws Exception {
        inFixture(() -> {
            var consumer = service("consumer-service");
            var source = service("source-service");
            queue.request(consumer.id(), consumer.commit(), "first projection");
            advance(source);
            queue.requestAffectedBy(source.id(), "source republished");
            var job = claim();
            assertThat(job.serviceId()).isEqualTo(consumer.id());
            assertThat(job.generation()).isEqualTo(1);
            assertThat(publish(job)).isTrue();
            assertThat(readiness.aggregate(Set.of(consumer.id()))).isEqualTo(ProjectionAvailability.READY);
        });
    }

    @Test
    void firstPeerResolutionCannotPublishAfterItsInputsChange() throws Exception {
        inFixture(() -> {
            var consumer = service("consumer-service");
            var source = service("source-service");
            queue.request(consumer.id(), consumer.commit(), "first projection");
            var stale = claim();
            // No previous interactions exist yet to identify a dependency on the source.
            advance(source);
            queue.requestAffectedBy(source.id(), "source republished");
            assertThat(publish(stale)).isFalse();
            var current = claim();
            assertThat(current.serviceId()).isEqualTo(consumer.id());
            assertThat(current.generation()).isGreaterThan(stale.generation());
            assertThat(publish(current)).isTrue();
            assertThat(readiness.aggregate(Set.of(consumer.id()))).isEqualTo(ProjectionAvailability.READY);
        });
    }

    @Test
    void identicalShaOnAReplacementBranchCannotReuseOriginalEvidence() throws Exception {
        inFixture(() -> {
            var source = service("source-service");
            queue.request(source.id(), source.commit(), "initial");
            assertThat(publish(claim())).isTrue();
            UUID branch = jdbc.sql("""
                    INSERT INTO repository_branch(id,repository_id,name)
                    SELECT gen_random_uuid(),repository_id,'other' FROM service_catalog_entry WHERE service_id=:id
                    RETURNING id
                    """).param("id", source.id()).query(UUID.class).single();
            UUID revision = jdbc.sql("""
                    INSERT INTO indexed_commit(id,service_id,repository_id,branch_id,commit_id,commit_sha,status,completed_at)
                    SELECT gen_random_uuid(),service_id,repository_id,:branch,commit_id,commit_sha,'SUCCEEDED',now()
                    FROM indexed_commit WHERE id=:id RETURNING id
                    """).param("branch", branch).param("id", source.commit()).query(UUID.class).single();
            jdbc.sql("UPDATE service_catalog_entry SET indexed_branch_id=:branch WHERE service_id=:id")
                    .param("branch", branch).param("id", source.id()).update();
            assertThat(readiness.status(source.id()).indexedCommitSha()).isNull();
            assertThat(jdbc.sql("SELECT id FROM active_evidence WHERE service_id=:id")
                    .param("id", source.id()).query(UUID.class).list()).isEmpty();
            queue.request(source.id(), revision, "new branch");
            assertThat(publish(claim())).isTrue();
            assertThat(readiness.status(source.id()).indexedCommitSha()).isEqualTo("a".repeat(40));
        });
    }

    @Test
    void disabledServicesLoseFactsAndCannotFinishAnOldProjection() throws Exception {
        inFixture(() -> {
            var source = service("source-service");
            queue.request(source.id(), source.commit(), "initial");
            var stale = claim();
            jdbc.sql("UPDATE registered_service SET status='DISABLED' WHERE id=:id")
                    .param("id", source.id()).update();
            assertThat(readiness.aggregate(Set.of(source.id()))).isEqualTo(ProjectionAvailability.NOT_BUILT);
            assertThat(readiness.status(source.id()).indexedCommitSha()).isNull();
            assertThat(publish(stale)).isFalse();
            assertThat(jdbc.sql("SELECT id FROM active_evidence WHERE service_id=:id")
                    .param("id", source.id()).query(UUID.class).list()).isEmpty();
        });
    }

    private void inFixture(Runnable test) throws Exception {
        String fixture = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(fixture).update();
            test.run();
        });
    }

    private Service service(String name) {
        return jdbc.sql("""
                SELECT s.id, i.id AS revision FROM registered_service s JOIN indexed_commit i ON i.service_id=s.id
                WHERE s.display_name=:name
                """).param("name", name).query((rs, row) ->
                new Service(rs.getObject("id", UUID.class), rs.getObject("revision", UUID.class))).single();
    }

    private void advance(Service service) {
        jdbc.sql("UPDATE service_catalog_entry SET publication_generation=publication_generation+1 WHERE service_id=:id")
                .param("id", service.id()).update();
    }

    private ArchitectureReconciliationJob claim() {
        return jobs.claimNext(Instant.now().plusSeconds(60), Instant.EPOCH).orElseThrow();
    }

    private boolean publish(ArchitectureReconciliationJob job) {
        var contract = jdbc.sql("SELECT analysis_contract_version, resolver_set_version FROM architecture_projection_contract")
                .query().singleRow();
        return projections.replace(job.serviceId(), job.indexedCommitId(), job.generation(),
                (Integer) contract.get("analysis_contract_version"), (String) contract.get("resolver_set_version"), List.of());
    }

    private record Service(UUID id, UUID commit) {}
}
