package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.domain.IndexingJob.LEGACY_REINDEX_REQUIRED;
import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.sql.Types;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository.Acceptance;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingJobAcceptance {

    private final JdbcClient jdbc;
    private final JdbcIndexingJobReader jobs;
    private final JdbcIndexingJobSupersession supersession;

    JdbcIndexingJobAcceptance(
            JdbcClient jdbc,
            JdbcIndexingJobReader jobs,
            JdbcIndexingJobSupersession supersession) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.supersession = supersession;
    }

    Acceptance accept(IndexingJobRequest request, Instant acceptedAt) {
        CatalogIdentity identity = jdbc.sql("""
                        SELECT c.service_id, c.repository_id, c.indexed_branch_id,
                               r.remote_uri, b.head_commit_sha
                        FROM service_catalog_entry c
                        JOIN registered_service s ON s.id = c.service_id
                        JOIN source_repository r ON r.id = c.repository_id
                        JOIN repository_branch b ON b.id = c.indexed_branch_id
                        WHERE c.service_id = :serviceId
                          AND c.provider = :provider
                          AND c.provider_project_id = :projectId
                          AND b.name = :branch
                          AND b.status = 'ACTIVE'
                          AND s.status = 'ACTIVE'
                        FOR NO KEY UPDATE OF c, b
                        """)
                .param("serviceId", request.serviceId())
                .param("provider", request.provider().name())
                .param("projectId", request.projectId())
                .param("branch", request.branch())
                .query((rs, row) -> new CatalogIdentity(
                        rs.getObject("service_id", UUID.class),
                        rs.getObject("repository_id", UUID.class),
                        rs.getObject("indexed_branch_id", UUID.class),
                        rs.getString("remote_uri"),
                        rs.getString("head_commit_sha")))
                .optional()
                .orElseThrow(() -> new IllegalStateException(
                        "active catalog source no longer matches indexing request"));

        boolean full = request.type() == IndexingJobType.FULL;
        boolean manual = request.trigger() == IndexingTrigger.MANUAL;
        boolean freshFullRequest = !full
                || Objects.equals(identity.headCommitSha(), request.expectedBranchHeadSha())
                || manual && Objects.equals(identity.headCommitSha(), request.targetCommitSha());

        UUID commitId = UUID.randomUUID();
        commitId = jdbc.sql("""
                        INSERT INTO repository_commit (
                            id, repository_id, commit_sha, authored_at, committed_at
                        ) VALUES (
                            :id, :repositoryId, :commitSha, :authoredAt, :committedAt
                        )
                        ON CONFLICT (repository_id, commit_sha)
                        DO UPDATE SET
                            authored_at = COALESCE(EXCLUDED.authored_at, repository_commit.authored_at),
                            committed_at = COALESCE(EXCLUDED.committed_at, repository_commit.committed_at)
                        RETURNING id
                        """)
                .param("id", commitId)
                .param("repositoryId", identity.repositoryId())
                .param("commitSha", request.targetCommitSha())
                .param("authoredAt", databaseTime(request.authoredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("committedAt", databaseTime(request.committedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .query(UUID.class)
                .single();

        UUID indexedCommitId = UUID.randomUUID();
        indexedCommitId = jdbc.sql("""
                        INSERT INTO indexed_commit (
                            id, service_id, repository_id, branch_id, commit_id,
                            commit_sha, status, created_at, updated_at
                        ) VALUES (
                            :id, :serviceId, :repositoryId, :branchId, :commitId,
                            :commitSha, 'PENDING', :at, :at
                        )
                        ON CONFLICT (repository_id, branch_id, commit_id)
                        DO UPDATE SET updated_at = indexed_commit.updated_at
                        RETURNING id
                        """)
                .param("id", indexedCommitId)
                .param("serviceId", identity.serviceId())
                .param("repositoryId", identity.repositoryId())
                .param("branchId", identity.branchId())
                .param("commitId", commitId)
                .param("commitSha", request.targetCommitSha())
                .param("at", databaseTime(acceptedAt))
                .query(UUID.class)
                .single();

        String idempotencyKey = IndexingJob.idempotencyKey(
                identity.repositoryId(), identity.branchId(), request.targetCommitSha());
        boolean forceRefresh = false;
        if (full) {
            // Older installations could retain both job types with distinct keys at one SHA.
            // Prefer the existing FULL row, even when the canonical key belongs to INCREMENTAL.
            idempotencyKey = jdbc.sql("""
                            SELECT idempotency_key FROM indexing_job
                            WHERE indexed_commit_id = :id
                            ORDER BY (job_type = 'FULL') DESC LIMIT 1
                            """).param("id", indexedCommitId).query(String.class).optional().orElse(idempotencyKey);
            forceRefresh = jdbc.sql(JdbcLegacyIndexRecoveryStore.UNRECOVERED + """
                            SELECT EXISTS (
                                SELECT 1 FROM unrecovered u
                                JOIN service_catalog_entry c ON c.indexed_branch_id = u.branch_id
                                WHERE u.branch_id = :branchId AND c.last_indexed_commit IS NULL
                            )
                            """).param("legacy", LEGACY_REINDEX_REQUIRED).param("branchId", identity.branchId())
                    .query(Boolean.class).single();
        }
        String reason = forceRefresh ? LEGACY_REINDEX_REQUIRED : null;
        UUID jobId = UUID.randomUUID();
        int inserted = jdbc.sql("""
                        INSERT INTO indexing_job (
                            id, indexed_commit_id, job_type, trigger_type, status,
                            idempotency_key, provider, provider_project_id, repository_url,
                            branch_name, before_commit_sha, available_at, last_error,
                            created_at, updated_at
                        ) VALUES (
                            :id, :indexedCommitId, :jobType, :triggerType, 'ACCEPTED',
                            :idempotencyKey, :provider, :projectId, :repositoryUrl,
                            :branchName, :beforeCommitSha, :at, :reason, :at, :at
                        )
                        ON CONFLICT (idempotency_key) DO NOTHING
                        """)
                .param("id", jobId)
                .param("indexedCommitId", indexedCommitId)
                .param("jobType", request.type().name())
                .param("triggerType", request.trigger().name())
                .param("idempotencyKey", idempotencyKey)
                .param("provider", request.provider().name())
                .param("projectId", request.projectId())
                .param("repositoryUrl", identity.repositoryUrl())
                .param("reason", reason, Types.VARCHAR)
                .param("branchName", request.branch())
                .param("beforeCommitSha", request.beforeCommitSha(), Types.VARCHAR)
                .param("at", databaseTime(acceptedAt))
                .update();

        if (!freshFullRequest) {
            supersession.supersedeStaleFullJobs(acceptedAt, idempotencyKey);
            IndexingJob job = jobs.findByIdempotencyKey(idempotencyKey).orElseThrow();
            return new Acceptance(job, false);
        }

        if (full && !manual) {
            supersession.supersedeDivergentJobs(identity.branchId(), indexedCommitId, acceptedAt);
        }
        int requeued = 0;
        if (inserted == 0 && full) {
            requeued = jdbc.sql("""
                            UPDATE indexing_job
                            SET job_type = 'FULL',
                                trigger_type = :trigger,
                                status = 'ACCEPTED',
                                before_commit_sha = :expectedBranchHeadSha,
                                claim_at = NULL,
                                heartbeat_at = NULL,
                                available_at = :at,
                                total_files = 0,
                                attempt_count = 0,
                                processed_files = 0,
                                skipped_files = 0,
                                deleted_files = 0,
                                failed_files = 0,
                                excluded_files = 0,
                                context_total_files = 0,
                                context_read_files = 0,
                                started_at = NULL,
                                finished_at = NULL,
                                last_error = :reason,
                                failure_detail = NULL,
                                cancel_requested_at = NULL,
                                created_at = :at,
                                updated_at = :at
                            WHERE idempotency_key = :idempotencyKey
                              AND (
                                  status IN ('COMPLETED', 'SUPERSEDED')
                                  OR (status IN ('RETRYABLE', 'FAILED', 'CANCELLED')
                                      AND (:manual OR before_commit_sha IS DISTINCT FROM :expectedBranchHeadSha))
                                  OR (status = 'ACCEPTED' AND (job_type = 'INCREMENTAL'
                                      OR (:forceRefresh AND last_error IS DISTINCT FROM :reason)))
                              )
                            """)
                    .param("at", databaseTime(acceptedAt))
                    .param("reason", reason, Types.VARCHAR)
                    .param("manual", manual)
                    .param("trigger", request.trigger().name())
                    .param("forceRefresh", forceRefresh)
                    .param("expectedBranchHeadSha", request.expectedBranchHeadSha(), Types.VARCHAR)
                    .param("idempotencyKey", idempotencyKey)
                    .update();
            if (requeued == 1) {
                jdbc.sql("""
                                UPDATE indexed_commit
                                SET status = 'PENDING',
                                    attempt_count = 0,
                                    started_at = NULL,
                                    completed_at = NULL,
                                    last_error = NULL,
                                    updated_at = :at
                                WHERE id = :indexedCommitId AND status <> 'SUCCEEDED'
                                """)
                        .param("at", databaseTime(acceptedAt))
                        .param("indexedCommitId", indexedCommitId)
                        .update();
            }
        }

        IndexingJob job = jobs.findByIdempotencyKey(idempotencyKey).orElseThrow();
        return new Acceptance(job, inserted == 1 || requeued == 1);
    }

    private record CatalogIdentity(
            UUID serviceId,
            UUID repositoryId,
            UUID branchId,
            String repositoryUrl,
            String headCommitSha) {}
}
