package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.sql.Types;
import java.time.Instant;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingJobSupersession {

    private final JdbcClient jdbc;
    private final JdbcIndexingCatalogReconciler catalog;

    JdbcIndexingJobSupersession(JdbcClient jdbc, JdbcIndexingCatalogReconciler catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    void supersedeStaleFullJobs(Instant supersededAt, String idempotencyKey) {
        jdbc.sql("""
                        WITH superseded AS (
                            UPDATE indexing_job job
                            SET status = 'SUPERSEDED',
                                finished_at = :at,
                                claim_at = NULL,
                                heartbeat_at = NULL,
                                last_error = 'SUPERSEDED_BY_NEWER_BRANCH_FRONTIER',
                                failure_detail = NULL,
                                updated_at = :at
                            FROM indexed_commit indexed
                            JOIN repository_branch branch ON branch.id = indexed.branch_id
                            WHERE job.indexed_commit_id = indexed.id
                              AND job.job_type = 'FULL'
                              AND job.status IN ('ACCEPTED', 'RETRYABLE')
                              AND (CAST(:idempotencyKey AS varchar) IS NULL
                                  OR job.idempotency_key = :idempotencyKey)
                              AND (
                                  (job.trigger_type = 'MANUAL'
                                      AND branch.head_commit_sha IS DISTINCT FROM job.before_commit_sha
                                      AND branch.head_commit_sha IS DISTINCT FROM indexed.commit_sha)
                                  OR (job.trigger_type = 'WEBHOOK'
                                      AND branch.head_commit_sha IS NOT NULL)
                              )
                            RETURNING job.indexed_commit_id
                        )
                        UPDATE indexed_commit indexed
                        SET status = 'RETIRED',
                            completed_at = :at,
                            last_error = 'SUPERSEDED_BY_NEWER_BRANCH_FRONTIER',
                            updated_at = :at
                        WHERE indexed.id IN (SELECT indexed_commit_id FROM superseded) AND indexed.status <> 'SUCCEEDED'
                        """)
                .param("at", databaseTime(supersededAt))
                .param("idempotencyKey", idempotencyKey, Types.VARCHAR)
                .update();
        catalog.reconcileAfterSupersession(supersededAt);
    }

    void supersedeOlderQueuedJobs(IndexingJob fullJob, Instant supersededAt) {
        jdbc.sql("""
                        WITH RECURSIVE descendants(commit_sha) AS (
                            SELECT CAST(:fullTargetCommitSha AS git_commit_sha)
                            UNION
                            SELECT descendant_commit.commit_sha
                            FROM indexing_job descendant
                            JOIN indexed_commit descendant_commit
                              ON descendant_commit.id = descendant.indexed_commit_id
                            JOIN descendants parent
                              ON descendant.before_commit_sha = parent.commit_sha
                            WHERE descendant_commit.branch_id = :branchId
                              AND descendant.job_type = 'INCREMENTAL'
                              AND descendant.status IN ('ACCEPTED', 'RETRYABLE')
                        ), superseded AS (
                            UPDATE indexing_job older
                            SET status = 'SUPERSEDED',
                                finished_at = :at,
                                claim_at = NULL,
                                heartbeat_at = NULL,
                                last_error = 'SUPERSEDED_BY_FULL_REINDEX',
                                failure_detail = NULL,
                                updated_at = :at
                            FROM indexed_commit older_commit
                            WHERE older.indexed_commit_id = older_commit.id
                              AND older_commit.branch_id = :branchId
                              AND older.id <> :fullJobId
                              AND older.status IN ('ACCEPTED', 'RETRYABLE')
                              AND (older.created_at, older.id) < (:fullCreatedAt, :fullJobId)
                              AND (older.indexed_commit_id = :fullCommitId
                                  OR older_commit.commit_sha NOT IN (SELECT commit_sha FROM descendants))
                            RETURNING older.indexed_commit_id
                        )
                        UPDATE indexed_commit indexed
                        SET status = 'RETIRED',
                            completed_at = :at,
                            last_error = 'SUPERSEDED_BY_FULL_REINDEX',
                            updated_at = :at
                        WHERE indexed.id IN (SELECT indexed_commit_id FROM superseded) AND indexed.status <> 'SUCCEEDED'
                          AND indexed.id <> :fullCommitId
                        """)
                .param("at", databaseTime(supersededAt))
                .param("fullCommitId", fullJob.indexedCommitId())
                .param("branchId", fullJob.branchId())
                .param("fullJobId", fullJob.id())
                .param("fullTargetCommitSha", fullJob.targetCommitSha())
                .param("fullCreatedAt", databaseTime(fullJob.createdAt()))
                .update();
    }
}
