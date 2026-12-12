package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.domain.IndexingJob.LEGACY_REINDEX_REQUIRED;
import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.LegacyIndexRecoveryStore;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcLegacyIndexRecoveryStore implements LegacyIndexRecoveryStore {

    // A successful analysis after quarantine releases queued descendants, even when a newer
    // webhook suppressed its publication. Acceptance order alone cannot establish write order.
    static final String UNRECOVERED = """
            WITH unrecovered AS (
                SELECT DISTINCT ON (ic.branch_id) ic.branch_id, j.id
                FROM indexing_job j JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
                WHERE (j.last_error = :legacy OR (j.status IN ('CANCELLED', 'FAILED')
                        AND split_part(j.failure_detail, chr(10), 1) = :legacy))
                  AND NOT EXISTS (
                      SELECT 1 FROM indexing_job done
                      JOIN indexed_commit completed ON completed.id = done.indexed_commit_id
                      WHERE completed.branch_id = ic.branch_id
                        AND done.status = 'COMPLETED' AND completed.status = 'SUCCEEDED'
                        AND done.finished_at > j.updated_at
                  )
                ORDER BY ic.branch_id, j.created_at DESC, j.id DESC
            )
            """;

    private final JdbcClient jdbc;

    public JdbcLegacyIndexRecoveryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void quarantine(Instant now) {
        jdbc.sql("""
                WITH legacy AS (
                    SELECT id, updated_at AS pending_at FROM indexing_job
                    WHERE status = 'EMBEDDING_PENDING'
                    FOR UPDATE
                ), failed AS (
                    UPDATE indexing_job j SET status = 'FAILED', last_error = :legacy,
                           failure_detail = NULL, claim_at = NULL, heartbeat_at = NULL,
                           available_at = :at, finished_at = :at, updated_at = :at
                    FROM legacy WHERE j.id = legacy.id
                    RETURNING j.indexed_commit_id, legacy.pending_at
                ), uncertain AS (
                    SELECT DISTINCT ic.id, ic.branch_id
                    FROM failed f JOIN indexed_commit ic ON ic.id = f.indexed_commit_id
                    WHERE NOT EXISTS (
                        SELECT 1 FROM indexing_job done
                        JOIN indexed_commit completed ON completed.id = done.indexed_commit_id
                        JOIN service_catalog_entry c ON c.indexed_branch_id = completed.branch_id
                        JOIN repository_branch b ON b.id = c.indexed_branch_id
                        WHERE completed.branch_id = ic.branch_id
                          AND done.status = 'COMPLETED' AND completed.status = 'SUCCEEDED'
                          AND c.last_indexing_status = 'SUCCEEDED'
                          AND c.last_indexed_commit = completed.commit_sha
                          AND b.head_commit_sha = completed.commit_sha
                          AND done.finished_at > f.pending_at AND completed.completed_at > f.pending_at
                    )
                ), retired AS (
                    UPDATE indexed_commit SET status = 'FAILED', last_error = :legacy,
                           completed_at = :at, updated_at = :at
                    WHERE id IN (SELECT id FROM uncertain)
                )
                UPDATE service_catalog_entry
                SET last_indexing_status = 'FAILED', last_indexed_commit = NULL,
                    technology_profile_commit_id = NULL, language = NULL, framework = NULL,
                    framework_version = NULL, build_tool = NULL, updated_at = :at
                WHERE indexed_branch_id IN (SELECT branch_id FROM uncertain)
                """).param("legacy", LEGACY_REINDEX_REQUIRED).param("at", databaseTime(now)).update();
    }

    @Override
    public Optional<String> unpublishedPredecessor(UUID serviceId) {
        // The branch can advance without a catalog publication when a descendant is queued.
        // Its head is still the predecessor to fence a manual request after that descendant fails.
        return jdbc.sql("""
                SELECT b.head_commit_sha
                FROM service_catalog_entry c
                JOIN repository_branch b ON b.id = c.indexed_branch_id
                WHERE c.service_id = :id AND c.last_indexed_commit IS NULL
                  AND b.status = 'ACTIVE' AND b.head_commit_sha IS NOT NULL
                """).param("id", serviceId)
                .query(String.class).optional();
    }

    @Override
    @Transactional
    public List<CatalogServiceReference> claimDue(Instant now, Instant retryAt) {
        // Reserve a bounded batch by moving available_at. A crash before accepting the pinned
        // request leaves the failed job eligible again after this delay, even after restart.
        return jdbc.sql(UNRECOVERED + """
                , due AS (
                    SELECT marker.id, s.id AS service_id, s.display_name, c.provider,
                           r.remote_uri, c.provider_project_id, b.name, b.head_commit_sha
                    FROM unrecovered marker
                    JOIN indexing_job j ON j.id = marker.id
                    JOIN service_catalog_entry c ON c.indexed_branch_id = marker.branch_id
                    JOIN registered_service s ON s.id = c.service_id
                    JOIN repository_branch b ON b.id = c.indexed_branch_id
                    JOIN source_repository r ON r.id = c.repository_id
                    WHERE s.status = 'ACTIVE' AND b.status = 'ACTIVE'
                      AND c.last_indexed_commit IS NULL
                      AND j.status = 'FAILED' AND j.last_error = :legacy AND j.available_at <= :at
                    ORDER BY j.available_at, j.id
                    FOR UPDATE OF j SKIP LOCKED
                    LIMIT 10
                )
                UPDATE indexing_job j SET available_at = :retryAt
                FROM due WHERE j.id = due.id
                RETURNING due.service_id, due.display_name, due.provider, due.remote_uri,
                          due.provider_project_id, due.name, due.head_commit_sha
                """).param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("at", databaseTime(now)).param("retryAt", databaseTime(retryAt))
                .query((rs, row) -> new CatalogServiceReference(
                        rs.getObject("service_id", UUID.class), rs.getString("display_name"),
                        SourceProvider.valueOf(rs.getString("provider")), rs.getString("remote_uri"),
                        rs.getLong("provider_project_id"), rs.getString("name"), true,
                        rs.getString("head_commit_sha")))
                .list();
    }
}
