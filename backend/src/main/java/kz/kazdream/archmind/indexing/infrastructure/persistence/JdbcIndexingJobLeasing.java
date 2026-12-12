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

    private static final String ELIGIBLE = JdbcLegacyIndexRecoveryStore.UNRECOVERED + """
            SELECT job.id
            """ + IndexingEligibility.FROM_AND_WHERE + """
              AND (
                  (job.status IN ('ACCEPTED', 'RETRYABLE')
                      AND job.available_at <= :claimedAt)
                  OR (job.status = 'RUNNING' AND job.heartbeat_at < :staleBefore)
              )
            """;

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
        Optional<UUID> candidate = jdbc.sql(ELIGIBLE + """
                        ORDER BY CASE WHEN job.status = 'RUNNING' THEN 0 ELSE 1 END,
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
        // At READ COMMITTED, another claim can commit between the candidate snapshot and
        // acquisition of the branch lock. Re-read the anti-join under that lock before writing.
        if (jdbc.sql(ELIGIBLE + " AND job.id = :id")
                .param("claimedAt", databaseTime(claimedAt))
                .param("legacy", LEGACY_REINDEX_REQUIRED)
                .param("staleBefore", databaseTime(staleBefore))
                .param("id", jobId)
                .query(UUID.class).optional().isEmpty()) {
            return Optional.empty();
        }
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
