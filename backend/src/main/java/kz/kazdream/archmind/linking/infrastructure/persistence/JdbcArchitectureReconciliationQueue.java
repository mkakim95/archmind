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
        lockRequests();
        enqueue(serviceId, indexedCommitId, reason, false);
    }

    private void enqueue(UUID serviceId, UUID indexedCommitId, String reason, boolean peerChanged) {
        RequestTarget target = jdbc.sql("""
                        SELECT published.publication_generation,
                               frontier.publication_generation AS frontier_publication,
                               frontier.indexed_commit_id AS frontier_commit_id,
                               COALESCE(frontier.requested_generation, 0) AS requested_generation,
                               frontier.status AS frontier_status, catalog.deployment_only
                        FROM published_service_revision published
                        JOIN service_catalog_entry catalog ON catalog.service_id = published.service_id
                        LEFT JOIN architecture_projection_frontier frontier
                          ON frontier.service_id = published.service_id
                        WHERE published.service_id = :serviceId
                          AND published.indexed_commit_id = :commitId
                        """)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .query((rs, rowNumber) -> new RequestTarget(
                        rs.getLong("publication_generation"),
                        rs.getLong("frontier_publication"),
                        rs.getObject("frontier_commit_id", UUID.class),
                        rs.getLong("requested_generation"),
                        rs.getString("frontier_status"), rs.getBoolean("deployment_only")))
                .optional()
                .orElseThrow(() -> new IllegalStateException(
                        "reconciliation commit is not the catalog frontier"));

        if (target.deploymentOnly()) return;
        if (target.publication() == target.frontierPublication()
                && indexedCommitId.equals(target.frontierCommitId())
                && "PENDING".equals(target.frontierStatus())
                && canReuseJob(serviceId, target.requestedGeneration(), peerChanged)) {
            return;
        }

        long generation = Math.addExact(target.requestedGeneration(), 1);
        jdbc.sql("""
                        UPDATE architecture_reconciliation_job
                        SET status = 'SUPERSEDED', finished_at = CURRENT_TIMESTAMP,
                            last_error = 'Projection inputs changed', updated_at = CURRENT_TIMESTAMP
                        WHERE service_id = :serviceId AND generation = :generation
                          AND status IN ('PENDING', 'RUNNING', 'RETRY')
                        """)
                .param("serviceId", serviceId)
                .param("generation", target.requestedGeneration())
                .update();
        jdbc.sql("""
                        INSERT INTO architecture_projection_frontier (
                            service_id, indexed_commit_id, publication_generation, requested_generation,
                            completed_generation, status, analysis_contract_version,
                            resolver_set_version, last_error, requested_at, completed_at, updated_at
                        ) VALUES (
                            :serviceId, :commitId, :publication, :generation,
                            0, 'PENDING', NULL,
                            NULL, NULL, CURRENT_TIMESTAMP, NULL, CURRENT_TIMESTAMP
                        )
                        ON CONFLICT (service_id) DO UPDATE
                        SET indexed_commit_id = EXCLUDED.indexed_commit_id,
                            publication_generation = EXCLUDED.publication_generation,
                            requested_generation = EXCLUDED.requested_generation,
                            status = 'PENDING',
                            last_error = NULL,
                            requested_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        """)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .param("publication", target.publication())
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
        lockRequests();
        // A running resolver may be building its first set of interactions. Its previous
        // rows cannot tell us which peers it is reading. Fence every such calculation.
        List<RefreshCandidate> candidates = jdbc.sql("""
                        SELECT published.service_id, published.indexed_commit_id
                        FROM published_application_revision published
                        JOIN architecture_projection_frontier frontier ON frontier.service_id = published.service_id
                        WHERE published.service_id <> :changedServiceId
                          AND frontier.status <> 'REINDEX_REQUIRED'
                          AND (frontier.status = 'PENDING' OR EXISTS (
                              SELECT 1
                              FROM service_resource_interaction interaction
                              JOIN canonical_architecture_resource resource
                                ON resource.id = interaction.resource_id
                              WHERE interaction.service_id = published.service_id
                                AND (
                                    interaction.status = 'UNRESOLVED'
                                    OR resource.namespace_key = CAST(:changedServiceId AS text)
                                    OR EXISTS (
                                        SELECT 1 FROM service_resource_interaction_evidence support
                                        JOIN evidence e ON e.id = support.evidence_id
                                        WHERE support.interaction_id = interaction.id
                                          AND e.service_id = :changedServiceId
                                    )
                                )
                          ))
                        ORDER BY published.service_id
                        """)
                .param("changedServiceId", changedServiceId)
                .query((rs, rowNumber) -> new RefreshCandidate(
                        rs.getObject("service_id", UUID.class),
                        rs.getObject("indexed_commit_id", UUID.class)))
                .list();
        for (RefreshCandidate candidate : candidates) {
            enqueue(candidate.serviceId(), candidate.indexedCommitId(), reason, true);
        }
    }

    private void lockRequests() {
        // Serialize generation allocation and peer selection without locking another
        // publisher's catalog row. No resolver work takes place under this lock.
        jdbc.sql("SELECT id FROM architecture_projection_contract WHERE id = 1 FOR UPDATE")
                .query(Integer.class).single();
    }

    private boolean canReuseJob(UUID serviceId, long generation, boolean peerChanged) {
        // Keep a queued job unclaimable until the new facts commit. A worker that
        // already started reading peer facts must instead lose its generation.
        return jdbc.sql("""
                        SELECT status FROM architecture_reconciliation_job
                        WHERE service_id = :serviceId AND generation = :generation
                          AND status IN ('PENDING', 'RUNNING', 'RETRY')
                        FOR UPDATE
                        """)
                .param("serviceId", serviceId)
                .param("generation", generation)
                .query(String.class)
                .optional()
                .filter(status -> !peerChanged || !status.equals("RUNNING"))
                .isPresent();
    }

    private static String trim(String value, int limit) {
        String normalized = value == null || value.isBlank() ? "Unspecified failure" : value.strip();
        return normalized.length() <= limit ? normalized : normalized.substring(0, limit);
    }

    private record RequestTarget(
            long publication,
            long frontierPublication,
            UUID frontierCommitId,
            long requestedGeneration,
            String frontierStatus, boolean deploymentOnly) {}

    private record RefreshCandidate(UUID serviceId, UUID indexedCommitId) {}
}
