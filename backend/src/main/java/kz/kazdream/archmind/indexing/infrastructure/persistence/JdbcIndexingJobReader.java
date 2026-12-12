package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository.BranchPosition;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingJobReader {

    private static final String SELECT_JOB = """
            SELECT j.id, j.indexed_commit_id, j.idempotency_key, j.job_type,
                   j.trigger_type, j.status, j.before_commit_sha, j.attempt_count,
                   j.total_files, j.processed_files, j.skipped_files,
                   j.deleted_files, j.failed_files, j.excluded_files,
                   j.context_total_files, j.context_read_files,
                   j.created_at, j.started_at,
                   j.finished_at, j.claim_at, j.heartbeat_at, j.available_at,
                   j.cancel_requested_at, j.claim_token,
                   j.last_error, j.failure_detail, j.provider, j.provider_project_id,
                   j.repository_url AS remote_uri, j.branch_name, ic.service_id,
                   ic.repository_id, ic.branch_id, ic.commit_sha
            FROM indexing_job j
            JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
            """;

    private static final RowMapper<IndexingJob> JOB_MAPPER = JdbcIndexingJobReader::mapJob;

    private final JdbcClient jdbc;

    JdbcIndexingJobReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    BranchPosition observeBranch(UUID serviceId, String eventTarget) {
        return jdbc.sql("""
                SELECT b.id, b.head_commit_sha, c.publication_generation,
                    (WITH RECURSIVE work AS (
                         SELECT ic.commit_sha, j.before_commit_sha, j.created_at, j.id
                         FROM indexing_job j JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
                         WHERE ic.branch_id = b.id AND j.status IN ('ACCEPTED', 'RETRYABLE', 'RUNNING')
                           AND j.cancel_requested_at IS NULL
                     ), reachable(sha) AS (
                         SELECT commit_sha FROM work WHERE before_commit_sha IS NOT DISTINCT FROM b.head_commit_sha
                         UNION
                         SELECT w.commit_sha FROM work w JOIN reachable r ON r.sha = w.before_commit_sha
                     )
                     SELECT commit_sha FROM work WHERE commit_sha IN (SELECT sha FROM reachable)
                     ORDER BY created_at DESC, id DESC LIMIT 1) AS pending,
                    EXISTS (SELECT 1 FROM indexed_commit ic
                            WHERE ic.branch_id = b.id AND ic.commit_sha = :target) AS known
                FROM service_catalog_entry c JOIN repository_branch b ON b.id = c.indexed_branch_id
                WHERE c.service_id = :service
                """).param("service", serviceId).param("target", eventTarget)
                .query((rs, row) -> new BranchPosition(rs.getObject("id", UUID.class),
                        rs.getString("head_commit_sha"), rs.getString("pending"),
                        rs.getLong("publication_generation"), eventTarget, rs.getBoolean("known"))).single();
    }

    boolean lockIfCurrent(UUID serviceId, BranchPosition observed) {
        // Use a fresh statement after acquiring locks so a concurrent enqueue is visible too.
        jdbc.sql("""
                SELECT b.id FROM service_catalog_entry c JOIN repository_branch b ON b.id = c.indexed_branch_id
                WHERE c.service_id = :service FOR NO KEY UPDATE OF c, b
                """).param("service", serviceId).query(UUID.class).single();
        return observed.equals(observeBranch(serviceId, observed.eventTarget()));
    }

    boolean isLatestJob(UUID jobId) {
        return jdbc.sql("""
                        SELECT NOT EXISTS (
                            SELECT 1
                            FROM indexing_job target
                            JOIN indexed_commit target_commit
                              ON target_commit.id = target.indexed_commit_id
                            JOIN indexing_job newer
                              ON (newer.created_at, newer.id) > (target.created_at, target.id)
                            JOIN indexed_commit newer_commit
                              ON newer_commit.id = newer.indexed_commit_id
                             AND newer_commit.repository_id = target_commit.repository_id
                             AND newer_commit.branch_id = target_commit.branch_id
                            WHERE target.id = :jobId
                              AND newer.status <> 'SUPERSEDED'
                        )
                        """)
                .param("jobId", jobId)
                .query(Boolean.class)
                .single();
    }

    Optional<IndexingJob> findById(UUID jobId) {
        return jdbc.sql(SELECT_JOB + " WHERE j.id = :jobId")
                .param("jobId", jobId)
                .query(JOB_MAPPER)
                .optional();
    }

    List<IndexingJob> findRecent(UUID serviceId, int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        return jdbc.sql(SELECT_JOB
                        + " WHERE ic.service_id = :serviceId ORDER BY j.created_at DESC, j.id DESC LIMIT :limit")
                .param("serviceId", serviceId)
                .param("limit", limit)
                .query(JOB_MAPPER)
                .list();
    }

    /**
     * Every unfinished job across the catalog.
     *
     * <p>A catalog page watching an index needs one answer for all of its services, not one request
     * per service. The status filter matches the partial index on actionable jobs, so the query
     * stays proportional to the work in flight rather than to the size of the catalog.
     */
    List<IndexingJob> findActive(int limit) {
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        return jdbc.sql(SELECT_JOB
                        + """
                         WHERE j.status IN ('ACCEPTED', 'RUNNING', 'RETRYABLE')
                         ORDER BY j.created_at DESC, j.id DESC
                         LIMIT :limit
                        """)
                .param("limit", limit)
                .query(JOB_MAPPER)
                .list();
    }

    Optional<IndexingJob> findByIdempotencyKey(String idempotencyKey) {
        return jdbc.sql(SELECT_JOB + " WHERE j.idempotency_key = :idempotencyKey")
                .param("idempotencyKey", idempotencyKey)
                .query(JOB_MAPPER)
                .optional();
    }

    private static IndexingJob mapJob(ResultSet rs, int rowNumber) throws SQLException {
        return new IndexingJob(
                rs.getObject("id", UUID.class),
                rs.getObject("indexed_commit_id", UUID.class),
                rs.getObject("service_id", UUID.class),
                rs.getObject("repository_id", UUID.class),
                rs.getObject("branch_id", UUID.class),
                SourceProvider.valueOf(rs.getString("provider")),
                rs.getLong("provider_project_id"),
                rs.getString("remote_uri"),
                rs.getString("branch_name"),
                rs.getString("commit_sha"),
                rs.getString("before_commit_sha"),
                rs.getString("idempotency_key"),
                IndexingJobType.valueOf(rs.getString("job_type")),
                IndexingTrigger.valueOf(rs.getString("trigger_type")),
                IndexingJobStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"),
                rs.getInt("total_files"),
                rs.getInt("processed_files"),
                rs.getInt("skipped_files"),
                rs.getInt("deleted_files"),
                rs.getInt("failed_files"),
                rs.getInt("excluded_files"),
                rs.getInt("context_total_files"),
                rs.getInt("context_read_files"),
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                instant(rs, "claim_at"),
                instant(rs, "heartbeat_at"),
                instant(rs, "available_at"),
                instant(rs, "cancel_requested_at"),
                rs.getString("last_error"),
                rs.getString("failure_detail"),
                rs.getObject("claim_token", UUID.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
