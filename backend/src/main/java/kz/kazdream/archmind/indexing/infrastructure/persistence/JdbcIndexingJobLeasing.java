package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.domain.IndexingJob.LEGACY_REINDEX_REQUIRED;
import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingJobLeasing {

    private final JdbcClient jdbc;
    private final JdbcIndexingJobReader jobs;
    private final JdbcIndexingJobSupersession supersession;

    JdbcIndexingJobLeasing(
            JdbcClient jdbc,
            JdbcIndexingJobReader jobs,
            JdbcIndexingJobSupersession supersession) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.supersession = supersession;
    }

    Optional<IndexingJob> claimNext(Instant claimedAt, Instant staleBefore) {
        supersession.supersedeStaleFullJobs(claimedAt, null);
        Optional<UUID> candidate = jdbc.sql(JdbcLegacyIndexRecoveryStore.UNRECOVERED + """
                        SELECT job.id
                        FROM indexing_job job
                        JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                        JOIN repository_branch repo_branch ON repo_branch.id = indexed.branch_id
                        JOIN service_catalog_entry catalog
                          ON catalog.service_id = indexed.service_id
                         AND catalog.repository_id = indexed.repository_id
                         AND catalog.indexed_branch_id = indexed.branch_id
                        JOIN registered_service service ON service.id = indexed.service_id
                        WHERE repo_branch.status = 'ACTIVE'
                          AND service.status = 'ACTIVE'
                          AND (catalog.last_indexed_commit IS NOT NULL
                              OR job.last_error = :legacy
                              OR NOT EXISTS (
                                  SELECT 1 FROM unrecovered u WHERE u.branch_id = indexed.branch_id
                              ))
                          AND (
                              (job.status IN ('ACCEPTED', 'RETRYABLE')
                                  AND job.available_at <= :claimedAt)
                              OR (job.status = 'RUNNING' AND job.heartbeat_at < :staleBefore)
                          )
                          AND (
                              (job.job_type = 'FULL' AND (
                                  (job.trigger_type = 'MANUAL' AND (
                                      repo_branch.head_commit_sha IS NOT DISTINCT FROM job.before_commit_sha
                                      OR repo_branch.head_commit_sha = indexed.commit_sha
                                  ))
                                  OR (job.trigger_type = 'WEBHOOK'
                                      AND repo_branch.head_commit_sha IS NULL)
                              ))
                              OR (
                                  job.job_type = 'INCREMENTAL'
                                  AND
                                  job.before_commit_sha IS NOT NULL
                                  AND job.before_commit_sha = repo_branch.head_commit_sha
                              )
                          )
                          AND NOT EXISTS (
                              SELECT 1
                              FROM indexing_job active
                              JOIN indexed_commit active_commit
                                ON active_commit.id = active.indexed_commit_id
                              WHERE active.id <> job.id
                                AND active_commit.branch_id = indexed.branch_id
                                AND active.status = 'RUNNING'
                          )
                        ORDER BY CASE WHEN job.status = 'RUNNING' THEN 0 ELSE 1 END,
                                 CASE WHEN job.job_type = 'FULL' THEN 0 ELSE 1 END,
                                 job.available_at, job.created_at, job.id
                        FOR NO KEY UPDATE OF catalog, repo_branch, job SKIP LOCKED
                        LIMIT 1
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("staleBefore", databaseTime(staleBefore))
                .query(UUID.class)
                .optional();
        if (candidate.isEmpty()) {
            return Optional.empty();
        }

        UUID jobId = candidate.get();
        jdbc.sql("DELETE FROM index_stage WHERE job_id = :id").param("id", jobId).update();
        IndexingJob candidateJob = jobs.findById(jobId).orElseThrow();
        if (candidateJob.type() == IndexingJobType.FULL) {
            supersession.supersedeOlderQueuedJobs(candidateJob, claimedAt);
        }
        jdbc.sql("""
                        UPDATE indexing_job
                        SET status = 'RUNNING',
                            attempt_count = attempt_count + 1,
                            started_at = COALESCE(started_at, :claimedAt),
                            claim_at = :claimedAt,
                            claim_token = gen_random_uuid(),
                            lease_duration = :leaseMillis * interval '1 millisecond',
                            heartbeat_at = :claimedAt,
                            total_files = 0,
                            processed_files = 0,
                            skipped_files = 0,
                            deleted_files = 0,
                            failed_files = 0,
                            excluded_files = 0,
                            context_total_files = 0,
                            context_read_files = 0,
                            last_error = CASE WHEN last_error = :legacy THEN :legacy END,
                            failure_detail = NULL,
                            updated_at = :claimedAt
                        WHERE id = :jobId
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("leaseMillis", java.time.Duration.between(staleBefore, claimedAt).toMillis())
                .param("jobId", jobId)
                .update();
        jdbc.sql("""
                        UPDATE indexed_commit ic
                        SET status = 'RUNNING',
                            attempt_count = ic.attempt_count + 1,
                            started_at = COALESCE(ic.started_at, :claimedAt),
                            completed_at = NULL,
                            last_error = NULL,
                            updated_at = :claimedAt
                        FROM indexing_job j
                        WHERE j.id = :jobId AND ic.id = j.indexed_commit_id AND ic.status <> 'SUCCEEDED'
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("jobId", jobId)
                .update();
        return jobs.findById(jobId);
    }
}
