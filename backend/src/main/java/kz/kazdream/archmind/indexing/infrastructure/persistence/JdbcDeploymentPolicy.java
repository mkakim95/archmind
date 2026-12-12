package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reconcile configured roles before workers or readers can observe the old publication. */
@Component
public class JdbcDeploymentPolicy implements SmartInitializingSingleton {
    private final JdbcClient jdbc;
    private final IndexingJobRepository jobs;
    private final EnvironmentProperties properties;

    public JdbcDeploymentPolicy(JdbcClient jdbc, IndexingJobRepository jobs, EnvironmentProperties properties) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void afterSingletonsInstantiated() {
        var sources = jdbc.sql("""
                SELECT c.service_id, c.indexed_branch_id, c.provider, c.provider_project_id, c.deployment_only,
                       b.name, b.head_commit_sha, s.status = 'ACTIVE' AND b.status = 'ACTIVE' AS active
                FROM service_catalog_entry c JOIN registered_service s ON s.id = c.service_id
                JOIN repository_branch b ON b.id = c.indexed_branch_id
                ORDER BY c.service_id FOR NO KEY UPDATE OF c, b
                """).query((rs, i) -> new Source(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        SourceProvider.of(rs.getString(3)), rs.getLong(4), rs.getBoolean(5),
                        rs.getString(6), rs.getString(7), rs.getBoolean(8))).list();
        for (var source : sources) {
            boolean deployment = properties.deploymentOnly(source.provider(), source.project());
            if (source.deployment() == deployment) continue;
            jdbc.sql("""
                    UPDATE service_catalog_entry SET deployment_only = ?, last_indexed_commit = NULL,
                           last_indexing_status = 'FAILED', technology_profile_commit_id = NULL,
                           language = NULL, framework = NULL, framework_version = NULL, build_tool = NULL,
                           publication_generation = publication_generation + 1, updated_at = now()
                    WHERE service_id = ?
                    """).params(deployment, source.service()).update();
            // Fence an old worker even if it has already staged the entire snapshot.
            jdbc.sql("""
                    UPDATE indexing_job j
                    SET status = CASE WHEN cancel_requested_at IS NULL THEN 'ACCEPTED' ELSE 'CANCELLED' END,
                           claim_token = NULL, claim_at = NULL,
                           heartbeat_at = NULL, available_at = now(), updated_at = now()
                    FROM indexed_commit i WHERE i.id = j.indexed_commit_id AND i.branch_id = ?
                      AND j.status = 'RUNNING'
                    """).param(source.branch()).update();
            jdbc.sql("""
                    DELETE FROM index_stage stage USING indexing_job j, indexed_commit i
                    WHERE stage.job_id = j.id AND j.indexed_commit_id = i.id AND i.branch_id = ?
                    """).param(source.branch()).update();
            if (source.active() && source.head() != null) {
                jobs.accept(new IndexingJobRequest(source.service(), source.provider(), source.project(),
                        source.name(), source.head(), source.head(), IndexingJobType.FULL, IndexingTrigger.MANUAL,
                        null, null), Instant.now());
            }
        }
    }

    private record Source(UUID service, UUID branch, SourceProvider provider, long project,
                          boolean deployment, String name, String head, boolean active) {}
}
