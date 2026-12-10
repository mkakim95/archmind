package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.out.IndexingSourceLifecyclePort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcIndexingSourceLifecycle implements IndexingSourceLifecyclePort {

    private final JdbcClient jdbc;

    public JdbcIndexingSourceLifecycle(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasActiveJobs(UUID branchId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM indexing_job job
                            JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                            WHERE indexed.branch_id = :branchId
                              AND job.status IN ('RUNNING', 'EMBEDDING_PENDING')
                        )
                        """)
                .param("branchId", branchId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public void supersedeQueuedJobs(UUID branchId, Instant supersededAt) {
        jdbc.sql("""
                        WITH superseded AS (
                            UPDATE indexing_job job
                            SET status = 'SUPERSEDED',
                                finished_at = :at,
                                claim_at = NULL,
                                heartbeat_at = NULL,
                                last_error = 'SUPERSEDED_BY_SOURCE_RECONFIGURATION',
                                updated_at = :at
                            FROM indexed_commit indexed
                            WHERE job.indexed_commit_id = indexed.id
                              AND indexed.branch_id = :branchId
                              AND job.status IN ('ACCEPTED', 'RETRYABLE')
                            RETURNING job.indexed_commit_id
                        )
                        UPDATE indexed_commit indexed
                        SET status = 'RETIRED',
                            completed_at = :at,
                            last_error = 'SUPERSEDED_BY_SOURCE_RECONFIGURATION',
                            updated_at = :at
                        WHERE indexed.id IN (SELECT indexed_commit_id FROM superseded)
                        """)
                .param("at", databaseTime(supersededAt))
                .param("branchId", branchId)
                .update();
    }

    @Override
    public void retireIndexedFiles(UUID serviceId, UUID repositoryId, Instant retiredAt) {
        jdbc.sql("""
                        UPDATE indexed_file
                        SET status = 'RETIRED', retired_at = :at, updated_at = :at
                        WHERE service_id = :serviceId
                          AND repository_id = :repositoryId
                          AND retired_at IS NULL
                        """)
                .param("at", databaseTime(retiredAt))
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .update();
    }

    private static OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
