package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcArchitectureReconciliationQueue
        implements ArchitectureReconciliationRequestPort {

    private final JdbcClient jdbc;

    public JdbcArchitectureReconciliationQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void request(UUID serviceId, UUID indexedCommitId, String reason) {
        if (serviceId == null || indexedCommitId == null || reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("architecture reconciliation request is invalid");
        }
        RequestTarget target = jdbc.sql("""
                        SELECT indexed.id AS indexed_commit_id,
                               frontier.indexed_commit_id AS frontier_commit_id,
                               COALESCE(frontier.requested_generation, 0) AS requested_generation,
                               frontier.status AS frontier_status
                        FROM service_catalog_entry catalog
                        JOIN indexed_commit indexed
                          ON indexed.service_id = catalog.service_id
                         AND indexed.commit_sha = catalog.last_indexed_commit
                        LEFT JOIN architecture_projection_frontier frontier
                          ON frontier.service_id = catalog.service_id
                        WHERE catalog.service_id = :serviceId
                          AND indexed.id = :commitId
                          AND catalog.last_indexing_status = 'SUCCEEDED'
                        FOR UPDATE OF catalog
                        """)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .query((rs, rowNumber) -> new RequestTarget(
                        rs.getObject("indexed_commit_id", UUID.class),
                        rs.getObject("frontier_commit_id", UUID.class),
                        rs.getLong("requested_generation"),
                        rs.getString("frontier_status")))
                .optional()
                .orElseThrow(() -> new IllegalStateException(
                        "reconciliation commit is not the catalog frontier"));

        if (indexedCommitId.equals(target.frontierCommitId())
                && "PENDING".equals(target.frontierStatus())
                && hasLiveJob(serviceId, target.requestedGeneration())) {
            return;
        }

        long generation = Math.addExact(target.requestedGeneration(), 1);
        jdbc.sql("""
                        INSERT INTO architecture_projection_frontier (
                            service_id, indexed_commit_id, requested_generation,
                            completed_generation, status, analysis_contract_version,
                            resolver_set_version, last_error, requested_at, completed_at, updated_at
                        ) VALUES (
                            :serviceId, :commitId, :generation,
                            0, 'PENDING', NULL,
                            NULL, NULL, CURRENT_TIMESTAMP, NULL, CURRENT_TIMESTAMP
                        )
                        ON CONFLICT (service_id) DO UPDATE
                        SET indexed_commit_id = EXCLUDED.indexed_commit_id,
                            requested_generation = EXCLUDED.requested_generation,
                            status = 'PENDING',
                            last_error = NULL,
                            requested_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        """)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .param("generation", generation)
                .update();
        jdbc.sql("""
                        INSERT INTO architecture_reconciliation_job (
                            id, service_id, indexed_commit_id, generation,
                            status, attempt_count, available_at, reason,
                            created_at, updated_at
                        ) VALUES (
                            :id, :serviceId, :commitId, :generation,
                            'PENDING', 0, CURRENT_TIMESTAMP, :reason,
                            CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                        )
                        """)
                .param("id", UUID.randomUUID())
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .param("generation", generation)
                .param("reason", trim(reason, 160))
                .update();
    }

    @Override
    @Transactional
    public void requestAffectedBy(UUID changedServiceId, String reason) {
        if (changedServiceId == null || reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("architecture reconciliation fanout is invalid");
        }
        List<RefreshCandidate> candidates = jdbc.sql("""
                        SELECT catalog.service_id, indexed.id AS indexed_commit_id
                        FROM service_catalog_entry catalog
                        JOIN registered_service service
                          ON service.id = catalog.service_id AND service.status = 'ACTIVE'
                        JOIN indexed_commit indexed
                          ON indexed.service_id = catalog.service_id
                         AND indexed.commit_sha = catalog.last_indexed_commit
                        WHERE catalog.last_indexing_status = 'SUCCEEDED'
                          AND catalog.service_id <> :changedServiceId
                          AND EXISTS (
                              SELECT 1
                              FROM service_resource_interaction interaction
                              JOIN canonical_architecture_resource resource
                                ON resource.id = interaction.resource_id
                              WHERE interaction.service_id = catalog.service_id
                                AND (
                                    interaction.status = 'UNRESOLVED'
                                    OR (
                                        interaction.status = 'CONFIRMED'
                                        AND resource.namespace_key = CAST(:changedServiceId AS text)
                                    )
                                )
                          )
                        ORDER BY catalog.service_id
                        """)
                .param("changedServiceId", changedServiceId)
                .query((rs, rowNumber) -> new RefreshCandidate(
                        rs.getObject("service_id", UUID.class),
                        rs.getObject("indexed_commit_id", UUID.class)))
                .list();
        for (RefreshCandidate candidate : candidates) {
            request(candidate.serviceId(), candidate.indexedCommitId(), reason);
        }
    }

    private boolean hasLiveJob(UUID serviceId, long generation) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM architecture_reconciliation_job
                            WHERE service_id = :serviceId
                              AND generation = :generation
                              AND status IN ('PENDING', 'RUNNING', 'RETRY')
                        )
                        """)
                .param("serviceId", serviceId)
                .param("generation", generation)
                .query(Boolean.class)
                .single();
    }

    private static String trim(String value, int limit) {
        String normalized = value == null || value.isBlank() ? "Unspecified failure" : value.strip();
        return normalized.length() <= limit ? normalized : normalized.substring(0, limit);
    }

    private record RequestTarget(
            UUID indexedCommitId,
            UUID frontierCommitId,
            long requestedGeneration,
            String frontierStatus) {}

    private record RefreshCandidate(UUID serviceId, UUID indexedCommitId) {}
}
