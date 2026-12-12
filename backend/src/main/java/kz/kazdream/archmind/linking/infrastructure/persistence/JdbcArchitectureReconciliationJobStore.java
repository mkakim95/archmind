package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import kz.kazdream.archmind.linking.domain.ReconciliationJobStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcArchitectureReconciliationJobStore
        implements ArchitectureReconciliationJobStore {

    private static final int ERROR_LIMIT = 4000;

    private static final RowMapper<ArchitectureReconciliationJob> JOB_MAPPER =
            (rs, rowNumber) -> new ArchitectureReconciliationJob(
                    rs.getObject("id", UUID.class),
                    rs.getObject("service_id", UUID.class),
                    rs.getObject("indexed_commit_id", UUID.class),
                    rs.getLong("generation"),
                    ReconciliationJobStatus.valueOf(rs.getString("status")),
                    rs.getInt("attempt_count"));

    private final JdbcClient jdbc;

    public JdbcArchitectureReconciliationJobStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public Optional<ArchitectureReconciliationJob> claimNext(
            Instant claimedAt, Instant staleBefore) {
        return jdbc.sql("""
                        UPDATE architecture_reconciliation_job
                        SET status = 'RUNNING',
                            attempt_count = attempt_count + 1,
                            claim_at = :claimedAt,
                            heartbeat_at = :claimedAt,
                            last_error = NULL,
                            updated_at = :claimedAt
                        WHERE id = (
                            SELECT job.id
                            FROM architecture_reconciliation_job job
                            JOIN architecture_projection_frontier frontier
                              ON frontier.service_id = job.service_id
                             AND frontier.indexed_commit_id = job.indexed_commit_id
                             AND frontier.requested_generation = job.generation
                             AND frontier.status = 'PENDING'
                            JOIN published_application_revision published
                              ON published.service_id = frontier.service_id
                             AND published.indexed_commit_id = job.indexed_commit_id
                             AND published.publication_generation = frontier.publication_generation
                            WHERE (
                                (job.status IN ('PENDING', 'RETRY') AND job.available_at <= :claimedAt)
                                OR (job.status = 'RUNNING' AND job.heartbeat_at < :staleBefore)
                            )
                            -- Every candidate sorts by the moment it became claimable: a stale
                            -- attempt by its last heartbeat, so a job that keeps expiring moves
                            -- to the back of the queue instead of holding it.
                            ORDER BY CASE WHEN job.status = 'RUNNING'
                                          THEN job.heartbeat_at
                                          ELSE job.available_at
                                     END,
                                     job.created_at, job.id
                            FOR UPDATE OF job SKIP LOCKED
                            LIMIT 1
                        )
                        RETURNING id, service_id, indexed_commit_id, generation, status, attempt_count
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("staleBefore", databaseTime(staleBefore))
                .query(JOB_MAPPER)
                .optional();
    }

    @Override
    @Transactional
    public boolean heartbeat(UUID jobId, int attemptCount, Instant heartbeatAt) {
        int updated = jdbc.sql("""
                        UPDATE architecture_reconciliation_job
                        SET heartbeat_at = :at,
                            updated_at = :at
                        WHERE id = :jobId
                          AND status = 'RUNNING'
                          AND attempt_count = :attemptCount
                        """)
                .param("at", databaseTime(heartbeatAt))
                .param("jobId", jobId)
                .param("attemptCount", attemptCount)
                .update();
        return updated == 1;
    }

    @Override
    @Transactional
    public boolean markCompleted(UUID jobId, int attemptCount, Instant completedAt) {
        return terminal(jobId, attemptCount, "COMPLETED", null, completedAt);
    }

    @Override
    @Transactional
    public boolean markSuperseded(
            UUID jobId, int attemptCount, String reason, Instant completedAt) {
        return terminal(jobId, attemptCount, "SUPERSEDED", requiredError(reason), completedAt);
    }

    @Override
    @Transactional
    public boolean markRetryable(
            UUID jobId,
            int attemptCount,
            String error,
            Instant availableAt,
            Instant transitionedAt) {
        int updated = jdbc.sql("""
                        UPDATE architecture_reconciliation_job
                        SET status = 'RETRY',
                            available_at = :availableAt,
                            last_error = :error,
                            updated_at = :at
                        WHERE id = :jobId
                          AND status = 'RUNNING'
                          AND attempt_count = :attemptCount
                        """)
                .param("availableAt", databaseTime(availableAt))
                .param("error", requiredError(error), Types.VARCHAR)
                .param("at", databaseTime(transitionedAt))
                .param("jobId", jobId)
                .param("attemptCount", attemptCount)
                .update();
        if (updated != 1) {
            return false;
        }
        updateFrontierError(jobId, "PENDING", error, transitionedAt);
        return true;
    }

    @Override
    @Transactional
    public boolean markFailed(
            UUID jobId, int attemptCount, String error, Instant transitionedAt) {
        if (!terminal(jobId, attemptCount, "FAILED", requiredError(error), transitionedAt)) {
            return false;
        }
        updateFrontierError(jobId, "FAILED", error, transitionedAt);
        return true;
    }

    @Override
    @Transactional
    public int recoverLostRequests(Instant requestedAt) {
        // Both statements key on (service_id, generation), the job identity the schema enforces,
        // so every pending frontier is matched by exactly one of them. The revived attempt takes
        // the frontier commit rather than keeping the one it last ran against.
        int revived = jdbc.sql("""
                        UPDATE architecture_reconciliation_job job
                        SET status = 'RETRY',
                            attempt_count = 0,
                            indexed_commit_id = frontier.indexed_commit_id,
                            available_at = :at,
                            finished_at = NULL,
                            last_error = 'Recovered pending projection without a live job',
                            updated_at = :at
                        FROM architecture_projection_frontier frontier
                        WHERE frontier.service_id = job.service_id
                          AND frontier.requested_generation = job.generation
                          AND frontier.status = 'PENDING'
                          AND frontier.indexed_commit_id IS NOT NULL
                          AND job.status IN ('COMPLETED', 'SUPERSEDED', 'FAILED')
                        """)
                .param("at", databaseTime(requestedAt))
                .update();
        int inserted = jdbc.sql("""
                        INSERT INTO architecture_reconciliation_job (
                            id, service_id, indexed_commit_id, generation,
                            status, attempt_count, available_at, reason,
                            created_at, updated_at
                        )
                        SELECT gen_random_uuid(), frontier.service_id, frontier.indexed_commit_id,
                               frontier.requested_generation, 'PENDING', 0, :at,
                               'STARTUP_RECOVERY', :at, :at
                        FROM architecture_projection_frontier frontier
                        WHERE frontier.status = 'PENDING'
                          AND frontier.indexed_commit_id IS NOT NULL
                          AND NOT EXISTS (
                              SELECT 1 FROM architecture_reconciliation_job job
                              WHERE job.service_id = frontier.service_id
                                AND job.generation = frontier.requested_generation
                          )
                        """)
                .param("at", databaseTime(requestedAt))
                .update();
        return revived + inserted;
    }

    @Override
    public List<RefreshCandidate> findResolverRefreshCandidates(
            int analysisContractVersion, String resolverSetVersion) {
        return jdbc.sql("""
                        SELECT frontier.service_id, published.indexed_commit_id
                        FROM architecture_projection_frontier frontier
                        JOIN published_application_revision published ON published.service_id = frontier.service_id
                        WHERE frontier.status = 'READY'
                          AND frontier.analysis_contract_version = :analysisVersion
                          AND (
                              frontier.resolver_set_version IS DISTINCT FROM :resolverVersion
                              OR frontier.indexed_commit_id IS DISTINCT FROM published.indexed_commit_id
                              OR frontier.publication_generation <> published.publication_generation
                          )
                        ORDER BY frontier.service_id
                        """)
                .param("analysisVersion", analysisContractVersion)
                .param("resolverVersion", resolverSetVersion)
                .query((rs, rowNumber) -> new RefreshCandidate(
                        rs.getObject("service_id", UUID.class),
                        rs.getObject("indexed_commit_id", UUID.class)))
                .list();
    }

    /**
     * Applies a terminal status. Callers pass the stored error verbatim: {@code null} for
     * {@code COMPLETED}, and a non-blank text for the statuses whose check constraint demands one.
     */
    private boolean terminal(
            UUID jobId,
            int attemptCount,
            String status,
            String error,
            Instant transitionedAt) {
        int updated = jdbc.sql("""
                        UPDATE architecture_reconciliation_job
                        SET status = :status,
                            finished_at = :at,
                            last_error = :error,
                            updated_at = :at
                        WHERE id = :jobId
                          AND status = 'RUNNING'
                          AND attempt_count = :attemptCount
                        """)
                .param("status", status)
                .param("at", databaseTime(transitionedAt))
                .param("error", error, Types.VARCHAR)
                .param("jobId", jobId)
                .param("attemptCount", attemptCount)
                .update();
        return updated == 1;
    }

    private void updateFrontierError(
            UUID jobId, String status, String error, Instant transitionedAt) {
        jdbc.sql("""
                        UPDATE architecture_projection_frontier frontier
                        SET status = :status,
                            last_error = :error,
                            updated_at = :at
                        FROM architecture_reconciliation_job job
                        WHERE job.id = :jobId
                          AND frontier.service_id = job.service_id
                          AND frontier.indexed_commit_id = job.indexed_commit_id
                          AND frontier.requested_generation = job.generation
                          AND frontier.status = 'PENDING'
                        """)
                .param("status", status)
                .param("error", requiredError(error), Types.VARCHAR)
                .param("at", databaseTime(transitionedAt))
                .param("jobId", jobId)
                .update();
    }

    /** Normalizes an error for the statuses whose check constraint rejects a null or blank one. */
    private static String requiredError(String value) {
        String normalized = value == null || value.isBlank() ? "Unspecified failure" : value.strip();
        return normalized.length() <= ERROR_LIMIT
                ? normalized
                : normalized.substring(0, ERROR_LIMIT);
    }

    private static OffsetDateTime databaseTime(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }
}
