package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.domain.IndexingJob.LEGACY_REINDEX_REQUIRED;
import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.sql.Types;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IndexingCancelledException;
import kz.kazdream.archmind.indexing.application.IndexingLeaseLostException;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingJobLifecycleStore {

    /** Recorded as the job's last error so a cancelled run explains itself in the history. */
    private static final String CANCELLATION_REASON = "CANCELLED_BY_OPERATOR";

    private final JdbcClient jdbc;
    private final JdbcIndexingBranchFrontier frontier;

    JdbcIndexingJobLifecycleStore(JdbcClient jdbc, JdbcIndexingBranchFrontier frontier) {
        this.jdbc = jdbc;
        this.frontier = frontier;
    }

    // Admission and supersession hold the catalog before the job. Terminal transitions
    // also write the catalog, so taking the job first would invert that order.
    private void lockCatalog(UUID jobId) {
        jdbc.sql("""
                SELECT catalog.service_id FROM service_catalog_entry catalog
                JOIN indexed_commit ic ON ic.service_id = catalog.service_id
                JOIN indexing_job job ON job.indexed_commit_id = ic.id
                WHERE job.id = :id FOR NO KEY UPDATE OF catalog
                """).param("id", jobId).query(UUID.class).optional();
    }

    void updateCommitMetadata(UUID jobId, UUID claimToken, Instant authoredAt, Instant committedAt) {
        jdbc.sql("""
                        UPDATE repository_commit rc
                        SET authored_at = COALESCE(:authoredAt, authored_at),
                            committed_at = COALESCE(:committedAt, committed_at)
                        FROM indexed_commit ic
                        JOIN (SELECT job.indexed_commit_id, job.id
                              FROM service_catalog_entry catalog
                              JOIN indexed_commit target ON target.service_id = catalog.service_id
                              JOIN indexing_job job ON job.indexed_commit_id = target.id
                              WHERE job.id = :jobId AND job.status = 'RUNNING' AND job.claim_token = :token
                                AND job.cancel_requested_at IS NULL
                                AND job.heartbeat_at + job.lease_duration > clock_timestamp()
                              FOR NO KEY UPDATE OF catalog, job) j ON j.indexed_commit_id = ic.id
                        WHERE j.id = :jobId AND rc.id = ic.commit_id
                        """)
                .param("authoredAt", databaseTime(authoredAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("committedAt", databaseTime(committedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("token", claimToken)
                .param("jobId", jobId)
                .update();
    }

    boolean heartbeat(UUID jobId, UUID claimToken, IndexingProgress progress, Instant heartbeatAt) {
        return writeProgress(jobId, claimToken, progress, heartbeatAt, false);
    }

    private boolean writeProgress(UUID jobId, UUID claimToken, IndexingProgress progress,
                                  Instant heartbeatAt, boolean publishing) {
        // The write is the read: the same statement that publishes progress reports whether an
        // operator asked this run to stop, so watching for a cancellation costs no extra query.
        var cancelRequested = jdbc.sql("""
                        UPDATE indexing_job
                        SET total_files = :total,
                            processed_files = :processed,
                            skipped_files = :skipped,
                            deleted_files = :deleted,
                            failed_files = :failed,
                            excluded_files = :excluded,
                            context_total_files = :contextTotal,
                            context_read_files = :contextRead,
                            heartbeat_at = :at,
                            updated_at = :at
                        WHERE id = :jobId AND status = 'RUNNING' AND claim_token = :token
                          AND heartbeat_at + lease_duration >
                              CASE WHEN :publishing THEN transaction_timestamp() ELSE clock_timestamp() END
                        RETURNING cancel_requested_at IS NOT NULL AS cancel_requested
                        """)
                .param("total", progress.totalFiles())
                .param("processed", progress.processedFiles())
                .param("skipped", progress.skippedFiles())
                .param("deleted", progress.deletedFiles())
                .param("failed", progress.failedFiles())
                .param("excluded", progress.excludedFiles())
                .param("contextTotal", progress.contextTotalFiles())
                .param("contextRead", progress.contextReadFiles())
                .param("publishing", publishing)
                .param("at", databaseTime(heartbeatAt))
                .param("token", claimToken)
                .param("jobId", jobId)
                .query(Boolean.class)
                .optional();
        requireOne(cancelRequested.isPresent() ? 1 : 0, jobId);
        return cancelRequested.orElse(false);
    }

    /** Keep the counters for diagnosis. The private stage is discarded. */
    void markCancelled(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt) {
        lockCatalog(jobId);
        int updated = jdbc.sql("""
                        UPDATE indexing_job
                        SET status = 'CANCELLED',
                            total_files = :total,
                            processed_files = :processed,
                            skipped_files = :skipped,
                            deleted_files = :deleted,
                            failed_files = :failed,
                            excluded_files = :excluded,
                            context_total_files = :contextTotal,
                            context_read_files = :contextRead,
                            claim_at = NULL,
                            heartbeat_at = NULL,
                            finished_at = :at,
                            last_error = :reason,
                            failure_detail = CASE WHEN last_error = :legacy THEN :legacy END,
                            cancel_requested_at = COALESCE(cancel_requested_at, :at),
                            updated_at = :at
                        WHERE id = :jobId AND status = 'RUNNING' AND claim_token = :token
                          AND heartbeat_at + lease_duration > clock_timestamp()
                        """)
                .param("total", progress.totalFiles())
                .param("processed", progress.processedFiles())
                .param("skipped", progress.skippedFiles())
                .param("deleted", progress.deletedFiles())
                .param("failed", progress.failedFiles())
                .param("excluded", progress.excludedFiles())
                .param("contextTotal", progress.contextTotalFiles())
                .param("contextRead", progress.contextReadFiles())
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("reason", CANCELLATION_REASON)
                .param("at", databaseTime(transitionedAt))
                .param("token", claimToken)
                .param("jobId", jobId)
                .update();
        requireOne(updated, jobId);
        retireIndexedCommit(jobId, transitionedAt);
    }

    IndexingCancellation requestCancellation(UUID jobId, Instant requestedAt) {
        lockCatalog(jobId);
        int stopped = jdbc.sql("""
                        UPDATE indexing_job
                        SET status = 'CANCELLED',
                            claim_at = NULL,
                            heartbeat_at = NULL,
                            finished_at = :at,
                            last_error = :reason,
                            failure_detail = CASE WHEN last_error = :legacy THEN :legacy END,
                            cancel_requested_at = :at,
                            updated_at = :at
                        WHERE id = :jobId AND status IN ('ACCEPTED', 'RETRYABLE')
                        """)
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("reason", CANCELLATION_REASON)
                .param("at", databaseTime(requestedAt))
                .param("jobId", jobId)
                .update();
        if (stopped == 1) {
            retireIndexedCommit(jobId, requestedAt);
            return IndexingCancellation.CANCELLED;
        }
        int asked = jdbc.sql("""
                        UPDATE indexing_job
                        SET cancel_requested_at = COALESCE(cancel_requested_at, :at),
                            updated_at = :at
                        WHERE id = :jobId AND status = 'RUNNING'
                        """)
                .param("at", databaseTime(requestedAt))
                .param("jobId", jobId)
                .update();
        return asked == 1
                ? IndexingCancellation.CANCELLATION_REQUESTED
                : IndexingCancellation.ALREADY_FINISHED;
    }

    /**
     * Retires the commit a cancelled job was indexing.
     *
     * <p>The commit was never indexed to the end, so it must not stay claimable or be mistaken for
     * a frontier candidate. Retiring it is the same treatment a superseded job's commit receives.
     */
    private void retireIndexedCommit(UUID jobId, Instant transitionedAt) {
        updateIndexedCommit(jobId, "RETIRED", transitionedAt, CANCELLATION_REASON, transitionedAt);
    }

    void markRetryable(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            Instant availableAt,
            IndexingFailure failure,
            Instant transitionedAt) {
        updateTerminalLike(
                jobId, claimToken,
                progress,
                IndexingJobStatus.RETRYABLE,
                availableAt,
                failure,
                transitionedAt);
        updateIndexedCommit(jobId, "PENDING", null, null, transitionedAt, failure.deferred());
    }

    void markFailed(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            IndexingFailure failure,
            Instant transitionedAt) {
        updateTerminalLike(
                jobId, claimToken,
                progress,
                IndexingJobStatus.FAILED,
                null,
                failure,
                transitionedAt);
        updateIndexedCommit(jobId, "FAILED", transitionedAt, failure.summary(), transitionedAt);
    }

    void markCompleted(UUID jobId, UUID claimToken, IndexingProgress progress, Instant transitionedAt) {
        // Replay already holds the job lock. It can legitimately outlast the lease interval.
        if (writeProgress(jobId, claimToken, progress, transitionedAt, true)) {
            throw new IndexingCancelledException("indexing job " + jobId + " was cancelled");
        }
        frontier.advance(jobId, transitionedAt);
        int updated = jdbc.sql("""
                        UPDATE indexing_job target
                        SET status = 'COMPLETED', finished_at = :at, updated_at = :at,
                            claim_at = NULL, heartbeat_at = NULL, last_error = NULL, failure_detail = NULL
                        FROM indexed_commit target_commit
                        WHERE target.id = :jobId
                          AND target.status = 'RUNNING' AND target.claim_token = :token
                          AND target_commit.id = target.indexed_commit_id
                          AND NOT EXISTS (
                              SELECT 1
                              FROM indexing_job other
                              JOIN indexed_commit other_commit
                                ON other_commit.id = other.indexed_commit_id
                              WHERE other.id <> target.id
                                AND other_commit.repository_id = target_commit.repository_id
                                AND other_commit.branch_id = target_commit.branch_id
                                AND (other.created_at, other.id) < (target.created_at, target.id)
                                AND other.status = 'RUNNING'
                          )
                        """)
                .param("at", databaseTime(transitionedAt))
                .param("token", claimToken)
                .param("jobId", jobId)
                .update();
        requireOne(updated, jobId);
        updateIndexedCommit(jobId, "SUCCEEDED", transitionedAt, null, transitionedAt);
    }

    private void updateTerminalLike(
            UUID jobId, UUID claimToken,
            IndexingProgress progress,
            IndexingJobStatus status,
            Instant availableAt,
            IndexingFailure failure,
            Instant transitionedAt) {
        lockCatalog(jobId);
        int updated = jdbc.sql("""
                        UPDATE indexing_job
                        SET status = :status,
                            attempt_count = attempt_count - :refund,
                            total_files = :total,
                            processed_files = :processed,
                            skipped_files = :skipped,
                            deleted_files = :deleted,
                            failed_files = :failed,
                            excluded_files = :excluded,
                            context_total_files = :contextTotal,
                            context_read_files = :contextRead,
                            available_at = COALESCE(:availableAt, available_at),
                            finished_at = CASE WHEN :status = 'FAILED' THEN :at ELSE NULL END,
                            -- Only the original quarantine failure is eligible for automatic recovery.
                            -- Keep the reason on terminal runs for a later explicit manual rebuild.
                            last_error = CASE WHEN last_error = :legacy AND :status = 'RETRYABLE'
                                              THEN :legacy ELSE :failureSummary END,
                            failure_detail = CASE WHEN last_error = :legacy AND :status = 'FAILED'
                                THEN concat_ws(chr(10), CAST(:legacy AS text), CAST(:failureDetail AS text))
                                ELSE :failureDetail END,
                            heartbeat_at = :at,
                            updated_at = :at
                        WHERE id = :jobId AND status = 'RUNNING' AND claim_token = :token
                          AND heartbeat_at + lease_duration > clock_timestamp()
                        """)
                .param("status", status.name())
                .param("refund", status == IndexingJobStatus.RETRYABLE && failure.deferred() ? 1 : 0)
                .param("total", progress.totalFiles())
                .param("processed", progress.processedFiles())
                .param("skipped", progress.skippedFiles())
                .param("deleted", progress.deletedFiles())
                .param("failed", progress.failedFiles())
                .param("excluded", progress.excludedFiles())
                .param("contextTotal", progress.contextTotalFiles())
                .param("contextRead", progress.contextReadFiles())
                .param("availableAt", databaseTime(availableAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("failureSummary", failure == null ? null : failure.summary(), Types.VARCHAR)
                .param("failureDetail", failure == null ? null : failure.detail(), Types.VARCHAR)
                .param("at", databaseTime(transitionedAt))
                .param("token", claimToken)
                .param("jobId", jobId)
                .update();
        requireOne(updated, jobId);
    }

    private void updateIndexedCommit(
            UUID jobId,
            String status,
            Instant completedAt,
            String error,
            Instant transitionedAt) {
        updateIndexedCommit(jobId, status, completedAt, error, transitionedAt, false);
    }

    private void updateIndexedCommit(UUID jobId, String status, Instant completedAt, String error,
            Instant transitionedAt, boolean refund) {
        jdbc.sql("DELETE FROM index_stage WHERE job_id = :id").param("id", jobId).update();
        int updated = jdbc.sql("""
                        UPDATE indexed_commit ic
                        SET status = :status,
                            attempt_count = ic.attempt_count - :refund,
                            completed_at = :completedAt,
                            last_error = :error,
                            updated_at = :at
                        FROM indexing_job j
                        WHERE j.id = :jobId AND ic.id = j.indexed_commit_id
                          AND (ic.status <> 'SUCCEEDED' OR :status = 'SUCCEEDED')
                        """)
                .param("status", status)
                .param("refund", refund ? 1 : 0)
                .param("completedAt", databaseTime(completedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("error", error, Types.VARCHAR)
                .param("at", databaseTime(transitionedAt))
                .param("jobId", jobId)
                .update();
        if ("SUCCEEDED".equals(status)) {
            requireOne(updated, jobId);
        }
    }

    private static void requireOne(int updated, UUID jobId) {
        if (updated != 1) {
            throw new IndexingLeaseLostException(jobId);
        }
    }
}
