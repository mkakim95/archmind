package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IndexingCancelledException;
import kz.kazdream.archmind.indexing.application.IndexingLeaseLostException;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.application.port.out.IndexStage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcIndexStage implements IndexStage {
    private final JdbcClient jdbc;

    public JdbcIndexStage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean tryDelete(UUID jobId, UUID claimToken, String path) {
        return write(jobId, claimToken, path, Action.DELETE, null);
    }

    @Override
    public boolean tryReplace(UUID jobId, UUID claimToken, String path, String payloadJson) {
        return write(jobId, claimToken, path, Action.REPLACE, Objects.requireNonNull(payloadJson));
    }

    private boolean write(UUID jobId, UUID token, String path, Action action, String json) {
        // A rename cycle can remove a destination before or after its replacement is staged.
        return jdbc.sql("""
                WITH owner AS (
                    SELECT id, claim_token FROM indexing_job
                    WHERE id = :id AND claim_token = :token AND status = 'RUNNING'
                      AND cancel_requested_at IS NULL AND heartbeat_at + lease_duration > clock_timestamp()
                    FOR UPDATE
                )
                INSERT INTO index_stage(job_id, claim_token, path, action, payload)
                SELECT id, claim_token, :path, :action, CAST(:payload AS jsonb) FROM owner
                ON CONFLICT (job_id, claim_token, path) DO UPDATE
                SET action = CASE WHEN excluded.action = 'DELETE' THEN index_stage.action ELSE 'REPLACE' END,
                    payload = coalesce(excluded.payload, index_stage.payload)
                """).param("id", jobId).param("token", token).param("path", path)
                .param("action", action.name()).param("payload", json, Types.VARCHAR).update() == 1;
    }

    @Override
    public void lockForPublication(IndexingJob job) {
        // Use the catalog writer's lock order. The branch head, not queue order, fences publication.
        jdbc.sql("""
                SELECT c.service_id FROM service_catalog_entry c
                JOIN registered_service s ON s.id = c.service_id
                JOIN source_repository r ON r.id = c.repository_id
                WHERE c.service_id = :service AND c.repository_id = :repo AND c.indexed_branch_id = :branch
                  AND s.status = 'ACTIVE' AND r.status = 'REGISTERED'
                FOR NO KEY UPDATE OF c, s, r
                """).param("service", job.serviceId()).param("repo", job.repositoryId())
                .param("branch", job.branchId()).query(UUID.class).single();
        jdbc.sql("""
                SELECT id FROM repository_branch WHERE id = :branch AND status = 'ACTIVE'
                  AND (head_commit_sha IS NOT DISTINCT FROM :before
                       OR (:manual AND head_commit_sha = :target))
                FOR UPDATE
                """).param("branch", job.branchId()).param("before", job.beforeCommitSha(), Types.VARCHAR)
                .param("manual", job.trigger() == kz.kazdream.archmind.indexing.domain.IndexingTrigger.MANUAL)
                .param("target", job.targetCommitSha()).query(UUID.class).single();
        boolean cancelled = jdbc.sql("""
                SELECT cancel_requested_at IS NOT NULL FROM indexing_job
                WHERE id = :id AND claim_token = :token AND status = 'RUNNING'
                  AND indexed_commit_id = :commit AND heartbeat_at + lease_duration > clock_timestamp()
                FOR UPDATE
                """).param("id", job.id()).param("token", job.claimToken()).param("commit", job.indexedCommitId())
                .query(Boolean.class).optional().orElseThrow(() -> new IndexingLeaseLostException(job.id()));
        if (cancelled) {
            throw new IndexingCancelledException("cancelled before publication");
        }
    }

    @Override
    public List<Entry> page(UUID jobId, UUID claimToken, Action action, String afterPath) {
        return jdbc.sql("""
                SELECT path, payload::text FROM index_stage
                WHERE job_id = :id AND claim_token = :token AND action = :action AND path > :after
                ORDER BY path LIMIT 32
                """).param("id", jobId).param("token", claimToken).param("action", action.name())
                .param("after", afterPath).query((rs, i) -> new Entry(rs.getString(1), rs.getString(2))).list();
    }
}
