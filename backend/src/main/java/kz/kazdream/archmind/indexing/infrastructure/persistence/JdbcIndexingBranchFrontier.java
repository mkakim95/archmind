package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.sql.Types;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingBranchFrontier {

    private final JdbcClient jdbc;

    JdbcIndexingBranchFrontier(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void advance(UUID jobId, Instant transitionedAt) {
        CompletionTarget target = completionTarget(jobId);
        String predecessorClause;
        if (target.type() == IndexingJobType.INCREMENTAL) {
            predecessorClause = "AND branch.head_commit_sha = :beforeCommitSha";
        } else if (target.trigger() == IndexingTrigger.MANUAL) {
            predecessorClause = """
                    AND (
                        branch.head_commit_sha IS NOT DISTINCT FROM :beforeCommitSha
                        OR branch.head_commit_sha = :targetCommitSha
                    )
                    """;
        } else {
            predecessorClause = "AND branch.head_commit_sha IS NULL";
        }
        var statement = jdbc.sql("""
                        UPDATE repository_branch branch
                        SET head_commit_sha = :targetCommitSha,
                            updated_at = :at
                        WHERE branch.id = :branchId
                          AND branch.status = 'ACTIVE'
                          AND EXISTS (
                              SELECT 1
                              FROM service_catalog_entry catalog
                              WHERE catalog.indexed_branch_id = branch.id
                          )
                        """ + predecessorClause)
                .param("targetCommitSha", target.targetCommitSha())
                .param("at", databaseTime(transitionedAt))
                .param("branchId", target.branchId());
        if (target.type() == IndexingJobType.INCREMENTAL
                || target.trigger() == IndexingTrigger.MANUAL) {
            statement = statement.param("beforeCommitSha", target.beforeCommitSha(), Types.VARCHAR);
        }
        int updated = statement.update();
        if (updated != 1) {
            throw new IllegalStateException(
                    "cannot advance indexing frontier for branch " + target.branchId());
        }
    }

    private CompletionTarget completionTarget(UUID jobId) {
        return jdbc.sql("""
                        SELECT job.job_type,
                               job.trigger_type,
                               job.before_commit_sha,
                               indexed.branch_id,
                               indexed.commit_sha
                        FROM indexing_job job
                        JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                        WHERE job.id = :jobId
                          AND job.status = 'EMBEDDING_PENDING'
                        FOR UPDATE OF job
                        """)
                .param("jobId", jobId)
                .query((rs, row) -> new CompletionTarget(
                        IndexingJobType.valueOf(rs.getString("job_type")),
                        IndexingTrigger.valueOf(rs.getString("trigger_type")),
                        rs.getObject("branch_id", UUID.class),
                        rs.getString("before_commit_sha"),
                        rs.getString("commit_sha")))
                .optional()
                .orElseThrow(() -> new IllegalStateException(
                        "cannot complete indexing job " + jobId));
    }

    private record CompletionTarget(
            IndexingJobType type,
            IndexingTrigger trigger,
            UUID branchId,
            String beforeCommitSha,
            String targetCommitSha) {}
}
