package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.sql.Types;
import java.time.Instant;
import java.util.UUID;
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
        // A poll must not hold a stale job and then wait for its publisher's catalog lock.
        var affected = jdbc.sql("""
                        WITH stale AS MATERIALIZED (
                            SELECT job.id
                            FROM service_catalog_entry catalog
                            JOIN indexed_commit indexed ON indexed.service_id = catalog.service_id
                            JOIN repository_branch branch ON branch.id = indexed.branch_id
                            JOIN indexing_job job ON job.indexed_commit_id = indexed.id
                            WHERE job.job_type = 'FULL'
                              AND job.status IN ('ACCEPTED', 'RETRYABLE')
                              AND (CAST(:idempotencyKey AS varchar) IS NULL
                                  OR job.idempotency_key = :idempotencyKey)
                              AND (
                                  (job.trigger_type = 'MANUAL'
                                      AND branch.head_commit_sha IS DISTINCT FROM job.before_commit_sha
                                      AND branch.head_commit_sha IS DISTINCT FROM indexed.commit_sha)
                                  OR (job.trigger_type = 'WEBHOOK'
                                      AND branch.head_commit_sha IS DISTINCT FROM job.before_commit_sha)
                              )
                            FOR NO KEY UPDATE OF catalog, branch, job SKIP LOCKED
                        ), superseded AS (
                            UPDATE indexing_job job
                            SET status = 'SUPERSEDED',
                                finished_at = :at,
                                claim_at = NULL,
                                heartbeat_at = NULL,
                                last_error = 'SUPERSEDED_BY_NEWER_BRANCH_FRONTIER',
                                failure_detail = NULL,
                                updated_at = :at
                            WHERE job.id IN (SELECT id FROM stale)
                            RETURNING job.indexed_commit_id
                        ), retired AS (
                            UPDATE indexed_commit indexed
                            SET status = 'RETIRED',
                                completed_at = :at,
                                last_error = 'SUPERSEDED_BY_NEWER_BRANCH_FRONTIER',
                                updated_at = :at
                            WHERE indexed.id IN (SELECT indexed_commit_id FROM superseded) AND indexed.status <> 'SUCCEEDED'
                        )
                        SELECT DISTINCT indexed.branch_id
                        FROM indexed_commit indexed JOIN superseded ON superseded.indexed_commit_id = indexed.id
                        """)
                .param("at", databaseTime(supersededAt))
                .param("idempotencyKey", idempotencyKey, Types.VARCHAR)
                .query(UUID.class).list();
        if (!affected.isEmpty()) {
            catalog.reconcileAfterSupersession(supersededAt, affected);
        }
    }

    /** A verified branch rewrite or gap invalidates every queued step except the pinned target. */
    void supersedeDivergentJobs(UUID branchId, UUID target, Instant at) {
        // Locking the branch excludes publication. Revoke obsolete leases immediately so that
        // a second rewrite back to the same SHA can issue a new claim without waiting for expiry.
        var obsolete = jdbc.sql("""
                WITH obsolete AS (
                    UPDATE indexing_job j SET status = 'SUPERSEDED', finished_at = :at, updated_at = :at,
                           claim_at = NULL, claim_token = NULL, heartbeat_at = NULL,
                           last_error = 'SUPERSEDED_BY_PROVIDER_HEAD', failure_detail = NULL
                    FROM indexed_commit ic WHERE ic.id = j.indexed_commit_id AND ic.branch_id = :branch
                      AND ic.id <> :target AND j.status IN ('ACCEPTED', 'RETRYABLE', 'RUNNING')
                    RETURNING j.id, j.indexed_commit_id
                ), retired AS (
                    UPDATE indexed_commit SET status = 'RETIRED', completed_at = :at, updated_at = :at,
                           last_error = 'SUPERSEDED_BY_PROVIDER_HEAD'
                    WHERE id IN (SELECT indexed_commit_id FROM obsolete) AND status <> 'SUCCEEDED'
                )
                SELECT id FROM obsolete
                """).param("branch", branchId).param("target", target).param("at", databaseTime(at))
                .query(UUID.class).list();
        if (!obsolete.isEmpty()) {
            // A concurrent staged write might have committed while the update waited for its lock.
            jdbc.sql("DELETE FROM index_stage WHERE job_id IN (:jobs)").param("jobs", obsolete).update();
        }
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
